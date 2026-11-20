// Workspace chatbot EduRepo: quản lý session, index status, message và source.
// Tích hợp an toàn CSRF, Markdown an toàn qua assistant-markdown.js.
import { renderDocumentCards, renderMarkdown } from './assistant-markdown.js';
import { CHAT_SCOPES, isDocumentScope, numericDocumentId, requiresDocumentSession, resolveChatScope, scopeDescription } from './assistant-scope.js';

const $ = id => document.getElementById(id);
const base = $('main-content').dataset.base.replace(/\/$/, '');
const csrf = document.querySelector('meta[name="csrf-token"]').content;
const csrfHeader = document.querySelector('meta[name="csrf-header"]').content;

let session = null, configured = false, ready = false, busy = false, sessionPage = 0, messagePage = 0;
let indexTimer, historyTimer, documentsTimer, generation = 0;
let closeOpenSessionMenu = null;
let activePrivateFileToken = null;
let activePrivateFileName = null;
let currentDocumentId = null;
let allDocsList = [];
let showAllDocs = false;
const sourceTranslationCache = new Map();

const state = (text, error = false) => {
    const el = $('assistant-status');
    const banner = $('status-banner');
    const composerStatus = $('composer-status');
    if (el) {
        el.textContent = text;
        el.dataset.error = String(error);
    }
    if (composerStatus) {
        composerStatus.textContent = text;
        composerStatus.dataset.error = String(error);
    }
    if (banner) {
        banner.hidden = !error;
    }
};

const button = (text, action) => {
    const b = document.createElement('button');
    b.type = 'button';
    b.className = 'assistant-inline-action';
    b.textContent = text;
    b.setAttribute('aria-label', text);
    b.addEventListener('click', () => Promise.resolve(action()).catch(showError));
    return b;
};

const showError = error => state(error.message || 'Không kết nối được máy chủ. Hãy thử lại.', true);

function rememberSession(id = null) {
    const url = new URL(location.href);
    url.searchParams.delete('documentId');
    if (id) url.searchParams.set('sessionId', id);
    else url.searchParams.delete('sessionId');
    history.replaceState(history.state, '', url);
}

function updateSendBtnState() {
    const sendBtn = $('send-question');
    const q = $('question');
    if (!sendBtn || !q) return;

    const hasText = q.value.trim().length > 0;
    if (hasText) {
        sendBtn.classList.remove('mode-voice');
        sendBtn.classList.add('mode-send');
        sendBtn.disabled = busy;
        sendBtn.title = 'Gửi câu hỏi (Enter)';
        sendBtn.setAttribute('aria-label', busy ? 'Đang xử lý câu hỏi' : 'Gửi câu hỏi');
    } else {
        sendBtn.classList.remove('mode-send');
        sendBtn.classList.add('mode-voice');
        sendBtn.disabled = busy;
        sendBtn.title = 'Nhập câu hỏi để gửi';
        sendBtn.setAttribute('aria-label', busy ? 'Đang xử lý câu hỏi' : 'Nhập câu hỏi để gửi');
    }
}

function controls() {
    updateSendBtnState();
    // Keep the composer available while a request is running so the user can
    // prepare the next question. The send button remains guarded by `busy`.
    if ($('question')) $('question').disabled = false;
    if ($('new-session')) $('new-session').disabled = busy;
    if ($('rename-session')) $('rename-session').hidden = !session;
    if ($('delete-session')) $('delete-session').hidden = !session;
    $('messages')?.setAttribute('aria-busy', String(busy));
    $('question-form')?.setAttribute('aria-busy', String(busy));
}

function resetComposerIfEmpty() {
    const question = $('question');
    if (!question || question.value.trim()) return;
    question.value = '';
    question.style.height = '24px';
    const box = document.querySelector('.edurepo-capsule-input-box');
    if (box) {
        box.style.borderRadius = '9999px';
        box.style.height = '48px';
        box.style.maxHeight = '52px';
    }
}

function restoreQuestionIfEmpty(value) {
    const question = $('question');
    if (question && !question.value.trim()) question.value = value;
}

function isNearBottom(element, threshold = 120) {
    if (!element) return true;
    return element.scrollHeight - element.scrollTop - element.clientHeight <= threshold;
}

function scrollToLatest(force = false) {
    const messages = $('messages');
    if (!messages || (!force && !isNearBottom(messages))) return;
    messages.scrollTo({ top: messages.scrollHeight, behavior: force ? 'smooth' : 'auto' });
}

// Keep the document picker and its surrounding panel in sync without changing
// the document search, selection, or session APIs.
function setDocumentPickerVisibility(visible) {
    if ($('doc-selector-box')) $('doc-selector-box').hidden = !visible;
    if ($('document-panel')) $('document-panel').hidden = !visible;
    $('chat-workspace')?.classList.toggle('is-document-picker-visible', visible);
}

async function api(path, method = 'GET', data) {
    const headers = { Accept: 'application/json' };
    if (method !== 'GET') {
        headers[csrfHeader] = csrf;
        headers['Content-Type'] = 'application/json';
    }
    const response = await fetch(base + path, {
        method,
        headers,
        credentials: 'same-origin',
        cache: 'no-store',
        body: data === undefined ? undefined : JSON.stringify(data)
    });
    const type = response.headers.get('Content-Type') || '';
    const result = type.includes('json') ? await response.json() : null;
    if (!response.ok || response.redirected) {
        let msg = result?.detail || result?.message;
        if (response.status === 401 || response.redirected) {
            msg = 'Phiên đăng nhập đã hết hạn. Hãy đăng nhập lại.';
        } else if (response.status === 504) {
            msg = result?.detail || result?.message || 'Hệ thống xử lý quá lâu (504). Vui lòng thử lại sau.';
        } else if (response.status === 429) {
            msg = result?.detail || result?.message || 'Hệ thống AI đang tạm thời đạt giới hạn yêu cầu (429). Vui lòng đợi giây lát rồi thử lại.';
        } else if (!msg) {
            msg = 'Không xử lý được yêu cầu (' + response.status + ').';
        }
        const error = new Error(msg);
        error.code = result?.code || (response.status === 504 ? 'REQUEST_TIMEOUT' : (response.status === 429 ? 'RATE_LIMIT' : 'ERROR'));
        error.status = response.status;
        error.requestId = result?.requestId || response.headers.get('X-Request-ID');
        error.retryable = result?.retryable ?? (response.status === 504 || response.status === 429);
        throw error;
    }
    return result;
}

function closeHistory() {
    const dialog = $('history-dialog');
    if (dialog && dialog.open) {
        dialog.close();
        $('main-content').prepend($('history-panel'));
    }
    $('open-history')?.setAttribute('aria-expanded', 'false');
}

$('open-history')?.addEventListener('click', () => {
    const dialog = $('history-dialog');
    if (dialog) {
        dialog.append($('history-panel'));
        dialog.showModal();
    }
    $('open-history')?.setAttribute('aria-expanded', 'true');
});

$('history-dialog')?.addEventListener('cancel', event => {
    event.preventDefault();
    closeHistory();
});

$('close-history')?.addEventListener('click', closeHistory);
$('close-source')?.addEventListener('click', () => $('source-dialog')?.close());

async function loadSessions(reset = true) {
    closeOpenSessionMenu?.();
    if (reset) { sessionPage = 0; $('session-list').replaceChildren(); }
    const searchVal = $('history-search') ? $('history-search').value : '';
    const page = await api('/api/assistant/sessions?page=' + sessionPage + '&q=' + encodeURIComponent(searchVal));
    for (const item of page.items) {
        const btn = document.createElement('div');
        btn.setAttribute('role', 'button');
        btn.tabIndex = 0;
        btn.className = 'edurepo-session-item';
        btn.setAttribute('aria-current', String(session?.id === item.id));
        btn.title = item.title;

        const icon = document.createElement('span');
        icon.className = 'session-item-icon';
        icon.innerHTML = `<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"></path></svg>`;

        const content = document.createElement('div');
        content.className = 'session-item-content';

        const title = document.createElement('span');
        title.className = 'session-item-title';
        title.textContent = item.title;

        const sub = document.createElement('span');
        sub.className = 'session-item-sub';
        sub.textContent = item.documentTitle || 'No chats';

        content.append(title, sub);
        const actions = document.createElement('div');
        actions.className = 'session-item-actions';
        const more = document.createElement('button');
        more.type = 'button';
        more.className = 'session-item-more';
        more.setAttribute('aria-label', `Tùy chọn hội thoại: ${item.title}`);
        more.setAttribute('aria-haspopup', 'menu');
        more.setAttribute('aria-expanded', 'false');
        more.innerHTML = '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><circle cx="5" cy="12" r="1"></circle><circle cx="12" cy="12" r="1"></circle><circle cx="19" cy="12" r="1"></circle></svg>';
        const menu = document.createElement('div');
        menu.className = 'session-item-menu';
        menu.setAttribute('role', 'menu');
        menu.hidden = true;
        const rename = document.createElement('button');
        rename.type = 'button'; rename.role = 'menuitem'; rename.textContent = 'Đổi tên';
        const remove = document.createElement('button');
        remove.type = 'button'; remove.role = 'menuitem'; remove.textContent = 'Xóa hội thoại';
        menu.append(rename, remove); actions.append(more, menu);
        btn.append(icon, content, actions);

        const closeMenu = () => {
            menu.hidden = true;
            menu.style.removeProperty('top');
            menu.style.removeProperty('left');
            actions.append(menu);
            more.setAttribute('aria-expanded', 'false');
            if (closeOpenSessionMenu === closeMenu) closeOpenSessionMenu = null;
        };
        more.addEventListener('click', event => {
            event.stopPropagation();
            const open = menu.hidden;
            closeOpenSessionMenu?.();
            if (!open) return;
            document.body.append(menu);
            menu.hidden = false;
            const rect = more.getBoundingClientRect();
            const width = menu.offsetWidth;
            const height = menu.offsetHeight;
            menu.style.left = `${Math.max(8, Math.min(rect.right - width, window.innerWidth - width - 8))}px`;
            menu.style.top = `${Math.max(8, Math.min(rect.bottom + 4, window.innerHeight - height - 8))}px`;
            more.setAttribute('aria-expanded', 'true');
            closeOpenSessionMenu = closeMenu;
        });
        rename.addEventListener('click', event => { event.stopPropagation(); closeMenu(); renameSession(item.id, item.title).catch(showError); });
        remove.addEventListener('click', event => { event.stopPropagation(); closeMenu(); deleteSession(item.id).catch(showError); });
        btn.addEventListener('click', () => selectSession(item.id).catch(showError));
        btn.addEventListener('keydown', event => { if (event.target === btn && (event.key === 'Enter' || event.key === ' ')) { event.preventDefault(); selectSession(item.id).catch(showError); } });
        $('session-list').append(btn);
    }
    if (reset && !page.items.length) {
        const empty = document.createElement('div');
        empty.style.padding = '8px 10px';
        empty.style.fontSize = '12.5px';
        empty.style.color = '#8e8e8e';
        empty.textContent = 'Chưa có hội thoại.';
        $('session-list').append(empty);
    }
    if ($('more-sessions')) $('more-sessions').hidden = !page.hasNext;
}

