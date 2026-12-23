const DOCUMENT_FIELDS = Object.freeze({
    'tiêu đề': 'title',
    'tên tài liệu': 'title',
    'tác giả': 'authorName',
    'mô tả': 'description',
    'tóm tắt': 'summary',
    'từ khóa': 'keywords'
});

function normalize(text) {
    return String(text || '').trim().replace(/\s+/g, ' ');
}

// Only explicit site commands are routed. Ordinary questions remain in chat.
export function detectSiteVoiceAction(text, documentFormAvailable = false) {
    const value = normalize(text);
    if (documentFormAvailable) {
        const field = /^(?:điền\s+|nhập\s+|đặt\s+)?(tiêu đề|tên tài liệu|tác giả|mô tả|tóm tắt|từ khóa)\s*(?:là|bằng|thành|:)?\s+(.+)$/iu.exec(value);
        if (field && DOCUMENT_FIELDS[field[1].toLowerCase()]) {
            return { type: 'FIELD', field: DOCUMENT_FIELDS[field[1].toLowerCase()], value: field[2].trim() };
        }
    }
    if (/^(?:hãy\s+)?(?:mở|đi tới|vào)\s+(?:(?:trang|biểu mẫu)\s+)?(?:nộp|đăng(?: tải)?|tải lên)\s+(?:tài liệu|học liệu)(?:[.!?]?\s|[.!?]?$)/iu.test(value)
            || /^(?:tôi muốn\s+)?(?:nộp|đăng(?: tải)?|tải lên)\s+(?:tài liệu|học liệu)(?:[.!?]?\s|[.!?]?$)/iu.test(value)) {
        return { type: 'UPLOAD' };
    }
    const search = /^(?:hãy\s+)?(?:tìm(?: kiếm)?|tra cứu)\s+(?:tài liệu|giáo trình|sách|học liệu)(?:\s+(?:về|cho))?\s+(.+)$/iu.exec(value);
    if (search) return { type: 'SEARCH', query: search[1].trim() };
    return { type: 'ASK', text: value };
}

export function siteVoiceActionLabel(action) {
    if (action.type === 'SEARCH') return 'Tìm học liệu';
    if (action.type === 'UPLOAD') return action.allowed === false ? 'Yêu cầu quyền nộp tài liệu' : 'Mở trang nộp tài liệu';
    if (action.type === 'FIELD') return 'Điền ' + Object.keys(DOCUMENT_FIELDS).find(key => DOCUMENT_FIELDS[key] === action.field);
    return 'Gửi câu hỏi';
}

export function runSiteVoiceAction(action, { document: doc = globalThis.document, location: loc = globalThis.location } = {}) {
    if (action.type === 'SEARCH') {
        const url = new URL('/repository', loc.origin || `${loc.protocol}//${loc.host}`);
        url.searchParams.set('keyword', action.query);
        loc.assign(url.toString());
        return true;
    }
    if (action.type === 'UPLOAD') {
        loc.assign(action.allowed === false ? '/submitter-request' : '/documents/new');
        return true;
    }
    if (action.type === 'FIELD') {
        const form = doc.querySelector('[data-document-submission]');
        const input = form?.querySelector(`[name="${action.field}"]`);
        if (!input) return false;
        input.value = action.value.slice(0, Number(input.maxLength) > 0 ? input.maxLength : 10000);
        input.dispatchEvent(new Event('input', { bubbles: true }));
        input.dispatchEvent(new Event('change', { bubbles: true }));
        input.scrollIntoView?.({ block: 'center', behavior: 'smooth' });
        input.focus?.();
        return true;
    }
    return false;
}
