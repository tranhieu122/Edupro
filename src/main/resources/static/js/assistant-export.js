/**
 * Tiện ích xuất câu trả lời đơn lẻ hoặc toàn bộ cuộc hội thoại sang TXT, Markdown hoặc In/PDF.
 * Tuyệt đối không xuất dữ liệu nhạy cảm, API key, system prompt hay trường nội bộ.
 */

const INTERNAL_LINE_PATTERNS = [
    /^\s*(?:system\s*prompt|openai_api_key|api[_-]?key|bearer\s+sk-|authorization\s*:)/i
];

function sanitizeExportText(value) {
    return String(value || '')
        .replace(/\r\n?/g, '\n')
        .split('\n')
        .filter(line => !INTERNAL_LINE_PATTERNS.some(re => re.test(line)))
        .join('\n')
        .trim();
}

export function stripMarkdownToPlainText(markdown) {
    return sanitizeExportText(markdown)
        .replace(/```[a-z0-9_-]*\n([\s\S]*?)```/gi, '$1')
        .replace(/~~~[a-z0-9_-]*\n([\s\S]*?)~~~/gi, '$1')
        .replace(/\[([^\]]+)\]\(([^)]+)\)/g, '$1 ($2)')
        .replace(/^#{1,6}\s+/gm, '')
        .replace(/\*\*([^*]+)\*\*/g, '$1')
        .replace(/\*([^*]+)\*/g, '$1')
        .replace(/`([^`]+)`/g, '$1')
        .replace(/\n{3,}/g, '\n\n')
        .trim();
}

function formatTimestamp(ts) {
    if (!ts) return new Date().toLocaleString('vi-VN');
    const date = ts instanceof Date ? ts : new Date(ts);
    if (Number.isNaN(date.getTime())) return String(ts);
    return date.toLocaleString('vi-VN');
}

function formatSourcesBlock(sources, markdown = true) {
    if (!Array.isArray(sources) || sources.length === 0) return '';
    const lines = markdown ? ['\n### Tài liệu tham khảo'] : ['\nTài liệu tham khảo:'];
    sources.forEach((s, idx) => {
        if (!s) return;
        const num = s.number || (idx + 1);
        const title = sanitizeExportText(s.documentTitle || 'Tài liệu EduRepo');
        const loc = s.page != null ? `Trang ${s.page}` : (s.section ? sanitizeExportText(s.section) : '');
        const url = s.url && (s.url.startsWith('/') || /^https?:\/\//i.test(s.url)) ? s.url : '';
        if (markdown) {
            const head = url ? `[${title}](${url})` : title;
            lines.push(`- [${num}] ${head}${loc ? ` (${loc})` : ''}`);
        } else {
            lines.push(`  [${num}] ${title}${loc ? ` (${loc})` : ''}${url ? ` - ${url}` : ''}`);
        }
    });
    return lines.join('\n');
}

export function formatSingleAnswerExport({ title, question, answer, sources, createdAt }, format = 'md') {
    const safeTitle = sanitizeExportText(title || 'Câu trả lời từ Trợ lý AI EduRepo');
    const safeQuestion = sanitizeExportText(question || '');
    const safeAnswer = format === 'txt' ? stripMarkdownToPlainText(answer) : sanitizeExportText(answer);
    const timeStr = formatTimestamp(createdAt);

    if (format === 'txt') {
        const parts = [
            safeTitle,
            `Thời gian xuất: ${timeStr}`,
            '='.repeat(50)
        ];
        if (safeQuestion) parts.push(`Câu hỏi:\n${safeQuestion}`, '');
        parts.push(`Câu trả lời:\n${safeAnswer}`);
        const src = formatSourcesBlock(sources, false);
        if (src) parts.push(src);
        return parts.join('\n');
    }

    const parts = [
        `# ${safeTitle}`,
        '',
        `- **Thời gian:** ${timeStr}`,
        ''
    ];
    if (safeQuestion) {
        parts.push('## Câu hỏi', '', safeQuestion, '');
    }
    parts.push('## Câu trả lời', '', safeAnswer);
    const src = formatSourcesBlock(sources, true);
    if (src) parts.push(src);
    return parts.join('\n');
}

export function formatConversationExport({ title, messages = [], createdAt }, format = 'md') {
    const safeTitle = sanitizeExportText(title || 'Cuộc hội thoại Trợ lý AI EduRepo');
    const timeStr = formatTimestamp(createdAt);
    const list = Array.isArray(messages) ? messages : [];

    if (format === 'txt') {
        const parts = [
            safeTitle,
            `Thời gian xuất: ${timeStr}`,
            '='.repeat(50)
        ];
        list.forEach((msg) => {
            if (!msg) return;
            const roleLabel = String(msg.role || '').toUpperCase() === 'USER'
                ? 'Người dùng'
                : 'Trợ lý AI EduRepo';
            const body = stripMarkdownToPlainText(msg.content || msg.answer || '');
            parts.push('', `[${roleLabel}]`, body);
            const src = formatSourcesBlock(msg.sources, false);
            if (src) parts.push(src);
        });
        return parts.join('\n').trim();
    }

    const parts = [
        `# ${safeTitle}`,
        '',
        `- **Thời gian xuất:** ${timeStr}`,
        ''
    ];
    list.forEach((msg) => {
        if (!msg) return;
        const roleLabel = String(msg.role || '').toUpperCase() === 'USER'
            ? 'Người dùng'
            : 'Trợ lý AI EduRepo';
        const body = sanitizeExportText(msg.content || msg.answer || '');
        parts.push(`## ${roleLabel}`, '', body, '');
        const src = formatSourcesBlock(msg.sources, true);
        if (src) parts.push(src, '');
    });
    return parts.join('\n').trim();
}

export function slugifyFilename(title, fallback = 'edurepo-chat') {
    const slug = String(title || '')
        .normalize('NFKD')
        .replace(/[\u0300-\u036f]/g, '')
        .replace(/đ/g, 'd')
        .replace(/Đ/g, 'D')
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 60);
    return slug || fallback;
}

export function downloadTextFile(filename, content, mimeType = 'text/plain;charset=utf-8') {
    const blob = new Blob([content], { type: mimeType });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function printExportDocument(title, plainOrMarkdownText) {
    const win = window.open('', '_blank', 'noopener,noreferrer');
    if (!win) {
        window.print();
        return;
    }
    const doc = win.document;
    doc.title = title || 'EduRepo Assistant Export';
    const style = doc.createElement('style');
    style.textContent = `
        body { font-family: system-ui, -apple-system, 'Segoe UI', sans-serif; color: #0f172a; max-width: 820px; margin: 28px auto; padding: 0 20px; line-height: 1.6; }
        h1 { font-size: 20px; margin: 0 0 12px; border-bottom: 1px solid #e2e8f0; padding-bottom: 8px; }
        pre { white-space: pre-wrap; word-break: break-word; font-family: inherit; font-size: 14px; margin: 0; }
        @media print { body { margin: 0; } }
    `;
    doc.head.append(style);
    const h1 = doc.createElement('h1');
    h1.textContent = title || 'EduRepo Assistant';
    const pre = doc.createElement('pre');
    pre.textContent = plainOrMarkdownText;
    doc.body.append(h1, pre);
    win.focus();
    setTimeout(() => { win.print(); }, 200);
}
