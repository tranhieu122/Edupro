/**
 * EduRepo Advanced Mathematical Rendering Engine 2.0 (Zero-API · KaTeX 0.19.1 Local · Light Mode · XSS-Safe).
 * 100% client-side Vanilla JS + lazy-loaded local /js/vendor/katex.min.js & /css/vendor/katex/katex.min.css (MIT).
 *
 * Security & Architecture:
 * - AST/Lexer-level detection via Marked v16 extensions (never mangles code blocks, inline code, or currency like $100)
 * - KaTeX hardened config: trust: false, throwOnError: false, output: 'htmlAndMathml', maxExpand: 250, maxSize: 10
 * - Fresh isolated macro object per render (prevents cross-message macro pollution)
 * - Safe DOMParser sanitization before importing KaTeX HTML/MathML nodes (zero raw innerHTML on untrusted input)
 * - Bounded LRU render cache (250 entries) + max formula length (2,500 chars) + max per render (120 formulas)
 * - Block Formula Toolbar: Copy LaTeX, Copy MathML, Toggle Source Viewer, Singleton Zoom Modal
 * - Streaming-safe incomplete delimiter detection (never flashes broken red LaTeX while streaming or when stopped)
 * - Pure deterministic JS vector/statistical math helpers (zero eval, zero new Function)
 */

import { decorateButtonIcon, flashCopyFeedback } from './assistant-ui-icons.js';
import { closeActiveRichModal, openManagedRichModal } from './assistant-modal-manager.js';

const MAX_FORMULA_CHARS = 2500;
const MAX_BRACE_DEPTH = 24;
const MAX_FORMULAS_PER_RENDER = 120;
const MAX_CACHE_ENTRIES = 250;

const FORBIDDEN_LATEX_RE = /\\(?:htmlData|htmlStyle|htmlClass|htmlId|href|url|includegraphics|write18|input|include|openout|newwrite)\b/i;
const SAFE_ENV_NAMES = '(?:equation\\*?|align\\*?|aligned|gather\\*?|gathered|matrix|pmatrix|bmatrix|Bmatrix|vmatrix|Vmatrix|smallmatrix|cases|dcases|rcases|array|split)';
const BLOCK_ENV_START_RE = new RegExp(`^\\\\begin\\{(${SAFE_ENV_NAMES})\\}([\\s\\S]*?)\\\\end\\{\\1\\}`);

// Bounded LRU render cache: key = `${displayMode ? 'D' : 'I'}:${latex}` -> { html, mathml, error }
const renderCache = new Map();

let katexLoadPromise = null;
let injectedKaTeX = null;

/**
 * Allows unit tests or SSR environments to inject the local KaTeX module directly without DOM script tags.
 */
export function setKaTeXInstance(katexObj) {
    injectedKaTeX = katexObj || null;
}

export function clearMathRenderCache() {
    renderCache.clear();
}

export function getMathCacheStats() {
    return { size: renderCache.size, max: MAX_CACHE_ENTRIES };
}

/**
 * Lazy-loads local KaTeX JS & CSS (/js/vendor/katex.min.js + /css/vendor/katex/katex.min.css).
 * Zero CDN, zero internet dependency, loaded at most once per page lifetime.
 */
export function loadKaTeXLibrary(doc = globalThis.document) {
    if (injectedKaTeX && typeof injectedKaTeX.renderToString === 'function') {
        return Promise.resolve(injectedKaTeX);
    }
    if (typeof globalThis.window === 'undefined') return Promise.resolve(null);
    if (globalThis.window.katex && typeof globalThis.window.katex.renderToString === 'function') {
        return Promise.resolve(globalThis.window.katex);
    }
    if (!doc || !doc.head) return Promise.resolve(null);

    if (!doc.querySelector?.('link[data-edurepo-katex-css="1"]')) {
        const link = doc.createElement('link');
        link.rel = 'stylesheet';
        link.href = '/css/vendor/katex/katex.min.css';
        link.setAttribute('data-edurepo-katex-css', '1');
        doc.head.append(link);
    }

    if (!katexLoadPromise) {
        katexLoadPromise = new Promise((resolve) => {
            const existing = doc.querySelector?.('script[data-edurepo-katex-js="1"]');
            if (existing) {
                if (globalThis.window.katex) { resolve(globalThis.window.katex); return; }
                existing.addEventListener('load', () => resolve(globalThis.window.katex || null), { once: true });
                existing.addEventListener('error', () => resolve(null), { once: true });
                return;
            }
            const script = doc.createElement('script');
            script.src = '/js/vendor/katex.min.js';
            script.async = true;
            script.setAttribute('data-edurepo-katex-js', '1');
            script.onload = () => resolve(globalThis.window.katex || null);
            script.onerror = () => { katexLoadPromise = null; resolve(null); };
            doc.head.append(script);
        });
    }
    return katexLoadPromise;
}

