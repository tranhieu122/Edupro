/**
 * EduRepo Advanced Diagram Rendering & Interactive Visualization Engine 5.1
 * (Zero-API · Local Mermaid 12.4.1 MIT · Light Mode · XSS/SVG-Hardened · Monaco Split-View Editor).
 *
 * 5.1 Maintenance, Bug Fixing, Graphics & Stability Upgrades:
 * - Zero Duplicate SVG IDs: deterministic SVG id / url(#...) / href="#..." namespacing across cards, fullscreen & preview
 * - Crisp ViewBox-Aware Export: explicit numeric SVG viewBox dimensions + 1x / 2x / 3x PNG (<= 4096px) + clean Blob revoke
 * - No Unsaved Preview Mutation: Split-View Live Preview never mutates card state until explicitly applied
 * - Safe Automatic Layout Switcher: pure-presentation Flowchart direction switching (TD / LR / BT / RL) without altering logic
 * - Premium Academic SVG Graphics: wrappingWidth 260, generous subgraph margins, refined node/edge/cluster styling
 * - Intelligent Zoom & Clamped Pan: pointer-anchored Ctrl/Cmd+Wheel zoom, clamped pan bounds, disabled state at 25%/400%
 * - Safe Structural Node Highlighting: click-to-highlight connected nodes & edges using Mermaid native SVG IDs (strict security)
 * - Stable Monaco Split-View Editor: ViewState persistence, Undo-safe executeEdits restore, error line markers, ResizeObserver, mobile tabs
 * - Bounded Concurrency Queue (2) & LRU SVG Render Cache (24 entries) for Windows 16 GB RAM smoothness
 */

import { decorateButtonIcon, flashCopyFeedback } from './assistant-ui-icons.js';
import { bindImeSafeInput, closeActiveRichModal, getActiveRichModal, openManagedRichModal, toggleRichDropdown } from './assistant-modal-manager.js';
import { computeLineDiff, loadMonacoLibrary, sanitizeExportFilename } from './assistant-code.js';

export const DIAGRAM_LIMITS = Object.freeze({
    MAX_SOURCE_CHARS: 32_768,
    MAX_INTERACTIVE_NODES: 100,
    MAX_PNG_DIMENSION: 4096,
    MIN_ZOOM: 0.25,
    MAX_ZOOM: 4.0,
    ZOOM_STEP: 0.25,
    MAX_CONCURRENT_RENDERS: 2,
    MAX_CACHE_ENTRIES: 24,
});

export const SUPPORTED_DIAGRAM_TYPES = Object.freeze([
    'flowchart',
    'graph',
    'sequenceDiagram',
    'classDiagram',
    'erDiagram',
    'stateDiagram',
    'stateDiagram-v2',
    'architecture-beta',
    'gitGraph',
    'timeline',
    'gantt',
]);

export const FLOWCHART_DIRECTIONS = Object.freeze(['TD', 'LR', 'BT', 'RL']);

