/**
 * EduRepo AI Smart Document Upload V3 — Frontend Controller
 * - 3 chế độ: MANUAL, AI_ASSISTED, AUTONOMOUS (hỗ trợ tải hàng loạt nhiều PDF).
 * - Adaptive Analysis Mode: FAST (10), STANDARD (20), DEEP (40), SMART (tự động).
 * - Real-time SSE progress theo từng giai đoạn thực tế (không % giả, không timer giả).
 * - Khôi phục danh sách tác vụ sau F5 từ /api/smart-upload/jobs.
 * - Pure DOM (không dùng innerHTML với dữ liệu từ server/PDF).
 */

const STATUS_LABELS = {
    QUEUED: 'Đang chờ',
    VALIDATING: 'Đang kiểm tra tệp',
    EXTRACTING: 'Đang đọc PDF / OCR',
    ANALYZING: 'Đang phân tích kiến thức',
    CLASSIFYING: 'Đang phân loại chuyên ngành',
    VERIFYING: 'Đang kiểm chứng metadata',
    GENERATING_COVER: 'Đang tạo ảnh bìa',
    SAVING: 'Đang lưu hồ sơ',
    NEEDS_CONFIRMATION: 'Cần xác nhận',
    PENDING_REVIEW: 'Đã gửi kiểm duyệt',
    COMPLETED: 'Hoàn tất phân tích',
    FAILED: 'Thất bại',
    CANCELLED: 'Đã hủy'
};

const VERIFICATION_BADGES = {
    VERIFIED: { text: 'Đã xác minh', cls: 'v-verified' },
    INFERRED: { text: 'AI suy luận', cls: 'v-inferred' },
    NEEDS_REVIEW: { text: 'Cần kiểm tra', cls: 'v-review' },
    UNKNOWN: { text: 'Chưa xác định', cls: 'v-unknown' },
    CONFLICT: { text: 'Xung đột', cls: 'v-conflict' }
};

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = String(text);
    return node;
}

function formatBytes(bytes) {
    const b = Number(bytes || 0);
    if (b < 1024) return `${b} B`;
    if (b < 1024 * 1024) return `${(b / 1024).toFixed(1)} KB`;
    return `${(b / (1024 * 1024)).toFixed(2)} MB`;
}

