// Authenticated PDF.js citation viewer with deterministic coordinate highlight overlays.
// Security invariants:
// - Never reads coordinates, quote, page, documentId, chunkId, or URLs from window.location query/hash.
// - Never writes untrusted text via innerHTML (textContent + safe DOM nodes only).
// - Never falls back to unverified client-side string matching when highlightStatus is HIGHLIGHT_UNAVAILABLE.

const SAFE_FILE_URL = /^\/api\/(?:assistant\/messages\/[A-Za-z0-9_-]+\/sources\/\d+|(?:admin\/assistant\/rubric|reviews\/ai)\/drafts\/[A-Za-z0-9_-]+\/evidence\/[A-Za-z0-9_-]+)\/file$/;
const MIN_SCALE = 0.6;
const MAX_SCALE = 2.5;
const DEFAULT_SCALE = 1.25;

export function isSafeSourceFileUrl(url) {
    return typeof url === 'string' && SAFE_FILE_URL.test(url);
}

export function normalizeHighlightBox(box, expectedPage) {
    if (!box || typeof box !== 'object') return null;
    const page = Number(box.page);
    const x = Number(box.x);
    const y = Number(box.y);
    const width = Number(box.width);
    const height = Number(box.height);
    const pageWidth = Number(box.pageWidth);
    const pageHeight = Number(box.pageHeight);
    if (!Number.isInteger(page) || page < 1) return null;
    if (expectedPage != null && page !== Number(expectedPage)) return null;
    if (![x, y, width, height, pageWidth, pageHeight].every(Number.isFinite)) return null;
    if (pageWidth <= 0 || pageHeight <= 0 || width <= 0 || height <= 0 || x < 0 || y < 0) return null;
    if (x + width > pageWidth + 1.5 || y + height > pageHeight + 1.5) return null;
    return {
        page,
        leftPct: (x / pageWidth) * 100,
        topPct: (y / pageHeight) * 100,
        widthPct: (width / pageWidth) * 100,
        heightPct: (height / pageHeight) * 100,
        blockIndex: Number.isInteger(Number(box.blockIndex)) ? Number(box.blockIndex) : 0,
        lineIndex: Number.isInteger(Number(box.lineIndex)) ? Number(box.lineIndex) : 0
    };
}

export function resolveVerifiedHighlights(payload, pageNumber, hasTextLayer = true) {
    if (!payload || payload.highlightStatus !== 'AVAILABLE' || !hasTextLayer) {
        return { status: 'HIGHLIGHT_UNAVAILABLE', boxes: [] };
    }
    if (!Array.isArray(payload.highlightBoxes) || payload.highlightBoxes.length === 0) {
        return { status: 'HIGHLIGHT_UNAVAILABLE', boxes: [] };
    }
    const targetPage = Number(payload.page);
    if (!Number.isInteger(targetPage) || targetPage < 1 || Number(pageNumber) !== targetPage) {
        return { status: 'AVAILABLE', boxes: [] };
    }
    const normalized = [];
    for (const raw of payload.highlightBoxes) {
        const box = normalizeHighlightBox(raw, targetPage);
        if (!box) {
            return { status: 'HIGHLIGHT_UNAVAILABLE', boxes: [] };
        }
        normalized.push(box);
    }
    return { status: 'AVAILABLE', boxes: normalized };
}

