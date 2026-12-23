// Workspace chatbot EduRepo: quản lý session, index status, message và source.
// Tích hợp an toàn CSRF, Markdown an toàn qua assistant-markdown.js.
import { closeActiveRichModal, disposeAllAssistantCharts, disposeAllAssistantDiagrams, disposeAllAssistantEditors, prepareStreamingMarkdown, renderDocumentCards, renderMarkdown, renderMermaidDiagrams, updateStreamingMarkdown } from './assistant-markdown.js?v=12.7';
import { CHAT_SCOPES, isDocumentScope, numericDocumentId, requiresDocumentSession, resolveChatScope, scopeDescription } from './assistant-scope.js';
import { Toast } from './modules/toast.js?v=1.1';
import { cancelSpeech, toggleAnswerSpeech } from './assistant-speech.js?v=2';
import { mountAssistantVoice } from './assistant-voice.js?v=24.13';
import { buildFollowUpSuggestions } from './assistant-suggestions.js?v=1.3';
import { stripMarkdownToPlainText } from './assistant-export.js?v=1.0';
import { renderStructuredBlocks } from './assistant-mentor.js?v=10.1';
import { insertResourceCard, decodeResourceText } from './assistant-resource-layout.js?v=11.3';
import { extractAgentConfirmationActions, renderAgentConfirmationBar } from './assistant-roadmap-cards.js?v=12.8';
import { classifyResponseLayout, deduplicateSources, polishNaturalOpeningText, sanitizeSafeImageUrl, sanitizeSafeUrl } from './assistant-adaptive-layout.js?v=11.0';
import { mountSkydiveCopilot, skydiveChatHooks } from './assistant-skydive.js?v=5.17';

const $ = id => document.getElementById(id);
const base = $('main-content').dataset.base.replace(/\/$/, '');
const csrf = document.querySelector('meta[name="csrf-token"]').content;
const csrfHeader = document.querySelector('meta[name="csrf-header"]').content;

let session = null, configured = false, ready = false, busy = false, sessionPage = 0, messagePage = 0;
let voiceMode = null;
let skydiveCopilot = null;
let indexTimer, historyTimer, documentsTimer, generation = 0;
let sessionListRequest = 0, messageListRequest = 0;
let closeOpenSessionMenu = null;
let activePrivateFileToken = null;
let activePrivateFileName = null;
let privateUpload = null;
let currentDocumentId = null;
let allDocsList = [];
let showAllDocs = false;
const sourceTranslationCache = new Map();
let activeRequestController = null;
let activeCancelId = null;
let liveProcessTimer = null;
let liveProcessStartedAt = 0;
let liveProcessPhase = '';

let lastUserQuestionText = '';
let renderedConversationMessages = [];
let closeOpenActionMenu = null;

function notifyToast(type, message) {
    if (typeof Toast !== 'undefined' && Toast && typeof Toast[type] === 'function') {
        Toast[type](message);
    }
}

function formatElapsedSeconds(ms) {
    const secs = Math.max(0.1, ms / 1000);
    return secs.toFixed(1).replace('.', ',') + 's';
}

function isAgentTraceStage(stage) {
    if (!stage || typeof stage !== 'string') return false;
    return stage === 'TASK_STARTED'
        || stage === 'PLAN_CREATED'
        || stage === 'STUDY_PLAN'
        || stage.startsWith('TOOL_STARTED:')
        || stage.startsWith('TOOL_COMPLETED:')
        || stage.startsWith('TOOL_FAILED:')
        || stage === 'CONFIRMATION_REQUIRED'
        || stage === 'RESULT_VALIDATED'
        || stage === 'TASK_COMPLETED'
        || stage === 'TASK_BLOCKED'
        || stage === 'TASK_CANCELLED';
}

function agentStageStateClass(stage) {
    if (!stage) return 'is-running';
    if (stage.startsWith('TOOL_COMPLETED:') || stage === 'TASK_COMPLETED' || stage === 'RESULT_VALIDATED') return 'is-done';
    if (stage.startsWith('TOOL_FAILED:') || stage === 'TASK_BLOCKED') return 'is-error';
    if (stage === 'CONFIRMATION_REQUIRED' || stage === 'TASK_CANCELLED') return 'is-warn';
    return 'is-running';
}

function renderLiveAgentTrace(container, events) {
    if (!container || !events || !events.length) return;
    let host = container.querySelector('.agent6-live-trace');
    if (!host) {
        host = document.createElement('ol');
        host.className = 'agent6-live-trace';
        host.setAttribute('aria-label', 'Tiến trình thực thi công cụ AI Agent');
        container.append(host);
    }
    host.replaceChildren();
    const dedup = [];
    for (const ev of events) {
        const last = dedup[dedup.length - 1];
        if (last && last.stage === ev.stage && last.message === ev.message) continue;
        dedup.push(ev);
    }
    const visible = dedup.slice(-6);
    visible.forEach((ev, idx) => {
        const li = document.createElement('li');
        const stateCls = agentStageStateClass(ev.stage);
        const isLastRunning = idx === visible.length - 1 && stateCls === 'is-running';
        li.className = 'agent6-trace-step ' + stateCls + (isLastRunning ? ' is-active' : '');
        const dot = document.createElement('span');
        dot.className = 'agent6-step-dot';
        dot.setAttribute('aria-hidden', 'true');
        const txt = document.createElement('span');
        txt.className = 'agent6-step-label';
        txt.textContent = ev.message;
        li.append(dot, txt);
        host.append(li);
    });
}

function buildAgentTraceDetails(events) {
    const details = document.createElement('details');
    details.className = 'agent6-trace';
    const summary = document.createElement('summary');
    summary.className = 'agent6-trace-summary';
    const toolCount = events.filter(e => e.stage && e.stage.startsWith('TOOL_COMPLETED:')).length;
    const hasBlocked = events.some(e => e.stage === 'TASK_BLOCKED');
    const hasConfirm = events.some(e => e.stage === 'CONFIRMATION_REQUIRED');
    summary.textContent = hasBlocked
        ? 'AI Agent 6.0 · Đã chặn theo chính sách bảo mật (' + events.length + ' bước)'
        : hasConfirm
            ? 'AI Agent 6.0 · Đã tạo bản xem trước (' + events.length + ' bước)'
            : 'AI Agent 6.0 · Tiến trình xử lý (' + (toolCount > 0 ? toolCount + ' công cụ' : events.length + ' bước') + ')';
    details.append(summary);

    const list = document.createElement('ol');
    list.className = 'agent6-trace-list';
    events.forEach(ev => {
        const li = document.createElement('li');
        li.className = 'agent6-trace-step ' + agentStageStateClass(ev.stage);
        const dot = document.createElement('span');
        dot.className = 'agent6-step-dot';
        dot.setAttribute('aria-hidden', 'true');
        const txt = document.createElement('span');
        txt.textContent = ev.message;
        li.append(dot, txt);
        list.append(li);
    });
    details.append(list);
    return details;
}

function updateLiveProcessStatus(phase, mode = 'running') {
    const el = $('live-process-status');
    const toolbar = $('conversation-toolbar');
    liveProcessPhase = phase || '';
    if (toolbar) toolbar.hidden = true;
    if (el) {
        el.hidden = true;
        el.textContent = '';
    }
}

function startLiveProcess(initialPhase = 'Đang tiếp nhận câu hỏi…') {
    stopLiveProcess();
    liveProcessStartedAt = performance.now();
    updateLiveProcessStatus(initialPhase, 'running');
    liveProcessTimer = setInterval(() => {
        if (!busy) {
            stopLiveProcess();
            return;
        }
        updateLiveProcessStatus(liveProcessPhase || initialPhase, 'running');
    }, 250);
}

function finishLiveProcess(ok = true, customLabel = null) {
    const elapsedMs = liveProcessStartedAt ? (performance.now() - liveProcessStartedAt) : 0;
    stopLiveProcess();
    const label = customLabel || (ok
        ? `Đã hoàn thành (${formatElapsedSeconds(elapsedMs)})`
        : 'Có lỗi xảy ra');
    updateLiveProcessStatus(label, ok ? 'done' : 'error');
}

function stopLiveProcess() {
    if (liveProcessTimer) {
        clearInterval(liveProcessTimer);
        liveProcessTimer = null;
    }
}

function stopActiveGeneration() {
    if (!busy) return;
    generation++;
    if (activeCancelId) {
        void fetch(base + '/api/assistant/requests/' + encodeURIComponent(activeCancelId) + '/cancel', {
            method: 'POST', credentials: 'same-origin', cache: 'no-store',
            headers: { [csrfHeader]: csrf }
        }).catch(() => {});
    }
    if (activeRequestController) {
        try { activeRequestController.abort('user-stop'); } catch {}
        activeRequestController = null;
    }
    finishLiveProcess(false, 'Đã dừng tạo câu trả lời');
    document.dispatchEvent(new CustomEvent('edurepo:voice-cancelled', { detail: { scope: 'workspace' } }));
    notifyToast('info', 'Đã dừng tạo câu trả lời. Bạn có thể gửi câu hỏi tiếp theo.');
}

function syncConversationToolbar() {
    const toolbar = $('conversation-toolbar');
    if (!toolbar) return;
    const hasMessages = renderedConversationMessages.length > 0 || ($('messages')?.children?.length || 0) > 0;
    toolbar.hidden = !hasMessages;
}

function stopSpeechIfActive() {
    if (typeof cancelSpeech === 'function') cancelSpeech();
}

