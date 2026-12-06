import test from 'node:test';
import assert from 'node:assert/strict';
import katex from 'katex';
import {
    setKaTeXInstance,
    clearMathRenderCache,
    getMathCacheStats,
    isLikelyInlineDollarMath,
    validateFormulaSource,
    renderLatexToSafeMarkup,
    splitIncompleteTrailingMath,
    computeDotProduct,
    computeCosineSimilarity,
    computeEuclideanDistance,
    computeManhattanDistance,
    computeVectorStats,
} from '../../main/resources/static/js/assistant-math.js';
import { renderMarkdown, renderStreamingMarkdown } from '../../main/resources/static/js/assistant-markdown.js';
import { serializeTableToCsv } from '../../main/resources/static/js/assistant-table.js';

class FakeEl {
    constructor(tag, text = '') {
        this.tag = tag;
        this.tagName = tag.toUpperCase();
        this.nodeType = tag === '#text' ? 3 : 1;
        this.children = [];
        this.parentNode = null;
        this.textContent = text;
        this.events = {};
        this.attributes = {};
        this.className = '';
        this.hidden = false;
        this.style = {};
    }
    get childNodes() { return this.children; }
    append(...nodes) {
        for (const n of nodes) {
            if (!n) continue;
            n.parentNode = this;
            this.children.push(n);
        }
    }
    appendChild(n) { this.append(n); return n; }
    remove() {
        if (this.parentNode) {
            const i = this.parentNode.children.indexOf(this);
            if (i !== -1) this.parentNode.children.splice(i, 1);
            this.parentNode = null;
        }
    }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    getAttribute(k) { return this.attributes[k] ?? null; }
    addEventListener(e, fn) { this.events[e] = fn; }
    focus() { this.focused = true; }
    set innerHTML(_) { throw new Error('XSS violation: innerHTML must never be used'); }
}

function makeFakeDoc(withBody = false) {
    const body = withBody ? new FakeEl('body') : null;
    const listeners = {};
    return {
        body,
        listeners,
        createElement: (tag) => new FakeEl(tag),
        createElementNS: (_ns, tag) => new FakeEl(tag),
        createTextNode: (text) => new FakeEl('#text', text),
        addEventListener: (e, fn) => { listeners[e] = fn; },
        removeEventListener: (e) => { delete listeners[e]; },
    };
}

const flatten = (el) => [el, ...(el.children || []).flatMap(flatten)];

test('real KaTeX 0.19.1 renders all core domains (algebra, matrices, calculus, stats, ML/DL, Big O, RAG) with MathML', () => {
    setKaTeXInstance(katex);
    clearMathRenderCache();

    const formulas = [
        ['quadratic', 'x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}', true],
        ['matrix', '\\begin{bmatrix} 1 & 2 \\\\ 3 & 4 \\end{bmatrix} \\vec{v}', true],
        ['cases', 'f(x) = \\begin{cases} x^2 & x \\ge 0 \\\\ -x & x < 0 \\end{cases}', true],
        ['integral', '\\int_{0}^{\\infty} e^{-x^2} dx = \\frac{\\sqrt{\\pi}}{2}', true],
        ['derivative', '\\frac{\\partial L}{\\partial w_i} = \\lim_{h \\to 0} \\frac{L(w+h)-L(w)}{h}', true],
        ['bayes', 'P(A \\mid B) = \\frac{P(B \\mid A) P(A)}{P(B)}', true],
        ['mse', '\\text{MSE} = \\frac{1}{n} \\sum_{i=1}^{n} (y_i - \\hat{y}_i)^2', true],
        ['softmax', '\\text{softmax}(z_i) = \\frac{e^{z_i}}{\\sum_{j=1}^{K} e^{z_j}}', true],
        ['attention', '\\text{Attention}(Q,K,V) = \\text{softmax}\\left(\\frac{QK^T}{\\sqrt{d_k}}\\right)V', true],
        ['cosine', '\\cos(\\theta) = \\frac{\\mathbf{A} \\cdot \\mathbf{B}}{\\|\\mathbf{A}\\| \\|\\mathbf{B}\\|}', true],
        ['bigo', 'O(n \\log n)', false],
    ];

    for (const [name, latex, display] of formulas) {
        const res = renderLatexToSafeMarkup(latex, display);
        assert.equal(res.ok, true, `KaTeX failed on ${name}: ${res.reason}`);
        assert.ok(res.html.includes('class="katex'), `missing katex html for ${name}`);
        assert.ok(res.mathml && res.mathml.includes('<math'), `missing MathML for ${name}`);
    }

    // Repeated formula hits LRU cache cleanly
    const beforeSize = getMathCacheStats().size;
    const cached = renderLatexToSafeMarkup('O(n \\log n)', false);
    assert.equal(cached.ok, true);
    assert.equal(getMathCacheStats().size, beforeSize);
});