export function initSmartUploadV3() {
    const root = document.querySelector('[data-smart-upload-v3]');
    if (!root) return;

    const csrfToken = root.dataset.csrfToken || '';
    const csrfHeader = root.dataset.csrfHeader || 'X-CSRF-TOKEN';
    const modeButtons = Array.from(root.querySelectorAll('[data-upload-mode-btn]'));
    const analysisPicker = root.querySelector('.smart-analysis-picker');
    const analysisSelect = root.querySelector('[data-analysis-mode-select]');
    const batchPanel = root.querySelector('[data-smart-batch-panel]');
    const batchInput = root.querySelector('[data-smart-batch-input]');
    const batchDrop = root.querySelector('[data-smart-batch-drop]');
    const startBatchBtn = root.querySelector('[data-smart-batch-start]');
    const pendingListEl = root.querySelector('[data-smart-pending-files]');
    const jobsListEl = root.querySelector('[data-smart-jobs-list]');
    const statsEl = root.querySelector('[data-smart-stats]');
    const errorBox = root.querySelector('[data-smart-error]');
    const classicForm = document.querySelector('[data-document-submission]');
    const deptSelect = classicForm ? classicForm.querySelector('select[name="departmentId"]') : null;

    let currentUploadMode = 'AI_ASSISTED';
    let selectedFiles = [];
    const activeStreams = new Map();
    const jobsById = new Map();

    function setError(msg) {
        if (!errorBox) return;
        if (!msg) {
            errorBox.hidden = true;
            errorBox.textContent = '';
        } else {
            errorBox.hidden = false;
            errorBox.textContent = msg;
        }
    }

    function updateModeUI(mode) {
        currentUploadMode = mode;
        const isManual = mode === 'MANUAL';
        modeButtons.forEach(btn => {
            const active = btn.dataset.uploadModeBtn === mode;
            btn.classList.toggle('is-active', active);
            btn.setAttribute('aria-pressed', active ? 'true' : 'false');
        });
        if (analysisPicker) {
            analysisPicker.hidden = isManual;
        }
        if (batchPanel) {
            batchPanel.hidden = mode !== 'AUTONOMOUS';
        }
        if (classicForm) {
            const aiBar = classicForm.querySelector('[data-ai-trigger-bar]');
            const aiPanel = classicForm.querySelector('[data-ai-panel]');
            const fileInput = classicForm.querySelector('[data-submission-file]');
            if (isManual) {
                if (aiBar) aiBar.hidden = true;
                if (aiPanel) aiPanel.hidden = true;
            } else if (aiBar && fileInput?.files?.length) {
                const name = (fileInput.files[0]?.name || '').toLowerCase();
                if (name.endsWith('.pdf')) {
                    aiBar.hidden = false;
                }
            }
        }
    }

    modeButtons.forEach(btn => {
        btn.addEventListener('click', () => updateModeUI(btn.dataset.uploadModeBtn || 'AI_ASSISTED'));
    });
    updateModeUI(currentUploadMode);

    function renderPendingFiles() {
        if (!pendingListEl) return;
        pendingListEl.replaceChildren();
        if (selectedFiles.length === 0) {
            if (startBatchBtn) startBatchBtn.disabled = true;
            return;
        }
        if (startBatchBtn) startBatchBtn.disabled = false;
        selectedFiles.forEach((file, idx) => {
            const row = el('div', 'smart-pending-item');
            row.append(
                el('span', 'smart-pending-name', file.name),
                el('span', 'smart-pending-size', formatBytes(file.size))
            );
            const rm = el('button', 'button button-secondary ai-btn-sm', 'Bỏ');
            rm.type = 'button';
            rm.addEventListener('click', () => {
                selectedFiles.splice(idx, 1);
                renderPendingFiles();
            });
            row.append(rm);
            pendingListEl.append(row);
        });
    }

    function addFiles(fileList) {
        setError('');
        for (const f of Array.from(fileList || [])) {
            if (!f.name.toLowerCase().endsWith('.pdf')) {
                setError(`Bỏ qua "${f.name}": chế độ AI Tự động chỉ hỗ trợ tệp PDF (.pdf).`);
                continue;
            }
            if (selectedFiles.length >= 15) {
                setError('Mỗi đợt tải hàng loạt tối đa 15 tệp PDF.');
                break;
            }
            selectedFiles.push(f);
        }
        renderPendingFiles();
    }

    if (batchInput) {
        batchInput.addEventListener('change', () => {
            addFiles(batchInput.files);
            batchInput.value = '';
        });
    }
    if (batchDrop) {
        batchDrop.addEventListener('dragover', e => { e.preventDefault(); batchDrop.classList.add('is-dragover'); });
        batchDrop.addEventListener('dragleave', () => batchDrop.classList.remove('is-dragover'));
        batchDrop.addEventListener('drop', e => {
            e.preventDefault();
            batchDrop.classList.remove('is-dragover');
            addFiles(e.dataTransfer?.files);
        });
    }

    async function apiFetch(url, options = {}) {
        const headers = new Headers(options.headers || {});
        if (csrfToken && options.method && options.method !== 'GET') {
            headers.set(csrfHeader, csrfToken);
        }
        const res = await fetch(url, { ...options, headers, credentials: 'same-origin' });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
            throw new Error(data.detail || data.message || `Lỗi máy chủ (${res.status})`);
        }
        return data;
    }

    function subscribeJob(jobId) {
        if (activeStreams.has(jobId)) return;
        try {
            const es = new EventSource(`/api/smart-upload/jobs/${encodeURIComponent(jobId)}/stream`);
            activeStreams.set(jobId, es);
            es.addEventListener('progress', ev => {
                try {
                    const job = JSON.parse(ev.data);
                    jobsById.set(job.jobId, job);
                    renderJobs();
                    if (['COMPLETED', 'PENDING_REVIEW', 'NEEDS_CONFIRMATION', 'FAILED', 'CANCELLED'].includes(job.status)) {
                        es.close();
                        activeStreams.delete(jobId);
                    }
                } catch (_) {}
            });
            es.onerror = () => {
                es.close();
                activeStreams.delete(jobId);
            };
        } catch (_) {}
    }

    function renderStats() {
        if (!statsEl) return;
        const all = Array.from(jobsById.values());
        const done = all.filter(j => j.status === 'PENDING_REVIEW' || j.status === 'COMPLETED').length;
        const confirm = all.filter(j => j.status === 'NEEDS_CONFIRMATION').length;
        const failed = all.filter(j => j.status === 'FAILED').length;
        const running = all.length - done - confirm - failed - all.filter(j => j.status === 'CANCELLED').length;
        statsEl.textContent = `Tổng ${all.length} tác vụ · Đang xử lý: ${running} · Hoàn tất/Đã gửi duyệt: ${done} · Cần xác nhận: ${confirm} · Lỗi: ${failed}`;
    }

    function buildMajorOptionsSelect(selectedId) {
        const sel = document.createElement('select');
        sel.className = 'smart-confirm-major-select';
        const blank = el('option', '', '— Chọn 1 trong 4 chuyên ngành —');
        blank.value = '';
        sel.append(blank);
        if (deptSelect) {
            Array.from(deptSelect.options).forEach(opt => {
                if (!opt.value) return;
                const o = el('option', '', opt.textContent);
                o.value = opt.value;
                if (selectedId && String(selectedId) === String(opt.value)) o.selected = true;
                sel.append(o);
            });
        }
        return sel;
    }

    function renderJobs() {
        if (!jobsListEl) return;
        renderStats();
        jobsListEl.replaceChildren();
        const jobs = Array.from(jobsById.values()).sort((a, b) =>
            new Date(b.createdAt || 0).getTime() - new Date(a.createdAt || 0).getTime()
        );
        if (jobs.length === 0) {
            jobsListEl.append(el('p', 'smart-empty-note', 'Chưa có tác vụ tải lên thông minh nào trong phiên gần đây.'));
            return;
        }

        jobs.forEach(job => {
            const card = el('article', `smart-job-card is-${(job.status || 'queued').toLowerCase()}`);

            const head = el('div', 'smart-job-head');
            const titleWrap = el('div', 'smart-job-title-wrap');
            titleWrap.append(
                el('strong', 'smart-job-name', job.fileName),
                el('span', 'smart-job-meta', `${formatBytes(job.fileSizeBytes)} · ${job.analysisMode}${job.totalPages ? ` · ${job.totalPages} trang` : ''}${job.analyzedChunkCount ? ` · ${job.analyzedChunkCount}/${job.extractedChunkCount} chunk` : ''}${job.ocrUsed ? ' · OCR' : ''}${job.cacheHit ? ' · Cache Hit' : ''}`)
            );
            const badge = el('span', `smart-status-pill is-${(job.status || 'queued').toLowerCase()}`,
                STATUS_LABELS[job.status] || job.status);
            head.append(titleWrap, badge);
            card.append(head);

            if (job.stageLabel) {
                card.append(el('p', 'smart-job-stage-label', job.stageLabel));
            }

            if (job.proposedMajorName) {
                card.append(el('div', 'smart-major-chip', `Chuyên ngành đề xuất: ${job.proposedMajorName}`));
            }

            if (job.duplicateReport && job.duplicateReport.hasDuplicate && Array.isArray(job.duplicateReport.matches) && job.duplicateReport.matches.length > 0) {
                const dupBox = el('div', 'smart-dup-alert');
                dupBox.append(el('strong', '', `Cảnh báo trùng lặp (${job.duplicateReport.highestSeverity}): `));
                dupBox.append(el('span', '', job.duplicateReport.matches[0].reason || 'Phát hiện tài liệu tương đồng.'));
                card.append(dupBox);
            }

            if (job.verification && Object.keys(job.verification).length > 0) {
                const verRow = el('div', 'smart-ver-row');
                ['title', 'authors', 'department', 'licenseType', 'doi', 'isbn'].forEach(key => {
                    const vf = job.verification[key];
                    if (!vf) return;
                    const meta = VERIFICATION_BADGES[vf.status] || VERIFICATION_BADGES.UNKNOWN;
                    const chip = el('span', `smart-ver-chip ${meta.cls}`, `${key}: ${meta.text}`);
                    if (vf.pageNumber) chip.title = `Trang ${vf.pageNumber}: ${vf.evidenceQuote || ''}`;
                    verRow.append(chip);
                });
                card.append(verRow);
            }

            if (job.errorMessage) {
                card.append(el('div', 'smart-job-error', job.errorMessage));
            }

            const actions = el('div', 'smart-job-actions');

            if (job.documentId && job.documentViewUrl) {
                const viewLink = el('a', 'button button-secondary ai-btn-sm', `Xem hồ sơ #${job.documentId}`);
                viewLink.href = job.documentViewUrl;
                actions.append(viewLink);
            }

            if (job.status === 'NEEDS_CONFIRMATION' || (job.status === 'COMPLETED' && !job.documentId)) {
                const majorSel = buildMajorOptionsSelect(job.proposedDepartmentId);
                const confirmBtn = el('button', 'ai-apply-all-btn ai-btn-sm', 'Xác nhận & Gửi kiểm duyệt');
                confirmBtn.type = 'button';
                confirmBtn.addEventListener('click', async () => {
                    try {
                        setError('');
                        confirmBtn.disabled = true;
                        const updated = await apiFetch(`/api/smart-upload/jobs/${encodeURIComponent(job.jobId)}/confirm`, {
                            method: 'POST',
                            headers: { 'Content-Type': 'application/json' },
                            body: JSON.stringify({
                                departmentId: majorSel.value ? Number(majorSel.value) : job.proposedDepartmentId,
                                submitForReview: true,
                                acknowledgeDuplicate: true
                            })
                        });
                        jobsById.set(updated.jobId, updated);
                        renderJobs();
                    } catch (err) {
                        setError(err.message);
                        confirmBtn.disabled = false;
                    }
                });
                actions.append(majorSel, confirmBtn);
            }

            if (job.status === 'FAILED') {
                const retryBtn = el('button', 'button button-secondary ai-btn-sm', 'Thử lại');
                retryBtn.type = 'button';
                retryBtn.addEventListener('click', async () => {
                    try {
                        const updated = await apiFetch(`/api/smart-upload/jobs/${encodeURIComponent(job.jobId)}/retry`, { method: 'POST' });
                        jobsById.set(updated.jobId, updated);
                        renderJobs();
                        subscribeJob(updated.jobId);
                    } catch (err) { setError(err.message); }
                });
                actions.append(retryBtn);
            }

            if (!['COMPLETED', 'PENDING_REVIEW', 'NEEDS_CONFIRMATION', 'FAILED', 'CANCELLED'].includes(job.status)) {
                const cancelBtn = el('button', 'button button-secondary ai-btn-sm', 'Hủy');
                cancelBtn.type = 'button';
                cancelBtn.addEventListener('click', async () => {
                    try {
                        const updated = await apiFetch(`/api/smart-upload/jobs/${encodeURIComponent(job.jobId)}/cancel`, { method: 'POST' });
                        jobsById.set(updated.jobId, updated);
                        renderJobs();
                    } catch (err) { setError(err.message); }
                });
                actions.append(cancelBtn);
            }

            if (actions.childNodes.length > 0) card.append(actions);
            jobsListEl.append(card);
        });
    }

    if (startBatchBtn) {
        startBatchBtn.addEventListener('click', async () => {
            if (selectedFiles.length === 0) return;
            try {
                setError('');
                startBatchBtn.disabled = true;
                const formData = new FormData();
                selectedFiles.forEach(f => formData.append('files', f));
                const analysisMode = analysisSelect ? analysisSelect.value : 'STANDARD';
                const res = await apiFetch(`/api/smart-upload/batches?uploadMode=${encodeURIComponent(currentUploadMode)}&analysisMode=${encodeURIComponent(analysisMode)}`, {
                    method: 'POST',
                    body: formData
                });
                selectedFiles = [];
                renderPendingFiles();
                (res.jobs || []).forEach(job => {
                    jobsById.set(job.jobId, job);
                    if (!['COMPLETED', 'PENDING_REVIEW', 'NEEDS_CONFIRMATION', 'FAILED', 'CANCELLED'].includes(job.status)) {
                        subscribeJob(job.jobId);
                    }
                });
                renderJobs();
            } catch (err) {
                setError(err.message);
                startBatchBtn.disabled = false;
            }
        });
    }

    // Khôi phục lịch sử tác vụ sau khi F5 / chuyển trang
    (async () => {
        try {
            const recent = await apiFetch('/api/smart-upload/jobs');
            if (Array.isArray(recent)) {
                recent.forEach(job => {
                    jobsById.set(job.jobId, job);
                    if (!['COMPLETED', 'PENDING_REVIEW', 'NEEDS_CONFIRMATION', 'FAILED', 'CANCELLED'].includes(job.status)) {
                        subscribeJob(job.jobId);
                    }
                });
                renderJobs();
            }
        } catch (_) {}
    })();

    updateModeUI(currentUploadMode);
}