const state = (text, error = false) => {
    const el = $('assistant-status');
    const banner = $('status-banner');
    if (el) {
        el.textContent = text;
        el.dataset.error = String(error);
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

function privateFileBlockReason() {
    if (activePrivateFileName === null || activePrivateFileToken) return '';
    return privateUpload ? 'Vui lòng đợi tệp xử lý xong.' : 'Hãy tải lại hoặc gỡ tệp trước khi gửi.';
}

function updateSendBtnState() {
    const sendBtn = $('send-question');
    const q = $('question');
    if (!sendBtn || !q) return;

    if (busy) {
        sendBtn.classList.remove('mode-send', 'mode-voice-wave');
        sendBtn.classList.add('mode-stop');
        sendBtn.disabled = false;
        sendBtn.type = 'button';
        sendBtn.title = 'Dừng tạo câu trả lời';
        sendBtn.setAttribute('aria-label', 'Dừng tạo câu trả lời');
        return;
    }

    sendBtn.classList.remove('mode-stop');
    const blocked = privateFileBlockReason();
    if (blocked) {
        sendBtn.classList.remove('mode-voice-wave');
        sendBtn.classList.add('mode-send');
        sendBtn.type = 'submit';
        sendBtn.disabled = true;
        sendBtn.title = blocked;
        sendBtn.setAttribute('aria-label', sendBtn.title);
        return;
    }
    const hasText = q.value.trim().length > 0 || Boolean(pendingImageFile);
    if (hasText) {
        sendBtn.classList.remove('mode-voice-wave');
        sendBtn.classList.add('mode-send');
        sendBtn.type = 'submit';
        sendBtn.disabled = false;
        sendBtn.title = pendingImageFile ? 'Gửi ảnh để AI trả lời (Enter)' : 'Gửi câu hỏi (Enter)';
        sendBtn.setAttribute('aria-label', 'Gửi câu hỏi');
    } else {
        sendBtn.classList.remove('mode-send');
        sendBtn.classList.add('mode-voice-wave');
        sendBtn.type = 'button';
        sendBtn.disabled = false;
        sendBtn.title = 'Trò chuyện bằng giọng nói';
        sendBtn.setAttribute('aria-label', 'Trò chuyện bằng giọng nói');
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

function syncChatTopbar(titleText = 'EduRepo AI', scopeText = 'Kho học liệu EduRepo') {
    const titleEl = $('chat-topbar-title');
    const scopeEl = $('chat-topbar-scope');
    if (titleEl) {
        titleEl.textContent = titleText || 'EduRepo AI';
        titleEl.title = titleText || 'EduRepo AI';
    }
    if (scopeEl) {
        scopeEl.textContent = scopeText || 'Kho học liệu EduRepo';
        scopeEl.title = scopeText || 'Kho học liệu EduRepo';
    }
}

function resetComposerIfEmpty() {
    const question = $('question');
    if (!question || question.value.trim()) return;
    question.value = '';
    question.style.height = '24px';
    const box = document.querySelector('.edurepo-capsule-input-box');
    if (box) {
        box.classList?.remove?.('is-multiline');
        box.style.removeProperty('border-radius');
        box.style.removeProperty('height');
        box.style.removeProperty('max-height');
    }
}

function restoreQuestionIfEmpty(value) {
    const question = $('question');
    if (question && !question.value.trim()) {
        question.value = value;
        question.dispatchEvent(new Event('input'));
    }
}

function isNearBottom(element, threshold = 120) {
    if (!element) return true;
    return element.scrollHeight - element.scrollTop - element.clientHeight <= threshold;
}

function scrollToLatest(force = false) {
    const messages = $('messages');
    if (!messages || (!force && !isNearBottom(messages))) return;
    messages.scrollTo({ top: messages.scrollHeight, behavior: force && !window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'smooth' : 'instant' });
}

function setDocumentPickerVisibility() {
    $('chat-workspace')?.classList.remove('is-document-picker-visible');
}

async function api(path, method = 'GET', data, options = {}) {
    const headers = { Accept: 'application/json' };
    const multipart = data instanceof FormData;
    if (method !== 'GET') {
        headers[csrfHeader] = csrf;
        if (!multipart) headers['Content-Type'] = 'application/json';
    }
    let controller = null;
    if (options.stoppable && typeof AbortController === 'function') {
        controller = new AbortController();
        activeRequestController = controller;
    }
    const timeoutId = controller && typeof setTimeout === 'function' ? setTimeout(() => controller.abort('timeout'), options.timeoutMs ?? 155000) : null;
    let response, result;
    try {
        response = await fetch(base + path, {
            method,
            headers,
            credentials: 'same-origin',
            cache: 'no-store',
            signal: controller ? controller.signal : undefined,
            body: data === undefined ? undefined : multipart ? data : JSON.stringify(data)
        });
        const type = response.headers.get('Content-Type') || '';
        result = type.includes('json') ? await response.json() : null;
        controller?.signal.throwIfAborted();
    } catch (error) {
        if (controller?.signal.reason === 'timeout') {
            const timeout = new Error('Phản hồi mất quá nhiều thời gian. Hãy thử lại sau.');
            timeout.status = 504;
            timeout.code = 'REQUEST_TIMEOUT';
            timeout.retryable = true;
            throw timeout;
        }
        if (error?.name === 'AbortError' || controller?.signal?.aborted) {
            const cancelled = new Error('Đã dừng tạo câu trả lời.');
            cancelled.isCancelled = true;
            throw cancelled;
        }
        if (response) throw error;
        throw new Error('Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.', {cause: error});
    } finally {
        if (timeoutId !== null) clearTimeout(timeoutId);
        if (controller && activeRequestController === controller) {
            activeRequestController = null;
        }
    }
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

async function streamGlobalChat(data, onStatus, onDelta) {
    const headers = { Accept: 'text/event-stream, application/json' };
    headers[csrfHeader] = csrf;
    headers['Content-Type'] = 'application/json';
    const controller = typeof AbortController === 'function' ? new AbortController() : null;
    if (controller) activeRequestController = controller;

    let response;
    try {
        response = await fetch(base + '/api/assistant/chat/stream', {
            method: 'POST',
            headers,
            credentials: 'same-origin',
            cache: 'no-store',
            signal: controller ? controller.signal : undefined,
            body: JSON.stringify(data)
        });
    } catch (error) {
        if (error?.name === 'AbortError' || controller?.signal?.aborted) {
            const cancelled = new Error('Đã dừng tạo câu trả lời.');
            cancelled.isCancelled = true;
            throw cancelled;
        }
        throw new Error('Không kết nối được máy chủ. Kiểm tra kết nối rồi thử lại.', { cause: error });
    }

    const contentType = (response.headers.get('Content-Type') || '').toLowerCase();
    if (!response.ok || response.redirected) {
        if (controller && activeRequestController === controller) activeRequestController = null;
        const result = contentType.includes('json') ? await response.json().catch(() => null) : null;
        const err = new Error(result?.detail || result?.message || 'Không xử lý được yêu cầu (' + response.status + ').');
        err.status = response.status;
        err.code = result?.code || 'ERROR';
        throw err;
    }
    if (!contentType.includes('text/event-stream') || !response.body) {
        if (controller && activeRequestController === controller) activeRequestController = null;
        return response.json();
    }

    const reader = response.body.getReader();
    const decoder = new TextDecoder('utf-8');
    let buffer = '';
    let finalAnswer = null;
    let streamedText = '';

    function processBlock(block) {
        if (!block || !block.trim()) return;
        let eventName = 'message';
        const dataLines = [];
        for (const line of block.split(/\r?\n/)) {
            if (line.startsWith(':')) continue;
            if (line.startsWith('event:')) eventName = line.slice(6).trim();
            else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim());
        }
        if (!dataLines.length) return;
        let payload;
        try {
            payload = JSON.parse(dataLines.join('\n'));
        } catch {
            return;
        }
        if (eventName === 'started') {
            onStatus?.({ stage: 'STARTED', message: 'Đang kết nối luồng phản hồi AI…', sourceCount: 0 });
        } else if (eventName === 'status') {
            onStatus?.(payload);
        } else if (eventName === 'delta') {
            const chunk = payload.delta || '';
            if (chunk) streamedText += chunk;
            onDelta?.(chunk);
        } else if (eventName === 'done' || eventName === 'completed') {
            finalAnswer = payload;
        } else if (eventName === 'cancelled') {
            const cancelled = new Error(payload.message || 'Đã dừng tạo câu trả lời.');
            cancelled.isCancelled = true;
            throw cancelled;
        } else if (eventName === 'error') {
            const err = new Error(payload.message || 'Không xử lý được yêu cầu.');
            err.code = payload.code || 'STREAM_ERROR';
            throw err;
        }
    }

    try {
        while (true) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            let separator;
            while ((separator = /\r?\n\r?\n/.exec(buffer))) {
                const block = buffer.slice(0, separator.index);
                buffer = buffer.slice(separator.index + separator[0].length);
                processBlock(block);
            }
        }
        buffer += decoder.decode();
        if (buffer.trim()) {
            for (const tailBlock of buffer.split(/\r?\n\r?\n/)) {
                processBlock(tailBlock);
            }
        }
    } catch (error) {
        if (error?.name === 'AbortError' || controller?.signal?.aborted) {
            const cancelled = new Error('Đã dừng tạo câu trả lời.');
            cancelled.isCancelled = true;
            throw cancelled;
        }
        throw error;
    } finally {
        if (controller && activeRequestController === controller) {
            activeRequestController = null;
        }
    }
    if (!finalAnswer) {
        if (streamedText.trim().length >= 80) {
            return {
                answer: streamedText.trim(),
                message: streamedText.trim(),
                status: 'ANSWER',
                sources: [],
                documents: [],
                code: 'STREAM_RECOVERED',
                scope: 'GLOBAL'
            };
        }
        // Stream dropped before producing an answer (e.g. proxy idle cut); fall back cleanly to JSON endpoint once.
        const fallbackResp = await fetch(base + '/api/assistant/chat', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', [csrfHeader]: csrf, Accept: 'application/json' },
            credentials: 'same-origin',
            cache: 'no-store',
            body: JSON.stringify(data)
        }).catch(() => null);
        if (fallbackResp?.ok) {
            const fallbackJson = await fallbackResp.json().catch(() => null);
            if (fallbackJson && (fallbackJson.answer || fallbackJson.message)) {
                return fallbackJson;
            }
        }
        throw new Error('Luồng phản hồi kết thúc trước khi hoàn tất.');
    }
    return finalAnswer;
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

function classifySessionGroup(item) {
    if (item?.pinned) return 'Đã ghim';
    if (!item?.updatedAt) return 'Gần đây';
    const updated = new Date(item.updatedAt);
    if (Number.isNaN(updated.getTime())) return 'Gần đây';
    const now = new Date();
    const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    const startOfYesterday = new Date(startOfToday.getTime() - 86400000);
    const startOf7Days = new Date(startOfToday.getTime() - 7 * 86400000);
    const startOf30Days = new Date(startOfToday.getTime() - 30 * 86400000);
    if (updated >= startOfToday) return 'Hôm nay';
    if (updated >= startOfYesterday) return 'Hôm qua';
    if (updated >= startOf7Days) return '7 ngày trước';
    if (updated >= startOf30Days) return '30 ngày trước';
    return 'Cũ hơn';
}

async function pinSession(id, pinned) {
    await api('/api/assistant/sessions/' + encodeURIComponent(id) + '/pin', 'PATCH', { pinned: Boolean(pinned) });
    if (session?.id === id) session.pinned = Boolean(pinned);
    notifyToast('success', pinned ? 'Đã ghim hội thoại.' : 'Đã bỏ ghim hội thoại.');
    await loadSessions(true);
}

async function loadSessions(reset = true) {
    const more = $('more-sessions');
    if (!reset && (more?.disabled || more?.hidden)) return;
    closeOpenSessionMenu?.();
    const listEl = $('session-list');
    if (reset && listEl) {
        if (!listEl.children.length) {
            const skel = document.createElement('div');
            skel.className = 'edurepo-sidebar-skeleton';
            skel.setAttribute('aria-hidden', 'true');
            for (let i = 0; i < 4; i++) {
                const bar = document.createElement('span');
                bar.className = 'edurepo-sidebar-skeleton-line';
                skel.append(bar);
            }
            listEl.replaceChildren(skel);
        }
    }
    const searchVal = $('history-search')?.value || '';
    const request = ++sessionListRequest;
    const pageNumber = reset ? 0 : sessionPage + 1;
    if (more) more.disabled = true;
    let page;
    try {
        page = await api('/api/assistant/sessions?page=' + pageNumber + '&q=' + encodeURIComponent(searchVal));
    } catch (error) {
        if (request !== sessionListRequest) return;
        throw error;
    } finally {
        if (more && request === sessionListRequest) more.disabled = false;
    }
    if (request !== sessionListRequest) return;
    if (reset && listEl) listEl.replaceChildren();
    let lastGroup = reset ? '' : (listEl?.dataset?.lastGroup || '');
    for (const item of page.items) {
        const groupLabel = classifySessionGroup(item);
        if (groupLabel !== lastGroup) {
            const groupHeading = document.createElement('div');
            groupHeading.className = 'edurepo-session-group-label';
            groupHeading.textContent = groupLabel;
            $('session-list').append(groupHeading);
            lastGroup = groupLabel;
        }
        const btn = document.createElement('div');
        btn.setAttribute('role', 'button');
        btn.tabIndex = 0;
        btn.className = 'edurepo-session-item' + (item.pinned ? ' is-pinned' : '');
        btn.dataset.sessionId = String(item.id);
        btn.setAttribute('aria-current', String(session?.id === item.id));
        btn.title = item.title;

        const icon = document.createElement('span');
        icon.className = 'session-item-icon';
        icon.innerHTML = item.pinned
            ? `<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 17v5"></path><path d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z"></path></svg>`
            : `<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"></path></svg>`;

        const content = document.createElement('div');
        content.className = 'session-item-content';

        const title = document.createElement('span');
        title.className = 'session-item-title';
        title.textContent = item.title;

        const sub = document.createElement('span');
        sub.className = 'session-item-sub';
        sub.textContent = item.documentTitle || 'Kho học liệu EduRepo';

        content.append(title, sub);
        const actions = document.createElement('div');
        actions.className = 'session-item-actions';
        const more = document.createElement('button');
        more.type = 'button';
        more.className = 'session-item-more';
        more.title = 'Tùy chọn hội thoại';
        more.setAttribute('aria-label', `Tùy chọn hội thoại: ${item.title}`);
        more.setAttribute('aria-haspopup', 'menu');
        more.setAttribute('aria-expanded', 'false');
        more.innerHTML = '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><circle cx="5" cy="12" r="1"></circle><circle cx="12" cy="12" r="1"></circle><circle cx="19" cy="12" r="1"></circle></svg>';
        const menu = document.createElement('div');
        menu.className = 'session-item-menu';
        menu.setAttribute('role', 'menu');
        menu.hidden = true;
        const pinBtn = document.createElement('button');
        pinBtn.type = 'button'; pinBtn.role = 'menuitem'; pinBtn.textContent = item.pinned ? 'Bỏ ghim' : 'Ghim hội thoại';
        const rename = document.createElement('button');
        rename.type = 'button'; rename.role = 'menuitem'; rename.textContent = 'Đổi tên';
        const remove = document.createElement('button');
        remove.type = 'button'; remove.role = 'menuitem'; remove.textContent = 'Xóa hội thoại';
        menu.append(pinBtn, rename, remove); actions.append(more, menu);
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
        pinBtn.addEventListener('click', event => { event.stopPropagation(); closeMenu(); pinSession(item.id, !item.pinned).catch(showError); });
        rename.addEventListener('click', event => { event.stopPropagation(); closeMenu(); renameSession(item.id, item.title).catch(showError); });
        remove.addEventListener('click', event => { event.stopPropagation(); closeMenu(); deleteSession(item.id).catch(showError); });
        btn.addEventListener('click', () => selectSession(item.id).catch(showError));
        btn.addEventListener('keydown', event => { if (event.target === btn && (event.key === 'Enter' || event.key === ' ')) { event.preventDefault(); selectSession(item.id).catch(showError); } });
        $('session-list').append(btn);
    }
    $('session-list').dataset.lastGroup = lastGroup;
    if (reset && !page.items.length) {
        const empty = document.createElement('div');
        empty.style.padding = '8px 10px';
        empty.style.fontSize = '12.5px';
        empty.style.color = '#475569';
        empty.textContent = searchVal.trim() ? 'Không tìm thấy hội thoại phù hợp.' : 'Chưa có hội thoại.';
        $('session-list').append(empty);
    }
    sessionPage = pageNumber;
    if (more) more.hidden = !page.hasNext;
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
    const trimmed = title?.trim()?.slice(0, 160);
    if (!trimmed || trimmed === currentTitle) return;
    await api('/api/assistant/sessions/' + id, 'PATCH', { title: trimmed });
    if (session?.id === id) {
        session.title = trimmed;
        syncChatTopbar(trimmed, $('chat-topbar-scope')?.textContent || 'Kho học liệu EduRepo');
    }
    // Partial in-place DOM update: avoid rebuilding the entire sidebar list for a single rename
    const existingRow = $('session-list')?.querySelector?.(`.edurepo-session-item[data-session-id="${CSS.escape ? CSS.escape(String(id)) : String(id)}"]`);
    if (existingRow) {
        existingRow.title = trimmed;
        const tEl = existingRow.querySelector('.session-item-title');
        if (tEl) tEl.textContent = trimmed;
    } else {
        await loadSessions();
    }
    Toast.success('Đã đổi tên cuộc trò chuyện.');
}

async function deleteSession(id) {
    if (busy || !confirm('Xóa hội thoại này và các tin nhắn?')) return;
    await api('/api/assistant/sessions/' + id, 'DELETE');
    saveComposerDraft('', id);
    if (session?.id === id) $('new-session').click();
    await loadSessions();
    Toast.success('Đã xóa cuộc trò chuyện.');
}

async function documents() {
    // Đã gỡ bỏ bảng "Kho học liệu / Chọn tài liệu" bên phải theo yêu cầu.
}

async function createSession(documentId, duringSend = false) {
    if (busy && !duringSend) return;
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
    await selectSession(created.id, requestedDocumentId, duringSend);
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

async function selectSession(id, expectedDocumentId = null, duringSend = false) {
    if (busy && !duringSend) return;
    voiceMode?.close();
    generation++;
    const selectionGeneration = generation;
    clearTimeout(indexTimer);
    closeHistory();
    clearPrivateFile();
    clearPendingImage();
    const selected = await api('/api/assistant/sessions/' + encodeURIComponent(id));
    if (selectionGeneration !== generation) return;
    if (expectedDocumentId !== null && numericDocumentId(selected.documentId) !== numericDocumentId(expectedDocumentId)) {
        throw new Error('Phiên hỏi đáp không thuộc tài liệu đã chọn.');
    }
    session = selected;
    if (!duringSend) restoreComposerDraft();
    rememberSession(selected.id);
    currentDocumentId = selected.scopeType === 'GLOBAL_CORPUS' ? null : numericDocumentId(selected.documentId);
    setDocumentPickerVisibility(false);

    if (typeof closeActiveRichModal === 'function') closeActiveRichModal();
    if (typeof disposeAllAssistantCharts === 'function') disposeAllAssistantCharts($('messages'));
    if (typeof disposeAllAssistantDiagrams === 'function') disposeAllAssistantDiagrams($('messages'));
    if (typeof disposeAllAssistantEditors === 'function') disposeAllAssistantEditors();
    $('messages').replaceChildren();
    renderedConversationMessages = [];
    stopSpeechIfActive();
    updateLiveProcessStatus('');
    syncConversationToolbar();
    messagePage = 0;
    if ($('older-messages')) $('older-messages').hidden = true;
    ready = false;

    const documentScoped = isDocumentScope(session, currentDocumentId);
    const scopeText = documentScoped ? session.documentTitle : 'Kho học liệu EduRepo';
    if ($('scope-label')) $('scope-label').textContent = scopeText;
    syncChatTopbar(session.title || 'Cuộc trò chuyện', scopeText);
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

    const hasMessages = $('messages').children.length > 0;
    if ($('welcome')) {
        $('welcome').hidden = hasMessages;
        if (!hasMessages) {
            updateWelcomeGreeting();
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
    Toast.success('Đã sao chép câu trả lời.');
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
        Toast.success(rating === 'HELPFUL' ? 'Cảm ơn bạn đã đánh giá câu trả lời!' : 'Đã ghi nhận phản hồi của bạn.');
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

async function saveFavoriteAnswer(message, questionText, btn) {
    const titleBase = (questionText || session?.title || 'Câu trả lời AI EduRepo').trim();
    const payload = {
        sessionId: session?.id || null,
        messageId: resolvedMessageId(message) || null,
        documentId: session?.documentId > 0 ? session.documentId : null,
        title: titleBase.slice(0, 180),
        question: questionText || '',
        answer: String(message.content || '').trim(),
        sources: Array.isArray(message.sources) ? message.sources : []
    };
    btn.disabled = true;
    try {
        await api('/api/assistant/saved-answers', 'POST', payload);
        btn.classList.add('is-active');
        btn.title = 'Đã lưu vào Thư viện của tôi';
        const span = btn.querySelector('span');
        if (span) span.textContent = 'Đã lưu';
        notifyToast('success', 'Đã lưu câu trả lời vào Thư viện của tôi.');
    } finally {
        btn.disabled = false;
    }
}

async function regenerateMessage(article, message, questionText) {
    if (busy) return;
    const messageId = resolvedMessageId(message);
    if (!session?.id || !messageId) return;
    activeCancelId = 'regen-' + messageId;
    busy = true;
    controls();
    updateSendBtnState();
    startLiveProcess('Đang tạo lại câu trả lời…');
    try {
        const currentGen = generation;
        const regenerated = await api(
            '/api/assistant/sessions/' + encodeURIComponent(session.id) + '/messages/' + encodeURIComponent(messageId) + '/regenerate',
            'POST',
            {},
            { stoppable: true }
        );
        if (currentGen !== generation) return;
        finishLiveProcess(true);
        notifyToast('success', 'Đã tạo phiên bản câu trả lời mới (bản cũ vẫn được lưu).');
        await loadMessages(true, true);
    } catch (error) {
        if (error?.isCancelled) {
            finishLiveProcess(false, 'Đã dừng tạo lại câu trả lời');
        } else {
            finishLiveProcess(false);
            showError(error);
        }
    } finally {
        if (activeCancelId === 'regen-' + messageId) activeCancelId = null;
        busy = false;
        controls();
        updateSendBtnState();
    }
}

async function toggleAnswerVersions(article, messageId, button) {
    const existing = article.querySelector('.assistant-answer-versions');
    if (existing) {
        existing.hidden = !existing.hidden;
        return;
    }
    if (!session?.id || busy) return;
    button.disabled = true;
    const sessionId = session.id;
    try {
        const basePath = '/api/assistant/sessions/' + encodeURIComponent(sessionId)
            + '/messages/' + encodeURIComponent(messageId) + '/versions';
        const versions = await api(basePath);
        if (!versions?.length || session?.id !== sessionId) return;
        const picker = document.createElement('div');
        picker.className = 'assistant-answer-versions';
        picker.setAttribute('role', 'group');
        picker.setAttribute('aria-label', 'Các phiên bản câu trả lời');
        const active = versions.find(version => version.active);
        const label = document.createElement('span');
        label.textContent = 'Phiên bản ' + (active?.number || 1) + '/' + versions.length;
        picker.append(label);
        for (const version of versions) {
            const item = document.createElement('button');
            item.type = 'button';
            item.className = 'assistant-message-action';
            item.textContent = String(version.number);
            item.title = 'Xem phiên bản ' + version.number;
            item.setAttribute('aria-label', item.title);
            item.setAttribute('aria-pressed', String(version.active));
            item.disabled = version.active;
            item.addEventListener('click', async () => {
                if (busy || session?.id !== sessionId) return;
                item.disabled = true;
                try {
                    await api(basePath + '/' + encodeURIComponent(version.id) + '/activate', 'POST', {});
                    await loadMessages(true, true);
                } catch (error) {
                    item.disabled = false;
                    showError(error);
                }
            });
            picker.append(item);
        }
        article.querySelector('.assistant-message-actions')?.after(picker);
    } finally {
        button.disabled = false;
    }
}

function appendFollowUpSuggestions(article, message, questionText) {
    if (typeof buildFollowUpSuggestions !== 'function') return;
    const suggestions = buildFollowUpSuggestions({
        question: questionText,
        answer: message.content,
        intent: message.code,
        sources: message.sources || [],
        scope: message.scope || (session?.scopeType === 'SINGLE_DOCUMENT' ? 'DOCUMENT' : 'GLOBAL'),
        status: message.status
    });
    if (!suggestions.length) return;

    const wrap = document.createElement('div');
    wrap.className = 'assistant-followup-list';
    wrap.setAttribute('aria-label', 'Gợi ý câu hỏi tiếp theo');

    const heading = document.createElement('div');
    heading.className = 'assistant-followup-heading';
    heading.textContent = 'Câu hỏi tiếp theo';
    wrap.append(heading);

    suggestions.forEach(text => {
        const chip = document.createElement('button');
        chip.type = 'button';
        chip.className = 'assistant-followup-chip';
        chip.textContent = text;
        chip.addEventListener('click', () => {
            if (busy) return;
            send(text).catch(showError);
        });
        wrap.append(chip);
    });
    article.append(wrap);
}

function appendMessageActions(article, message) {
    if (!String(message.content || '').trim()) return;

    if (message.role === 'USER') {
        const userActions = document.createElement('div');
        userActions.className = 'assistant-message-actions is-user-actions';

        const copyUser = document.createElement('button');
        copyUser.type = 'button';
        copyUser.className = 'assistant-message-action';
        copyUser.title = 'Sao chép câu hỏi';
        copyUser.setAttribute('aria-label', 'Sao chép câu hỏi');
        copyUser.innerHTML = '<svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.9" aria-hidden="true"><rect x="9" y="9" width="11" height="11" rx="2"></rect><path d="M15 9V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h3"></path></svg><span>Sao chép</span>';
        copyUser.addEventListener('click', () => copyAnswer(String(message.content || ''), copyUser).catch(showError));

        const editUser = document.createElement('button');
        editUser.type = 'button';
        editUser.className = 'assistant-message-action';
        editUser.title = 'Đưa câu hỏi vào ô nhập để chỉnh sửa lại';
        editUser.setAttribute('aria-label', 'Chỉnh sửa câu hỏi');
        editUser.innerHTML = '<svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 20h9"></path><path d="M16.5 3.5a2.12 2.12 0 1 1 3 3L7 19l-4 1 1-4Z"></path></svg><span>Chỉnh sửa</span>';
        editUser.addEventListener('click', () => {
            const q = $('question');
            if (!q) return;
            q.value = String(message.content || '');
            q.dispatchEvent(new Event('input'));
            q.focus();
            try { q.setSelectionRange(q.value.length, q.value.length); } catch {}
        });

        userActions.append(copyUser, editUser);
        article.append(userActions);
        return;
    }

    const actions = document.createElement('div');
    actions.className = 'assistant-message-actions';
    const messageId = resolvedMessageId(message);
    const questionText = message.questionText || lastUserQuestionText || '';

    // 1. Sao chép nội dung thuần
    const copy = document.createElement('button');
    copy.type = 'button';
    copy.className = 'assistant-message-action';
    copy.title = 'Sao chép nội dung';
    copy.setAttribute('aria-label', 'Sao chép nội dung');
    copy.innerHTML = '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><rect x="9" y="9" width="11" height="11" rx="2"></rect><path d="M15 9V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h3"></path></svg><span>Sao chép</span>';
    copy.addEventListener('click', () => {
        const plain = typeof stripMarkdownToPlainText === 'function'
            ? stripMarkdownToPlainText(message.content)
            : message.content;
        copyAnswer(plain, copy).catch(showError);
    });
    actions.append(copy);

    // 2. Đánh giá tích cực / tiêu cực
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
            control.title = `Đánh giá: ${label}`;
            control.setAttribute('aria-label', `Đánh giá câu trả lời: ${label}`);
            control.setAttribute('aria-pressed', String(feedback === rating));
            control.innerHTML = `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" aria-hidden="true">${path}</svg><span>${label}</span>`;
            control.disabled = Boolean(feedback);
            control.classList.toggle('is-active', feedback === rating);
            control.addEventListener('click', () => submitFeedback(messageId, rating, actions).catch(showError));
            actions.append(control);
        }
    }

    // 3. Đọc bằng giọng nói (chỉ hiển thị khi trình duyệt hỗ trợ)
    if (typeof window !== 'undefined' && 'speechSynthesis' in window) {
        const speakBtn = document.createElement('button');
        speakBtn.type = 'button';
        speakBtn.className = 'assistant-message-action';
        speakBtn.title = 'Đọc câu trả lời bằng giọng nói';
        speakBtn.setAttribute('aria-label', 'Đọc bằng giọng nói');
        speakBtn.setAttribute('aria-pressed', 'false');
        speakBtn.innerHTML = '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"></polygon><path d="M15.54 8.46a5 5 0 0 1 0 7.07"></path><path d="M19.07 4.93a10 10 0 0 1 0 14.14"></path></svg><span>Đọc</span>';
        speakBtn.addEventListener('click', () => toggleAnswerSpeech(message.content, speakBtn, msg => notifyToast('info', msg)));
        actions.append(speakBtn);
    }

    // 4. Tạo lại câu trả lời (chỉ khi người dùng chủ động bấm trên câu trả lời mới nhất)
    if (message.showFollowUps && questionText && message.status !== 'ERROR') {
        const regenBtn = document.createElement('button');
        regenBtn.type = 'button';
        regenBtn.className = 'assistant-message-action';
        regenBtn.title = 'Tạo lại câu trả lời cho câu hỏi này';
        regenBtn.setAttribute('aria-label', 'Tạo lại câu trả lời');
        regenBtn.innerHTML = '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="23 4 23 10 17 10"></polyline><path d="M20.49 15a9 9 0 1 1-2.12-9.36L23 10"></path></svg><span>Tạo lại</span>';
        regenBtn.addEventListener('click', () => {
            if (!busy && questionText) send(questionText).catch(showError);
        });
        actions.append(regenBtn);
    }

    // 5. Chia sẻ nội dung đã làm sạch (Web Share API hoặc sao chép kèm nguồn)
    const shareBtn = document.createElement('button');
    shareBtn.type = 'button';
    shareBtn.className = 'assistant-message-action';
    shareBtn.title = 'Chia sẻ câu trả lời';
    shareBtn.setAttribute('aria-label', 'Chia sẻ câu trả lời');
    shareBtn.innerHTML = '<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="18" cy="5" r="3"></circle><circle cx="6" cy="12" r="3"></circle><circle cx="18" cy="19" r="3"></circle><line x1="8.59" y1="13.51" x2="15.42" y2="17.49"></line><line x1="15.41" y1="6.51" x2="8.59" y2="10.49"></line></svg><span>Chia sẻ</span>';
    shareBtn.addEventListener('click', async () => {
        const plain = typeof stripMarkdownToPlainText === 'function'
            ? stripMarkdownToPlainText(message.content)
            : String(message.content || '');
        const deduped = deduplicateSources(message.sources || []);
        const sourcesFooter = deduped.length
            ? '\n\nNguồn tham khảo:\n' + deduped.map((s, idx) => `${idx + 1}. ${s.title}${s.url ? ` (${s.url})` : ''}`).join('\n')
            : '';
        const shareText = `${plain}${sourcesFooter}`.trim();
        try {
            if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
                await navigator.share({ title: 'EduRepo AI', text: shareText });
            } else {
                await copyAnswer(shareText, shareBtn);
                notifyToast('success', 'Đã sao chép nội dung để chia sẻ.');
            }
        } catch (err) {
            if (err && err.name !== 'AbortError') showError(err);
        }
    });
    actions.append(shareBtn);

    // 6. Nút mở nhanh danh sách nguồn tham khảo (chỉ hiển thị khi có nguồn thật)
    const sourcesDrawer = article.querySelector('.assistant-sources-drawer');
    if (sourcesDrawer) {
        const count = sourcesDrawer.dataset.sourceCount || '';
        const srcToggle = document.createElement('button');
        srcToggle.type = 'button';
        srcToggle.className = 'assistant-message-action assistant-sources-action';
        srcToggle.title = 'Mở hoặc thu gọn nguồn tham khảo';
        srcToggle.setAttribute('aria-label', `Nguồn tham khảo (${count})`);
        srcToggle.setAttribute('aria-expanded', 'false');
        srcToggle.innerHTML = `<svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20"></path><path d="M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z"></path></svg><span>Nguồn (${count})</span>`;
        srcToggle.addEventListener('click', () => {
            const listEl = sourcesDrawer.querySelector('.assistant-sources-list');
            const summaryBtn = sourcesDrawer.querySelector('.assistant-sources-toggle');
            if (!listEl) return;
            const nextOpen = listEl.hidden;
            listEl.hidden = !nextOpen;
            srcToggle.setAttribute('aria-expanded', String(nextOpen));
            summaryBtn?.setAttribute('aria-expanded', String(nextOpen));
            sourcesDrawer.classList.toggle('is-open', nextOpen);
        });
        actions.append(srcToggle);
    }

    article.append(actions);

    if (message.showFollowUps) {
        appendFollowUpSuggestions(article, message, questionText);
    }
}

let docDetailTriggerEl = null;

function closeDocumentDetailPanel() {
    const panel = $('doc-detail-panel');
    if (!panel || panel.hidden) return;
    panel.hidden = true;
    panel.classList.remove('is-open');
    document.body.classList.remove('has-doc-detail-open');
    if (docDetailTriggerEl && typeof docDetailTriggerEl.focus === 'function') {
        docDetailTriggerEl.focus();
    }
    docDetailTriggerEl = null;
}

function openDocumentDetailPanel(item, triggerEl = null) {
    const panel = $('doc-detail-panel');
    const content = $('doc-detail-content');
    if (!panel || !content || !item) return;

    docDetailTriggerEl = triggerEl || document.activeElement;
    content.replaceChildren();

    const titleText = String(item.title || item.documentTitle || 'Tài liệu EduRepo').trim();
    const docId = Number.isSafeInteger(Number(item.id ?? item.documentId)) && Number(item.id ?? item.documentId) > 0
        ? Number(item.id ?? item.documentId) : null;
    const safeCover = docId != null
        ? `/repository/${docId}/cover`
        : sanitizeSafeImageUrl(item.coverUrl || item.imageUrl);
    const safeView = sanitizeSafeUrl(item.viewUrl || item.url || (docId != null ? `/repository/${docId}` : ''));
    const safeDownload = sanitizeSafeUrl(item.downloadUrl);

    if (safeCover) {
        const coverBox = document.createElement('div');
        coverBox.className = 'edurepo-doc-detail-cover-box';
        const img = document.createElement('img');
        img.className = 'edurepo-doc-detail-cover';
        img.src = safeCover;
        img.alt = titleText;
        img.loading = 'lazy';
        img.decoding = 'async';
        img.addEventListener('error', () => coverBox.remove());
        coverBox.append(img);
        content.append(coverBox);
    }

    const heading = document.createElement('h3');
    heading.className = 'edurepo-doc-detail-title';
    heading.textContent = titleText;
    content.append(heading);

    const metaList = document.createElement('dl');
    metaList.className = 'edurepo-doc-detail-meta';
    const metaPairs = [
        ['Tác giả', item.authorName],
        ['Định dạng', item.fileFormat ? String(item.fileFormat).toUpperCase() : ''],
        ['Trang trích dẫn', item.page != null ? `Trang ${item.page}` : ''],
        ['Danh mục', item.categoryName],
        ['Chuyên ngành', item.departmentName],
        ['Ngày đăng', item.publishedAt],
        ['Nguồn', item.originType === 'INTERNET' ? 'Nguồn Internet đã xác minh' : (docId != null ? 'Kho học liệu EduRepo' : '')]
    ];
    for (const [k, v] of metaPairs) {
        if (v !== null && v !== undefined && String(v).trim() !== '') {
            const dt = document.createElement('dt');
            dt.textContent = k;
            const dd = document.createElement('dd');
            dd.textContent = String(v).trim();
            metaList.append(dt, dd);
        }
    }
    if (metaList.children.length) content.append(metaList);

    const descText = String(item.summary || item.description || '').trim();
    if (descText) {
        const desc = document.createElement('p');
        desc.className = 'edurepo-doc-detail-desc';
        desc.textContent = descText;
        content.append(desc);
    }

    const quoteText = String(item.quote || '').trim();
    if (quoteText) {
        const quote = document.createElement('blockquote');
        quote.className = 'edurepo-doc-detail-quote';
        quote.textContent = quoteText;
        content.append(quote);
    }

    const actionsRow = document.createElement('div');
    actionsRow.className = 'edurepo-doc-detail-actions';
    if (safeView) {
        const openLink = document.createElement('a');
        openLink.className = 'assistant-document-action assistant-document-action-primary';
        openLink.href = safeView;
        openLink.target = '_blank';
        openLink.rel = 'noopener noreferrer';
        openLink.textContent = 'Mở tài liệu ↗';
        actionsRow.append(openLink);
    }
    if (safeDownload) {
        const dlLink = document.createElement('a');
        dlLink.className = 'assistant-document-action assistant-document-action-secondary';
        dlLink.href = safeDownload;
        dlLink.textContent = 'Tải xuống';
        actionsRow.append(dlLink);
    }
    if (actionsRow.children.length) content.append(actionsRow);

    panel.hidden = false;
    panel.classList.add('is-open');
    document.body.classList.add('has-doc-detail-open');
    $('close-doc-detail')?.focus();
}

function renderCollapsibleSources(article, message) {
    if (!article || message.role === 'USER') return;
    const deduped = deduplicateSources(message.sources || []);
    if (deduped.length === 0) return;

    const drawer = document.createElement('section');
    drawer.className = 'assistant-sources-drawer';
    drawer.dataset.sourceCount = String(deduped.length);
    drawer.setAttribute('aria-label', `Nguồn tham khảo (${deduped.length})`);

    const toggle = document.createElement('button');
    toggle.type = 'button';
    toggle.className = 'assistant-sources-toggle';
    toggle.setAttribute('aria-expanded', 'false');
    toggle.innerHTML = `<span class="assistant-sources-toggle-label">Nguồn tham khảo (${deduped.length})</span><svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><polyline points="6 9 12 15 18 9"></polyline></svg>`;

    const list = document.createElement('ul');
    list.className = 'assistant-sources-list';
    list.hidden = true;

    deduped.forEach((src, idx) => {
        const li = document.createElement('li');
        li.className = `assistant-source-item is-${src.originType.toLowerCase()}`;

        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'assistant-source-item-btn';
        btn.addEventListener('click', () => {
            if (src.documentId != null || src.quote) {
                openDocumentDetailPanel(src, btn);
            } else if (src.url) {
                window.open(src.url, '_blank', 'noopener,noreferrer');
            }
        });

        const badge = document.createElement('span');
        badge.className = 'assistant-source-index';
        badge.textContent = `[${src.number ?? (idx + 1)}]`;

        const info = document.createElement('span');
        info.className = 'assistant-source-info';
        const titleEl = document.createElement('span');
        titleEl.className = 'assistant-source-title';
        titleEl.textContent = src.title;
        info.append(titleEl);

        const metaParts = [];
        metaParts.push(src.originType === 'INTERNAL' ? 'Nội bộ EduRepo' : 'Internet');
        if (src.page != null) metaParts.push(`Trang ${src.page}`);
        const metaEl = document.createElement('span');
        metaEl.className = 'assistant-source-meta';
        metaEl.textContent = metaParts.join(' · ');
        info.append(metaEl);

        btn.append(badge, info);
        li.append(btn);
        list.append(li);
    });

    toggle.addEventListener('click', () => {
        const nextOpen = list.hidden;
        list.hidden = !nextOpen;
        toggle.setAttribute('aria-expanded', String(nextOpen));
        drawer.classList.toggle('is-open', nextOpen);
    });

    drawer.append(toggle, list);
    article.append(drawer);
}

function applyAdaptiveLayoutTag(article, body, message) {
    if (!article || !body || message.role === 'USER') return;
    const domSignals = {
        hasTable: Boolean(body.querySelector('table')),
        hasCode: Boolean(body.querySelector('pre code, .assistant-code-block')),
        hasImages: Boolean(body.querySelector('img'))
    };
    const layout = classifyResponseLayout(message, domSignals);
    article.dataset.responseLayout = layout;
    body.dataset.responseLayout = layout;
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

function documentCardStatsText(stats) {
    if (!stats || !Number.isFinite(Number(stats.viewCount)) || !Number.isFinite(Number(stats.downloadCount))) return '';
    const count = value => Number(value).toLocaleString('vi-VN');
    const reviews = Number(stats.ratingCount) || 0;
    const rating = reviews > 0 && Number.isFinite(Number(stats.averageRating))
        ? `★ ${Number(stats.averageRating).toLocaleString('vi-VN', {minimumFractionDigits: 1, maximumFractionDigits: 1})}/5 (${count(reviews)} đánh giá)`
        : 'Chưa có đánh giá';
    return `👁 ${count(stats.viewCount)} lượt đọc · ⬇ ${count(stats.downloadCount)} lượt tải · ${rating}`;
}

function hydrateDocumentCardStats(cards) {
    const selected = cards.filter(card => Number.isSafeInteger(card.id) && card.id > 0);
    if (!selected.length) return;
    const ids = [...new Set(selected.map(card => card.id))].slice(0, 20);
    fetch(`/api/assistant/document-card-stats?ids=${ids.join(',')}`, {credentials: 'same-origin'})
        .then(response => response.ok ? response.json() : null)
        .then(data => {
            if (!data) return;
            for (const card of selected) {
                const label = documentCardStatsText(data[String(card.id)]);
                if (label) {
                    card.node.textContent = label;
                    card.node.hidden = false;
                }
            }
        }).catch(() => {});
}

function renderHybridPrefix(body, content) {
    const heading = '### Tài liệu trong EduRepo\n\n';
    const separator = '\n### Nguồn Internet\n\n';
    if (!content.startsWith(heading)) return false;
    const boundary = content.indexOf(separator, heading.length);
    if (boundary < 0) return false;
    const internal = content.slice(heading.length, boundary).trim();
    const section = document.createElement('section');
    section.className = 'assistant-hybrid-library';
    const rows = internal.split('\n');
    const cards = rows.map(row => {
        const match = /^- \[([^\]\n]{1,250})\]\(\/(?:view|repository)\/([1-9]\d*)\)$/.exec(row);
        return match ? { title: match[1], id: Number(match[2]), url: row.slice(row.indexOf('](') + 2, -1) } : null;
    });
    if (cards.length && cards.every(card => card && Number.isSafeInteger(card.id))) {
        const list = document.createElement('div');
        list.className = 'assistant-hybrid-library-list';
        const pendingStats = [];
        for (const card of cards) {
            const link = document.createElement('a');
            link.className = 'assistant-hybrid-library-card';
            link.href = card.url;
            const cover = document.createElement('img');
            cover.src = `/repository/${card.id}/cover`;
            cover.alt = '';
            cover.loading = 'lazy';
            cover.decoding = 'async';
            const details = document.createElement('span');
            details.className = 'assistant-hybrid-library-details';
            const name = document.createElement('strong');
            name.textContent = card.title;
            const stats = document.createElement('span');
            stats.className = 'assistant-hybrid-library-stats';
            stats.hidden = true;
            const action = document.createElement('small');
            action.textContent = 'Xem tài liệu ↗';
            details.append(name, stats, action);
            link.append(cover, details);
            list.append(link);
            pendingStats.push({id: card.id, node: stats});
        }
        section.append(list);
        body.append(section);
        hydrateDocumentCardStats(pendingStats);
    }
    renderResearchContent(body, content.slice(boundary + separator.length));
    return true;
}

function renderResearchContent(body, content) {
    renderMarkdown(document, body, content, new Set(), () => {});
}

function parseResearchResourceRow(row) {
        const match = /^- \[([^\]\n]{1,180})\]\((https?:\/\/[^\s)]+|\/(?:view|repository)\/[1-9]\d*)\)(.*)$/.exec(row);
        if (!match) return null;
        try {
            const tail = match[3].trim();
            if (tail && !tail.startsWith('|')) return null;
            const fields = tail ? tail.slice(1).split('|').map(value => value.trim()) : [];
            if (![0, 3, 5, 7, 9].includes(fields.length)) return null;
            const local = /^http:\/\/(?:localhost|127\.0\.0\.1):8080(\/(?:view|repository)\/[1-9]\d*)$/.exec(match[2]);
            const href = local ? local[1] : match[2];
            if (href.startsWith('/')) {
                if (fields.length === 5 || fields.length === 9) return null;
                if (fields.length === 7 && (!/^\d+$/.test(fields[3]) || !/^\d+$/.test(fields[4])
                        || !/^(?:-|[0-5]\.\d)$/.test(fields[5]) || !/^\d+$/.test(fields[6]))) return null;
                const ratingCount = fields.length === 7 ? Number(fields[6]) : null;
                const averageRating = fields.length !== 7 || fields[5] === '-' ? null : Number(fields[5]);
                if (ratingCount > 0 && (!Number.isFinite(averageRating) || averageRating < 0 || averageRating > 5)) return null;
                return { title: match[1].replace(/^EduRepo\s*·\s*/i, ''), url: href, domain: 'EduRepo', internal: true,
                    description: fields[0] || '', instructor: fields[1] || '', duration: fields[2] || '',
                    viewCount: fields.length === 7 ? Number(fields[3]) : null,
                    downloadCount: fields.length === 7 ? Number(fields[4]) : null, averageRating, ratingCount };
            }
            if (fields.length === 7) return null;
            if (!href.startsWith('https://')) return null;
            const url = new URL(href);
            let imageUrl = null;
            if ((fields.length === 5 || fields.length === 9) && fields[3]) {
                try {
                    const candidate = new URL(fields[3]);
                    if (candidate.protocol === 'https:' && candidate.hostname === url.hostname
                            && !candidate.search && !candidate.hash) imageUrl = candidate.href;
                } catch (_) { /* Older or invalid image metadata falls back to the favicon. */ }
            }
            const resourceType = (fields.length === 5 || fields.length === 9)
                && ['BOOK', 'COURSE', 'VIDEO', 'ARTICLE', 'DOCUMENTATION', 'WEBSITE'].includes(fields[4])
                ? fields[4] : 'WEBSITE';
            const platform = fields.length === 9 ? (fields[5] || '') : '';
            const level = fields.length === 9 ? (fields[6] || '') : '';
            const topic = fields.length === 9 ? (fields[7] || '') : '';
            const reason = fields.length === 9 ? (fields[8] || '') : '';
            return url.hostname.includes('.') ? { title: match[1], url: url.href, domain: url.hostname, internal: false,
                description: fields[0] || '', instructor: fields[1] || '', duration: fields[2] || '',
                imageUrl, resourceType, platform, level, topic, reason } : null;
        } catch { return null; }
}

function splitResearchResources(content) {
    const normalized = String(content || '').replace(/\r\n?/g, '\n').trimEnd();
    const marker = '\n\n### Nguồn tham khảo\n';
    const boundary = normalized.lastIndexOf(marker);
    if (boundary >= 0) {
        const resources = normalized.slice(boundary + marker.length).trim().split('\n').map(parseResearchResourceRow);
        return resources.length && resources.every(Boolean)
            ? { prefix: normalized.slice(0, boundary), resources } : null;
    }
    const lines = normalized.split('\n');
    let start = lines.length;
    while (start > 0 && parseResearchResourceRow(lines[start - 1])) start--;
    if (start === lines.length || start === 0) return null;
    return { prefix: lines.slice(0, start).join('\n').trimEnd(),
        resources: lines.slice(start).map(parseResearchResourceRow) };
}

function renderWebResourceCards(body, content) {
    const parsed = splitResearchResources(content);
    if (!parsed) return false;
    const { prefix, resources } = parsed;
    if (!renderHybridPrefix(body, prefix)) renderResearchContent(body, prefix);
    const hasInlineResourceCards = Boolean(body.querySelector('.assistant-resources-list'));
    const inlineResourceUrls = new Set();
    if (hasInlineResourceCards) {
        body.querySelectorAll('.assistant-resources-list a.assistant-resource-link[href]').forEach(a => {
            const h = (a.getAttribute('href') || '').trim();
            if (h) inlineResourceUrls.add(h);
        });
    }
    const internalList = document.createElement('div');
    internalList.className = 'assistant-web-resource-grid';
    const webList = document.createElement('div');
    webList.className = 'assistant-web-resource-grid';
    const pendingStats = [];
    const lastCardByBlock = new WeakMap();
    const TYPE_LABELS = {
        INTERNAL_DOCUMENT: 'Học liệu EduRepo',
        BOOK: 'Sách',
        COURSE: 'Khóa học',
        VIDEO: 'Video',
        ARTICLE: 'Bài viết',
        DOCUMENTATION: 'Tài liệu chính thức',
        WEBSITE: 'Trang web'
    };
    const ACTION_LABELS = {
        INTERNAL_DOCUMENT: 'Xem tài liệu ↗',
        BOOK: 'Xem sách ↗',
        COURSE: 'Truy cập khóa học ↗',
        VIDEO: 'Xem video ↗',
        DOCUMENTATION: 'Đọc tài liệu ↗',
        ARTICLE: 'Đọc bài viết ↗',
        WEBSITE: 'Xem nguồn ↗'
    };
    for (const resource of resources) {
        const card = document.createElement('a');
        card.className = 'assistant-web-resource-card';
        const resolvedType = resource.internal ? 'INTERNAL_DOCUMENT' : (resource.resourceType || 'WEBSITE');
        card.dataset.resourceType = resolvedType;
        card.dataset.cardVariant = resource.internal
            ? 'internal'
            : (resolvedType === 'BOOK' ? 'book'
                : ((resolvedType === 'COURSE' || resolvedType === 'VIDEO') ? 'course' : 'docs'));
        card.dataset.origin = resource.internal ? 'internal' : 'internet';
        card.href = resource.url;
        if (!resource.internal) {
            card.target = '_blank';
            card.rel = 'noopener noreferrer';
        }
        card.title = `${decodeResourceText(resource.title)} (${resource.domain})`;
        const preview = document.createElement('span');
        preview.className = 'assistant-web-resource-image is-img-loading';
        if (resource.internal) preview.classList.add('assistant-web-resource-internal');
        const fallback = document.createElement('span');
        fallback.className = 'assistant-web-resource-fallback';
        fallback.textContent = resource.internal ? 'ER' : resource.domain.replace(/^www\./, '').slice(0, 2).toUpperCase();

        const attachZoomTrigger = (imgEl) => {
            const zoomBtn = document.createElement('button');
            zoomBtn.type = 'button';
            zoomBtn.className = 'assistant-img-zoom-btn';
            zoomBtn.setAttribute('aria-label', `Phóng to ảnh: ${resource.title}`);
            zoomBtn.title = 'Phóng to ảnh';
            zoomBtn.textContent = '⤢';
            zoomBtn.addEventListener('click', (ev) => {
                ev.preventDefault();
                ev.stopPropagation();
                if (!imgEl.hidden && imgEl.src) {
                    openAssistantImageLightbox(imgEl.src, resource.title, resource.domain || 'EduRepo');
                }
            });
            preview.append(zoomBtn);
        };

        if (resource.internal) {
            const cover = document.createElement('img');
            cover.src = `/repository/${resource.url.match(/\d+$/)[0]}/cover`;
            cover.alt = resource.title || '';
            cover.loading = 'lazy';
            cover.decoding = 'async';
            cover.dataset.lightboxCaption = resource.title || '';
            cover.dataset.lightboxSource = 'EduRepo';
            cover.addEventListener('load', () => {
                preview.classList.remove('is-img-loading');
                preview.classList.add('is-img-loaded');
            });
            cover.addEventListener('error', () => {
                preview.classList.remove('is-img-loading');
                cover.hidden = true;
            });
            preview.append(cover);
            attachZoomTrigger(cover);
        } else {
            const icon = document.createElement('img');
            const highResIconUrl = `https://www.google.com/s2/favicons?domain=${encodeURIComponent(resource.domain)}&sz=128`;
            const originFaviconUrl = new URL('/favicon.ico', resource.url).href;
            const fallbackQueue = resource.imageUrl
                ? [highResIconUrl, originFaviconUrl]
                : [originFaviconUrl];
            let fallbackStep = 0;
            icon.src = resource.imageUrl || highResIconUrl;
            icon.dataset.lightboxCaption = resource.title || '';
            icon.dataset.lightboxSource = resource.domain || '';
            if (resource.imageUrl) {
                icon.className = 'assistant-external-book-cover';
            } else {
                preview.classList.add('is-logo-icon');
            }
            icon.alt = resource.title || '';
            icon.loading = 'lazy';
            icon.decoding = 'async';
            icon.referrerPolicy = 'no-referrer';
            icon.addEventListener('load', () => {
                preview.classList.remove('is-img-loading');
                preview.classList.add('is-img-loaded');
                if (icon.classList.contains('assistant-external-book-cover')) {
                    preview.classList.add('has-book-cover');
                }
            });
            icon.addEventListener('error', () => {
                if (fallbackStep < fallbackQueue.length) {
                    const nextSrc = fallbackQueue[fallbackStep++];
                    icon.classList.remove('assistant-external-book-cover');
                    preview.classList.remove('has-book-cover');
                    preview.classList.add('is-logo-icon');
                    if (icon.src !== nextSrc) {
                        icon.src = nextSrc;
                        return;
                    }
                }
                preview.classList.remove('is-img-loading');
                icon.hidden = true;
            });
            preview.append(icon);
            if (resource.imageUrl) attachZoomTrigger(icon);
        }
        preview.append(fallback);

        const contentCol = document.createElement('span');
        contentCol.className = 'assistant-web-resource-body';

        const badgesRow = document.createElement('span');
        badgesRow.className = 'assistant-web-resource-badges';
        const originBadge = document.createElement('span');
        originBadge.className = resource.internal
            ? 'assistant-resource-origin assistant-resource-origin-internal'
            : 'assistant-resource-origin assistant-resource-origin-internet';
        originBadge.textContent = resource.internal ? 'EduRepo' : 'Internet';
        badgesRow.append(originBadge);
        if (!resource.internal) {
            const type = document.createElement('span');
            type.className = 'assistant-resource-type';
            type.textContent = TYPE_LABELS[resolvedType] || 'Trang web';
            badgesRow.append(type);
        }
        if (resource.level) {
            const lvl = document.createElement('span');
            lvl.className = 'assistant-resource-pill';
            lvl.textContent = resource.level;
            badgesRow.append(lvl);
        }
        if (resource.duration) {
            const priceOrDur = document.createElement('span');
            priceOrDur.className = 'assistant-resource-pill';
            priceOrDur.textContent = resource.duration;
            badgesRow.append(priceOrDur);
        }
        contentCol.append(badgesRow);

        const title = document.createElement('strong');
        title.className = 'assistant-web-resource-title';
        title.textContent = decodeResourceText(resource.title);
        contentCol.append(title);

        const subtitleParts = [];
        if (resource.instructor) subtitleParts.push(resource.instructor);
        if (resource.platform && resource.platform !== resource.instructor) subtitleParts.push(resource.platform);
        if (!resource.internal && resource.domain && !subtitleParts.some(p => p.toLowerCase().includes(resource.domain.replace(/^www\./, '').toLowerCase()))) {
            subtitleParts.push(resource.domain.replace(/^www\./, ''));
        }
        if (subtitleParts.length) {
            const sub = document.createElement('span');
            sub.className = 'assistant-web-resource-subtitle';
            sub.textContent = subtitleParts.join(' · ');
            contentCol.append(sub);
        }

        if (resource.internal && resource.viewCount !== null) {
            const stats = document.createElement('span');
            stats.className = 'assistant-web-resource-stats';
            const formatCount = number => number.toLocaleString('vi-VN');
            stats.textContent = `👁 ${formatCount(resource.viewCount)} lượt đọc · ⬇ ${formatCount(resource.downloadCount)} lượt tải · `
                + (resource.ratingCount > 0
                    ? `★ ${resource.averageRating.toLocaleString('vi-VN', { minimumFractionDigits: 1, maximumFractionDigits: 1 })}/5 (${formatCount(resource.ratingCount)} đánh giá)`
                    : 'Chưa có đánh giá');
            stats.setAttribute('aria-label', stats.textContent);
            contentCol.append(stats);
        } else if (resource.internal) {
            const stats = document.createElement('span');
            stats.className = 'assistant-web-resource-stats';
            stats.hidden = true;
            contentCol.append(stats);
            pendingStats.push({id: Number(resource.url.match(/\d+$/)[0]), node: stats});
        }

        const descText = resource.description
            || (resource.internal ? 'Học liệu có sẵn trong kho EduRepo.' : 'Mở nguồn gốc để xem nội dung chi tiết.');
        const description = document.createElement('span');
        description.className = 'assistant-web-resource-description';
        description.textContent = descText;
        contentCol.append(description);

        if (resource.reason) {
            const reason = document.createElement('span');
            reason.className = 'assistant-web-resource-meta';
            reason.textContent = `Lý do đề xuất: ${resource.reason}`;
            contentCol.append(reason);
        }

        const footer = document.createElement('span');
        footer.className = 'assistant-web-resource-footer';
        const action = document.createElement('span');
        action.className = 'assistant-web-resource-action';
        action.textContent = ACTION_LABELS[resolvedType] || 'Xem nguồn ↗';
        footer.append(action);
        if (!resource.internal) {
            const domain = document.createElement('small');
            domain.textContent = resource.url.replace(/^https?:\/\//, '');
            footer.append(domain);
        }
        contentCol.append(footer);
        card.append(preview, contentCol);

        const matchingCitations = [...body.querySelectorAll('a[data-research-source-id]')].filter(link =>
            link.getAttribute('href') === resource.url);
        if (matchingCitations.length > 0) {
            let insertedInline = false;
            matchingCitations.forEach((citation, idx) => {
                citation.classList.add('assistant-resource-citation');
                citation.title = `${resource.title} · ${resource.domain}`;
                if (hasInlineResourceCards) {
                    const refId = citation.getAttribute('data-research-source-id');
                    citation.textContent = refId ? `[${refId}]` : 'Nguồn';
                    citation.classList.add('assistant-compact-source');
                    insertedInline = true;
                } else if (idx === 0) {
                    insertedInline = insertResourceCard(citation, card, lastCardByBlock);
                } else {
                    const refId = citation.getAttribute('data-research-source-id');
                    citation.textContent = refId ? `[${refId}]` : 'Nguồn';
                    citation.classList.add('assistant-compact-source');
                }
            });
            if (!insertedInline && !(hasInlineResourceCards && inlineResourceUrls.has(resource.url))) {
                (resource.internal ? internalList : webList).append(card);
            }
        } else if (hasInlineResourceCards && (inlineResourceUrls.has(resource.url) || resource.internal)) {
            // Already showcased inline inside ```resources cards — skip redundant bottom duplication
        } else if (resource.internal) {
            internalList.append(card);
        } else {
            webList.append(card);
        }
    }
    const applySmartGridMetadata = (gridEl) => {
        const cards = [...gridEl.querySelectorAll(':scope > .assistant-web-resource-card')];
        const count = cards.length;
        gridEl.dataset.cardCount = count === 1 ? '1' : (count === 2 ? '2' : '3plus');
        const variants = new Set(cards.map(c => c.dataset.cardVariant || 'docs'));
        if (variants.size === 1) {
            gridEl.dataset.gridKind = [...variants][0];
        } else if (variants.has('book') || variants.has('course')) {
            gridEl.dataset.gridKind = 'visual-grid';
        } else {
            gridEl.dataset.gridKind = 'docs';
        }
    };

    if (internalList.children.length || webList.children.length) {
        const section = document.createElement('section');
        section.className = 'assistant-web-resources';
        section.setAttribute('aria-label', 'Tài liệu và khóa học đề xuất');
        const h = document.createElement('h4');
        h.textContent = 'Tài liệu tham khảo';
        section.append(h);
        for (const list of [internalList, webList]) {
            if (!list.children.length) continue;
            applySmartGridMetadata(list);
            section.append(list);
        }
        body.append(section);
    } else {
        body.querySelectorAll('h3, h4').forEach(heading => {
            if (heading.textContent.trim() === 'Nguồn tham khảo') heading.remove();
        });
    }
    // Ensure zero leftover verbose "Nguồn: EduRepo" citations remain anywhere in prose
    body.querySelectorAll('a[data-research-source-id]').forEach(link => {
        if (link.classList.contains('assistant-compact-source')) return;
        const refId = link.getAttribute('data-research-source-id');
        if (refId) {
            link.textContent = `[${refId}]`;
            link.classList.add('assistant-compact-source');
        }
    });
    // Upgrade Section 5 ("Định hướng riêng dành cho bạn") paragraphs into a refined editorial callout card
    body.querySelectorAll('h2, h3').forEach(heading => {
        const headingText = (heading.textContent || '').toLowerCase();
        if (!headingText.includes('định hướng riêng')) return;
        const collected = [];
        let cursor = heading.nextElementSibling;
        while (cursor && cursor.tagName === 'P') {
            collected.push(cursor);
            cursor = cursor.nextElementSibling;
        }
        if (collected.length > 0) {
            const card = document.createElement('div');
            card.className = 'assistant-advisory-card';
            heading.insertAdjacentElement('afterend', card);
            collected.forEach(p => card.append(p));
        }
    });
    hydrateDocumentCardStats(pendingStats);
    return true;
}

function appendResearchOriginBadge(body, code) {
    const labels = {
        WEB_RESEARCH: { text: 'Nguồn Internet đã xác minh', cls: 'is-web' },
        HYBRID_RESEARCH: { text: 'Kết hợp học liệu EduRepo & nguồn Internet đã xác minh', cls: 'is-hybrid' },
        INTERNAL_ADVICE: { text: 'Tổng hợp từ học liệu trong EduRepo', cls: 'is-internal' },
        INTERNAL_ADVICE_FALLBACK: { text: 'Học liệu nội bộ EduRepo · Tìm kiếm Internet không khả dụng', cls: 'is-fallback' },
        GENERAL_ADVICE_FALLBACK: { text: 'Kiến thức tổng quát của AI · Tìm kiếm Internet không khả dụng', cls: 'is-fallback' }
    };
    const meta = labels[code];
    if (!meta || !body || body.querySelector('.assistant-source-origin-banner')) return;
    const banner = document.createElement('div');
    banner.className = `assistant-source-origin-banner ${meta.cls}`;
    banner.textContent = meta.text;
    body.prepend(banner);
}

function renderMessage(message, fragment) {
    const article = document.createElement('article');
    article.className = 'assistant-message';
    article.dataset.role = message.role;
    if (message.id != null) article.dataset.messageId = String(message.id);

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
    body.className = message.role === 'USER' ? 'assistant-msg-body' : 'assistant-msg-body assistant-response';
    article.append(body);

    // Internal agent traces stay out of the conversational response.

    const displayContent = message.role === 'USER'
        ? (message.content || '')
        : polishNaturalOpeningText(message.content || '');
    const displayResultMessage = message.role === 'USER'
        ? (message.resultMessage || '')
        : polishNaturalOpeningText(message.resultMessage || '');

    if (message.role === 'USER') {
        lastUserQuestionText = message.content || '';
        const p = document.createElement('p');
        p.textContent = message.content;
        body.append(p);
    } else if ((['WEB_RESEARCH', 'HYBRID_RESEARCH', 'INTERNAL_ADVICE', 'INTERNAL_ADVICE_FALLBACK', 'GENERAL_ADVICE_FALLBACK', 'CACHE_HIT'].includes(message.code)
            || Boolean(splitResearchResources(displayContent)))
            && renderWebResourceCards(body, displayContent)) {
        // Unified rich renderer for live Cache Miss, Exact/Semantic Cache Hit, and F5 history reload.
        appendResearchOriginBadge(body, message.code === 'CACHE_HIT' ? 'HYBRID_RESEARCH' : message.code);
    } else if (message.code === 'HYBRID_RESEARCH' && renderHybridPrefix(body, displayContent)) {
        appendResearchOriginBadge(body, message.code);
    } else if (!renderDocumentCards(document, body, message.documents, displayResultMessage, { onOpenDetail: openDocumentDetailPanel })) {
        renderMarkdown(
            document,
            body,
            displayContent || 'Đang tìm nguồn và tạo câu trả lời…',
            new Set((message.sources || []).map(s => s.number)),
            n => jumpToSourcePage(message.id, n, message.sources || []).catch(showError)
        );
        if (['WEB_RESEARCH', 'HYBRID_RESEARCH', 'INTERNAL_ADVICE', 'INTERNAL_ADVICE_FALLBACK', 'GENERAL_ADVICE_FALLBACK'].includes(message.code)) {
            appendResearchOriginBadge(body, message.code);
        }
        if (typeof renderMermaidDiagrams === 'function') {
            renderMermaidDiagrams(body).catch(() => {});
        }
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
            : message.scope === CHAT_SCOPES.PRIVATE_FILE ? message.privateFileName ?? activePrivateFileName : '';
        scopeBadge.textContent = scopeDescription(message.scope, scopeName);
        body.append(scopeBadge);
    }

    if (message.role !== 'USER' && message.inventory?.hasNext && message.inventory?.nextPageQuery) {
        appendInventoryLoadMore(body, message.inventory);
    }

    if (message.role !== 'USER' && message.id && session?.id) {
        const checklistSessionId = session.id;
        const checklist = [...body.querySelectorAll('.assistant-checklist-item input[type="checkbox"]')];
        checklist.forEach((checkbox, taskIndex) => {
            const summary = checkbox.closest('.assistant-checklist')?.previousElementSibling;
            let saveStatus = summary?.querySelector('.assistant-checklist-save-status');
            if (summary && !saveStatus) {
                saveStatus = document.createElement('span');
                saveStatus.className = 'assistant-checklist-save-status';
                saveStatus.setAttribute('role', 'status');
                saveStatus.setAttribute('aria-live', 'polite');
                summary.append(saveStatus);
            }
            checkbox.addEventListener('change', async () => {
                if (checkbox.dataset.reverting === 'true') return;
                const checked = checkbox.checked;
                checkbox.disabled = true;
                if (saveStatus) saveStatus.textContent = 'Đang lưu tiến độ…';
                try {
                    await api('/api/assistant/sessions/' + encodeURIComponent(checklistSessionId)
                        + '/messages/' + encodeURIComponent(message.id) + '/checklist/' + taskIndex,
                    'PATCH', { checked });
                    if (saveStatus) saveStatus.textContent = 'Đã lưu tiến độ';
                } catch (error) {
                    checkbox.checked = !checked;
                    checkbox.dataset.reverting = 'true';
                    checkbox.dispatchEvent(new Event('change', { bubbles: true }));
                    delete checkbox.dataset.reverting;
                    if (saveStatus) saveStatus.textContent = 'Chưa lưu được tiến độ';
                    showError(error);
                } finally {
                    checkbox.disabled = false;
                }
            });
        });
    }

    if (message.memoryRecall && message.memoryRecall.conversationId && message.role === 'ASSISTANT') {
        const mr = message.memoryRecall;
        const banner = document.createElement('div');
        banner.className = 'assistant-memory-recall-banner';
        const label = document.createElement('span');
        label.textContent = `Đã tìm thấy nội dung từ hội thoại ngày ${mr.formattedDate || ''}.`;
        banner.append(label);
        const openBtn = document.createElement('button');
        openBtn.type = 'button';
        openBtn.className = 'assistant-memory-recall-btn';
        openBtn.textContent = 'Xem lại hội thoại gốc';
        openBtn.addEventListener('click', () => {
            if (typeof selectSession === 'function') {
                selectSession(mr.conversationId).catch(showError);
            }
        });
        banner.append(openBtn);
        article.append(banner);
    }

    if (Array.isArray(message.structuredBlocks) && message.structuredBlocks.length && message.role === 'ASSISTANT') {
        const mentorContainer = renderStructuredBlocks(message.structuredBlocks, {
            onSendPrompt: (promptText) => {
                if ($('question')) {
                    $('question').value = promptText;
                    updateSendBtnState();
                    const form = $('question-form');
                    if (form && typeof form.requestSubmit === 'function') {
                        form.requestSubmit();
                    } else if ($('send-question')) {
                        $('send-question').click();
                    }
                }
            },
            onCompleteTask: async (taskId, btn) => {
                try {
                    const updated = await api('/api/assistant/mentor/tasks/' + taskId, 'PATCH', { status: 'COMPLETED' });
                    if (btn) btn.textContent = 'Đã hoàn thành ✓';
                    state(`Đã cập nhật tiến độ lộ trình: ${updated.progressPercent ?? 0}%.`);
                } catch (err) {
                    if (btn) btn.disabled = false;
                    showError(err);
                }
            },
            onToggleTask: async (taskId, status) => {
                try {
                    const updated = await api('/api/assistant/mentor/tasks/' + taskId, 'PATCH', { status });
                    state(`Tiến độ lộ trình hiện tại: ${updated.progressPercent ?? 0}%.`);
                } catch (err) {
                    showError(err);
                }
            },
            onDismissRecommendation: async (recId, cardEl) => {
                try {
                    await api('/api/assistant/mentor/recommendations/' + recId + '/respond', 'POST', { decision: 'DISMISSED' });
                    cardEl?.remove();
                    state('Đã bỏ qua gợi ý này.');
                } catch (err) {
                    showError(err);
                }
            },
            onSubmitQuiz: async (skillName, scorePercent) => {
                try {
                    await api('/api/assistant/mentor/skills/assess', 'POST', { skillName, scorePercent });
                    return true;
                } catch {
                    return false;
                }
            },
            onOpenMentorPanel: () => {
                if ($('question')) {
                    $('question').value = 'Xem tiến độ học tập và tiếp tục bài học gần nhất của tôi';
                    updateSendBtnState();
                    $('question').focus();
                }
            }
        });
        if (mentorContainer) article.append(mentorContainer);
    }

    if (message.role === 'ASSISTANT' && typeof message.content === 'string') {
        const hasStructuredTrace = Array.isArray(message.structuredBlocks)
            && message.structuredBlocks.some(b => b && b.type === 'agent_trace');
        if (!hasStructuredTrace && message.agentTrace?.length) article.append(buildAgentTraceDetails(message.agentTrace));
        const confirmSpec = extractAgentConfirmationActions(message.content);
        if (confirmSpec && !message.confirmationResolved) {
            const confirmBar = renderAgentConfirmationBar(document, confirmSpec, (promptText) => {
                if ($('question')) {
                    $('question').value = promptText;
                    updateSendBtnState();
                    const form = $('question-form');
                    if (form && typeof form.requestSubmit === 'function') {
                        form.requestSubmit();
                    } else if ($('send-question')) {
                        $('send-question').click();
                    }
                }
            });
            if (confirmBar) {
                confirmBar.dataset.messageToken = confirmSpec.token;
                article.append(confirmBar);
            }
        }
    }

    applyAdaptiveLayoutTag(article, body, message);
    renderCollapsibleSources(article, message);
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

async function loadMessages(reset = true, preserveReading = false) {
    const older = $('older-messages');
    if (!session || (!reset && (older?.disabled || older?.hidden))) return;
    const id = session.id, currentGeneration = generation;
    const messages = $('messages');
    const request = ++messageListRequest;
    const pageNumber = reset ? 0 : messagePage + 1;
    const isCurrent = () => request === messageListRequest && currentGeneration === generation && session?.id === id;
    if (older) older.disabled = true;
    let page;
    try {
        page = await api('/api/assistant/sessions/' + id + '/messages?page=' + pageNumber);
    } catch (error) {
        if (!isCurrent()) return;
        throw error;
    } finally {
        if (older && request === messageListRequest) older.disabled = false;
    }
    if (!isCurrent()) return;
    const fragment = document.createDocumentFragment();
    if (reset) {
        renderedConversationMessages = page.items.map(m => ({ ...m }));
    } else {
        renderedConversationMessages = [...page.items.map(m => ({ ...m })), ...renderedConversationMessages];
    }
    const resolvedTokens = new Set(renderedConversationMessages.filter(m => m.role === 'USER')
        .map(m => /^(?:xác nhận|xac nhan|confirm|hủy|huy|cancel)\s+(agcfm_[a-f0-9]+)$/i.exec((m.content || '').trim())?.[1])
        .filter(Boolean));
    const lastIdx = page.items.length - 1;
    let runningQuestion = '';
    page.items.forEach((m, idx) => {
        if (m.role === 'USER') runningQuestion = m.content || '';
        const enriched = m.role === 'USER'
            ? m
            : { ...m, confirmationResolved: resolvedTokens.has(extractAgentConfirmationActions(m.content)?.token),
                questionText: runningQuestion, showFollowUps: reset && idx === lastIdx };
        renderMessage(enriched, fragment);
    });
    const previousHeight = messages.scrollHeight;
    const previousTop = messages.scrollTop;
    const follow = !preserveReading || isNearBottom(messages);
    if (reset && preserveReading) {
        const updatedIds = new Set(page.items.map(message => String(message.id)));
        const retained = [];
        for (const previous of messages.querySelectorAll(':scope > [data-message-id]')) {
            if (updatedIds.has(previous.dataset.messageId)) break;
            retained.push(previous);
        }
        messages.replaceChildren(...retained, fragment);
    } else if (reset) {
        messages.replaceChildren(fragment);
    } else {
        messages.prepend(fragment);
    }
    if (reset) messages.scrollTop = follow ? messages.scrollHeight : previousTop;
    else messages.scrollTop = previousTop + (messages.scrollHeight - previousHeight);
    if (!preserveReading || messagePage === 0) {
        messagePage = pageNumber;
        if (older) older.hidden = !page.hasNext;
    }

    const last = page.items.at(-1), lastUser = [...page.items].reverse().find(m => m.role === 'USER');
    if (reset && last?.status === 'FAILED' && lastUser) {
        $('messages').append(button('Thử lại câu hỏi trước', () => send(lastUser.content)));
    }
    syncConversationToolbar();
}

function clearComposerInput() {
    saveComposerDraft('');
    const q = $('question');
    if (q) {
        q.value = '';
        q.style.setProperty('height', '24px', 'important');
        q.scrollTop = 0;
    }
    const box = document.querySelector('.edurepo-capsule-input-box');
    const expandBtn = $('composer-expand-btn');
    if (box) {
        box.classList?.remove?.('is-multiline', 'is-expanded', 'can-expand', 'has-scroll-top', 'is-scrollable');
        box.style.removeProperty('border-radius');
        box.style.removeProperty('height');
        box.style.removeProperty('max-height');
    }
    if (expandBtn) {
        expandBtn.hidden = true;
        expandBtn.setAttribute('aria-pressed', 'false');
        expandBtn.title = 'Mở rộng khung nhập';
        expandBtn.setAttribute('aria-label', 'Mở rộng khung nhập');
    }
    updateSendBtnState();
}

async function send(question, clientMessageId = crypto.randomUUID()) {
    if (busy) return;
    const blocked = privateFileBlockReason();
    if (blocked) {
        state(blocked, true);
        return;
    }
    busy = true;
    activeCancelId = clientMessageId;
    controls();
    updateSendBtnState();
    state('Đang tiếp nhận câu hỏi…');
    startLiveProcess('Đang tiếp nhận câu hỏi…');
    try {
        await sendQuestion(question, clientMessageId);
    } catch (error) {
        if (error?.isCancelled) {
            finishLiveProcess(false, 'Đã dừng tạo câu trả lời');
            return;
        }
        finishLiveProcess(false);
        restoreQuestionIfEmpty(question);
        throw error;
    } finally {
        if (activeCancelId === clientMessageId) activeCancelId = null;
        busy = false;
        controls();
        updateSendBtnState();
    }
}

let pendingImageFile = null;
let pendingImageUrl = null;

function formatBytes(bytes) {
    if (!Number.isFinite(bytes) || bytes <= 0) return '';
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(0) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
}

function setPendingImage(file, { focus = true } = {}) {
    if (!file || !file.type || !file.type.startsWith('image/')) return false;
    if (file.size > 10 * 1024 * 1024) {
        state('Ảnh vượt quá giới hạn 10 MB. Vui lòng chọn ảnh nhỏ hơn.', true);
        return false;
    }
    if (pendingImageUrl) URL.revokeObjectURL(pendingImageUrl);
    pendingImageFile = file;
    pendingImageUrl = URL.createObjectURL(file);
    const chip = $('pasted-image-chip');
    const thumb = $('pasted-image-thumb');
    if (thumb) thumb.src = pendingImageUrl;
    if (chip) chip.hidden = false;
    state(focus ? 'Đã dán ảnh. Nhấn Enter để AI đọc câu hỏi trong ảnh và trả lời.' : 'Đã chọn ảnh cho câu hỏi.');
    if (focus) $('question')?.focus();
    updateSendBtnState();
    return true;
}

function clearPendingImage(revoke = true) {
    if (revoke && pendingImageUrl) URL.revokeObjectURL(pendingImageUrl);
    pendingImageFile = null;
    pendingImageUrl = null;
    const chip = $('pasted-image-chip');
    const thumb = $('pasted-image-thumb');
    if (thumb) thumb.removeAttribute('src');
    if (chip) chip.hidden = true;
    updateSendBtnState();
}

$('remove-pasted-image-btn')?.addEventListener('click', () => {
    clearPendingImage(true);
    state('Đã bỏ ảnh đính kèm.');
});

function handleImagePaste(event) {
    const items = event.clipboardData?.items;
    if (!items || !items.length) return;
    for (const item of items) {
        if (item.kind === 'file' && item.type && item.type.startsWith('image/')) {
            const file = item.getAsFile();
            if (file) {
                event.preventDefault();
                setPendingImage(file);
                return;
            }
        }
    }
}

$('question')?.addEventListener('paste', handleImagePaste);
document.addEventListener('paste', event => {
    const target = event.target;
    if (target && (target.id === 'question' || target.tagName === 'INPUT' || target.tagName === 'TEXTAREA')) return;
    handleImagePaste(event);
});

const composerWrapper = document.querySelector('.edurepo-composer-wrapper');
composerWrapper?.addEventListener('dragover', event => {
    if ([...(event.dataTransfer?.items || [])].some(i => i.type?.startsWith('image/'))) {
        event.preventDefault();
        composerWrapper.classList.add('is-drag-over');
    }
});
composerWrapper?.addEventListener('dragleave', () => composerWrapper.classList.remove('is-drag-over'));
composerWrapper?.addEventListener('drop', event => {
    composerWrapper.classList.remove('is-drag-over');
    const file = [...(event.dataTransfer?.files || [])].find(f => f.type?.startsWith('image/'));
    if (file) {
        event.preventDefault();
        setPendingImage(file);
    }
});

async function sendQuestion(question, clientMessageId) {
    // Luồng 0: Người dùng dán ảnh chụp màn hình (Ctrl+V) hoặc chọn ảnh -> gọi AI Vision
    if (pendingImageFile) {
        const imageFile = pendingImageFile;
        const previewUrl = pendingImageUrl;
        clearPendingImage(false);
        clearComposerInput();
        setDocumentPickerVisibility(false);
        state('Đang đọc câu hỏi từ hình ảnh…');
        if ($('welcome')) $('welcome').hidden = true;

        const followQuestion = isNearBottom($('messages'));
        const userArticle = document.createElement('article');
        userArticle.className = 'assistant-message';
        userArticle.dataset.role = 'USER';
        const userHeading = document.createElement('h3');
        userHeading.textContent = 'Bạn';
        const userBody = document.createElement('div');
        userBody.className = 'assistant-message-body';
        const imgPreview = document.createElement('img');
        imgPreview.className = 'assistant-user-image-preview';
        imgPreview.src = previewUrl;
        imgPreview.alt = 'Ảnh câu hỏi đã dán';
        userBody.append(imgPreview);
        const caption = document.createElement('p');
        caption.textContent = question || 'Đọc câu hỏi trong ảnh này và giải đáp giúp tôi.';
        userBody.append(caption);
        userArticle.append(userHeading, userBody);
        $('messages').append(userArticle);

        const loadingMsg = document.createElement('article');
        loadingMsg.className = 'assistant-message';
        loadingMsg.dataset.role = 'MODEL';
        loadingMsg.innerHTML = '<h3 class="assistant-msg-bot-header"><span class="assistant-msg-bot-avatar"><svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg></span><span>EduRepo AI</span></h3><div><p style="color:#334155;font-style:italic">Đang đọc hình ảnh và phân tích câu hỏi…</p></div>';
        $('messages').append(loadingMsg);
        if (followQuestion) scrollToLatest(true);

        try {
            const formData = new FormData();
            formData.append('image', imageFile, imageFile.name || 'screenshot.png');
            if (question) formData.append('question', question);
            const activeGlobalSessionId = session?.scopeType === 'GLOBAL_CORPUS' ? session.id : null;
            if (activeGlobalSessionId) formData.append('sessionId', activeGlobalSessionId);
            if (clientMessageId) formData.append('clientMessageId', clientMessageId);

            const answer = await api('/api/assistant/chat/image', 'POST', formData, { stoppable: true });
            if (!answer?.answer) throw new Error('Không nhận được câu trả lời cho ảnh. Hãy thử lại.');

            const followAnswer = isNearBottom($('messages'));
            loadingMsg.remove();
            if (answer.sessionId) {
                if (session?.id !== answer.sessionId) {
                    saveComposerDraft('');
                    saveComposerDraft($('question').value, answer.sessionId);
                }
                session = {
                    id: answer.sessionId,
                    documentId: 0,
                    title: (question || 'Hỏi đáp qua ảnh chụp').slice(0, 160),
                    documentTitle: 'Kho học liệu EduRepo',
                    accessible: true,
                    scopeType: 'GLOBAL_CORPUS'
                };
                rememberSession(answer.sessionId);
                controls();
            }
            document.dispatchEvent(new CustomEvent('edurepo:voice-answer', { detail: { scope: 'workspace', text: answer.answer } }));
            renderMessage({
                role: 'ASSISTANT',
                content: answer.answer,
                code: answer.code || 'VISION_IMAGE',
                status: 'COMPLETED',
                sources: [],
                documents: [],
                scope: answer.scope || CHAT_SCOPES.GLOBAL
            }, $('messages'));
            resetComposerIfEmpty();
            updateSendBtnState();
            state('Đã phân tích ảnh và trả lời xong.');
            await loadSessions().catch(() => {});
            if (followAnswer) scrollToLatest(true);
        } catch (error) {
            loadingMsg.remove();
            if (error?.isCancelled) {
                renderMessage({ role: 'ASSISTANT', content: '_Đã dừng đọc hình ảnh._',
                    status: 'INCOMPLETE', showFollowUps: false }, $('messages'));
                return;
            }
            userArticle.remove();
            // Khôi phục lại ảnh vừa dán để người dùng gửi lại dễ dàng
            if (!pendingImageFile) {
                pendingImageFile = imageFile;
                pendingImageUrl = previewUrl;
                const chip = $('pasted-image-chip');
                const thumb = $('pasted-image-thumb');
                if (thumb) thumb.src = previewUrl;
                if (chip) chip.hidden = false;
            } else {
                URL.revokeObjectURL(previewUrl);
            }
            showError(error);
            restoreQuestionIfEmpty(question);
            updateSendBtnState();
        }
        return;
    }

    // A known document context must create a matching authenticated session;
    // it must never silently fall through to the global endpoint.
    if (requiresDocumentSession({ privateFileToken: activePrivateFileToken, session, currentDocumentId })) {
        await createSession(currentDocumentId, true);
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
        const fileToken = activePrivateFileToken;
        const privateFileName = activePrivateFileName;
        state('Đang tìm câu trả lời từ tài liệu máy tính…');
        if ($('welcome')) $('welcome').hidden = true;

        const followQuestion = isNearBottom($('messages'));
        renderMessage({ role: 'USER', content: question, status: 'COMPLETED' }, $('messages'));

        const loadingMsg = document.createElement('article');
        loadingMsg.className = 'assistant-message';
        loadingMsg.dataset.role = 'MODEL';
        loadingMsg.innerHTML = '<h3 class="assistant-msg-bot-header"><span class="assistant-msg-bot-avatar"><svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg></span><span>EduRepo AI</span></h3><div class="assistant-msg-body"><div class="edurepo-ai-thinking" role="status" aria-live="polite" aria-label="Đang trả lời"><span class="edurepo-thinking-dots" aria-hidden="true"><span></span><span></span><span></span></span></div></div>';
        $('messages').append(loadingMsg);
        if (followQuestion) scrollToLatest(true);

        try {
            updateLiveProcessStatus('Đang phân tích tài liệu…', 'running');
            const currentGen = generation;
            const answer = await api('/api/assistant/private-files/' + fileToken + '/messages', 'POST',
                { question, clientMessageId }, { stoppable: true });
            if (currentGen !== generation) { loadingMsg.remove(); return; }
            const followAnswer = isNearBottom($('messages'));
            loadingMsg.remove();
            const botMsg = { role: 'MODEL', content: answer.answer, status: answer.status,
                scope: answer.scope || CHAT_SCOPES.PRIVATE_FILE, privateFileName, questionText: question, showFollowUps: true };
            renderedConversationMessages.push({ role: 'USER', content: question }, botMsg);
            if (answer.status !== 'ERROR') {
                document.dispatchEvent(new CustomEvent('edurepo:voice-answer', {
                    detail: { scope: 'workspace', text: answer.answer, messageId: answer.id || clientMessageId }
                }));
            } else {
                document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                    detail: { scope: 'workspace', code: answer.code || 'AI_ERROR', message: answer.answer || 'Không xử lý được yêu cầu.' }
                }));
            }
            renderMessage(botMsg, $('messages'));
            syncConversationToolbar();
            finishLiveProcess(answer.status !== 'ERROR');
            resetComposerIfEmpty();
            updateSendBtnState();
            if (answer.autoPublished) {
                if (activePrivateFileToken === fileToken && $('selected-file-status')) {
                    $('selected-file-status').textContent = 'Đã xuất bản lên kho học liệu';
                    $('selected-file-status').className = 'file-chip-status ready';
                }
                state('Đã tự động xuất bản tệp ' + privateFileName + ' lên kho học liệu.');
                documents().catch(() => {});
            } else {
                state('Đã trả lời từ tệp ' + privateFileName);
            }
            if (followAnswer) scrollToLatest(true);
        } catch (error) {
            loadingMsg.remove();
            if (error?.isCancelled) {
                renderMessage({ role: 'ASSISTANT', content: '_Đã dừng tạo câu trả lời. Bạn có thể gửi câu hỏi tiếp theo._', status: 'INCOMPLETE', showFollowUps: false }, $('messages'));
                return;
            }
            if (['PRIVATE_FILE_EXPIRED', 'PRIVATE_FILE_NOT_FOUND', 'PRIVATE_FILE_ACCESS_DENIED'].includes(error.code)) {
                if (activePrivateFileToken === fileToken) clearPrivateFile();
                state(error.code === 'PRIVATE_FILE_EXPIRED' ? 'Tệp ' + privateFileName + ' đã hết hạn. Hãy tải tệp lên lại.' : (error.message || 'Không tìm thấy tệp riêng.'), true);
            } else {
                showError(error);
            }
            document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                detail: {
                    scope: 'workspace',
                    code: error?.status === 401 ? 'HTTP_401' : (error?.status === 504 ? 'TIMEOUT' : (error?.code || 'AI_ERROR')),
                    isAuth: error?.status === 401 || error?.status === 403,
                    isOffline: error instanceof TypeError && navigator.onLine === false,
                    message: error?.message || 'Không xử lý được câu hỏi với tài liệu tải lên.'
                }
            }));
            // Giữ lại nội dung câu hỏi trong ô nhập để người dùng không bị mất (Requirement 4)
            restoreQuestionIfEmpty(question);
            updateSendBtnState();
        }
        return;
    }

    // Luồng 2: Chưa chọn session tài liệu -> Tìm kiếm toàn bộ kho tài liệu EduRepo (No LLM, Direct MySQL)
    if (activeScope === CHAT_SCOPES.GLOBAL) {
        state('Đang tìm nguồn học liệu phù hợp…');
        if ($('welcome')) $('welcome').hidden = true;

        const followQuestion = isNearBottom($('messages'));
        renderMessage({ role: 'USER', content: question, status: 'COMPLETED' }, $('messages'));

        const loadingMsg = document.createElement('article');
        loadingMsg.className = 'assistant-message is-streaming-active';
        loadingMsg.dataset.role = 'MODEL';
        loadingMsg.innerHTML = '<h3 class="assistant-msg-bot-header"><span class="assistant-msg-bot-avatar"><svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg></span><span>EduRepo AI</span></h3><div class="assistant-msg-body"><div class="edurepo-ai-thinking" role="status" aria-live="polite" aria-label="Đang trả lời"><span class="edurepo-thinking-dots" aria-hidden="true"><span></span><span></span><span></span></span></div></div>';
        $('messages').append(loadingMsg);
        if (followQuestion) scrollToLatest(true);

        let streamedText = '';
        try {
            updateLiveProcessStatus('Đang phân tích câu hỏi…', 'running');
            const currentGen = generation;
            const activeGlobalSessionId = session?.scopeType === 'GLOBAL_CORPUS' ? session.id : null;
            const streamTarget = loadingMsg.querySelector('div');
            const agentTraceEvents = [];
            let renderScheduled = false;
            const flushStreamRender = () => {
                renderScheduled = false;
                if (currentGen !== generation || !streamTarget?.isConnected || !streamedText) return;
                const followStream = isNearBottom($('messages'));
                streamTarget.className = 'assistant-msg-body assistant-response';
                updateStreamingMarkdown(document, streamTarget, streamedText);
                if (followStream) scrollToLatest(false);
            };
            const answer = await streamGlobalChat(
                { question, clientMessageId, sessionId: activeGlobalSessionId },
                statusPayload => {
                    if (currentGen !== generation || !statusPayload?.message) return;
                    state(statusPayload.message);
                    updateLiveProcessStatus(statusPayload.message, 'running');
                    if (isAgentTraceStage(statusPayload.stage)) {
                        agentTraceEvents.push({
                            stage: String(statusPayload.stage),
                            message: String(statusPayload.message),
                            sourceCount: Number(statusPayload.sourceCount || 0)
                        });
                        renderLiveAgentTrace(loadingMsg, agentTraceEvents);
                    }
                    document.dispatchEvent(new CustomEvent('edurepo:voice-stage', {
                        detail: {
                            scope: 'workspace',
                            stage: statusPayload.stage || 'THINKING',
                            message: statusPayload.message,
                            sourceCount: statusPayload.sourceCount || 0
                        }
                    }));
                },
                deltaChunk => {
                    if (currentGen !== generation || !deltaChunk) return;
                    streamedText += deltaChunk;
                    document.dispatchEvent(new CustomEvent('edurepo:voice-delta', {
                        detail: { scope: 'workspace', delta: deltaChunk }
                    }));
                    if (streamTarget && !renderScheduled) {
                        renderScheduled = true;
                        setTimeout(flushStreamRender, 80);
                    }
                }
            );
            if (currentGen !== generation) { loadingMsg.remove(); return; }
            const followAnswer = isNearBottom($('messages'));
            loadingMsg.remove();
            if (answer.sessionId) {
                if (session?.id !== answer.sessionId) {
                    saveComposerDraft('');
                    saveComposerDraft($('question').value, answer.sessionId);
                }
                session = {
                    id: answer.sessionId,
                    documentId: 0,
                    title: question.slice(0, 160),
                    documentTitle: 'Kho học liệu EduRepo',
                    accessible: true,
                    scopeType: 'GLOBAL_CORPUS'
                };
                rememberSession(answer.sessionId);
                syncChatTopbar(session.title, session.documentTitle);
                controls();
            }
            const botMsg = {
                role: 'ASSISTANT',
                content: answer.answer,
                code: answer.code,
                status: answer.status === 'ERROR' ? 'ERROR' : 'COMPLETED',
                sources: answer.sources || [],
                documents: answer.documents || [],
                resultMessage: answer.message || '',
                scope: answer.scope || CHAT_SCOPES.GLOBAL,
                inventory: answer.inventory || null,
                cacheMeta: answer.cacheMeta || null,
                memoryRecall: answer.memoryRecall || null,
                structuredBlocks: answer.structuredBlocks || [],
                agentTrace: agentTraceEvents.slice(),
                questionText: question,
                showFollowUps: answer.status !== 'ERROR'
                    && answer.code !== 'CHATBOT_INSULT_WARNING'
                    && answer.code !== 'CHATBOT_BANNED_5H'
                    && answer.code !== 'CHATBOT_BANNED_15M'
                    && answer.intent !== 'MODERATION_WARNING'
            };
            const resolved = /^(?:xác nhận|xac nhan|confirm|hủy|huy|cancel)\s+(agcfm_[a-f0-9]+)$/i.exec(question.trim());
            if (resolved) {
                for (const card of $('messages').querySelectorAll('.agent-confirm-card')) {
                    if (card.dataset.messageToken === resolved[1]) card.remove();
                }
            }
            renderedConversationMessages.push({ role: 'USER', content: question }, botMsg);
            if (answer.status !== 'ERROR') {
                document.dispatchEvent(new CustomEvent('edurepo:voice-answer', {
                    detail: { scope: 'workspace', text: answer.answer, messageId: answer.id || clientMessageId }
                }));
            } else {
                document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                    detail: { scope: 'workspace', code: answer.code || 'AI_ERROR', message: answer.answer || 'Không xử lý được yêu cầu.' }
                }));
            }
            renderMessage(botMsg, $('messages'));
            syncConversationToolbar();
            finishLiveProcess(answer.status !== 'ERROR');
            resetComposerIfEmpty();
            updateSendBtnState();
            if (answer.status === 'ERROR') restoreQuestionIfEmpty(question);
            state(answer.status === 'ERROR' ? (answer.answer || 'Không xử lý được yêu cầu.') : 'Đã tìm kiếm xong.', answer.status === 'ERROR');
            // Global-corpus exchanges are persisted by the backend; refresh the sidebar history.
            await loadSessions().catch(() => {});
            if (answer.sessionId && /(?:^|\n)\s*(?:[-*+]|\d+[.)])\s+\[[ xX]\]\s+/m.test(answer.answer || ''))
                await loadMessages(true, true).catch(() => {});
            if (followAnswer) scrollToLatest(true);
        } catch (error) {
            loadingMsg.remove();
            if (error?.isCancelled) {
                const kept = streamedText.trim();
                const cleaned = kept && typeof prepareStreamingMarkdown === 'function'
                    ? prepareStreamingMarkdown(kept)
                    : { safeMarkdown: kept, hasIncompleteTable: false };
                const safeBody = cleaned.safeMarkdown.trim();
                const stopNote = cleaned.hasIncompleteTable
                    ? '_Đã dừng tạo câu trả lời — bảng dữ liệu chưa hoàn thành._'
                    : '_Đã dừng tạo câu trả lời — nội dung phía trên có thể chưa đầy đủ._';
                const partialContent = safeBody
                    ? `${safeBody}\n\n${stopNote}`
                    : '_Đã dừng tạo câu trả lời. Bạn có thể gửi câu hỏi tiếp theo._';
                renderMessage({ role: 'ASSISTANT', content: partialContent, status: 'INCOMPLETE', showFollowUps: false }, $('messages'));
                return;
            }
            finishLiveProcess(false);
            showError(error);
            document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                detail: {
                    scope: 'workspace',
                    code: error?.status === 401 ? 'HTTP_401' : (error?.status === 504 ? 'TIMEOUT' : (error?.code || 'AI_ERROR')),
                    isAuth: error?.status === 401 || error?.status === 403,
                    isOffline: error instanceof TypeError && navigator.onLine === false,
                    message: error?.message || 'Không nhận được phản hồi từ EduRepo AI.'
                }
            }));
            restoreQuestionIfEmpty(question);
            updateSendBtnState();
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
    const currentSession = session.id;
    const currentGen = generation;
    state('Đang tìm kiếm học liệu…');
    updateLiveProcessStatus('Đang phân tích tài liệu…', 'running');

    let polling = false;
    const progressTimer = setInterval(async () => {
        if (polling) return;
        polling = true;
        try {
            const progress = await api('/api/assistant/sessions/' + currentSession + '/messages');
            const pending = progress.items.at(-1);
            if (busy && session?.id === currentSession && pending?.status === 'PENDING') {
                const phaseLabel = pending.code === 'GENERATING' ? 'Đang tạo câu trả lời…' : 'Đang phân tích tài liệu…';
                state(phaseLabel);
                updateLiveProcessStatus(phaseLabel, 'running');
                document.dispatchEvent(new CustomEvent('edurepo:voice-stage', {
                    detail: {
                        scope: 'workspace',
                        stage: pending.code === 'GENERATING' ? 'GENERATING' : 'RETRIEVING',
                        message: phaseLabel
                    }
                }));
            }
        } catch (_) {}
        finally { polling = false; }
    }, 1500);

    const retry = button('Kiểm tra / thử lại lượt hỏi', () => {
        if (busy) return;
        retry.remove();
        if (currentGen !== generation || session?.id !== currentSession) return;
        send(question, clientMessageId).catch(showError);
    });
    try {
        if ($('welcome')) $('welcome').hidden = true;
        const answer = await api('/api/assistant/sessions/' + currentSession + '/messages', 'POST',
            { question, clientMessageId }, { stoppable: true });
        if (currentGen !== generation) return;
        if (answer.status === 'PENDING') {
            state('Lượt hỏi vẫn đang được xử lý. Bạn có thể kiểm tra lại.');
            $('messages').append(retry);
        } else {
            resetComposerIfEmpty();
            updateSendBtnState();
            if (answer.status === 'COMPLETED') {
                document.dispatchEvent(new CustomEvent('edurepo:voice-answer', {
                    detail: { scope: 'workspace', text: answer.answer, messageId: answer.id || clientMessageId }
                }));
            } else if (answer.status === 'FAILED') {
                document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                    detail: { scope: 'workspace', code: answer.code || 'AI_FAILED', message: answer.answer || 'Không xử lý được câu hỏi.' }
                }));
            }
            await loadMessages(true, true);
            finishLiveProcess(answer.status !== 'FAILED');
            if (answer.status === 'FAILED') restoreQuestionIfEmpty(question);
            state(answer.status === 'FAILED' ? answer.answer : 'Đã trả lời. Chọn trích dẫn để xem nguồn.', answer.status === 'FAILED');
        }
    } catch (error) {
        if (error?.isCancelled) {
            renderMessage({ role: 'ASSISTANT', content: '_Đã dừng tạo câu trả lời. Bạn có thể gửi câu hỏi tiếp theo._', status: 'INCOMPLETE', showFollowUps: false }, $('messages'));
            return;
        }
        finishLiveProcess(false);
        showError(error);
        document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
            detail: {
                scope: 'workspace',
                code: error?.status === 401 ? 'HTTP_401' : (error?.status === 504 ? 'TIMEOUT' : (error?.code || 'AI_ERROR')),
                isAuth: error?.status === 401 || error?.status === 403,
                isOffline: error instanceof TypeError && navigator.onLine === false,
                message: error?.message || 'Không nhận được phản hồi từ máy chủ.'
            }
        }));
        // Giữ lại nội dung câu hỏi để người dùng không mất (Requirement 4)
        restoreQuestionIfEmpty(question);
        updateSendBtnState();
        try { await loadMessages(true, true); } catch (_) {}
        if (!error.status) $('messages').append(retry);
        if ([401, 403, 404].includes(error.status)) ready = false;
    } finally {
        clearInterval(progressTimer);
    }
}