test('currency ($100), shell variables ($HOME), inline code and fenced code blocks are NEVER misparsed as math', () => {
    setKaTeXInstance(katex);
    assert.equal(isLikelyInlineDollarMath('100'), false);
    assert.equal(isLikelyInlineDollarMath('100 và '), false);
    assert.equal(isLikelyInlineDollarMath('100 cho gói A và '), false);
    assert.equal(isLikelyInlineDollarMath(' x + 1 '), false);
    assert.equal(isLikelyInlineDollarMath('x^2 + y_i'), true);
    assert.equal(isLikelyInlineDollarMath('O(n \\log n)'), true);

    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const md = [
        'Học phí là $100 cho gói cơ bản và $200 cho gói nâng cao, hoặc dùng `$x^2$` trong code.',
        'Biến môi trường `$HOME` và giá trị \\$50 giữ nguyên.',
        '',
        '```javascript',
        'const total = `$${price} + $tax`;',
        'const latex = "$$\\frac{1}{2}$$";',
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md, new Set(), () => {});
    const all = flatten(root);

    assert.equal(all.filter(e => e.className === 'assistant-math-inline').length, 0);
    assert.equal(all.filter(e => e.className === 'assistant-math-block').length, 0);
    assert.ok(all.some(e => e.tag === 'code' && e.textContent.includes('$$\\frac{1}{2}$$')));
});

test('inline math, block math, toolbar source viewer, zoom modal, and citations all coexist cleanly', () => {
    setKaTeXInstance(katex);
    const doc = makeFakeDoc(true);
    const host = doc.createElement('div');
    doc.body.appendChild(host);

    let cited = null;
    const md = [
        'Công thức chuẩn hóa \\(z = \\frac{x - \\mu}{\\sigma}\\) và $O(n \\log n)$ [1].',
        '',
        '$$',
        '\\text{MSE} = \\frac{1}{n}\\sum_{i=1}^{n}(y_i - \\hat{y}_i)^2',
        '$$',
    ].join('\n');

    renderMarkdown(doc, host, md, new Set([1]), (n) => { cited = n; });
    const all = flatten(host);

    // 2 inline formulas + 1 block formula
    const inlines = all.filter(e => e.className === 'assistant-math-inline');
    const blocks = all.filter(e => e.className === 'assistant-math-block');
    assert.equal(inlines.length, 2);
    assert.equal(blocks.length, 1);
    assert.equal(blocks[0].attributes['data-latex'], '\\text{MSE} = \\frac{1}{n}\\sum_{i=1}^{n}(y_i - \\hat{y}_i)^2');

    // Citation [1] still works!
    const citeBtn = all.find(e => e.tag === 'button' && e.className === 'citation assistant-citation');
    assert.ok(citeBtn);
    citeBtn.events.click();
    assert.equal(cited, 1);

    // Toggle Source Viewer on block formula
    const sourceBtn = flatten(blocks[0]).find(e => e.tag === 'button' && e.textContent === 'Mã nguồn');
    const sourcePre = flatten(blocks[0]).find(e => e.className === 'assistant-math-source');
    assert.equal(sourcePre.hidden, true);
    sourceBtn.events.click();
    assert.equal(sourcePre.hidden, false);
    assert.equal(sourceBtn.textContent, 'Xem công thức');

    // Open Zoom Modal -> single dialog -> Escape closes & restores focus
    const zoomBtn = flatten(blocks[0]).find(e => e.tag === 'button' && e.textContent === 'Phóng to');
    zoomBtn.events.click();
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 1);
    doc.listeners.keydown({ key: 'Escape', preventDefault() {} });
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 0);
    assert.equal(zoomBtn.focused, true);
});