document.addEventListener('click', () => closeOpenSessionMenu?.());
document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && closeOpenSessionMenu) {
        closeOpenSessionMenu();
        event.stopPropagation();
    }
});
$('session-list')?.addEventListener('scroll', () => closeOpenSessionMenu?.());

async function renameSession(id, currentTitle) {
    const title = prompt('Tên hội thoại mới:', currentTitle);
    if (!title?.trim()) return;
    await api('/api/assistant/sessions/' + id, 'PATCH', { title: title.trim().slice(0, 160) });
    if (session?.id === id) session.title = title.trim().slice(0, 160);
    await loadSessions();
}

async function deleteSession(id) {
    if (busy || !confirm('Xóa hội thoại này và các tin nhắn?')) return;
    await api('/api/assistant/sessions/' + id, 'DELETE');
    if (session?.id === id) $('new-session').click();
    await loadSessions();
}

async function documents(filterQuery = '') {
    const query = filterQuery !== undefined && filterQuery !== '' ? filterQuery : ($('document-search') ? $('document-search').value : '');
    try {
        const items = await api('/api/assistant/documents?q=' + encodeURIComponent(query));
        allDocsList = items;
        renderDocumentList();
        if (!query) loadPopularDocuments();
    } catch (e) {
        showError(e);
    }
}

function documentIcon() {
    const icon = document.createElement('span');
    icon.className = 'doc-card-icon';
    icon.innerHTML = `<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><polyline points="14 2 14 8 20 8"/><path d="M8 13h8M8 17h6"/></svg>`;
    return icon;
}

async function loadPopularDocuments() {
    const section = $('popular-documents');
    const list = $('popular-document-list');
    if (!section || !list) return;
    try {
        const items = await api('/api/assistant/documents?popular=true');
        list.replaceChildren();
        if (!items.length || items.every(item => !Number(item.viewCount))) { section.hidden = true; return; }
        items.forEach((item, index) => {
            const card = document.createElement('button');
            card.type = 'button';
            card.className = 'edurepo-popular-card';
            card.title = item.title;
            card.innerHTML = `<span class="popular-rank">${index + 1}</span><span class="popular-icon" aria-hidden="true"></span><span class="popular-copy"><strong></strong><small>${Number(item.viewCount).toLocaleString('vi-VN')} lượt xem</small></span>`;
            card.querySelector('.popular-copy strong').textContent = item.title;
            card.querySelector('.popular-icon').append(documentIcon());
            card.addEventListener('click', async () => {
                const target = allDocsList.find(doc => doc.id === item.id);
                if (target) {
                    document.querySelector(`.edurepo-doc-card[data-id="${item.id}"]`)?.click();
                    return;
                }
                if ($('document-search')) $('document-search').value = item.title;
                await documents(item.title);
                document.querySelector(`.edurepo-doc-card[data-id="${item.id}"]`)?.click();
            });
            list.append(card);
        });
        section.hidden = false;
    } catch (e) { section.hidden = true; }
}

function renderDocumentList() {
    const docList = $('document-list');
    const loadMoreBtn = $('doc-load-more-btn');
    const resultSummary = $('document-result-summary');
    if (!docList) return;
    docList.replaceChildren();

    if (!allDocsList.length) {
        const empty = document.createElement('div');
        empty.className = 'edurepo-doc-empty';
        empty.textContent = 'Không tìm thấy tài liệu phù hợp.';
        docList.append(empty);
        if (resultSummary) resultSummary.textContent = 'Không có kết quả';
        if (loadMoreBtn) loadMoreBtn.hidden = true;
        return;
    }

    const limit = showAllDocs ? allDocsList.length : 8;
    const displayed = allDocsList.slice(0, limit);
    if (resultSummary) {
        resultSummary.textContent = showAllDocs || allDocsList.length <= limit
            ? `${allDocsList.length} tài liệu`
            : `Hiển thị ${displayed.length} / ${allDocsList.length} tài liệu`;
    }

    for (const item of displayed) {
        const card = document.createElement('button');
        card.type = 'button';
        card.className = 'edurepo-doc-card' + (session && session.documentId === item.id ? ' selected' : '');
        card.title = item.title;
        card.dataset.id = item.id;
        card.setAttribute('aria-pressed', session && session.documentId === item.id ? 'true' : 'false');

        const icon = documentIcon();

        const title = document.createElement('span');
        title.className = 'doc-card-title';
        title.textContent = item.title;

        const badge = document.createElement('span');
        badge.className = 'doc-card-badge';
        badge.textContent = item.title.toLowerCase().endsWith('.docx') ? 'DOCX' : 'PDF';

        const meta = document.createElement('span');
        meta.className = 'doc-card-meta';
        const viewCount = Number(item.viewCount || 0).toLocaleString('vi-VN');
        meta.textContent = `${viewCount} lượt xem`;

        const copy = document.createElement('span');
        copy.className = 'doc-card-copy';
        copy.append(title, meta);

        const trailing = document.createElement('span');
        trailing.className = 'doc-card-trailing';
        const indicator = document.createElement('span');
        indicator.className = 'doc-card-indicator';
        indicator.setAttribute('aria-hidden', 'true');
        indicator.innerHTML = '<svg class="doc-card-chevron" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2"><path d="m9 18 6-6-6-6"/></svg><svg class="doc-card-check" viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2.4"><path d="m5 12 4 4L19 6"/></svg>';
        trailing.append(badge, indicator);
        card.append(icon, copy, trailing);
        card.setAttribute('aria-label', `Chọn tài liệu ${item.title}, ${viewCount} lượt xem`);

        card.addEventListener('click', async () => {
            if (card.classList.contains('is-loading')) return;
            document.querySelectorAll('.edurepo-doc-card').forEach(c => {
                c.classList.remove('selected');
                c.setAttribute('aria-pressed', 'false');
            });
            card.classList.add('selected');
            card.classList.add('is-loading');
            card.setAttribute('aria-pressed', 'true');
            card.setAttribute('aria-busy', 'true');

            const panel = $('selected-doc-panel');
            if (panel) {
                panel.hidden = false;
                if ($('selected-doc-title')) {
                    $('selected-doc-title').textContent = item.title;
                    $('selected-doc-title').title = item.title;
                }
                if ($('selected-doc-type')) $('selected-doc-type').textContent = badge.textContent;
                if ($('selected-doc-status')) $('selected-doc-status').textContent = 'Đang chuẩn bị…';
            }

            try {
                await createSession(item.id);
                if ($('selected-doc-status')) $('selected-doc-status').textContent = 'Sẵn sàng hỏi đáp';
                if ($('welcome')) $('welcome').hidden = false;
                state('Đã chọn: ' + item.title + '. Hãy chọn câu hỏi gợi ý hoặc nhập câu hỏi.');
            } catch (e) {
                if ($('selected-doc-status')) $('selected-doc-status').textContent = 'Lỗi chuẩn bị';
                showError(e);
            } finally {
                card.classList.remove('is-loading');
                card.removeAttribute('aria-busy');
            }
        });

        docList.append(card);
    }

    if (loadMoreBtn) {
        if (allDocsList.length > 8 && !showAllDocs) {
            loadMoreBtn.hidden = false;
            loadMoreBtn.textContent = `Xem thêm (${allDocsList.length - 8} tài liệu) ↓`;
        } else {
            loadMoreBtn.hidden = true;
        }
    }
}

async function createSession(documentId) {
    if (busy) return;
    const requestedDocumentId = numericDocumentId(documentId);
    if (!requestedDocumentId) throw new Error('Tài liệu cần hỏi không hợp lệ.');
    if (!isDocumentScope(session, requestedDocumentId)) {
        generation++;
        session = null;
        ready = false;
    }
    currentDocumentId = requestedDocumentId;
    const created = await api('/api/assistant/sessions', 'POST', { documentId: requestedDocumentId });
    if (numericDocumentId(created.documentId) !== requestedDocumentId || created.scopeType === 'GLOBAL_CORPUS') {
        currentDocumentId = null;
        throw new Error('Máy chủ trả về phiên hỏi đáp không đúng tài liệu.');
    }
    await selectSession(created.id, requestedDocumentId);
}

async function indexStatus() {
    if (!session || !session.accessible || !isDocumentScope(session, currentDocumentId)) return;
    const id = session.id;
    const status = await api('/api/assistant/documents/' + session.documentId + '/index-status');
    if (session?.id !== id) return;
    ready = status.status === 'READY';
    const messages = {
        NOT_INDEXED: 'Tài liệu chưa được lập chỉ mục.',
        QUEUED: 'Tài liệu đang chờ xử lý. Bạn có thể quay lại sau.',
        PROCESSING: 'Đang đọc và lập chỉ mục tài liệu…',
        READY: status.partialContent ? 'Sẵn sàng. Một số trang không có văn bản.' : 'Sẵn sàng đặt câu hỏi.',
        FAILED: 'Không xử lý được tài liệu (' + (status.code || 'FAILED') + ').',
        INDEX_FAILED: 'Không xử lý được tài liệu (' + (status.code || 'INDEX_FAILED') + ').'
    };
    if (!busy) state(configured ? messages[status.status] || status.status : 'Mô hình AI chưa được cấu hình.');
    if ($('index-actions')) $('index-actions').hidden = ready;
    controls();
    clearTimeout(indexTimer);
    if (['QUEUED', 'PROCESSING'].includes(status.status)) {
        indexTimer = setTimeout(() => indexStatus().catch(showError), 3000);
    }
}