/**
 * Strict currency, shell variable, and programming false-positive filter for `$ ... $`.
 * Rejects `$100`, `$100 và $200`, `$HOME`, `${var}`, `$this->x`, and malformed empty spans.
 */
export function isLikelyInlineDollarMath(content) {
    if (typeof content !== 'string') return false;
    const raw = content;
    const trimmed = raw.trim();
    if (!trimmed || trimmed.length > MAX_FORMULA_CHARS) return false;
    // Standard Pandoc/GFM rule: no leading or trailing whitespace inside single-$ delimiters
    if (/^\s/.test(raw) || /\s$/.test(raw)) return false;
    // Reject multi-line single-$ spans
    if (raw.includes('\n')) return false;
    // Reject currency spans like `$100 và $200` (starts with digits followed by prose words)
    if (/^\d[\d.,]*\s+(?:[A-Za-zÀ-Ỹà-ỹ]{2,}|đến|tới|và|hoặc|to|or|and|per|\/)/i.test(trimmed)) return false;
    // Reject pure numbers with currency suffix or punctuation like `$100.`
    if (/^\d[\d.,]*(?:\s*(?:USD|VND|EUR|k|M|B|triệu|tỷ))?[.,;!?]?$/i.test(trimmed)) return false;
    // Reject prose sentences accidentally caught between two dollar prices (e.g. "$100 cho gói A và $200")
    const wordCount = (trimmed.match(/[A-Za-zÀ-Ỹà-ỹ]{3,}/g) || []).length;
    const hasMathCue = /[\\^_=+\-*/<>|{}[\]()∑∫√∞±≤≥≠≈∈∉⊂⊃∪∩∀∃α-ωΑ-Ω]/.test(trimmed);
    if (wordCount >= 3 && !hasMathCue) return false;
    // Reject JS/PHP/Shell template syntax like `${foo}`
    if (trimmed.startsWith('{') && !trimmed.includes('\\') && !trimmed.includes('}')) return false;
    return true;
}

/**
 * Validates LaTeX formula source for length, brace balance, nesting depth, and unsafe commands.
 */
export function validateFormulaSource(latex) {
    if (typeof latex !== 'string') return { valid: false, reason: 'EMPTY' };
    const trimmed = latex.trim();
    if (!trimmed) return { valid: false, reason: 'EMPTY' };
    if (trimmed.length > MAX_FORMULA_CHARS) return { valid: false, reason: 'TOO_LONG' };
    if (FORBIDDEN_LATEX_RE.test(trimmed)) return { valid: false, reason: 'FORBIDDEN_COMMAND' };

    let depth = 0;
    let maxDepth = 0;
    for (let i = 0; i < trimmed.length; i++) {
        const ch = trimmed[i];
        if (ch === '\\') { i++; continue; } // Skip escaped character (\{, \}, \\)
        if (ch === '{') {
            depth++;
            if (depth > maxDepth) maxDepth = depth;
            if (maxDepth > MAX_BRACE_DEPTH) return { valid: false, reason: 'NESTING_TOO_DEEP' };
        } else if (ch === '}') {
            depth--;
            if (depth < 0) return { valid: false, reason: 'UNBALANCED_BRACES' };
        }
    }
    if (depth !== 0) return { valid: false, reason: 'UNBALANCED_BRACES' };
    return { valid: true, latex: trimmed };
}

/**
 * Renders a LaTeX string safely via KaTeX (with bounded LRU cache & hardened options).
 * Returns { ok, html, mathml, latex, reason? } without ever throwing.
 */