test('formulas inside Table Engine 2.0 and Chart Engine 2.0 render safely and export safe CSV text', () => {
    setKaTeXInstance(katex);
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const md = [
        '| Thuật toán | Độ phức tạp | Công thức |',
        '| --- | --- | --- |',
        '| QuickSort | $O(n \\log n)$ | $T(n) = 2T(n/2) + n$ |',
        '| Cosine | $O(d)$ | $\\frac{A \\cdot B}{\\|A\\|\\|B\\|}$ |',
        '',
        '```chart',
        JSON.stringify({
            title: 'Đồ thị hàm $f(x) = x^2$',
            description: 'Công thức đạo hàm $f\'(x) = 2x$',
            categories: ['1', '2', '3', '4'],
            series: [{ name: 'f(x)', values: [1, 4, 9, 16] }],
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md, new Set(), () => {});
    const all = flatten(root);

    // Table renders with math inline inside cells
    const tableCard = all.find(e => e.className === 'assistant-table-card');
    assert.ok(tableCard);
    assert.ok(flatten(tableCard).filter(e => e.className === 'assistant-math-inline').length >= 4);

    // Chart card header renders inline math OUTSIDE ECharts canvas
    const chartCard = all.find(e => e.className === 'assistant-chart-card');
    assert.ok(chartCard);
    assert.ok(flatten(chartCard).filter(e => e.className === 'assistant-math-inline').length >= 2);

    // Exporting formula-like cell to CSV neutralizes leading `=`
    const csv = serializeTableToCsv(['Công thức'], [['= x^2 + 1']]);
    assert.ok(csv.includes("'= x^2 + 1"));
});

test('streaming math safety holds back unclosed formulas and preserves raw fragment when stopped', () => {
    setKaTeXInstance(katex);
    const partial = 'Kết quả:\n$$\n\\frac{1}{n}\\sum_{i=1}^{n}';
    const split = splitIncompleteTrailingMath(partial);
    assert.equal(split.hasIncompleteMath, true);
    assert.equal(split.safeMarkdown, 'Kết quả:');
    assert.ok(split.trailingFragment.includes('\\frac{1}{n}'));

    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    renderStreamingMarkdown(doc, root, partial, new Set(), () => {}, { stopped: true });
    const all = flatten(root);
    assert.equal(all.filter(e => e.className === 'assistant-math-block').length, 0);
    assert.ok(all.some(e => e.className === 'assistant-math-source' && flatten(e).some(c => c.textContent.includes('\\frac{1}{n}'))));
    assert.ok(all.some(e => e.className === 'assistant-table-streaming-hint' && e.textContent.includes('Công thức chưa hoàn thành')));
});

test('security hardening blocks XSS commands, macro bombs, oversized inputs, and falls back when KaTeX unavailable', () => {
    setKaTeXInstance(katex);

    // 1. Forbidden commands (XSS / href / htmlData)
    assert.equal(renderLatexToSafeMarkup('\\href{javascript:alert(1)}{click}', false).reason, 'FORBIDDEN_COMMAND');
    assert.equal(renderLatexToSafeMarkup('\\htmlData{foo=bar}{x}', false).reason, 'FORBIDDEN_COMMAND');

    // 2. Macro expansion DoS bomb blocked by maxExpand: 250
    const bomb = renderLatexToSafeMarkup('\\def\\a{\\a\\a}\\a', true);
    assert.equal(bomb.ok, false);
    assert.equal(bomb.reason, 'MACRO_ABUSE');

    // 3. Unbalanced braces & oversized formula
    assert.equal(validateFormulaSource('\\frac{1}{2').reason, 'UNBALANCED_BRACES');
    assert.equal(validateFormulaSource('x+'.repeat(2000)).reason, 'TOO_LONG');

    // 4. Graceful fallback when KaTeX fails to load
    setKaTeXInstance(null);
    clearMathRenderCache();
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    renderMarkdown(doc, root, 'Công thức $x^2 + 1$', new Set(), () => {});
    const all = flatten(root);
    assert.ok(all.some(e => e.className === 'assistant-math-inline' && e.attributes['data-latex'] === 'x^2 + 1'));

    // Restore real KaTeX instance for any downstream tests
    setKaTeXInstance(katex);
});

test('pure JS vector and statistical math helpers compute accurately without eval', () => {
    assert.equal(computeDotProduct([1, 2, 3], [4, 5, 6]), 32);
    assert.ok(Math.abs(computeCosineSimilarity([1, 0], [1, 0]) - 1) < 1e-9);
    assert.equal(computeCosineSimilarity([0, 0], [1, 2]), null);
    assert.equal(computeEuclideanDistance([0, 0], [3, 4]), 5);
    assert.equal(computeManhattanDistance([1, 2], [4, 6]), 7);
    const st = computeVectorStats([2, 4, 4, 4, 5, 5, 7, 9]);
    assert.equal(st.mean, 5);
    assert.equal(st.variance, 4);
    assert.equal(st.stdDev, 2);
});