async function selectSession(id, expectedDocumentId = null) {
    if (busy) return;
    generation++;
    const selectionGeneration = generation;
    clearTimeout(indexTimer);
    closeHistory();
    activePrivateFileToken = null;
    activePrivateFileName = null;
    if ($('selected-file-chip')) $('selected-file-chip').hidden = true;
    if ($('local-file-input')) $('local-file-input').value = '';
    const selected = await api('/api/assistant/sessions/' + encodeURIComponent(id));
    if (selectionGeneration !== generation) return;
    if (expectedDocumentId !== null && numericDocumentId(selected.documentId) !== numericDocumentId(expectedDocumentId)) {
        throw new Error('Phiên hỏi đáp không thuộc tài liệu đã chọn.');
    }
    session = selected;
    rememberSession(selected.id);
    currentDocumentId = selected.scopeType === 'GLOBAL_CORPUS' ? null : numericDocumentId(selected.documentId);
    setDocumentPickerVisibility(false);

    $('messages').replaceChildren();
    messagePage = 0;
    ready = false;

    const documentScoped = isDocumentScope(session, currentDocumentId);
    if ($('scope-label')) $('scope-label').textContent = documentScoped ? session.documentTitle : 'Kho học liệu EduRepo';
    if ($('clear-scope-btn')) $('clear-scope-btn').hidden = !documentScoped;
    if ($('rename-session')) $('rename-session').hidden = false;
    if ($('delete-session')) $('delete-session').hidden = false;

    controls();
    if (!session.accessible) {
        state('Hội thoại hoặc tài liệu không còn truy cập được.', true);
        return;
    }
    await loadMessages(true);
    if (selectionGeneration !== generation) return;
    if (documentScoped) await indexStatus();
    else {
        ready = true;
        state('Đang hỏi toàn bộ kho học liệu.');
    }
    if (selectionGeneration !== generation) return;
    await loadSessions();
    if (selectionGeneration !== generation) return;

    // Nếu hội thoại chưa có tin nhắn nào, không để màn hình trống trơn mà hiển thị card tài liệu kèm gợi ý (Ảnh 4 & 5)
    const hasMessages = $('messages').children.length > 0;
    if ($('welcome')) {
        $('welcome').hidden = hasMessages;
        if (!hasMessages) {
            if ($('welcome-title')) $('welcome-title').textContent = session.documentTitle;
            if ($('welcome-sub')) $('welcome-sub').textContent = 'Bạn có thể đặt câu hỏi hoặc chọn một trong các tác vụ nhanh bên dưới để EduRepo AI phân tích tài liệu này.';
            const panel = $('selected-doc-panel');
            if (panel) {
                panel.hidden = false;
                if ($('selected-doc-title')) {
                    $('selected-doc-title').textContent = session.documentTitle;
                    $('selected-doc-title').title = session.documentTitle;
                }
                if ($('selected-doc-status')) {
                    $('selected-doc-status').textContent = ready ? 'Sẵn sàng hỏi đáp' : 'Đang xử lý';
                }
            }
            setDocumentPickerVisibility(false);
        }
    }
}

let sourceRequest = 0;
let citationPopover = null;
let citationHideTimer = null;

