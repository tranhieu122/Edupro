// Trợ lý AI hỗ trợ kiểm duyệt tài liệu (REVIEWER & ADMIN) trên trang /reviews/{id}.
// Tuyệt đối không dùng innerHTML với dữ liệu AI, không tự điền điểm chính thức và không tự gửi form duyệt.

(() => {
    const panel = document.getElementById('review-ai-assist-panel');
    if (!panel) return;

    const documentId = panel.dataset.reviewAiDocId;
    const base = (panel.dataset.base || '/').replace(/\/+$/, '');
    const loadPreflightBtn = document.getElementById('review-ai-load-preflight-btn');
    const jumpBtn = document.getElementById('review-ai-jump-btn');
    const progressEl = document.getElementById('review-ai-progress');
    const preflightEl = document.getElementById('review-ai-preflight');
    const errorEl = document.getElementById('review-ai-error');
    const reportEl = document.getElementById('review-ai-report');
    const historyEl = document.getElementById('review-ai-history');

    let busy = false;
    let currentPreflight = null;
    let currentReport = null;
    let evidenceTranslationQueue = Promise.resolve();

    function getCsrf() {
        const token = document.querySelector('meta[name="csrf-token"]')?.getAttribute('content') || '';
        const header = document.querySelector('meta[name="csrf-header"]')?.getAttribute('content') || 'X-CSRF-TOKEN';
        return { token, header };
    }

    async function api(path, method = 'GET', body = null) {
        const headers = { Accept: 'application/json' };
        if (method !== 'GET') {
            const { token, header } = getCsrf();
            if (token && header) headers[header] = token;
            headers['Content-Type'] = 'application/json';
        }
        const response = await fetch(base + path, {
            method,
            headers,
            credentials: 'same-origin',
            cache: 'no-store',
            body: body === null ? undefined : JSON.stringify(body)
        });
        const contentType = response.headers.get('Content-Type') || '';
        const data = contentType.includes('application/json') ? await response.json() : null;
        if (!response.ok) {
            const err = new Error(friendlyError(response.status, data?.code, data?.detail || data?.message));
            err.status = response.status;
            err.code = data?.code;
            throw err;
        }
        return data;
    }

    function friendlyError(status, code, detail) {
        if (status === 401) return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
        if (status === 403) return detail || 'Bạn không có quyền sử dụng trợ lý AI kiểm duyệt cho tài liệu này.';
        if (code === 'PROVIDER_TIMEOUT' || code === 'PROVIDER_CONNECT_TIMEOUT' || status === 504) {
            return 'OpenAI phản hồi quá thời gian cho phép (timeout). Chưa tạo phiếu hỗ trợ.';
        }
        if (code === 'PROVIDER_QUOTA') return 'Tài khoản OpenAI đã hết hạn mức (quota). Chưa tạo phiếu hỗ trợ.';
        if (code === 'PROVIDER_AUTH') return 'OpenAI từ chối xác thực API key. Chưa tạo phiếu hỗ trợ.';
        if (code === 'REVIEW_AI_INVALID_RESPONSE' || code === 'PROVIDER_INVALID_RESPONSE') {
            return detail || 'Phản hồi JSON từ mô hình AI không đúng cấu trúc. Chưa tạo phiếu hỗ trợ.';
        }
        if (code === 'REANALYZE_RATE_LIMITED' || status === 429) {
            return detail || 'Đã vượt giới hạn lượt phân tích lại. Vui lòng thử lại sau.';
        }
        return detail || 'Không thể xử lý yêu cầu phân tích kiểm duyệt.';
    }

    function setProgress(stepKey) {
        if (!progressEl) return;
        if (!stepKey) {
            progressEl.hidden = true;
            return;
        }
        progressEl.hidden = false;
        const order = ['preflight', 'analyze', 'done'];
        const currentIdx = order.indexOf(stepKey);
        progressEl.querySelectorAll('.review-ai-step').forEach(el => {
            const idx = order.indexOf(el.dataset.step);
            el.classList.toggle('is-active', idx === currentIdx);
            el.classList.toggle('is-done', idx >= 0 && idx < currentIdx);
        });
    }

    function setError(message) {
        if (!errorEl) return;
        errorEl.textContent = message || '';
        errorEl.hidden = !message;
    }

    function renderPreflight(pf) {
        preflightEl.replaceChildren();
        preflightEl.hidden = false;

        const grid = document.createElement('dl');
        grid.className = 'review-ai-meta-grid';
        const items = [
            ['Tài liệu', `${pf.documentTitle} (#${pf.documentId})`],
            ['Trạng thái & Phiên bản', `${pf.documentStatusLabel} · v${pf.currentVersionNumber ?? 1}`],
            ['Chỉ mục kiểm duyệt riêng', `${pf.indexScope}: ${pf.preflightStatus} (${pf.indexStatus})`],
            ['Số chunk dự kiến gửi', pf.canAnalyze
                ? `${pf.plannedSampleChunkCount} / ${pf.totalChunks} chunk (~${pf.plannedSampleChars} ký tự, ước tính ~${pf.estimatedInputTokens} input tokens)`
                : `0 / ${pf.totalChunks} chunk`],
            ['Giới hạn phân tích lại', `Còn ${pf.reanalyzeRemaining}/${pf.reanalyzeLimit} lượt trong ${pf.reanalyzeWindowMinutes} phút`]
        ];
        for (const [k, v] of items) {
            const wrap = document.createElement('div');
            const dt = document.createElement('dt');
            dt.textContent = k;
            const dd = document.createElement('dd');
            dd.textContent = v;
            wrap.append(dt, dd);
            grid.append(wrap);
        }
        preflightEl.append(grid);

        if (pf.resubmissionComparisonNote) {
            const cmpNote = document.createElement('p');
            cmpNote.className = 'review-ai-info-note';
            cmpNote.textContent = pf.resubmissionComparisonNote;
            preflightEl.append(cmpNote);
        }

        const msg = document.createElement('p');
        msg.className = pf.canAnalyze ? 'review-ai-cost-note' : 'review-ai-blocked-note';
        msg.textContent = pf.canAnalyze ? `${pf.message} ${pf.costNotice || ''}`.trim() : pf.message;
        preflightEl.append(msg);

        const actions = document.createElement('div');
        actions.className = 'review-ai-action-row';

        if (pf.canAnalyze && !pf.hasReusableDraft) {
            const runBtn = document.createElement('button');
            runBtn.type = 'button';
            runBtn.className = 'button';
            runBtn.disabled = busy;
            runBtn.textContent = 'Bắt đầu phân tích bằng AI';
            runBtn.addEventListener('click', () => runAnalysis(false));
            actions.append(runBtn);
        }

        if (pf.canAnalyze && pf.hasReusableDraft) {
            const rerunBtn = document.createElement('button');
            rerunBtn.type = 'button';
            rerunBtn.className = 'button button-secondary review-ai-rerun-btn';
            rerunBtn.disabled = busy || pf.reanalyzeRemaining <= 0;
            rerunBtn.textContent = pf.reanalyzeRemaining > 0
                ? 'Phân tích lại (lượt gọi OpenAI mới)'
                : 'Đã hết lượt phân tích lại trong khung giờ này';
            rerunBtn.addEventListener('click', () => runAnalysis(true));
            actions.append(rerunBtn);
        }

        const origLink = document.createElement('a');
        origLink.className = 'button button-secondary';
        origLink.href = base + (pf.originalDocumentUrl || `/reviews/${documentId}/download`);
        origLink.textContent = 'Xem tài liệu gốc';
        actions.append(origLink);

        const formBtn = document.createElement('button');
        formBtn.type = 'button';
        formBtn.className = 'button button-secondary';
        formBtn.textContent = 'Mở form duyệt';
        formBtn.addEventListener('click', focusReviewForm);
        actions.append(formBtn);

        preflightEl.append(actions);
    }

    function renderReport(report) {
        evidenceTranslationQueue = Promise.resolve();
        currentReport = report;
        reportEl.replaceChildren();
        if (!report) {
            reportEl.hidden = true;
            return;
        }
        reportEl.hidden = false;

        // Nhãn cảnh báo bắt buộc
        const topBanner = document.createElement('div');
        topBanner.className = 'review-ai-disclaimer-banner';
        topBanner.textContent = `${report.badgeLabel || 'Nhận xét sơ bộ'} — ${report.disclaimer}`;
        reportEl.append(topBanner);

        if (report.staleVersion) {
            const stale = document.createElement('div');
            stale.className = 'review-ai-stale-banner';
            stale.textContent = report.staleVersionNotice || `Thuộc phiên bản cũ (v${report.versionNumber}).`;
            reportEl.append(stale);
        } else if (report.reusedFromCache) {
            const cached = document.createElement('p');
            cached.className = 'review-ai-cache-note';
            cached.textContent = 'Đang hiển thị phiếu AI đã lưu cho cùng phiên bản và chỉ mục (không phát sinh lượt gọi OpenAI mới).';
            reportEl.append(cached);
        }

        // Metadata hồ sơ
        const metaLine = document.createElement('p');
        metaLine.className = 'review-ai-doc-meta';
        metaLine.textContent = `Hồ sơ: ${report.documentTitle} · Tác giả: ${report.authorName} · Người nộp: ${report.submitterName} · Trạng thái: ${report.documentStatusLabel} · Phiên bản: v${report.versionNumber}`;
        reportEl.append(metaLine);

        // Tóm tắt nội dung + độ bao phủ
        const summarySec = document.createElement('section');
        summarySec.className = 'review-ai-section';
        const sH3 = document.createElement('h3');
        sH3.textContent = 'Tóm tắt nội dung sơ bộ';
        const sP = document.createElement('p');
        sP.textContent = report.contentSummary || '';
        summarySec.append(sH3, sP);

        if (report.coverage?.summary) {
            const covP = document.createElement('p');
            covP.className = 'review-ai-coverage-note';
            covP.textContent = 'Phạm vi mẫu đã đọc: ' + report.coverage.summary;
            summarySec.append(covP);
        }
        if (Array.isArray(report.uncoveredAreas) && report.uncoveredAreas.length > 0) {
            const uncovTitle = document.createElement('strong');
            uncovTitle.className = 'review-ai-sublabel';
            uncovTitle.textContent = 'Phần chưa được bao phủ trong mẫu:';
            summarySec.append(uncovTitle, createBulletList(report.uncoveredAreas));
        }
        reportEl.append(summarySec);

        // Thông báo xác minh trích dẫn / điểm nếu có
        if (Array.isArray(report.validationNotices) && report.validationNotices.length > 0) {
            const valSec = document.createElement('div');
            valSec.className = 'review-ai-validation-note';
            const vt = document.createElement('strong');
            vt.textContent = 'Kiểm định tự động đầu ra AI:';
            valSec.append(vt, createBulletList(report.validationNotices));
            reportEl.append(valSec);
        }

        // 3 thẻ Rubric
        const grid = document.createElement('div');
        grid.className = 'review-ai-rubric-grid';
        for (const c of (report.criteria || [])) {
            const card = document.createElement('article');
            card.className = 'review-ai-rubric-card' + (c.sufficientEvidence ? '' : ' is-insufficient');

            const head = document.createElement('div');
            head.className = 'review-ai-rubric-head';
            const title = document.createElement('h4');
            title.textContent = c.label || c.key;
            const badge = document.createElement('span');
            badge.className = 'review-ai-score-badge' + (c.sufficientEvidence && c.suggestedScore != null ? '' : ' is-na');
            badge.textContent = (c.sufficientEvidence && c.suggestedScore != null)
                ? `Gợi ý: ${c.suggestedScore}/5 · ${c.evidenceLevelLabel || 'Đủ căn cứ'}`
                : (c.evidenceLevelLabel || 'Chưa đủ căn cứ');
            head.append(title, badge);

            const assess = document.createElement('p');
            assess.textContent = c.assessment || '';
            const strengths = document.createElement('section');
            strengths.className = 'review-ai-rubric-section';
            if (Array.isArray(c.strengths) && c.strengths.length > 0) {
                strengths.append(createSubLabel('Điểm mạnh'), createBulletList(c.strengths));
            }
            const issues = document.createElement('section');
            issues.className = 'review-ai-rubric-section';
            if (Array.isArray(c.issuesToVerify) && c.issuesToVerify.length > 0) {
                issues.append(createSubLabel('Vấn đề cần kiểm tra'), createBulletList(c.issuesToVerify));
            }
            const evidence = document.createElement('section');
            evidence.className = 'review-ai-rubric-section';
            evidence.append(createSubLabel('Bằng chứng trích dẫn'),
                    createEvidenceLinks(c.evidence, report.documentTitle));
            card.append(head, assess, strengths, issues, evidence);
            grid.append(card);
        }
        reportEl.append(grid);

        // So sánh bản gửi lại (RESUBMITTED)
        if (report.resubmissionComparison && report.resubmissionComparison.applicable) {
            const cmp = report.resubmissionComparison;
            const cmpSec = document.createElement('section');
            cmpSec.className = 'review-ai-section review-ai-comparison';
            const cmpH3 = document.createElement('h3');
            cmpH3.textContent = cmp.previousVersionNumber
                ? `So sánh bản gửi lại với phiên bản trước (v${cmp.previousVersionNumber})`
                : 'So sánh bản gửi lại với nhận xét trước đó';
            cmpSec.append(cmpH3);

            if (Array.isArray(cmp.previousRevisionRequests) && cmp.previousRevisionRequests.length > 0) {
                cmpSec.append(createSubLabel('Yêu cầu chỉnh sửa trước đó'), createBulletList(cmp.previousRevisionRequests));
            }

            if (!cmp.available) {
                const reasonP = document.createElement('p');
                reasonP.className = 'review-ai-info-note';
                reasonP.textContent = cmp.unavailableReason || 'Không đủ dữ liệu phiên bản cũ để tự động so sánh.';
                cmpSec.append(reasonP);
            } else {
                cmpSec.append(createSubLabel('Điểm có bằng chứng đã được chỉnh sửa'));
                if (Array.isArray(cmp.addressedItems) && cmp.addressedItems.length > 0) {
                    const ul = document.createElement('ul');
                    ul.className = 'review-ai-bullets';
                    for (const item of cmp.addressedItems) {
                        const li = document.createElement('li');
                        const span = document.createElement('span');
                        span.textContent = item.summary + ' ';
                        li.append(span, createEvidenceLinks(item.evidence, report.documentTitle));
                        ul.append(li);
                    }
                    cmpSec.append(ul);
                } else {
                    const p = document.createElement('p');
                    p.textContent = 'Chưa phát hiện mục nào có bằng chứng chỉnh sửa trực tiếp trong mẫu đoạn trích.';
                    cmpSec.append(p);
                }

                if (Array.isArray(cmp.unverifiedOrMissingItems) && cmp.unverifiedOrMissingItems.length > 0) {
                    cmpSec.append(createSubLabel('Điểm chưa tìm thấy bằng chứng đã sửa trong mẫu'), createBulletList(cmp.unverifiedOrMissingItems));
                }
                if (Array.isArray(cmp.newChangesToReview) && cmp.newChangesToReview.length > 0) {
                    cmpSec.append(createSubLabel('Thay đổi mới cần Reviewer tự xem lại'), createBulletList(cmp.newChangesToReview));
                }
            }

            if (cmp.comparisonDisclaimer) {
                const disc = document.createElement('p');
                disc.className = 'review-ai-muted-note';
                disc.textContent = cmp.comparisonDisclaimer;
                cmpSec.append(disc);
            }
            reportEl.append(cmpSec);
        }

        // Danh sách câu hỏi Reviewer nên tự kiểm tra
        if (Array.isArray(report.reviewerChecklist) && report.reviewerChecklist.length > 0) {
            const chkSec = document.createElement('section');
            chkSec.className = 'review-ai-section';
            const h3 = document.createElement('h3');
            h3.textContent = 'Câu hỏi Reviewer nên tự kiểm tra trước khi quyết định';
            chkSec.append(h3, createBulletList(report.reviewerChecklist));
            reportEl.append(chkSec);
        }

        // Giới hạn + thông số token/model
        const footerSec = document.createElement('section');
        footerSec.className = 'review-ai-footer-meta';
        if (Array.isArray(report.limitations) && report.limitations.length > 0) {
            footerSec.append(createSubLabel('Giới hạn của nhận xét sơ bộ'), createBulletList(report.limitations));
        }
        if (report.usage) {
            const u = report.usage;
            const parts = [
                `Model: ${u.model || 'OpenAI'}`,
                `Ước tính input: ~${u.estimatedInputTokens ?? 0} tokens`
            ];
            if (u.actualInputTokens != null || u.actualOutputTokens != null) {
                parts.push(`Token thực tế: ${u.actualInputTokens ?? 0} in / ${u.actualOutputTokens ?? 0} out (${u.actualTotalTokens ?? 0} tổng)`);
            }
            if (u.pricingConfigured && u.estimatedCostUsd != null) {
                parts.push(`Chi phí ước tính: $${Number(u.estimatedCostUsd).toFixed(6)}`);
            }
            if (u.durationMs != null) {
                parts.push(`Thời gian: ${u.durationMs} ms`);
            }
            const usageP = document.createElement('p');
            usageP.className = 'review-ai-usage-line';
            usageP.textContent = parts.join(' · ');
            footerSec.append(usageP);
        }

        // Nút hành động an toàn (không có nút tự duyệt/từ chối/xuất bản)
        const actionRow = document.createElement('div');
        actionRow.className = 'review-ai-action-row';

        const copyBtn = document.createElement('button');
        copyBtn.type = 'button';
        copyBtn.className = 'button button-secondary';
        copyBtn.textContent = 'Chép nhận xét AI làm bản nháp vào ô góp ý';
        copyBtn.addEventListener('click', () => copyAiSummaryAsDraft(report));
        actionRow.append(copyBtn);

        const openFormBtn = document.createElement('button');
        openFormBtn.type = 'button';
        openFormBtn.className = 'button';
        openFormBtn.textContent = 'Mở form duyệt';
        openFormBtn.addEventListener('click', focusReviewForm);
        actionRow.append(openFormBtn);

        footerSec.append(actionRow);
        reportEl.append(footerSec);
    }

    function renderHistory(historyItems) {
        historyEl.replaceChildren();
        if (!Array.isArray(historyItems) || historyItems.length === 0) {
            historyEl.hidden = true;
            return;
        }
        historyEl.hidden = false;
        const heading = document.createElement('h3');
        heading.textContent = 'Lịch sử phiếu hỗ trợ AI';
        historyEl.append(heading);

        const list = document.createElement('ul');
        list.className = 'review-ai-history-list';
        for (const item of historyItems) {
            const li = document.createElement('li');
            const info = document.createElement('span');
            info.textContent = `${item.versionBadgeLabel} · ${item.requestedByName} · ${item.createdAt} (${item.model})`;
            if (item.staleVersion) info.className = 'review-ai-history-stale';

            const viewBtn = document.createElement('button');
            viewBtn.type = 'button';
            viewBtn.className = 'review-ai-history-btn';
            viewBtn.textContent = 'Xem phiếu';
            viewBtn.addEventListener('click', () => openSavedDraft(item.draftId));

            li.append(info, viewBtn);
            list.append(li);
        }
        historyEl.append(list);
    }

    function createSubLabel(text) {
        const el = document.createElement('strong');
        el.className = 'review-ai-sublabel';
        el.textContent = text;
        return el;
    }

    function createBulletList(items) {
        const ul = document.createElement('ul');
        ul.className = 'review-ai-bullets';
        for (const text of items) {
            const li = document.createElement('li');
            li.textContent = text;
            ul.append(li);
        }
        return ul;
    }

    function createEvidenceLinks(evidenceList, documentTitle) {
        const wrap = document.createElement('div');
        wrap.className = 'review-ai-evidence-list';
        if (!Array.isArray(evidenceList) || evidenceList.length === 0) {
            const empty = document.createElement('span');
            empty.className = 'review-ai-muted-note';
            empty.textContent = 'Chưa có bằng chứng trích dẫn hợp lệ.';
            wrap.append(empty);
            return wrap;
        }
        for (const [index, ev] of evidenceList.entries()) {
            const card = document.createElement('details');
            card.className = 'review-ai-evidence-card rubric-source-preview';
            const header = document.createElement('summary');
            header.className = 'citation-popover-header';
            const badge = document.createElement('span');
            badge.className = 'citation-popover-badge';
            badge.textContent = `[${index + 1}]`;
            const title = document.createElement('span');
            title.className = 'citation-popover-doc';
            title.textContent = documentTitle || 'Nguồn trích dẫn';
            title.title = title.textContent;
            const page = document.createElement('span');
            page.className = 'citation-popover-page';
            const viewerPath = ev.viewerUrl && ev.viewerUrl.startsWith('/api/reviews/ai/drafts/')
                    && ev.viewerUrl.endsWith('/viewer') ? ev.viewerUrl : null;
            const loc = ev.page != null ? `Trang ${ev.page}` : (ev.section || `Đoạn #${(ev.ordinal ?? 0) + 1}`);
            page.textContent = loc;
            header.append(badge, title, page);
            card.append(header);
            const translationBox = document.createElement('section');
            translationBox.className = 'citation-popover-translation';
            translationBox.setAttribute('aria-live', 'polite');
            const translationLabel = document.createElement('strong');
            translationLabel.textContent = 'Bản dịch tiếng Việt';
            const translated = document.createElement('span');
            translated.textContent = viewerPath && ev.quote
                ? 'Mở trích dẫn để tải bản dịch…' : 'Chưa có bản dịch cho đoạn trích này.';
            translationBox.append(translationLabel, translated);
            card.append(translationBox);
            if (viewerPath && ev.quote) {
                let translationRequested = false;
                card.addEventListener('toggle', () => {
                    if (!card.open || translationRequested) return;
                    translationRequested = true;
                    translated.textContent = 'Đang dịch đoạn trích…';
                    evidenceTranslationQueue = evidenceTranslationQueue
                        .then(() => api(viewerPath.replace(/\/viewer$/, '/translation'), 'POST'))
                        .then(result => { translated.textContent = result?.translation || 'Chưa có bản dịch cho đoạn trích này.'; })
                        .catch(error => {
                            translated.textContent = error.message || 'Chưa dịch được đoạn trích này.';
                            translationBox.dataset.error = 'true';
                        });
                });
            }
            if (viewerPath) {
                const footer = document.createElement('div');
                footer.className = 'citation-popover-footer';
                const openLink = document.createElement('a');
                openLink.className = 'citation-popover-jump';
                openLink.href = base + viewerPath;
                openLink.target = '_blank';
                openLink.rel = 'noopener';
                openLink.textContent = ev.page != null ? `Mở đến trang ${ev.page} ↗` : 'Mở trang trích dẫn ↗';
                footer.append(openLink);
                card.append(footer);
            }
            wrap.append(card);
        }
        return wrap;
    }

    function copyAiSummaryAsDraft(report) {
        const textarea = document.getElementById('review-comment-input');
        if (!textarea) return;
        const lines = [
            '[Bản nháp tham khảo từ AI — người kiểm duyệt cần tự kiểm tra và chỉnh sửa trước khi xác nhận]',
            `Tóm tắt sơ bộ: ${report.contentSummary || ''}`
        ];
        for (const c of (report.criteria || [])) {
            const scoreStr = (c.sufficientEvidence && c.suggestedScore != null)
                ? `Gợi ý AI ${c.suggestedScore}/5`
                : 'Chưa đủ căn cứ';
            lines.push(`- ${c.label} (${scoreStr}): ${c.assessment || ''}`);
        }
        const draftText = lines.join('\n');
        textarea.value = textarea.value.trim() ? (textarea.value.trim() + '\n\n' + draftText) : draftText;
        focusReviewForm();
    }

    function focusReviewForm() {
        const panelEl = document.getElementById('review-decision-panel');
        if (panelEl) {
            panelEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }
        const commentEl = document.getElementById('review-comment-input');
        commentEl?.focus();
    }

    async function loadPreflight() {
        if (busy) return;
        busy = true;
        if (loadPreflightBtn) loadPreflightBtn.disabled = true;
        setError('');
        setProgress('preflight');
        try {
            const pf = await api(`/api/reviews/ai/${encodeURIComponent(documentId)}/preflight`, 'GET');
            currentPreflight = pf;
            renderPreflight(pf);
            renderHistory(pf.history || []);
            if (pf.latestDraft) {
                renderReport(pf.latestDraft);
                setProgress(pf.latestDraft.staleVersion ? 'preflight' : 'done');
            } else {
                renderReport(null);
                setProgress(pf.canAnalyze ? 'preflight' : null);
            }
        } catch (err) {
            setProgress(null);
            setError(err.message);
        } finally {
            busy = false;
            if (loadPreflightBtn) loadPreflightBtn.disabled = false;
            if (currentPreflight) renderPreflight(currentPreflight);
        }
    }

    async function runAnalysis(forceRefresh) {
        if (busy) return;
        if (forceRefresh) {
            const confirmed = window.confirm('Phân tích lại sẽ thực hiện một lượt gọi OpenAI mới và có thể phát sinh chi phí. Bạn có chắc muốn tiếp tục?');
            if (!confirmed) return;
        }
        busy = true;
        if (loadPreflightBtn) loadPreflightBtn.disabled = true;
        setError('');
        setProgress('analyze');
        if (currentPreflight) renderPreflight(currentPreflight);
        try {
            const report = await api(`/api/reviews/ai/${encodeURIComponent(documentId)}/analyze`, 'POST', {
                forceRefresh: Boolean(forceRefresh)
            });
            setProgress('done');
            renderReport(report);
            // Làm mới preflight để cập nhật lại danh sách lịch sử & số lượt phân tích lại còn lại
            const updatedPf = await api(`/api/reviews/ai/${encodeURIComponent(documentId)}/preflight`, 'GET');
            currentPreflight = updatedPf;
            renderPreflight(updatedPf);
            renderHistory(updatedPf.history || []);
        } catch (err) {
            setProgress('preflight');
            setError(err.message);
        } finally {
            busy = false;
            if (loadPreflightBtn) loadPreflightBtn.disabled = false;
            if (currentPreflight) renderPreflight(currentPreflight);
        }
    }

    async function openSavedDraft(draftId) {
        if (busy || !draftId) return;
        busy = true;
        setError('');
        try {
            const report = await api(`/api/reviews/ai/drafts/${encodeURIComponent(draftId)}`, 'GET');
            renderReport(report);
        } catch (err) {
            setError(err.message);
        } finally {
            busy = false;
        }
    }

    loadPreflightBtn?.addEventListener('click', loadPreflight);
    jumpBtn?.addEventListener('click', () => {
        if (!currentPreflight) loadPreflight();
    });

    const params = new URLSearchParams(window.location.search);
    if (params.get('openAiAssist') === '1') {
        loadPreflight();
    }
})();
