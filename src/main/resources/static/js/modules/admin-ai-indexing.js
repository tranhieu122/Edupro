/**
 * Admin Document Indexing Management Dashboard (Real-time SSE + Smart Re-index + Quality Inspector).
 */
const root = document.querySelector('[data-admin-ai-indexing]');
if (root) {
    const csrfToken = document.querySelector('meta[name="_csrf"]')?.getAttribute('content') || '';
    const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.getAttribute('content') || 'X-CSRF-TOKEN';

    const state = {
        page: 0,
        size: 50,
        total: 0,
        status: 'ALL',
        error: 'ALL',
        q: '',
        selectedIds: new Set(),
        sse: null
    };

    const $ = (sel) => root.querySelector(sel);
    const toastEl = document.querySelector('[data-aix-toast]');
    const modalEl = document.querySelector('[data-aix-modal]');
    const modalBody = document.querySelector('[data-aix-modal-body]');

    function showToast(msg) {
        if (!toastEl) return;
        toastEl.textContent = msg;
        toastEl.classList.add('is-show');
        clearTimeout(showToast._timer);
        showToast._timer = setTimeout(() => toastEl.classList.remove('is-show'), 3600);
    }

    function formatBytes(bytes) {
        const n = Number(bytes || 0);
        if (n < 1024) return `${n} B`;
        if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
        return `${(n / (1024 * 1024)).toFixed(2)} MB`;
    }

    async function apiFetch(url, options = {}) {
        const headers = { ...(options.headers || {}) };
        if (options.method && options.method !== 'GET' && csrfToken) {
            headers[csrfHeader] = csrfToken;
        }
        const res = await fetch(url, { credentials: 'same-origin', ...options, headers });
        if (!res.ok) {
            const text = await res.text();
            throw new Error(`HTTP ${res.status}: ${text.slice(0, 160)}`);
        }
        return res.json();
    }

    function renderSummary(s) {
        const rate = Number(s.readyRatePercent ?? 0).toFixed(1);
        $('[data-aix="readyRate"]').textContent = `${rate}%`;
        $('[data-aix="readyBar"]').style.width = `${Math.min(100, Math.max(0, Number(rate)))}%`;
        $('[data-aix="readyFraction"]').textContent = `READY: ${s.readyDocs} / ${s.totalPublished} tài liệu PUBLISHED`;

        $('[data-aix="totalChunks"]').textContent = Number(s.totalReadyChunks || 0).toLocaleString('vi-VN');
        $('[data-aix="embeddingSummary"]').textContent =
            `Vectors: ${Number(s.totalReadyEmbeddings || 0).toLocaleString('vi-VN')} · ${s.activeEmbeddingModel} (${s.activeEmbeddingDimensions}d)`;

        $('[data-aix="ocrRecovered"]').textContent = `${s.ocrRecoveredDocs || 0} tài liệu`;
        $('[data-aix="ocrStatus"]').textContent = s.ocrAvailable
            ? 'Tesseract OCR local: Sẵn sàng (vie+eng, CPU)'
            : 'Tesseract OCR local: Không tìm thấy binary';

        $('[data-aix="notReady"]').textContent = `${s.notReadyDocs || 0}`;
        $('[data-aix="queueBreakdown"]').textContent =
            `Lỗi: ${s.failedDocs || 0} · Chưa xếp hàng: ${s.notIndexedDocs || 0} · Hàng chờ: ${(s.queuedDocs || 0) + (s.processingDocs || 0)}`;

        $('[data-aix="dupGroups"]').textContent = `${s.duplicateHashGroups || 0} nhóm trùng`;
        $('[data-aix="jvmInfo"]').textContent = `JVM RAM: ${s.jvmUsedMb || 0} / ${s.jvmMaxMb || 0} MB`;

        const paused = Boolean(s.paused);
        $('[data-aix="workerState"]').textContent = paused ? 'PAUSED' : 'RUNNING';
        const pauseBtn = $('[data-aix-pause-btn]');
        const resumeBtn = $('[data-aix-resume-btn]');
        if (pauseBtn && resumeBtn) {
            pauseBtn.style.display = paused ? 'none' : '';
            resumeBtn.style.display = paused ? '' : 'none';
        }
        const errPairs = Object.entries(s.errorBreakdown || {}).map(([k, v]) => `${k}: ${v}`).join(' · ');
        $('[data-aix="errorSummary"]').textContent = errPairs || 'Không có lỗi tồn đọng';

        const rag5 = s.rag5Telemetry || {};
        const ag6 = s.agent6Telemetry || {};
        const cache = s.cacheTelemetry || {};
        const hw = s.hardware || {};
        const ragStateEl = $('[data-aix="ragPipelineState"]');
        if (ragStateEl) {
            ragStateEl.textContent = `${s.hybridSearchEnabled ? 'HYBRID' : 'KW'}${s.rrfEnabled ? '+RRF' : ''}${s.localRerankingEnabled ? '+RERANK' : ''}`;
        }
        const ragOpsEl = $('[data-aix="ragOpsSummary"]');
        if (ragOpsEl) {
            ragOpsEl.textContent = `Corrective: ${rag5.correctiveTriggeredCount || 0} · Thiếu bằng chứng: ${Number(rag5.noEvidenceRatePercent || 0).toFixed(1)}% · Agent Tools: ${ag6.totalToolCalls || 0}`;
        }
        const cacheEl = $('[data-aix="cacheHitRate"]');
        if (cacheEl) {
            cacheEl.textContent = `${Number(cache.cacheHitRatePercent || 0).toFixed(1)}%`;
        }
        const latEl = $('[data-aix="latencySummary"]');
        if (latEl) {
            latEl.textContent = `Cache rows: ${cache.cacheRowsTotal || 0} · Avg Rerank: ${Number(rag5.avgRerankLatencyMs || 0).toFixed(1)}ms · P95 Hit: ${cache.p95HitLatencyMs || 0}ms`;
        }
        const gpuEl = $('[data-aix="gpuSummary"]');
        if (gpuEl) {
            gpuEl.textContent = hw.gpuName && hw.gpuName !== 'N/A'
                ? `${hw.vramUsedMb || 0} / ${hw.vramTotalMb || 0} MB (${hw.gpuTempC || 0}°C)`
                : 'CPU Only';
        }
        const cpuEl = $('[data-aix="cpuRamSummary"]');
        if (cpuEl) {
            cpuEl.textContent = `CPU: ${hw.cpuLoadPercent ?? 0}% · JVM: ${hw.jvmUsedMb || s.jvmUsedMb || 0}MB · Thiếu vector: ${s.missingOrMismatchedEmbeddings ?? 0}`;
        }

        if (Array.isArray(s.recentEvents) && s.recentEvents.length > 0) {
            renderEvents(s.recentEvents);
        }
    }

    function renderEvents(events) {
        const box = $('[data-aix="eventLog"]');
        if (!box) return;
        box.textContent = '';
        events.slice(0, 25).forEach((ev) => {
            const line = document.createElement('div');
            const ts = (ev.timestamp || '').replace('T', ' ').slice(0, 19);
            const ocrTag = ev.ocrPages > 0 ? ` [OCR ${ev.ocrPages}p]` : '';
            const errTag = ev.errorCode ? ` (${ev.errorCode})` : '';
            line.textContent = `[${ts}] doc#${ev.documentId} ${ev.type} -> ${ev.status}${errTag}${ocrTag} · ${ev.message || ''}`;
            box.appendChild(line);
        });
    }

    function prependEvent(ev) {
        const box = $('[data-aix="eventLog"]');
        if (!box) return;
        if (box.textContent.includes('Chưa có sự kiện mới')) box.textContent = '';
        const line = document.createElement('div');
        const ts = (ev.timestamp || '').replace('T', ' ').slice(0, 19);
        const ocrTag = ev.ocrPages > 0 ? ` [OCR ${ev.ocrPages}p]` : '';
        const errTag = ev.errorCode ? ` (${ev.errorCode})` : '';
        line.textContent = `[${ts}] doc#${ev.documentId} ${ev.type} -> ${ev.status}${errTag}${ocrTag} · ${ev.message || ''}`;
        box.prepend(line);
        while (box.children.length > 30) box.lastChild.remove();
    }

    function statusBadge(status, ocrUsed) {
        const wrap = document.createElement('div');
        wrap.style.display = 'flex';
        wrap.style.gap = '4px';
        wrap.style.flexWrap = 'wrap';
        const b = document.createElement('span');
        b.className = 'aix-badge ' + (
            status === 'READY' ? 'is-ready'
                : status === 'PROCESSING' ? 'is-processing'
                    : status === 'QUEUED' ? 'is-queued'
                        : 'is-failed'
        );
        b.textContent = status;
        wrap.appendChild(b);
        if (ocrUsed) {
            const o = document.createElement('span');
            o.className = 'aix-badge is-ocr';
            o.textContent = 'OCR';
            wrap.appendChild(o);
        }
        return wrap;
    }

    function renderTable(data) {
        state.total = data.total || 0;
        const tbody = $('[data-aix="tableBody"]');
        tbody.textContent = '';
        const items = data.items || [];
        const start = state.page * state.size + (items.length > 0 ? 1 : 0);
        const end = state.page * state.size + items.length;
        $('[data-aix="pagingInfo"]').textContent = `Hiển thị ${start}–${end} / ${state.total} tài liệu`;

        if (items.length === 0) {
            const tr = document.createElement('tr');
            const td = document.createElement('td');
            td.colSpan = 8;
            td.textContent = 'Không có tài liệu nào khớp bộ lọc hiện tại.';
            tr.appendChild(td);
            tbody.appendChild(tr);
            return;
        }

        items.forEach((row) => {
            const tr = document.createElement('tr');

            const tdCheck = document.createElement('td');
            const cb = document.createElement('input');
            cb.type = 'checkbox';
            cb.checked = state.selectedIds.has(row.documentId);
            cb.addEventListener('change', () => {
                if (cb.checked) state.selectedIds.add(row.documentId);
                else state.selectedIds.delete(row.documentId);
            });
            tdCheck.appendChild(cb);
            tr.appendChild(tdCheck);

            const tdId = document.createElement('td');
            tdId.textContent = `#${row.documentId}`;
            tr.appendChild(tdId);

            const tdTitle = document.createElement('td');
            const strong = document.createElement('strong');
            strong.textContent = row.title || '(Không tiêu đề)';
            const sub = document.createElement('div');
            sub.style.fontSize = '12px';
            sub.style.color = '#64748b';
            sub.textContent = row.fileName || '';
            tdTitle.appendChild(strong);
            tdTitle.appendChild(sub);
            tr.appendChild(tdTitle);

            const tdSize = document.createElement('td');
            tdSize.textContent = formatBytes(row.fileSizeBytes);
            tr.appendChild(tdSize);

            const tdStatus = document.createElement('td');
            tdStatus.appendChild(statusBadge(row.status, row.ocrUsed));
            tr.appendChild(tdStatus);

            const tdErr = document.createElement('td');
            if (row.errorCode) {
                const codeEl = document.createElement('code');
                codeEl.textContent = row.errorCode;
                tdErr.appendChild(codeEl);
            }
            const rec = document.createElement('div');
            rec.style.fontSize = '12px';
            rec.style.color = '#475569';
            rec.textContent = row.recommendation || '';
            tdErr.appendChild(rec);
            tr.appendChild(tdErr);

            const tdChunks = document.createElement('td');
            tdChunks.textContent = `${row.chunkCount || 0} chunks` + (row.ocrChunkCount > 0 ? ` (${row.ocrChunkCount} OCR)` : '');
            tr.appendChild(tdChunks);

            const tdAct = document.createElement('td');
            const actWrap = document.createElement('div');
            actWrap.className = 'aix-actions-cell';

            const btnRe = document.createElement('button');
            btnRe.type = 'button';
            btnRe.className = 'btn btn-secondary btn-sm';
            btnRe.textContent = 'Re-index';
            btnRe.addEventListener('click', () => triggerSingleReindex(row.documentId, false));

            const btnOcr = document.createElement('button');
            btnOcr.type = 'button';
            btnOcr.className = 'btn btn-secondary btn-sm';
            btnOcr.textContent = 'Force OCR';
            btnOcr.addEventListener('click', () => triggerSingleReindex(row.documentId, true));

            const btnInspect = document.createElement('button');
            btnInspect.type = 'button';
            btnInspect.className = 'btn btn-secondary btn-sm';
            btnInspect.textContent = 'Chất lượng';
            btnInspect.addEventListener('click', () => openQualityModal(row.documentId));

            actWrap.appendChild(btnRe);
            actWrap.appendChild(btnOcr);
            actWrap.appendChild(btnInspect);
            tdAct.appendChild(actWrap);
            tr.appendChild(tdAct);

            tbody.appendChild(tr);
        });
    }

    async function loadSummary() {
        const s = await apiFetch('/api/admin/indexing/summary');
        renderSummary(s);
    }

    async function loadDocuments() {
        const params = new URLSearchParams({
            status: state.status,
            error: state.error,
            q: state.q,
            page: String(state.page),
            size: String(state.size)
        });
        const data = await apiFetch(`/api/admin/indexing/documents?${params}`);
        renderTable(data);
    }

    async function refreshAll() {
        try {
            await Promise.all([loadSummary(), loadDocuments()]);
        } catch (err) {
            showToast(`Lỗi tải dữ liệu: ${err.message}`);
        }
    }

    async function triggerSingleReindex(docId, forceOcr) {
        try {
            const res = await apiFetch(`/api/admin/indexing/reindex/${docId}?forceOcr=${forceOcr}`, { method: 'POST' });
            showToast(`Đã xếp hàng doc #${res.documentId}${forceOcr ? ' (Force OCR)' : ''}.`);
            await refreshAll();
        } catch (err) {
            showToast(`Không thể xếp hàng: ${err.message}`);
        }
    }

    async function openQualityModal(docId) {
        if (!modalEl || !modalBody) return;
        modalEl.classList.add('is-open');
        modalBody.textContent = 'Đang kiểm tra chất lượng trích xuất…';
        try {
            const q = await apiFetch(`/api/admin/indexing/quality/${docId}`);
            modalBody.textContent = '';

            const meta = document.createElement('p');
            meta.textContent = `Tài liệu #${q.documentId} · Trạng thái: ${q.status} · Chunks: ${q.chunkCount || 0} · `
                + `Quality Score: ${Number(q.qualityScore || 0).toFixed(3)} · Valid Char: ${(Number(q.validCharRatio || 0) * 100).toFixed(1)}% · `
                + `Mojibake: ${(Number(q.mojibakeRatio || 0) * 100).toFixed(2)}% · Trùng lặp: ${q.duplicateHashGroups || 0}`;
            modalBody.appendChild(meta);

            if (q.recommendation) {
                const rec = document.createElement('p');
                rec.style.color = '#334155';
                rec.textContent = `Khuyến nghị: ${q.recommendation}`;
                modalBody.appendChild(rec);
            }

            const samples = q.samples || [];
            if (samples.length === 0) {
                const empty = document.createElement('p');
                empty.textContent = 'Chưa có chunk mẫu nào trong chỉ mục.';
                modalBody.appendChild(empty);
            } else {
                samples.forEach((s) => {
                    const box = document.createElement('div');
                    box.className = 'aix-sample-box';
                    const head = document.createElement('div');
                    head.style.fontWeight = '600';
                    head.style.fontSize = '12.5px';
                    head.textContent = `Chunk #${s.ordinal} · ${s.section || 'N/A'} · Trang ${s.page ?? '—'} (${s.length} ký tự)`;
                    const body = document.createElement('div');
                    body.style.fontSize = '13px';
                    body.style.whiteSpace = 'pre-wrap';
                    body.style.marginTop = '4px';
                    body.textContent = s.excerpt || '';
                    box.appendChild(head);
                    box.appendChild(body);
                    modalBody.appendChild(box);
                });
            }
        } catch (err) {
            modalBody.textContent = `Lỗi kiểm tra chất lượng: ${err.message}`;
        }
    }

    function connectSse() {
        if (state.sse) state.sse.close();
        const badge = $('[data-aix="sseBadge"]');
        try {
            const es = new EventSource('/api/admin/indexing/stream');
            state.sse = es;
            es.addEventListener('open', () => {
                if (badge) { badge.textContent = 'SSE: Trực tuyến'; badge.className = 'aix-badge is-ready'; }
            });
            es.addEventListener('snapshot', (e) => {
                try { renderSummary(JSON.parse(e.data)); } catch (_) {}
            });
            es.addEventListener('indexing_event', (e) => {
                try {
                    const ev = JSON.parse(e.data);
                    prependEvent(ev);
                    if (ev.type === 'COMPLETED' || ev.type === 'FAILED') {
                        loadSummary().catch(() => {});
                        loadDocuments().catch(() => {});
                    }
                } catch (_) {}
            });
            es.addEventListener('error', () => {
                if (badge) { badge.textContent = 'SSE: Đang kết nối lại…'; badge.className = 'aix-badge is-queued'; }
            });
        } catch (_) {
            if (badge) { badge.textContent = 'SSE: Không khả dụng'; badge.className = 'aix-badge is-failed'; }
        }
    }

    // Bind top actions
    root.addEventListener('click', async (e) => {
        const actBtn = e.target.closest('[data-aix-action]');
        if (actBtn) {
            const action = actBtn.getAttribute('data-aix-action');
            try {
                if (action === 'refresh') {
                    await refreshAll();
                    showToast('Đã làm mới dữ liệu.');
                } else if (action === 'reindex-failed') {
                    const res = await apiFetch('/api/admin/indexing/reindex-failed?forceOcr=false', { method: 'POST' });
                    showToast(`Đã xếp hàng ${res.enqueued} tài liệu lỗi/chưa lập chỉ mục.`);
                    await refreshAll();
                } else if (action === 'backfill-embeddings') {
                    showToast('Đang chạy Backfill Embedding cục bộ (0 token OpenAI)…');
                    const res = await apiFetch('/api/admin/indexing/backfill/run?maxIndexes=0', { method: 'POST' });
                    showToast(`Backfill hoàn tất: ${res.succeededIndexes}/${res.processedIndexes} chỉ mục (${res.vectorsUpserted} vectors, độ phủ ${res.coverageAfterPercent}%).`);
                    await refreshAll();
                } else if (action === 'run-rag-eval') {
                    showToast('Đang chạy Live Corpus RAG Evaluation…');
                    const rep = await apiFetch('/api/admin/indexing/rag-eval');
                    if (modalEl && modalBody) {
                        modalEl.classList.add('is-open');
                        modalBody.textContent = '';
                        const head = document.createElement('p');
                        head.textContent = `Live RAG Eval (${rep.benchmarkQueryCount} truy vấn) · Vector Coverage: ${rep.vectorChunkCoveragePercent}% (${rep.compatibleVectorChunks}/${rep.totalReadyChunks} chunks) · Model: ${rep.activeEmbeddingModel} (${rep.activeEmbeddingDimensions}d)`;
                        modalBody.appendChild(head);
                        (rep.modes || []).forEach((m) => {
                            const box = document.createElement('div');
                            box.className = 'aix-sample-box';
                            box.textContent = `${m.mode} — Recall@5: ${(m.recallAt5 * 100).toFixed(1)}% · Recall@10: ${(m.recallAt10 * 100).toFixed(1)}% · MRR: ${m.mrr.toFixed(4)} · nDCG@10: ${m.ndcgAt10.toFixed(4)} · Abstention: ${(m.abstentionAccuracy * 100).toFixed(0)}% · P50: ${m.p50Ms}ms / P95: ${m.p95Ms}ms`;
                            modalBody.appendChild(box);
                        });
                    }
                    showToast('Hoàn tất đánh giá RAG trực tiếp trên kho tài liệu.');
                } else if (action === 'reindex-selected' || action === 'force-ocr-selected') {
                    const ids = Array.from(state.selectedIds);
                    if (ids.length === 0) { showToast('Hãy chọn ít nhất 1 tài liệu.'); return; }
                    const forceOcr = action === 'force-ocr-selected';
                    const res = await apiFetch('/api/admin/indexing/reindex-batch', {
                        method: 'POST',
                        headers: { 'Content-Type': 'application/json' },
                        body: JSON.stringify({ documentIds: ids, forceOcr })
                    });
                    showToast(`Đã xếp hàng ${res.enqueued} tài liệu đã chọn.`);
                    state.selectedIds.clear();
                    await refreshAll();
                } else if (action === 'pause') {
                    const res = await apiFetch('/api/admin/indexing/pause', { method: 'POST' });
                    showToast(res.message || 'Đã tạm dừng.');
                    await loadSummary();
                } else if (action === 'resume') {
                    const res = await apiFetch('/api/admin/indexing/resume', { method: 'POST' });
                    showToast(res.message || 'Đã tiếp tục.');
                    await loadSummary();
                }
            } catch (err) {
                showToast(`Thao tác thất bại: ${err.message}`);
            }
            return;
        }
        const pageBtn = e.target.closest('[data-aix-page]');
        if (pageBtn) {
            const dir = pageBtn.getAttribute('data-aix-page');
            if (dir === 'prev' && state.page > 0) { state.page--; loadDocuments(); }
            if (dir === 'next' && (state.page + 1) * state.size < state.total) { state.page++; loadDocuments(); }
        }
    });

    // Filters
    $('[data-aix-filter="status"]')?.addEventListener('change', (e) => {
        state.status = e.target.value; state.page = 0; loadDocuments();
    });
    $('[data-aix-filter="error"]')?.addEventListener('change', (e) => {
        state.error = e.target.value; state.page = 0; loadDocuments();
    });
    let searchTimer = null;
    $('[data-aix-filter="q"]')?.addEventListener('input', (e) => {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(() => { state.q = e.target.value; state.page = 0; loadDocuments(); }, 250);
    });
    $('[data-aix-select-all]')?.addEventListener('change', (e) => {
        const checked = e.target.checked;
        root.querySelectorAll('[data-aix="tableBody"] input[type="checkbox"]').forEach((cb) => {
            cb.checked = checked;
            cb.dispatchEvent(new Event('change'));
        });
    });

    document.querySelector('[data-aix-close-modal]')?.addEventListener('click', () => modalEl?.classList.remove('is-open'));
    modalEl?.addEventListener('click', (e) => { if (e.target === modalEl) modalEl.classList.remove('is-open'); });

    refreshAll();
    connectSse();
}