function resolveSourceTarget(messageId, number, issuedSources = []) {
    const issued = (issuedSources || []).find(s => Number(s.number) === Number(number)) || null;
    let resolvedId = messageId;
    if (!resolvedId && issued?.url) {
        const match = issued.url.match(/^\/api\/assistant\/messages\/([A-Za-z0-9_-]+)\/sources\/(\d+)\/file(?:#page=\d+)?$/);
        if (match && Number(match[2]) === Number(number)) {
            resolvedId = match[1];
        }
    }
    if (!resolvedId) {
        return { messageId: null, source: issued, viewerUrl: null };
    }
    const hash = issued?.chunkId
        ? '#chunk-' + encodeURIComponent(issued.chunkId)
        : (issued?.page != null ? '#page=' + issued.page : '');
    const viewerUrl = `${base}/api/assistant/messages/${encodeURIComponent(resolvedId)}/sources/${encodeURIComponent(number)}/viewer${hash}`;
    return { messageId: resolvedId, source: issued, viewerUrl };
}

function jumpToSourcePage(messageId, number, issuedSources = []) {
    hideCitationPopover(true);
    const { viewerUrl } = resolveSourceTarget(messageId, number, issuedSources);
    if (viewerUrl && typeof window !== 'undefined' && typeof window.open === 'function') {
        window.open(viewerUrl, '_blank', 'noopener');
        return Promise.resolve();
    }
    return openSource(messageId, number, issuedSources);
}

function ensureCitationPopover() {
    if (citationPopover || typeof document.createElement !== 'function' || !document.body) return citationPopover;
    const pop = document.createElement('div');
    pop.id = 'assistant-citation-popover';
    pop.className = 'assistant-citation-popover';
    pop.setAttribute('role', 'tooltip');
    pop.hidden = true;
    pop.addEventListener('mouseenter', () => {
        if (citationHideTimer) {
            clearTimeout(citationHideTimer);
            citationHideTimer = null;
        }
    });
    pop.addEventListener('mouseleave', () => hideCitationPopover(false));
    document.body.append(pop);
    citationPopover = pop;
    return pop;
}

function hideCitationPopover(immediate = false) {
    if (citationHideTimer) {
        clearTimeout(citationHideTimer);
        citationHideTimer = null;
    }
    if (!citationPopover) return;
    if (immediate) {
        citationPopover.hidden = true;
        return;
    }
    citationHideTimer = setTimeout(() => {
        if (citationPopover) citationPopover.hidden = true;
    }, 180);
}

function positionCitationPopover(anchorEl, pop) {
    if (!anchorEl || typeof anchorEl.getBoundingClientRect !== 'function') return;
    const rect = anchorEl.getBoundingClientRect();
    const popWidth = Math.min(380, (window.innerWidth || 800) - 24);
    pop.style.width = popWidth + 'px';
    let left = rect.left + rect.width / 2 - popWidth / 2;
    left = Math.max(12, Math.min(left, (window.innerWidth || 800) - popWidth - 12));
    pop.style.left = Math.round(left) + 'px';

    const popHeight = pop.offsetHeight || 190;
    const showBelow = rect.top < popHeight + 20;
    const top = showBelow ? rect.bottom + 8 : rect.top - popHeight - 8;
    pop.style.top = Math.round(Math.max(8, top)) + 'px';
}

function sourceLocation(source) {
    if (!source) return '';
    if ((source.locationType === 'PAGE' || !source.locationType || source.locationType === 'UNKNOWN') && source.page != null) return 'Trang ' + source.page;
    if (source.locationType === 'PARAGRAPH' && source.paragraphNumber != null) return 'Đoạn ' + source.paragraphNumber;
    if (source.locationType === 'LINE' && source.startLine != null) {
        return 'Dòng ' + source.startLine + (source.endLine && source.endLine !== source.startLine ? '–' + source.endLine : '');
    }
    if (source.locationType === 'SECTION' && source.section) return 'Mục: ' + source.section;
    return source.section || 'Vị trí chưa xác định';
}

function sourceTranslationKey(messageId, number) {
    return messageId ? messageId + ':' + number : null;
}

function isVietnameseSource(source) {
    const language = String(source?.language || source?.documentLanguage || '').toLowerCase();
    return language === 'vi' || language.startsWith('vi-');
}

function sourceTranslation(messageId, number) {
    const key = sourceTranslationKey(messageId, number);
    if (!key) return Promise.reject(new Error('Không xác định được nguồn cần dịch.'));
    const cached = sourceTranslationCache.get(key);
    if (cached) return cached;
    const pending = api('/api/assistant/messages/' + messageId + '/sources/' + number + '/translation', 'POST')
        .then(result => {
            const translated = String(result?.translation || '').trim();
            if (!translated) throw new Error('Bộ dịch cục bộ không trả về nội dung.');
            return translated;
        })
        .catch(error => {
            // Cho phép thử lại sau khi bộ dịch cục bộ vừa được khởi động lại.
            if (typeof setTimeout === 'function') setTimeout(() => sourceTranslationCache.delete(key), 5000);
            else sourceTranslationCache.delete(key);
            throw error;
        });
    sourceTranslationCache.set(key, pending);
    return pending;
}

function preloadSourceTranslations(messageId, issuedSources = []) {
    return (issuedSources || []).reduce((queue, source) => queue.then(() => {
        const resolved = resolveSourceTarget(messageId, source.number, issuedSources);
        if (!resolved.messageId || isVietnameseSource(source) || !source.quote) return undefined;
        // LibreTranslate chạy cục bộ nên dịch tuần tự để không làm đầy worker
        // khi một câu trả lời có nhiều trích dẫn cùng xuất hiện.
        return sourceTranslation(resolved.messageId, source.number).catch(() => undefined);
    }), Promise.resolve());
}

function showCitationPopover(anchorEl, messageId, number, issuedSources = []) {
    const pop = ensureCitationPopover();
    if (!pop) return;
    if (citationHideTimer) {
        clearTimeout(citationHideTimer);
        citationHideTimer = null;
    }

    const resolved = resolveSourceTarget(messageId, number, issuedSources);
    const { source, viewerUrl } = resolved;
    const translationKey = sourceTranslationKey(resolved.messageId, number);
    pop.dataset.translationKey = translationKey || '';
    pop.replaceChildren();

    const header = document.createElement('div');
    header.className = 'citation-popover-header';

    const badge = document.createElement('span');
    badge.className = 'citation-popover-badge';
    badge.textContent = '[' + number + ']';

    const title = document.createElement('span');
    title.className = 'citation-popover-doc';
    title.textContent = source?.documentTitle || 'Nguồn trích dẫn';

    header.append(badge, title);

    const locParts = [sourceLocation(source)];
    if (source?.section && !locParts[0].includes(source.section) && source.section !== 'Trang ' + source?.page) locParts.push(source.section);
    if (locParts.length) {
        const loc = document.createElement('span');
        loc.className = 'citation-popover-page';
        loc.textContent = locParts.join(' · ');
        header.append(loc);
    }
    pop.append(header);

    const quoteBox = document.createElement('blockquote');
    quoteBox.className = 'citation-popover-quote';
    quoteBox.textContent = source?.quote || 'Nhấn để mở đoạn trích trong tài liệu.';
    if (viewerUrl) {
        quoteBox.title = 'Nhấn để mở trang này trong tài liệu';
        quoteBox.addEventListener('click', () => jumpToSourcePage(messageId, number, issuedSources));
    }
    pop.append(quoteBox);

    if (source?.highlightStatus === 'HIGHLIGHT_UNAVAILABLE') {
        const limitation = document.createElement('p');
        limitation.className = 'citation-popover-page';
        limitation.textContent = 'Không thể xác nhận vị trí tô sáng; hệ thống sẽ mở nguồn và giữ nguyên đoạn trích này để đối chiếu.';
        pop.append(limitation);
    }

    if (resolved.messageId && !isVietnameseSource(source)) {
        const translationBox = document.createElement('section');
        translationBox.className = 'citation-popover-translation';
        translationBox.setAttribute('aria-live', 'polite');
        const translationLabel = document.createElement('strong');
        translationLabel.textContent = 'Bản dịch tiếng Việt';
        const translationText = document.createElement('span');
        translationText.textContent = 'Đang dịch riêng đoạn trích này…';
        translationBox.append(translationLabel, translationText);
        pop.append(translationBox);

        sourceTranslation(resolved.messageId, number).then(translated => {
            if (pop.dataset.translationKey !== translationKey) return;
            translationText.textContent = translated;
            positionCitationPopover(anchorEl, pop);
        }).catch(error => {
            if (pop.dataset.translationKey !== translationKey) return;
            translationText.textContent = error.message || 'Bộ dịch miễn phí trên máy chưa sẵn sàng.';
            translationBox.dataset.error = 'true';
            positionCitationPopover(anchorEl, pop);
        });
    }

    const footer = document.createElement('div');
    footer.className = 'citation-popover-footer';

    if (viewerUrl) {
        const jumpLink = document.createElement('a');
        jumpLink.className = 'citation-popover-jump';
        jumpLink.href = viewerUrl;
        jumpLink.target = '_blank';
        jumpLink.rel = 'noopener';
        jumpLink.textContent = source?.page != null
            ? 'Mở đến trang ' + source.page + ' ↗'
            : 'Mở trang trích dẫn ↗';
        jumpLink.addEventListener('click', () => hideCitationPopover(true));
        footer.append(jumpLink);
    }

    const detailBtn = document.createElement('button');
    detailBtn.type = 'button';
    detailBtn.className = 'citation-popover-detail';
    detailBtn.textContent = 'Chi tiết & dịch';
    detailBtn.addEventListener('click', () => {
        hideCitationPopover(true);
        openSource(messageId, number, issuedSources).catch(showError);
    });
    footer.append(detailBtn);

    pop.append(footer);
    pop.hidden = false;
    positionCitationPopover(anchorEl, pop);
}

function attachCitationHoverPreviews(container, messageId, issuedSources = []) {
    if (!container || typeof container.querySelectorAll !== 'function') return;
    container.querySelectorAll('.assistant-citation').forEach(btn => {
        const rawNum = btn.getAttribute('data-source-number') || btn.textContent.replace(/[^\d]/g, '');
        const number = Number(rawNum);
        if (!number) return;
        btn.addEventListener('mouseenter', () => showCitationPopover(btn, messageId, number, issuedSources));
        btn.addEventListener('mouseleave', () => hideCitationPopover(false));
        btn.addEventListener('focus', () => showCitationPopover(btn, messageId, number, issuedSources));
        btn.addEventListener('blur', () => hideCitationPopover(false));
    });
}

function resolvedMessageId(message) {
    if (message?.id) return message.id;
    const firstSource = message?.sources?.[0];
    if (!firstSource) return null;
    return resolveSourceTarget(null, firstSource.number, message.sources).messageId;
}

async function copyAnswer(content, control) {
    const text = String(content || '').trim();
    if (!text) return;
    if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(text);
    } else {
        const fallback = document.createElement('textarea');
        fallback.value = text;
        fallback.setAttribute('readonly', '');
        fallback.style.position = 'fixed';
        fallback.style.opacity = '0';
        document.body.append(fallback);
        fallback.select();
        const copied = document.execCommand('copy');
        fallback.remove();
        if (!copied) throw new Error('Không thể sao chép tự động. Hãy chọn nội dung và sao chép thủ công.');
    }
    const original = control.getAttribute('aria-label');
    control.classList.add('is-active');
    control.setAttribute('aria-label', 'Đã sao chép');
    control.querySelector('span').textContent = 'Đã sao chép';
    setTimeout(() => {
        control.classList.remove('is-active');
        control.setAttribute('aria-label', original || 'Sao chép câu trả lời');
        control.querySelector('span').textContent = 'Sao chép';
    }, 1600);
}

async function submitFeedback(messageId, rating, actions) {
    if (!messageId || actions.dataset.feedbackPending === 'true' || actions.dataset.feedback) return;
    actions.dataset.feedbackPending = 'true';
    actions.querySelectorAll('[data-rating]').forEach(control => { control.disabled = true; });
    try {
        await api('/api/assistant/messages/' + encodeURIComponent(messageId) + '/feedback', 'POST', { rating });
        actions.dataset.feedback = rating;
        actions.querySelectorAll('[data-rating]').forEach(control => {
            const selected = control.dataset.rating === rating;
            control.classList.toggle('is-active', selected);
            control.setAttribute('aria-pressed', String(selected));
        });
        state(rating === 'HELPFUL' ? 'Cảm ơn bạn đã đánh giá câu trả lời hữu ích.' : 'Đã ghi nhận phản hồi để cải thiện câu trả lời.');
    } catch (error) {
        if (error.status === 409 && error.code === 'FEEDBACK_ALREADY_SUBMITTED') {
            actions.dataset.feedback = 'EXISTING';
            delete actions.dataset.feedbackPending;
            actions.querySelectorAll('[data-rating]').forEach(control => { control.disabled = true; });
            if (session) await loadMessages(true);
            state('Câu trả lời này đã có phản hồi trước đó.');
            return;
        }
        delete actions.dataset.feedbackPending;
        actions.querySelectorAll('[data-rating]').forEach(control => { control.disabled = false; });
        throw error;
    }
}

function appendMessageActions(article, message) {
    if (message.role === 'USER' || !String(message.content || '').trim()) return;
    const actions = document.createElement('div');
    actions.className = 'assistant-message-actions';
    const messageId = resolvedMessageId(message);

    const copy = document.createElement('button');
    copy.type = 'button';
    copy.className = 'assistant-message-action';
    copy.setAttribute('aria-label', 'Sao chép câu trả lời');
    copy.innerHTML = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><rect x="9" y="9" width="11" height="11" rx="2"></rect><path d="M15 9V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h3"></path></svg><span>Sao chép</span>';
    copy.addEventListener('click', () => copyAnswer(message.content, copy).catch(showError));
    actions.append(copy);

    if (messageId) {
        const feedback = message.feedback || '';
        actions.dataset.feedback = feedback;
        for (const [rating, label, path] of [
            ['HELPFUL', 'Hữu ích', '<path d="M7 10v10H4a2 2 0 0 1-2-2v-6a2 2 0 0 1 2-2h3Zm0 10h9.2a2 2 0 0 0 1.9-1.4l2.5-7A2 2 0 0 0 18.7 9H14l.7-3.2A2.3 2.3 0 0 0 12.5 3L7 10Z"></path>'],
            ['UNHELPFUL', 'Chưa hữu ích', '<path d="M7 14V4H4a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h3Zm0-10h9.2a2 2 0 0 1 1.9 1.4l2.5 7a2 2 0 0 1-1.9 2.6H14l.7 3.2a2.3 2.3 0 0 1-2.2 2.8L7 14Z"></path>']
        ]) {
            const control = document.createElement('button');
            control.type = 'button';
            control.className = 'assistant-message-action assistant-feedback-action';
            control.dataset.rating = rating;
            control.setAttribute('aria-label', `Đánh giá câu trả lời: ${label}`);
            control.setAttribute('aria-pressed', String(feedback === rating));
            control.innerHTML = `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">${path}</svg><span>${label}</span>`;
            control.disabled = Boolean(feedback);
            control.classList.toggle('is-active', feedback === rating);
            control.addEventListener('click', () => submitFeedback(messageId, rating, actions).catch(showError));
            actions.append(control);
        }
    }
    article.append(actions);
}

async function openSource(messageId, number, issuedSources = []) {
    const request = ++sourceRequest;
    if ($('source-dialog').open) $('source-dialog').close();
    if (!messageId) {
        const issued = issuedSources.find(source => source.number === number);
        const match = issued?.url?.match(/^\/api\/assistant\/messages\/([A-Za-z0-9_-]+)\/sources\/(\d+)\/file(?:#page=\d+)?$/);
        if (!match || Number(match[2]) !== number) throw new Error('Nguồn này chưa sẵn sàng. Hãy mở lại hội thoại để thử lại.');
        messageId = match[1];
    }
    const source = await api('/api/assistant/messages/' + messageId + '/sources/' + number);
    if (request !== sourceRequest) return;
    const expected = '/api/assistant/messages/' + messageId + '/sources/' + number + '/file';
    const expectedUrl = expected + (source.page == null ? '' : '#page=' + source.page);
    if (source.url !== expectedUrl) throw new Error('Nguồn không hợp lệ.');
    $('source-title').textContent = source.documentTitle;
    const languageName = code => {
        if (!code || code === 'und') return 'Chưa xác định';
        try { return new Intl.DisplayNames(['vi'], { type: 'language' }).of(code); }
        catch { return code; }
    };
    $('source-location').textContent = ['Phiên bản ' + source.version, sourceLocation(source),
        source.section && sourceLocation(source).includes(source.section) ? null : source.section,
        'Ngôn ngữ tài liệu: ' + languageName(source.documentLanguage),
        'Đoạn trích: ' + languageName(source.language)].filter(Boolean).join(' · ');
    $('source-quote').textContent = source.quote;
    const highlightStatus = $('source-highlight-status');
    if (highlightStatus) highlightStatus.textContent = source.highlightStatus === 'HIGHLIGHT_UNAVAILABLE'
        ? 'Không thể xác nhận vị trí tô sáng. Đoạn trích gốc vẫn được giữ để bạn đối chiếu.'
        : 'Vị trí trích dẫn đã được xác nhận theo chỉ mục hiện hành.';
    $('source-link').href = base + expected.replace(/\/file$/, '/viewer')
        + (source.chunkId ? '#chunk-' + encodeURIComponent(source.chunkId) : '');
    const translation = $('source-translation');
    translation.hidden = source.language?.startsWith('vi');
    translation.textContent = translation.hidden ? '' : 'Đang dịch đoạn trích sang tiếng Việt…';
    if (!$('source-dialog').open) $('source-dialog').showModal();
    if (!translation.hidden) {
        try {
            const translated = await sourceTranslation(messageId, number);
            if (request === sourceRequest) translation.textContent = 'Bản dịch tự động:\n' + translated;
        } catch (error) {
            if (request === sourceRequest) translation.textContent = error.message || 'Hiện chưa dịch được đoạn trích này. Bạn vẫn có thể đọc nguyên văn bên trên.';
        }
    }
}

function renderMessage(message, fragment) {
    const article = document.createElement('article');
    article.className = 'assistant-message';
    article.dataset.role = message.role;

    const heading = document.createElement('h3');
    if (message.role === 'USER') {
        heading.textContent = 'Bạn';
    } else {
        heading.className = 'assistant-msg-bot-header';
        const avatar = document.createElement('span');
        avatar.className = 'assistant-msg-bot-avatar';
        avatar.innerHTML = '<svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg>';
        const name = document.createElement('span');
        name.textContent = 'EduRepo AI';
        heading.append(avatar, name);
    }
    article.append(heading);

    const body = document.createElement('div');
    body.className = 'assistant-msg-body';
    article.append(body);

    if (message.role === 'USER') {
        const p = document.createElement('p');
        p.textContent = message.content;
        body.append(p);
    } else if (!renderDocumentCards(document, body, message.documents, message.resultMessage)) {
        renderMarkdown(
            document,
            body,
            message.content || 'Đang tìm nguồn và tạo câu trả lời…',
            new Set((message.sources || []).map(s => s.number)),
            n => jumpToSourcePage(message.id, n, message.sources || []).catch(showError)
        );
        attachCitationHoverPreviews(body, message.id, message.sources || []);
        preloadSourceTranslations(message.id, message.sources || []);
        // Ẩn ghi chú "Phạm vi: ..." còn sót trong các tin nhắn cũ đã lưu.
        body.querySelectorAll(':scope > p').forEach(p => {
            if (/^\s*Phạm vi\s*:/i.test(p.textContent)) p.remove();
        });
    }

    // Không hiện nhãn "Nguồn: toàn bộ kho học liệu" — chỉ giữ khi hỏi theo tài liệu/tệp riêng.
    if (message.role !== 'USER' && message.scope && message.scope !== CHAT_SCOPES.GLOBAL) {
        const scopeBadge = document.createElement('p');
        scopeBadge.className = 'assistant-scope-badge';
        const scopeName = message.scope === CHAT_SCOPES.DOCUMENT ? session?.documentTitle
            : message.scope === CHAT_SCOPES.PRIVATE_FILE ? activePrivateFileName : '';
        scopeBadge.textContent = scopeDescription(message.scope, scopeName);
        body.append(scopeBadge);
    }

    if (message.role !== 'USER' && message.inventory?.hasNext && message.inventory?.nextPageQuery) {
        appendInventoryLoadMore(body, message.inventory);
    }

    appendMessageActions(article, message);
    fragment.append(article);
}

function appendInventoryLoadMore(container, inventory) {
    let current = inventory;
    const moreWrap = document.createElement('div');
    moreWrap.className = 'assistant-inventory-pagination';
    const moreBtn = document.createElement('button');
    moreBtn.type = 'button';
    moreBtn.className = 'assistant-inline-action assistant-inventory-more-btn';
    moreBtn.textContent = 'Xem thêm';
    moreBtn.addEventListener('click', async () => {
        if (!current?.hasNext || !current?.nextPageQuery || moreBtn.disabled) return;
        moreBtn.disabled = true;
        moreBtn.textContent = 'Đang tải thêm…';
        try {
            const nextQuery = current.nextPageQuery;
            const isAdminUser = $('main-content')?.dataset.admin === 'true';
            const endpoint = (nextQuery.scope === 'MY_DOCUMENTS' && !isAdminUser)
                ? '/api/assistant/inventory/my-documents'
                : '/api/admin/assistant/inventory/query';
            const payload = {
                intent: nextQuery.intent,
                scope: nextQuery.scope,
                statuses: nextQuery.statuses,
                pendingQueueGroup: nextQuery.pendingQueueGroup,
                uploaderQuery: nextQuery.uploaderQuery,
                facultyQuery: nextQuery.facultyQuery,
                departmentQuery: nextQuery.departmentQuery,
                categoryQuery: nextQuery.categoryQuery,
                documentId: nextQuery.documentId,
                fromDate: nextQuery.fromDate,
                toDate: nextQuery.toDate,
                lastDays: nextQuery.lastDays,
                dateField: nextQuery.dateField,
                keyword: nextQuery.keyword,
                page: nextQuery.nextPage,
                size: nextQuery.size,
                sessionId: session?.id || current.sessionId || null
            };
            const nextData = await api(endpoint, 'POST', payload);
            const pageBlock = document.createElement('div');
            pageBlock.className = 'assistant-inventory-page-block';
            renderMarkdown(document, pageBlock, nextData.answer || '');
            container.insertBefore(pageBlock, moreWrap);
            current = nextData;
            if (current.hasNext && current.nextPageQuery) {
                moreBtn.disabled = false;
                moreBtn.textContent = 'Xem thêm';
            } else {
                moreWrap.remove();
            }
            scrollToLatest();
        } catch (error) {
            moreBtn.disabled = false;
            moreBtn.textContent = 'Xem thêm';
            showError(error);
        }
    });
    moreWrap.append(moreBtn);
    container.append(moreWrap);
}

async function loadMessages(reset = true) {
    const id = session.id, currentGeneration = generation;
    const messages = $('messages');
    const previousHeight = messages?.scrollHeight || 0;
    const previousTop = messages?.scrollTop || 0;
    const page = await api('/api/assistant/sessions/' + id + '/messages?page=' + messagePage);
    if (currentGeneration !== generation) return;
    const fragment = document.createDocumentFragment();
    page.items.forEach(m => renderMessage(m, fragment));
    if (reset) messages.replaceChildren(fragment);
    else messages.prepend(fragment);
    if (reset) messages.scrollTop = messages.scrollHeight;
    else messages.scrollTop = previousTop + (messages.scrollHeight - previousHeight);
    if ($('older-messages')) $('older-messages').hidden = !page.hasNext;

    const last = page.items.at(-1), lastUser = [...page.items].reverse().find(m => m.role === 'USER');
    if (reset && last?.status === 'FAILED' && lastUser) {
        $('messages').append(button('Thử lại câu hỏi trước', () => send(lastUser.content)));
    }
}

function clearComposerInput() {
    const q = $('question');
    if (q) {
        q.value = '';
        q.style.height = '24px';
    }
    const box = document.querySelector('.edurepo-capsule-input-box');
    if (box) {
        box.style.borderRadius = '9999px';
        box.style.height = '48px';
        box.style.maxHeight = '52px';
    }
    updateSendBtnState();
}

async function send(question, clientMessageId = crypto.randomUUID()) {
    if (busy) return;

    // A known document context must create a matching authenticated session;
    // it must never silently fall through to the global endpoint.
    try {
        if (requiresDocumentSession({ privateFileToken: activePrivateFileToken, session, currentDocumentId })) {
            await createSession(currentDocumentId);
        }
    } catch (error) {
        restoreQuestionIfEmpty(question);
        throw error;
    }
    const activeScope = resolveChatScope({
        privateFileToken: activePrivateFileToken,
        session,
        currentDocumentId
    });
    clearComposerInput();
    setDocumentPickerVisibility(false);

    // Luồng 1: Hỏi đáp dựa trên tệp riêng tải lên từ máy tính (Requirement 1)
    if (activeScope === CHAT_SCOPES.PRIVATE_FILE) {
        busy = true;
        controls();
        state('Đang tìm câu trả lời từ tài liệu máy tính…');
        if ($('welcome')) $('welcome').hidden = true;

        renderMessage({ role: 'USER', content: question, status: 'COMPLETED' }, $('messages'));
        scrollToLatest(true);

        const loadingMsg = document.createElement('article');
        loadingMsg.className = 'assistant-message';
        loadingMsg.dataset.role = 'MODEL';
        loadingMsg.innerHTML = '<h3 class="assistant-msg-bot-header"><span class="assistant-msg-bot-avatar"><svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg></span><span>EduRepo AI</span></h3><div><p style="color:#64748b;font-style:italic">Đang xử lý câu hỏi với tài liệu tải lên…</p></div>';
        $('messages').append(loadingMsg);

        try {
            const answer = await api('/api/assistant/private-files/' + activePrivateFileToken + '/messages', 'POST', { question, clientMessageId });
            loadingMsg.remove();
            renderMessage({ role: 'MODEL', content: answer.answer, status: answer.status,
                scope: answer.scope || CHAT_SCOPES.PRIVATE_FILE }, $('messages'));
            resetComposerIfEmpty();
            updateSendBtnState();
            state('Đã trả lời từ tệp ' + activePrivateFileName);
            scrollToLatest();
        } catch (error) {
            loadingMsg.remove();
            if (['PRIVATE_FILE_EXPIRED', 'PRIVATE_FILE_NOT_FOUND', 'PRIVATE_FILE_ACCESS_DENIED'].includes(error.code)) {
                activePrivateFileToken = null;
                activePrivateFileName = null;
                state(error.code === 'PRIVATE_FILE_EXPIRED' ? 'Tệp riêng đã hết hạn. Hãy tải tệp lên lại.' : error.message, true);
            }
            showError(error);
            // Giữ lại nội dung câu hỏi trong ô nhập để người dùng không bị mất (Requirement 4)
            restoreQuestionIfEmpty(question);
            updateSendBtnState();
        } finally {
            busy = false;
            controls();
        }
        return;
    }

    // Luồng 2: Chưa chọn session tài liệu -> Tìm kiếm toàn bộ kho tài liệu EduRepo (No LLM, Direct MySQL)
    if (activeScope === CHAT_SCOPES.GLOBAL) {
        busy = true;
        controls();
        state('Đang tra cứu kho học liệu EduRepo…');
        if ($('welcome')) $('welcome').hidden = true;

        renderMessage({ role: 'USER', content: question, status: 'COMPLETED' }, $('messages'));
        scrollToLatest(true);

        const loadingMsg = document.createElement('article');
        loadingMsg.className = 'assistant-message';
        loadingMsg.dataset.role = 'MODEL';
        loadingMsg.innerHTML = '<h3 class="assistant-msg-bot-header"><span class="assistant-msg-bot-avatar"><svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg></span><span>EduRepo AI</span></h3><div><p style="color:#64748b;font-style:italic">Đang tìm kiếm tài liệu phù hợp…</p></div>';
        $('messages').append(loadingMsg);

        try {
            const activeGlobalSessionId = session?.scopeType === 'GLOBAL_CORPUS' ? session.id : null;
            const answer = await api('/api/assistant/chat', 'POST', { question, clientMessageId, sessionId: activeGlobalSessionId });
            loadingMsg.remove();
            if (answer.sessionId) {
                session = {
                    id: answer.sessionId,
                    documentId: 0,
                    title: question.slice(0, 160),
                    documentTitle: 'Kho học liệu EduRepo',
                    accessible: true,
                    scopeType: 'GLOBAL_CORPUS'
                };
                rememberSession(answer.sessionId);
                controls();
            }
            renderMessage({
                role: 'ASSISTANT',
                content: answer.answer,
                status: 'COMPLETED',
                sources: answer.sources || [],
                documents: answer.documents || [],
                resultMessage: answer.message || '',
                scope: answer.scope || CHAT_SCOPES.GLOBAL,
                inventory: answer.inventory || null
            }, $('messages'));
            resetComposerIfEmpty();
            updateSendBtnState();
            state('Đã tìm kiếm xong.');
            // Global-corpus exchanges are persisted by the backend; refresh the sidebar history.
            await loadSessions();
            scrollToLatest();
        } catch (error) {
            loadingMsg.remove();
            showError(error);
            restoreQuestionIfEmpty(question);
            updateSendBtnState();
        } finally {
            busy = false;
            controls();
        }
        return;
    }

    // Luồng 3: Hỏi đáp trong session tài liệu.
    // Luôn gửi câu hỏi về backend để AssistantQueryRouter phân luồng. Các câu hỏi
    // catalog/metadata/FAQ chỉ dùng database nên không được chặn khi OpenAI chưa
    // cấu hình hoặc index tài liệu chưa READY. Backend chỉ yêu cầu OpenAI/index
    // đối với câu hỏi thực sự cần RAG.
    if (!isDocumentScope(session, currentDocumentId)) {
        throw new Error('Phiên hỏi đáp không khớp với tài liệu đang mở.');
    }
    busy = true;
    controls();
    const currentSession = session.id;
    state('Đang tìm nguồn…');

    let polling = false;
    const progressTimer = setInterval(async () => {
        if (polling) return;
        polling = true;
        try {
            const progress = await api('/api/assistant/sessions/' + currentSession + '/messages');
            const pending = progress.items.at(-1);
            if (busy && session?.id === currentSession && pending?.status === 'PENDING') {
                state(pending.code === 'GENERATING' ? 'Đang tạo câu trả lời với AI…' : 'Đang tìm nguồn…');
            }
        } catch (_) {}
        finally { polling = false; }
    }, 1500);

    const retry = button('Kiểm tra / thử lại lượt hỏi', () => {
        retry.remove();
        send(question, clientMessageId);
    });
    try {
        if ($('welcome')) $('welcome').hidden = true;
        const answer = await api('/api/assistant/sessions/' + currentSession + '/messages', 'POST', { question, clientMessageId });
        if (answer.status === 'PENDING') {
            state('Lượt hỏi vẫn đang được xử lý. Bạn có thể kiểm tra lại.');
            $('messages').append(retry);
        } else {
            resetComposerIfEmpty();
            updateSendBtnState();
            messagePage = 0;
            await loadMessages(true);
            state(answer.status === 'FAILED' ? answer.answer : 'Đã trả lời. Chọn trích dẫn để xem nguồn.', answer.status === 'FAILED');
        }
    } catch (error) {
        showError(error);
        // Giữ lại nội dung câu hỏi để người dùng không mất (Requirement 4)
        restoreQuestionIfEmpty(question);
        updateSendBtnState();
        try { messagePage = 0; await loadMessages(true); } catch (_) {}
        if (!error.status) $('messages').append(retry);
        if ([401, 403, 404].includes(error.status)) ready = false;
    } finally {
        clearInterval(progressTimer);
        busy = false;
        controls();
    }
}

// Lắng nghe sự kiện form và nhập liệu (Requirement 4)
$('question-form')?.addEventListener('submit', event => {
    event.preventDefault();
    const q = $('question').value.trim();
    if (q) send(q).catch(showError);
});

$('question')?.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
        event.preventDefault();
        $('question-form').requestSubmit();
    }
});