/**
 * AI Review Assistant: hiển thị báo cáo phân tích Ingestion V3 trên trang /reviews/{id}.
 */
export function initReviewIngestionReport() {
    const panel = document.querySelector('[data-review-ingestion-report]');
    if (!panel) return;
    const docId = panel.dataset.documentId;
    if (!docId) return;

    fetch(`/api/smart-upload/documents/${encodeURIComponent(docId)}/report`, { credentials: 'same-origin' })
        .then(res => (res.ok ? res.json() : null))
        .then(report => {
            if (!report) return;
            panel.hidden = false;
            const body = panel.querySelector('[data-review-ingestion-body]');
            if (!body) return;
            body.replaceChildren();

            const metaLine = el('p', 'smart-review-meta',
                `Chế độ phân tích: ${report.analysisMode} · ${report.totalPages} trang · ${report.analyzedChunkCount}/${report.extractedChunkCount} chunk · Chất lượng trích xuất: ${report.extractionQuality}${report.ocrUsed ? ' (Có OCR)' : ''}`);
            body.append(metaLine);

            if (report.proposedMajorName) {
                body.append(el('div', 'smart-major-chip', `Chuyên ngành AI đề xuất: ${report.proposedMajorName}`));
            }
            if (report.summary) {
                body.append(el('p', 'smart-review-summary', `Tóm tắt AI: ${report.summary}`));
            }
            if (Array.isArray(report.coreKnowledge) && report.coreKnowledge.length > 0) {
                body.append(el('p', 'smart-review-line', `Kiến thức trọng tâm: ${report.coreKnowledge.join(', ')}`));
            }
            if (report.targetAudience) {
                body.append(el('p', 'smart-review-line', `Đối tượng phù hợp: ${report.targetAudience}`));
            }
            if (report.duplicateReport && report.duplicateReport.hasDuplicate) {
                body.append(el('div', 'smart-dup-alert', `Cảnh báo trùng lặp (${report.duplicateReport.highestSeverity}): ${report.duplicateReport.matches?.[0]?.reason || 'Có tài liệu tương đồng.'}`));
            }
            if (Array.isArray(report.missingFields) && report.missingFields.length > 0) {
                body.append(el('p', 'smart-review-warn', `Trường cần Reviewer kiểm tra thêm: ${report.missingFields.join(', ')}`));
            }
            if (Array.isArray(report.warnings) && report.warnings.length > 0) {
                const ul = el('ul', 'smart-review-warnings');
                report.warnings.forEach(w => ul.append(el('li', '', w)));
                body.append(ul);
            }
        })
        .catch(() => {});
}

if (typeof document !== 'undefined') {
    document.addEventListener('DOMContentLoaded', () => {
        initSmartUploadV3();
        initReviewIngestionReport();
    });
}