// Lắng nghe sự kiện form và nhập liệu (Requirement 4)
$('send-question')?.addEventListener('click', event => {
    if (busy) {
        event.preventDefault();
        stopActiveGeneration();
        return;
    }
    const sendBtn = $('send-question');
    if (sendBtn?.classList.contains('mode-voice-wave')) {
        event.preventDefault();
        document.querySelector('.edurepo-capsule-controls .assistant-voice-open')?.click();
    }
});


// Smart Auto-Scroll 2.0: rAF-throttled passive scroll listener
let scrollBtnRaf = 0;
$('messages')?.addEventListener('scroll', () => {
    if (scrollBtnRaf) return;
    const syncBtn = () => {
        scrollBtnRaf = 0;
        const messages = $('messages');
        const btn = $('scroll-bottom-btn');
        if (!messages || !btn) return;
        btn.hidden = isNearBottom(messages);
    };
    if (typeof requestAnimationFrame === 'function') scrollBtnRaf = requestAnimationFrame(syncBtn);
    else syncBtn();
}, { passive: true });

// Desktop Collapsible Sidebar 2.0 (persisted safely in sessionStorage)
(() => {
    const layout = document.querySelector('.edurepo-assistant-layout');
    const toggleBtn = $('toggle-sidebar-btn');
    if (layout && toggleBtn) {
        const applySidebarState = (collapsed) => {
            layout.classList?.toggle?.('is-sidebar-collapsed', Boolean(collapsed));
            toggleBtn.setAttribute('aria-expanded', String(!collapsed));
            toggleBtn.title = collapsed ? 'Mở rộng danh sách hội thoại' : 'Thu gọn danh sách hội thoại';
            try { globalThis.sessionStorage?.setItem('edurepo.chat.sidebarCollapsed', collapsed ? '1' : '0'); } catch {}
        };
        try {
            if (globalThis.sessionStorage?.getItem('edurepo.chat.sidebarCollapsed') === '1') {
                applySidebarState(true);
            }
        } catch {}
        toggleBtn.addEventListener('click', () => {
            applySidebarState(!layout.classList?.contains?.('is-sidebar-collapsed'));
        });
    }
    $('topbar-new-session')?.addEventListener('click', () => $('new-session')?.click());
})();