$('question')?.addEventListener('input', () => {
    const q = $('question');
    const box = document.querySelector('.edurepo-capsule-input-box');
    q.style.height = 'auto';
    const newHeight = Math.min(q.scrollHeight, 120);
    q.style.height = (newHeight > 24 ? newHeight : 24) + 'px';
    if (box) {
        if (newHeight > 32) {
            box.style.borderRadius = '24px';
            box.style.height = 'auto';
            box.style.maxHeight = '140px';
        } else {
            box.style.borderRadius = '9999px';
            box.style.height = '48px';
            box.style.maxHeight = '52px';
        }
    }
    updateSendBtnState();
});

// Nút New chat (+ Cuộc trò chuyện mới)
$('new-session')?.addEventListener('click', () => {
    if (busy) return;
    rememberSession();
    generation++;
    session = null;
    currentDocumentId = null;
    ready = false;
    activePrivateFileToken = null;
    activePrivateFileName = null;
    if ($('selected-file-chip')) $('selected-file-chip').hidden = true;
    if ($('local-file-input')) $('local-file-input').value = '';
    clearTimeout(indexTimer);
    closeHistory();
    controls();

    $('messages').replaceChildren();
    if ($('welcome')) $('welcome').hidden = false;
    if ($('welcome-title')) $('welcome-title').textContent = 'Bạn muốn học điều gì hôm nay?';
    if ($('welcome-sub')) $('welcome-sub').textContent = 'Tra cứu học liệu số, tóm tắt tài liệu PDF hoặc đặt câu hỏi học thuật từ kho kiến thức EduRepo.';
    if ($('selected-doc-panel')) $('selected-doc-panel').hidden = true;
    if ($('document-search')) $('document-search').value = '';
    showAllDocs = false;
    setDocumentPickerVisibility(true);
    if ($('clear-scope-btn')) $('clear-scope-btn').hidden = true;
    if ($('scope-label')) $('scope-label').textContent = 'Kho học liệu EduRepo';
    if ($('older-messages')) $('older-messages').hidden = true;
    if ($('index-actions')) $('index-actions').hidden = true;
    document.querySelectorAll('.edurepo-doc-card').forEach(c => c.classList.remove('selected'));
    document.querySelectorAll('.edurepo-session-item').forEach(item => item.setAttribute('aria-current', 'false'));

    state('Đang hỏi toàn bộ kho học liệu. Bạn có thể chọn một tài liệu để thu hẹp phạm vi.');
    documents().catch(showError);
});