const ALLOWED_START_RE = /^\s*(?:flowchart|graph|sequenceDiagram|classDiagram|erDiagram|stateDiagram(?:-v2)?|architecture-beta|gitGraph|timeline|gantt)\b/i;
const FORBIDDEN_DIRECTIVE_RE = /%%\{[\s\S]*?(?:securityLevel|htmlLabels|startOnLoad|themeCSS|maxTextSize|maxEdges|javascript|__proto__|constructor|prototype)[\s\S]*?\}%%/i;
const FORBIDDEN_CLICK_RE = /^\s*click\s+\S+\s+(?:call\b|href\s+["']?(?:javascript:|data:|vbscript:)|["']?(?:javascript:|data:|vbscript:))/im;
const FORBIDDEN_SVG_TAGS = new Set([
    'SCRIPT', 'FOREIGNOBJECT', 'IFRAME', 'OBJECT', 'EMBED',
    'AUDIO', 'VIDEO', 'ANIMATE', 'ANIMATETRANSFORM', 'ANIMATEMOTION', 'SET',
    'LINK', 'META', 'BASE',
]);
const FORBIDDEN_KEYS = new Set(['__proto__', 'prototype', 'constructor']);
const UNSAFE_CSS_RE = /(?:@import\b|expression\s*\(|url\s*\(\s*['"]?\s*(?:https?:|\/\/|javascript:|data:text\/html))/i;

let mermaidLoadPromise = null;
let injectedMermaid = null;
let renderCounter = 0;
let svgNamespaceCounter = 0;

// Bounded concurrency queue + LRU render cache (Section XXVII — Windows 16 GB RAM optimization)
let activeRenders = 0;
const pendingRenderQueue = [];
const svgRenderCache = new Map(); // normalized source -> { serialized, diagramType }

const activeDiagramRegistry = new Set();

export function setMermaidInstance(mermaidObj) {
    injectedMermaid = mermaidObj || null;
    svgRenderCache.clear();
}

export function clearDiagramRenderCache() {
    svgRenderCache.clear();
}

export function getDiagramCacheSize() {
    return svgRenderCache.size;
}

function enqueueMermaidRender(taskFn) {
    return new Promise((resolve, reject) => {
        const run = () => {
            activeRenders++;
            Promise.resolve()
                .then(taskFn)
                .then(resolve, reject)
                .finally(() => {
                    activeRenders = Math.max(0, activeRenders - 1);
                    if (pendingRenderQueue.length > 0) {
                        const next = pendingRenderQueue.shift();
                        next();
                    }
                });
        };
        if (activeRenders < DIAGRAM_LIMITS.MAX_CONCURRENT_RENDERS) run();
        else pendingRenderQueue.push(run);
    });
}

function cacheGetSvg(key) {
    if (!svgRenderCache.has(key)) return null;
    const val = svgRenderCache.get(key);
    // Refresh LRU order
    svgRenderCache.delete(key);
    svgRenderCache.set(key, val);
    return val;
}

function cacheSetSvg(key, value) {
    if (svgRenderCache.has(key)) svgRenderCache.delete(key);
    svgRenderCache.set(key, value);
    while (svgRenderCache.size > DIAGRAM_LIMITS.MAX_CACHE_ENTRIES) {
        const oldestKey = svgRenderCache.keys().next().value;
        svgRenderCache.delete(oldestKey);
    }
}

/**
 * Lazy-loads locally vendored Mermaid 12.4.1 (/js/vendor/mermaid.min.js — MIT, zero CDN).
 */
export function loadMermaidLibrary(doc = globalThis.document) {
    if (injectedMermaid && typeof injectedMermaid.render === 'function') {
        return Promise.resolve(injectedMermaid);
    }
    if (typeof globalThis.window === 'undefined') return Promise.resolve(null);
    if (globalThis.window.mermaid && typeof globalThis.window.mermaid.render === 'function') {
        return Promise.resolve(globalThis.window.mermaid);
    }
    if (!doc || !doc.head) return Promise.resolve(null);

    if (!mermaidLoadPromise) {
        mermaidLoadPromise = new Promise((resolve) => {
            const initMermaid = () => {
                const m = globalThis.window.mermaid;
                if (!m || typeof m.render !== 'function') { resolve(null); return; }
                try {
                    m.initialize({
                        startOnLoad: false,
                        securityLevel: 'strict',
                        htmlLabels: false,
                        wrappingWidth: 260,
                        theme: 'base',
                        themeVariables: {
                            fontFamily: 'Be Vietnam Pro, system-ui, -apple-system, sans-serif',
                            fontSize: '14px',
                            primaryColor: '#eff6ff',
                            primaryTextColor: '#0f172a',
                            primaryBorderColor: '#2563eb',
                            lineColor: '#475569',
                            secondaryColor: '#f8fafc',
                            tertiaryColor: '#f1f5f9',
                            clusterBkg: '#f8fafc',
                            clusterBorder: '#94a3b8',
                            titleColor: '#0f172a',
                            edgeLabelBackground: '#ffffff',
                            actorBkg: '#eff6ff',
                            actorBorder: '#2563eb',
                            actorTextColor: '#0f172a',
                            signalColor: '#334155',
                            signalTextColor: '#0f172a',
                            noteBkgColor: '#fef9c3',
                            noteBorderColor: '#eab308',
                            noteTextColor: '#1e293b',
                        },
                        flowchart: {
                            htmlLabels: false,
                            useMaxWidth: true,
                            curve: 'basis',
                            nodeSpacing: 44,
                            rankSpacing: 54,
                            padding: 18,
                            subGraphTitleMargin: { top: 10, bottom: 14 },
                        },
                        class: { htmlLabels: false, useMaxWidth: true },
                        sequence: { useMaxWidth: true, diagramMarginX: 28, diagramMarginY: 16, actorMargin: 48, messageMargin: 36 },
                        er: { useMaxWidth: true, layoutDirection: 'TB', entityPadding: 14 },
                        state: { useMaxWidth: true },
                    });
                } catch {}
                resolve(m);
            };

            const existing = doc.querySelector?.('script[data-edurepo-mermaid="1"]');
            if (existing) {
                if (globalThis.window.mermaid) { initMermaid(); return; }
                existing.addEventListener('load', initMermaid, { once: true });
                existing.addEventListener('error', () => { mermaidLoadPromise = null; resolve(null); }, { once: true });
                return;
            }
            const script = doc.createElement('script');
            script.src = '/js/vendor/mermaid.min.js';
            script.async = true;
            script.setAttribute('data-edurepo-mermaid', '1');
            script.onload = initMermaid;
            script.onerror = () => { mermaidLoadPromise = null; resolve(null); };
            doc.head.append(script);
        });
    }
    return mermaidLoadPromise;
}

/**
 * Identifies diagram family from validated Mermaid source header.
 */
export function detectDiagramType(rawSource) {
    const src = String(rawSource || '').trim();
    const m = src.match(ALLOWED_START_RE);
    if (!m) return null;
    const token = m[0].trim().toLowerCase();
    if (token === 'flowchart' || token === 'graph') return 'Flowchart';
    if (token === 'sequencediagram') return 'Sequence Diagram';
    if (token === 'classdiagram') return 'Class Diagram';
    if (token === 'erdiagram') return 'Entity Relationship Diagram';
    if (token.startsWith('statediagram')) return 'State Diagram';
    if (token === 'architecture-beta') return 'Architecture Diagram';
    if (token === 'gitgraph') return 'Git Graph';
    if (token === 'timeline') return 'Timeline';
    if (token === 'gantt') return 'Gantt Chart';
    return 'Diagram';
}

/**
 * Pure-presentation Flowchart layout direction switcher (Section V).
 * Rewrites ONLY the leading `flowchart|graph <DIR>` header; never alters nodes, edges, or semantics.
 */
export function changeFlowchartDirection(rawSource, targetDir) {
    const dir = String(targetDir || '').toUpperCase();
    if (!FLOWCHART_DIRECTIONS.includes(dir)) return null;
    const src = String(rawSource || '');
    const m = src.match(/^(\s*(?:flowchart|graph))(?:\s+(?:TD|TB|LR|RL|BT))?(\s*(?:\r?\n|$))/i);
    if (!m) return null;
    return `${m[1]} ${dir}${m[2]}${src.slice(m[0].length)}`;
}

/**
 * Detects current Flowchart direction (TD / LR / BT / RL) if source is a Flowchart.
 */
export function detectFlowchartDirection(rawSource) {
    const m = String(rawSource || '').match(/^\s*(?:flowchart|graph)\s+(TD|TB|LR|RL|BT)\b/i);
    if (!m) return null;
    const d = m[1].toUpperCase();
    return d === 'TB' ? 'TD' : d;
}

/**
 * Extracts a 1-based line number from Mermaid parser error messages when available.
 */
export function extractMermaidErrorLine(err) {
    const msg = String(err?.message || err || '');
    const m = msg.match(/\bline\s+(\d+)\b/i);
    if (!m) return null;
    const n = Number(m[1]);
    return Number.isFinite(n) && n > 0 ? n : null;
}

/**
 * Estimates node/statement complexity to enforce the 16 GB RAM resource budget cleanly.
 */
export function estimateDiagramNodeCount(rawSource) {
    const lines = String(rawSource || '').split('\n')
        .map(l => l.trim())
        .filter(l => l && !l.startsWith('%%'));
    return Math.max(0, lines.length - 1);
}

/**
 * Strict security & resource validator for Mermaid source BEFORE calling Mermaid parser/renderer.
 */
export function validateMermaidSource(rawSource, options = {}) {
    const src = String(rawSource ?? '').trim();
    if (!src) return { valid: false, reason: 'EMPTY', message: 'Mã nguồn sơ đồ trống.' };
    if (src.length > DIAGRAM_LIMITS.MAX_SOURCE_CHARS) {
        return { valid: false, reason: 'TOO_LARGE', message: `Sơ đồ vượt giới hạn an toàn (${DIAGRAM_LIMITS.MAX_SOURCE_CHARS} ký tự).` };
    }
    if (FORBIDDEN_DIRECTIVE_RE.test(src)) {
        return { valid: false, reason: 'FORBIDDEN_DIRECTIVE', message: 'Sơ đồ chứa chỉ thị cấu hình bảo mật không được phép.' };
    }
    if (FORBIDDEN_CLICK_RE.test(src)) {
        return { valid: false, reason: 'FORBIDDEN_CALLBACK', message: 'Sơ đồ chứa lệnh click/javascript không được phép.' };
    }
    if (/^\s*mindmap\b/i.test(src)) {
        return { valid: false, reason: 'UNSUPPORTED_TYPE', message: 'Mind Map chưa thuộc phạm vi renderer hiện tại.' };
    }
    if (!ALLOWED_START_RE.test(src)) {
        return {
            valid: false,
            reason: 'UNSUPPORTED_TYPE',
            message: 'Loại sơ đồ chưa được hỗ trợ (hỗ trợ: flowchart, sequence, class, ER, state, architecture, gitGraph, timeline, gantt).',
        };
    }
    const maxNodes = options.maxNodes ?? DIAGRAM_LIMITS.MAX_INTERACTIVE_NODES;
    const estNodes = estimateDiagramNodeCount(src);
    if (!options.allowLarge && estNodes > maxNodes) {
        return {
            valid: false,
            reason: 'TOO_MANY_NODES',
            estNodes,
            message: `Sơ đồ có khoảng ${estNodes} dòng/nút (vượt ngưỡng mượt ${maxNodes}). Hãy đơn giản hóa hoặc chọn render thủ công.`,
        };
    }
    return { valid: true, source: src, diagramType: detectDiagramType(src), estNodes };
}

/**
 * Rewrites every `id`, `url(#id)`, `href="#id"`, and `aria-labelledby` inside an SVG DOM tree
 * with a unique instance prefix so multiple SVGs (cards, fullscreen, live preview) NEVER collide in DOM.
 */
function namespaceSvgIds(svgEl, prefix) {
    const idMap = new Map();
    const walkCollect = (node) => {
        if (node.nodeType !== 1) return;
        const oldId = node.getAttribute?.('id');
        if (oldId && !idMap.has(oldId)) {
            idMap.set(oldId, `${prefix}_${oldId}`);
        }
        for (const child of [...(node.childNodes || [])]) walkCollect(child);
    };
    walkCollect(svgEl);
    if (!idMap.size) return;

    const rewriteUrlRefs = (val) => val.replace(/url\(\s*['"]?#([^'")\s]+)['"]?\s*\)/g, (m, refId) => {
        const mapped = idMap.get(refId);
        return mapped ? `url(#${mapped})` : m;
    });

    const walkRewrite = (node) => {
        if (node.nodeType !== 1) return;
        if (node.tagName.toLowerCase() === 'style' && node.textContent) {
            let css = node.textContent;
            for (const [oldId, newId] of idMap.entries()) {
                // Replace Mermaid root selector `#oldId` safely
                if (css.includes(`#${oldId}`)) {
                    css = css.split(`#${oldId}`).join(`#${newId}`);
                }
            }
            node.textContent = css;
        }
        for (const attr of [...(node.attributes || [])]) {
            const name = attr.name.toLowerCase();
            const val = String(attr.value || '');
            if (name === 'id' && idMap.has(val)) {
                node.setAttribute('id', idMap.get(val));
            } else if ((name === 'href' || name === 'xlink:href') && val.startsWith('#')) {
                const refId = val.slice(1);
                if (idMap.has(refId)) node.setAttribute(attr.name, `#${idMap.get(refId)}`);
            } else if (val.includes('url(#') || val.includes('url("#') || val.includes("url('#")) {
                node.setAttribute(attr.name, rewriteUrlRefs(val));
            } else if ((name === 'aria-labelledby' || name === 'aria-describedby') && val.trim()) {
                const mapped = val.split(/\s+/).map(tok => idMap.get(tok) || tok).join(' ');
                node.setAttribute(attr.name, mapped);
            }
        }
        for (const child of [...(node.childNodes || [])]) walkRewrite(child);
    };
    walkRewrite(svgEl);
}

/**
 * Extracts explicit numeric SVG dimensions from `viewBox`, falling back to attributes/defaults.
 */
export function extractSvgDimensions(svgMarkup) {
    const str = String(svgMarkup || '');
    const vb = str.match(/viewBox\s*=\s*["']\s*(-?[\d.]+)[,\s]+(-?[\d.]+)[,\s]+([\d.]+)[,\s]+([\d.]+)\s*["']/i);
    if (vb) {
        const w = Number(vb[3]);
        const h = Number(vb[4]);
        if (Number.isFinite(w) && Number.isFinite(h) && w > 0 && h > 0) {
            return { width: Math.ceil(w), height: Math.ceil(h), minX: Number(vb[1]), minY: Number(vb[2]) };
        }
    }
    const wAttr = str.match(/\bwidth\s*=\s*["']([\d.]+)(?:px)?["']/i);
    const hAttr = str.match(/\bheight\s*=\s*["']([\d.]+)(?:px)?["']/i);
    const width = wAttr ? Math.max(100, Math.ceil(Number(wAttr[1]))) : 800;
    const height = hAttr ? Math.max(80, Math.ceil(Number(hAttr[1]))) : 500;
    return { width, height, minX: 0, minY: 0 };
}

/**
 * Deep SVG Sanitizer (Section XXV): removes dangerous elements, event handlers,
 * unsafe <style> directives, javascript: URLs, and external http(s) resource links,
 * and namespaces internal SVG IDs so multiple diagrams/modals never collide in DOM.
 */
export function sanitizeSvgMarkup(svgMarkup, doc = globalThis.document, options = {}) {
    if (typeof svgMarkup !== 'string' || !svgMarkup.includes('<svg')) return null;
    const uniquePrefix = options.namespaceIds === false ? null : (options.idPrefix || `eds${++svgNamespaceCounter}`);

    if (typeof DOMParser === 'function') {
        const parser = new DOMParser();
        const svgDoc = parser.parseFromString(svgMarkup, 'image/svg+xml');
        const svgEl = svgDoc.documentElement;
        if (!svgEl || svgEl.tagName.toLowerCase() !== 'svg' || svgDoc.querySelector('parsererror')) {
            return null;
        }
        const scrub = (node) => {
            if (node.nodeType !== 1) return;
            const upperTag = node.tagName.toUpperCase();
            if (FORBIDDEN_SVG_TAGS.has(upperTag)) {
                node.remove();
                return;
            }
            if (upperTag === 'STYLE' && node.textContent) {
                if (UNSAFE_CSS_RE.test(node.textContent)) {
                    node.textContent = node.textContent
                        .replace(/@import\b[^;]*;?/gi, '')
                        .replace(/expression\s*\([^)]*\)/gi, '')
                        .replace(/url\s*\(\s*['"]?\s*(?:https?:|\/\/|javascript:|data:text\/html)[^)]*\)/gi, 'none');
                }
            }
            for (const attr of [...node.attributes]) {
                const name = attr.name.toLowerCase();
                const val = String(attr.value || '').trim();
                if (name.startsWith('on')) {
                    node.removeAttribute(attr.name);
                } else if (name === 'href' || name === 'xlink:href') {
                    if (/^(?:javascript:|vbscript:|data:text\/html|https?:\/\/|\/\/)/i.test(val)) {
                        node.removeAttribute(attr.name);
                    }
                } else if (name === 'style' && UNSAFE_CSS_RE.test(val)) {
                    node.removeAttribute(attr.name);
                }
            }
            [...node.childNodes].forEach(scrub);
        };
        scrub(svgEl);
        if (uniquePrefix) {
            namespaceSvgIds(svgEl, uniquePrefix);
        }
        const existingCls = svgEl.getAttribute('class') || '';
        if (!existingCls.includes('assistant-diagram-svg')) {
            svgEl.setAttribute('class', `${existingCls} assistant-diagram-svg`.trim());
        }
        const serialized = typeof XMLSerializer === 'function' ? new XMLSerializer().serializeToString(svgEl) : svgMarkup;
        const imported = typeof doc?.importNode === 'function' ? doc.importNode(svgEl, true) : svgEl;
        return { element: imported, serialized };
    }

    // Headless Node.js fallback sanitizer (string-level defense for unit tests)
    const cleaned = svgMarkup
        .replace(/<(script|foreignObject|iframe|object|embed|audio|video|animate|animateTransform|animateMotion|set)\b[\s\S]*?(?:\/>|<\/\1>)/gi, '')
        .replace(/<(link|meta|base)\b[^>]*\/?>/gi, '')
        .replace(/@import\b[^;]*;?/gi, '')
        .replace(/\son[a-z]+\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi, '')
        .replace(/\s(?:xlink:)?href\s*=\s*(?:"(?:javascript:|vbscript:|data:text\/html|https?:\/\/|\/\/)[^"]*"|'(?:javascript:|vbscript:|data:text\/html|https?:\/\/|\/\/)[^']*')/gi, '');
    return { element: null, serialized: cleaned };
}

/**
 * Escapes untrusted label text so it cannot inject Mermaid directives or break node syntax.
 */
export function escapeMermaidLabel(label) {
    return String(label ?? '')
        .replace(/[\r\n]+/g, ' ')
        .replace(/"/g, "'")
        .replace(/[`<>]/g, '')
        .replace(/%%/g, '')
        .trim()
        .slice(0, 140);
}

function isSafeNodeId(id) {
    return typeof id === 'string' && /^[A-Za-z][A-Za-z0-9_]{0,39}$/.test(id);
}

/**
 * Local Deterministic Structured JSON -> Mermaid DSL Generator (0 OpenAI calls).
 * Never fabricates nodes/edges; validates node IDs and edge references strictly.
 */
export function jsonToMermaid(input) {
    let spec = input;
    if (typeof input === 'string') {
        const trimmed = input.trim();
        if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null;
        try {
            spec = JSON.parse(trimmed, (k, v) => (FORBIDDEN_KEYS.has(k) ? undefined : v));
        } catch {
            return null;
        }
    }
    if (!spec || typeof spec !== 'object' || Array.isArray(spec)) return null;

    const kind = String(spec.type || '').toLowerCase();

    if (kind === 'flowchart' || kind === 'graph') {
        const dir = ['TD', 'TB', 'LR', 'RL', 'BT'].includes(String(spec.direction || 'TD').toUpperCase())
            ? String(spec.direction || 'TD').toUpperCase()
            : 'TD';
        const nodes = Array.isArray(spec.nodes) ? spec.nodes : [];
        const edges = Array.isArray(spec.edges) ? spec.edges : [];
        if (!nodes.length || nodes.length > DIAGRAM_LIMITS.MAX_INTERACTIVE_NODES) return null;

        const validIds = new Set();
        const lines = [`flowchart ${dir}`];
        for (const n of nodes) {
            if (!isSafeNodeId(n?.id)) return null;
            validIds.add(n.id);
            const lbl = escapeMermaidLabel(n.label || n.id);
            const shape = String(n.shape || 'rect').toLowerCase();
            if (shape === 'diamond' || shape === 'decision') lines.push(`    ${n.id}{"${lbl}"}`);
            else if (shape === 'round' || shape === 'stadium') lines.push(`    ${n.id}(["${lbl}"])`);
            else if (shape === 'database' || shape === 'cylinder') lines.push(`    ${n.id}[("${lbl}")]`);
            else lines.push(`    ${n.id}["${lbl}"]`);
        }
        for (const e of edges) {
            if (!validIds.has(e?.from) || !validIds.has(e?.to)) return null;
            const elbl = e.label ? escapeMermaidLabel(e.label) : '';
            const arrow = e.style === 'dashed' || e.dashed ? '-.->' : '-->';
            lines.push(elbl ? `    ${e.from} ${arrow}|"${elbl}"| ${e.to}` : `    ${e.from} ${arrow} ${e.to}`);
        }
        return lines.join('\n');
    }

    if (kind === 'sequence') {
        const participants = Array.isArray(spec.participants) ? spec.participants : [];
        const messages = Array.isArray(spec.messages) ? spec.messages : [];
        if (!messages.length) return null;
        const lines = ['sequenceDiagram'];
        for (const p of participants) {
            if (!isSafeNodeId(p?.id)) return null;
            lines.push(`    participant ${p.id} as ${escapeMermaidLabel(p.label || p.id)}`);
        }
        for (const m of messages) {
            if (!isSafeNodeId(m?.from) || !isSafeNodeId(m?.to)) return null;
            const arrow = m.dashed || m.style === 'dashed' ? '-->>' : '->>';
            lines.push(`    ${m.from}${arrow}${m.to}: ${escapeMermaidLabel(m.label || m.text || '')}`);
        }
        return lines.join('\n');
    }

    if (kind === 'er' || kind === 'erd') {
        const entities = Array.isArray(spec.entities) ? spec.entities : [];
        const relations = Array.isArray(spec.relations) ? spec.relations : [];
        if (!entities.length) return null;
        const entitySet = new Set();
        const lines = ['erDiagram'];
        for (const ent of entities) {
            if (!isSafeNodeId(ent?.name)) return null;
            entitySet.add(ent.name);
            lines.push(`    ${ent.name} {`);
            for (const f of (ent.fields || [])) {
                const fType = String(f?.type || 'varchar').replace(/[^A-Za-z0-9_]/g, '') || 'varchar';
                const fName = String(f?.name || 'col').replace(/[^A-Za-z0-9_]/g, '') || 'col';
                const fKey = ['PK', 'FK', 'UK'].includes(String(f?.key || '').toUpperCase()) ? ` ${String(f.key).toUpperCase()}` : '';
                lines.push(`        ${fType} ${fName}${fKey}`);
            }
            lines.push('    }');
        }
        const allowedCard = new Set(['||--o{', '||--|{', '}o--o{', '||--||', '}o--||']);
        for (const r of relations) {
            if (!entitySet.has(r?.from) || !entitySet.has(r?.to)) return null;
            const card = allowedCard.has(r.cardinality) ? r.cardinality : '||--o{';
            lines.push(`    ${r.from} ${card} ${r.to} : "${escapeMermaidLabel(r.label || 'rel')}"`);
        }
        return lines.join('\n');
    }

    if (kind === 'state') {
        const transitions = Array.isArray(spec.transitions) ? spec.transitions : [];
        if (!transitions.length) return null;
        const lines = ['stateDiagram-v2'];
        for (const t of transitions) {
            const from = t?.from === '[*]' ? '[*]' : (isSafeNodeId(t?.from) ? t.from : null);
            const to = t?.to === '[*]' ? '[*]' : (isSafeNodeId(t?.to) ? t.to : null);
            if (!from || !to) return null;
            const lbl = t.label ? ` : ${escapeMermaidLabel(t.label)}` : '';
            lines.push(`    ${from} --> ${to}${lbl}`);
        }
        return lines.join('\n');
    }

    return null;
}

/**
 * EduRepo Verified Workflow & Architecture Diagram Templates (strictly verified from EduRepo codebase).
 */
export const EDUREPO_DIAGRAM_TEMPLATES = Object.freeze({
    auth: {
        title: 'Luồng Xác thực & Phân quyền EduRepo',
        source: [
            'flowchart TD',
            '    Start(["Người dùng"]) --> Register["Đăng ký tài khoản"]',
            '    Register --> Otp["Xác thực OTP qua Gmail (Pepper Hash)"]',
            '    Otp --> Login["Đăng nhập (Spring Security 7 + Brute-Force Lock)"]',
            '    Login --> Rbac{"Kiểm tra vai trò RBAC"}',
            '    Rbac -->|"USER"| UserScope["Tra cứu & Hỏi đáp công khai"]',
            '    Rbac -->|"SUBMITTER"| SubScope["Nộp & Cập nhật học liệu"]',
            '    Rbac -->|"REVIEWER"| RevScope["Hàng chờ kiểm duyệt & Rubric"]',
            '    Rbac -->|"ADMIN"| AdmScope["Quản trị hệ thống & Chỉ mục RAG"]',
        ].join('\n'),
    },
    document_workflow: {
        title: 'Vòng đời Kiểm duyệt Học liệu EduRepo',
        source: [
            'stateDiagram-v2',
            '    [*] --> DRAFT : Tạo tài liệu',
            '    DRAFT --> SUBMITTED : Người nộp gửi duyệt',
            '    SUBMITTED --> UNDER_REVIEW : Reviewer tiếp nhận (AI Rubric chỉ hỗ trợ nhận xét)',
            '    UNDER_REVIEW --> REVISION_REQUIRED : Yêu cầu chỉnh sửa',
            '    REVISION_REQUIRED --> RESUBMITTED : Nộp lại phiên bản mới',
            '    RESUBMITTED --> UNDER_REVIEW : Duyệt lại',
            '    UNDER_REVIEW --> APPROVED : Reviewer / Admin phê duyệt',
            '    UNDER_REVIEW --> REJECTED : Từ chối',
            '    APPROVED --> PUBLISHED : Công bố & Lập chỉ mục RAG',
        ].join('\n'),
    },
    ai_rag: {
        title: 'Kiến trúc EduRepo Hybrid RAG & Citation Pipeline',
        source: [
            'flowchart TD',
            '    Q(["Câu hỏi người dùng"]) --> Router["AssistantQueryRouter"]',
            '    Router -->|"FAQ / Catalog / MCP"| DB[("MySQL 8 (0 OpenAI call)")]',
            '    Router -->|"RAG chuyên sâu"| Resolve["ConversationalQueryResolver"]',
            '    Resolve --> Hybrid["Hybrid Retrieval (70% Semantic / 30% Keyword)"]',
            '    Hybrid --> Rerank["Reranking (Python AI / Local)"]',
            '    Rerank --> Select["Context Budget Selection (<= 10 chunks)"]',
            '    Select --> Gen["OpenAI / Local Extractive Synthesis"]',
            '    Gen --> Cite["CitationValidationService"]',
            '    Cite --> Out(["Câu trả lời có trích dẫn [1]..[n]"])',
        ].join('\n'),
    },
    ai_memory: {
        title: 'Luồng Cache & Bộ nhớ Hội thoại (HRAM)',
        source: [
            'flowchart TD',
            '    Req(["Truy vấn mới"]) --> Exact{"Exact Cache Hit?"}',
            '    Exact -->|"Có"| ReturnCache(["Trả kết quả Cache (0 API)"])',
            '    Exact -->|"Không"| Semantic{"Semantic Cache Hit?"}',
            '    Semantic -->|"Có"| ReturnCache',
            '    Semantic -->|"Không"| Hram["Truy xuất HRAM & Lịch sử hội thoại"]',
            '    Hram --> Validate["Kiểm tra quyền & tính hợp lệ bộ nhớ"]',
            '    Validate --> Pipeline["Chạy RAG / Synthesis & Lưu Cache"]',
        ].join('\n'),
    },
    system_architecture: {
        title: 'Kiến trúc Lai Java + Python EduRepo (16 GB RAM)',
        source: [
            'flowchart LR',
            '    Client["Trình duyệt (Thymeleaf + Vanilla JS)"] --> Spring["Spring Boot 4 + Spring Security 7"]',
            '    Spring --> JPA["Spring Data JPA / Hibernate"]',
            '    JPA --> MySQL[("MySQL 8.0 + Flyway")]',
            '    Spring --> Disk[("Kho tệp cục bộ (PDF/DOCX/TXT)")]',
            '    Spring --> PyAI["Python FastAPI AI Service (Embedding/Rerank/Chunk/OCR/Whisper)"]',
            '    Spring --> OpenAI["OpenAI API (Tổng hợp nâng cao)"]',
        ].join('\n'),
    },
    erd_core: {
        title: 'Sơ đồ ERD Lõi Học liệu & Chatbot (Schema minh họa — không chứa mật khẩu/token)',
        source: [
            'erDiagram',
            '    USERS ||--o{ DOCUMENTS : submits',
            '    CATEGORIES ||--o{ DOCUMENTS : classifies',
            '    DOCUMENTS ||--o{ DOCUMENT_VERSIONS : has',
            '    DOCUMENTS ||--o{ DOCUMENT_REVIEWS : receives',
            '    USERS ||--o{ ASSISTANT_SESSIONS : owns',
            '    ASSISTANT_SESSIONS ||--o{ ASSISTANT_MESSAGES : contains',
            '    DOCUMENTS {',
            '        bigint id PK',
            '        varchar title',
            '        varchar status',
            '        bigint category_id FK',
            '    }',
            '    DOCUMENT_VERSIONS {',
            '        bigint id PK',
            '        bigint document_id FK',
            '        varchar sha256_hash',
            '    }',
        ].join('\n'),
    },
});

export function getEduRepoDiagramTemplate(name) {
    return EDUREPO_DIAGRAM_TEMPLATES[String(name || '').toLowerCase()] || null;
}

/**
 * Table-to-Diagram Bridge:
 * Recognizes ONLY tables with explicit Source + Target columns (never guesses from arbitrary prose).
 */
const SOURCE_COL_RE = /^(?:source|from|nguồn|từ|bắt đầu|node nguồn)$/i;
const TARGET_COL_RE = /^(?:target|to|đích|đến|tới|kết thúc|node đích)$/i;
const REL_COL_RE = /^(?:relationship|relation|label|quan hệ|nhãn|mô tả kết nối)$/i;

export function analyzeTableForDiagram(headers, rows) {
    if (!Array.isArray(headers) || !Array.isArray(rows) || headers.length < 2 || rows.length < 1) {
        return { diagrammable: false };
    }
    const srcIdx = headers.findIndex(h => SOURCE_COL_RE.test(String(h || '').trim()));
    const tgtIdx = headers.findIndex(h => TARGET_COL_RE.test(String(h || '').trim()));
    if (srcIdx === -1 || tgtIdx === -1 || srcIdx === tgtIdx) {
        return { diagrammable: false };
    }
    const relIdx = headers.findIndex((h, i) => i !== srcIdx && i !== tgtIdx && REL_COL_RE.test(String(h || '').trim()));
    return { diagrammable: true, srcIdx, tgtIdx, relIdx };
}

export function buildMermaidFromTable(headers, rows) {
    const info = analyzeTableForDiagram(headers, rows);
    if (!info.diagrammable) return null;
    const idMap = new Map();
    const nodes = [];
    const edges = [];
    const getOrCreate = (label) => {
        const clean = String(label ?? '').trim();
        if (!clean) return null;
        if (idMap.has(clean)) return idMap.get(clean);
        const id = `N${nodes.length + 1}`;
        idMap.set(clean, id);
        nodes.push({ id, label: clean });
        return id;
    };
    for (const r of rows.slice(0, DIAGRAM_LIMITS.MAX_INTERACTIVE_NODES)) {
        const fromId = getOrCreate(r[info.srcIdx]);
        const toId = getOrCreate(r[info.tgtIdx]);
        if (!fromId || !toId) continue;
        const label = info.relIdx >= 0 ? String(r[info.relIdx] ?? '').trim() : '';
        edges.push({ from: fromId, to: toId, label });
    }
    if (!edges.length) return null;
    return jsonToMermaid({ type: 'flowchart', direction: 'LR', nodes, edges });
}

/**
 * Safe Structural Interactive Node Highlighting (Section XIII):
 * Operates strictly on Mermaid's native SVG node & edge structural identifiers — zero untrusted callbacks,
 * zero guessing by label text, securityLevel remains 'strict'.
 */
export function attachSafeNodeInteraction(svgEl, viewportEl) {
    if (!svgEl || typeof svgEl.querySelectorAll !== 'function') return () => {};
    const nodeEls = [...svgEl.querySelectorAll('g.node')];
    if (!nodeEls.length) return () => {};

    // Extract canonical Mermaid logical node ID from `flowchart-<NodeId>-<index>` or `data-id`
    const extractLogicalId = (el) => {
        const dataId = el.getAttribute?.('data-id');
        if (dataId) return dataId;
        const rawId = el.getAttribute?.('id') || '';
        const m = rawId.match(/flowchart-([A-Za-z0-9_]+)-\d+$/);
        return m ? m[1] : null;
    };

    const nodesById = new Map();
    for (const nEl of nodeEls) {
        const lid = extractLogicalId(nEl);
        if (lid) {
            nodesById.set(lid, nEl);
            nEl.setAttribute('data-er-node-id', lid);
            nEl.classList?.add?.('er-diagram-node');
        }
    }
    if (!nodesById.size) return () => {};

    // Collect explicit Mermaid structural edges (Mermaid 12.4.1 encodes `LS-<from>` / `LE-<to>` or `L_<from>_<to>_<idx>`)
    const edgeEls = [...svgEl.querySelectorAll('.edgePath, path.flowchart-link')];
    const edgeLinks = [];
    for (const eEl of edgeEls) {
        const cls = eEl.getAttribute?.('class') || '';
        const eid = eEl.getAttribute?.('id') || '';
        let from = null;
        let to = null;
        const ls = cls.match(/\bLS-([A-Za-z0-9_]+)\b/);
        const le = cls.match(/\bLE-([A-Za-z0-9_]+)\b/);
        if (ls && le) {
            from = ls[1];
            to = le[1];
        } else {
            const lid = eid.match(/(?:^|_)L_([A-Za-z0-9_]+)_([A-Za-z0-9_]+)_\d+$/);
            if (lid && nodesById.has(lid[1]) && nodesById.has(lid[2])) {
                from = lid[1];
                to = lid[2];
            }
        }
        if (from && to && nodesById.has(from) && nodesById.has(to)) {
            edgeLinks.push({ el: eEl, from, to });
        }
    }

    let selectedId = null;

    const clearSelection = () => {
        selectedId = null;
        svgEl.classList?.remove?.('has-node-selection');
        for (const nEl of nodesById.values()) {
            nEl.classList?.remove?.('is-node-selected', 'is-node-related', 'is-dimmed');
        }
        for (const link of edgeLinks) {
            link.el.classList?.remove?.('is-edge-related', 'is-dimmed');
        }
    };

    const selectNode = (targetId) => {
        if (selectedId === targetId) {
            clearSelection();
            return;
        }
        clearSelection();
        selectedId = targetId;
        svgEl.classList?.add?.('has-node-selection');
        const relatedNodes = new Set([targetId]);

        for (const link of edgeLinks) {
            if (link.from === targetId || link.to === targetId) {
                link.el.classList?.add?.('is-edge-related');
                relatedNodes.add(link.from);
                relatedNodes.add(link.to);
            } else {
                link.el.classList?.add?.('is-dimmed');
            }
        }
        for (const [id, nEl] of nodesById.entries()) {
            if (id === targetId) nEl.classList?.add?.('is-node-selected');
            else if (relatedNodes.has(id)) nEl.classList?.add?.('is-node-related');
            else nEl.classList?.add?.('is-dimmed');
        }
    };

    const onSvgClick = (e) => {
        const nodeEl = e?.target?.closest?.('g.node[data-er-node-id]');
        if (nodeEl) {
            e.stopPropagation?.();
            selectNode(nodeEl.getAttribute('data-er-node-id'));
        } else if (selectedId) {
            clearSelection();
        }
    };

    const onKeyDown = (e) => {
        if (e.key === 'Escape' && selectedId) clearSelection();
    };

    svgEl.addEventListener('click', onSvgClick);
    viewportEl?.addEventListener?.('click', (e) => {
        if (selectedId && !e?.target?.closest?.('g.node[data-er-node-id]')) clearSelection();
    });
    globalThis.document?.addEventListener?.('keydown', onKeyDown);

    return () => {
        clearSelection();
        svgEl.removeEventListener?.('click', onSvgClick);
        globalThis.document?.removeEventListener?.('keydown', onKeyDown);
    };
}

/**
 * Intelligent Zoom (25%-400%) & Clamped Pan Controller (Sections X, XI, XII):
 * - Pointer-anchored Ctrl/Cmd+Wheel zoom without hijacking normal vertical scrolling
 * - Clamped pan bounds so diagram can never be lost completely off-screen
 * - Safe pointer release on pointerup / pointercancel / lostpointercapture / window blur
 * - Updates disabled state on zoom controls at 25% / 400% limits
 */
function attachZoomPan(viewportEl, stageEl, zoomLabelEl, { onZoomChange = null } = {}) {
    let scale = 1;
    let tx = 0;
    let ty = 0;
    let dragging = false;
    let pointerId = null;
    let startX = 0;
    let startY = 0;

    const clampPan = () => {
        const vw = viewportEl?.clientWidth || 640;
        const vh = viewportEl?.clientHeight || 360;
        const maxOffsetX = Math.max(vw * 0.65, (vw * scale) * 0.55);
        const maxOffsetY = Math.max(vh * 0.65, (vh * scale) * 0.55);
        tx = Math.max(-maxOffsetX, Math.min(maxOffsetX, tx));
        ty = Math.max(-maxOffsetY, Math.min(maxOffsetY, ty));
    };

    const applyTransform = () => {
        clampPan();
        if (stageEl.style) {
            stageEl.style.transform = `translate3d(${Math.round(tx)}px, ${Math.round(ty)}px, 0) scale(${scale})`;
        }
        if (zoomLabelEl) zoomLabelEl.textContent = `${Math.round(scale * 100)}%`;
        onZoomChange?.(scale);
    };

    const stopDrag = () => {
        if (!dragging) return;
        dragging = false;
        if (pointerId !== null && typeof viewportEl.releasePointerCapture === 'function') {
            try { viewportEl.releasePointerCapture(pointerId); } catch {}
        }
        pointerId = null;
        viewportEl.classList?.remove?.('is-grabbing');
    };

    const onPointerDown = (e) => {
        if (e.button !== undefined && e.button !== 0) return;
        // Let clicks directly on selectable diagram nodes pass cleanly without immediate drag jitter
        dragging = true;
        pointerId = e.pointerId ?? null;
        startX = (e.clientX || 0) - tx;
        startY = (e.clientY || 0) - ty;
        viewportEl.classList?.add?.('is-grabbing');
        if (pointerId !== null && typeof viewportEl.setPointerCapture === 'function') {
            try { viewportEl.setPointerCapture(pointerId); } catch {}
        }
    };

    const onPointerMove = (e) => {
        if (!dragging) return;
        tx = (e.clientX || 0) - startX;
        ty = (e.clientY || 0) - startY;
        applyTransform();
    };

    const onWheel = (e) => {
        if (!e.ctrlKey && !e.metaKey) return; // Never hijack normal chatbot scrolling!
        e.preventDefault();
        const prevScale = scale;
        const delta = e.deltaY < 0 ? DIAGRAM_LIMITS.ZOOM_STEP : -DIAGRAM_LIMITS.ZOOM_STEP;
        const nextScale = Math.max(DIAGRAM_LIMITS.MIN_ZOOM, Math.min(DIAGRAM_LIMITS.MAX_ZOOM, Number((scale + delta).toFixed(2))));
        if (nextScale === prevScale) return;

        // Pointer-anchored zoom adjustment around viewport center
        if (typeof viewportEl.getBoundingClientRect === 'function' && Number.isFinite(e.clientX) && Number.isFinite(e.clientY)) {
            const rect = viewportEl.getBoundingClientRect();
            const cx = e.clientX - (rect.left + rect.width / 2);
            const cy = e.clientY - (rect.top + rect.height / 2);
            const ratio = nextScale / prevScale;
            tx = cx - (cx - tx) * ratio;
            ty = cy - (cy - ty) * ratio;
        }
        scale = nextScale;
        applyTransform();
    };

    const onBlur = () => stopDrag();

    viewportEl.addEventListener('pointerdown', onPointerDown);
    viewportEl.addEventListener('pointermove', onPointerMove);
    viewportEl.addEventListener('pointerup', stopDrag);
    viewportEl.addEventListener('pointercancel', stopDrag);
    viewportEl.addEventListener('lostpointercapture', stopDrag);
    viewportEl.addEventListener('wheel', onWheel, { passive: false });
    globalThis.window?.addEventListener?.('blur', onBlur);

    applyTransform();

    return {
        zoomIn() {
            scale = Math.min(DIAGRAM_LIMITS.MAX_ZOOM, Number((scale + DIAGRAM_LIMITS.ZOOM_STEP).toFixed(2)));
            applyTransform();
        },
        zoomOut() {
            scale = Math.max(DIAGRAM_LIMITS.MIN_ZOOM, Number((scale - DIAGRAM_LIMITS.ZOOM_STEP).toFixed(2)));
            applyTransform();
        },
        reset() {
            scale = 1; tx = 0; ty = 0;
            applyTransform();
        },
        actualSize() {
            scale = 1; tx = 0; ty = 0;
            applyTransform();
        },
        fit() {
            const svg = stageEl.querySelector?.('svg');
            if (svg && viewportEl.clientWidth > 0 && typeof svg.getBoundingClientRect === 'function') {
                const svgRect = svg.getBoundingClientRect();
                const unscaledW = svgRect.width / Math.max(0.01, scale);
                const unscaledH = svgRect.height / Math.max(0.01, scale);
                if (unscaledW > 0 && unscaledH > 0) {
                    const ratio = Math.min(
                        (viewportEl.clientWidth - 32) / unscaledW,
                        (viewportEl.clientHeight - 32) / unscaledH,
                        1.75
                    );
                    scale = Math.max(DIAGRAM_LIMITS.MIN_ZOOM, Math.min(DIAGRAM_LIMITS.MAX_ZOOM, Number(ratio.toFixed(2))));
                    tx = 0; ty = 0;
                    applyTransform();
                    return;
                }
            }
            this.reset();
        },
        getState() { return { scale, tx, ty }; },
        dispose() {
            stopDrag();
            viewportEl.removeEventListener?.('pointerdown', onPointerDown);
            viewportEl.removeEventListener?.('pointermove', onPointerMove);
            viewportEl.removeEventListener?.('pointerup', stopDrag);
            viewportEl.removeEventListener?.('pointercancel', stopDrag);
            viewportEl.removeEventListener?.('lostpointercapture', stopDrag);
            viewportEl.removeEventListener?.('wheel', onWheel);
            globalThis.window?.removeEventListener?.('blur', onBlur);
        },
    };
}

function triggerDownload(doc, blobOrDataUrl, filename) {
    if (typeof blobOrDataUrl === 'string' && blobOrDataUrl.startsWith('data:')) {
        const a = doc.createElement('a');
        a.href = blobOrDataUrl;
        a.download = filename;
        doc.body?.appendChild?.(a);
        a.click?.();
        a.remove?.();
        return true;
    }
    if (typeof Blob === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return false;
    const blob = blobOrDataUrl instanceof Blob ? blobOrDataUrl : new Blob([blobOrDataUrl], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = doc.createElement('a');
    a.href = url;
    a.download = filename;
    doc.body?.appendChild?.(a);
    a.click?.();
    a.remove?.();
    setTimeout(() => { try { URL.revokeObjectURL(url); } catch {} }, 1000);
    return true;
}

/**
 * Prepares a standalone, crisp, ViewBox-normalized SVG markup string for SVG/PNG export:
 * guarantees explicit numeric width/height (preventing 300x150 collapsed PNGs!) and xmlns.
 */
export function buildStandaloneExportSvg(serializedSvg) {
    const dims = extractSvgDimensions(serializedSvg);
    let out = String(serializedSvg || '');
    if (!/\bxmlns\s*=/i.test(out)) {
        out = out.replace(/<svg\b/i, '<svg xmlns="http://www.w3.org/2000/svg"');
    }
    // Replace percentage width/height on root <svg ...> with exact numeric viewBox dimensions
    out = out.replace(/<svg\b([^>]*)>/i, (_full, attrs) => {
        let nextAttrs = attrs
            .replace(/\s+width\s*=\s*["'][^"']*["']/gi, '')
            .replace(/\s+height\s*=\s*["'][^"']*["']/gi, '');
        return `<svg${nextAttrs} width="${dims.width}" height="${dims.height}">`;
    });
    return { svg: out, width: dims.width, height: dims.height };
}

/**
 * Exports sanitized SVG to bounded high-DPI PNG (1x / 2x / 3x, <= 4096px) locally via Canvas (0 external services).
 * Uses exact viewBox dimensions + clean 24px margin so exported diagrams are never cropped or tiny.
 */
export function exportSvgToPng(doc, serializedSvg, filename = 'edurepo-diagram.png', pixelRatio = 2) {
    if (typeof Image === 'undefined' || typeof Blob === 'undefined' || typeof URL?.createObjectURL !== 'function') {
        return Promise.resolve(false);
    }
    const { svg: exportSvg, width: vbW, height: vbH } = buildStandaloneExportSvg(serializedSvg);
    const safeRatio = Math.max(1, Math.min(3, Number(pixelRatio) || 2));
    const pad = 24;

    return new Promise((resolve) => {
        const svgBlob = new Blob([exportSvg], { type: 'image/svg+xml;charset=utf-8' });
        const url = URL.createObjectURL(svgBlob);
        const img = new Image();
        img.onload = () => {
            try {
                const rawW = Math.max(100, vbW || img.naturalWidth || 800);
                const rawH = Math.max(80, vbH || img.naturalHeight || 500);
                const totalW = rawW + pad * 2;
                const totalH = rawH + pad * 2;
                const scale = Math.min(safeRatio, DIAGRAM_LIMITS.MAX_PNG_DIMENSION / Math.max(totalW, totalH));
                const canvas = doc.createElement('canvas');
                canvas.width = Math.max(1, Math.round(totalW * scale));
                canvas.height = Math.max(1, Math.round(totalH * scale));
                const ctx = canvas.getContext('2d');
                ctx.fillStyle = '#ffffff';
                ctx.fillRect(0, 0, canvas.width, canvas.height);
                ctx.scale(scale, scale);
                ctx.drawImage(img, pad, pad, rawW, rawH);
                const pngUrl = canvas.toDataURL('image/png');
                triggerDownload(doc, pngUrl, filename);
                resolve(true);
            } catch {
                resolve(false);
            } finally {
                try { URL.revokeObjectURL(url); } catch {}
            }
        };
        img.onerror = () => {
            try { URL.revokeObjectURL(url); } catch {}
            resolve(false);
        };
        img.src = url;
    });
}

async function renderMermaidSourceToSanitizedSvg(doc, source, { bypassCache = false } = {}) {
    const check = validateMermaidSource(source);
    if (!check.valid) return { ok: false, reason: check.reason, message: check.message, errorLine: null };

    // Fast LRU Cache Hit (< 1ms, re-namespaced per mount so zero duplicate SVG IDs!)
    if (!bypassCache) {
        const cached = cacheGetSvg(check.source);
        if (cached) {
            const mounted = sanitizeSvgMarkup(cached.serialized, doc);
            if (mounted) {
                return { ok: true, element: mounted.element, serialized: mounted.serialized, diagramType: cached.diagramType, fromCache: true };
            }
        }
    }

    const mermaid = await loadMermaidLibrary(doc);
    if (!mermaid || typeof mermaid.render !== 'function') {
        return { ok: false, reason: 'MERMAID_UNAVAILABLE', message: 'Thư viện Mermaid chưa sẵn sàng.', errorLine: null };
    }

    return enqueueMermaidRender(async () => {
        const diagramId = `edurepo-mmd-${Date.now()}-${++renderCounter}`;
        try {
            const rendered = await mermaid.render(diagramId, check.source);
            const svgMarkup = typeof rendered === 'string' ? rendered : rendered?.svg;
            const sanitized = sanitizeSvgMarkup(svgMarkup, doc);
            if (!sanitized) {
                return { ok: false, reason: 'SVG_INVALID', message: 'Không thể làm sạch SVG đầu ra.', errorLine: null };
            }
            cacheSetSvg(check.source, { serialized: sanitized.serialized, diagramType: check.diagramType });
            return { ok: true, element: sanitized.element, serialized: sanitized.serialized, diagramType: check.diagramType, fromCache: false };
        } catch (err) {
            doc.getElementById?.(diagramId)?.remove?.();
            const errorLine = extractMermaidErrorLine(err);
            return {
                ok: false,
                reason: 'SYNTAX_ERROR',
                errorLine,
                message: err?.message || 'Cú pháp sơ đồ Mermaid chưa hợp lệ.',
            };
        }
    });
}

/**
 * Fullscreen Diagram Viewer Modal (via unified assistant-modal-manager.js).
 * Re-namespaces SVG IDs so zero duplicate IDs ever collide with the underlying card SVG.
 */
function openDiagramFullscreenModal(doc, stateObj, triggerBtn) {
    if (!doc.body || typeof doc.body.appendChild !== 'function') return false;

    const modal = doc.createElement('div');
    modal.id = 'edurepo-diagram-fullscreen-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', `Xem sơ đồ toàn màn hình: ${stateObj.diagramType || 'Mermaid'}`);

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-table-modal-dialog';

    const head = doc.createElement('div');
    head.className = 'assistant-table-modal-head';
    const title = doc.createElement('span');
    title.className = 'assistant-table-modal-title';
    title.textContent = stateObj.title || stateObj.diagramType || 'Sơ đồ Mermaid';

    const headControls = doc.createElement('div');
    headControls.className = 'assistant-diagram-modal-controls';
    const mkBtn = (label, tip, fn, icon = null) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-table-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        if (icon) decorateButtonIcon(doc, b, icon, label);
        b.addEventListener('click', fn);
        return b;
    };

    const zoomLbl = doc.createElement('span');
    zoomLbl.className = 'assistant-diagram-zoom-badge';
    zoomLbl.textContent = '100%';

    const viewport = doc.createElement('div');
    viewport.className = 'assistant-diagram-viewport is-fullscreen';
    const stage = doc.createElement('div');
    stage.className = 'assistant-diagram-stage';
    let cleanupNodeInt = null;
    if (stateObj.lastSerializedSvg) {
        const san = sanitizeSvgMarkup(stateObj.lastSerializedSvg, doc);
        if (san?.element) {
            stage.append(san.element);
            cleanupNodeInt = attachSafeNodeInteraction(san.element, viewport);
        }
    }
    viewport.append(stage);

    const zoomOutBtn = mkBtn('', 'Thu nhỏ sơ đồ', () => zp.zoomOut(), 'zoomOut');
    const zoomInBtn = mkBtn('', 'Phóng to sơ đồ', () => zp.zoomIn(), 'zoomIn');

    const zp = attachZoomPan(viewport, stage, zoomLbl, {
        onZoomChange: (sc) => {
            zoomOutBtn.disabled = sc <= DIAGRAM_LIMITS.MIN_ZOOM + 0.001;
            zoomInBtn.disabled = sc >= DIAGRAM_LIMITS.MAX_ZOOM - 0.001;
        },
    });

    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng chế độ toàn màn hình sơ đồ');
    closeBtn.addEventListener('click', closeActiveRichModal);

    headControls.append(
        zoomOutBtn,
        zoomLbl,
        zoomInBtn,
        mkBtn('Vừa khung', 'Căn chỉnh sơ đồ vừa khung nhìn', () => zp.fit(), 'fit'),
        mkBtn('100%', 'Khôi phục góc nhìn 100%', () => zp.reset()),
        closeBtn
    );
    head.append(title, headControls);

    dialog.append(head, viewport);
    modal.append(dialog);

    return openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
        onClose: () => {
            cleanupNodeInt?.();
            zp.dispose();
        },
    });
}

/**
 * Split-View Monaco Diagram Editor + Debounced Live Preview + Diff Compare + Error Line Markers (Sections XV & XVI).
 * Never mutates `stateObj.lastSerializedSvg` or `stateObj.editedSource` until user clicks "Áp dụng".
 */
export function openDiagramEditorModal(doc, stateObj, { triggerBtn = null, onApply = null } = {}) {
    if (!doc.body || typeof doc.body.appendChild !== 'function') return false;

    const modal = doc.createElement('div');
    modal.id = 'edurepo-diagram-editor-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', 'Trình chỉnh sửa sơ đồ Mermaid');

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-code-modal-dialog';

    const head = doc.createElement('div');
    head.className = 'assistant-table-modal-head';
    const titleEl = doc.createElement('span');
    titleEl.className = 'assistant-table-modal-title';
    titleEl.textContent = `Chỉnh sửa sơ đồ (${stateObj.diagramType || 'Mermaid'}) · Live Preview`;
    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng trình chỉnh sửa sơ đồ (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng trình chỉnh sửa sơ đồ');
    closeBtn.addEventListener('click', closeActiveRichModal);
    head.append(titleEl, closeBtn);

    const bar = doc.createElement('div');
    bar.className = 'assistant-code-modal-bar';

    // Responsive Mobile Tab Switcher (Code vs Live Preview on <= 768px)
    const mobileTabs = doc.createElement('div');
    mobileTabs.className = 'assistant-diagram-split-tabs';
    mobileTabs.setAttribute('role', 'tablist');

    const split = doc.createElement('div');
    split.className = 'assistant-diagram-split';
    split.setAttribute('data-mobile-pane', 'editor');

    const leftPane = doc.createElement('div');
    leftPane.className = 'assistant-diagram-editor-pane';
    const rightPane = doc.createElement('div');
    rightPane.className = 'assistant-diagram-preview-pane';

    const previewStatus = doc.createElement('div');
    previewStatus.className = 'assistant-diagram-preview-status';
    previewStatus.setAttribute('role', 'status');
    previewStatus.textContent = 'Live Preview cục bộ (0 OpenAI call)';
    const previewStage = doc.createElement('div');
    previewStage.className = 'assistant-diagram-preview-stage';
    // Keep preview SVG strictly local to modal so Escape/Cancel NEVER mutates card state!
    let localPreviewSerialized = stateObj.lastSerializedSvg || '';
    if (localPreviewSerialized) {
        const san = sanitizeSvgMarkup(localPreviewSerialized, doc);
        if (san?.element) previewStage.append(san.element);
    }
    rightPane.append(previewStatus, previewStage);

    let draftCode = stateObj.editedSource;
    let previewGen = 0;
    let debounceTimer = null;
    let modalClosed = false;
    let monacoApi = null;
    let monacoEditor = null;
    let monacoModel = null;
    let monacoSub = null;
    let resizeObs = null;
    let fallbackTa = null;
    let showingDiff = false;

    const setEditorMarkers = (lineNum, message) => {
        if (!monacoApi?.editor || !monacoModel) return;
        try {
            if (!lineNum) {
                monacoApi.editor.setModelMarkers(monacoModel, 'edurepo-mermaid', []);
            } else {
                const maxLine = Math.max(1, monacoModel.getLineCount());
                const safeLine = Math.min(Math.max(1, lineNum), maxLine);
                monacoApi.editor.setModelMarkers(monacoModel, 'edurepo-mermaid', [{
                    severity: monacoApi.MarkerSeverity?.Error ?? 8,
                    message: String(message || 'Lỗi cú pháp Mermaid'),
                    startLineNumber: safeLine,
                    startColumn: 1,
                    endLineNumber: safeLine,
                    endColumn: monacoModel.getLineMaxColumn(safeLine),
                }]);
            }
        } catch {}
    };

    const runPreview = async (codeText) => {
        const myGen = ++previewGen;
        const res = await renderMermaidSourceToSanitizedSvg(doc, codeText);
        if (modalClosed || myGen !== previewGen) return;
        if (res.ok) {
            if (typeof previewStage.replaceChildren === 'function') previewStage.replaceChildren();
            else if (Array.isArray(previewStage.children)) previewStage.children.length = 0;
            if (res.element) previewStage.append(res.element);
            localPreviewSerialized = res.serialized;
            previewStatus.textContent = `Hợp lệ · ${res.diagramType}`;
            previewStatus.classList?.remove?.('is-error');
            setEditorMarkers(null, '');
        } else {
            // Preserve last valid SVG preview intact & display exact line number without altering user code
            const linePrefix = res.errorLine ? `Dòng ${res.errorLine}: ` : '';
            previewStatus.textContent = `Chưa hợp lệ — ${linePrefix}${res.message}`;
            previewStatus.classList?.add?.('is-error');
            setEditorMarkers(res.errorLine || 1, res.message);
        }
    };

    const schedulePreview = (codeText) => {
        draftCode = codeText;
        if (debounceTimer) clearTimeout(debounceTimer);
        debounceTimer = setTimeout(() => {
            if (!showingDiff) runPreview(draftCode);
        }, 280);
    };

    const ta = doc.createElement('textarea');
    ta.className = 'assistant-code-fallback-textarea';
    ta.value = draftCode;
    ta.setAttribute('spellcheck', 'false');
    ta.setAttribute('aria-label', 'Mã nguồn Mermaid');
    bindImeSafeInput(ta, () => schedulePreview(ta.value));
    leftPane.append(ta);
    fallbackTa = ta;

    const mkBtn = (label, tip, fn, icon = null) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-table-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        if (icon) decorateButtonIcon(doc, b, icon, label);
        b.addEventListener('click', fn);
        return b;
    };

    const tabEditorBtn = mkBtn('Mã Mermaid', 'Chuyển sang tab soạn thảo mã Mermaid', () => {
        split.setAttribute('data-mobile-pane', 'editor');
        tabEditorBtn.setAttribute('aria-selected', 'true');
        tabPreviewBtn.setAttribute('aria-selected', 'false');
        tabEditorBtn.classList?.add?.('is-active');
        tabPreviewBtn.classList?.remove?.('is-active');
        try { monacoEditor?.layout?.(); } catch {}
    });
    tabEditorBtn.setAttribute('role', 'tab');
    tabEditorBtn.setAttribute('aria-selected', 'true');
    tabEditorBtn.classList?.add?.('is-active');

    const tabPreviewBtn = mkBtn('Xem trước', 'Chuyển sang tab xem trước sơ đồ', () => {
        split.setAttribute('data-mobile-pane', 'preview');
        tabPreviewBtn.setAttribute('aria-selected', 'true');
        tabEditorBtn.setAttribute('aria-selected', 'false');
        tabPreviewBtn.classList?.add?.('is-active');
        tabEditorBtn.classList?.remove?.('is-active');
    });
    tabPreviewBtn.setAttribute('role', 'tab');
    tabPreviewBtn.setAttribute('aria-selected', 'false');
    mobileTabs.append(tabEditorBtn, tabPreviewBtn);

    const applyBtn = mkBtn('Áp dụng', 'Cập nhật sơ đồ hiển thị (không ghi đè mã gốc AI)', () => {
        stateObj.editedSource = draftCode;
        onApply?.(draftCode);
        closeActiveRichModal();
    }, 'check');

    const diffBtn = mkBtn('So sánh Diff', 'So sánh mã Mermaid gốc và bản đang chỉnh sửa', () => {
        showingDiff = !showingDiff;
        diffBtn.setAttribute('aria-pressed', String(showingDiff));
        if (showingDiff) {
            const diff = computeLineDiff(stateObj.originalSource, draftCode);
            previewStatus.classList?.remove?.('is-error');
            previewStatus.textContent = diff.totalChanged === 0
                ? 'Không có thay đổi so với mã gốc.'
                : `Diff: +${diff.added} / -${diff.removed} dòng thay đổi`;
            const pre = doc.createElement('pre');
            pre.className = 'assistant-math-source';
            pre.textContent = diff.hunks.map(h => `${h.type === 'add' ? '+' : h.type === 'del' ? '-' : ' '} ${h.text}`).join('\n');
            if (typeof previewStage.replaceChildren === 'function') previewStage.replaceChildren(pre);
            else if (Array.isArray(previewStage.children)) { previewStage.children.length = 0; previewStage.children.push(pre); }
        } else {
            runPreview(draftCode);
        }
    }, 'diff');
    diffBtn.setAttribute('aria-pressed', 'false');

    const restoreBtn = mkBtn('Khôi phục gốc', 'Khôi phục mã Mermaid gốc (giữ lịch sử Ctrl+Z)', () => {
        draftCode = stateObj.originalSource;
        if (monacoEditor && monacoModel) {
            // Undo-safe restore: executeEdits preserves Monaco Undo/Redo stack!
            monacoEditor.pushUndoStop?.();
            monacoEditor.executeEdits('edurepo-diagram-restore', [{
                range: monacoModel.getFullModelRange(),
                text: draftCode,
            }]);
            monacoEditor.pushUndoStop?.();
        } else if (fallbackTa) {
            fallbackTa.value = draftCode;
        }
        showingDiff = false;
        diffBtn.setAttribute('aria-pressed', 'false');
        runPreview(draftCode);
    });

    bar.append(applyBtn, diffBtn, restoreBtn);
    split.append(leftPane, rightPane);
    dialog.append(head, bar, mobileTabs, split);
    modal.append(dialog);

    const opened = openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
        shouldDeferEscape: () => Boolean(modal.querySelector?.('.find-widget.visible, .suggest-widget.visible')),
        onClose: () => {
            modalClosed = true;
            if (debounceTimer) clearTimeout(debounceTimer);
            try {
                if (monacoEditor && typeof monacoEditor.saveViewState === 'function') {
                    stateObj.editorViewState = monacoEditor.saveViewState();
                }
            } catch {}
            try { resizeObs?.disconnect?.(); } catch {}
            try { monacoSub?.dispose?.(); } catch {}
            try { monacoEditor?.dispose?.(); } catch {}
            try { monacoModel?.dispose?.(); } catch {}
            resizeObs = null;
            monacoEditor = null;
            monacoModel = null;
            monacoApi = null;
        },
    });
    if (!opened) return false;

    loadMonacoLibrary(doc).then(monaco => {
        if (modalClosed || getActiveRichModal()?.modal !== modal || !monaco?.editor) return;
        try {
            monacoApi = monaco;
            ta.remove?.();
            fallbackTa = null;
            monacoModel = monaco.editor.createModel(draftCode, 'plaintext');
            monacoEditor = monaco.editor.create(leftPane, {
                model: monacoModel,
                theme: 'vs',
                automaticLayout: true,
                minimap: { enabled: false },
                wordWrap: 'on',
                fontSize: 13.5,
                lineNumbers: 'on',
                scrollBeyondLastLine: false,
            });
            if (stateObj.editorViewState && typeof monacoEditor.restoreViewState === 'function') {
                try { monacoEditor.restoreViewState(stateObj.editorViewState); } catch {}
            }
            if (typeof ResizeObserver === 'function') {
                resizeObs = new ResizeObserver(() => {
                    if (!modalClosed && monacoEditor) {
                        try { monacoEditor.layout(); } catch {}
                    }
                });
                resizeObs.observe(leftPane);
            }
            monacoSub = monacoModel.onDidChangeContent(() => {
                schedulePreview(monacoEditor.getValue());
            });
        } catch {}
    });

    return true;
}

/**
 * Builds a complete, interactive Diagram Card (Zoom/Pan, Layout Direction, Node Highlight,
 * Toolbar, Fullscreen, Monaco Split-View Editor, Export SVG/PNG 1x-3x/.mmd).
 */
export function renderDiagramCard(doc, rawSource, options = {}) {
    const { title = '', citation = null, isStreaming = false, isStale = null } = options;
    const initialCheck = validateMermaidSource(rawSource);

    const stateObj = {
        originalSource: String(rawSource || '').trim(),
        editedSource: String(rawSource || '').trim(),
        diagramType: initialCheck.diagramType || 'Mermaid Diagram',
        title: title || initialCheck.diagramType || 'Sơ đồ Mermaid',
        hasExplicitTitle: Boolean(title),
        lastSerializedSvg: '',
        showingSource: false,
        editorViewState: null,
    };

    const card = doc.createElement('section');
    card.className = 'assistant-diagram-card';
    card.setAttribute('role', 'region');
    card.setAttribute('aria-label', `Sơ đồ: ${stateObj.title}`);
    card.setAttribute('data-diagram-type', stateObj.diagramType);

    const header = doc.createElement('div');
    header.className = 'assistant-diagram-header';

    const metaLeft = doc.createElement('div');
    metaLeft.className = 'assistant-diagram-meta';
    const titleEl = doc.createElement('span');
    titleEl.className = 'assistant-diagram-title';
    titleEl.textContent = stateObj.title;
    const statusBadge = doc.createElement('span');
    statusBadge.className = 'assistant-diagram-badge';
    statusBadge.textContent = 'Mermaid';
    metaLeft.append(titleEl, statusBadge);

    const toolbar = doc.createElement('div');
    toolbar.className = 'assistant-diagram-toolbar';

    const mkBtn = (label, tip, fn, icon = null) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-table-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        if (icon) decorateButtonIcon(doc, b, icon, label);
        b.addEventListener('click', fn);
        return b;
    };

    const zoomLbl = doc.createElement('span');
    zoomLbl.className = 'assistant-diagram-zoom-badge';
    zoomLbl.textContent = '100%';

    const viewport = doc.createElement('div');
    viewport.className = 'assistant-diagram-viewport';
    const loadingHint = doc.createElement('div');
    loadingHint.className = 'assistant-diagram-loading';
    loadingHint.textContent = 'Đang dựng sơ đồ cục bộ…';
    const stage = doc.createElement('div');
    stage.className = 'assistant-diagram-stage';
    viewport.append(loadingHint, stage);

    const sourcePre = doc.createElement('pre');
    sourcePre.className = 'assistant-math-source assistant-diagram-source';
    sourcePre.hidden = true;
    const sourceCode = doc.createElement('code');
    sourceCode.textContent = stateObj.editedSource;
    sourcePre.append(sourceCode);

    const errorBanner = doc.createElement('div');
    errorBanner.className = 'assistant-mermaid-error';
    errorBanner.setAttribute('role', 'alert');
    errorBanner.hidden = true;

    const zoomOutBtn = mkBtn('', 'Thu nhỏ', () => zp.zoomOut(), 'zoomOut');
    const zoomInBtn = mkBtn('', 'Phóng to mức zoom', () => zp.zoomIn(), 'zoomIn');

    const zp = attachZoomPan(viewport, stage, zoomLbl, {
        onZoomChange: (sc) => {
            zoomOutBtn.disabled = sc <= DIAGRAM_LIMITS.MIN_ZOOM + 0.001;
            zoomInBtn.disabled = sc >= DIAGRAM_LIMITS.MAX_ZOOM - 0.001;
        },
    });

    const sourceBtn = mkBtn('Mã nguồn', 'Chuyển đổi giữa sơ đồ và mã Mermaid gốc', () => {
        stateObj.showingSource = !stateObj.showingSource;
        viewport.hidden = stateObj.showingSource;
        sourcePre.hidden = !stateObj.showingSource;
        decorateButtonIcon(doc, sourceBtn, 'code', stateObj.showingSource ? 'Xem sơ đồ' : 'Mã nguồn');
    }, 'code');

    const editBtn = mkBtn('Chỉnh sửa', 'Mở trình chỉnh sửa Mermaid (Monaco Split-View)', () => {
        openDiagramEditorModal(doc, stateObj, {
            triggerBtn: editBtn,
            onApply: (updatedSource) => {
                sourceCode.textContent = updatedSource;
                statusBadge.textContent = updatedSource !== stateObj.originalSource ? 'Đã chỉnh sửa' : 'Mermaid';
                stateObj.showingSource = false;
                decorateButtonIcon(doc, sourceBtn, 'code', 'Mã nguồn');
                mountDiagramSvg(updatedSource);
            },
        });
    }, 'edit');

    const copyBtn = mkBtn('Sao chép', 'Sao chép mã Mermaid', async () => {
        let ok = false;
        try {
            if (globalThis.navigator?.clipboard?.writeText) {
                await globalThis.navigator.clipboard.writeText(stateObj.editedSource);
                ok = true;
            }
        } catch {}
        flashCopyFeedback(doc, copyBtn, ok, 'Sao chép', 'copy');
    }, 'copy');

    const menuWrap = doc.createElement('div');
    menuWrap.className = 'assistant-table-menu-wrap';
    const moreBtn = mkBtn('Thêm ▾', 'Bố cục, xuất SVG, PNG (1x/2x/3x), .mmd và in sơ đồ', () => {
        toggleRichDropdown(doc, menuWrap, moreBtn, menuPanel);
    });
    moreBtn.setAttribute('aria-haspopup', 'menu');
    moreBtn.setAttribute('aria-expanded', 'false');

    const menuPanel = doc.createElement('div');
    menuPanel.className = 'assistant-table-menu';
    menuPanel.setAttribute('role', 'menu');
    menuPanel.hidden = true;

    const addMenu = (label, tip, fn) => {
        const it = doc.createElement('button');
        it.type = 'button';
        it.className = 'assistant-table-menu-item';
        it.setAttribute('role', 'menuitem');
        it.textContent = label;
        it.title = tip;
        it.addEventListener('click', () => {
            menuPanel.hidden = true;
            moreBtn.setAttribute('aria-expanded', 'false');
            fn();
        });
        menuPanel.append(it);
        return it;
    };

    const rawSlug = sanitizeExportFilename(stateObj.title.toLowerCase().replace(/[^a-z0-9]+/gi, '-'), 'txt', true) || 'edurepo-diagram';
    const slug = rawSlug.replace(/\.txt$/i, '') || 'edurepo-diagram';

    addMenu('Vừa khung (Fit)', 'Căn chỉnh sơ đồ vừa khung nhìn', () => zp.fit());
    addMenu('Đặt lại góc nhìn (100%)', 'Khôi phục vị trí và tỷ lệ 100%', () => zp.reset());

    // Pure-presentation Layout Direction switcher for Flowcharts (never alters business semantics)
    if (detectFlowchartDirection(stateObj.originalSource) || stateObj.diagramType === 'Flowchart') {
        const switchDir = (dir, labelText) => {
            const next = changeFlowchartDirection(stateObj.editedSource, dir);
            if (!next || next === stateObj.editedSource) return;
            stateObj.editedSource = next;
            sourceCode.textContent = next;
            statusBadge.textContent = `Bố cục ${labelText}`;
            mountDiagramSvg(next);
        };
        addMenu('Bố cục dọc (Top → Bottom)', 'Đổi hướng hiển thị sơ đồ sang dọc (TD)', () => switchDir('TD', 'TD'));
        addMenu('Bố cục ngang (Left → Right)', 'Đổi hướng hiển thị sơ đồ sang ngang (LR)', () => switchDir('LR', 'LR'));
    }

    addMenu('Tải ảnh SVG (Vector)', 'Tải sơ đồ dạng vector SVG sắc nét không vỡ nét', () => {
        if (stateObj.lastSerializedSvg) {
            const { svg } = buildStandaloneExportSvg(stateObj.lastSerializedSvg);
            triggerDownload(doc, new Blob([svg], { type: 'image/svg+xml;charset=utf-8' }), `${slug}.svg`);
        }
    });
    addMenu('Tải ảnh PNG tiêu chuẩn (1x)', 'Xuất PNG nền sáng kích thước chuẩn', () => {
        if (stateObj.lastSerializedSvg) exportSvgToPng(doc, stateObj.lastSerializedSvg, `${slug}-1x.png`, 1);
    });
    addMenu('Tải ảnh PNG báo cáo (2x)', 'Xuất PNG độ nét cao cho Word / PowerPoint', () => {
        if (stateObj.lastSerializedSvg) exportSvgToPng(doc, stateObj.lastSerializedSvg, `${slug}-2x.png`, 2);
    });
    addMenu('Tải ảnh PNG in ấn (3x)', 'Xuất PNG độ phân giải siêu nét cho đồ án (≤ 4096px)', () => {
        if (stateObj.lastSerializedSvg) exportSvgToPng(doc, stateObj.lastSerializedSvg, `${slug}-3x.png`, 3);
    });
    addMenu('Tải mã nguồn (.mmd)', 'Tải tệp nguồn Mermaid', () => {
        triggerDownload(doc, stateObj.editedSource, `${slug}.mmd`);
    });
    addMenu('In sơ đồ', 'In sơ đồ hiện tại', () => {
        if (typeof globalThis.window?.print === 'function') globalThis.window.print();
    });
    menuWrap.append(moreBtn, menuPanel);

    const expandBtn = mkBtn('Phóng to', 'Xem sơ đồ ở chế độ toàn màn hình', () => {
        openDiagramFullscreenModal(doc, stateObj, expandBtn);
    }, 'expand');

    if (!isStreaming) {
        toolbar.append(
            zoomOutBtn,
            zoomLbl,
            zoomInBtn,
            sourceBtn,
            editBtn,
            copyBtn,
            menuWrap,
            expandBtn
        );
    } else {
        toolbar.append(copyBtn);
    }

    header.append(metaLeft, toolbar);
    card.append(header, viewport, sourcePre, errorBanner);

    if (citation) {
        const foot = doc.createElement('div');
        foot.className = 'assistant-chart-footer';
        foot.textContent = `Trích dẫn nguồn: ${citation}`;
        card.append(foot);
    }

    let disposed = false;
    let renderGen = 0;
    let interObs = null;
    let cleanupNodeInteraction = null;

    const mountDiagramSvg = async (srcText) => {
        if (disposed || (typeof isStale === 'function' && isStale())) return;
        const myGen = ++renderGen;
        loadingHint.hidden = false;
        const res = await renderMermaidSourceToSanitizedSvg(doc, srcText);
        if (disposed || myGen !== renderGen || (typeof isStale === 'function' && isStale())) return;
        loadingHint.hidden = true;

        if (res.ok) {
            errorBanner.hidden = true;
            viewport.hidden = stateObj.showingSource;
            sourcePre.hidden = !stateObj.showingSource;
            stateObj.lastSerializedSvg = res.serialized;
            if (res.diagramType) {
                stateObj.diagramType = res.diagramType;
                card.setAttribute('data-diagram-type', res.diagramType);
                if (!stateObj.hasExplicitTitle) {
                    stateObj.title = res.diagramType;
                    titleEl.textContent = res.diagramType;
                }
            }
            cleanupNodeInteraction?.();
            cleanupNodeInteraction = null;
            if (typeof stage.replaceChildren === 'function') stage.replaceChildren();
            else if (Array.isArray(stage.children)) stage.children.length = 0;
            if (res.element) {
                stage.append(res.element);
                cleanupNodeInteraction = attachSafeNodeInteraction(res.element, viewport);
            } else {
                const stub = doc.createElement('div');
                stub.className = 'assistant-diagram-svg-stub';
                stub.setAttribute('data-svg-rendered', 'true');
                stub.textContent = stateObj.diagramType;
                stage.append(stub);
            }
            card.setAttribute('data-diagram-status', 'rendered');
        } else {
            const linePrefix = res.errorLine ? `Dòng ${res.errorLine}: ` : '';
            errorBanner.hidden = false;
            errorBanner.textContent = `${linePrefix}${res.message} Đang hiển thị mã nguồn gốc.`;
            viewport.hidden = true;
            sourcePre.hidden = false;
            stateObj.showingSource = true;
            decorateButtonIcon(doc, sourceBtn, 'code', 'Xem sơ đồ');
            card.setAttribute('data-diagram-status', res.reason || 'ERROR');
        }
    };

    if (!isStreaming) {
        if (typeof IntersectionObserver === 'function' && typeof globalThis.window !== 'undefined') {
            interObs = new IntersectionObserver((entries) => {
                if (entries.some(e => e.isIntersecting)) {
                    interObs.disconnect();
                    interObs = null;
                    mountDiagramSvg(stateObj.editedSource);
                }
            }, { rootMargin: '240px' });
            interObs.observe(card);
        } else {
            mountDiagramSvg(stateObj.editedSource);
        }
    } else {
        loadingHint.hidden = true;
        viewport.hidden = true;
        sourcePre.hidden = false;
    }

    card._diagramCleanup = () => {
        disposed = true;
        renderGen++;
        try { cleanupNodeInteraction?.(); } catch {}
        try { interObs?.disconnect?.(); } catch {}
        zp.dispose();
        cleanupNodeInteraction = null;
        interObs = null;
    };
    activeDiagramRegistry.add(card);

    return card;
}

export function disposeDiagramCard(card) {
    if (!card || !card._diagramCleanup) return;
    try { card._diagramCleanup(); } catch {}
    activeDiagramRegistry.delete(card);
    card._diagramCleanup = null;
}

export function disposeAllAssistantDiagrams(root = null) {
    for (const card of [...activeDiagramRegistry]) {
        if (!root || (typeof root.contains === 'function' && root.contains(card))) {
            disposeDiagramCard(card);
        }
    }
}

export function getActiveDiagramCount() {
    return activeDiagramRegistry.size;
}

/**
 * Backward-compatible entrypoint called by assistant.js & assistant-widget.js:
 * Upgrades all `.assistant-code-block[data-language="mermaid"]` blocks idempotently
 * into full interactive Diagram 5.1 cards (Zoom/Pan, Layout, Node Highlight, Fullscreen, Monaco Editor, Export SVG/PNG).
 */
export async function renderMermaidDiagrams(container, doc = container?.ownerDocument || globalThis.document) {
    if (!container || typeof container.querySelectorAll !== 'function' || !doc) return;
    const mermaidBlocks = [...container.querySelectorAll('.assistant-code-block[data-language="mermaid"]')];
    if (!mermaidBlocks.length) return;

    for (const block of mermaidBlocks) {
        if (block.dataset?.mermaidProcessed === '1') continue;
        if (block.dataset) block.dataset.mermaidProcessed = '1';
        else block.setAttribute?.('data-mermaid-processed', '1');

        const pre = block.querySelector('pre');
        const rawSource = (pre?.getAttribute('data-raw-code') || pre?.textContent || '').trim();
        if (!rawSource) continue;

        const card = renderDiagramCard(doc, rawSource);
        if (card) {
            if (typeof block.replaceWith === 'function') block.replaceWith(card);
            else if (typeof block.parentNode?.replaceChild === 'function') block.parentNode.replaceChild(card, block);
        }
    }
}