$('scroll-bottom-btn')?.addEventListener('click', () => {
    scrollToLatest(true);
    if ($('scroll-bottom-btn')) $('scroll-bottom-btn').hidden = true;
});

document.addEventListener('click', () => {
    closeOpenActionMenu?.();
});

const draftOwner = $('main-content')?.dataset.draftOwner;
function draftKey(id = session?.id) {
    return 'edurepo_assistant_draft:' + draftOwner + ':' + (id ?? 'new');
}

function saveComposerDraft(value, id = session?.id) {
    if (!draftOwner) return;
    try {
        if (value.trim()) sessionStorage.setItem(draftKey(id), value.slice(0, 2000));
        else sessionStorage.removeItem(draftKey(id));
    } catch (_) { /* Storage may be unavailable in private browsing. */ }
}

function restoreComposerDraft() {
    const q = $('question');
    if (!q) return;
    q.value = '';
    if (draftOwner && (!session || session.accessible)) {
        try { q.value = sessionStorage.getItem(draftKey()) || ''; } catch (_) {}
    }
    q.dispatchEvent(new Event('input', { bubbles: true }));
}

$('question-form')?.addEventListener('submit', event => {
    event.preventDefault();
    if (busy) {
        if (voiceMode?.isOpen?.()) {
            document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                detail: { scope: 'workspace', code: 'BUSY', message: 'EduRepo AI đang xử lý câu hỏi trước. Vui lòng đợi giây lát.' }
            }));
        }
        return;
    }
    const q = $('question').value.trim();
    if (/^\/skydive\b/i.test(q)) {
        const cmd = q.replace(/^\/skydive\s*/i, '').trim();
        clearComposerInput();
        skydiveCopilot?.openSheet(cmd);
        return;
    }
    if (q || pendingImageFile) {
        send(q).catch(showError);
    }
});
if (typeof mountAssistantVoice === 'function') {
    voiceMode = mountAssistantVoice({
        host: document.querySelector('.edurepo-composer-wrapper'),
        openHost: document.querySelector('.edurepo-capsule-controls'),
        textarea: $('question'),
        form: $('question-form'),
        scope: 'workspace',
        canSubmit: () => !busy && !privateFileBlockReason(),
        onAvailabilityChange: available => {
            $('send-question')?.toggleAttribute('data-no-voice', !available);
        },
        getLatestAnswer: () => {
            const answers = $('messages')?.querySelectorAll(
                'article.assistant-message[data-role="ASSISTANT"] .assistant-msg-body, article.assistant-message[data-role="MODEL"] .assistant-msg-body'
            );
            return answers?.length ? answers[answers.length - 1].textContent || '' : '';
        },
        getPendingImage: () => pendingImageUrl,
        attachImage: file => setPendingImage(file, { focus: false }),
        removePendingImage: () => clearPendingImage(true),
        getConversationHistory: () => renderedConversationMessages.map((m, idx) => ({
            id: m.id || `hist-${idx}`,
            role: m.role,
            content: m.content || ''
        })),
        cancelActiveRequest: () => stopActiveGeneration()
    });
}
const skydiveButton = $('open-skydive');
if (skydiveButton) {
    skydiveButton.addEventListener('click', () => {
        skydiveCopilot?.toggleSheet?.();
    });
}

