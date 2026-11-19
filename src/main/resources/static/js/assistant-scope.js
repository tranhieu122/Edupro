export const CHAT_SCOPES = Object.freeze({
    GLOBAL: 'GLOBAL',
    DOCUMENT: 'DOCUMENT',
    PRIVATE_FILE: 'PRIVATE_FILE'
});

export function numericDocumentId(value) {
    const id = Number(value);
    return Number.isSafeInteger(id) && id > 0 ? id : null;
}

export function isDocumentScope(session, currentDocumentId) {
    const current = numericDocumentId(currentDocumentId);
    const sessionDocument = numericDocumentId(session?.documentId);
    return Boolean(session?.id)
        && session?.accessible !== false
        && session?.scopeType !== 'GLOBAL_CORPUS'
        && current !== null
        && sessionDocument === current;
}

export function requiresDocumentSession({ privateFileToken, session, currentDocumentId }) {
    return !privateFileToken
        && numericDocumentId(currentDocumentId) !== null
        && !isDocumentScope(session, currentDocumentId);
}

export function resolveChatScope({ privateFileToken, session, currentDocumentId }) {
    if (privateFileToken) return CHAT_SCOPES.PRIVATE_FILE;
    if (isDocumentScope(session, currentDocumentId)) return CHAT_SCOPES.DOCUMENT;
    return CHAT_SCOPES.GLOBAL;
}

export function scopeDescription(scope, name = '') {
    if (scope === CHAT_SCOPES.DOCUMENT) return 'Nguồn: tài liệu đang mở' + (name ? ' — ' + name : '');
    if (scope === CHAT_SCOPES.PRIVATE_FILE) return 'Nguồn: file riêng' + (name ? ' — ' + name : '');
    return 'Nguồn: toàn bộ kho học liệu';
}