// Nút xóa phạm vi tài liệu (để hỏi toàn kho)
$('clear-scope-btn')?.addEventListener('click', () => {
    if (busy) return;
    rememberSession();
    generation++;
    clearTimeout(indexTimer);
    session = null;
    currentDocumentId = null;
    ready = false;
    if ($('scope-label')) $('scope-label').textContent = 'Kho học liệu EduRepo';
    if ($('clear-scope-btn')) $('clear-scope-btn').hidden = true;
    $('messages').replaceChildren();
    if ($('welcome')) $('welcome').hidden = false;
    if ($('welcome-title')) $('welcome-title').textContent = 'Bạn muốn học điều gì hôm nay?';
    if ($('welcome-sub')) $('welcome-sub').textContent = 'Tra cứu học liệu số, tóm tắt tài liệu PDF hoặc đặt câu hỏi học thuật từ kho kiến thức EduRepo.';
    if ($('selected-doc-panel')) $('selected-doc-panel').hidden = true;
    if ($('document-search')) $('document-search').value = '';
    showAllDocs = false;
    setDocumentPickerVisibility(true);
    document.querySelectorAll('.edurepo-doc-card').forEach(c => c.classList.remove('selected'));
    state('Đã chuyển sang chế độ hỏi toàn bộ kho học liệu.');
    documents().catch(showError);
});

// Lắng nghe 3 nút gợi ý tác vụ nhanh (Ảnh 5)
document.querySelectorAll('.edurepo-sugg-pill-btn').forEach(btn => {
    btn.addEventListener('click', () => {
        const action = btn.dataset.action;
        let promptText = '';
        if (action === 'summarize') {
            promptText = session ? 'Tóm tắt nội dung chính và lập dàn ý tài liệu này' : 'Tóm tắt các tài liệu nổi bật nhất trên website';
        } else if (action === 'quiz') {
            promptText = session ? 'Tạo danh sách các câu hỏi ôn tập quan trọng từ tài liệu này' : 'Tạo các câu hỏi trắc nghiệm ôn tập kiến thức cơ bản';
        } else if (action === 'concept') {
            promptText = session ? 'Tra cứu và giải thích các khái niệm, thuật ngữ quan trọng trong tài liệu này' : 'Giải thích các khái niệm học thuật cơ bản';
        }
        if (promptText) {
            $('question').value = promptText;
            updateSendBtnState();
            send(promptText).catch(showError);
        }
    });
});

// Nút “+” – Thêm tài liệu từ máy tính (Requirement 1)
const localFileInput = $('local-file-input');
const uploadFileBtn = $('upload-file-btn');
const fileChip = $('selected-file-chip');
const fileNameEl = $('selected-file-name');
const fileStatusEl = $('selected-file-status');
const removeFileBtn = $('remove-selected-file-btn');

uploadFileBtn?.addEventListener('click', () => {
    if (localFileInput) {
        localFileInput.value = '';
        localFileInput.click();
    }
});

localFileInput?.addEventListener('change', async () => {
    const file = localFileInput.files?.[0];
    if (!file) return;

    if (fileChip) fileChip.hidden = false;
    if (fileNameEl) {
        fileNameEl.textContent = file.name;
        fileNameEl.title = file.name;
    }
    if (fileStatusEl) {
        fileStatusEl.textContent = 'Đang tải lên và xử lý…';
        fileStatusEl.className = 'file-chip-status uploading';
    }

    try {
        const formData = new FormData();
        formData.append('file', file);
        const headers = { Accept: 'application/json' };
        headers[csrfHeader] = csrf;

        const response = await fetch(base + '/api/assistant/private-files', {
            method: 'POST',
            headers,
            credentials: 'same-origin',
            body: formData
        });

        const data = await response.json();
        if (!response.ok) {
            throw new Error(data?.detail || 'Không thể xử lý tệp này.');
        }

        activePrivateFileToken = data.token;
        activePrivateFileName = file.name;
        setDocumentPickerVisibility(false);
        if (fileStatusEl) {
            const expires = data.expiresAt ? new Date(data.expiresAt).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' }) : null;
            fileStatusEl.textContent = 'Đã sẵn sàng (' + (data.blocks ?? data.blockCount ?? 0) + ' đoạn)'
                + (expires ? ' · hết hạn ' + expires : '');
            fileStatusEl.className = 'file-chip-status ready';
        }
        state('Đã thêm tài liệu: ' + file.name + '. Hãy đặt câu hỏi.');
        $('question')?.focus();
        updateSendBtnState();
    } catch (err) {
        activePrivateFileToken = null;
        activePrivateFileName = null;
        if (fileStatusEl) {
            fileStatusEl.textContent = 'Thất bại: ' + (err.message || 'Lỗi đọc tệp');
            fileStatusEl.className = 'file-chip-status error';
        }
        state('Tải tài liệu thất bại: ' + err.message, true);
    }
});

removeFileBtn?.addEventListener('click', () => {
    activePrivateFileToken = null;
    activePrivateFileName = null;
    if (localFileInput) localFileInput.value = '';
    if (fileChip) fileChip.hidden = true;
    if (!session && !$('messages')?.children.length) setDocumentPickerVisibility(true);
    state(session ? ('Đang chọn: ' + session.documentTitle) : 'Đã xóa tài liệu tải lên.');
    updateSendBtnState();
});

// Nút đóng cảnh báo trạng thái
$('dismiss-status-btn')?.addEventListener('click', () => {
    if ($('status-banner')) $('status-banner').hidden = true;
});

// Tab chuyển đổi [ Chat | Work ] ở trung tâm Topbar (Ảnh 3)
$('tab-chat')?.addEventListener('click', () => {
    $('tab-chat')?.classList.add('active');
    $('tab-work')?.classList.remove('active');
    $('canvas-content')?.classList.remove('view-work');
});

$('tab-work')?.addEventListener('click', () => {
    $('tab-work')?.classList.add('active');
    $('tab-chat')?.classList.remove('active');
    $('canvas-content')?.classList.add('view-work');
    if (session && $('selected-doc-panel')) {
        $('welcome').hidden = false;
        $('selected-doc-panel').hidden = false;
    }
});

// Câu hỏi gợi ý khi chọn tài liệu hoặc gợi ý quản trị (Requirement 3)
document.querySelectorAll('.edurepo-sugg-chip').forEach(btn => {
    btn.addEventListener('click', () => {
        if (btn.id === 'assistant-reindex-stale' || btn.id === 'assistant-reindex-all' || btn.id === 'admin-rubric-quick-btn') return;
        const promptText = btn.dataset.prompt || btn.textContent.trim();
        const qInput = $('question');
        if (qInput) {
            qInput.value = promptText;
            qInput.style.height = 'auto';
            qInput.style.height = Math.min(qInput.scrollHeight, 120) + 'px';
            qInput.focus();
            updateSendBtnState();
            if (btn.dataset.autoSend === 'true') {
                send(promptText).catch(showError);
            }
        }
    });
});