let composerImeComposing = false;
$('question')?.addEventListener('compositionstart', () => { composerImeComposing = true; });
$('question')?.addEventListener('compositionend', () => {
    setTimeout(() => { composerImeComposing = false; }, 0);
});

$('question')?.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && !composerImeComposing && event.keyCode !== 229) {
        event.preventDefault();
        $('question-form').requestSubmit();
    }
});

function syncComposerScrollState() {
    const q = $('question');
    const box = document.querySelector('.edurepo-capsule-input-box');
    if (!q || !box) return;
    box.classList?.toggle?.('has-scroll-top', q.scrollTop > 6);
}

function syncComposerSize() {
    const q = $('question');
    const box = document.querySelector('.edurepo-capsule-input-box');
    const expandBtn = $('composer-expand-btn');
    if (!q) return;

    const val = q.value || '';
    const hasNewline = val.includes('\n');
    const isExpanded = Boolean(box?.classList?.contains('is-expanded'));

    if (!val.length) {
        q.style.setProperty('height', '24px', 'important');
        q.scrollTop = 0;
        if (box) box.classList?.remove?.('is-multiline', 'is-expanded', 'can-expand', 'has-scroll-top', 'is-scrollable');
        if (expandBtn) {
            expandBtn.hidden = true;
            expandBtn.setAttribute('aria-pressed', 'false');
            expandBtn.title = 'Mở rộng khung nhập';
            expandBtn.setAttribute('aria-label', 'Mở rộng khung nhập');
        }
        return;
    }

    q.style.setProperty('height', 'auto', 'important');
    const rawHeight = q.scrollHeight;
    const isMultiline = hasNewline || rawHeight > 38;
    if (box) box.classList?.toggle?.('is-multiline', isMultiline);

    // Re-measure after switching between single-row pill and full-width multiline grid
    q.style.setProperty('height', 'auto', 'important');
    const naturalHeight = q.scrollHeight;
    const maxHeight = isExpanded
        ? Math.min(Math.round(window.innerHeight * 0.5), 480)
        : 256;
    const targetHeight = Math.max(isMultiline ? 56 : 24, Math.min(naturalHeight, maxHeight));
    q.style.setProperty('height', targetHeight + 'px', 'important');
    if (box) box.classList?.toggle?.('is-scrollable', naturalHeight > maxHeight + 2);

    const canExpand = isExpanded || naturalHeight >= 110 || (val.match(/\n/g) || []).length >= 3;
    if (box) {
        box.classList?.toggle?.('can-expand', canExpand);
        if (!canExpand) box.classList?.remove?.('is-expanded');
    }
    if (expandBtn) {
        expandBtn.hidden = !canExpand;
        const pressed = Boolean(box?.classList?.contains('is-expanded'));
        expandBtn.setAttribute('aria-pressed', pressed ? 'true' : 'false');
        expandBtn.title = pressed ? 'Thu gọn khung nhập' : 'Mở rộng khung nhập';
        expandBtn.setAttribute('aria-label', pressed ? 'Thu gọn khung nhập' : 'Mở rộng khung nhập');
    }
    syncComposerScrollState();
}

