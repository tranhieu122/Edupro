// ==========================================================================
// EduRepo Assistant Chatbot Widget (Authentic ChatGPT Web Experience)
// Giao diện Chat thuần túy, kết nối trực tiếp AI Global Chat
// ==========================================================================
import { closeActiveRichModal, disposeAllAssistantCharts, disposeAllAssistantDiagrams, disposeAllAssistantEditors, renderDocumentCards, renderMarkdown, renderMermaidDiagrams } from './assistant-markdown.js?v=12.7';
import { readAssistantResponse, requestWithFreshSession } from './assistant-widget-response.js';
import { buildFollowUpSuggestions } from './assistant-suggestions.js?v=1.3';
import { stripMarkdownToPlainText } from './assistant-export.js?v=1.0';
import { mountAssistantVoice } from './assistant-voice.js?v=22.1';
import { Toast } from './modules/toast.js?v=1.1';
import { insertResourceCard } from './assistant-resource-layout.js?v=11.0';
import { extractAgentConfirmationActions, renderAgentConfirmationBar } from './assistant-roadmap-cards.js?v=12.8';

(() => {
    // ----------------------------------------------------------------------
    // 1. DOM References
    // ----------------------------------------------------------------------
    const triggerBtn = document.querySelector('[data-assistant-trigger]');
    const panel = document.querySelector('[data-assistant-popover]');
    if (!triggerBtn || !panel) return;
    // Portal nút launcher và khung popover trực tiếp ra document.body để position:fixed
    // luôn bám chuẩn góc dưới phải viewport, không bao giờ bị header (backdrop-filter/transform)
    // biến thành containing block gây trôi ngược lên mép trên và bị cắt.
    if (triggerBtn.parentElement !== document.body) {
        document.body.appendChild(triggerBtn);
    }
    if (panel.parentElement !== document.body) {
        document.body.appendChild(panel);
    }
    if (!document.querySelector('link[data-assistant-research-style]')) {
        const sheet = document.createElement('link');
        sheet.rel = 'stylesheet';
        sheet.href = '/css/components/assistant-research.css?v=2';
        sheet.dataset.assistantResearchStyle = '';
        document.head.append(sheet);
    }

    const closeBtn = panel.querySelector('[data-assistant-close]');
    const newChatBtn = panel.querySelector('[data-assistant-new-chat]');
    const statusBanner = panel.querySelector('[data-assistant-widget-status]');
    const heroView = panel.querySelector('[data-assistant-hero-view]');
    const widgetGreetingEl = panel.querySelector('[data-widget-greeting]');
    if (widgetGreetingEl) {
        const hour = new Date().getHours();
        const greet = hour >= 5 && hour < 11 ? 'Chào buổi sáng!'
            : hour >= 11 && hour < 14 ? 'Chào buổi trưa!'
            : hour >= 14 && hour < 18 ? 'Chào buổi chiều!'
            : 'Chào buổi tối!';
        widgetGreetingEl.textContent = `${greet} Bạn muốn hỏi gì?`;
    }
    const messagesContainer = panel.querySelector('[data-assistant-widget-messages]');
    const scrollBottomBtn = panel.querySelector('[data-assistant-scroll-bottom]');
    const suggestionsContainer = panel.querySelector('[data-assistant-suggestions]');
    const form = panel.querySelector('[data-assistant-widget-form]');
    const questionTextarea = panel.querySelector('#assistant-widget-question');
    const sendBtn = panel.querySelector('[data-assistant-send-btn]');
    const bodyContainer = panel.querySelector('.chatgpt-popover-body');
    const voiceMode = mountAssistantVoice({
        host: panel.querySelector('.chatgpt-footer-container'),
        trigger: sendBtn,
        textarea: questionTextarea,
        form,
        scope: 'widget',
        autoSendOnSilence: true,
        getLatestAnswer: () => {
            const answers = messagesContainer?.querySelectorAll('.assistant-msg-bot .chatgpt-msg-content, .chatgpt-message-assistant .chatgpt-msg-content');
            return answers?.length ? answers[answers.length - 1].textContent || '' : '';
        },
        getConversationHistory: () => {
            if (!messagesContainer) return [];
            const items = [];
            messagesContainer.querySelectorAll('.assistant-msg-user, .assistant-msg-bot').forEach((node, idx) => {
                const isUser = node.classList.contains('assistant-msg-user');
                const contentEl = isUser ? node : (node.querySelector('.chatgpt-msg-content') || node);
                const text = (contentEl.textContent || '').trim();
                if (text) items.push({ id: `widget-${idx}`, role: isUser ? 'USER' : 'ASSISTANT', content: text });
            });
            return items;
        },
        cancelActiveRequest: () => {
            if (activeCancelId) {
                const { token, header } = getCsrf();
                const headers = {};
                if (token && header) headers[header] = token;
                void fetch(`/api/assistant/requests/${encodeURIComponent(activeCancelId)}/cancel`, {
                    method: 'POST', credentials: 'same-origin', cache: 'no-store', headers
                }).catch(() => {});
            }
            activeChatController?.abort('user-stop');
        }
    });

    // ----------------------------------------------------------------------
    // 2. State
    // ----------------------------------------------------------------------
    let isWaitingAnswer = false;
    let lastQuestion = '';
    let lastClientMsgId = '';
    let messageCount = 0;
    let retryCount = 0;
    let restoredWidgetSession = false;
    let activeChatController = null;
    let activeCancelId = null;

    // ----------------------------------------------------------------------
    // 3. CSRF & API Helpers
    // ----------------------------------------------------------------------
    function getCsrf() {
        const token = panel.dataset.csrfToken ||
            document.querySelector('meta[name="csrf-token"]')?.getAttribute('content') ||
            document.querySelector('[data-realtime]')?.dataset.csrfToken;
        const header = panel.dataset.csrfHeader ||
            document.querySelector('meta[name="csrf-header"]')?.getAttribute('content') ||
            document.querySelector('[data-realtime]')?.dataset.csrfHeader ||
            'X-CSRF-TOKEN';
        return { token, header };
    }

    async function api(path, method = 'GET', body = null, timeoutMs = 45000, stoppable = false) {
        const headers = { Accept: 'application/json' };
        const { token, header } = getCsrf();

        if (method !== 'GET') {
            if (token && header) headers[header] = token;
            headers['Content-Type'] = 'application/json';
        }

        const controller = new AbortController();
        if (stoppable) activeChatController = controller;
        const timeoutId = setTimeout(() => controller.abort(), timeoutMs);

        try {
            const response = await fetch(path, {
                method,
                headers,
                credentials: 'same-origin',
                cache: 'no-store',
                signal: controller.signal,
                body: body === null ? undefined : JSON.stringify(body)
            });

            clearTimeout(timeoutId);

            if (response.status === 401 || response.redirected && response.url.includes('/login')) {
                const authErr = new Error('Bạn cần đăng nhập để sử dụng tính năng này.');
                authErr.isAuth = true;
                throw authErr;
            }

            if (response.status === 504) {
                const timeoutErr = new Error('Hệ thống xử lý quá lâu. Vui lòng thử lại sau.');
                timeoutErr.isTimeout = true;
                timeoutErr.status = 504;
                throw timeoutErr;
            }

            if (response.status === 429) {
                const quotaErr = new Error('Hệ thống AI đang tạm thời đạt giới hạn yêu cầu (429). Vui lòng đợi giây lát rồi thử lại.');
                quotaErr.status = 429;
                quotaErr.retryable = true;
                throw quotaErr;
            }

            return await readAssistantResponse(response);
        } catch (error) {
            clearTimeout(timeoutId);
            if (error.name === 'AbortError') {
                if (controller.signal.reason === 'user-stop') {
                    const cancelled = new Error('Đã dừng phản hồi.');
                    cancelled.isCancelled = true;
                    throw cancelled;
                }
                const timeoutErr = new Error('Phản hồi đang mất nhiều thời gian. Bạn có thể thử lại sau.');
                timeoutErr.isTimeout = true;
                throw timeoutErr;
            }
            throw error;
        } finally {
            if (activeChatController === controller) activeChatController = null;
        }
    }

    // ----------------------------------------------------------------------
    // 4. Status Banner
    // ----------------------------------------------------------------------
    function setStatus(text, type = 'normal') {
        if (!statusBanner) return;
        statusBanner.textContent = text;
        statusBanner.dataset.error = String(type === 'error');
        statusBanner.dataset.show = String(Boolean(text));
    }

    function safeSessionGet(key) {
        try { return sessionStorage.getItem(key); } catch (_) { return null; }
    }
    function safeSessionSet(key, val) {
        try { sessionStorage.setItem(key, val); } catch (_) { /* ignore private-mode/quota errors */ }
    }
    function safeSessionRemove(key) {
        try { sessionStorage.removeItem(key); } catch (_) { /* ignore storage errors */ }
    }

    // ----------------------------------------------------------------------
    // 5. Open & Close Popover
    // ----------------------------------------------------------------------
    async function restoreWidgetSessionIfNeeded() {
        if (restoredWidgetSession || messageCount > 0) return;
        restoredWidgetSession = true;
        const storedSessionId = safeSessionGet('edurepo_widget_session_id');
        if (!storedSessionId) return;
        try {
            const page = await api(`/api/assistant/sessions/${encodeURIComponent(storedSessionId)}/messages`, 'GET', null, 15000);
            const messages = Array.isArray(page) ? page : (Array.isArray(page?.items) ? page.items : []);
            if (messages.length === 0) return;
            if (heroView) heroView.hidden = true;
            if (suggestionsContainer) suggestionsContainer.hidden = true;
            let priorQuestion = '';
            for (const msg of messages) {
                if (msg.role === 'USER') {
                    appendUserMessage(msg.content || '');
                    priorQuestion = msg.content || '';
                } else {
                    appendAssistantMessage(msg.content || '', msg.sources || [], msg.documents || [],
                        '', msg.scope || 'GLOBAL', null, msg.id || null, msg.feedback || null,
                        msg.status || 'COMPLETED', priorQuestion);
                }
                messageCount++;
            }
        } catch (error) {
            if (error?.status === 404 || error?.status === 403) {
                safeSessionRemove('edurepo_widget_session_id');
            }
        }
    }

    function openWidget() {
        panel.hidden = false;
        triggerBtn.setAttribute('aria-expanded', 'true');
        triggerBtn.hidden = true;
        restoreWidgetSessionIfNeeded();

        requestAnimationFrame(() => {
            if (questionTextarea) {
                questionTextarea.focus();
            } else if (closeBtn) {
                closeBtn.focus();
            }
        });
    }

    function closeWidget() {
        voiceMode?.close();
        panel.hidden = true;
        triggerBtn.setAttribute('aria-expanded', 'false');
        triggerBtn.hidden = false;
        triggerBtn.focus();
    }

    triggerBtn.addEventListener('click', (event) => {
        event.preventDefault();
        if (panel.hidden) {
            openWidget();
        } else {
            closeWidget();
        }
    });

    closeBtn?.addEventListener('click', (event) => {
        event.preventDefault();
        closeWidget();
    });

    function startNewWidgetChat() {
        if (activeCancelId) {
            const { token, header } = getCsrf();
            const headers = {};
            if (token && header) headers[header] = token;
            void fetch(`/api/assistant/requests/${encodeURIComponent(activeCancelId)}/cancel`, {
                method: 'POST', credentials: 'same-origin', cache: 'no-store', headers
            }).catch(() => {});
            activeCancelId = null;
        }
        activeChatController?.abort('user-stop');
        voiceMode?.close?.();
        safeSessionRemove('edurepo_widget_session_id');
        if (typeof closeActiveRichModal === 'function') closeActiveRichModal();
        if (typeof disposeAllAssistantCharts === 'function') disposeAllAssistantCharts(messagesContainer);
        if (typeof disposeAllAssistantDiagrams === 'function') disposeAllAssistantDiagrams(messagesContainer);
        if (typeof disposeAllAssistantEditors === 'function') disposeAllAssistantEditors();
        messagesContainer?.replaceChildren();
        messageCount = 0;
        if (heroView) heroView.hidden = false;
        if (suggestionsContainer) suggestionsContainer.hidden = false;
        lastQuestion = '';
        lastClientMsgId = '';
        retryCount = 0;
        restoredWidgetSession = true;
        isWaitingAnswer = false;
        form?.removeAttribute('aria-busy');
        clearWidgetPendingImage(true);
        setStatus('', 'normal');
        if (scrollBottomBtn) scrollBottomBtn.hidden = true;
        if (questionTextarea) {
            questionTextarea.value = '';
            questionTextarea.style.height = '22px';
            const box = questionTextarea.closest('.chatgpt-capsule-box');
            if (box) {
                box.style.borderRadius = '22px';
                box.style.height = '42px';
                box.style.maxHeight = '46px';
            }
            questionTextarea.focus();
        }
        updateComposerState();
    }

    newChatBtn?.addEventListener('click', (event) => {
        event.preventDefault();
        startNewWidgetChat();
    });

    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && !panel.hidden) {
            event.preventDefault();
            closeWidget();
        }
    });

    // ----------------------------------------------------------------------
    // 6. Composer & Gửi Câu Hỏi (Hỗ trợ dán ảnh chụp màn hình Ctrl+V)
    // ----------------------------------------------------------------------
    let widgetPendingImage = null;
    let widgetPendingImageUrl = null;
    const widgetPreviewChip = document.createElement('div');
    widgetPreviewChip.className = 'widget-pasted-image-chip';
    widgetPreviewChip.hidden = true;
    const widgetPreviewThumb = document.createElement('img');
    widgetPreviewThumb.className = 'widget-pasted-image-thumb';
    widgetPreviewThumb.alt = 'Ảnh đã dán';
    const widgetPreviewRemove = document.createElement('button');
    widgetPreviewRemove.type = 'button';
    widgetPreviewRemove.className = 'widget-pasted-image-remove';
    widgetPreviewRemove.setAttribute('aria-label', 'Bỏ ảnh đã dán');
    widgetPreviewRemove.textContent = '✕';
    widgetPreviewChip.append(widgetPreviewThumb, widgetPreviewRemove);
    if (form && form.parentElement) {
        form.parentElement.insertBefore(widgetPreviewChip, form);
    }

    function setWidgetPendingImage(file) {
        if (!file || !file.type || !file.type.startsWith('image/')) return;
        if (file.size > 10 * 1024 * 1024) {
            setStatus('Ảnh vượt quá giới hạn 10 MB.', 'error');
            return;
        }
        if (widgetPendingImageUrl) URL.revokeObjectURL(widgetPendingImageUrl);
        widgetPendingImage = file;
        widgetPendingImageUrl = URL.createObjectURL(file);
        widgetPreviewThumb.src = widgetPendingImageUrl;
        widgetPreviewChip.hidden = false;
        setStatus('Đã dán ảnh. Nhấn Enter để AI đọc và trả lời.', 'normal');
        questionTextarea?.focus();
        updateComposerState();
    }

    function clearWidgetPendingImage(revoke = true) {
        if (revoke && widgetPendingImageUrl) URL.revokeObjectURL(widgetPendingImageUrl);
        widgetPendingImage = null;
        widgetPendingImageUrl = null;
        widgetPreviewThumb.removeAttribute('src');
        widgetPreviewChip.hidden = true;
        updateComposerState();
    }

    widgetPreviewRemove.addEventListener('click', () => {
        clearWidgetPendingImage(true);
        setStatus('', 'normal');
    });

    questionTextarea?.addEventListener('paste', (event) => {
        const items = event.clipboardData?.items;
        if (!items) return;
        for (const item of items) {
            if (item.kind === 'file' && item.type && item.type.startsWith('image/')) {
                const file = item.getAsFile();
                if (file) {
                    event.preventDefault();
                    setWidgetPendingImage(file);
                    return;
                }
            }
        }
    });

    function updateComposerState() {
        const hasText = (questionTextarea && questionTextarea.value.trim().length > 0) || Boolean(widgetPendingImage);
        if (sendBtn) {
            if (isWaitingAnswer) {
                sendBtn.classList.remove('mode-voice', 'mode-send');
                sendBtn.classList.add('mode-stop');
                sendBtn.type = 'button';
                sendBtn.disabled = false;
                sendBtn.title = 'Dừng phản hồi';
                sendBtn.setAttribute('aria-label', 'Dừng phản hồi');
            } else if (hasText) {
                sendBtn.classList.remove('mode-voice', 'mode-stop');
                sendBtn.classList.add('mode-send');
                sendBtn.type = 'submit';
                sendBtn.disabled = false;
                sendBtn.title = 'Gửi câu hỏi (Enter)';
                sendBtn.setAttribute('aria-label', 'Gửi câu hỏi');
            } else {
                sendBtn.classList.remove('mode-send', 'mode-stop');
                sendBtn.classList.add('mode-voice');
                sendBtn.type = 'button';
                sendBtn.disabled = false;
                sendBtn.title = voiceMode?.isOpen() ? 'Dừng nói' : 'Bắt đầu nói';
                sendBtn.setAttribute('aria-label', sendBtn.title);
            }
        }
        if (questionTextarea) {
            questionTextarea.disabled = isWaitingAnswer;
        }
    }

    questionTextarea?.addEventListener('input', () => {
        const box = questionTextarea.closest('.chatgpt-capsule-box');
        questionTextarea.style.height = 'auto';
        const newHeight = Math.min(questionTextarea.scrollHeight, 108);
        questionTextarea.style.height = (newHeight > 22 ? newHeight : 22) + 'px';
        if (box) {
            if (newHeight > 28) {
                box.style.borderRadius = '16px';
                box.style.height = 'auto';
                box.style.maxHeight = '128px';
            } else {
                box.style.borderRadius = '22px';
                box.style.height = '42px';
                box.style.maxHeight = '46px';
            }
        }
        updateComposerState();
    });

    questionTextarea?.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
            event.preventDefault();
            const hasText = (questionTextarea.value.trim().length > 0) || Boolean(widgetPendingImage);
            if (hasText && !isWaitingAnswer) {
                submitQuestion();
            }
        }
    });

    form?.addEventListener('submit', (event) => {
        event.preventDefault();
        submitQuestion();
    });

    sendBtn?.addEventListener('click', (event) => {
        if (isWaitingAnswer) {
            event.preventDefault();
            if (activeCancelId) {
                const { token, header } = getCsrf();
                void fetch('/api/assistant/requests/' + encodeURIComponent(activeCancelId) + '/cancel', {
                    method: 'POST', credentials: 'same-origin', cache: 'no-store',
                    headers: token ? { [header]: token } : {}
                }).catch(() => {});
            }
            activeChatController?.abort('user-stop');
        } else if (sendBtn.classList.contains('mode-voice')) {
            event.preventDefault();
            voiceMode?.open?.();
        }
    });

    // Gợi ý câu hỏi nhanh
    suggestionsContainer?.addEventListener('click', (event) => {
        const btn = event.target.closest('[data-suggestion]');
        if (!btn) return;
        const suggestionText = btn.dataset.suggestion;
        if (suggestionText) {
            questionTextarea.value = suggestionText;
            questionTextarea.style.height = 'auto';
            questionTextarea.style.height = Math.min(questionTextarea.scrollHeight, 120) + 'px';
            updateComposerState();
            submitQuestion();
        }
    });

    async function submitQuestion() {
        const question = questionTextarea.value.trim();
        const imageFile = widgetPendingImage;
        const imagePreviewUrl = widgetPendingImageUrl;
        if ((!question && !imageFile) || isWaitingAnswer) return;

        lastQuestion = question;
        lastClientMsgId = 'msg-' + Date.now() + '-' + Math.random().toString(36).slice(2, 7);
        activeCancelId = lastClientMsgId;

        isWaitingAnswer = true;
        form.setAttribute('aria-busy', 'true');
        setStatus('');

        // Ẩn hero view và suggestions khi đã bắt đầu chat
        if (heroView) heroView.hidden = true;
        if (suggestionsContainer) suggestionsContainer.hidden = true;

        // Thêm câu hỏi của user
        appendUserMessage(question || 'Đọc câu hỏi trong ảnh này và giải đáp giúp tôi.', imagePreviewUrl);
        messageCount++;
        if (imageFile) clearWidgetPendingImage(false);

        // Dọn input
        questionTextarea.value = '';
        questionTextarea.style.height = '22px';
        const box = questionTextarea.closest('.chatgpt-capsule-box');
        if (box) {
            box.style.borderRadius = '22px';
            box.style.height = '42px';
            box.style.maxHeight = '46px';
        }
        updateComposerState();

        // Hiển thị trạng thái typing
        const typingEl = appendTypingIndicator();
        smartScrollToBottom();

        try {
            const storedSessionId = safeSessionGet('edurepo_widget_session_id') || null;
            let answerData;
            if (imageFile) {
                const formData = new FormData();
                formData.append('image', imageFile, imageFile.name || 'screenshot.png');
                if (question) formData.append('question', question);
                if (storedSessionId) formData.append('sessionId', storedSessionId);
                formData.append('clientMessageId', lastClientMsgId);

                const headers = { Accept: 'application/json' };
                const { token, header } = getCsrf();
                if (token && header) headers[header] = token;
                const controller = new AbortController();
                activeChatController = controller;
                const response = await fetch('/api/assistant/chat/image', {
                    method: 'POST',
                    headers,
                    credentials: 'same-origin',
                    cache: 'no-store',
                    signal: controller.signal,
                    body: formData
                });
                activeChatController = null;
                if (response.status === 401 || (response.redirected && response.url.includes('/login'))) {
                    const authErr = new Error('Bạn cần đăng nhập để sử dụng tính năng này.');
                    authErr.isAuth = true;
                    throw authErr;
                }
                answerData = await readAssistantResponse(response);
            } else {
                answerData = await requestWithFreshSession(
                    sessionId => api('/api/assistant/chat', 'POST',
                        { question, clientMessageId: lastClientMsgId, sessionId }, 155000, true),
                    storedSessionId,
                    () => safeSessionRemove('edurepo_widget_session_id')
                );
            }

            typingEl.remove();

            if (answerData && answerData.sessionId) {
                safeSessionSet('edurepo_widget_session_id', answerData.sessionId);
            }

            if (answerData && answerData.answer) {
                const answerWrapper = appendAssistantMessage(answerData.answer, answerData.sources || [], answerData.documents || [],
                    answerData.message || '', answerData.scope || 'GLOBAL', answerData.inventory || null,
                    null, null, answerData.status || 'COMPLETED', question);
                if (answerData.sessionId && lastClientMsgId) {
                    void attachPersistedWidgetActions(answerWrapper, answerData.sessionId, lastClientMsgId);
                }
                if (answerData.status !== 'ERROR') {
                    document.dispatchEvent(new CustomEvent('edurepo:voice-answer', {
                        detail: { scope: 'widget', text: answerData.answer, messageId: answerData.id || lastClientMsgId }
                    }));
                } else {
                    document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                        detail: { scope: 'widget', code: answerData.code || 'AI_ERROR', message: answerData.answer || 'Không xử lý được yêu cầu.' }
                    }));
                }
                setStatus(answerData.status === 'ERROR' ? answerData.answer : '', answerData.status === 'ERROR' ? 'error' : 'normal');
                if (answerData.status === 'ERROR' && !questionTextarea.value.trim()) questionTextarea.value = question;
                messageCount++;
                retryCount = 0;
            } else {
                if (!questionTextarea.value.trim()) questionTextarea.value = question;
                setStatus('Không nhận được phản hồi. Hãy thử lại.', 'error');
                document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                    detail: { scope: 'widget', code: 'EMPTY_RESPONSE', message: 'Không nhận được phản hồi từ EduRepo AI. Hãy thử lại.' }
                }));
            }
        } catch (error) {
            typingEl.remove();
            if (error.isCancelled) {
                setStatus('Đã dừng phản hồi. Bạn có thể hỏi lại.', 'normal');
                document.dispatchEvent(new CustomEvent('edurepo:voice-cancelled', { detail: { scope: 'widget' } }));
                return;
            }
            setStatus('', 'normal');
            if (!questionTextarea.value.trim()) questionTextarea.value = question;
            const canRetry = retryCount < 1;
            const voiceErrMsg = error.isAuth
                ? 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.'
                : (error.isTimeout || error.status === 504)
                    ? 'Hệ thống xử lý quá lâu. Vui lòng thử lại sau.'
                    : error.status === 429
                        ? 'Hệ thống AI đang tạm thời đạt giới hạn yêu cầu. Vui lòng đợi giây lát rồi thử lại.'
                        : (error instanceof TypeError ? 'Mất kết nối. Hãy kiểm tra mạng rồi thử lại.' : (error.message || 'Không nhận được phản hồi.'));
            document.dispatchEvent(new CustomEvent('edurepo:voice-error', {
                detail: {
                    scope: 'widget',
                    code: error.isAuth ? 'HTTP_401' : ((error.isTimeout || error.status === 504) ? 'TIMEOUT' : (error.status === 429 ? 'RATE_LIMIT' : 'AI_ERROR')),
                    isAuth: Boolean(error.isAuth),
                    isOffline: error instanceof TypeError && navigator.onLine === false,
                    message: voiceErrMsg
                }
            }));
            if (error.isAuth) {
                appendErrorCard('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.', () => { window.location.href = '/login'; });
            } else if (error.isTimeout || error.status === 504) {
                appendErrorCard('Hệ thống xử lý quá lâu. Vui lòng thử lại sau.', canRetry ? () => retryLastQuestion() : null);
            } else if (error.status === 429) {
                appendErrorCard('Hệ thống AI đang tạm thời đạt giới hạn yêu cầu (429). Vui lòng đợi giây lát rồi thử lại.', canRetry ? () => retryLastQuestion() : null);
            } else {
                appendErrorCard(error instanceof TypeError ? 'Mất kết nối. Hãy kiểm tra mạng rồi thử lại.' : error.message, canRetry ? () => retryLastQuestion() : null);
            }
        } finally {
            if (activeCancelId === lastClientMsgId) activeCancelId = null;
            isWaitingAnswer = false;
            form.removeAttribute('aria-busy');
            updateComposerState();
        }
    }

    function retryLastQuestion() {
        if (!lastQuestion || retryCount >= 1) return;
        retryCount++;
        questionTextarea.value = lastQuestion;
        updateComposerState();
        submitQuestion();
    }

    // ----------------------------------------------------------------------
    // 7. Render Tin Nhắn & Nguồn Tham Khảo (Safe Markdown & A11y)
    // ----------------------------------------------------------------------
    function appendUserMessage(text, imageUrl = null) {
        const bubble = document.createElement('div');
        bubble.className = 'assistant-msg-user';
        if (imageUrl) {
            const img = document.createElement('img');
            img.className = 'widget-user-image-preview';
            img.src = imageUrl;
            img.alt = 'Ảnh câu hỏi đã dán';
            bubble.append(img);
        }
        const p = document.createElement('span');
        p.textContent = text;
        bubble.append(p);
        const follow = isNearBottom();
        messagesContainer.append(bubble);
        smartScrollToBottom(follow);
    }

    function appendAssistantMessage(markdownText, sources = [], documents = [], resultMessage = '',
            scope = 'GLOBAL', inventory = null, messageId = null, feedback = null,
            status = 'COMPLETED', question = '') {
        const text = String(markdownText || '');
        const msgWrapper = document.createElement('div');
        msgWrapper.className = 'assistant-msg-bot';

        // Header nhỏ của bot
        const header = document.createElement('div');
        header.className = 'assistant-msg-bot-header';

        const avatar = document.createElement('span');
        avatar.className = 'assistant-msg-bot-avatar';
        avatar.innerHTML = '<svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg>';

        const name = document.createElement('span');
        name.textContent = 'EduRepo AI';

        header.append(avatar, name);
        msgWrapper.append(header);

        // Nội dung parse bằng renderMarkdown an toàn
        const content = document.createElement('div');
        content.className = 'assistant-msg-bot-content assistant-response';
        if (!renderDocumentCards(document, content, documents, resultMessage)) {
            const sourceByNum = new Map((sources || []).map(s => [Number(s.number), s]));
            const openWidgetSource = num => {
                const s = sourceByNum.get(Number(num));
                if (!s?.url || !s.url.startsWith('/') || s.url.startsWith('//')) return;
                const viewerUrl = s.url.replace(/\/file(?:#page=\d+)?$/, '/viewer')
                    + (s.chunkId ? '#chunk-' + encodeURIComponent(s.chunkId) : (s.page != null ? '#page=' + s.page : ''));
                window.open(viewerUrl, '_blank', 'noopener');
            };
            const isResearchAnswer = markdownText.includes('### Nguồn Internet')
                || markdownText.includes('### Khóa học đề xuất')
                || markdownText.includes('### Nguồn tham khảo')
                || /(?:^|\n)- \[[^\]\n]{1,180}\]\((?:https?:\/\/|\/(?:view|repository)\/)[^\s)]+\) \|/.test(markdownText);
            const displayMarkdown = markdownText
                .replace(/^\s*#{1,6}\s*(?:Tìm\s+kiếm\s+(?:trong|trên)\s+Internet|Nguồn(?:\s+từ)?\s+Internet|Nguồn\s+web)\s*:?\s*\r?\n+/gim, '');
            renderMarkdown(
                document,
                content,
                displayMarkdown,
                new Set((sources || []).map(source => source.number)),
                openWidgetSource
            );
            if (isResearchAnswer) {
                content.classList.add('assistant-widget-research');
                const lastCardByBlock = new WeakMap();
                content.querySelectorAll('li > a').forEach(link => {
                    const item = link.parentElement;
                    if (!item || item.children.length !== 1 || item.querySelectorAll('a').length !== 1) return;
                    const sourceTitle = link.textContent.trim();
                    const details = item.textContent.slice(link.textContent.length).trim().replace(/^\|\s*/, '');
                    const sourceFields = details.split(/\s*\|\s*/);
                    let url;
                    try { url = new URL(link.href, window.location.origin); } catch { return; }
                    if (url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname)
                            && url.port === '8080' && /^\/(?:view|repository)\/[1-9]\d*$/.test(url.pathname)) {
                        link.href = url.pathname;
                        url = new URL(link.href, window.location.origin);
                    }
                    if (url.origin !== window.location.origin && url.protocol !== 'https:') return;
                    const preview = document.createElement('span');
                    preview.className = 'assistant-widget-research-preview';
                    if (/^\/repository\/[1-9]\d*$/.test(url.pathname) || /^\/view\/[1-9]\d*$/.test(url.pathname)) {
                        const id = url.pathname.match(/\d+$/)[0];
                        const cover = document.createElement('img');
                        cover.src = `/repository/${id}/cover`;
                        cover.alt = '';
                        cover.loading = 'lazy';
                        preview.append(cover);
                    } else if (url.protocol === 'https:') {
                        const icon = document.createElement('img');
                        let sourceImage = null;
                        if ((sourceFields.length === 5 || sourceFields.length === 9) && sourceFields[3]) {
                            try {
                                const candidate = new URL(sourceFields[3]);
                                if (candidate.protocol === 'https:' && candidate.hostname === url.hostname
                                        && !candidate.search && !candidate.hash) sourceImage = candidate.href;
                            } catch (_) { /* Invalid source images use the site's favicon. */ }
                        }
                        const highResIconUrl = `https://www.google.com/s2/favicons?domain=${encodeURIComponent(url.hostname)}&sz=128`;
                        const originFaviconUrl = url.origin + '/favicon.ico';
                        icon.src = sourceImage || highResIconUrl;
                        if (sourceImage) preview.classList.add('has-resource-image');
                        icon.alt = '';
                        icon.loading = 'lazy';
                        icon.referrerPolicy = 'no-referrer';
                        icon.dataset.originFavicon = originFaviconUrl;
                        preview.append(icon);
                    } else return;
                    if (preview.querySelector('img')) {
                        const fallback = document.createElement('span');
                        fallback.className = 'assistant-widget-research-fallback';
                        fallback.textContent = /^\/(?:view|repository)\//.test(url.pathname)
                            ? 'EduRepo' : url.hostname.replace(/^www\./, '').slice(0, 2).toUpperCase();
                        preview.querySelector('img').addEventListener('error', event => {
                            const img = event.currentTarget;
                            if (!img.dataset.fallbackTried && img.dataset.originFavicon && img.src !== img.dataset.originFavicon) {
                                img.dataset.fallbackTried = '1';
                                preview.classList.remove('has-resource-image');
                                img.src = img.dataset.originFavicon;
                            } else {
                                img.hidden = true;
                                fallback.hidden = false;
                            }
                        });
                        fallback.hidden = true;
                        preview.append(fallback);
                    }
                    const isInternalDoc = /^\/(?:view|repository)\//.test(url.pathname);
                    link.classList.add('assistant-widget-research-link');
                    link.dataset.resourceType = isInternalDoc
                        ? 'INTERNAL_DOCUMENT'
                        : ((sourceFields.length === 5 || sourceFields.length === 9) && sourceFields[4] ? sourceFields[4] : 'WEBSITE');
                    const infoCol = document.createElement('span');
                    infoCol.className = 'assistant-widget-research-info';
                    const type = document.createElement('span');
                    type.className = 'assistant-widget-resource-type';
                    type.textContent = ({ INTERNAL_DOCUMENT: 'Học liệu EduRepo', BOOK: 'Sách · Internet', COURSE: 'Khóa học · Internet',
                        VIDEO: 'Video · Internet', ARTICLE: 'Bài viết · Internet', DOCUMENTATION: 'Tài liệu chính thức · Internet', WEBSITE: 'Internet' })
                        [link.dataset.resourceType] || 'Internet';
                    const titleEl = document.createElement('strong');
                    titleEl.className = 'assistant-widget-resource-title';
                    titleEl.textContent = sourceTitle;
                    const subParts = [];
                    if (sourceFields[1]) subParts.push(sourceFields[1]);
                    if (sourceFields.length === 9 && sourceFields[6]) subParts.push(sourceFields[6]);
                    if (sourceFields[2]) subParts.push(sourceFields[2]);
                    if (!isInternalDoc && !subParts.some(p => p.toLowerCase().includes(url.hostname.replace(/^www\./, '').toLowerCase()))) {
                        subParts.push(url.hostname.replace(/^www\./, ''));
                    }
                    infoCol.append(type, titleEl);
                    if (subParts.length) {
                        const subEl = document.createElement('span');
                        subEl.className = 'assistant-widget-resource-subtitle';
                        subEl.textContent = subParts.join(' · ');
                        infoCol.append(subEl);
                    }
                    const description = document.createElement('small');
                    description.className = 'assistant-widget-resource-desc';
                    description.textContent = sourceFields[0] || 'Mở nguồn để xem nội dung chi tiết.';
                    infoCol.append(description);
                    const action = document.createElement('span');
                    action.className = 'assistant-widget-resource-action';
                    action.textContent = isInternalDoc ? 'Xem tài liệu ↗'
                        : link.dataset.resourceType === 'BOOK' ? 'Xem sách ↗'
                        : link.dataset.resourceType === 'COURSE' ? 'Truy cập khóa học ↗'
                        : link.dataset.resourceType === 'DOCUMENTATION' ? 'Đọc tài liệu ↗' : 'Xem nguồn ↗';
                    infoCol.append(action);
                    link.replaceChildren(preview, infoCol);
                    item.replaceChildren(link);
                    const citation = [...content.querySelectorAll('a[data-research-source-id]')]
                        .find(sourceLink => sourceLink.href === link.href);
                    if (citation) {
                        citation.classList.add('assistant-resource-citation');
                        citation.title = `${sourceTitle} · ${url.hostname}`;
                        const inlineCard = document.createElement('div');
                        inlineCard.className = 'assistant-widget-resource-card';
                        inlineCard.append(link);
                        item.remove();
                        if (!insertResourceCard(citation, inlineCard, lastCardByBlock)) {
                            content.append(inlineCard);
                        }
                    }
                });
                content.querySelectorAll('h3, h4').forEach(heading => {
                    if (heading.textContent.trim() === 'Nguồn tham khảo') heading.remove();
                });
                content.querySelectorAll('ul, ol').forEach(list => {
                    if (!list.children.length) list.remove();
                });
            }
            content.querySelectorAll('.assistant-citation').forEach(btn => {
                const num = Number(btn.getAttribute('data-source-number') || btn.textContent.replace(/[^\d]/g, ''));
                const s = sourceByNum.get(num);
                if (s) {
                    const headerText = [s.documentTitle, s.page != null ? 'Trang ' + s.page : s.section].filter(Boolean).join(' · ');
                    btn.title = [headerText, s.quote].filter(Boolean).join('\n\n');
                }
            });
        }
        msgWrapper.append(content);

        if (typeof text === 'string' && text.trim()) {
            const confirmSpec = extractAgentConfirmationActions(text);
            if (confirmSpec) {
                const confirmBar = renderAgentConfirmationBar(document, confirmSpec, (promptText) => {
                    if (!questionTextarea || isWaitingAnswer) return;
                    questionTextarea.value = promptText;
                    questionTextarea.dispatchEvent(new Event('input', { bubbles: true }));
                    submitQuestion();
                });
                if (confirmBar) msgWrapper.append(confirmBar);
            }
        }

        content.querySelectorAll(':scope > p').forEach(p => {
            if (/^\s*Phạm vi\s*:/i.test(p.textContent)) p.remove();
        });

        if (inventory && inventory.hasNext && inventory.nextPageQuery) {
            appendWidgetInventoryLoadMore(msgWrapper, content, inventory);
        }

        if (scope === 'DOCUMENT' || scope === 'PRIVATE_FILE') {
            const scopeBadge = document.createElement('p');
            scopeBadge.className = 'assistant-scope-badge';
            scopeBadge.textContent = scope === 'DOCUMENT' ? 'Nguồn: tài liệu đang mở' : 'Nguồn: file riêng';
            msgWrapper.append(scopeBadge);
        }

        // Hiển thị nguồn trích dẫn nếu có
        if (sources && sources.length > 0) {
            const accordion = renderSourcesAccordion(sources);
            msgWrapper.append(accordion);
        }

        // Lazy render Mermaid nếu có khối code language-mermaid
        if (typeof renderMermaidDiagrams === 'function') {
            renderMermaidDiagrams(content).catch(() => {});
        }

        // Thanh công cụ gọn cho câu trả lời widget (Sao chép, Đọc)
        if (text && String(text).trim()) {
            const bar = document.createElement('div');
            bar.className = 'assistant-widget-msg-actions';

            const copyBtn = document.createElement('button');
            copyBtn.type = 'button';
            copyBtn.className = 'assistant-widget-action-btn';
            copyBtn.textContent = 'Sao chép';
            copyBtn.title = 'Sao chép nội dung câu trả lời';
            copyBtn.addEventListener('click', async () => {
                try {
                    const plain = typeof stripMarkdownToPlainText === 'function' ? stripMarkdownToPlainText(text) : text;
                    await navigator.clipboard.writeText(plain);
                    Toast.success('Đã sao chép câu trả lời.');
                    copyBtn.textContent = 'Đã chép';
                    setTimeout(() => { copyBtn.textContent = 'Sao chép'; }, 1600);
                } catch {}
            });
            bar.append(copyBtn);
            if (messageId) appendWidgetFeedbackAndVersions(bar, messageId, feedback);

            if (typeof window !== 'undefined' && 'speechSynthesis' in window) {
                const speakBtn = document.createElement('button');
                speakBtn.type = 'button';
                speakBtn.className = 'assistant-widget-action-btn';
                speakBtn.textContent = 'Đọc';
                speakBtn.title = 'Đọc câu trả lời bằng giọng nói';
                speakBtn.addEventListener('click', () => {
                    if (speakBtn.dataset.speaking === '1') {
                        window.speechSynthesis.cancel();
                        speakBtn.dataset.speaking = '0';
                        speakBtn.textContent = 'Đọc';
                        return;
                    }
                    window.speechSynthesis.cancel();
                    const plain = typeof stripMarkdownToPlainText === 'function' ? stripMarkdownToPlainText(text) : text;
                    const u = new SpeechSynthesisUtterance(plain.slice(0, 3000));
                    u.lang = 'vi-VN';
                    u.onend = u.onerror = () => { speakBtn.dataset.speaking = '0'; speakBtn.textContent = 'Đọc'; };
                    speakBtn.dataset.speaking = '1';
                    speakBtn.textContent = 'Dừng đọc';
                    window.speechSynthesis.speak(u);
                });
                bar.append(speakBtn);
            }
            msgWrapper.append(bar);

            if (typeof buildFollowUpSuggestions === 'function' && question && status !== 'ERROR' && status !== 'FAILED') {
                const followUps = buildFollowUpSuggestions({
                    question,
                    answer: text,
                    sources,
                    scope: scope || 'GLOBAL',
                    status
                }).slice(0, 3);
                if (followUps.length) {
                    const fWrap = document.createElement('div');
                    fWrap.className = 'assistant-widget-followups';
                    fWrap.setAttribute('aria-label', 'Gợi ý câu hỏi tiếp theo');
                    const heading = document.createElement('div');
                    heading.className = 'assistant-widget-followup-heading';
                    heading.textContent = 'Câu hỏi tiếp theo';
                    fWrap.append(heading);
                    followUps.forEach(sugg => {
                        const chip = document.createElement('button');
                        chip.type = 'button';
                        chip.className = 'assistant-widget-followup-chip';
                        chip.textContent = sugg;
                        chip.addEventListener('click', () => {
                            if (!questionTextarea || isWaitingAnswer) return;
                            questionTextarea.value = sugg;
                            questionTextarea.dispatchEvent(new Event('input', { bubbles: true }));
                            submitQuestion();
                        });
                        fWrap.append(chip);
                    });
                    msgWrapper.append(fWrap);
                }
            }
        }

        const follow = isNearBottom();
        messagesContainer.append(msgWrapper);
        smartScrollToBottom(follow);
        return msgWrapper;
    }

    async function reloadWidgetMessages() {
        if (typeof closeActiveRichModal === 'function') closeActiveRichModal();
        if (typeof disposeAllAssistantCharts === 'function') disposeAllAssistantCharts(messagesContainer);
        if (typeof disposeAllAssistantDiagrams === 'function') disposeAllAssistantDiagrams(messagesContainer);
        if (typeof disposeAllAssistantEditors === 'function') disposeAllAssistantEditors();
        messagesContainer.replaceChildren();
        messageCount = 0;
        restoredWidgetSession = false;
        await restoreWidgetSessionIfNeeded();
        smartScrollToBottom();
    }

    async function attachPersistedWidgetActions(wrapper, sessionId, clientMessageId) {
        try {
            const page = await api(`/api/assistant/sessions/${encodeURIComponent(sessionId)}/messages`, 'GET', null, 15000);
            const messages = Array.isArray(page) ? page : (Array.isArray(page?.items) ? page.items : []);
            const promptIndex = messages.findIndex(message => message.role === 'USER' && message.clientMessageId === clientMessageId);
            if (promptIndex < 0) return;
            const answer = messages.slice(promptIndex + 1).find(message => message.role === 'ASSISTANT');
            const bar = wrapper.querySelector('.assistant-widget-msg-actions');
            if (answer?.id && bar?.isConnected) appendWidgetFeedbackAndVersions(bar, answer.id, answer.feedback);
        } catch (_) { /* A saved answer remains readable if history is temporarily unavailable. */ }
    }

    function appendWidgetFeedbackAndVersions(bar, messageId, feedback) {
        if (bar.dataset.persistedActions) return;
        bar.dataset.persistedActions = messageId;
        const sessionId = safeSessionGet('edurepo_widget_session_id');
        if (!sessionId) return;

        for (const [rating, label] of [['HELPFUL', 'Hữu ích'], ['UNHELPFUL', 'Chưa hữu ích']]) {
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'assistant-widget-action-btn';
            button.textContent = label;
            button.title = label + ' câu trả lời';
            button.setAttribute('aria-label', button.title);
            button.setAttribute('aria-pressed', String(feedback === rating));
            button.disabled = Boolean(feedback);
            button.addEventListener('click', async () => {
                button.disabled = true;
                try {
                    await api('/api/assistant/messages/' + encodeURIComponent(messageId) + '/feedback', 'POST', { rating });
                    bar.querySelectorAll('[data-feedback-rating]').forEach(item => {
                        item.disabled = true;
                        item.setAttribute('aria-pressed', String(item.dataset.feedbackRating === rating));
                    });
                    Toast.success('Đã ghi nhận đánh giá.');
                } catch (error) {
                    button.disabled = false;
                    setStatus(error.message || 'Không lưu được đánh giá.', 'error');
                }
            });
            button.dataset.feedbackRating = rating;
            bar.append(button);
        }
    }

    function appendWidgetInventoryLoadMore(msgWrapper, contentEl, inventory) {
        msgWrapper.querySelector('.assistant-inventory-pagination')?.remove();
        if (!inventory || !inventory.hasNext || !inventory.nextPageQuery) return;
        const bar = document.createElement('div');
        bar.className = 'assistant-inventory-pagination';
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'assistant-inventory-more-btn';
        btn.textContent = 'Xem thêm';
        btn.addEventListener('click', async () => {
            if (btn.disabled) return;
            btn.disabled = true;
            btn.textContent = 'Đang tải...';
            try {
                const nextQuery = inventory.nextPageQuery;
                const endpoint = nextQuery.scope === 'MY_DOCUMENTS'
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
                    sessionId: safeSessionGet('edurepo_widget_session_id') || null
                };
                const nextData = await api(endpoint, 'POST', payload, 30000);
                if (nextData && nextData.answer) {
                    const nextBlock = document.createElement('div');
                    nextBlock.className = 'assistant-inventory-page-block';
                    renderMarkdown(document, nextBlock, nextData.answer, new Set());
                    contentEl.append(nextBlock);
                }
                if (nextData && nextData.hasNext && nextData.nextPageQuery) {
                    appendWidgetInventoryLoadMore(msgWrapper, contentEl, nextData);
                } else {
                    bar.remove();
                }
                smartScrollToBottom();
            } catch (error) {
                btn.disabled = false;
                btn.textContent = 'Thử tải thêm lại';
                setStatus(error.message || 'Không thể tải thêm kết quả.', 'error');
            }
        });
        bar.append(btn);
        msgWrapper.append(bar);
    }

    function renderSourcesAccordion(sources) {
        const details = document.createElement('details');
        details.className = 'assistant-sources-accordion';

        const summary = document.createElement('summary');
        summary.textContent = 'Nguồn tham khảo (' + sources.length + ')';
        details.append(summary);

        for (const s of sources) {
            const item = document.createElement('div');
            item.className = 'assistant-source-item';

            const safeRelativeUrl = s.url && s.url.startsWith('/') && !s.url.startsWith('//');
            const loc = document.createElement(safeRelativeUrl ? 'a' : 'div');
            loc.style.fontWeight = '600';
            loc.textContent = (s.documentTitle || 'Tài liệu') + (s.section ? ' · ' + s.section : '');
            if (loc.tagName === 'A') {
                const isSourceFile = /\/api\/assistant\/messages\/[^/]+\/sources\/\d+\/file(?:#page=\d+)?$/.test(s.url);
                loc.href = isSourceFile
                    ? s.url.replace(/\/file(?:#page=\d+)?$/, '/viewer')
                        + (s.chunkId ? '#chunk-' + encodeURIComponent(s.chunkId) : (s.page != null ? '#page=' + s.page : ''))
                    : s.url;
                loc.target = '_blank';
                loc.rel = 'noopener';
            }
            item.append(loc);

            if (s.quote) {
                const quote = document.createElement('div');
                quote.className = 'assistant-source-quote';
                quote.textContent = '“' + s.quote + '”';
                item.append(quote);
            }

            details.append(item);
        }

        return details;
    }

    function appendTypingIndicator() {
        const wrapper = document.createElement('div');
        wrapper.className = 'assistant-msg-bot assistant-msg-typing';

        const dots = document.createElement('div');
        dots.className = 'assistant-typing-dots';
        dots.append(
            document.createElement('span'),
            document.createElement('span'),
            document.createElement('span')
        );
        dots.children[0].className = 'assistant-typing-dot';
        dots.children[1].className = 'assistant-typing-dot';
        dots.children[2].className = 'assistant-typing-dot';

        wrapper.append(dots);
        messagesContainer.append(wrapper);
        return wrapper;
    }

    function appendErrorCard(message, retryCallback) {
        const card = document.createElement('div');
        card.className = 'assistant-auth-card assistant-error-card';

        const p = document.createElement('p');
        p.textContent = message;
        card.append(p);

        if (retryCallback) {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'assistant-btn-primary assistant-error-retry-btn';
            btn.textContent = 'Thử lại';
            btn.addEventListener('click', () => {
                card.remove();
                retryCallback();
            });
            card.append(btn);
        }

        messagesContainer.append(card);
    }

    // ----------------------------------------------------------------------
    // 8. Cuộn Thông Minh & Floating Scroll Button
    // ----------------------------------------------------------------------
    function isNearBottom() {
        if (!bodyContainer) return true;
        const threshold = 100;
        return bodyContainer.scrollHeight - bodyContainer.scrollTop - bodyContainer.clientHeight <= threshold;
    }

    function smartScrollToBottom(follow = isNearBottom()) {
        if (!bodyContainer) return;
        if (follow) {
            bodyContainer.scrollTo({
                top: bodyContainer.scrollHeight,
                behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
            });
            if (scrollBottomBtn) scrollBottomBtn.hidden = true;
        } else {
            if (scrollBottomBtn) scrollBottomBtn.hidden = false;
        }
    }

    bodyContainer?.addEventListener('scroll', () => {
        if (isNearBottom()) {
            if (scrollBottomBtn) scrollBottomBtn.hidden = true;
        }
    });

    scrollBottomBtn?.addEventListener('click', () => {
        bodyContainer?.scrollTo({
            top: bodyContainer.scrollHeight,
            behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
        });
        scrollBottomBtn.hidden = true;
    });

})();
