// ==========================================================================
// EduRepo Assistant Chatbot Widget (Authentic ChatGPT Web Experience)
// Giao diện Chat thuần túy, kết nối trực tiếp AI Global Chat
// ==========================================================================
import { renderDocumentCards, renderMarkdown } from './assistant-markdown.js';

(() => {
    // ----------------------------------------------------------------------
    // 1. DOM References
    // ----------------------------------------------------------------------
    const triggerBtn = document.querySelector('[data-assistant-trigger]');
    const panel = document.querySelector('[data-assistant-popover]');
    if (!triggerBtn || !panel) return;

    const closeBtn = panel.querySelector('[data-assistant-close]');
    const statusBanner = panel.querySelector('[data-assistant-widget-status]');
    const heroView = panel.querySelector('[data-assistant-hero-view]');
    const messagesContainer = panel.querySelector('[data-assistant-widget-messages]');
    const scrollBottomBtn = panel.querySelector('[data-assistant-scroll-bottom]');
    const suggestionsContainer = panel.querySelector('[data-assistant-suggestions]');
    const form = panel.querySelector('[data-assistant-widget-form]');
    const questionTextarea = panel.querySelector('#assistant-widget-question');
    const sendBtn = panel.querySelector('[data-assistant-send-btn]');
    const bodyContainer = panel.querySelector('.chatgpt-popover-body');

    // ----------------------------------------------------------------------
    // 2. State
    // ----------------------------------------------------------------------
    let isWaitingAnswer = false;
    let lastQuestion = '';
    let lastClientMsgId = '';
    let messageCount = 0;
    let retryCount = 0;
    let restoredWidgetSession = false;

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

    async function api(path, method = 'GET', body = null, timeoutMs = 45000) {
        const headers = { Accept: 'application/json' };
        const { token, header } = getCsrf();

        if (method !== 'GET') {
            if (token && header) headers[header] = token;
            headers['Content-Type'] = 'application/json';
        }

        const controller = new AbortController();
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

            const contentType = response.headers.get('Content-Type') || '';
            if (!contentType.includes('application/json')) {
                if (!response.ok) {
                    throw new Error('Máy chủ phản hồi không hợp lệ (' + response.status + ').');
                }
                return null;
            }

            const result = await response.json();
            if (!response.ok) {
                const message = result.detail || result.message || 'Không thể xử lý yêu cầu.';
                const err = new Error(message);
                err.code = result.code;
                err.status = response.status;
                throw err;
            }

            return result;
        } catch (error) {
            clearTimeout(timeoutId);
            if (error.name === 'AbortError') {
                const timeoutErr = new Error('Phản hồi đang mất nhiều thời gian. Bạn có thể thử lại sau.');
                timeoutErr.isTimeout = true;
                throw timeoutErr;
            }
            throw error;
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

    // ----------------------------------------------------------------------
    // 5. Open & Close Popover
    // ----------------------------------------------------------------------
    async function restoreWidgetSessionIfNeeded() {
        if (restoredWidgetSession || messageCount > 0) return;
        restoredWidgetSession = true;
        const storedSessionId = sessionStorage.getItem('edurepo_widget_session_id');
        if (!storedSessionId) return;
        try {
            const page = await api(`/api/assistant/sessions/${encodeURIComponent(storedSessionId)}/messages`, 'GET', null, 15000);
            const messages = Array.isArray(page) ? page : (Array.isArray(page?.items) ? page.items : []);
            if (messages.length === 0) return;
            if (heroView) heroView.hidden = true;
            if (suggestionsContainer) suggestionsContainer.hidden = true;
            for (const msg of messages) {
                if (msg.role === 'USER') {
                    appendUserMessage(msg.content || '');
                } else {
                    appendAssistantMessage(msg.content || '', msg.sources || []);
                }
                messageCount++;
            }
        } catch (error) {
            if (error?.status === 404 || error?.status === 403) {
                sessionStorage.removeItem('edurepo_widget_session_id');
            }
        }
    }

    function openWidget() {
        panel.hidden = false;
        triggerBtn.setAttribute('aria-expanded', 'true');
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
        panel.hidden = true;
        triggerBtn.setAttribute('aria-expanded', 'false');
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

    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && !panel.hidden) {
            event.preventDefault();
            closeWidget();
        }
    });

    // ----------------------------------------------------------------------
    // 6. Composer & Gửi Câu Hỏi
    // ----------------------------------------------------------------------
    function updateComposerState() {
        const hasText = questionTextarea && questionTextarea.value.trim().length > 0;
        if (sendBtn) {
            if (hasText) {
                sendBtn.classList.remove('mode-voice');
                sendBtn.classList.add('mode-send');
                sendBtn.disabled = isWaitingAnswer;
                sendBtn.title = 'Gửi câu hỏi (Enter)';
            } else {
                sendBtn.classList.remove('mode-send');
                sendBtn.classList.add('mode-voice');
                sendBtn.disabled = true;
                sendBtn.title = 'Nhập câu hỏi để gửi';
            }
        }
        if (questionTextarea) {
            questionTextarea.disabled = isWaitingAnswer;
        }
    }

    questionTextarea?.addEventListener('input', () => {
        const box = questionTextarea.closest('.chatgpt-capsule-box');
        questionTextarea.style.height = 'auto';
        const newHeight = Math.min(questionTextarea.scrollHeight, 120);
        questionTextarea.style.height = (newHeight > 24 ? newHeight : 24) + 'px';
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
        updateComposerState();
    });

    questionTextarea?.addEventListener('keydown', (event) => {
        if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
            event.preventDefault();
            if (!sendBtn.disabled) {
                submitQuestion();
            }
        }
    });

    form?.addEventListener('submit', (event) => {
        event.preventDefault();
        submitQuestion();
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
        if (!question || isWaitingAnswer) return;

        lastQuestion = question;
        lastClientMsgId = 'msg-' + Date.now() + '-' + Math.random().toString(36).slice(2, 7);

        // Ẩn hero view và suggestions khi đã bắt đầu chat
        if (heroView) heroView.hidden = true;
        if (suggestionsContainer) suggestionsContainer.hidden = true;

        // Thêm câu hỏi của user
        appendUserMessage(question);
        messageCount++;

        // Dọn input
        questionTextarea.value = '';
        questionTextarea.style.height = '24px';
        const box = questionTextarea.closest('.chatgpt-capsule-box');
        if (box) {
            box.style.borderRadius = '9999px';
            box.style.height = '48px';
            box.style.maxHeight = '52px';
        }
        isWaitingAnswer = true;
        updateComposerState();

        // Hiển thị trạng thái typing
        const typingEl = appendTypingIndicator();
        smartScrollToBottom();

        try {
            const storedSessionId = sessionStorage.getItem('edurepo_widget_session_id') || null;
            const payload = { question, clientMessageId: lastClientMsgId, sessionId: storedSessionId };
            const answerData = await api('/api/assistant/chat', 'POST', payload, 50000);

            typingEl.remove();

            if (answerData && answerData.sessionId) {
                sessionStorage.setItem('edurepo_widget_session_id', answerData.sessionId);
            }

            if (answerData && answerData.answer) {
                appendAssistantMessage(answerData.answer, answerData.sources || [], answerData.documents || [],
                    answerData.message || '', answerData.scope || 'GLOBAL', answerData.inventory || null);
                setStatus(answerData.status === 'ERROR' ? answerData.answer : '', answerData.status === 'ERROR' ? 'error' : 'normal');
                messageCount++;
                retryCount = 0;
            } else {
                appendAssistantMessage('Rất tiếc, không nhận được phản hồi từ hệ thống. Hãy thử lại.');
            }
        } catch (error) {
            typingEl.remove();
            const canRetry = retryCount < 1;
            if (error.isAuth) {
                appendErrorCard('Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.', () => { window.location.href = '/login'; });
            } else if (error.isTimeout || error.status === 504) {
                appendErrorCard('Hệ thống xử lý quá lâu. Vui lòng thử lại sau.', canRetry ? () => retryLastQuestion() : null);
            } else if (error.status === 429) {
                appendErrorCard('Hệ thống AI đang tạm thời đạt giới hạn yêu cầu (429). Vui lòng đợi giây lát rồi thử lại.', canRetry ? () => retryLastQuestion() : null);
            } else {
                appendErrorCard('Đã xảy ra lỗi: ' + error.message, canRetry ? () => retryLastQuestion() : null);
            }
        } finally {
            isWaitingAnswer = false;
            updateComposerState();
            smartScrollToBottom();
            requestAnimationFrame(() => questionTextarea?.focus());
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
    function appendUserMessage(text) {
        const bubble = document.createElement('div');
        bubble.className = 'assistant-msg-user';
        bubble.textContent = text;
        messagesContainer.append(bubble);
        smartScrollToBottom();
    }

    function appendAssistantMessage(markdownText, sources = [], documents = [], resultMessage = '', scope = 'GLOBAL', inventory = null) {
        const msgWrapper = document.createElement('div');
        msgWrapper.className = 'assistant-msg-bot';

        // Header nhỏ của bot
        const header = document.createElement('div');
        header.className = 'assistant-msg-bot-header';

        const avatar = document.createElement('span');
        avatar.className = 'assistant-msg-bot-avatar';
        avatar.innerHTML = '<svg viewBox="0 0 24 24" width="12" height="12" fill="currentColor"><path d="M12 2.75l1.45 5.8L19.25 10l-5.8 1.45L12 17.25l-1.45-5.8L4.75 10l5.8-1.45L12 2.75Z"/></svg>';

        const name = document.createElement('span');
        name.textContent = 'EduPro';

        header.append(avatar, name);
        msgWrapper.append(header);

        // Nội dung parse bằng renderMarkdown an toàn
        const content = document.createElement('div');
        content.className = 'assistant-msg-bot-content';
        if (!renderDocumentCards(document, content, documents, resultMessage)) {
            const sourceByNum = new Map((sources || []).map(s => [Number(s.number), s]));
            const openWidgetSource = num => {
                const s = sourceByNum.get(Number(num));
                if (!s?.url || !s.url.startsWith('/') || s.url.startsWith('//')) return;
                const viewerUrl = s.url.replace(/\/file(?:#page=\d+)?$/, '/viewer')
                    + (s.chunkId ? '#chunk-' + encodeURIComponent(s.chunkId) : (s.page != null ? '#page=' + s.page : ''));
                window.open(viewerUrl, '_blank', 'noopener');
            };
            renderMarkdown(
                document,
                content,
                markdownText,
                new Set((sources || []).map(source => source.number)),
                openWidgetSource
            );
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

        messagesContainer.append(msgWrapper);
        smartScrollToBottom();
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
                    sessionId: sessionStorage.getItem('edurepo_widget_session_id') || null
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
        card.className = 'assistant-auth-card';
        card.style.background = '#fef2f2';
        card.style.borderColor = '#fca5a5';

        const p = document.createElement('p');
        p.style.color = '#991b1b';
        p.textContent = message;
        card.append(p);

        if (retryCallback) {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'assistant-btn-primary';
            btn.style.background = '#dc2626';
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

    function smartScrollToBottom() {
        if (!bodyContainer) return;
        if (isNearBottom()) {
            bodyContainer.scrollTo({
                top: bodyContainer.scrollHeight,
                behavior: 'smooth'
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
            behavior: 'smooth'
        });
        scrollBottomBtn.hidden = true;
    });

})();