$('composer-expand-btn')?.addEventListener('click', () => {
    const box = document.querySelector('.edurepo-capsule-input-box');
    if (!box) return;
    box.classList.toggle('is-expanded');
    syncComposerSize();
    $('question')?.focus();
});

$('question')?.addEventListener('scroll', syncComposerScrollState, { passive: true });
$('question')?.addEventListener('paste', () => {
    requestAnimationFrame(() => {
        syncComposerSize();
        updateSendBtnState();
    });
});

$('question')?.addEventListener('input', () => {
    const q = $('question');
    syncComposerSize();
    updateSendBtnState();
    saveComposerDraft(q.value);
});

const draftParams = new URLSearchParams(location.search);
if (!draftParams.get('sessionId') && !draftParams.get('documentId')) restoreComposerDraft();

document.addEventListener('keydown', (event) => {
    if ((event.ctrlKey || event.metaKey) && event.shiftKey && String(event.key || '').toLowerCase() === 'o') {
        event.preventDefault();
        $('new-session')?.click();
    }
});

// Nút New chat (+ Cuộc trò chuyện mới)
$('new-session')?.addEventListener('click', () => {
    if (busy) return;
    voiceMode?.close();
    rememberSession();
    generation++;
    session = null;
    restoreComposerDraft();
    currentDocumentId = null;
    ready = false;
    clearPrivateFile();
    clearPendingImage();
    clearTimeout(indexTimer);
    closeHistory();
    controls();

    if (typeof closeActiveRichModal === 'function') closeActiveRichModal();
    if (typeof disposeAllAssistantCharts === 'function') disposeAllAssistantCharts($('messages'));
    if (typeof disposeAllAssistantDiagrams === 'function') disposeAllAssistantDiagrams($('messages'));
    if (typeof disposeAllAssistantEditors === 'function') disposeAllAssistantEditors();
    $('messages').replaceChildren();
    renderedConversationMessages = [];
    stopSpeechIfActive();
    updateLiveProcessStatus('');
    syncConversationToolbar();
    if ($('welcome')) {
        $('welcome').hidden = false;
        updateWelcomeGreeting();
    }
    if ($('selected-doc-panel')) $('selected-doc-panel').hidden = true;
    if ($('document-search')) $('document-search').value = '';
    showAllDocs = false;
    setDocumentPickerVisibility(true);
    if ($('clear-scope-btn')) $('clear-scope-btn').hidden = true;
    if ($('scope-label')) $('scope-label').textContent = 'Kho học liệu EduRepo';
    syncChatTopbar('EduRepo AI', 'Kho học liệu EduRepo');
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
    restoreComposerDraft();
    currentDocumentId = null;
    ready = false;
    clearPrivateFile();
    clearPendingImage();
    if ($('older-messages')) $('older-messages').hidden = true;
    if ($('scope-label')) $('scope-label').textContent = 'Kho học liệu EduRepo';
    if ($('clear-scope-btn')) $('clear-scope-btn').hidden = true;
    if (typeof closeActiveRichModal === 'function') closeActiveRichModal();
    if (typeof disposeAllAssistantCharts === 'function') disposeAllAssistantCharts($('messages'));
    if (typeof disposeAllAssistantDiagrams === 'function') disposeAllAssistantDiagrams($('messages'));
    if (typeof disposeAllAssistantEditors === 'function') disposeAllAssistantEditors();
    $('messages').replaceChildren();
    renderedConversationMessages = [];
    stopSpeechIfActive();
    updateLiveProcessStatus('');
    syncConversationToolbar();
    if ($('welcome')) {
        $('welcome').hidden = false;
        updateWelcomeGreeting();
    }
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

function clearPrivateFile() {
    privateUpload?.abort();
    privateUpload = null;
    activePrivateFileToken = null;
    activePrivateFileName = null;
    if (localFileInput) localFileInput.value = '';
    if (fileChip) fileChip.hidden = true;
}

uploadFileBtn?.addEventListener('click', () => {
    if (localFileInput) {
        localFileInput.value = '';
        localFileInput.click();
    }
});

localFileInput?.addEventListener('change', async () => {
    const file = localFileInput.files?.[0];
    if (!file) return;
    if (file.type && file.type.startsWith('image/')) {
        setPendingImage(file);
        return;
    }

    clearPrivateFile();
    const controller = new AbortController();
    privateUpload = controller;
    activePrivateFileName = file.name;
    updateSendBtnState();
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
            signal: controller.signal,
            body: formData
        });

        const contentType = response.headers.get('Content-Type') || '';
        const data = contentType.includes('json') ? await response.json() : null;
        if (controller.signal.aborted) return;
        if (!response.ok || response.redirected) {
            const msg = response.status === 401 || response.redirected
                ? 'Phiên đăng nhập đã hết hạn. Hãy đăng nhập lại.'
                : (data?.detail || data?.message || 'Không thể xử lý tệp này (' + response.status + ').');
            throw new Error(msg);
        }

        if (typeof data?.token !== 'string' || !/^[a-f0-9-]{36}$/.test(data.token)) {
            throw new Error('Máy chủ chưa trả về mã tệp hợp lệ.');
        }
        activePrivateFileToken = data.token;
        setDocumentPickerVisibility(false);
        if (fileStatusEl) {
            const expires = data.expiresAt ? new Date(data.expiresAt).toLocaleTimeString('vi-VN', { hour: '2-digit', minute: '2-digit' }) : null;
            fileStatusEl.textContent = 'Đã sẵn sàng (' + (data.blocks ?? data.blockCount ?? 0) + ' đoạn)'
                + (expires ? ' · hết hạn ' + expires : '');
            fileStatusEl.className = 'file-chip-status ready';
        }
        state('Đã thêm tài liệu: ' + file.name + '. Hãy đặt câu hỏi.');
        $('question')?.focus();
    } catch (err) {
        if (controller.signal.aborted) return;
        activePrivateFileToken = null;
        if (fileStatusEl) {
            fileStatusEl.textContent = 'Thất bại: ' + (err.message || 'Lỗi đọc tệp');
            fileStatusEl.className = 'file-chip-status error';
        }
        state('Tải tài liệu thất bại: ' + err.message, true);
    } finally {
        if (privateUpload === controller) {
            privateUpload = null;
            updateSendBtnState();
        }
    }
});