const operationsUrl = '/api/assistant/operations';
const operationLabels = {
    PREPARED: 'Chờ xác nhận', EXECUTING: 'Đang thực hiện', SUCCEEDED: 'Hoàn tất',
    FAILED: 'Thất bại', CANCELED: 'Đã hủy', EXPIRED: 'Hết hạn'
};
let activeOperation;
let operationBusy = false;

function syncOperationButtons() {
    const awaiting = activeOperation?.status === 'PREPARED';
    const executing = activeOperation?.status === 'EXECUTING';
    for (const id of ['assistant-reindex-all', 'assistant-reindex-stale', 'reindex']) {
        const button = $(id);
        if (button) button.disabled = operationBusy || awaiting || executing;
    }
    for (const id of ['assistant-operation-confirm', 'assistant-operation-cancel']) {
        const button = $(id);
        if (!button) continue;
        button.hidden = !awaiting;
        button.disabled = operationBusy || !awaiting;
    }
}

function showOperation(operation, moveFocus = false) {
    const card = $('assistant-operation-card');
    if (!card || !operation) return;
    activeOperation = operation;
    const target = operation.scope === 'ALL' ? 'Toàn bộ tài liệu đã công bố'
        : operation.scope === 'STALE' ? 'Tài liệu có chỉ mục cũ, lỗi hoặc chưa được lập'
            : 'Tài liệu đã công bố #' + operation.targetId;
    $('assistant-operation-state').textContent = operationLabels[operation.status] || 'Đang kiểm tra';
    $('assistant-operation-preview').textContent = operation.result
        ? target + ' · Đã đưa ' + operation.result.enqueued + ' tài liệu vào hàng đợi.'
        : target + ' · Sau khi xác nhận, hệ thống sẽ đưa ' + operation.expectedDocuments
            + ' tài liệu vào hàng đợi tạo chỉ mục mới.';
    $('assistant-operation-error').textContent = operation.errorCode === 'CONFLICT'
        ? 'Dữ liệu đã thay đổi. Hãy tạo đề xuất mới.' : '';
    $('assistant-operation-details').textContent = 'Mã thao tác ' + operation.operationId
        + ' · Tài khoản #' + operation.actorId + ' · Hết hạn '
        + new Date(operation.expiresAt).toLocaleString('vi-VN');
    card.hidden = false;
    syncOperationButtons();
    if (moveFocus) card.focus();
}

async function requestReindex(scope, documentId) {
    if (operationBusy || activeOperation?.status === 'PREPARED') return;
    operationBusy = true;
    syncOperationButtons();
    try {
        showOperation(await api(operationsUrl + '/reindex', 'POST', { scope, documentId }), true);
    } catch (error) {
        showError(error);
    } finally {
        operationBusy = false;
        syncOperationButtons();
    }
}

async function finishOperation(action) {
    if (operationBusy || activeOperation?.status !== 'PREPARED') return;
    const operationId = activeOperation.operationId;
    operationBusy = true;
    syncOperationButtons();
    $('assistant-operation-card').setAttribute('aria-busy', 'true');
    $('assistant-operation-state').textContent = action === 'confirm' ? 'Đang thực hiện' : 'Đang hủy';
    try {
        showOperation(await api(operationsUrl + '/' + action, 'POST', { operationId }));
    } catch (error) {
        try {
            showOperation(await api(operationsUrl + '/' + encodeURIComponent(operationId)));
        } catch {
            $('assistant-operation-state').textContent = 'Chưa tải được trạng thái';
        }
        if (activeOperation?.status !== 'SUCCEEDED') {
            $('assistant-operation-error').textContent = error.message;
            if (error.requestId) $('assistant-operation-details').textContent += ' · Mã yêu cầu ' + error.requestId;
        }
    } finally {
        operationBusy = false;
        $('assistant-operation-card').removeAttribute('aria-busy');
        syncOperationButtons();
    }
}

$('assistant-reindex-stale')?.addEventListener('click', () => requestReindex('STALE'));
$('assistant-reindex-all')?.addEventListener('click', () => requestReindex('ALL'));
$('assistant-operation-confirm')?.addEventListener('click', () => finishOperation('confirm'));
$('assistant-operation-cancel')?.addEventListener('click', () => finishOperation('cancel'));
async function restoreOperation() {
    if (!$('assistant-operation-panel') || $('main-content')?.dataset.admin !== 'true') return;
    operationBusy = true;
    syncOperationButtons();
    try {
        const items = await api(operationsUrl);
        showOperation(items?.[0]);
    } catch (error) {
        showError(error);
    } finally {
        operationBusy = false;
        syncOperationButtons();
    }
}

// =========================================================================
// AI nhận xét sơ bộ theo Rubric (chỉ dành cho ADMIN)
// =========================================================================
let activeRubricDocId = null;
let activeRubricPreflight = null;
let rubricBusy = false;

function setRubricProgress(stepKey) {
    const stepsEl = $('rubric-steps');
    if (!stepsEl) return;
    if (!stepKey) {
        stepsEl.hidden = true;
        return;
    }
    stepsEl.hidden = false;
    const order = ['check', 'analyze', 'done'];
    const currentIdx = order.indexOf(stepKey);
    stepsEl.querySelectorAll('.rubric-step').forEach(node => {
        const idx = order.indexOf(node.dataset.step);
        node.classList.toggle('is-active', idx === currentIdx);
        node.classList.toggle('is-done', idx >= 0 && idx < currentIdx);
    });
}

function showRubricError(message) {
    const box = $('rubric-error-box');
    if (!box) return;
    box.textContent = message || 'Không thể thực hiện nhận xét sơ bộ.';
    box.hidden = !message;
}

function renderRubricPreflight(preflight) {
    const box = $('rubric-preflight-box');
    const runBtn = $('rubric-run-btn');
    const rerunBtn = $('rubric-rerun-btn');
    if (!box) return;
    box.replaceChildren();

    const dl = document.createElement('dl');
    dl.className = 'rubric-meta-grid';
    const rows = [
        ['Tài liệu', `${preflight.documentTitle || 'Không rõ'} (#${preflight.documentId})`],
        ['Trạng thái tài liệu', `${preflight.documentStatusLabel || preflight.documentStatus} (${preflight.documentStatus})`],
        ['Phiên bản hiện hành', `v${preflight.currentVersionNumber ?? 1}`],
        ['Trạng thái chỉ mục', `${preflight.preflightStatus} (${preflight.indexStatus || 'NOT_INDEXED'})`],
        ['Số chunk dự kiến gửi', preflight.canEvaluate
            ? `${preflight.plannedSampleChunkCount} / ${preflight.totalChunks} chunk (~${preflight.plannedSampleChars} ký tự, ước tính ~${preflight.estimatedInputTokens} input tokens)`
            : `0 / ${preflight.totalChunks} chunk`]
    ];
    for (const [label, value] of rows) {
        const item = document.createElement('div');
        const dt = document.createElement('dt');
        dt.textContent = label;
        const dd = document.createElement('dd');
        dd.textContent = value;
        item.append(dt, dd);
        dl.append(item);
    }
    box.append(dl);

    const notice = document.createElement('p');
    notice.className = preflight.canEvaluate ? 'rubric-cost-notice' : 'rubric-blocked-notice';
    notice.textContent = preflight.canEvaluate
        ? `${preflight.message} ${preflight.costNotice || ''}`.trim()
        : (preflight.message || 'Tài liệu này chưa có chunk hợp lệ để AI nhận xét. Chưa thực hiện đánh giá.');
    box.append(notice);

    if (runBtn) {
        runBtn.hidden = !preflight.canEvaluate || Boolean(preflight.hasReusableDraft);
        runBtn.disabled = !preflight.canEvaluate || rubricBusy;
    }
    if (rerunBtn) {
        rerunBtn.hidden = !preflight.canEvaluate || !preflight.hasReusableDraft;
        rerunBtn.disabled = !preflight.canEvaluate || rubricBusy;
    }
}

