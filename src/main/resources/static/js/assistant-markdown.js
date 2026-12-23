import { Marked } from './vendor/marked.esm.js';
import { createResponseImage } from './assistant-images.js?v=12.0';
import { chooseDocumentLayoutMode } from './assistant-adaptive-layout.js?v=11.0';
import { detectStructuredTable, prepareStreamingMarkdown, registerTableChartBridge, registerTableDiagramBridge, renderEnhancedTable } from './assistant-table.js?v=12.1';
import { analyzeTableForChart, createTableToChartPanel, disposeAllAssistantCharts, parseChartJsonBlock, renderChartCard } from './assistant-chart.js?v=10.0';
import { createMathMarkedExtensions, renderMathBlockNode, renderMathInlineNode, splitIncompleteTrailingMath } from './assistant-math.js';
import { createCodeBlockElement, createMultiFileCodeViewer, detectUnclosedTrailingCodeFence, disposeAllAssistantEditors, parseFenceMeta } from './assistant-code.js?v=10.0';
import { analyzeTableForDiagram, buildMermaidFromTable, disposeAllAssistantDiagrams, disposeDiagramCard, jsonToMermaid, renderDiagramCard, renderMermaidDiagrams } from './assistant-mermaid.js?v=10.0';
import { closeActiveRichModal } from './assistant-modal-manager.js';
import { parseKpiStripJsonBlock, parseResourcesJsonBlock, parseRoadmapJsonBlock, parseTimeSplitJsonBlock, parseWeekPlanJsonBlock, renderKpiStripCard, renderResourcesCard, renderRoadmapCard, renderTimeSplitCard, renderWeekPlanCard } from './assistant-roadmap-cards.js?v=12.8';

const mathMarked = new Marked({ gfm: true, breaks: false });
mathMarked.use({ extensions: createMathMarkedExtensions() });

registerTableChartBridge({ analyzeTableForChart, createTableToChartPanel });
registerTableDiagramBridge({ analyzeTableForDiagram, buildMermaidFromTable, renderDiagramCard, disposeDiagramCard });
export { closeActiveRichModal, disposeAllAssistantCharts, disposeAllAssistantDiagrams, disposeAllAssistantEditors, renderMermaidDiagrams };