removeFileBtn?.addEventListener('click', () => {
    clearPrivateFile();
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
            syncComposerSize();
            qInput.focus();
            updateSendBtnState();
            if (btn.dataset.autoSend === 'true') {
                send(promptText).catch(showError);
            }
        }
    });
});

async function requestReindex(scope, documentId) {
    const button = scope === 'ALL' ? $('assistant-reindex-all')
        : scope === 'STALE' ? $('assistant-reindex-stale') : $('reindex');
    if (button) button.disabled = true;
    try {
        const url = scope === 'ALL' ? '/api/admin/assistant/reindex/all'
            : scope === 'STALE' ? '/api/admin/assistant/reindex/stale'
                : '/api/admin/assistant/documents/' + encodeURIComponent(documentId) + '/reindex';
        const result = await api(url, 'POST');
        if (scope === 'DOCUMENT') {
            state(result?.status === 'READY'
                ? 'Chỉ mục tài liệu đã sẵn sàng.'
                : 'Đã đưa tài liệu vào hàng đợi lập lại chỉ mục.');
            Toast.info(result?.status === 'READY'
                ? 'Chỉ mục tài liệu đã sẵn sàng.'
                : 'Yêu cầu lập lại chỉ mục đã được tiếp nhận.');
            await indexStatus();
        } else {
            state('Đã đưa ' + (result?.enqueued ?? 0) + ' tài liệu vào hàng đợi lập chỉ mục.');
            Toast.info('Đã tiếp nhận ' + (result?.enqueued ?? 0) + ' tài liệu vào hàng đợi lập chỉ mục.');
        }
    } catch (error) {
        showError(error);
    } finally {
        if (button) button.disabled = false;
    }
}

$('assistant-reindex-stale')?.addEventListener('click', () => requestReindex('STALE'));
$('assistant-reindex-all')?.addEventListener('click', () => requestReindex('ALL'));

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
    let evidenceTranslationQueue = Promise.resolve();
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
            for (const [index, ev] of c.evidence.entries()) {
                const evidenceCard = document.createElement('div');
                evidenceCard.className = 'rubric-evidence-card rubric-source-preview';
                const header = document.createElement('div');
                header.className = 'citation-popover-header';
                const badge = document.createElement('span');
                badge.className = 'citation-popover-badge';
                badge.textContent = `[${index + 1}]`;
                const title = document.createElement('span');
                title.className = 'citation-popover-doc';
                title.textContent = report.documentTitle || 'Nguồn trích dẫn';
                title.title = title.textContent;
                const link = document.createElement('a');
                link.className = 'citation-popover-page';
                const viewerPath = ev.viewerUrl && ev.viewerUrl.startsWith('/api/admin/assistant/rubric/drafts/')
                        && ev.viewerUrl.endsWith('/viewer') ? ev.viewerUrl : null;
                link.href = viewerPath ? (base + viewerPath) : '#';
                link.target = '_blank';
                link.rel = 'noopener';
                const loc = ev.page != null ? `Trang ${ev.page}` : (ev.section || `Đoạn #${(ev.ordinal ?? 0) + 1}`);
                link.textContent = loc;
                header.append(badge, title, link);
                evidenceCard.append(header);
                if (ev.quote) {
                    const quote = document.createElement('blockquote');
                    quote.className = 'citation-popover-quote';
                    quote.textContent = ev.quote;
                    evidenceCard.append(quote);
                }
                if (viewerPath && ev.quote) {
                    const translationBox = document.createElement('section');
                    translationBox.className = 'citation-popover-translation';
                    translationBox.setAttribute('aria-live', 'polite');
                    const translationLabel = document.createElement('strong');
                    translationLabel.textContent = 'Bản dịch tiếng Việt';
                    const translated = document.createElement('span');
                    translated.textContent = 'Đang dịch riêng đoạn trích này…';
                    translationBox.append(translationLabel, translated);
                    evidenceCard.append(translationBox);
                    evidenceTranslationQueue = evidenceTranslationQueue
                        .then(() => api(viewerPath.replace(/\/viewer$/, '/translation'), 'POST'))
                        .then(result => { translated.textContent = result?.translation || 'Chưa có bản dịch cho đoạn trích này.'; })
                        .catch(error => {
                            translated.textContent = error.message || 'Chưa dịch được đoạn trích này.';
                            translationBox.dataset.error = 'true';
                        });
                }
                const footer = document.createElement('div');
                footer.className = 'citation-popover-footer';
                const openLink = document.createElement('a');
                openLink.className = 'citation-popover-jump';
                openLink.href = link.href;
                openLink.target = '_blank';
                openLink.rel = 'noopener';
                openLink.textContent = ev.page != null ? `Mở đến trang ${ev.page} ↗` : 'Mở trang trích dẫn ↗';
                footer.append(openLink);
                evidenceCard.append(footer);
                evList.append(evidenceCard);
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

$('more-sessions')?.addEventListener('click', () => loadSessions(false).catch(showError));
$('older-messages')?.addEventListener('click', () => loadMessages(false).catch(showError));

$('history-search')?.addEventListener('input', () => {
    // Invalidate the previous query immediately, including the debounce interval.
    sessionListRequest++;
    if ($('clear-history-search')) {
        $('clear-history-search').hidden = !($('history-search')?.value || '').trim();
    }
    if ($('more-sessions')) $('more-sessions').hidden = true;
    clearTimeout(historyTimer);
    historyTimer = setTimeout(() => loadSessions().catch(showError), 250);
});

$('clear-history-search')?.addEventListener('click', () => {
    const input = $('history-search');
    if (input) {
        input.value = '';
        input.focus();
    }
    if ($('clear-history-search')) $('clear-history-search').hidden = true;
    sessionListRequest++;
    clearTimeout(historyTimer);
    loadSessions().catch(showError);
});

async function init() {
    const status = await api('/api/assistant/client-status');
    configured = status.configured;
    if (!status.enabled) {
        state('Chatbot đang tắt. Hãy liên hệ quản trị viên.', true);
        return;
    }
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

/* ============================================================================
 * Accessible Image Lightbox (Zoom, Prev/Next Gallery, Escape, Outside-click)
 * Zero reload, preserves exact chat scroll position.
 * ============================================================================ */
let lightboxOverlay = null;
let lightboxImages = [];
let lightboxIndex = 0;
let lightboxScale = 1;
let lightboxReturnFocus = null;

function collectVisibleAssistantImages() {
    const container = $('messages');
    if (!container) return [];
    const imgs = [...container.querySelectorAll('.assistant-web-resource-image img, .assistant-msg-body img')];
    const unique = [];
    const seen = new Set();
    for (const img of imgs) {
        if (img.hidden || !img.src || !img.complete || img.naturalWidth === 0) continue;
        if (seen.has(img.src)) continue;
        seen.add(img.src);
        unique.push({
            src: img.src,
            caption: img.dataset.lightboxCaption || img.alt || 'Hình ảnh tài liệu',
            source: img.dataset.lightboxSource || ''
        });
    }
    return unique;
}

function ensureAssistantLightbox() {
    if (lightboxOverlay) return lightboxOverlay;
    const overlay = document.createElement('div');
    overlay.className = 'assistant-lightbox';
    overlay.setAttribute('role', 'dialog');
    overlay.setAttribute('aria-modal', 'true');
    overlay.setAttribute('aria-label', 'Xem ảnh phóng to');
    overlay.hidden = true;
    overlay.innerHTML = `
        <div class="assistant-lightbox-toolbar">
            <div class="assistant-lightbox-meta">
                <strong class="assistant-lightbox-caption"></strong>
                <span class="assistant-lightbox-counter"></span>
            </div>
            <div class="assistant-lightbox-controls">
                <button type="button" class="assistant-lightbox-btn" data-lb-action="zoom-out" aria-label="Thu nhỏ">−</button>
                <span class="assistant-lightbox-zoom-label">100%</span>
                <button type="button" class="assistant-lightbox-btn" data-lb-action="zoom-in" aria-label="Phóng to">+</button>
                <button type="button" class="assistant-lightbox-btn" data-lb-action="zoom-reset" aria-label="Kích thước gốc">1:1</button>
                <button type="button" class="assistant-lightbox-btn is-close" data-lb-action="close" aria-label="Đóng (Esc)">✕</button>
            </div>
        </div>
        <div class="assistant-lightbox-stage">
            <button type="button" class="assistant-lightbox-nav is-prev" data-lb-action="prev" aria-label="Ảnh trước">‹</button>
            <div class="assistant-lightbox-img-wrap">
                <img class="assistant-lightbox-img" alt="" referrerpolicy="no-referrer">
            </div>
            <button type="button" class="assistant-lightbox-nav is-next" data-lb-action="next" aria-label="Ảnh tiếp theo">›</button>
        </div>
    `;

    overlay.addEventListener('click', (ev) => {
        const btn = ev.target.closest('[data-lb-action]');
        if (btn) {
            const act = btn.dataset.lbAction;
            if (act === 'close') closeAssistantImageLightbox();
            else if (act === 'zoom-in') setLightboxZoom(lightboxScale + 0.35);
            else if (act === 'zoom-out') setLightboxZoom(lightboxScale - 0.35);
            else if (act === 'zoom-reset') setLightboxZoom(1);
            else if (act === 'prev') stepLightbox(-1);
            else if (act === 'next') stepLightbox(1);
            return;
        }
        if (ev.target === overlay || ev.target.classList.contains('assistant-lightbox-stage')
                || ev.target.classList.contains('assistant-lightbox-img-wrap')) {
            closeAssistantImageLightbox();
        }
    });

    document.addEventListener('keydown', (ev) => {
        if (!lightboxOverlay || lightboxOverlay.hidden) return;
        if (ev.key === 'Escape') { ev.preventDefault(); closeAssistantImageLightbox(); }
        else if (ev.key === 'Tab') {
            const focusables = [...overlay.querySelectorAll('button:not([hidden]):not(:disabled)')];
            if (focusables.length) {
                const first = focusables[0], last = focusables[focusables.length - 1];
                if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus(); }
                else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus(); }
            }
        }
        else if (ev.key === 'ArrowLeft') { ev.preventDefault(); stepLightbox(-1); }
        else if (ev.key === 'ArrowRight') { ev.preventDefault(); stepLightbox(1); }
        else if (ev.key === '+' || ev.key === '=') { ev.preventDefault(); setLightboxZoom(lightboxScale + 0.35); }
        else if (ev.key === '-') { ev.preventDefault(); setLightboxZoom(lightboxScale - 0.35); }
        else if (ev.key === '0') { ev.preventDefault(); setLightboxZoom(1); }
    });

    // Pointer-capture Pan when image is zoomed (> 100%), released safely on pointercancel/blur
    const imgEl = overlay.querySelector('.assistant-lightbox-img');
    if (imgEl) {
        let lbDrag = false, lbPtr = null, lbStartX = 0, lbStartY = 0;
        const stopLbDrag = () => {
            if (!lbDrag) return;
            lbDrag = false;
            if (lbPtr !== null && typeof imgEl.releasePointerCapture === 'function') {
                try { imgEl.releasePointerCapture(lbPtr); } catch {}
            }
            lbPtr = null;
            imgEl.style.cursor = lightboxScale > 1 ? 'grab' : 'default';
        };
        imgEl.addEventListener('pointerdown', (e) => {
            if (lightboxScale <= 1 || e.button !== 0) return;
            e.preventDefault();
            lbDrag = true;
            lbPtr = e.pointerId;
            lbStartX = e.clientX - lightboxPanX;
            lbStartY = e.clientY - lightboxPanY;
            imgEl.style.cursor = 'grabbing';
            try { imgEl.setPointerCapture(lbPtr); } catch {}
        });
        imgEl.addEventListener('pointermove', (e) => {
            if (!lbDrag) return;
            lightboxPanX = e.clientX - lbStartX;
            lightboxPanY = e.clientY - lbStartY;
            applyLightboxTransform();
        });
        imgEl.addEventListener('pointerup', stopLbDrag);
        imgEl.addEventListener('pointercancel', stopLbDrag);
        imgEl.addEventListener('lostpointercapture', stopLbDrag);
        window.addEventListener('blur', stopLbDrag);
    }

    document.body.append(overlay);
    lightboxOverlay = overlay;
    return overlay;
}

let lightboxPanX = 0;
let lightboxPanY = 0;
let lightboxPrevOverflow = '';

function applyLightboxTransform() {
    if (!lightboxOverlay) return;
    const img = lightboxOverlay.querySelector('.assistant-lightbox-img');
    const lbl = lightboxOverlay.querySelector('.assistant-lightbox-zoom-label');
    if (img) {
        img.style.transform = `translate3d(${Math.round(lightboxPanX)}px, ${Math.round(lightboxPanY)}px, 0) scale(${lightboxScale})`;
        img.style.cursor = lightboxScale > 1 ? 'grab' : 'default';
    }
    if (lbl) lbl.textContent = `${Math.round(lightboxScale * 100)}%`;
}

function setLightboxZoom(nextScale) {
    lightboxScale = Math.max(0.5, Math.min(3.0, Math.round(nextScale * 100) / 100));
    if (lightboxScale <= 1) { lightboxPanX = 0; lightboxPanY = 0; }
    applyLightboxTransform();
}

function renderLightboxSlide() {
    if (!lightboxOverlay || !lightboxImages.length) return;
    const item = lightboxImages[lightboxIndex];
    const img = lightboxOverlay.querySelector('.assistant-lightbox-img');
    const cap = lightboxOverlay.querySelector('.assistant-lightbox-caption');
    const cnt = lightboxOverlay.querySelector('.assistant-lightbox-counter');
    const prevBtn = lightboxOverlay.querySelector('.is-prev');
    const nextBtn = lightboxOverlay.querySelector('.is-next');

    img.src = item.src;
    img.alt = item.caption || '';
    cap.textContent = item.source ? `${item.caption} · ${item.source}` : item.caption;
    cnt.textContent = lightboxImages.length > 1 ? `${lightboxIndex + 1} / ${lightboxImages.length}` : '';
    if (prevBtn) prevBtn.hidden = lightboxImages.length <= 1;
    if (nextBtn) nextBtn.hidden = lightboxImages.length <= 1;
    setLightboxZoom(1);
}

function stepLightbox(delta) {
    if (lightboxImages.length <= 1) return;
    lightboxIndex = (lightboxIndex + delta + lightboxImages.length) % lightboxImages.length;
    renderLightboxSlide();
}

function openAssistantImageLightbox(src, caption, source) {
    if (!src) return;
    lightboxReturnFocus = document.activeElement;
    const overlay = ensureAssistantLightbox();
    lightboxImages = collectVisibleAssistantImages();
    const idx = lightboxImages.findIndex(item => item.src === src);
    if (idx >= 0) {
        lightboxIndex = idx;
    } else {
        lightboxImages.unshift({ src, caption: caption || 'Hình ảnh tài liệu', source: source || '' });
        lightboxIndex = 0;
    }
    renderLightboxSlide();
    lightboxPrevOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    overlay.hidden = false;
    overlay.querySelector('[data-lb-action="close"]')?.focus();
}

function closeAssistantImageLightbox() {
    if (!lightboxOverlay) return;
    lightboxOverlay.hidden = true;
    document.body.style.overflow = lightboxPrevOverflow || '';
    if (lightboxReturnFocus && typeof lightboxReturnFocus.focus === 'function') {
        lightboxReturnFocus.focus();
    }
}

document.addEventListener('click', (ev) => {
    const img = ev.target instanceof HTMLImageElement ? ev.target : null;
    if (!img || !img.closest('.assistant-msg-body') || img.closest('.assistant-web-resource-card') || img.closest('.at-doc-cover-link')) return;
    if (!img.hidden && img.src) {
        openAssistantImageLightbox(img.src, img.alt || 'Hình ảnh minh họa', 'EduRepo AI');
    }
});

initPersonalMemoryModal();
init().catch(showError);

/* ============================================================================
 * Personal Memory Management Modal (HRAM 2.0 – Section 15)
 * ============================================================================ */
