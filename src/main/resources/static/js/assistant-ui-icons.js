/**
 * EduRepo Unified Rich Response SVG Icon & Micro-Interaction Primitives (3.0).
 * Crisp 15-16px Lucide-style stroke SVG icons built strictly via createElementNS (zero innerHTML, zero CDN).
 */

const SVG_NS = 'http://www.w3.org/2000/svg';

const ICON_PATHS = Object.freeze({
    copy: ['M8 8m0 2a2 2 0 0 1 2 -2h8a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-8a2 2 0 0 1 -2 -2z', 'M16 8v-2a2 2 0 0 0 -2 -2h-8a2 2 0 0 0 -2 2v8a2 2 0 0 0 2 2h2'],
    check: ['M5 12l5 5l10 -10'],
    download: ['M12 4v11', 'M7 11l5 5l5 -5', 'M5 19h14'],
    expand: ['M15 3h6v6', 'M9 21H3v-6', 'M21 3l-7 7', 'M3 21l7 -7'],
    edit: ['M12 20h9', 'M16.5 3.5a2.12 2.12 0 0 1 3 3L7 19l-4 1l1 -4Z'],
    diff: ['M12 3v18', 'M5 8h4', 'M7 6v4', 'M15 16h4'],
    filter: ['M4 5h16l-6 7v5l-4 2v-7z'],
    chart: ['M4 19h16', 'M7 16v-5', 'M12 16v-9', 'M17 16v-3'],
    table: ['M4 6a2 2 0 0 1 2 -2h12a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2z', 'M4 10h16', 'M10 4v16'],
    code: ['M8 8l-4 4l4 4', 'M16 8l4 4l-4 4', 'M14 4l-4 16'],
    more: ['M5 12h.01', 'M12 12h.01', 'M19 12h.01'],
    search: ['M11 11m-6 0a6 6 0 1 0 12 0a6 6 0 1 0 -12 0', 'M20 20l-4.3 -4.3'],
    format: ['M4 6h16', 'M7 12h13', 'M10 18h10'],
    checkCircle: ['M12 12m-9 0a9 9 0 1 0 18 0a9 9 0 1 0 -18 0', 'M9 12l2 2l4 -4'],
    undo: ['M9 14l-4 -4l4 -4', 'M5 10h11a4 4 0 1 1 0 8h-1'],
    redo: ['M15 14l4 -4l-4 -4', 'M19 10h-11a4 4 0 1 0 0 8h1'],
    wrap: ['M4 6h16', 'M4 12h13a3 3 0 0 1 0 6h-4', 'M15 16l-2 2l2 2'],
    minimap: ['M4 5h16v14H4z', 'M15 5v14'],
    sigma: ['M18 6H7l6 6l-6 6h11'],
    zoomIn: ['M11 11m-6 0a6 6 0 1 0 12 0a6 6 0 1 0 -12 0', 'M20 20l-4.3 -4.3', 'M11 8v6', 'M8 11h6'],
    zoomOut: ['M11 11m-6 0a6 6 0 1 0 12 0a6 6 0 1 0 -12 0', 'M20 20l-4.3 -4.3', 'M8 11h6'],
    fit: ['M4 8V4h4', 'M20 8V4h-4', 'M4 16v4h4', 'M20 16v4h-4'],
    diagram: ['M4 4h6v5H4z', 'M14 15h6v5h-6z', 'M10 6.5h4a2 2 0 0 1 2 2V15'],
});

export function createRichIcon(doc, name, size = 15) {
    const paths = ICON_PATHS[name];
    if (!paths || typeof doc?.createElementNS !== 'function') return null;
    const svg = doc.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('class', 'er-rich-icon');
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('fill', 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', '2');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    svg.setAttribute('aria-hidden', 'true');
    for (const d of paths) {
        const p = doc.createElementNS(SVG_NS, 'path');
        p.setAttribute('d', d);
        svg.append(p);
    }
    return svg;
}

/**
 * Sets a crisp icon + accessible text span inside a button while preserving `btn.textContent`
 * compatibility for unit tests (when createElementNS is unavailable, falls back to plain text).
 */
export function decorateButtonIcon(doc, btn, iconName, labelText) {
    if (!btn) return btn;
    const isRealDom = typeof globalThis.window !== 'undefined' && typeof doc?.createElementNS === 'function';
    const icon = isRealDom ? createRichIcon(doc, iconName, 14) : null;
    if (!icon) {
        btn.textContent = labelText;
        return btn;
    }
    if (typeof btn.replaceChildren === 'function') btn.replaceChildren();
    else if (Array.isArray(btn.children)) btn.children.length = 0;
    const span = doc.createElement('span');
    span.className = 'er-rich-btn-label';
    span.textContent = labelText;
    btn.append(icon, span);
    return btn;
}

/**
 * Copy micro-interaction: swaps Copy icon to green Check icon for 1.5s, then restores cleanly.
 */
export function flashCopyFeedback(doc, btn, ok, origLabel, origIcon = 'copy') {
    if (!btn) return;
    if (ok) {
        btn.classList?.add?.('is-copied-feedback');
        decorateButtonIcon(doc, btn, 'check', 'Đã chép');
    } else {
        decorateButtonIcon(doc, btn, origIcon, 'Lỗi chép');
    }
    setTimeout(() => {
        btn.classList?.remove?.('is-copied-feedback');
        decorateButtonIcon(doc, btn, origIcon, origLabel);
    }, 1500);
}

/**
 * Renders a verified Mini Sparkline SVG for real time-series KPI cards (never fabricates points).
 */
export function createMiniSparkline(doc, values, trendTone = 'neutral') {
    const nums = (values || []).filter(v => typeof v === 'number' && Number.isFinite(v));
    if (nums.length < 3 || typeof doc?.createElementNS !== 'function') return null;
    const w = 68;
    const h = 22;
    const pad = 2;
    const min = Math.min(...nums);
    const max = Math.max(...nums);
    const span = max - min || 1;
    const pts = nums.map((v, i) => {
        const x = pad + (i / (nums.length - 1)) * (w - pad * 2);
        const y = h - pad - ((v - min) / span) * (h - pad * 2);
        return `${x.toFixed(1)},${y.toFixed(1)}`;
    }).join(' ');

    const stroke = trendTone === 'up' ? '#059669' : trendTone === 'down' ? '#dc2626' : '#2563eb';
    const svg = doc.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('class', 'er-kpi-sparkline');
    svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
    svg.setAttribute('width', String(w));
    svg.setAttribute('height', String(h));
    svg.setAttribute('aria-hidden', 'true');
    const poly = doc.createElementNS(SVG_NS, 'polyline');
    poly.setAttribute('fill', 'none');
    poly.setAttribute('stroke', stroke);
    poly.setAttribute('stroke-width', '2');
    poly.setAttribute('stroke-linecap', 'round');
    poly.setAttribute('stroke-linejoin', 'round');
    poly.setAttribute('points', pts);
    svg.append(poly);
    return svg;
}