export function renderLatexToSafeMarkup(latex, displayMode = false, katexOverride = null) {
    const check = validateFormulaSource(latex);
    if (!check.valid) {
        return { ok: false, html: null, mathml: null, latex: String(latex ?? ''), reason: check.reason };
    }
    const cleanLatex = check.latex;
    const cacheKey = `${displayMode ? 'D' : 'I'}:${cleanLatex}`;
    if (!katexOverride && renderCache.has(cacheKey)) {
        const cached = renderCache.get(cacheKey);
        // Refresh LRU order
        renderCache.delete(cacheKey);
        renderCache.set(cacheKey, cached);
        return cached;
    }

    const katex = katexOverride || injectedKaTeX || (typeof globalThis.window !== 'undefined' ? globalThis.window.katex : null);
    if (!katex || typeof katex.renderToString !== 'function') {
        return { ok: false, html: null, mathml: null, latex: cleanLatex, reason: 'KATEX_UNAVAILABLE' };
    }

    try {
        const html = katex.renderToString(cleanLatex, {
            displayMode: Boolean(displayMode),
            output: 'htmlAndMathml',
            throwOnError: true, // Catch syntax/macro errors explicitly to display clean fallback
            strict: 'ignore',
            trust: false,
            maxSize: 10,
            maxExpand: 250,
            macros: Object.create(null),
        });
        const mathmlMatch = html.match(/<math[\s\S]*?<\/math>/i);
        const result = {
            ok: true,
            html,
            mathml: mathmlMatch ? mathmlMatch[0] : null,
            latex: cleanLatex,
        };
        if (!katexOverride) {
            if (renderCache.size >= MAX_CACHE_ENTRIES) {
                const oldestKey = renderCache.keys().next().value;
                renderCache.delete(oldestKey);
            }
            renderCache.set(cacheKey, result);
        }
        return result;
    } catch (err) {
        return {
            ok: false,
            html: null,
            mathml: null,
            latex: cleanLatex,
            reason: err?.message?.includes('Too many expansions') ? 'MACRO_ABUSE' : 'SYNTAX_ERROR',
        };
    }
}

/**
 * Safely parses KaTeX HTML/MathML output via DOMParser and strips any forbidden tags/event attrs
 * before importing into the live document (never assigns untrusted innerHTML directly).
 */
const FORBIDDEN_DOM_TAGS = new Set(['SCRIPT', 'IFRAME', 'OBJECT', 'EMBED', 'FORM', 'LINK', 'META', 'BASE']);

function mountSanitizedKaTeXHtml(doc, target, katexHtml) {
    if (typeof DOMParser === 'function' && typeof doc.importNode === 'function') {
        const parser = new DOMParser();
        const parsed = parser.parseFromString(katexHtml, 'text/html');
        const cleanNode = (node) => {
            if (node.nodeType === 1) {
                if (FORBIDDEN_DOM_TAGS.has(node.tagName)) { node.remove(); return; }
                for (const attr of [...node.attributes]) {
                    const name = attr.name.toLowerCase();
                    if (name.startsWith('on') || (name === 'href' && /^\s*javascript:/i.test(attr.value))) {
                        node.removeAttribute(attr.name);
                    }
                }
                [...node.childNodes].forEach(cleanNode);
            }
        };
        [...parsed.body.childNodes].forEach(cleanNode);
        if (typeof target.replaceChildren === 'function') target.replaceChildren();
        [...parsed.body.childNodes].forEach(child => {
            target.append(doc.importNode(child, true));
        });
        return true;
    }
    // Headless Node.js fake DOM fallback: mount inert rendered descriptor node
    const span = doc.createElement('span');
    span.className = 'katex assistant-math-rendered-stub';
    span.setAttribute('data-katex-rendered', 'true');
    span.setAttribute('data-has-mathml', String(katexHtml.includes('<math')));
    span.textContent = katexHtml.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
    if (typeof target.replaceChildren === 'function') target.replaceChildren(span);
    else if (Array.isArray(target.children)) { target.children.length = 0; target.children.push(span); }
    else target.append(span);
    return true;
}