// Markdown renderer nhỏ, không dùng innerHTML. Mọi nội dung không tin cậy được
// dựng bằng text node; chỉ liên kết http(s), anchor và đường dẫn nội bộ được phép.
function safeHref(value) {
    const href = String(value || '').trim();
    if (!href || /[\u0000-\u001f\u007f]/.test(href)) return null;
    if (href.startsWith('/') && !href.startsWith('//') && !href.includes('\\')) return href;
    if (href.startsWith('#')) return href;
    try {
        const url = new URL(href);
        return url.protocol === 'http:' || url.protocol === 'https:' ? url.href : null;
    } catch {
        return null;
    }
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

// Code block rendering & interactive Monaco workspace delegated to ./assistant-code.js (zero duplication).

function appendMarkedText(document, parent, value, sourceNumbers, onSource, escaped = false) {
    const text = String(value || '');
    if (escaped) { parent.append(document.createTextNode(text)); return; }
    const citation = /\[(\d+)\]/g;
    let start = 0;
    for (const match of text.matchAll(citation)) {
        if (match.index > start) parent.append(document.createTextNode(text.slice(start, match.index)));
        const number = Number(match[1]);
        if (sourceNumbers.has(number)) {
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'citation assistant-citation';
            button.textContent = match[0];
            button.setAttribute('aria-label', 'Mở nguồn ' + number);
            button.setAttribute('data-source-number', String(number));
            button.addEventListener('click', () => onSource(number));
            parent.append(button);
        } else parent.append(document.createTextNode(match[0]));
        start = match.index + match[0].length;
    }
    if (start < text.length) parent.append(document.createTextNode(text.slice(start)));
}

function renderMarkedInline(document, parent, tokens, sourceNumbers, onSource, mathCounter = null) {
    for (const token of tokens || []) {
        if (token.type === 'mathInline') {
            parent.append(renderMathInlineNode(document, token.latex, mathCounter));
        } else if (token.type === 'text' || token.type === 'escape') {
            const cleanedText = token.type === 'text'
                ? String(token.text || '').replace(/\*{2,}/g, '')
                : token.text;
            appendMarkedText(document, parent, cleanedText, sourceNumbers, onSource, token.escaped);
        } else if (token.type === 'strong' || token.type === 'em' || token.type === 'del') {
            const excessiveBold = token.type === 'strong' && (String(token.text || '').length > 96
                || String(token.text || '').trim().split(/\s+/).length > 14);
            const node = document.createElement(excessiveBold ? 'span' : token.type === 'strong' ? 'strong' : token.type === 'del' ? 'del' : 'em');
            if (excessiveBold) node.className = 'assistant-prose-emphasis';
            renderMarkedInline(document, node, token.tokens, sourceNumbers, onSource, mathCounter);
            parent.append(node);
        } else if (token.type === 'codespan') {
            const code = document.createElement('code');
            code.textContent = token.text;
            parent.append(code);
        } else if (token.type === 'link') {
            const href = safeHref(token.href);
            if (!href) {
                appendMarkedText(document, parent, /^[WD][1-9]\d*$/.test(token.text)
                    ? 'Nguồn không khả dụng' : token.raw, sourceNumbers, onSource, true);
                continue;
            }
            const link = document.createElement('a');
            const referenceId = /^[WD][1-9]\d*$/.test(token.text) ? token.text : null;
            if (referenceId) {
                link.className = 'assistant-resource-citation';
                link.setAttribute('data-research-source-id', referenceId);
                const sourceHost = href.startsWith('/') || href.startsWith('#')
                    ? 'EduRepo' : new URL(href).hostname.replace(/^www\./, '');
                link.textContent = `Nguồn: ${sourceHost}`;
            } else renderMarkedInline(document, link, token.tokens, sourceNumbers, onSource, mathCounter);
            link.setAttribute('href', href);
            if (/^https?:/i.test(href)) {
                link.setAttribute('target', '_blank');
                link.setAttribute('rel', 'noopener noreferrer');
            }
            parent.append(link);
        } else if (token.type === 'image') {
            if (!mathCounter.deferImages && (mathCounter.images || 0) < 6) {
                const image = createResponseImage(document, token);
                if (image) { mathCounter.images = (mathCounter.images || 0) + 1; parent.append(image); }
            }
        } else if (token.type === 'br') {
            parent.append(document.createElement('br'));
        } else {
            // Raw HTML always remains inert text, including its attributes.
            appendMarkedText(document, parent, token.raw || token.text, sourceNumbers, onSource, true);
        }
    }
}

function renderMarkedBlocks(document, container, tokens, sourceNumbers, onSource, mathCounter = { count: 0 }, renderOpts = {}) {
    const tokenList = tokens || [];
    for (let idx = 0; idx < tokenList.length; idx++) {
        const token = tokenList[idx];
        if (token.type === 'space' || token.type === 'def') continue;
        if (token.type === 'mathBlock') {
            container.append(renderMathBlockNode(document, token.latex, mathCounter));
        } else if (token.type === 'paragraph' && token.tokens?.some(part => part.type === 'image')) {
            const imageTokens = token.tokens.filter(part => part.type === 'image');
            const textTokens = token.tokens.filter(part => part.type !== 'image');
            const gallery = document.createElement('span');
            gallery.className = 'assistant-media-gallery';
            renderMarkedInline(document, gallery, imageTokens, sourceNumbers, onSource, mathCounter);
            if (textTokens.some(part => String(part.raw || part.text || '').trim())) {
                const row = document.createElement('div'); row.className = 'assistant-media-row';
                const paragraph = document.createElement('p');
                renderMarkedInline(document, paragraph, textTokens, sourceNumbers, onSource, mathCounter);
                row.append(paragraph, gallery); container.append(row);
            } else if (gallery.children.length) container.append(gallery);
        } else if (token.type === 'paragraph' || token.type === 'heading') {
            const node = document.createElement(token.type === 'heading' ? `h${Math.min(6, token.depth)}` : 'p');
            renderMarkedInline(document, node, token.tokens, sourceNumbers, onSource, mathCounter);
            container.append(node);
        } else if (token.type === 'text') {
            renderMarkedInline(document, container, token.tokens || mathMarked.Lexer.lexInline(token.text), sourceNumbers, onSource, mathCounter);
        } else if (token.type === 'code') {
            const langKey = String(token.lang || '').trim().toLowerCase();
            if (langKey === 'kpi-strip' || langKey === 'metrics') {
                try {
                    const kpiSpec = parseKpiStripJsonBlock(token.text);
                    if (kpiSpec) {
                        const kpiCard = renderKpiStripCard(document, kpiSpec);
                        if (kpiCard) {
                            container.append(kpiCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if kpi-strip JSON invalid
                }
            }
            if (langKey === 'week-plan' || langKey === 'weekplan') {
                try {
                    const weekSpec = parseWeekPlanJsonBlock(token.text);
                    if (weekSpec) {
                        const weekCard = renderWeekPlanCard(document, weekSpec);
                        if (weekCard) {
                            container.append(weekCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if week-plan JSON invalid
                }
            }
            if (langKey === 'roadmap') {
                try {
                    const roadmapSpec = parseRoadmapJsonBlock(token.text);
                    if (roadmapSpec) {
                        const roadmapCard = renderRoadmapCard(document, roadmapSpec);
                        if (roadmapCard) {
                            container.append(roadmapCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if roadmap JSON invalid
                }
            }
            if (langKey === 'resources') {
                try {
                    const resourcesSpec = parseResourcesJsonBlock(token.text);
                    if (resourcesSpec) {
                        const resourcesCard = renderResourcesCard(document, resourcesSpec);
                        if (resourcesCard) {
                            container.append(resourcesCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if resources JSON invalid
                }
            }
            if (langKey === 'time-split' || langKey === 'timesplit') {
                try {
                    const timeSplitSpec = parseTimeSplitJsonBlock(token.text);
                    if (timeSplitSpec) {
                        const timeSplitCard = renderTimeSplitCard(document, timeSplitSpec);
                        if (timeSplitCard) {
                            container.append(timeSplitCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if time-split JSON invalid
                }
            }
            if (langKey === 'chart' || langKey === 'echarts') {
                try {
                    const chartSpec = parseChartJsonBlock(token.text);
                    if (chartSpec) {
                        const chartCard = renderChartCard(document, chartSpec, {
                            renderTableFallback: renderEnhancedTable,
                        });
                        if (chartCard) {
                            container.append(chartCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if chart JSON invalid
                }
            }
            if (!renderOpts.isStreaming && (langKey === 'diagram' || langKey === 'diagram-json')) {
                try {
                    const mermaidSrc = jsonToMermaid(token.text);
                    if (mermaidSrc) {
                        let parsedTitle = '';
                        try { parsedTitle = String(JSON.parse(token.text)?.title || ''); } catch {}
                        const diagramCard = renderDiagramCard(document, mermaidSrc, {
                            title: parsedTitle,
                        });
                        if (diagramCard) {
                            container.append(diagramCard);
                            continue;
                        }
                    }
                } catch {
                    // Fallback safely to code block if diagram JSON invalid
                }
            }
            if (langKey === 'csv' || langKey === 'tsv' || langKey === 'table') {
                try {
                    const detected = detectStructuredTable(token.text);
                    if (detected) {
                        container.append(renderEnhancedTable(document, {
                            headers: detected.headers,
                            rows: detected.rows,
                            schema: detected.schema || null,
                        }));
                        continue;
                    }
                } catch {
                    // Fallback to safe code block if table parsing fails
                }
            }
            // Multi-file Tabbed Code Viewer when >= 2 consecutive code blocks have explicit filenames
            const firstMeta = parseFenceMeta(token.lang);
            if (!renderOpts.isStreaming && firstMeta.filename && firstMeta.lang !== 'mermaid') {
                const fileGroup = [{ filename: firstMeta.filename, langInfo: token.lang, lines: token.text.replace(/\n$/, '').split('\n') }];
                let look = idx + 1;
                while (look < tokenList.length) {
                    if (tokenList[look].type === 'space') { look++; continue; }
                    if (tokenList[look].type === 'code') {
                        const nextMeta = parseFenceMeta(tokenList[look].lang);
                        if (nextMeta.filename && !['chart', 'echarts', 'csv', 'tsv', 'table', 'mermaid', 'diagram', 'diagram-json', 'roadmap', 'resources', 'time-split', 'timesplit', 'kpi-strip', 'metrics', 'week-plan', 'weekplan'].includes(nextMeta.lang)) {
                            fileGroup.push({
                                filename: nextMeta.filename,
                                langInfo: tokenList[look].lang,
                                lines: tokenList[look].text.replace(/\n$/, '').split('\n'),
                            });
                            idx = look;
                            look++;
                            continue;
                        }
                    }
                    break;
                }
                if (fileGroup.length >= 2) {
                    container.append(createMultiFileCodeViewer(document, fileGroup));
                    continue;
                }
            }
            container.append(createCodeBlockElement(
                document,
                token.lang,
                token.text.replace(/\n$/, '').split('\n'),
                { isStreaming: Boolean(renderOpts.isStreaming && idx === tokenList.length - 1) }
            ));
        } else if (token.type === 'hr') {
            container.append(document.createElement('hr'));
        } else if (token.type === 'blockquote') {
            const quote = document.createElement('blockquote');
            renderMarkedBlocks(document, quote, token.tokens, sourceNumbers, onSource, mathCounter);
            container.append(quote);
        } else if (token.type === 'list') {
            const list = document.createElement(token.ordered ? 'ol' : 'ul');
            if (token.ordered && Number(token.start) > 1) list.setAttribute('start', String(token.start));
            const tasks = [];
            const taskRows = [];
            for (const item of token.items || []) {
                const li = document.createElement('li');
                if (item.task) {
                    li.className = 'assistant-checklist-item';
                    const checkbox = document.createElement('input');
                    checkbox.type = 'checkbox';
                    checkbox.checked = !!item.checked;
                    checkbox.setAttribute('aria-label', item.text.replace(/^\[[ xX]\]\s*/, '').slice(0, 180));
                    li.setAttribute('data-checked', checkbox.checked ? 'true' : 'false');
                    const textWrap = document.createElement('span');
                    textWrap.className = 'assistant-checklist-text';
                    renderMarkedBlocks(document, textWrap, item.tokens, sourceNumbers, onSource, mathCounter);
                    li.append(checkbox, textWrap);
                    li.addEventListener('click', (event) => {
                        if (event.target === checkbox || event.target.closest('a, button, input, label')) return;
                        const sel = document.defaultView?.getSelection?.();
                        if (sel && String(sel).trim().length > 0) return;
                        checkbox.click();
                    });
                    tasks.push(checkbox);
                    taskRows.push({ li, checkbox });
                } else {
                    renderMarkedBlocks(document, li, item.tokens, sourceNumbers, onSource, mathCounter);
                }
                list.append(li);
            }
            if (tasks.length) {
                list.className = 'assistant-checklist';
                const card = document.createElement('section');
                card.className = 'assistant-checklist-card';
                card.setAttribute('aria-label', 'Danh sách mục tiêu cần hoàn thành');
                const summary = document.createElement('div');
                summary.className = 'assistant-checklist-progress';
                const header = document.createElement('div');
                header.className = 'assistant-checklist-header';
                const label = document.createElement('span');
                label.className = 'assistant-checklist-count';
                const pctEl = document.createElement('span');
                pctEl.className = 'assistant-checklist-pct';
                header.append(label, pctEl);
                const progressTrack = document.createElement('div');
                progressTrack.className = 'assistant-checklist-track';
                progressTrack.setAttribute('role', 'progressbar');
                progressTrack.setAttribute('aria-valuemin', '0');
                progressTrack.setAttribute('aria-valuemax', '100');
                const progressFill = document.createElement('div');
                progressFill.className = 'assistant-checklist-fill';
                progressTrack.append(progressFill);
                const update = () => {
                    let done = 0;
                    for (const row of taskRows) {
                        const checked = !!row.checkbox.checked;
                        if (checked) done++;
                        row.li.setAttribute('data-checked', checked ? 'true' : 'false');
                    }
                    const pct = Math.round(done * 100 / tasks.length);
                    label.textContent = `Tiến độ mục tiêu (${done}/${tasks.length})`;
                    pctEl.textContent = `${pct}%`;
                    progressTrack.setAttribute('aria-valuenow', String(pct));
                    progressFill.style.width = `${pct}%`;
                };
                update();
                summary.append(header, progressTrack);
                list.addEventListener('change', update);
                // Keep summary as immediate previousElementSibling of list for checklist persistence status hook
                card.append(summary, list);
                container.append(card);
            } else {
                container.append(list);
            }
        } else if (token.type === 'table') {
            try {
                container.append(renderEnhancedTable(document, {
                    headers: token.header || [],
                    rows: token.rows || [],
                    aligns: token.align || [],
                    renderCellContent: (node, cell) => renderMarkedInline(document, node, cell.tokens, sourceNumbers, onSource, mathCounter),
                }));
            } catch {
                const fallback = document.createElement('pre');
                fallback.textContent = token.raw || '';
                container.append(fallback);
            }
        } else {
            const text = document.createElement('p');
            text.textContent = token.raw || token.text || '';
            container.append(text);
        }
    }
}

function cleanProseSegment(segment) {
    let s = segment;
    // 1. Chuyển chuỗi "\n" bị thoát nhầm từ phản hồi AI thành xuống dòng thực tế
    s = s.replace(/\\n(?=\s*(?:[-*•]|\d+\.|#{1,6}\s|[A-ZÀ-Ỹ]))/g, '\n');
    // 2. Xóa hoàn toàn các chuỗi ký tự đánh dấu rỗng hoặc rác (****, ** **, ____, __ __)
    s = s.replace(/\*{4,}/g, '');
    s = s.replace(/_{4,}/g, '');
    s = s.replace(/\*\*\s*\*\*/g, '');
    s = s.replace(/__\s*__/g, '');
    // Chỉ trim khoảng trắng bên trong từng cặp **...** cân bằng (không nhảy qua chữ thường giữa 2 cụm in đậm)
    s = s.replace(/\*\*([^*\n]+?)\*\*/g, (_, inner) => {
        const t = inner.trim();
        return t ? `**${t}**` : '';
    });
    // 3. Thay "--" đứng giữa câu bằng dấu gạch ngang đẹp "—" (không đụng cờ CLI như --help)
    s = s.replace(/(\s)--(\s)/g, '$1—$2');
    // 5. Loại bỏ các ký tự ** hoặc __ bị lẻ (không có cặp đóng/mở) trên từng dòng
    const stars = s.match(/\*\*/g);
    if (stars && stars.length % 2 === 1) {
        s = s.replace(/\*\*(?!.*\*\*)/, '');
    }
    const underscores = s.match(/(?:^|\s)__(?=\S)|(?<=\S)__(?=\s|$|[.,;:!?])/g);
    if (underscores && underscores.length % 2 === 1) {
        s = s.replace(/__(?!.*__)/, '');
    }
    return s;
}

function normalizeMarkdownForDisplay(rawText) {
    let pre = String(rawText || '').replace(/\r\n?/g, '\n');
    // Repair malformed inline/duplicate visual JSON fences (e.g. ```resources {"items":[...]} or ```resources ```resources {...})
    pre = pre.replace(/(```+)(roadmap|resources|time-split|timesplit|kpi-strip|week-plan)[ \t]+\1\2\b/gi, '$1$2');
    pre = pre.replace(/(```+)(roadmap|resources|time-split|timesplit|kpi-strip|week-plan)[ \t]+(\{[^\n]+\})(?:[ \t]*```+)?/gi,
        (_, _ticks, lang, jsonPayload) => `\n\`\`\`${lang.toLowerCase()}\n${jsonPayload.trim()}\n\`\`\`\n`);
    pre = pre.replace(/([^\n#])[ \t]+(#{2,4}[ \t]+(?:\d+\.|Quý|Tháng|Tuần|Giai đoạn|Dự án|Định hướng|Checklist|Phân bổ|Tổng quan|Khóa học))/g, '$1\n\n$2');
    pre = pre.replace(/^(#{2,4}[ \t]+\d+\.\s*Checklist mục tiêu)\s+sau\s+(theo từng giai đoạn\b)/gim, '$1 $2');
    const lines = pre.split('\n');
    let inFence = false;
    let inMathBlock = false;
    const out = [];
    for (let rawLine of lines) {
        if (/^\s*(?:```|~~~)/.test(rawLine)) {
            inFence = !inFence;
            out.push(rawLine);
            continue;
        }
        if (inFence) {
            out.push(rawLine);
            continue;
        }
        // Bảo toàn nguyên văn các khối công thức toán học nhiều dòng ($$...$$, \[...\], \begin{...})
        const trimmedRaw = rawLine.trim();
        if (!inMathBlock && (trimmedRaw === '$$' || trimmedRaw === '\\[' || /^\\begin\{(?:equation|align|aligned|gather|gathered|matrix|pmatrix|bmatrix|vmatrix|cases|array|split)/.test(trimmedRaw))) {
            inMathBlock = true;
            out.push(rawLine);
            continue;
        }
        if (inMathBlock) {
            out.push(rawLine);
            if (trimmedRaw === '$$' || trimmedRaw === '\\]' || /^\\end\{/.test(trimmedRaw) || trimmedRaw.endsWith('$$') || trimmedRaw.endsWith('\\]')) {
                inMathBlock = false;
            }
            continue;
        }
        // Bỏ qua dòng trang trí rác kiểu "----" hoặc "====" hoặc "____" đứng lẻ không phải bảng
        // (vẫn giữ nguyên "---" chuẩn Markdown làm đường phân cách đẹp <hr>)
        if (/^\s*(?:--|\*{4,}|_{4,}|={4,}|~{4,})\s*$/.test(rawLine)) {
            continue;
        }
        // Giữ nguyên inline `code` và biểu thức LaTeX ($...$, $$...$$, \(...\), \[...\]) khi làm sạch văn bản thường
        const parts = rawLine.split(/(`[^`]*`|\$\$[^$\n]+\$\$|\\\([^)\n]+\\\)|\\\[[^\]\n]+\\\]|(?<!\\)\$[^$\n]+(?<!\\)\$)/g);
        let cleaned = parts.map((part, idx) => (idx % 2 === 1 ? part : cleanProseSegment(part))).join('');

        // Làm đẹp bài học Mentor: tiêu đề Tuần/Phần, mục bài học, link nội bộ (/view/ID#page=N), và lựa chọn trắc nghiệm
        const trimmedLine = cleaned.trim();
        if (/^Tuần\s+\d+\s*\|\s*Phần\s+\d+\/\d+\s*:/i.test(trimmedLine)) {
            out.push(`### ${trimmedLine}`);
            continue;
        }
        if (/^(?:Mục tiêu bài học|Giải thích lý thuyết[^:]*|Ví dụ thực tế|Đoạn mã minh họa[^:]*|Bài tập thực hành[^:]*|Câu hỏi kiểm tra nhanh|Nguồn tham khảo và ghi chú)\s*:$/i.test(trimmedLine)) {
            out.push(`#### ${trimmedLine.replace(/:$/, '')}`);
            continue;
        }
        // Tách "Lưu ý:" bị dính cuối dòng nguồn tham khảo sang blockquote gọn đẹp
        let trailingNote = null;
        const noteIdx = cleaned.indexOf(' Lưu ý:');
        if (noteIdx > 15 && /\/(?:view|repository)\/\d+/.test(cleaned.slice(0, noteIdx))) {
            trailingNote = cleaned.slice(noteIdx + 1).trim();
            cleaned = cleaned.slice(0, noteIdx).trimEnd();
        }
        // Biến "Tên tài liệu (/view/300#page=25)" thành link Markdown bấm được kèm nhãn trang
        cleaned = cleaned.replace(
            /^(\s*(?:[-*]\s+)?)([^[\n()]{4,180}?)\s*\((\/(?:view|repository)\/\d+(?:#page=(\d+))?)\)\s*$/,
            (_, prefix, label, url, page) => {
                const pageTag = page ? ` · Trang ${page}` : '';
                return `${prefix}[${label.trim()}${pageTag}](${url})`;
            }
        );
        // Biến các đường dẫn (/view/300#page=25) còn sót trong câu thành link bấm được
        cleaned = cleaned.replace(
            /(?<!\])\((\/(?:view|repository)\/\d+(?:#page=(\d+))?)\)/g,
            (_, url, page) => `([Xem tài liệu${page ? ` · Trang ${page}` : ''}](${url}))`
        );
        // Tách đáp án trắc nghiệm bị dính chung 1 dòng: "a) ... b) ... c) ... d) ..."
        if (/\ba\)\s+\S+/.test(cleaned) && /\bb\)\s+\S+/.test(cleaned)) {
            cleaned = cleaned.replace(/\s+([a-d]\))\s+/gi, '\n  - **$1** ');
        }
        // Làm nổi bật dòng Đáp án
        if (/^\s*[-*]\s*Đáp án\s*:/i.test(cleaned)) {
            cleaned = cleaned.replace(/^(\s*[-*]\s*)(Đáp án\s*:)\s*(.+)$/i, '\n> **$2** `$3`');
        }
        // Làm gọn dấu phẩy lặp ",,"
        cleaned = cleaned.replace(/,{2,}/g, ',');

        out.push(cleaned);
        if (trailingNote) {
            out.push('');
            out.push(`> **Lưu ý:** ${trailingNote.replace(/^Lưu ý:\s*/i, '')}`);
        }
    }
    return out.join('\n');
}

/**
 * Nhận diện phản hồi xuất bản tài liệu từ chatbot (PrivateChatService) để hiển thị Document Upload Card
 * với ảnh bìa lớn, chuyên ngành, trạng thái, tóm tắt và nút Xem chi tiết / Chỉnh sửa (lưu bền cả khi tải lại lịch sử).
 */
function tryRenderUploadCard(document, container, rawText) {
    const text = String(rawText || '').replace(/\r\n?/g, '\n').trim();
    const linkMatch = text.match(/\[Mở trang chi tiết tài liệu #(\d+) trên kho học liệu[^\]]*\]\((\/repository\/\d+)\)/);
    if (!linkMatch) return false;
    const docId = Number(linkMatch[1]);
    const viewUrl = safeHref(linkMatch[2]);
    if (!Number.isSafeInteger(docId) || docId <= 0 || !viewUrl) return false;

    const titleMatch = text.match(/\*\*([^\n*]{2,200})\*\*\s*\(`#\d+`\)/);
    const majorMatch = text.match(/\|\s*Chuyên ngành\s*\|\s*([^|\n]+)\s*\|/);
    const catMatch = text.match(/\|\s*Danh mục\s*\|\s*([^|\n]+)\s*\|/);
    const authorMatch = text.match(/\|\s*Tác giả\s*\|\s*([^|\n]+)\s*\|/);
    const classifMatch = text.match(/\|\s*Phân loại\s*\|\s*([^|\n]+)\s*\|/);
    const ragMatch = text.match(/\|\s*Chỉ mục RAG\s*\|\s*([^|\n]+)\s*\|/);
    const summaryMatch = text.match(/^>\s*\*\*Tóm tắt:\*\*\s*(.+)$/m);
    const kwMatch = text.match(/^\*\*Từ khóa:\*\*\s*(.+)$/m);

    const card = document.createElement('section');
    card.className = 'assistant-upload-card';
    card.setAttribute('aria-label', 'Thẻ tài liệu đã tải lên');

    const top = document.createElement('div');
    top.className = 'assistant-upload-card-top';

    const cover = document.createElement('img');
    cover.className = 'assistant-upload-card-cover';
    cover.src = `/repository/${docId}/cover`;
    cover.alt = `Ảnh bìa tài liệu #${docId}`;
    cover.loading = 'lazy';
    top.append(cover);

    const info = document.createElement('div');
    info.className = 'assistant-upload-card-info';

    const badges = document.createElement('div');
    badges.className = 'assistant-upload-card-badges';
    const statusBadge = document.createElement('span');
    statusBadge.className = 'assistant-upload-badge is-published';
    statusBadge.textContent = `Đã xuất bản · #${docId}`;
    badges.append(statusBadge);
    if (majorMatch) {
        const mBadge = document.createElement('span');
        mBadge.className = 'assistant-upload-badge is-major';
        mBadge.textContent = majorMatch[1].trim();
        badges.append(mBadge);
    }
    info.append(badges);

    const titleEl = document.createElement('h4');
    titleEl.className = 'assistant-upload-card-title';
    titleEl.textContent = titleMatch ? titleMatch[1].trim() : `Tài liệu #${docId}`;
    info.append(titleEl);

    const metaParts = [];
    if (authorMatch) metaParts.push(`Tác giả: ${authorMatch[1].trim()}`);
    if (catMatch) metaParts.push(`Danh mục: ${catMatch[1].trim()}`);
    if (classifMatch) metaParts.push(classifMatch[1].replace(/`/g, '').trim());
    if (metaParts.length > 0) {
        const metaEl = document.createElement('p');
        metaEl.className = 'assistant-upload-card-meta';
        metaEl.textContent = metaParts.join(' · ');
        info.append(metaEl);
    }
    if (ragMatch) {
        const ragEl = document.createElement('p');
        ragEl.className = 'assistant-upload-card-rag';
        ragEl.textContent = `Chỉ mục RAG: ${ragMatch[1].replace(/`/g, '').trim()}`;
        info.append(ragEl);
    }

    top.append(info);
    card.append(top);

    if (summaryMatch) {
        const sumEl = document.createElement('p');
        sumEl.className = 'assistant-upload-card-summary';
        sumEl.textContent = summaryMatch[1].trim();
        card.append(sumEl);
    }
    if (kwMatch) {
        const kwEl = document.createElement('p');
        kwEl.className = 'assistant-upload-card-keywords';
        kwEl.textContent = `Từ khóa: ${kwMatch[1].trim()}`;
        card.append(kwEl);
    }

    const actions = document.createElement('div');
    actions.className = 'assistant-upload-card-actions';
    const viewBtn = document.createElement('a');
    viewBtn.className = 'assistant-upload-action is-primary';
    viewBtn.href = viewUrl;
    viewBtn.textContent = 'Xem chi tiết tài liệu ↗';
    const editBtn = document.createElement('a');
    editBtn.className = 'assistant-upload-action';
    editBtn.href = `/documents/${docId}/edit`;
    editBtn.textContent = 'Chỉnh sửa metadata';
    actions.append(viewBtn, editBtn);
    card.append(actions);

    container.append(card);
    return true;
}

/** Render Markdown once from complete text; supports streaming-safe mode when options.streaming is true. */
export function renderMarkdown(document, container, text, sourceNumbers = new Set(), onSource = () => {}, options = {}) {
    if (options && options.streaming) {
        return renderStreamingMarkdown(document, container, text, sourceNumbers, onSource, options);
    }
    if (tryRenderUploadCard(document, container, text)) return;
    const catalog = parseCatalogMarkdown(text);
    if (catalog && renderDocumentCards(document, container, catalog.documents, catalog.message)) return;
    const normalized = normalizeMarkdownForDisplay(text);
    renderMarkedBlocks(document, container, mathMarked.lexer(normalized), sourceNumbers, onSource, { count: 0 }, { isStreaming: Boolean(options?._innerStreaming) });
    if (!options?._innerStreaming) {
        groupStagedChecklistCards(document, container);
    }
}

function parseChecklistStageLabel(rawText, index) {
    const clean = String(rawText || '').replace(/\s+/g, ' ').trim();
    const compactMonths = (range) => range
        .replace(/Tháng\s*/gi, 'T')
        .replace(/\s*[–—-]\s*/g, '–')
        .trim();

    // e.g. "Quý 1 (Tháng 1–3): Nền tảng" or "Giai đoạn 1 (Tháng 1–3) — Nền tảng"
    let m = clean.match(/^(Quý\s*\d+|Q\d+|Giai đoạn\s*\d+)\s*(?:\(([^)]+)\))?\s*(?:[:–—-]\s*(.*))?$/i);
    if (m) {
        const badge = m[1].replace(/^Q(\d+)$/i, 'Quý $1').replace(/\s+/g, ' ').trim();
        const periodRange = (m[2] || '').trim();
        const title = (m[3] || '').trim() || badge;
        const tabLabel = periodRange ? `${badge} · ${compactMonths(periodRange)}` : badge;
        return { badge, periodRange, title, tabLabel };
    }

    // e.g. "Tháng 1: Nền tảng Python" or "Tháng 1–2: Nền tảng"
    m = clean.match(/^(Tháng\s*\d+(?:\s*[–—-]\s*\d+)?|Tuần\s*\d+(?:\s*[–—-]\s*\d+)?)\s*(?:[:–—-]\s*(.*))?$/i);
    if (m) {
        const badge = m[1].replace(/\s*[–—-]\s*/g, '–').replace(/\s+/g, ' ').trim();
        const title = (m[2] || '').trim() || badge;
        return { badge, periodRange: '', title, tabLabel: badge };
    }

    const fallbackBadge = `Giai đoạn ${index + 1}`;
    const shortTab = clean.length > 22 ? `${clean.slice(0, 21).trim()}…` : clean;
    return { badge: fallbackBadge, periodRange: '', title: clean || fallbackBadge, tabLabel: shortTab || fallbackBadge };
}

function isStageHeadingCandidate(node) {
    if (!node) return false;
    const tag = node.tagName;
    if (tag === 'H3' || tag === 'H4') return true;
    if (tag === 'P') {
        const text = (node.textContent || '').replace(/\s+/g, ' ').trim();
        return text.length > 0 && text.length <= 120
            && /^(?:Quý\s*\d+|Q\d+|Tháng\s*\d+|Giai đoạn\s*\d+|Tuần\s*\d+)\b/i.test(text);
    }
    return false;
}

function formatChecklistStageHeading(rawText, index) {
    const parsed = parseChecklistStageLabel(rawText, index);
    const hasDistinctTitle = parsed.title && parsed.title.toLowerCase() !== parsed.badge.toLowerCase();
    if (parsed.periodRange) {
        return hasDistinctTitle
            ? `${parsed.badge} (${parsed.periodRange}) — ${parsed.title}`
            : `${parsed.badge} — ${parsed.periodRange}`;
    }
    return hasDistinctTitle ? `${parsed.badge} — ${parsed.title}` : parsed.badge;
}

function inferChecklistBoardTitle(firstHeadingEl, container) {
    const prev = firstHeadingEl?.previousElementSibling;
    const prevText = prev && /^H[1-3]$/.test(prev.tagName) ? (prev.textContent || '').trim() : '';
    const scopeText = `${prevText} ${(container?.textContent || '').slice(0, 260)}`;
    const yearMatch = prevText.match(/năm\s*(20\d{2})/i) || scopeText.match(/năm\s*(20\d{2})/i);
    if (yearMatch) return `Tiến độ mục tiêu năm ${yearMatch[1]}`;
    const monthsMatch = prevText.match(/(\d+)\s*tháng/i);
    if (monthsMatch) return `Tiến độ mục tiêu ${monthsMatch[1]} tháng`;
    return 'Tiến độ mục tiêu';
}

/**
 * Group consecutive `[stage heading + checklist card]` runs (e.g. Quý 1..4 / Tháng 1..12)
 * into a single clean minimal milestone board with one unified green progress bar at top
 * and flat quarter/month sub-sections underneath.
 * Preserves DOM checkbox order and `.assistant-checklist` previousElementSibling contract
 * so checklist persistence (`PATCH .../checklist/{taskIndex}`) continues to work identically.
 */
function groupStagedChecklistCards(document, container) {
    if (!container || !container.children || container.children.length < 4) return;
    const children = [...container.children];
    let i = 0;
    while (i < children.length) {
        const run = [];
        let cursor = i;
        while (cursor < children.length) {
            const head = children[cursor];
            if (!isStageHeadingCandidate(head)) break;
            let nextIdx = cursor + 1;
            let introEl = null;
            if (nextIdx < children.length
                && children[nextIdx].tagName === 'P'
                && !isStageHeadingCandidate(children[nextIdx])
                && nextIdx + 1 < children.length
                && children[nextIdx + 1].classList?.contains('assistant-checklist-card')) {
                introEl = children[nextIdx];
                nextIdx += 1;
            }
            const cardEl = children[nextIdx];
            if (!cardEl || !cardEl.classList?.contains('assistant-checklist-card')) break;
            run.push({ head, introEl, cardEl });
            cursor = nextIdx + 1;
        }

        if (run.length < 2) {
            i += 1;
            continue;
        }

        const board = document.createElement('section');
        board.className = 'assistant-checklist-board';
        board.setAttribute('aria-label', 'Tiến độ mục tiêu theo từng giai đoạn');

        const boardHead = document.createElement('div');
        boardHead.className = 'assistant-checklist-board-head';

        const headTop = document.createElement('div');
        headTop.className = 'assistant-checklist-board-top';
        const boardTitle = document.createElement('span');
        boardTitle.className = 'assistant-checklist-board-title';
        boardTitle.textContent = inferChecklistBoardTitle(run[0].head, container);

        const totalPct = document.createElement('span');
        totalPct.className = 'assistant-checklist-board-pct';
        headTop.append(boardTitle, totalPct);

        const totalTrack = document.createElement('div');
        totalTrack.className = 'assistant-checklist-track';
        totalTrack.setAttribute('role', 'progressbar');
        totalTrack.setAttribute('aria-valuemin', '0');
        totalTrack.setAttribute('aria-valuemax', '100');
        const totalFill = document.createElement('div');
        totalFill.className = 'assistant-checklist-fill';
        totalTrack.append(totalFill);

        const stagesWrap = document.createElement('div');
        stagesWrap.className = 'assistant-checklist-board-stages';

        const allCheckboxes = [];

        run.forEach(({ head, introEl, cardEl }, stageIdx) => {
            cardEl.classList.add('assistant-checklist-stage');
            cardEl.setAttribute('data-stage-index', String(stageIdx));

            const summary = cardEl.querySelector('.assistant-checklist-progress');
            if (summary) {
                summary.replaceChildren();
                const stageHeading = document.createElement('h4');
                stageHeading.className = 'assistant-checklist-stage-heading';
                stageHeading.textContent = formatChecklistStageHeading(head.textContent, stageIdx);
                summary.append(stageHeading);
                if (introEl) {
                    introEl.classList.add('assistant-checklist-stage-intro');
                    summary.append(introEl);
                }
            }

            const checkboxes = [...cardEl.querySelectorAll('.assistant-checklist-item input[type="checkbox"]')];
            allCheckboxes.push(...checkboxes);
        });

        const updateBoardSummary = () => {
            const grandTotal = allCheckboxes.length;
            let grandDone = 0;
            for (const cb of allCheckboxes) {
                if (cb.checked) grandDone += 1;
            }
            const pct = grandTotal > 0 ? Math.round((grandDone * 100) / grandTotal) : 0;
            totalPct.textContent = `${pct}%`;
            totalTrack.setAttribute('aria-valuenow', String(pct));
            totalFill.style.width = `${pct}%`;
            board.classList.toggle('is-all-complete', grandTotal > 0 && grandDone === grandTotal);
        };

        boardHead.append(headTop, totalTrack);
        board.append(boardHead, stagesWrap);

        // Insert board in place of the first heading, then move each stage section into stagesWrap
        container.insertBefore(board, run[0].head);
        for (const { head, cardEl } of run) {
            head.remove();
            stagesWrap.append(cardEl);
        }

        updateBoardSummary();
        board.addEventListener('change', updateBoardSummary);

        i = cursor;
    }
}

export { prepareStreamingMarkdown };

const streamingLayouts = new WeakMap();

function getRichCardStreamingHint(type, stopped = false) {
    if (type === 'roadmap') {
        return stopped
            ? 'Lộ trình học chưa hoàn thành do đã dừng tạo câu trả lời.'
            : 'Đang dựng lộ trình học…';
    }
    if (type === 'resources') {
        return stopped
            ? 'Danh sách khóa học & giáo trình chưa hoàn thành do đã dừng tạo câu trả lời.'
            : 'Đang tải danh sách khóa học & giáo trình…';
    }
    if (type === 'time-split') {
        return stopped
            ? 'Biểu đồ phân bổ thời gian chưa hoàn thành do đã dừng tạo câu trả lời.'
            : 'Đang tạo biểu đồ phân bổ thời gian…';
    }
    return stopped
        ? 'Thẻ nội dung chưa hoàn thành do đã dừng tạo câu trả lời.'
        : 'Đang dựng nội dung trực quan…';
}

/** Keep completed blocks mounted. Only the changing tail is rendered again. */
export function updateStreamingMarkdown(document, container, text, sourceNumbers = new Set(), onSource = () => {}) {
    const prepared = prepareStreamingMarkdown(text);
    const math = splitIncompleteTrailingMath(prepared.safeMarkdown);
    const { hasUnclosedFence } = detectUnclosedTrailingCodeFence(math.safeMarkdown);
    const tokens = mathMarked.lexer(normalizeMarkdownForDisplay(math.safeMarkdown))
        .filter(token => token.type !== 'space' && token.type !== 'def');
    let state = streamingLayouts.get(container);
    if (!state) { container.replaceChildren(); state = { blocks: [], notice: null }; }
    if (state.notice) {
        state.notice.remove();
        state.notice = null;
    }
    let common = 0;
    while (common < tokens.length && common < state.blocks.length
        && state.blocks[common].raw === tokens[common].raw
        && state.blocks[common].unfinished === (hasUnclosedFence && common === tokens.length - 1)) common++;
    for (const entry of state.blocks.splice(common)) entry.node.remove();
    const counter = { count: state.blocks.at(-1)?.mathEnd || 0, images: state.blocks.at(-1)?.imageEnd || 0, deferImages: true };
    for (let index = common; index < tokens.length; index++) {
        const node = document.createElement('div');
        node.className = 'assistant-stream-block';
        const unfinished = hasUnclosedFence && index === tokens.length - 1;
        renderMarkedBlocks(document, node, [tokens[index]], sourceNumbers, onSource, counter, { isStreaming: unfinished });
        container.append(node);
        state.blocks.push({ raw: tokens[index].raw, node, unfinished, mathEnd: counter.count, imageEnd: counter.images || 0 });
    }
    if (prepared.hasIncompleteRichCard) {
        const notice = document.createElement('p');
        notice.className = 'assistant-table-streaming-hint';
        notice.setAttribute('role', 'status');
        notice.textContent = getRichCardStreamingHint(prepared.incompleteRichCardType, false);
        container.append(notice);
        state.notice = notice;
    }
    streamingLayouts.set(container, state);
}

/**
 * Streaming-safe Markdown renderer: renders all complete blocks/tables/charts/formulas/code cleanly
 * without flashing broken pipe syntax, incomplete chart/rich-card JSON, broken red LaTeX, or premature Monaco init.
 */
export function renderStreamingMarkdown(document, container, text, sourceNumbers = new Set(), onSource = () => {}, options = {}) {
    const {
        safeMarkdown: afterStruct,
        hasIncompleteTable,
        hasIncompleteChart,
        hasIncompleteRichCard,
        incompleteRichCardType,
    } = prepareStreamingMarkdown(text);
    const { safeMarkdown, hasIncompleteMath, trailingFragment } = splitIncompleteTrailingMath(afterStruct);
    const { hasUnclosedFence } = detectUnclosedTrailingCodeFence(safeMarkdown);

    if (safeMarkdown.trim()) {
        renderMarkdown(document, container, safeMarkdown, sourceNumbers, onSource, { _innerStreaming: hasUnclosedFence });
    }
    if (hasIncompleteMath && options.stopped && trailingFragment.trim()) {
        const rawKeep = document.createElement('pre');
        rawKeep.className = 'assistant-math-source';
        const code = document.createElement('code');
        code.textContent = trailingFragment.trim();
        rawKeep.append(code);
        container.append(rawKeep);
    }
    if (hasIncompleteTable || hasIncompleteChart || hasIncompleteRichCard || hasIncompleteMath || (hasUnclosedFence && options.stopped)) {
        const notice = document.createElement('p');
        notice.className = 'assistant-table-streaming-hint';
        notice.setAttribute('role', 'status');
        if (hasIncompleteMath) {
            notice.textContent = options.stopped
                ? 'Công thức chưa hoàn thành do đã dừng tạo câu trả lời.'
                : 'Đang nhận công thức toán học…';
        } else if (hasIncompleteRichCard) {
            notice.textContent = getRichCardStreamingHint(incompleteRichCardType, Boolean(options.stopped));
        } else if (hasIncompleteChart) {
            notice.textContent = options.stopped
                ? 'Dữ liệu biểu đồ chưa hoàn thành do đã dừng tạo câu trả lời.'
                : 'Đang nhận dữ liệu biểu đồ…';
        } else if (hasUnclosedFence && options.stopped) {
            notice.textContent = 'Đoạn mã chưa hoàn thành do đã dừng tạo câu trả lời.';
        } else {
            notice.textContent = options.stopped
                ? 'Bảng dữ liệu chưa hoàn thành do đã dừng tạo câu trả lời.'
                : 'Đang nhận thêm hàng dữ liệu bảng…';
        }
        container.append(notice);
    }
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
    const accessibleText = String(value).includes(label) ? String(value) : `${value} ${label}`;
    item.setAttribute('aria-label', accessibleText);
    item.setAttribute('title', accessibleText);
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

/** Render response tài liệu có cấu trúc (Intelligent Document Card 2.0); không phân tích ngược từ Markdown. */
export function renderDocumentCards(document, container, documents, message = '', options = {}) {
    if (!Array.isArray(documents) || documents.length === 0) return false;
    const layoutMode = chooseDocumentLayoutMode(documents.length);
    const INITIAL_COLLECTION_LIMIT = 4;
    const onOpenDetail = typeof options?.onOpenDetail === 'function' ? options.onOpenDetail : null;

    const section = document.createElement('section');
    section.className = `assistant-document-results assistant-doc-layout-${layoutMode}`;
    section.setAttribute('data-doc-layout', layoutMode);
    section.setAttribute('aria-label', 'Kết quả tài liệu');
    if (message) {
        const isRichMarkdown = /(?:^|\n)\s*(?:#{1,6}\s|```|\|[^\n]+\||[-*]\s)/.test(message)
            || message.includes('```chart') || message.includes('```diagram');
        if (isRichMarkdown) {
            const richIntro = document.createElement('div');
            richIntro.className = 'assistant-document-results-rich-intro';
            renderMarkdown(document, richIntro, message, new Set(), () => {});
            section.append(richIntro);
        } else {
            const intro = document.createElement('p');
            intro.className = 'assistant-document-results-intro';
            intro.textContent = message;
            section.append(intro);
        }
    }
    const list = document.createElement('div');
    list.className = `assistant-document-results-list is-layout-${layoutMode}`;
    const collapsibleCards = [];

    documents.forEach((item, index) => {
        const card = document.createElement('article');
        card.className = 'assistant-document-result-card assistant-doc-card-v2';
        if (layoutMode === 'collection' && index >= INITIAL_COLLECTION_LIMIT) {
            card.hidden = true;
            card.setAttribute('data-doc-overflow', 'true');
            collapsibleCards.push(card);
        }

        const displayTitle = splitDocumentTitle(item.title || 'Tài liệu chưa đặt tên');
        const hasInternalCover = Number.isSafeInteger(Number(item.id)) && Number(item.id) > 0
            && typeof item.viewUrl === 'string' && /^\/(?:repository|view)\/\d+\/?$/.test(item.viewUrl);

        // Left media slot: cover image ONLY (zero caption or duplicate title below cover)
        const mediaWrap = document.createElement('div');
        mediaWrap.className = 'assistant-document-media';

        const createFallbackIcon = () => {
            const iconWrap = document.createElement('span');
            iconWrap.className = 'assistant-document-file-icon';
            iconWrap.append(createDocumentIcon(document, 'file'));
            return iconWrap;
        };

        if (hasInternalCover) {
            const cover = document.createElement('img');
            cover.className = 'assistant-document-cover document-cover-image is-loading';
            cover.src = `/repository/${Number(item.id)}/cover`;
            cover.alt = displayTitle.title;
            cover.loading = 'lazy';
            cover.decoding = 'async';
            cover.addEventListener?.('load', () => {
                cover.classList?.remove('is-loading');
            });
            cover.addEventListener?.('error', () => {
                mediaWrap.replaceChildren?.(createFallbackIcon());
            });
            const coverHref = safeHref(item.viewUrl);
            if (coverHref) {
                const coverLink = document.createElement('a');
                coverLink.className = 'assistant-document-cover-link';
                coverLink.href = coverHref;
                coverLink.setAttribute('aria-label', `Mở tài liệu: ${displayTitle.title}`);
                if (onOpenDetail) {
                    coverLink.addEventListener?.('click', event => {
                        if (event.metaKey || event.ctrlKey || event.shiftKey || event.button === 1) return;
                        event.preventDefault();
                        onOpenDetail(item, coverLink);
                    });
                }
                coverLink.append(cover);
                mediaWrap.append(coverLink);
            } else {
                mediaWrap.append(cover);
            }
        } else {
            mediaWrap.append(createFallbackIcon());
        }

        // Right body slot: single title + metadata + actions
        const bodyWrap = document.createElement('div');
        bodyWrap.className = 'assistant-document-body';

        const header = document.createElement('div');
        header.className = 'assistant-document-header';

        const identity = document.createElement('div');
        identity.className = 'assistant-document-identity';
        const title = document.createElement('h4');
        title.className = 'assistant-document-result-title';
        const titleLink = createDocumentLink(document, displayTitle.title, item.viewUrl, 'assistant-document-title-link');
        title.setAttribute('title', item.title || displayTitle.title);
        if (titleLink) title.append(titleLink);
        else title.textContent = displayTitle.title;
        identity.append(title);

        const subtitleValue = displayTitle.subtitle || item.summary || item.description;
        if (subtitleValue !== null && subtitleValue !== undefined && String(subtitleValue).trim() !== '') {
            const subtitle = document.createElement('p');
            subtitle.className = 'assistant-document-subtitle';
            const cleanSub = String(subtitleValue).trim();
            subtitle.textContent = cleanSub;
            subtitle.setAttribute('title', cleanSub);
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
        bodyWrap.append(header);

        const badges = document.createElement('div');
        badges.className = 'assistant-document-badges';
        const formatBadge = createBadge(document, item.fileFormat ? String(item.fileFormat).toUpperCase() : null);
        const category = createBadge(document, item.categoryName);
        const department = createBadge(document, item.departmentName);
        if (formatBadge) {
            formatBadge.className += ' assistant-document-format-badge';
            badges.append(formatBadge);
        }
        if (category) badges.append(category);
        if (department) badges.append(department);
        if (badges.children.length) bodyWrap.append(badges);

        const metadata = document.createElement('div');
        metadata.className = 'assistant-document-metadata';
        const stats = document.createElement('div');
        stats.className = 'assistant-document-stats';
        const displayCount = value => Number(value).toLocaleString('vi-VN');
        const internalDocument = typeof item.viewUrl === 'string' && /^\/(?:view|repository)\/[1-9]\d*\/?$/.test(item.viewUrl);
        const views = createStat(document, 'views', 'lượt đọc', !internalDocument || item.viewCount == null ? null : `${displayCount(item.viewCount)} lượt đọc`);
        const downloads = createStat(document, 'downloads', 'lượt tải', !internalDocument || item.downloadCount == null ? null : `${displayCount(item.downloadCount)} lượt tải`);
        if (views) stats.append(views);
        if (downloads) stats.append(downloads);
        if (internalDocument && Number(item.ratingCount) > 0 && Number.isFinite(Number(item.averageRating))) {
            const rating = Number(item.averageRating).toLocaleString('vi-VN', {minimumFractionDigits: 1, maximumFractionDigits: 1});
            const ratingStat = createStat(document, 'rating', 'điểm sao trung bình', `${rating}/5 (${displayCount(item.ratingCount)} đánh giá)`);
            if (ratingStat) stats.append(ratingStat);
        } else if (internalDocument) {
            const unrated = document.createElement('span');
            unrated.className = 'assistant-document-stat';
            unrated.textContent = 'Chưa có đánh giá';
            stats.append(unrated);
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
        if (metadata.children.length) bodyWrap.append(metadata);

        const actions = document.createElement('div');
        actions.className = 'assistant-document-actions';
        const view = createDocumentLink(document, 'Xem tài liệu', item.viewUrl, 'assistant-document-action assistant-document-action-primary');
        const download = createDocumentLink(document, 'Tải xuống', item.downloadUrl, 'assistant-document-action assistant-document-action-secondary');
        if (view) {
            view.append(createDocumentIcon(document, 'arrow'));
            actions.append(view);
        }
        if (download) {
            download.prepend(createDocumentIcon(document, 'downloads'));
            actions.append(download);
        }
        if (onOpenDetail) {
            const detailBtn = document.createElement('button');
            detailBtn.type = 'button';
            detailBtn.className = 'assistant-document-action assistant-document-action-ghost';
            detailBtn.textContent = 'Chi tiết';
            detailBtn.setAttribute('aria-label', `Xem nhanh chi tiết: ${displayTitle.title}`);
            detailBtn.addEventListener?.('click', () => onOpenDetail(item, detailBtn));
            actions.append(detailBtn);
        }
        if (actions.children.length) bodyWrap.append(actions);

        card.append(mediaWrap, bodyWrap);
        list.append(card);
    });
    section.append(list);

    if (collapsibleCards.length > 0) {
        const moreWrap = document.createElement('div');
        moreWrap.className = 'assistant-document-more-wrap';
        const moreBtn = document.createElement('button');
        moreBtn.type = 'button';
        moreBtn.className = 'assistant-document-more-btn';
        moreBtn.setAttribute('aria-expanded', 'false');
        moreBtn.textContent = `Xem thêm ${collapsibleCards.length} tài liệu`;
        let expanded = false;
        moreBtn.addEventListener?.('click', () => {
            expanded = !expanded;
            collapsibleCards.forEach(c => { c.hidden = !expanded; });
            moreBtn.setAttribute('aria-expanded', String(expanded));
            moreBtn.textContent = expanded
                ? 'Thu gọn danh sách'
                : `Xem thêm ${collapsibleCards.length} tài liệu`;
        });
        moreWrap.append(moreBtn);
        section.append(moreWrap);
    }

    container.append(section);
    return true;
}