function initPersonalMemoryModal() {
    const openBtn = $('open-personal-memory');
    const modal = $('personal-memory-modal');
    if (!openBtn || !modal) return;
    const closeBtn = $('close-personal-memory');
    const toggleLt = $('mem-toggle-longterm');
    const togglePers = $('mem-toggle-personalize');
    const statsNote = $('mem-stats-note');
    const itemsList = $('mem-items-list');
    const itemsCount = $('mem-items-count');
    const summariesList = $('mem-summaries-list');
    const summariesCount = $('mem-summaries-count');
    const newInput = $('mem-new-content');
    const charCount = $('mem-char-count');
    const addBtn = $('mem-add-btn');
    const consolidateBtn = $('mem-consolidate-btn');
    const clearAllBtn = $('mem-clear-all-btn');
    const toggleHist = $('mem-toggle-history');
    const filterInput = $('mem-filter-input');
    const categoryFilters = $('mem-category-filters');
    const pmTabs = $('pm-tabs');
    const tabItemsCount = $('mem-tab-items-count');
    const tabSummariesCount = $('mem-tab-summaries-count');

    pmTabs?.addEventListener('click', (event) => {
        const tabBtn = event.target?.closest?.('[data-pm-tab]');
        if (!tabBtn) return;
        const target = tabBtn.dataset.pmTab;
        pmTabs.querySelectorAll('[data-pm-tab]').forEach((btn) => {
            const active = btn.dataset.pmTab === target;
            btn.classList.toggle('is-active', active);
            btn.setAttribute('aria-selected', String(active));
        });
        modal.querySelectorAll('[data-pm-panel]').forEach((panel) => {
            panel.hidden = panel.dataset.pmPanel !== target;
        });
        const bodyEl = modal.querySelector('.pm-body');
        if (bodyEl) bodyEl.scrollTop = 0;
    });

    const resolveCategoryTone = (raw) => {
        const key = String(raw || '').trim().toUpperCase();
        if (key === 'LEARNING_GOAL' || key === 'CAREER_GOAL') return 'goal';
        if (key === 'SKILL_LEVEL') return 'skill';
        if (key === 'PREFERENCE' || key === 'STUDY_STYLE') return 'pref';
        return 'other';
    };

    const createActionIcon = (kind) => {
        if (typeof document.createElementNS !== 'function') return null;
        const NS = 'http://www.w3.org/2000/svg';
        const svg = document.createElementNS(NS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('width', '13');
        svg.setAttribute('height', '13');
        svg.setAttribute('fill', 'none');
        svg.setAttribute('stroke', 'currentColor');
        svg.setAttribute('stroke-width', '2');
        svg.setAttribute('stroke-linecap', 'round');
        svg.setAttribute('stroke-linejoin', 'round');
        svg.setAttribute('aria-hidden', 'true');
        const path = document.createElementNS(NS, 'path');
        path.setAttribute('d', kind === 'edit'
            ? 'M12 20h9M16.5 3.5a2.12 2.12 0 1 1 3 3L7 19l-4 1 1-4Z'
            : 'M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6');
        svg.append(path);
        return svg;
    };
    const deleteTopicInput = $('mem-delete-topic-input');
    const deleteTopicBtn = $('mem-delete-topic-btn');

    let cachedItems = [];
    let activeCategoryFilter = 'ALL';
    let filterQuery = '';

    const CATEGORY_LABELS = {
        LEARNING_GOAL: 'Mục tiêu',
        CAREER_GOAL: 'Mục tiêu',
        SKILL_LEVEL: 'Kỹ năng',
        PREFERENCE: 'Sở thích',
        STUDY_STYLE: 'Phong cách',
        INTEREST_TOPIC: 'Chủ đề',
        GENERAL: 'Khác',
    };

    const formatCategoryLabel = (raw) => {
        if (!raw) return 'Khác';
        const key = String(raw).trim().toUpperCase();
        return CATEGORY_LABELS[key] || 'Khác';
    };

    const matchesCategoryFilter = (itemCat, filterKey) => {
        if (!filterKey || filterKey === 'ALL') return true;
        const key = String(itemCat || '').trim().toUpperCase();
        if (filterKey === 'LEARNING_GOAL') return key === 'LEARNING_GOAL' || key === 'CAREER_GOAL';
        if (filterKey === 'PREFERENCE') return key === 'PREFERENCE' || key === 'STUDY_STYLE';
        if (filterKey === 'INTEREST_TOPIC') {
            return !['LEARNING_GOAL', 'CAREER_GOAL', 'SKILL_LEVEL', 'PREFERENCE', 'STUDY_STYLE'].includes(key);
        }
        return key === filterKey;
    };

    const updateCharCount = () => {
        if (!charCount || !newInput) return;
        const len = (newInput.value || '').length;
        charCount.textContent = `${len}/1000`;
        charCount.classList?.toggle?.('is-warn', len >= 850);
    };

    newInput?.addEventListener('keydown', (event) => {
        if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && addBtn && !addBtn.disabled) {
            event.preventDefault();
            addBtn.click();
        }
    });

    const renderItems = () => {
        if (!itemsList) return;
        itemsList.replaceChildren();
        const q = filterQuery.trim().toLowerCase();
        const filtered = cachedItems.filter(item => {
            if (!matchesCategoryFilter(item.category, activeCategoryFilter)) return false;
            if (!q) return true;
            const hay = `${item.content || ''} ${formatCategoryLabel(item.category)}`.toLowerCase();
            return hay.includes(q);
        });
        if (itemsCount) itemsCount.textContent = String(cachedItems.length);

        if (!cachedItems.length) {
            const empty = document.createElement('div');
            empty.className = 'pm-empty-state';
            empty.textContent = 'Chưa có thông tin cá nhân nào được lưu. Thêm mục tiêu hoặc trình độ ở khung phía trên để AI ghi nhớ.';
            itemsList.append(empty);
            return;
        }
        if (!filtered.length) {
            const empty = document.createElement('div');
            empty.className = 'pm-empty-state';
            empty.textContent = 'Không tìm thấy mục ghi nhớ nào khớp với bộ lọc hiện tại.';
            itemsList.append(empty);
            return;
        }

        for (const item of filtered) {
            const tone = resolveCategoryTone(item.category);
            const card = document.createElement('article');
            card.className = `pm-item-card is-tone-${tone}`;

            const top = document.createElement('div');
            top.className = 'pm-item-top';

            const meta = document.createElement('div');
            meta.className = 'pm-item-meta';

            const catPill = document.createElement('span');
            catPill.className = `pm-cat-pill is-tone-${tone}`;
            catPill.textContent = formatCategoryLabel(item.category);
            meta.append(catPill);

            const isConfirmed = item.sourceType === 'USER_CONFIRMED';
            const trustPill = document.createElement('span');
            trustPill.className = `pm-trust-pill ${isConfirmed ? 'is-confirmed' : 'is-inferred'}`;
            trustPill.textContent = isConfirmed ? 'Đã xác nhận' : 'AI suy luận';
            meta.append(trustPill);

            if (item.conflictFlag && item.version) {
                const verPill = document.createElement('span');
                verPill.className = 'pm-version-pill';
                verPill.textContent = `v${item.version}`;
                meta.append(verPill);
            }

            const actions = document.createElement('div');
            actions.className = 'pm-item-actions';

            const editBtn = document.createElement('button');
            editBtn.type = 'button';
            editBtn.className = 'pm-item-btn';
            const editIcon = createActionIcon('edit');
            const editLbl = document.createElement('span');
            editLbl.textContent = 'Sửa';
            if (editIcon) editBtn.append(editIcon);
            editBtn.append(editLbl);

            const delBtn = document.createElement('button');
            delBtn.type = 'button';
            delBtn.className = 'pm-item-btn is-danger';
            const delIcon = createActionIcon('delete');
            const delLbl = document.createElement('span');
            delLbl.textContent = 'Xóa';
            if (delIcon) delBtn.append(delIcon);
            delBtn.append(delLbl);

            actions.append(editBtn, delBtn);
            top.append(meta, actions);

            const bodyText = document.createElement('p');
            bodyText.className = 'pm-item-text';
            bodyText.textContent = item.content || '';

            editBtn.addEventListener('click', () => {
                if (card.querySelector('.pm-inline-editor')) return;
                const editorWrap = document.createElement('div');
                editorWrap.className = 'pm-inline-editor';

                const editor = document.createElement('textarea');
                editor.className = 'pm-textarea';
                editor.rows = 2;
                editor.value = item.content || '';
                editor.setAttribute('aria-label', 'Chỉnh sửa thông tin đã nhớ');
                editor.maxLength = 1000;

                const editRow = document.createElement('div');
                editRow.className = 'pm-inline-editor-actions';

                const save = document.createElement('button');
                save.type = 'button';
                save.className = 'pm-btn pm-btn--primary pm-btn--sm';
                save.textContent = 'Lưu thay đổi';
                save.addEventListener('click', async () => {
                    if (!editor.value.trim()) return;
                    save.disabled = true;
                    save.textContent = 'Đang lưu…';
                    try {
                        await api('/api/assistant/memory/items/' + item.id, 'PUT', {
                            content: editor.value.trim(),
                            category: item.category
                        });
                        notifyToast('success', 'Đã cập nhật thông tin ghi nhớ.');
                        await loadProfile();
                    } catch (error) {
                        showError(error);
                        save.disabled = false;
                        save.textContent = 'Lưu thay đổi';
                    }
                });

                const cancel = document.createElement('button');
                cancel.type = 'button';
                cancel.className = 'pm-btn pm-btn--secondary pm-btn--sm';
                cancel.textContent = 'Hủy';
                cancel.addEventListener('click', () => editorWrap.remove());

                editRow.append(cancel, save);
                editorWrap.append(editor, editRow);
                card.append(editorWrap);
                editor.focus();
            });

            delBtn.addEventListener('click', async () => {
                delBtn.disabled = true;
                try {
                    await api('/api/assistant/memory/items/' + item.id, 'DELETE');
                    notifyToast('success', 'Đã xóa mục ghi nhớ.');
                    await loadProfile();
                } catch (err) {
                    delBtn.disabled = false;
                    showError(err);
                }
            });

            card.append(top, bodyText);
            itemsList.append(card);
        }
    };

    const loadProfile = async () => {
        try {
            const data = await api('/api/assistant/memory/profile');
            if (toggleLt) toggleLt.checked = !!data.settings?.longTermMemoryEnabled;
            if (togglePers) togglePers.checked = !!data.settings?.personalizationEnabled;
            if (toggleHist) toggleHist.checked = data.settings?.conversationHistoryEnabled !== false;
            cachedItems = Array.isArray(data.items) ? data.items : [];
            const sums = Array.isArray(data.summaries) ? data.summaries : [];

            if (statsNote) {
                statsNote.textContent = `${data.indexedConversationsCount || 0} lượt hỏi đáp · ${cachedItems.length} mục ghi nhớ · ${sums.length} chủ đề tóm tắt`;
            }
            if (tabItemsCount) tabItemsCount.textContent = String(cachedItems.length);
            if (tabSummariesCount) tabSummariesCount.textContent = String(sums.length);
            renderItems();

            if (summariesCount) summariesCount.textContent = String(sums.length);
            if (summariesList) {
                summariesList.replaceChildren();
                if (!sums.length) {
                    const empty = document.createElement('div');
                    empty.className = 'pm-empty-state';
                    empty.textContent = 'Chưa có bản tóm tắt chủ đề nào. Bấm "Hợp nhất tóm tắt" để hệ thống tổng hợp từ lịch sử học tập của bạn.';
                    summariesList.append(empty);
                } else {
                    for (const s of sums) {
                        const card = document.createElement('article');
                        card.className = 'pm-summary-card';

                        const head = document.createElement('div');
                        head.className = 'pm-summary-head';

                        const topicWrap = document.createElement('div');
                        topicWrap.className = 'pm-summary-topic-wrap';

                        const topicEl = document.createElement('strong');
                        topicEl.className = 'pm-summary-topic';
                        topicEl.textContent = s.topic || 'Chủ đề';

                        const verEl = document.createElement('span');
                        verEl.className = 'pm-version-pill';
                        verEl.textContent = `v${s.version || 1}`;
                        topicWrap.append(topicEl, verEl);

                        const delTopicBtn = document.createElement('button');
                        delTopicBtn.type = 'button';
                        delTopicBtn.className = 'pm-item-btn is-danger';
                        delTopicBtn.textContent = 'Xóa chủ đề';
                        delTopicBtn.addEventListener('click', async () => {
                            if (!window.confirm(`Xóa đồng bộ mọi bộ nhớ thuộc chủ đề "${s.topic}"?`)) return;
                            delTopicBtn.disabled = true;
                            try {
                                await api('/api/assistant/memory/topics/' + encodeURIComponent(s.topic), 'DELETE');
                                notifyToast('success', `Đã xóa chủ đề "${s.topic}".`);
                                await loadProfile();
                            } catch (err) {
                                delTopicBtn.disabled = false;
                                showError(err);
                            }
                        });

                        head.append(topicWrap, delTopicBtn);

                        const summaryText = document.createElement('p');
                        summaryText.className = 'pm-summary-text';
                        summaryText.textContent = s.summaryText || '';

                        card.append(head, summaryText);
                        summariesList.append(card);
                    }
                }
            }
        } catch (err) {
            showError(err);
        }
    };

    const closeMemoryModal = () => {
        modal.close();
        openBtn.focus();
    };
    openBtn.addEventListener('click', () => {
        modal.showModal();
        closeBtn?.focus();
        updateCharCount();
        void loadProfile();
    });
    closeBtn?.addEventListener('click', closeMemoryModal);
    modal.addEventListener('click', (ev) => { if (ev.target === modal) closeMemoryModal(); });
    modal.addEventListener('cancel', (ev) => { ev.preventDefault(); closeMemoryModal(); });

    newInput?.addEventListener('input', updateCharCount);
    newInput?.addEventListener('keydown', (ev) => {
        if ((ev.ctrlKey || ev.metaKey) && ev.key === 'Enter') {
            ev.preventDefault();
            addBtn?.click();
        }
    });

    filterInput?.addEventListener('input', () => {
        filterQuery = filterInput.value || '';
        renderItems();
    });

    categoryFilters?.addEventListener('click', (ev) => {
        const pill = ev.target?.closest?.('.pm-filter-pill');
        if (!pill) return;
        activeCategoryFilter = pill.getAttribute('data-cat') || 'ALL';
        categoryFilters.querySelectorAll('.pm-filter-pill').forEach(btn => {
            btn.classList.toggle('is-active', btn === pill);
        });
        renderItems();
    });

    const saveToggles = async () => {
        await api('/api/assistant/memory/settings', 'PATCH', {
            longTermMemoryEnabled: !!toggleLt?.checked,
            personalizationEnabled: !!togglePers?.checked,
            conversationHistoryEnabled: !!toggleHist?.checked
        });
        notifyToast('success', 'Đã lưu cài đặt bộ nhớ.');
        await loadProfile();
    };
    toggleLt?.addEventListener('change', () => saveToggles().catch(showError));
    togglePers?.addEventListener('change', () => saveToggles().catch(showError));
    toggleHist?.addEventListener('change', () => saveToggles().catch(showError));

    deleteTopicBtn?.addEventListener('click', async () => {
        const topic = deleteTopicInput?.value?.trim();
        if (!topic) return;
        if (!window.confirm(`Xóa toàn bộ bộ nhớ và tóm tắt liên quan đến chủ đề "${topic}"?`)) return;
        await api('/api/assistant/memory/topics/' + encodeURIComponent(topic), 'DELETE');
        deleteTopicInput.value = '';
        await loadProfile();
    });

    const newCategory = $('mem-new-category');
    addBtn?.addEventListener('click', async () => {
        const val = newInput?.value?.trim();
        if (!val) {
            newInput?.focus();
            return;
        }
        const category = newCategory?.value || 'LEARNING_GOAL';
        addBtn.disabled = true;
        try {
            await api('/api/assistant/memory/items', 'POST', { content: val, category });
            newInput.value = '';
            updateCharCount();
            notifyToast('success', 'Đã lưu vào bộ nhớ cá nhân.');
            await loadProfile();
        } catch (err) {
            showError(err);
        } finally {
            addBtn.disabled = false;
        }
    });

    consolidateBtn?.addEventListener('click', async () => {
        const prevText = consolidateBtn.textContent;
        consolidateBtn.disabled = true;
        consolidateBtn.textContent = 'Đang hợp nhất…';
        try {
            await api('/api/assistant/memory/consolidate', 'POST', {});
            notifyToast('success', 'Đã cập nhật bản tóm tắt hội thoại.');
            await loadProfile();
        } catch (err) {
            showError(err);
        } finally {
            consolidateBtn.disabled = false;
            consolidateBtn.textContent = prevText;
        }
    });

    clearAllBtn?.addEventListener('click', async () => {
        if (!window.confirm('Xóa toàn bộ bộ nhớ cá nhân, bản tóm tắt và chỉ mục ghi nhớ của bạn?')) return;
        clearAllBtn.disabled = true;
        try {
            await api('/api/assistant/memory/all', 'DELETE');
            notifyToast('success', 'Đã xóa toàn bộ bộ nhớ cá nhân.');
            await loadProfile();
        } catch (err) {
            showError(err);
        } finally {
            clearAllBtn.disabled = false;
        }
    });
}

function resolveTimeOfDayGreeting(now = new Date(), fullName = '') {
    const hour = now instanceof Date ? now.getHours() : new Date().getHours();
    let periodGreeting;
    let promptLine;
    let subLine;
    let periodKey;
    if (hour >= 5 && hour < 11) {
        periodKey = 'morning';
        periodGreeting = 'Chào buổi sáng';
        promptLine = 'Sáng nay bạn muốn hỏi gì?';
        subLine = 'Tra cứu học liệu, tóm tắt giáo trình và lập lộ trình học.';
    } else if (hour >= 11 && hour < 14) {
        periodKey = 'noon';
        periodGreeting = 'Chào buổi trưa';
        promptLine = 'Trưa nay bạn muốn tìm hiểu điều gì?';
        subLine = 'Tìm nhanh tài liệu, giải thích khái niệm và luyện câu hỏi.';
    } else if (hour >= 14 && hour < 18) {
        periodKey = 'afternoon';
        periodGreeting = 'Chào buổi chiều';
        promptLine = 'Chiều nay bạn cần hỗ trợ gì?';
        subLine = 'Hỏi đáp giáo trình, tổng hợp tài liệu và ôn tập hiệu quả.';
    } else if (hour >= 18 && hour < 22) {
        periodKey = 'evening';
        periodGreeting = 'Chào buổi tối';
        promptLine = 'Tối nay bạn muốn hỏi gì?';
        subLine = 'Tra cứu tài liệu, tổng hợp kiến thức hoặc hỏi đáp trực tiếp.';
    } else {
        periodKey = 'night';
        periodGreeting = 'Chào buổi đêm';
        promptLine = 'Đêm muộn rồi, bạn muốn hỏi gì?';
        subLine = 'Hỏi nhanh về học liệu, kiến thức chuyên ngành hoặc bài tập.';
    }
    const cleanName = String(fullName || '').trim();
    const rawShortName = cleanName ? cleanName.split(/\s+/).pop() : '';
    const shortName = rawShortName && rawShortName === rawShortName.toUpperCase() && rawShortName.length > 2
        ? rawShortName.charAt(0).toUpperCase() + rawShortName.slice(1).toLowerCase()
        : rawShortName;
    const greeting = shortName ? `${periodGreeting}, ${shortName}` : periodGreeting;
    return { periodKey, greeting, prompt: promptLine, sub: subLine };
}

function buildWelcomePeriodIcon(periodKey) {
    if (typeof document.createElementNS !== 'function') return null;
    const NS = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(NS, 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', '15');
    svg.setAttribute('height', '15');
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '1.9');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    const add = (tag, attrs) => {
        const node = document.createElementNS(NS, tag);
        Object.entries(attrs).forEach(([k, v]) => node.setAttribute(k, String(v)));
        svg.append(node);
    };
    if (periodKey === 'morning') {
        add('path', { d: 'M12 3v3M4.93 10.93l2.12 2.12M19.07 10.93l-2.12 2.12M2 18h20M7 18a5 5 0 0 1 10 0' });
    } else if (periodKey === 'noon') {
        add('circle', { cx: 12, cy: 12, r: 4 });
        add('path', { d: 'M12 2v2.5M12 19.5V22M4.93 4.93l1.77 1.77M17.3 17.3l1.77 1.77M2 12h2.5M19.5 12H22M4.93 19.07l1.77-1.77M17.3 6.7l1.77-1.77' });
    } else if (periodKey === 'afternoon') {
        add('path', { d: 'M12 10V4M4.93 11.93l2.12 2.12M19.07 11.93l-2.12 2.12M2 19h20M7 19a5 5 0 0 1 10 0' });
    } else {
        add('path', { d: 'M20.5 14.5A8.5 8.5 0 1 1 9.5 3.5a6.5 6.5 0 0 0 11 11Z' });
    }
    return svg;
}

function updateWelcomeGreeting() {
    const welcomeEl = $('welcome');
    const greetingEl = $('welcome-greeting');
    const promptEl = $('welcome-prompt');
    const subEl = $('welcome-sub');
    const iconEl = $('welcome-icon');
    if (!welcomeEl || !greetingEl || !promptEl) return;
    const { periodKey, greeting, prompt, sub } = resolveTimeOfDayGreeting(new Date(), welcomeEl.dataset?.userName || '');
    welcomeEl.dataset.period = periodKey;
    greetingEl.textContent = greeting;
    promptEl.textContent = prompt;
    if (subEl) subEl.textContent = sub;
    if (iconEl) {
        const iconNode = buildWelcomePeriodIcon(periodKey);
        if (iconNode) iconEl.replaceChildren(iconNode);
    }
}

updateWelcomeGreeting();

if (typeof mountSkydiveCopilot === 'function') {
    skydiveCopilot = mountSkydiveCopilot({
        priority: 10,
        ...skydiveChatHooks({
            form: $('question-form'), textarea: $('question'), getVoice: () => voiceMode,
            blocked: () => busy ? 'AI đang trả lời câu trước. Hãy đợi một chút.'
                : pendingImageFile ? 'Bạn có ảnh chờ gửi. Hãy gửi hoặc gỡ ảnh trong khung chat trước.'
                : privateFileBlockReason()
        }),
        getCsrf: () => ({ token: csrf, header: csrfHeader }),
        onAttachImage: (file) => setPendingImage(file, { focus: true }),
        onInsertReport: (reportMd) => {
            const qInput = $('question');
            if (!qInput) return;
            qInput.value = `Đây là báo cáo kiểm tra giao diện từ EduRepo Skydive, hãy phân tích và đề xuất cải thiện:\n\n${reportMd}`;
            syncComposerSize();
            updateSendBtnState();
            qInput.focus();
        }
    });
    const topbar = document.querySelector('.edurepo-chat-topbar');
    if (topbar && !topbar.querySelector('.skydive-trigger-btn')) {
        const rightWrap = document.createElement('div');
        rightWrap.className = 'edurepo-chat-topbar-right';
        rightWrap.style.marginLeft = 'auto';
        rightWrap.append(skydiveCopilot.createTriggerButton({ compact: false }));
        topbar.append(rightWrap);
    }
}

// Document Detail Panel (UI/UX 11.0 — đóng theo yêu cầu bằng nút hoặc phím Escape)
$('close-doc-detail')?.addEventListener('click', closeDocumentDetailPanel);
document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && $('doc-detail-panel') && !$('doc-detail-panel').hidden) {
        closeDocumentDetailPanel();
        return;
    }
    if (event.altKey && !event.ctrlKey && !event.metaKey && String(event.key || '').toLowerCase() === 'n') {
        const openDialog = document.querySelector?.('dialog[open]');
        if (!openDialog && $('new-session')) {
            event.preventDefault();
            $('new-session').click();
            $('question')?.focus?.();
        }
    }
});