export function renderHighlightLayer(doc, container, payload, pageNumber, hasTextLayer = true) {
    container.replaceChildren();
    const resolved = resolveVerifiedHighlights(payload, pageNumber, hasTextLayer);
    if (resolved.status !== 'AVAILABLE' || resolved.boxes.length === 0) {
        container.dataset.highlightStatus = resolved.status;
        return resolved;
    }
    container.dataset.highlightStatus = 'AVAILABLE';
    resolved.boxes.forEach((box, idx) => {
        const mark = doc.createElement('div');
        mark.className = 'pdf-highlight-box';
        mark.setAttribute('data-highlight-index', String(idx));
        mark.setAttribute('data-line-index', String(box.lineIndex));
        mark.setAttribute('role', 'mark');
        mark.setAttribute('aria-label', 'Đoạn văn bản được trích dẫn');
        if (idx === 0) {
            mark.tabIndex = -1;
            mark.dataset.primaryHighlight = 'true';
        }
        mark.style.left = box.leftPct.toFixed(4) + '%';
        mark.style.top = box.topPct.toFixed(4) + '%';
        mark.style.width = box.widthPct.toFixed(4) + '%';
        mark.style.height = box.heightPct.toFixed(4) + '%';
        container.append(mark);
    });
    return resolved;
}

export function parseServerPayload(doc) {
    const script = doc.getElementById('pdf-source-payload');
    if (!script || !script.textContent) return null;
    try {
        const parsed = JSON.parse(script.textContent);
        if (!parsed || typeof parsed !== 'object') return null;
        if (!isSafeSourceFileUrl(parsed.fileUrl)) return null;
        return parsed;
    } catch {
        return null;
    }
}

export function renderNoticeText(el, text) {
    if (!el) return;
    el.textContent = String(text ?? '');
}

export function syncHighlightIndicator(anchor, badge, status) {
    if (!anchor || !badge) return;
    const available = status === 'AVAILABLE';
    anchor.classList.toggle('is-available', available);
    anchor.classList.toggle('is-unavailable', !available);
    badge.textContent = available ? 'Highlight đã xác thực' : 'HIGHLIGHT_UNAVAILABLE';
}

