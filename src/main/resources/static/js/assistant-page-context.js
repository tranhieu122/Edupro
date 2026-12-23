// Reads only the current EduRepo page after the user chooses to include it.
export function captureEduRepoPage(doc = globalThis.document) {
    const main = doc.querySelector('main');
    if (!main) return '';
    const copy = main.cloneNode(true);
    copy.querySelectorAll('form, nav, aside, footer, script, style, input, textarea, select, button, [hidden], [aria-hidden="true"], [contenteditable], .assistant-message, .assistant-chat-popover, [data-voice-panel]')
        .forEach(node => node.remove());
    const title = String(doc.title || '').trim().slice(0, 120);
    const body = String(copy.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 1300);
    return body ? [title, body].filter(Boolean).join('\n') : '';
}

export function composePageQuestion(question, pageText) {
    const query = String(question || '').trim().slice(0, 2000);
    const context = String(pageText || '').trim();
    if (!context) return query;
    const prefix = 'Bối cảnh từ trang EduRepo tôi đang xem, chỉ dùng để trả lời câu hỏi sau:\n';
    const suffix = '\n\nCâu hỏi: ' + query;
    const remaining = 2000 - prefix.length - suffix.length;
    if (remaining < 80) return query;
    return prefix + context.slice(0, Math.min(1300, remaining)) + suffix;
}