function renderRubricReport(report) {
    const box = $('rubric-result-box');
    const runBtn = $('rubric-run-btn');
    const rerunBtn = $('rubric-rerun-btn');
    if (!box) return;
    box.replaceChildren();
    if (!report) {
        box.hidden = true;
        return;
    }
    box.hidden = false;

    if (report.staleVersion) {
        const staleBanner = document.createElement('div');
        staleBanner.className = 'rubric-stale-banner';
        staleBanner.textContent = report.staleVersionNotice || `Đánh giá cho phiên bản cũ (v${report.versionNumber}).`;
        box.append(staleBanner);
    }

    if (report.reusedFromCache) {
        const cacheInfo = document.createElement('p');
        cacheInfo.className = 'rubric-cache-note';
        cacheInfo.textContent = 'Đang hiển thị phiếu AI đã lưu cho cùng phiên bản và chỉ mục (0 lượt gọi OpenAI mới).';
        box.append(cacheInfo);
    }

    const summaryCard = document.createElement('section');
    summaryCard.className = 'rubric-summary-card';
    const summaryTitle = document.createElement('h3');
    summaryTitle.textContent = 'Nhận xét chung sơ bộ';
    const summaryText = document.createElement('p');
    summaryText.textContent = report.overallSummary || '';
    summaryCard.append(summaryTitle, summaryText);
    box.append(summaryCard);

    if (Array.isArray(report.validationNotices) && report.validationNotices.length > 0) {
        const valBox = document.createElement('div');
        valBox.className = 'rubric-validation-box';
        const valTitle = document.createElement('strong');
        valTitle.textContent = 'Lưu ý xác minh đầu ra:';
        const ul = document.createElement('ul');
        for (const msg of report.validationNotices) {
            const li = document.createElement('li');
            li.textContent = msg;
            ul.append(li);
        }
        valBox.append(valTitle, ul);
        box.append(valBox);
    }

    // 3 thẻ Rubric
    const grid = document.createElement('div');
    grid.className = 'rubric-cards-grid';
    for (const c of (report.criteria || [])) {
        const card = document.createElement('article');
        card.className = 'rubric-criterion-card' + (c.sufficientEvidence ? '' : ' is-insufficient');

        const head = document.createElement('div');
        head.className = 'rubric-criterion-head';
        const title = document.createElement('h4');
        title.textContent = c.label || c.key;
        const scorePill = document.createElement('span');
        scorePill.className = 'rubric-score-pill' + (c.sufficientEvidence && c.suggestedScore != null ? '' : ' is-na');
        scorePill.textContent = (c.sufficientEvidence && c.suggestedScore != null)
            ? `Gợi ý: ${c.suggestedScore}/5`
            : 'Chưa đủ căn cứ';
        head.append(title, scorePill);
        card.append(head);

        const assess = document.createElement('p');
        assess.className = 'rubric-criterion-assessment';
        assess.textContent = c.assessment || '';
        card.append(assess);

        if (Array.isArray(c.strengths) && c.strengths.length > 0) {
            const h = document.createElement('div');
            h.className = 'rubric-sub-heading';
            h.textContent = 'Điểm mạnh';
            const ul = document.createElement('ul');
            ul.className = 'rubric-bullet-list';
            c.strengths.forEach(s => {
                const li = document.createElement('li');
                li.textContent = s;
                ul.append(li);
            });
            card.append(h, ul);
        }

        if (Array.isArray(c.areasToVerify) && c.areasToVerify.length > 0) {
            const h = document.createElement('div');
            h.className = 'rubric-sub-heading';
            h.textContent = 'Điểm cần xem thêm';
            const ul = document.createElement('ul');
            ul.className = 'rubric-bullet-list';
            c.areasToVerify.forEach(s => {
                const li = document.createElement('li');
                li.textContent = s;
                ul.append(li);
            });
            card.append(h, ul);
        }

        const evWrap = document.createElement('div');
        evWrap.className = 'rubric-evidence-wrap';
        const evHeading = document.createElement('div');
        evHeading.className = 'rubric-sub-heading';
        evHeading.textContent = 'Trích dẫn bằng chứng';
        evWrap.append(evHeading);

        if (Array.isArray(c.evidence) && c.evidence.length > 0) {
            const evList = document.createElement('div');
            evList.className = 'rubric-evidence-list';
            for (const ev of c.evidence) {
                const link = document.createElement('a');
                link.className = 'rubric-evidence-chip';
                link.href = (ev.viewerUrl && ev.viewerUrl.startsWith('/')) ? (base + ev.viewerUrl) : '#';
                link.target = '_blank';
                link.rel = 'noopener';
                const loc = ev.page != null ? `Trang ${ev.page}` : (ev.section || `Đoạn #${(ev.ordinal ?? 0) + 1}`);
                link.textContent = `${loc} ↗`;
                link.title = ev.quote || '';
                evList.append(link);
            }
            evWrap.append(evList);
        } else {
            const none = document.createElement('p');
            none.className = 'rubric-no-evidence';
            none.textContent = 'Chưa có trích dẫn hợp lệ cho tiêu chí này.';
            evWrap.append(none);
        }
        card.append(evWrap);
        grid.append(card);
    }
    box.append(grid);

    // Độ bao phủ & giới hạn
    const footCard = document.createElement('section');
    footCard.className = 'rubric-meta-footer';
    if (report.coverage) {
        const cov = document.createElement('p');
        cov.textContent = 'Độ bao phủ mẫu: ' + (report.coverage.summary || '');
        footCard.append(cov);
    }
    if (Array.isArray(report.limitations) && report.limitations.length > 0) {
        const limTitle = document.createElement('strong');
        limTitle.textContent = 'Giới hạn của kết luận:';
        const limUl = document.createElement('ul');
        limUl.className = 'rubric-bullet-list';
        report.limitations.forEach(item => {
            const li = document.createElement('li');
            li.textContent = item;
            limUl.append(li);
        });
        footCard.append(limTitle, limUl);
    }
    if (report.usage) {
        const u = report.usage;
        const parts = [
            `Model: ${u.model || 'OpenAI'}`,
            `Ước tính input: ~${u.estimatedInputTokens ?? 0} tokens`
        ];
        if (u.actualInputTokens != null || u.actualOutputTokens != null) {
            parts.push(`Thực tế: ${u.actualInputTokens ?? 0} in / ${u.actualOutputTokens ?? 0} out (${u.actualTotalTokens ?? 0} tổng)`);
        }
        if (u.pricingConfigured && u.estimatedCostUsd != null) {
            parts.push(`Ước tính chi phí: $${Number(u.estimatedCostUsd).toFixed(6)}`);
        }
        if (u.durationMs != null) {
            parts.push(`Thời gian: ${u.durationMs} ms`);
        }
        const usageP = document.createElement('p');
        usageP.className = 'rubric-usage-line';
        usageP.textContent = parts.join(' · ');
        footCard.append(usageP);
    }
    const disclaimerP = document.createElement('p');
    disclaimerP.className = 'rubric-disclaimer';
    disclaimerP.textContent = report.disclaimer || 'Bản nhận xét AI — chưa phải phê duyệt.';
    footCard.append(disclaimerP);
    box.append(footCard);

    if (activeRubricPreflight?.canEvaluate && !report.staleVersion) {
        if (runBtn) runBtn.hidden = true;
        if (rerunBtn) {
            rerunBtn.hidden = false;
            rerunBtn.disabled = rubricBusy;
        }
    }
}

async function openRubricDialog(docId) {
    const dialog = $('rubric-review-dialog');
    if (!dialog) return;
    const targetDocId = numericDocumentId(docId ?? currentDocumentId ?? session?.documentId);
    if (!targetDocId) {
        state('Vui lòng chọn một tài liệu ở cột bên phải trước khi yêu cầu AI nhận xét sơ bộ.', true);
        return;
    }
    activeRubricDocId = targetDocId;
    activeRubricPreflight = null;
    showRubricError('');
    $('rubric-result-box').hidden = true;
    $('rubric-preflight-box').textContent = 'Đang kiểm tra trạng thái chỉ mục và chọn mẫu chunk…';
    $('rubric-run-btn').hidden = true;
    $('rubric-rerun-btn').hidden = true;
    setRubricProgress('check');

    if (typeof dialog.showModal === 'function' && !dialog.open) {
        dialog.showModal();
    } else {
        dialog.setAttribute('open', 'open');
    }

    try {
        const preflight = await api(`/api/admin/assistant/rubric/${encodeURIComponent(targetDocId)}/preflight`, 'GET');
        activeRubricPreflight = preflight;
        renderRubricPreflight(preflight);
        if (preflight.latestDraft) {
            renderRubricReport(preflight.latestDraft);
            setRubricProgress(preflight.latestDraft.staleVersion ? 'check' : 'done');
        } else {
            setRubricProgress(preflight.canEvaluate ? 'check' : null);
        }
    } catch (error) {
        setRubricProgress(null);
        $('rubric-preflight-box').textContent = '';
        showRubricError(error.message || 'Không thể kiểm tra điều kiện nhận xét sơ bộ.');
    }
}

async function executeRubricEvaluation(forceRefresh) {
    if (!activeRubricDocId || rubricBusy) return;
    if (forceRefresh) {
        const ok = window.confirm('Đánh giá lại sẽ thực hiện một lượt gọi OpenAI mới và có thể phát sinh chi phí. Bạn muốn tiếp tục?');
        if (!ok) return;
    }
    rubricBusy = true;
    showRubricError('');
    const runBtn = $('rubric-run-btn');
    const rerunBtn = $('rubric-rerun-btn');
    if (runBtn) runBtn.disabled = true;
    if (rerunBtn) rerunBtn.disabled = true;
    setRubricProgress('analyze');
    try {
        const report = await api(`/api/admin/assistant/rubric/${encodeURIComponent(activeRubricDocId)}/evaluate`, 'POST', {
            forceRefresh: Boolean(forceRefresh)
        });
        setRubricProgress('done');
        if (activeRubricPreflight) {
            activeRubricPreflight = { ...activeRubricPreflight, hasReusableDraft: true, latestDraft: report };
            renderRubricPreflight(activeRubricPreflight);
        }
        renderRubricReport(report);
    } catch (error) {
        setRubricProgress('check');
        showRubricError(error.message || 'Không thể tạo phiếu nhận xét AI.');
    } finally {
        rubricBusy = false;
        if (runBtn) runBtn.disabled = !activeRubricPreflight?.canEvaluate;
        if (rerunBtn) rerunBtn.disabled = !activeRubricPreflight?.canEvaluate;
    }
}

function closeRubricDialog() {
    const dialog = $('rubric-review-dialog');
    if (!dialog) return;
    if (typeof dialog.close === 'function' && dialog.open) dialog.close();
    else dialog.removeAttribute('open');
}

$('admin-rubric-review-btn')?.addEventListener('click', () => openRubricDialog());
$('admin-rubric-quick-btn')?.addEventListener('click', () => openRubricDialog());
$('rubric-run-btn')?.addEventListener('click', () => executeRubricEvaluation(false));
$('rubric-rerun-btn')?.addEventListener('click', () => executeRubricEvaluation(true));
$('close-rubric-dialog')?.addEventListener('click', closeRubricDialog);
$('rubric-cancel-btn')?.addEventListener('click', closeRubricDialog);

// Xem thêm tài liệu trong kho (Requirement 2)
$('doc-load-more-btn')?.addEventListener('click', () => {
    showAllDocs = true;
    renderDocumentList();
});

$('document-search')?.addEventListener('input', (e) => {
    showAllDocs = false;
    clearTimeout(documentsTimer);
    documentsTimer = setTimeout(() => documents(e.target.value).catch(showError), 250);
});

$('rename-session')?.addEventListener('click', async () => {
    if (session) try { await renameSession(session.id, session.title); } catch (e) { showError(e); }
});

$('delete-session')?.addEventListener('click', async () => {
    if (session) try { await deleteSession(session.id); } catch (e) { showError(e); }
});

$('refresh-index')?.addEventListener('click', () => indexStatus().catch(showError));
$('reindex')?.addEventListener('click', () => {
    if (session?.documentId) requestReindex('DOCUMENT', session.documentId);
});

$('more-sessions')?.addEventListener('click', () => { sessionPage++; loadSessions(false).catch(showError); });
$('older-messages')?.addEventListener('click', () => { messagePage++; loadMessages(false).catch(showError); });

$('history-search')?.addEventListener('input', () => {
    clearTimeout(historyTimer);
    historyTimer = setTimeout(() => loadSessions().catch(showError), 250);
});

$('document-search')?.addEventListener('input', () => {
    clearTimeout(documentsTimer);
    documentsTimer = setTimeout(() => documents().catch(showError), 250);
});

async function init() {
    const status = await api('/api/assistant/client-status');
    configured = status.configured;
    if (!status.enabled) {
        state('Chatbot đang tắt. Hãy liên hệ quản trị viên.', true);
        return;
    }
    await restoreOperation();
    const params = new URLSearchParams(location.search);
    const sessionId = params.get('sessionId');
    const documentId = params.get('documentId');
    const rubricDocumentId = params.get('rubricDocumentId');
    if (sessionId) {
        // Restore the visible conversation first so F5 never shows the New chat screen.
        await Promise.all([selectSession(sessionId), documents()]);
    } else if (documentId && /^\d+$/.test(documentId)) {
        await documents();
        currentDocumentId = numericDocumentId(documentId);
        await createSession(documentId);
    } else {
        await Promise.all([loadSessions(), documents()]);
        state(configured ? 'Đang hỏi toàn bộ kho học liệu.' : ((status.provider || 'OpenAI') + ' chưa được cấu hình.'));
    }
    controls();
    if (rubricDocumentId && /^\d+$/.test(rubricDocumentId) && $('main-content')?.dataset.admin === 'true') {
        openRubricDialog(rubricDocumentId).catch(showError);
    }
}

init().catch(showError);