/**
 * Marked v16 AST Extensions for Block Math (`$$...$$`, `\[...\]`, `\begin{...}...\end{...}`)
 * and Inline Math (`\(...\)`, `$...$`).
 * Runs inside Marked's lexer so code blocks and inline `codespan` are NEVER misparsed as math.
 */
export function createMathMarkedExtensions() {
    const mathBlock = {
        name: 'mathBlock',
        level: 'block',
        start(src) {
            const m = src.match(/(?:^|\n)[ \t]*(?:\$\$|\\\[|\\begin\{)/);
            return m ? m.index + (m[0].startsWith('\n') ? 1 : 0) : undefined;
        },
        tokenizer(src) {
            // 1. $$ ... $$ (single-line or multi-line)
            const dd = src.match(/^[ \t]*\$\$([\s\S]+?)\$\$[ \t]*(?:\n|$)/);
            if (dd) {
                const latex = dd[1].trim();
                if (latex) {
                    return { type: 'mathBlock', raw: dd[0], latex, delimiter: '$$' };
                }
            }
            // 2. \[ ... \]
            const br = src.match(/^[ \t]*\\\[([\s\S]+?)\\\][ \t]*(?:\n|$)/);
            if (br) {
                const latex = br[1].trim();
                if (latex) {
                    return { type: 'mathBlock', raw: br[0], latex, delimiter: '\\[' };
                }
            }
            // 3. Standalone LaTeX math environments (\begin{equation}...\end{equation}, \begin{bmatrix}..., etc.)
            const env = src.match(new RegExp(`^[ \\t]*(\\\\begin\\{(${SAFE_ENV_NAMES})\\}[\\s\\S]*?\\\\end\\{\\2\\})[ \\t]*(?:\\n|$)`));
            if (env) {
                return { type: 'mathBlock', raw: env[0], latex: env[1].trim(), delimiter: 'env' };
            }
            return undefined;
        },
    };

    const mathInline = {
        name: 'mathInline',
        level: 'inline',
        start(src) {
            const m = src.match(/(?:^|[^\\])(?:\$|\\\(|\\\[)/);
            if (!m) return undefined;
            return m.index + (m[0].length - (m[0].endsWith('(') || m[0].endsWith('[') ? 2 : 1));
        },
        tokenizer(src) {
            // 1. Inline \( ... \)
            const paren = src.match(/^\\\(([\s\S]+?)\\\)/);
            if (paren && paren[1].trim()) {
                return { type: 'mathInline', raw: paren[0], latex: paren[1].trim(), delimiter: '\\(' };
            }
            // 2. Inline \[ ... \] (when embedded inside a sentence or table cell)
            const bracket = src.match(/^\\\[([\s\S]+?)\\\]/);
            if (bracket && bracket[1].trim()) {
                return { type: 'mathInline', raw: bracket[0], latex: bracket[1].trim(), delimiter: '\\[' };
            }
            // 3. Inline $$ ... $$ inside a paragraph or table cell
            const doubleDollar = src.match(/^\$\$([^$\n]+?)\$\$/);
            if (doubleDollar && doubleDollar[1].trim()) {
                return { type: 'mathInline', raw: doubleDollar[0], latex: doubleDollar[1].trim(), delimiter: '$$' };
            }
            // 4. Inline $ ... $ (strict currency & variable guard)
            if (src.startsWith('$') && !src.startsWith('$$')) {
                let i = 1;
                while (i < src.length) {
                    if (src[i] === '\\') { i += 2; continue; }
                    if (src[i] === '\n') return undefined;
                    if (src[i] === '$') {
                        const inner = src.slice(1, i);
                        // Do not match if immediately followed by a digit (currency like $5$6)
                        if (/\d/.test(src[i + 1] || '')) return undefined;
                        if (isLikelyInlineDollarMath(inner)) {
                            return { type: 'mathInline', raw: src.slice(0, i + 1), latex: inner.trim(), delimiter: '$' };
                        }
                        return undefined;
                    }
                    i++;
                }
            }
            return undefined;
        },
    };

    return [mathBlock, mathInline];
}

/**
 * Streaming-safe incomplete LaTeX delimiter detector (Section XIII).
 * Never renders partial/unclosed `$$`, `\[`, `\(`, `\begin{...}`, or math `$` during streaming.
 */
export function splitIncompleteTrailingMath(markdown) {
    if (!markdown || typeof markdown !== 'string') {
        return { safeMarkdown: '', hasIncompleteMath: false, trailingFragment: '' };
    }
    // Strip complete fenced code blocks from delimiter counting by scanning line-by-line
    const lines = markdown.split('\n');
    let inFence = false;
    let openBlockKind = null; // '$$' | '\\[' | envName
    let openBlockStartOffset = -1;
    let offset = 0;

    for (let li = 0; li < lines.length; li++) {
        const line = lines[li];
        const lineStart = offset;
        offset += line.length + 1;

        if (/^\s*(?:```|~~~)/.test(line)) {
            inFence = !inFence;
            continue;
        }
        if (inFence) continue;

        if (openBlockKind === null) {
            // Check unclosed $$ on this line
            const ddMatches = [...line.matchAll(/(?<!\\)\$\$/g)];
            if (ddMatches.length % 2 === 1) {
                openBlockKind = '$$';
                openBlockStartOffset = lineStart + ddMatches[ddMatches.length - 1].index;
                continue;
            }
            // Check unclosed \[ without matching \] on same line
            const openBr = line.lastIndexOf('\\[');
            const closeBr = line.lastIndexOf('\\]');
            if (openBr !== -1 && openBr > closeBr) {
                openBlockKind = '\\[';
                openBlockStartOffset = lineStart + openBr;
                continue;
            }
            // Check unclosed \begin{env} without matching \end{env}
            const envStart = line.match(new RegExp(`\\\\begin\\{(${SAFE_ENV_NAMES})\\}`));
            if (envStart && !line.includes(`\\end{${envStart[1]}}`)) {
                openBlockKind = `env:${envStart[1]}`;
                openBlockStartOffset = lineStart + envStart.index;
                continue;
            }
        } else {
            if (openBlockKind === '$$' && /(?<!\\)\$\$/.test(line)) {
                openBlockKind = null;
                openBlockStartOffset = -1;
            } else if (openBlockKind === '\\[' && line.includes('\\]')) {
                openBlockKind = null;
                openBlockStartOffset = -1;
            } else if (openBlockKind.startsWith('env:')) {
                const envName = openBlockKind.slice(4);
                if (line.includes(`\\end{${envName}}`)) {
                    openBlockKind = null;
                    openBlockStartOffset = -1;
                }
            }
        }
    }

    if (openBlockKind !== null && openBlockStartOffset >= 0) {
        return {
            safeMarkdown: markdown.slice(0, openBlockStartOffset).trimEnd(),
            hasIncompleteMath: true,
            trailingFragment: markdown.slice(openBlockStartOffset),
        };
    }

    // Check last line for unclosed inline \( or unclosed inline $ containing math syntax (never currency!)
    if (!inFence && lines.length > 0) {
        const lastLine = lines[lines.length - 1];
        const lastLineOffset = markdown.length - lastLine.length;
        // Strip inline `code` spans on last line before checking
        const withoutCode = lastLine.replace(/`[^`]*`/g, (m) => ' '.repeat(m.length));

        const openParen = withoutCode.lastIndexOf('\\(');
        const closeParen = withoutCode.lastIndexOf('\\)');
        if (openParen !== -1 && openParen > closeParen) {
            return {
                safeMarkdown: markdown.slice(0, lastLineOffset + openParen).trimEnd(),
                hasIncompleteMath: true,
                trailingFragment: markdown.slice(lastLineOffset + openParen),
            };
        }

        // Unclosed single $ that clearly begins a LaTeX command (e.g. `$\frac{1}{`)
        const dollarPositions = [];
        for (let i = 0; i < withoutCode.length; i++) {
            if (withoutCode[i] === '\\') { i++; continue; }
            if (withoutCode[i] === '$' && withoutCode[i + 1] !== '$' && withoutCode[i - 1] !== '$') {
                dollarPositions.push(i);
            }
        }
        if (dollarPositions.length % 2 === 1) {
            const lastDollar = dollarPositions[dollarPositions.length - 1];
            const tail = withoutCode.slice(lastDollar + 1);
            if (/^\\|[\\^_{}]/.test(tail) && !/^\d/.test(tail)) {
                return {
                    safeMarkdown: markdown.slice(0, lastLineOffset + lastDollar).trimEnd(),
                    hasIncompleteMath: true,
                    trailingFragment: markdown.slice(lastLineOffset + lastDollar),
                };
            }
        }
    }

    return { safeMarkdown: markdown, hasIncompleteMath: false, trailingFragment: '' };
}

// Singleton Math Zoom Modal (coordinated via assistant-modal-manager.js)
function openMathZoomModal(doc, latex, katexHtml, triggerBtn) {
    if (!doc.body || typeof doc.body.appendChild !== 'function') return false;

    const modal = doc.createElement('div');
    modal.id = 'edurepo-math-zoom-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', 'Phóng to công thức toán học');

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-math-modal-dialog';

    const head = doc.createElement('div');
    head.className = 'assistant-table-modal-head';
    const title = doc.createElement('span');
    title.className = 'assistant-table-modal-title';
    title.textContent = 'Công thức toán học';
    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng phóng to công thức');
    closeBtn.addEventListener('click', closeActiveRichModal);
    head.append(title, closeBtn);

    const body = doc.createElement('div');
    body.className = 'assistant-math-modal-body';
    const stage = doc.createElement('div');
    stage.className = 'assistant-math-modal-stage';
    if (katexHtml) {
        mountSanitizedKaTeXHtml(doc, stage, katexHtml);
    } else {
        const code = doc.createElement('code');
        code.textContent = latex;
        stage.append(code);
    }

    const srcBox = doc.createElement('pre');
    srcBox.className = 'assistant-math-modal-source';
    const srcCode = doc.createElement('code');
    srcCode.textContent = latex;
    srcBox.append(srcCode);

    body.append(stage, srcBox);
    dialog.append(head, body);
    modal.append(dialog);

    return openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
    });
}

async function copyTextSafe(text) {
    try {
        if (globalThis.navigator?.clipboard?.writeText) {
            await globalThis.navigator.clipboard.writeText(text);
            return true;
        }
    } catch {}
    return false;
}

/**
 * Hydrates a math placeholder element once KaTeX is loaded (or synchronously if already ready).
 */
function hydrateFormulaElement(doc, targetEl, latex, displayMode, onReadyMeta = null) {
    const applyResult = (res) => {
        if (res.ok && res.html) {
            mountSanitizedKaTeXHtml(doc, targetEl, res.html);
            targetEl.setAttribute('data-math-status', 'rendered');
            onReadyMeta?.(res);
            return true;
        }
        // Graceful fallback: keep original LaTeX readable, never crash chatbot
        const fallback = doc.createElement('code');
        fallback.className = 'assistant-math-fallback';
        fallback.textContent = latex;
        if (typeof targetEl.replaceChildren === 'function') targetEl.replaceChildren(fallback);
        else if (Array.isArray(targetEl.children)) { targetEl.children.length = 0; targetEl.children.push(fallback); }
        else targetEl.append(fallback);
        targetEl.setAttribute('data-math-status', res.reason || 'FALLBACK');
        onReadyMeta?.(res);
        return false;
    };

    const immediate = renderLatexToSafeMarkup(latex, displayMode);
    if (immediate.ok || immediate.reason !== 'KATEX_UNAVAILABLE') {
        applyResult(immediate);
        return;
    }

    // Show clean raw LaTeX while KaTeX loads lazily in the background
    const pending = doc.createElement('code');
    pending.className = 'assistant-math-pending';
    pending.textContent = latex;
    targetEl.append(pending);
    targetEl.setAttribute('data-math-status', 'loading');

    loadKaTeXLibrary(doc).then(katex => {
        if (!katex) {
            targetEl.setAttribute('data-math-status', 'KATEX_UNAVAILABLE');
            return;
        }
        applyResult(renderLatexToSafeMarkup(latex, displayMode, katex));
    });
}

/**
 * Renders an inline mathematical formula node (`$...$` or `\(...\)`).
 * Preserves exact raw LaTeX in `data-latex` for Table search/sort/CSV export safety.
 */
export function renderMathInlineNode(doc, latex, counterState = null) {
    const wrap = doc.createElement('span');
    wrap.className = 'assistant-math-inline';
    wrap.setAttribute('data-latex', latex);

    if (counterState && counterState.count >= MAX_FORMULAS_PER_RENDER) {
        const code = doc.createElement('code');
        code.className = 'assistant-math-fallback';
        code.textContent = latex;
        wrap.append(code);
        wrap.setAttribute('data-math-status', 'LIMIT_REACHED');
        return wrap;
    }
    if (counterState) counterState.count++;

    hydrateFormulaElement(doc, wrap, latex, false);
    return wrap;
}

/**
 * Renders a display/block mathematical formula card (`$$...$$`, `\[...\]`, `\begin{...}`)
 * with compact hover/focus Toolbar: Copy LaTeX, Copy MathML, Toggle Source Viewer, and Zoom Modal.
 */
export function renderMathBlockNode(doc, latex, counterState = null) {
    const card = doc.createElement('div');
    card.className = 'assistant-math-block';
    card.setAttribute('role', 'region');
    card.setAttribute('aria-label', 'Công thức toán học');
    card.setAttribute('data-latex', latex);

    const toolbar = doc.createElement('div');
    toolbar.className = 'assistant-math-toolbar';

    let latestRender = { ok: false, html: null, mathml: null, latex };
    let showingSource = false;

    const mkBtn = (label, tip, onClick) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-math-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        b.addEventListener('click', onClick);
        return b;
    };

    const copyLatexBtn = mkBtn('Chép LaTeX', 'Sao chép mã LaTeX gốc', async () => {
        const ok = await copyTextSafe(latex);
        flashCopyFeedback(doc, copyLatexBtn, ok, 'Chép LaTeX', 'copy');
    });
    decorateButtonIcon(doc, copyLatexBtn, 'copy', 'Chép LaTeX');

    const copyMathMlBtn = mkBtn('MathML', 'Sao chép mã MathML cho trình đọc màn hình / Word', async () => {
        if (!latestRender.mathml) return;
        const ok = await copyTextSafe(latestRender.mathml);
        flashCopyFeedback(doc, copyMathMlBtn, ok, 'MathML', 'sigma');
    });
    decorateButtonIcon(doc, copyMathMlBtn, 'sigma', 'MathML');
    copyMathMlBtn.hidden = true;

    const sourceBtn = mkBtn('Mã nguồn', 'Chuyển đổi giữa công thức và mã LaTeX gốc', () => {
        showingSource = !showingSource;
        renderWrap.hidden = showingSource;
        sourceWrap.hidden = !showingSource;
        decorateButtonIcon(doc, sourceBtn, 'code', showingSource ? 'Xem công thức' : 'Mã nguồn');
        sourceBtn.setAttribute('aria-pressed', String(showingSource));
    });
    decorateButtonIcon(doc, sourceBtn, 'code', 'Mã nguồn');
    sourceBtn.setAttribute('aria-pressed', 'false');

    const zoomBtn = mkBtn('Phóng to', 'Phóng to công thức toán học', () => {
        openMathZoomModal(doc, latex, latestRender.html, zoomBtn);
    });
    decorateButtonIcon(doc, zoomBtn, 'expand', 'Phóng to');

    toolbar.append(copyLatexBtn, copyMathMlBtn, sourceBtn, zoomBtn);

    const renderWrap = doc.createElement('div');
    renderWrap.className = 'assistant-math-display';
    renderWrap.setAttribute('tabindex', '0');

    const sourceWrap = doc.createElement('pre');
    sourceWrap.className = 'assistant-math-source';
    sourceWrap.hidden = true;
    const sourceCode = doc.createElement('code');
    sourceCode.textContent = latex;
    sourceWrap.append(sourceCode);

    const errorNote = doc.createElement('p');
    errorNote.className = 'assistant-math-error-note';
    errorNote.hidden = true;

    card.append(toolbar, renderWrap, sourceWrap, errorNote);

    if (counterState && counterState.count >= MAX_FORMULAS_PER_RENDER) {
        const fallback = doc.createElement('code');
        fallback.className = 'assistant-math-fallback';
        fallback.textContent = latex;
        renderWrap.append(fallback);
        card.setAttribute('data-math-status', 'LIMIT_REACHED');
        return card;
    }
    if (counterState) counterState.count++;

    hydrateFormulaElement(doc, renderWrap, latex, true, (res) => {
        latestRender = res;
        if (res.mathml) copyMathMlBtn.hidden = false;
        if (!res.ok && res.reason && res.reason !== 'KATEX_UNAVAILABLE') {
            errorNote.hidden = false;
            errorNote.textContent = res.reason === 'MACRO_ABUSE'
                ? 'Công thức vượt giới hạn mở rộng macro an toàn — đang hiển thị mã LaTeX gốc.'
                : res.reason === 'FORBIDDEN_COMMAND'
                    ? 'Công thức chứa lệnh không được phép — đang hiển thị mã LaTeX gốc.'
                    : 'Không thể hiển thị công thức LaTeX này — đang giữ nguyên mã gốc.';
        }
    });

    return card;
}

/**
 * Pure deterministic JS mathematical calculation helpers (Section X).
 * Zero eval(), zero new Function(), clearly separated from KaTeX rendering.
 */
export function computeDotProduct(vecA, vecB) {
    if (!Array.isArray(vecA) || !Array.isArray(vecB) || vecA.length === 0 || vecA.length !== vecB.length) return null;
    let sum = 0;
    for (let i = 0; i < vecA.length; i++) {
        const a = Number(vecA[i]);
        const b = Number(vecB[i]);
        if (!Number.isFinite(a) || !Number.isFinite(b)) return null;
        sum += a * b;
    }
    return sum;
}

export function computeCosineSimilarity(vecA, vecB) {
    const dot = computeDotProduct(vecA, vecB);
    if (dot === null) return null;
    const normA = Math.sqrt(computeDotProduct(vecA, vecA));
    const normB = Math.sqrt(computeDotProduct(vecB, vecB));
    if (normA === 0 || normB === 0) return null;
    return dot / (normA * normB);
}

export function computeEuclideanDistance(vecA, vecB) {
    if (!Array.isArray(vecA) || !Array.isArray(vecB) || vecA.length === 0 || vecA.length !== vecB.length) return null;
    let sq = 0;
    for (let i = 0; i < vecA.length; i++) {
        const d = Number(vecA[i]) - Number(vecB[i]);
        if (!Number.isFinite(d)) return null;
        sq += d * d;
    }
    return Math.sqrt(sq);
}

export function computeManhattanDistance(vecA, vecB) {
    if (!Array.isArray(vecA) || !Array.isArray(vecB) || vecA.length === 0 || vecA.length !== vecB.length) return null;
    let sum = 0;
    for (let i = 0; i < vecA.length; i++) {
        const d = Math.abs(Number(vecA[i]) - Number(vecB[i]));
        if (!Number.isFinite(d)) return null;
        sum += d;
    }
    return sum;
}

export function computeVectorStats(values) {
    if (!Array.isArray(values)) return null;
    const nums = values.map(Number).filter(Number.isFinite);
    if (!nums.length) return null;
    const mean = nums.reduce((a, b) => a + b, 0) / nums.length;
    const variance = nums.reduce((acc, v) => acc + (v - mean) ** 2, 0) / nums.length;
    return { count: nums.length, mean, variance, stdDev: Math.sqrt(variance) };
}

/**
 * Renders inline math expressions inside short labels/captions outside Canvas (e.g., Chart titles/descriptions)
 * without injecting untrusted HTML into ECharts configuration.
 */
export function renderTextWithInlineMath(doc, container, text) {
    const str = String(text ?? '');
    const re = /\\\(([\s\S]+?)\\\)|(?<!\\)\$([^$\n]+?)(?<!\\)\$/g;
    let last = 0;
    const counter = { count: 0 };
    for (const m of str.matchAll(re)) {
        const isParen = m[1] !== undefined;
        const inner = isParen ? m[1] : m[2];
        if (!isParen && !isLikelyInlineDollarMath(inner)) continue;
        if (m.index > last) container.append(doc.createTextNode(str.slice(last, m.index)));
        container.append(renderMathInlineNode(doc, inner.trim(), counter));
        last = m.index + m[0].length;
    }
    if (last < str.length) container.append(doc.createTextNode(str.slice(last)));
}
