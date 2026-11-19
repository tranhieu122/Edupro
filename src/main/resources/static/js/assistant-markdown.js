// Markdown renderer nhỏ, không dùng innerHTML. Mọi nội dung không tin cậy được
// dựng bằng text node; chỉ liên kết http(s), anchor và đường dẫn nội bộ được phép.
const MARKDOWN_ESCAPE = /\\([\\`*_[\]{}()#+\-.!|>])/g;

function appendPlain(document, parent, value) {
    if (!value) return;
    parent.append(document.createTextNode(value.replace(MARKDOWN_ESCAPE, '$1')));
}

function isEscaped(value, index) {
    let slashes = 0;
    for (let i = index - 1; i >= 0 && value[i] === '\\'; i--) slashes++;
    return slashes % 2 === 1;
}

function safeHref(value) {
    const href = String(value || '').trim();
    if (!href || /[\u0000-\u001f\u007f]/.test(href)) return null;
    if (href.startsWith('/') && !href.startsWith('//')) return href;
    if (href.startsWith('#')) return href;
    try {
        const url = new URL(href);
        return url.protocol === 'http:' || url.protocol === 'https:' ? url.href : null;
    } catch {
        return null;
    }
}

function appendInline(document, parent, value, sourceNumbers, onSource) {
    const tokens = /(!?\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\))|\[(\d+)\]|\*\*([^*\n]+)\*\*|__([^_\n]+)__|(?<!\*)\*([^*\n]+)\*(?!\*)|(?<!_)_([^_\n]+)_(?!_)|`([^`\n]+)`/g;
    let last = 0;
    let match;
    while ((match = tokens.exec(value))) {
        const escaped = isEscaped(value, match.index);
        appendPlain(document, parent, value.slice(last, escaped ? match.index - 1 : match.index));
        if (escaped) {
            appendPlain(document, parent, match[0]);
            last = tokens.lastIndex;
            continue;
        }
        if (match[1]) {
            const isImage = match[1].startsWith('!');
            const href = safeHref(match[3]);
            if (isImage || !href) {
                appendPlain(document, parent, match[0]);
            } else {
                const link = document.createElement('a');
                link.textContent = match[2];
                link.setAttribute('href', href);
                if (/^https?:/i.test(href)) {
                    link.setAttribute('target', '_blank');
                    link.setAttribute('rel', 'noopener noreferrer');
                }
                parent.append(link);
            }
        } else if (match[4]) {
            const number = Number(match[4]);
            if (sourceNumbers.has(number)) {
                const button = document.createElement('button');
                button.type = 'button';
                button.className = 'citation assistant-citation';
                button.textContent = match[0];
                button.setAttribute('aria-label', 'Mở nguồn ' + number);
                button.setAttribute('data-source-number', String(number));
                button.addEventListener('click', () => onSource(number));
                parent.append(button);
            } else {
                appendPlain(document, parent, match[0]);
            }
        } else if (match[5] || match[6]) {
            const strong = document.createElement('strong');
            appendInline(document, strong, match[5] || match[6], sourceNumbers, onSource);
            parent.append(strong);
        } else if (match[7] || match[8]) {
            const emphasis = document.createElement('em');
            appendInline(document, emphasis, match[7] || match[8], sourceNumbers, onSource);
            parent.append(emphasis);
        } else {
            const code = document.createElement('code');
            code.textContent = match[9];
            parent.append(code);
        }
        last = tokens.lastIndex;
    }
    appendPlain(document, parent, value.slice(last));
}

function listMarker(line) {
    const match = /^(\s*)([-+*]|\d+[.)])\s+(.*)$/.exec(line);
    if (!match) return null;
    const token = match[2];
    const ordered = /^\d/.test(token);
    return {
        indent: match[1].length,
        ordered,
        start: ordered ? Number.parseInt(token, 10) : null,
        text: match[3]
    };
}

/** Recover only the exact catalog format saved by AssistantResponseBuilder.
 * History responses and older catalog routes contain Markdown without documents.
 * Validate every block and same-document internal URL before replacing the list.
 */
export function parseCatalogMarkdown(value) {
    const text = String(value || '').replace(/\r\n?/g, '\n').trim();
    const heading = text.match(/^### (.+) \((\d+) kết quả\):\n\n/);
    if (!heading) return null;
    const blocks = text.slice(heading[0].length).split(/\n\s*\n/);
    if (blocks.length !== Number(heading[2])) return null;
    const documents = [];
    for (const block of blocks) {
        const lines = block.split('\n');
        if (lines.length !== 4 && lines.length !== 5) return null;
        const title = lines[0].match(/^\d+\. \*\*\[(.+)\]\((\/(?:view|repository)\/([1-9]\d*))\)\*\*$/);
        const metadata = lines[1].match(/^\s+- \*\*Tác giả\/người đăng:\*\* (.*?) \| \*\*Danh mục:\*\* (.*?) \| \*\*Khoa\/bộ môn:\*\* (.*)$/);
        const stats = lines[2].match(/^\s+- 👁 \*\*Lượt xem:\*\* (\d+) \| ⬇ \*\*Lượt tải:\*\* (\d+) \| ⭐ \*\*Đánh giá:\*\* (?:([0-5](?:\.\d+)?) ⭐ \((\d+) đánh giá\)|Chưa có đánh giá)$/);
        const actions = lines.at(-1).match(/^\s+- 🔗 \[Xem tài liệu\]\((\/[^\s)]+)\) · \[Tải xuống\]\((\/download\/[1-9]\d*)\)$/);
        if (!title || !metadata || !stats || !actions
            || actions[1] !== title[2] || actions[2] !== '/download/' + title[3]) return null;
        let publishedAt;
        if (lines.length === 5) {
            const date = lines[3].match(/^\s+- 📅 \*\*Ngày đăng:\*\* (.+)$/);
            if (!date) return null;
            publishedAt = date[1];
        }
        documents.push({
            id: Number(title[3]), title: title[1], viewUrl: title[2], downloadUrl: actions[2],
            authorName: metadata[1] === 'Chưa rõ' ? null : metadata[1],
            categoryName: metadata[2] === 'Chưa phân loại' ? null : metadata[2],
            departmentName: metadata[3] === 'Chưa gán khoa/bộ môn' ? null : metadata[3],
            viewCount: stats[1], downloadCount: stats[2],
            averageRating: stats[3] === undefined ? null : Number(stats[3]),
            ratingCount: stats[4] === undefined ? null : Number(stats[4]), publishedAt
        });
    }
    return {documents, message: heading[1]};
}

/** Keep one list across nested bullets and the blank line between catalog items.
 * A fresh <ol> for every numbered title restarts the browser counter at 1. */
function appendList(document, container, lines, index, sourceNumbers, onSource) {
    const first = listMarker(lines[index]);
    const list = document.createElement(first.ordered ? 'ol' : 'ul');
    if (first.ordered && first.start > 1) list.setAttribute('start', String(first.start));
    let i = index;
    while (i < lines.length) {
        const marker = listMarker(lines[i]);
        if (!marker || marker.indent !== first.indent || marker.ordered !== first.ordered) break;
        const li = document.createElement('li');
        appendInline(document, li, marker.text, sourceNumbers, onSource);
        i++;
        const nested = [];
        while (i < lines.length) {
            if (!lines[i].trim()) {
                let nextIndex = i + 1;
                while (nextIndex < lines.length && !lines[nextIndex].trim()) nextIndex++;
                const next = nextIndex < lines.length ? listMarker(lines[nextIndex]) : null;
                if (next && next.indent === first.indent && next.ordered === first.ordered) {
                    i = nextIndex;
                    break;
                }
                if (next && next.indent > first.indent) {
                    i++;
                    continue;
                }
                break;
            }
            const next = listMarker(lines[i]);
            if (next && next.indent <= first.indent) break;
            nested.push(lines[i]);
            i++;
        }
        if (nested.length) renderLines(document, li, nested, sourceNumbers, onSource);
        list.append(li);
    }
    container.append(list);
    return i;
}

function renderLines(document, container, lines, sourceNumbers, onSource) {
    for (let i = 0; i < lines.length; i++) {
        const line = lines[i];
        if (/^\s*(~~~|```)/.test(line)) {
            const fence = line.trim().slice(0, 3);
            const language = line.trim().slice(3).trim();
            const body = [];
            while (++i < lines.length && !lines[i].trim().startsWith(fence)) body.push(lines[i]);
            const pre = document.createElement('pre');
            const code = document.createElement('code');
            if (language) code.className = 'language-' + language.replace(/[^a-z0-9_-]/gi, '');
            code.textContent = body.join('\n');
            pre.append(code);
            container.append(pre);
        } else if (line.includes('|') && i + 1 < lines.length && /^\s*\|?\s*:?-{3,}/.test(lines[i + 1])) {
            const wrap = document.createElement('div');
            const table = document.createElement('table');
            wrap.className = 'assistant-table-wrap';
            const row = (value, head) => {
                const tr = document.createElement('tr');
                value.replace(/^\s*\||\|\s*$/g, '').split('|').forEach(cell => {
                    const element = document.createElement(head ? 'th' : 'td');
                    appendInline(document, element, cell.trim(), sourceNumbers, onSource);
                    tr.append(element);
                });
                table.append(tr);
            };
            row(line, true);
            i++;
            while (i + 1 < lines.length && lines[i + 1].includes('|')) row(lines[++i], false);
            wrap.append(table);
            container.append(wrap);
        } else if (listMarker(line)) {
            i = appendList(document, container, lines, i, sourceNumbers, onSource) - 1;
        } else if (/^#{1,4}\s+/.test(line)) {
            const level = line.match(/^#+/)[0].length;
            const heading = document.createElement('h' + level);
            appendInline(document, heading, line.replace(/^#{1,4}\s+/, ''), sourceNumbers, onSource);
            container.append(heading);
        } else if (line.trim()) {
            const paragraph = document.createElement('p');
            appendInline(document, paragraph, line, sourceNumbers, onSource);
            container.append(paragraph);
        }
    }
}

/** Render Markdown đúng một lần vào container đã cho. */
export function renderMarkdown(document, container, text, sourceNumbers = new Set(), onSource = () => {}) {
    const catalog = parseCatalogMarkdown(text);
    if (catalog && renderDocumentCards(document, container, catalog.documents, catalog.message)) return;
    const lines = String(text || '').replace(/\r\n?/g, '\n').split('\n');
    renderLines(document, container, lines, sourceNumbers, onSource);
}

const DOCUMENT_ICONS = {
    file: ['M7.5 3.75h7.879a1.5 1.5 0 0 1 1.06.44l2.371 2.371a1.5 1.5 0 0 1 .44 1.06V19.5a.75.75 0 0 1-.75.75h-12a.75.75 0 0 1-.75-.75v-15a.75.75 0 0 1 .75-.75Z', 'M9 11.25h6M9 14.25h6'],
    views: ['M2.25 12s3.5-6 9.75-6 9.75 6 9.75 6-3.5 6-9.75 6S2.25 12 2.25 12Z', 'M15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z'],
    downloads: ['M12 3v12m0 0 4.5-4.5M12 15l-4.5-4.5M5 21h14'],
    rating: ['m12 3 2.78 5.63 6.22.9-4.5 4.38 1.06 6.19L12 17.77 6.44 20.7 7.5 14.9 3 10.53l6.22-.9L12 3Z'],
    calendar: ['M6.75 3v3m10.5-3v3M4.5 9.75h15M5.25 5.25h13.5a.75.75 0 0 1 .75.75v13.5a.75.75 0 0 1-.75.75H5.25a.75.75 0 0 1-.75-.75V6a.75.75 0 0 1 .75-.75Z'],
    arrow: ['M5 12h14M14 7l5 5-5 5']
};

function createDocumentIcon(document, name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('class', 'assistant-document-icon');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', '15');
    svg.setAttribute('height', '15');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '1.8');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    (DOCUMENT_ICONS[name] || []).forEach(data => {
        const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
        path.setAttribute('d', data);
        svg.append(path);
    });
    return svg;
}

function createBadge(document, value) {
    if (value === null || value === undefined || String(value).trim() === '') return null;
    const badge = document.createElement('span');
    badge.className = 'assistant-document-badge';
    badge.textContent = String(value);
    return badge;
}

function createStat(document, icon, label, value) {
    if (value === null || value === undefined || String(value).trim() === '') return null;
    const item = document.createElement('span');
    item.className = 'assistant-document-stat assistant-document-stat-' + icon;
    item.setAttribute('aria-label', `${value} ${label}`);
    item.setAttribute('title', `${value} ${label}`);
    item.append(createDocumentIcon(document, icon));
    const text = document.createElement('span');
    text.textContent = String(value);
    item.append(text);
    return item;
}

/** Only separate a trailing English translation; preserve ordinary title qualifiers. */
export function splitDocumentTitle(value) {
    const title = String(value || '').trim();
    if (!title.endsWith(')')) return {title, subtitle: ''};
    let depth = 0;
    for (let i = title.length - 1; i >= 0; i--) {
        if (title[i] === ')') depth++;
        if (title[i] !== '(' || --depth !== 0) continue;
        const primary = title.slice(0, i).trim();
        const translation = title.slice(i + 1, -1).trim();
        if (/[À-ỹĐđ]/u.test(primary)
            && /^[\x20-\x7e\u2010-\u2015\u2018-\u201d]+$/u.test(translation)
            && (translation.match(/[a-zA-Z]{2,}/g) || []).length >= 2) {
            return {title: primary, subtitle: translation};
        }
        break;
    }
    return {title, subtitle: ''};
}

function createDocumentLink(document, label, href, className) {
    const safe = safeHref(href);
    if (!safe) return null;
    const link = document.createElement('a');
    link.className = className;
    link.textContent = label;
    link.setAttribute('href', safe);
    return link;
}

/** Render response tài liệu có cấu trúc; không phân tích dữ liệu ngược từ Markdown. */
export function renderDocumentCards(document, container, documents, message = '') {
    if (!Array.isArray(documents) || documents.length === 0) return false;
    const section = document.createElement('section');
    section.className = 'assistant-document-results';
    section.setAttribute('aria-label', 'Kết quả tài liệu');
    if (message) {
        const intro = document.createElement('p');
        intro.className = 'assistant-document-results-intro';
        intro.textContent = message;
        section.append(intro);
    }
    const list = document.createElement('div');
    list.className = 'assistant-document-results-list';
    documents.forEach(item => {
        const card = document.createElement('article');
        card.className = 'assistant-document-result-card';

        const header = document.createElement('div');
        header.className = 'assistant-document-header';
        const iconWrap = document.createElement('span');
        iconWrap.className = 'assistant-document-file-icon';
        iconWrap.append(createDocumentIcon(document, 'file'));
        header.append(iconWrap);

        const identity = document.createElement('div');
        identity.className = 'assistant-document-identity';
        const title = document.createElement('h4');
        title.className = 'assistant-document-result-title';
        const displayTitle = splitDocumentTitle(item.title || 'Tài liệu chưa đặt tên');
        const titleLink = createDocumentLink(document, displayTitle.title, item.viewUrl, 'assistant-document-title-link');
        title.setAttribute('title', item.title || displayTitle.title);
        if (titleLink) title.append(titleLink);
        else title.textContent = displayTitle.title;
        identity.append(title);

        const subtitleValue = displayTitle.subtitle;
        if (subtitleValue !== null && subtitleValue !== undefined && String(subtitleValue).trim() !== '') {
            const subtitle = document.createElement('p');
            subtitle.className = 'assistant-document-subtitle';
            subtitle.textContent = String(subtitleValue).trim();
            subtitle.setAttribute('title', String(subtitleValue).trim());
            identity.append(subtitle);
        }
        if (item.authorName !== null && item.authorName !== undefined && String(item.authorName).trim() !== '') {
            const author = document.createElement('p');
            author.className = 'assistant-document-author';
            const authorLabel = document.createElement('span');
            authorLabel.textContent = 'Tác giả: ';
            author.append(authorLabel, document.createTextNode(String(item.authorName)));
            author.setAttribute('title', String(item.authorName));
            identity.append(author);
        }
        header.append(identity);
        card.append(header);

        const badges = document.createElement('div');
        badges.className = 'assistant-document-badges';
        const category = createBadge(document, item.categoryName);
        const department = createBadge(document, item.departmentName);
        if (category) badges.append(category);
        if (department) badges.append(department);
        if (badges.children.length) card.append(badges);
        const metadata = document.createElement('div');
        metadata.className = 'assistant-document-metadata';
        const stats = document.createElement('div');
        stats.className = 'assistant-document-stats';
        const views = createStat(document, 'views', 'lượt xem', item.viewCount);
        const downloads = createStat(document, 'downloads', 'lượt tải', item.downloadCount);
        if (views) stats.append(views);
        if (downloads) stats.append(downloads);
        if (item.averageRating !== null && item.averageRating !== undefined) {
            const rating = Number(item.averageRating).toLocaleString('vi-VN', {maximumFractionDigits: 1});
            const count = item.ratingCount === null || item.ratingCount === undefined ? '' : ` (${item.ratingCount})`;
            const ratingStat = createStat(document, 'rating', 'đánh giá trên 5', rating + count);
            if (ratingStat) stats.append(ratingStat);
        }
        if (stats.children.length) metadata.append(stats);
        if (item.publishedAt !== null && item.publishedAt !== undefined && String(item.publishedAt).trim() !== '') {
            const published = document.createElement('p');
            published.className = 'assistant-document-date';
            const dateText = document.createElement('span');
            dateText.textContent = String(item.publishedAt);
            published.append(dateText);
            published.setAttribute('title', 'Ngày đăng ' + String(item.publishedAt));
            metadata.append(published);
        }
        if (metadata.children.length) card.append(metadata);

        const actions = document.createElement('div');
        actions.className = 'assistant-document-actions';
        const view = createDocumentLink(document, 'Xem tài liệu', item.viewUrl, 'assistant-document-action assistant-document-action-primary');
        const download = createDocumentLink(document, 'Tải xuống', item.downloadUrl, 'assistant-document-action assistant-document-action-secondary');
        if (download) {
            download.prepend(createDocumentIcon(document, 'downloads'));
            actions.append(download);
        }
        if (view) {
            view.append(createDocumentIcon(document, 'arrow'));
            actions.append(view);
        }
        if (actions.children.length) card.append(actions);
        list.append(card);
    });
    section.append(list);
    container.append(section);
    return true;
}