async function bootBrowserViewer() {
    if (typeof document === 'undefined') return;
    const root = document.getElementById('pdf-viewer-root');
    if (!root) return;

    const payload = parseServerPayload(document);
    const statusEl = document.getElementById('pdf-viewer-status');
    const pageLabelEl = document.getElementById('pdf-page-indicator');
    const zoomLabelEl = document.getElementById('pdf-zoom-indicator');
    const stageEl = document.getElementById('pdf-canvas-stage');
    const prevBtn = document.getElementById('pdf-prev-page');
    const nextBtn = document.getElementById('pdf-next-page');
    const zoomOutBtn = document.getElementById('pdf-zoom-out');
    const zoomInBtn = document.getElementById('pdf-zoom-in');
    const jumpHighlightBtn = document.getElementById('pdf-jump-highlight');
    const highlightNoticeEl = document.getElementById('pdf-highlight-notice');
    const highlightAnchorEl = document.querySelector('.pdf-citation-anchor');
    const highlightBadgeEl = document.getElementById('pdf-highlight-badge');

    if (!payload) {
        syncHighlightIndicator(highlightAnchorEl, highlightBadgeEl, 'HIGHLIGHT_UNAVAILABLE');
        renderNoticeText(statusEl, 'Không thể xác thực dữ liệu nguồn từ máy chủ (HIGHLIGHT_UNAVAILABLE).');
        return;
    }

    const pdfjsBase = root.dataset.pdfjsBase || '/webjars/pdfjs-dist/4.10.38/build';
    const pdfModuleUrl = pdfjsBase.replace(/\/$/, '') + '/pdf.min.mjs';
    const workerUrl = pdfjsBase.replace(/\/$/, '') + '/pdf.worker.min.mjs';

    let pdfDoc = null;
    let currentPage = Math.max(1, Number(payload.page) || 1);
    let currentScale = DEFAULT_SCALE;
    let renderGeneration = 0;

    function updateControls() {
        const total = pdfDoc ? pdfDoc.numPages : 0;
        renderNoticeText(pageLabelEl, total > 0 ? `Trang ${currentPage} / ${total}` : `Trang ${currentPage}`);
        renderNoticeText(zoomLabelEl, `${Math.round(currentScale * 100)}%`);
        if (prevBtn) prevBtn.disabled = !pdfDoc || currentPage <= 1;
        if (nextBtn) nextBtn.disabled = !pdfDoc || currentPage >= total;
        if (zoomOutBtn) zoomOutBtn.disabled = !pdfDoc || currentScale <= MIN_SCALE;
        if (zoomInBtn) zoomInBtn.disabled = !pdfDoc || currentScale >= MAX_SCALE;
    }

    function focusPrimaryHighlight() {
        const primary = stageEl?.querySelector('[data-primary-highlight="true"]');
        if (primary) {
            primary.scrollIntoView({ behavior: 'smooth', block: 'center', inline: 'nearest' });
            primary.focus({ preventScroll: true });
        }
    }

    function showRenderFailure() {
        stageEl?.querySelectorAll('.pdf-highlight-layer').forEach(layer => layer.replaceChildren());
        syncHighlightIndicator(highlightAnchorEl, highlightBadgeEl, 'HIGHLIGHT_UNAVAILABLE');
        if (highlightNoticeEl) highlightNoticeEl.hidden = false;
        renderNoticeText(statusEl, 'Không thể hiển thị PDF trực tiếp (HIGHLIGHT_UNAVAILABLE). Bạn vẫn có thể đối chiếu đoạn trích hoặc mở tệp gốc.');
    }

    async function renderPage(pageNum, pdfjsLib, autoScroll = false) {
        if (!pdfDoc || !stageEl) return;
        const generation = ++renderGeneration;
        const boundedPage = Math.max(1, Math.min(pdfDoc.numPages, pageNum));
        currentPage = boundedPage;
        updateControls();
        renderNoticeText(statusEl, `Đang hiển thị trang ${currentPage}…`);

        const page = await pdfDoc.getPage(currentPage);
        if (generation !== renderGeneration) return;

        const dpr = Math.min(2, window.devicePixelRatio || 1);
        const viewport = page.getViewport({ scale: currentScale });

        const pageFrame = document.createElement('div');
        pageFrame.className = 'pdf-page-frame';
        pageFrame.style.width = `${Math.round(viewport.width)}px`;
        pageFrame.style.height = `${Math.round(viewport.height)}px`;
        pageFrame.setAttribute('data-page-number', String(currentPage));

        const canvas = document.createElement('canvas');
        canvas.className = 'pdf-page-canvas';
        canvas.width = Math.round(viewport.width * dpr);
        canvas.height = Math.round(viewport.height * dpr);
        canvas.style.width = `${Math.round(viewport.width)}px`;
        canvas.style.height = `${Math.round(viewport.height)}px`;

        const textLayerDiv = document.createElement('div');
        textLayerDiv.className = 'textLayer pdf-text-layer';
        textLayerDiv.style.width = `${Math.round(viewport.width)}px`;
        textLayerDiv.style.height = `${Math.round(viewport.height)}px`;

        const highlightLayerDiv = document.createElement('div');
        highlightLayerDiv.className = 'pdf-highlight-layer';
        highlightLayerDiv.style.width = `${Math.round(viewport.width)}px`;
        highlightLayerDiv.style.height = `${Math.round(viewport.height)}px`;

        pageFrame.append(canvas, highlightLayerDiv, textLayerDiv);
        stageEl.replaceChildren(pageFrame);

        const ctx = canvas.getContext('2d');
        const renderContext = {
            canvasContext: ctx,
            viewport,
            transform: dpr !== 1 ? [dpr, 0, 0, dpr, 0, 0] : null
        };
        await page.render(renderContext).promise;
        if (generation !== renderGeneration) return;

        let hasTextLayer = false;
        try {
            const textContent = await page.getTextContent();
            hasTextLayer = Array.isArray(textContent?.items) && textContent.items.some(item => String(item.str || '').trim().length > 0);
            if (hasTextLayer && typeof pdfjsLib.TextLayer === 'function') {
                const textLayer = new pdfjsLib.TextLayer({
                    textContentSource: textContent,
                    container: textLayerDiv,
                    viewport
                });
                await textLayer.render();
            }
        } catch {
            hasTextLayer = false;
        }
        if (generation !== renderGeneration) return;

        const highlightResult = renderHighlightLayer(document, highlightLayerDiv, payload, currentPage, hasTextLayer);
        if (currentPage === Number(payload.page)) {
            syncHighlightIndicator(highlightAnchorEl, highlightBadgeEl, highlightResult.status);
        }
        if (highlightResult.status === 'AVAILABLE' && highlightResult.boxes.length > 0) {
            renderNoticeText(statusEl, `Đã highlight đoạn trích tại trang ${currentPage}.`);
            if (highlightNoticeEl) highlightNoticeEl.hidden = true;
            if (autoScroll) focusPrimaryHighlight();
        } else if (currentPage === Number(payload.page)) {
            renderNoticeText(statusEl, 'HIGHLIGHT_UNAVAILABLE — Đang hiển thị trang và đoạn trích gốc do máy chủ xác thực.');
            if (highlightNoticeEl) {
                highlightNoticeEl.hidden = false;
                renderNoticeText(highlightNoticeEl, hasTextLayer
                    ? 'Không thể xác nhận tọa độ tô sáng cho đoạn trích này (HIGHLIGHT_UNAVAILABLE). Đoạn trích gốc được giữ nguyên bên cạnh.'
                    : 'Trang PDF không có lớp văn bản (HIGHLIGHT_UNAVAILABLE). Đoạn trích gốc được hiển thị bên cạnh.');
            }
        } else {
            renderNoticeText(statusEl, `Đang xem trang ${currentPage} / ${pdfDoc.numPages}.`);
        }
    }

    try {
        renderNoticeText(statusEl, 'Đang tải trình đọc PDF…');
        const pdfjsLib = await import(pdfModuleUrl);
        pdfjsLib.GlobalWorkerOptions.workerSrc = workerUrl;

        const response = await fetch(payload.fileUrl, {
            method: 'GET',
            credentials: 'same-origin',
            cache: 'no-store'
        });
        if (!response.ok) {
            renderNoticeText(statusEl, `Không thể tải tệp PDF (${response.status}).`);
            return;
        }
        const buffer = await response.arrayBuffer();
        const loadingTask = pdfjsLib.getDocument({ data: new Uint8Array(buffer) });
        pdfDoc = await loadingTask.promise;

        const targetPage = Math.max(1, Math.min(pdfDoc.numPages, Number(payload.page) || 1));
        await renderPage(targetPage, pdfjsLib, true);

        prevBtn?.addEventListener('click', () => renderPage(currentPage - 1, pdfjsLib, false).catch(showRenderFailure));
        nextBtn?.addEventListener('click', () => renderPage(currentPage + 1, pdfjsLib, false).catch(showRenderFailure));
        zoomOutBtn?.addEventListener('click', () => {
            currentScale = Math.max(MIN_SCALE, Math.round((currentScale - 0.15) * 100) / 100);
            renderPage(currentPage, pdfjsLib, false).catch(showRenderFailure);
        });
        zoomInBtn?.addEventListener('click', () => {
            currentScale = Math.min(MAX_SCALE, Math.round((currentScale + 0.15) * 100) / 100);
            renderPage(currentPage, pdfjsLib, false).catch(showRenderFailure);
        });
        jumpHighlightBtn?.addEventListener('click', async () => {
            const citedPage = Math.max(1, Math.min(pdfDoc.numPages, Number(payload.page) || 1));
            if (currentPage !== citedPage) {
                await renderPage(citedPage, pdfjsLib, true).catch(showRenderFailure);
            } else {
                focusPrimaryHighlight();
            }
        });
    } catch {
        showRenderFailure();
    }
}

bootBrowserViewer();
