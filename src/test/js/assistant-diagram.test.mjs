import test from 'node:test';
import assert from 'node:assert/strict';
import {
    DIAGRAM_LIMITS,
    EDUREPO_DIAGRAM_TEMPLATES,
    analyzeTableForDiagram,
    attachSafeNodeInteraction,
    buildMermaidFromTable,
    buildStandaloneExportSvg,
    changeFlowchartDirection,
    clearDiagramRenderCache,
    detectDiagramType,
    detectFlowchartDirection,
    disposeAllAssistantDiagrams,
    escapeMermaidLabel,
    extractMermaidErrorLine,
    extractSvgDimensions,
    getActiveDiagramCount,
    getDiagramCacheSize,
    getEduRepoDiagramTemplate,
    jsonToMermaid,
    openDiagramEditorModal,
    renderDiagramCard,
    renderMermaidDiagrams,
    sanitizeSvgMarkup,
    setMermaidInstance,
    validateMermaidSource,
} from '../../main/resources/static/js/assistant-mermaid.js';
import { renderMarkdown } from '../../main/resources/static/js/assistant-markdown.js';
import { renderEnhancedTable } from '../../main/resources/static/js/assistant-table.js';
import { closeActiveRichModal, getActiveRichModal } from '../../main/resources/static/js/assistant-modal-manager.js';

class FakeEl {
    constructor(tag) {
        this.tag = String(tag).toLowerCase();
        this.tagName = this.tag.toUpperCase();
        this.children = [];
        this.parentNode = null;
        this.events = {};
        this.attributes = {};
        this.dataset = {};
        this.className = '';
        this.hidden = false;
        this.disabled = false;
        this.style = {};
        this.value = '';
        this.offsetParent = {};
        this._textContent = '';
        const self = this;
        this.classList = {
            add: (...cls) => {
                const set = new Set(self.className.split(/\s+/).filter(Boolean));
                cls.forEach(c => set.add(c));
                self.className = [...set].join(' ');
            },
            remove: (...cls) => {
                const set = new Set(self.className.split(/\s+/).filter(Boolean));
                cls.forEach(c => set.delete(c));
                self.className = [...set].join(' ');
            },
            contains: (c) => self.className.split(/\s+/).filter(Boolean).includes(c),
        };
    }
    get textContent() {
        if (this.children.length === 0) return this._textContent;
        return this.children.map(c => c.textContent).join('');
    }
    set textContent(v) {
        this._textContent = String(v ?? '');
        this.children = [];
    }
    append(...nodes) {
        for (const n of nodes) {
            if (n == null) continue;
            const node = typeof n === 'string' ? makeText(n) : n;
            node.parentNode = this;
            this.children.push(node);
        }
    }
    appendChild(n) { this.append(n); return n; }
    replaceChildren(...nodes) {
        this.children = [];
        this._textContent = '';
        this.append(...nodes);
    }
    replaceWith(node) {
        if (!this.parentNode) return;
        const idx = this.parentNode.children.indexOf(this);
        if (idx !== -1) {
            node.parentNode = this.parentNode;
            this.parentNode.children[idx] = node;
            this.parentNode = null;
        }
    }
    contains(target) {
        if (this === target) return true;
        return this.children.some(c => typeof c.contains === 'function' && c.contains(target));
    }
    remove() {
        if (this.parentNode) {
            const idx = this.parentNode.children.indexOf(this);
            if (idx !== -1) this.parentNode.children.splice(idx, 1);
            this.parentNode = null;
        }
    }
    setAttribute(k, v) {
        this.attributes[k] = String(v);
        if (k === 'class') this.className = String(v);
        if (k.startsWith('data-')) {
            const camel = k.slice(5).replace(/-([a-z])/g, (_, ch) => ch.toUpperCase());
            this.dataset[camel] = String(v);
        }
    }
    getAttribute(k) {
        if (k === 'class') return this.className;
        return this.attributes[k] ?? null;
    }
    addEventListener(e, fn) {
        if (!this.events[e]) this.events[e] = [];
        this.events[e].push(fn);
    }
    removeEventListener(e, fn) {
        if (!this.events[e]) return;
        this.events[e] = this.events[e].filter(f => f !== fn);
    }
    dispatch(e, ev = {}) {
        const eventObj = { target: this, preventDefault() {}, stopPropagation() {}, ...ev };
        for (const fn of [...(this.events[e] || [])]) fn(eventObj);
    }
    click() { this.dispatch('click'); }
    focus() { this.focused = true; }
    closest(sel) {
        let cur = this;
        while (cur) {
            if (matchesSelector(cur, sel)) return cur;
            cur = cur.parentNode;
        }
        return null;
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
    querySelectorAll(sel) {
        const out = [];
        const walk = (node) => {
            for (const c of node.children || []) {
                if (matchesSelector(c, sel)) out.push(c);
                walk(c);
            }
        };
        walk(this);
        return out;
    }
}

function makeText(t) {
    const e = new FakeEl('#text');
    e._textContent = String(t ?? '');
    return e;
}

function matchesSelector(el, sel) {
    if (!el || el.tag === '#text') return false;
    return sel.split(',').some(part => {
        const s = part.trim();
        if (!s) return false;
        // Support compound like pre code.language-mermaid or .cls[attr]
        const tokens = s.split(/\s+/);
        if (tokens.length > 1) {
            const last = tokens[tokens.length - 1];
            if (!matchesSimple(el, last)) return false;
            let cur = el.parentNode;
            for (let i = tokens.length - 2; i >= 0; i--) {
                while (cur && !matchesSimple(cur, tokens[i])) cur = cur.parentNode;
                if (!cur) return false;
                cur = cur.parentNode;
            }
            return true;
        }
        return matchesSimple(el, s);
    });
}

function matchesSimple(el, s) {
    let rest = s;
    const tagMatch = rest.match(/^([a-z0-9_-]+)/i);
    if (tagMatch) {
        if (el.tag !== tagMatch[1].toLowerCase()) return false;
        rest = rest.slice(tagMatch[0].length);
    }
    for (const m of rest.matchAll(/\.([a-zA-Z0-9_-]+)/g)) {
        if (!el.classList.contains(m[1])) return false;
    }
    for (const m of rest.matchAll(/\[([^\]=]+)(?:="([^"]*)")?\]/g)) {
        const attrVal = el.getAttribute(m[1]);
        if (m[2] !== undefined) {
            if (attrVal !== m[2]) return false;
        } else if (attrVal === null) {
            return false;
        }
    }
    return true;
}

function makeDoc() {
    const body = new FakeEl('body');
    body.style.overflow = '';
    const listeners = {};
    const doc = {
        body,
        activeElement: null,
        createElement: (t) => { const el = new FakeEl(t); el.ownerDocument = doc; return el; },
        createElementNS: (_ns, t) => { const el = new FakeEl(t); el.ownerDocument = doc; return el; },
        createTextNode: (t) => { const el = makeText(t); el.ownerDocument = doc; return el; },
        addEventListener: (e, fn) => {
            if (!listeners[e]) listeners[e] = [];
            listeners[e].push(fn);
        },
        removeEventListener: (e, fn) => {
            if (!listeners[e]) return;
            listeners[e] = listeners[e].filter(f => f !== fn);
        },
        dispatch: (e, ev = {}) => {
            for (const fn of [...(listeners[e] || [])]) fn({ preventDefault() {}, stopPropagation() {}, ...ev });
        },
        querySelector: (sel) => body.querySelector(sel),
        querySelectorAll: (sel) => body.querySelectorAll(sel),
    };
    return doc;
}

function installMockMermaid() {
    const calls = [];
    setMermaidInstance({
        initialize() {},
        async render(id, code) {
            calls.push({ id, code });
            if (code.includes('SYNTAX_ERROR_TRIGGER')) {
                throw new Error('Parse error on line 2');
            }
            return {
                svg: `<svg id="${id}" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 320 120"><g><rect x="10" y="10" width="120" height="40"/><text x="20" y="34">EduRepo Diagram</text></g></svg>`,
            };
        },
    });
    return calls;
}

test('Diagram 5.0: detects all 9 supported Mermaid families and explicitly rejects mindmap (Phase 6)', () => {
    const samples = [
        ['flowchart TD\nA --> B', 'Flowchart'],
        ['graph LR\nA --> B', 'Flowchart'],
        ['sequenceDiagram\nA->>B: Hello', 'Sequence Diagram'],
        ['classDiagram\nclass User', 'Class Diagram'],
        ['erDiagram\nUSER ||--o{ DOC : owns', 'Entity Relationship Diagram'],
        ['stateDiagram-v2\n[*] --> Ready', 'State Diagram'],
        ['architecture-beta\nservice api(server)[API]', 'Architecture Diagram'],
        ['gitGraph\ncommit', 'Git Graph'],
        ['timeline\ntitle Roadmap\n2026 : Release', 'Timeline'],
        ['gantt\ntitle Sprint\nTask :a1, 2026-01-01, 3d', 'Gantt Chart'],
    ];
    for (const [src, expectedType] of samples) {
        assert.equal(detectDiagramType(src), expectedType, `Expected ${expectedType} for ${src}`);
        const validation = validateMermaidSource(src);
        assert.equal(validation.valid, true, `Expected valid for ${expectedType}`);
    }

    const mindmapRes = validateMermaidSource('mindmap\n  root((AI))\n    RAG');
    assert.equal(mindmapRes.valid, false);
    assert.equal(mindmapRes.reason, 'UNSUPPORTED_TYPE');
});

test('Diagram 5.0 Security: blocks malicious directives, JS callbacks, oversize payloads, and >100 nodes', () => {
    const evilDirective = validateMermaidSource('%%{init: {"securityLevel": "loose"}}%%\nflowchart TD\nA-->B');
    assert.equal(evilDirective.valid, false);
    assert.equal(evilDirective.reason, 'FORBIDDEN_DIRECTIVE');

    const evilClick = validateMermaidSource('flowchart TD\nA[Start] --> B[End]\nclick A "javascript:alert(1)"');
    assert.equal(evilClick.valid, false);
    assert.equal(evilClick.reason, 'FORBIDDEN_CALLBACK');

    const huge = 'flowchart TD\n' + 'A --> B\n'.repeat(5000);
    assert.ok(huge.length > DIAGRAM_LIMITS.MAX_SOURCE_CHARS);
    const tooLarge = validateMermaidSource(huge);
    assert.equal(tooLarge.valid, false);
    assert.equal(tooLarge.reason, 'TOO_LARGE');

    const lines = ['flowchart TD'];
    for (let i = 1; i <= 110; i++) lines.push(`N${i}[Node ${i}] --> N${i + 1}[Node ${i + 1}]`);
    const tooMany = validateMermaidSource(lines.join('\n'));
    assert.equal(tooMany.valid, false);
    assert.equal(tooMany.reason, 'TOO_MANY_NODES');
});

test('Diagram 5.0 Security: sanitizeSvgMarkup strips script, foreignObject, inline handlers, and external hrefs', () => {
    const dirty = `<svg xmlns="http://www.w3.org/2000/svg" onload="alert(1)">
        <script>alert("xss")</script>
        <foreignObject><body xmlns="http://www.w3.org/1999/xhtml"><img src=x onerror=alert(2)/></body></foreignObject>
        <g onclick="steal()">
            <a href="javascript:alert(3)"><text>Click</text></a>
            <image xlink:href="https://evil.example/tracker.svg" width="10" height="10"/>
            <use href="#safe-marker"/>
            <rect x="0" y="0" width="50" height="30"/>
        </g>
    </svg>`;
    const result = sanitizeSvgMarkup(dirty);
    assert.ok(result && typeof result.serialized === 'string');
    const clean = result.serialized;
    assert.ok(!/<script/i.test(clean), 'script tag stripped');
    assert.ok(!/<foreignObject/i.test(clean), 'foreignObject stripped');
    assert.ok(!/onload\s*=/i.test(clean), 'onload stripped');
    assert.ok(!/onclick\s*=/i.test(clean), 'onclick stripped');
    assert.ok(!/javascript:/i.test(clean), 'javascript: href stripped');
    assert.ok(!/https:\/\/evil\.example/i.test(clean), 'external xlink:href stripped');
    assert.ok(clean.includes('#safe-marker'), 'internal fragment href preserved');
    assert.ok(clean.includes('<rect'), 'safe SVG geometry preserved');
});

test('Diagram 5.0 Local JSON -> Mermaid Generator: flowchart, sequence, er, state & validation guards', () => {
    const flow = jsonToMermaid({
        type: 'flowchart',
        direction: 'LR',
        title: 'Luồng xử lý tài liệu',
        nodes: [
            { id: 'upload', label: 'Tải lên "PDF" <script>', shape: 'stadium' },
            { id: 'check', label: 'Hợp lệ?', shape: 'diamond' },
            { id: 'done', label: 'Xuất bản', shape: 'round' },
        ],
        edges: [
            { from: 'upload', to: 'check', label: 'Kiểm tra' },
            { from: 'check', to: 'done', label: 'Đạt' },
        ],
    });
    assert.equal(typeof flow, 'string');
    assert.ok(flow.startsWith('flowchart LR'));
    assert.ok(!flow.includes('<script>'));

    const seq = jsonToMermaid({
        type: 'sequence',
        participants: [{ id: 'U', label: 'Người dùng' }, { id: 'S', label: 'Spring Boot' }],
        messages: [{ from: 'U', to: 'S', label: 'Gửi câu hỏi' }, { from: 'S', to: 'U', label: 'Trả lời', dashed: true }],
    });
    assert.equal(typeof seq, 'string');
    assert.ok(seq.startsWith('sequenceDiagram'));
    assert.ok(seq.includes('S-->>U: Trả lời'));

    const er = jsonToMermaid({
        type: 'er',
        entities: [
            { name: 'USER', fields: [{ type: 'BIGINT', name: 'id', key: 'PK' }] },
            { name: 'DOCUMENT', fields: [{ type: 'BIGINT', name: 'id', key: 'PK' }] },
        ],
        relations: [{ from: 'USER', to: 'DOCUMENT', cardinality: '||--o{', label: 'uploads' }],
    });
    assert.equal(typeof er, 'string');
    assert.ok(er.startsWith('erDiagram'));

    const state = jsonToMermaid({
        type: 'state',
        transitions: [{ from: '[*]', to: 'DRAFT', label: 'Init' }, { from: 'DRAFT', to: 'PUBLISHED', label: 'Approve' }],
    });
    assert.equal(typeof state, 'string');
    assert.ok(state.startsWith('stateDiagram-v2'));

    const badRef = jsonToMermaid({
        type: 'flowchart',
        nodes: [{ id: 'A', label: 'Only A' }],
        edges: [{ from: 'A', to: 'MISSING' }],
    });
    assert.equal(badRef, null);

    const badMindmap = jsonToMermaid({ type: 'mindmap', nodes: [] });
    assert.equal(badMindmap, null);

    assert.ok(!escapeMermaidLabel('<script>"test"</script>').includes('<script>'));
});

test('Diagram 5.0 Verified EduRepo Workflow Templates: all 6 core workflows pass validation', () => {
    const keys = ['auth', 'document_workflow', 'ai_rag', 'ai_memory', 'system_architecture', 'erd_core'];
    for (const k of keys) {
        const tpl = getEduRepoDiagramTemplate(k);
        assert.ok(tpl && tpl.source && tpl.title, `Template ${k} exists`);
        const val = validateMermaidSource(tpl.source);
        assert.equal(val.valid, true, `Template ${k} valid: ${val.message || ''}`);
    }
    assert.equal(Object.keys(EDUREPO_DIAGRAM_TEMPLATES).length, 6);
});

test('Diagram 5.0 Table-to-Diagram Bridge: converts explicit Source/Target tables and ignores normal tables', async () => {
    installMockMermaid();
    const doc = makeDoc();

    const relHeaders = ['Source', 'Target', 'Relationship'];
    const relRows = [
        ['Browser', 'Spring Controller', 'HTTPS POST'],
        ['Spring Controller', 'Hybrid RAG', 'Search'],
        ['Hybrid RAG', 'MySQL', 'Fetch chunks'],
    ];
    const analysis = analyzeTableForDiagram(relHeaders, relRows);
    assert.equal(analysis.diagrammable, true);
    const built = buildMermaidFromTable(relHeaders, relRows);
    assert.equal(typeof built, 'string');
    assert.ok(built.startsWith('flowchart LR'));

    // Non-relational score table must NOT be diagrammable
    const normalAnalysis = analyzeTableForDiagram(['Môn học', 'Điểm'], [['CTDL', '9.0'], ['CSDL', '8.5']]);
    assert.equal(normalAnalysis.diagrammable, false);

    // Full Table UI integration: renders "Sơ đồ" toggle button on Source/Target table
    const tableCard = renderEnhancedTable(doc, { headers: relHeaders, rows: relRows });
    const buttons = tableCard.querySelectorAll('button');
    const diagramBtn = buttons.find(b => b.textContent.includes('Sơ đồ'));
    assert.ok(diagramBtn, 'Table card renders Sơ đồ toggle button for Source/Target table');
    diagramBtn.click();
    await new Promise(r => setTimeout(r, 10));
    assert.ok(tableCard.querySelector('.assistant-diagram-card'), 'Clicking Sơ đồ mounts Diagram Card');

    // Toggle back to table cleans up diagram
    diagramBtn.click();
    assert.equal(tableCard.querySelector('.assistant-diagram-card'), null);
    disposeAllAssistantDiagrams();
});

test('Diagram 5.0 Interactive Card: zoom, source toggle, fullscreen modal, split-view editor & lifecycle cleanup', async () => {
    const calls = installMockMermaid();
    const doc = makeDoc();
    const card = renderDiagramCard(doc, 'flowchart TD\nA[Người dùng] --> B[EduRepo]', { title: 'Sơ đồ kiểm thử' });
    doc.body.append(card);
    await new Promise(r => setTimeout(r, 15));

    assert.equal(calls.length, 1);
    assert.equal(getActiveDiagramCount(), 1);
    assert.equal(card.getAttribute('data-diagram-type'), 'Flowchart');

    // Zoom in & Reset
    const zoomBadge = card.querySelector('.assistant-diagram-zoom-badge');
    assert.equal(zoomBadge.textContent, '100%');
    const zoomInBtn = card.querySelectorAll('button').find(b => b.getAttribute('aria-label') === 'Phóng to mức zoom');
    const resetBtn = card.querySelectorAll('button').find(b => b.textContent.includes('Đặt lại góc nhìn'));
    zoomInBtn.click();
    assert.equal(zoomBadge.textContent, '125%');
    resetBtn.click();
    assert.equal(zoomBadge.textContent, '100%');

    // Toggle source
    const sourceBtn = card.querySelectorAll('button').find(b => b.textContent.includes('Mã nguồn'));
    const sourcePre = card.querySelector('.assistant-diagram-source');
    assert.equal(sourcePre.hidden, true);
    sourceBtn.click();
    assert.equal(sourcePre.hidden, false);
    sourceBtn.click();
    assert.equal(sourcePre.hidden, true);

    // Fullscreen modal via unified modal manager + Escape cleanup
    const expandBtn = card.querySelectorAll('button').find(b => b.textContent.includes('Phóng to'));
    expandBtn.click();
    assert.ok(getActiveRichModal(), 'Fullscreen modal opened via unified modal manager');
    doc.dispatch('keydown', { key: 'Escape' });
    assert.equal(getActiveRichModal(), null, 'Escape closes fullscreen modal');

    // Split-View Editor modal: edit, apply
    let appliedSrc = null;
    const editorState = {
        title: 'Sơ đồ kiểm thử',
        originalSource: 'flowchart TD\nA --> B',
        editedSource: 'flowchart TD\nA --> B',
    };
    openDiagramEditorModal(doc, editorState, {
        onApply: (next) => { appliedSrc = next; },
    });
    assert.ok(getActiveRichModal(), 'Split-view editor modal opened');
    const ta = doc.body.querySelector('.assistant-code-fallback-textarea');
    assert.ok(ta, 'Fallback/Monaco editor textarea mounted');
    ta.value = 'flowchart TD\nA --> B\nB --> C';
    ta.dispatch('input');
    const applyBtn = doc.body.querySelectorAll('button').find(b => b.textContent.includes('Áp dụng'));
    applyBtn.click();
    assert.equal(appliedSrc, 'flowchart TD\nA --> B\nB --> C');
    assert.equal(getActiveRichModal(), null, 'Applying closes editor modal');

    closeActiveRichModal();
    disposeAllAssistantDiagrams();
    assert.equal(getActiveDiagramCount(), 0);
});

test('Diagram 5.0 Markdown Pipeline: fenced ```diagram JSON renders card, streaming stays safe, ```mermaid upgrades', async () => {
    installMockMermaid();
    const doc = makeDoc();

    const unclosedStreamMd = '```diagram\n{"type":"flowchart","title":"RAG","nodes":[{"id":"q","label":"Query"}';
    const jsonMd = '```diagram\n{"type":"flowchart","title":"RAG","nodes":[{"id":"q","label":"Query"},{"id":"a","label":"Answer"}],"edges":[{"from":"q","to":"a"}]}\n```';
    const hostStreaming = doc.createElement('div');
    renderMarkdown(doc, hostStreaming, unclosedStreamMd, [], () => {}, { streaming: true });
    assert.equal(hostStreaming.querySelector('.assistant-diagram-card'), null, 'Unclosed streaming diagram block does not prematurely mount card');

    const hostComplete = doc.createElement('div');
    renderMarkdown(doc, hostComplete, jsonMd, [], () => {});
    assert.ok(hostComplete.querySelector('.assistant-diagram-card'), 'Completed ```diagram JSON mounts Diagram Card');

    // Legacy ```mermaid compatibility: renderMarkdown keeps .assistant-code-block[data-language="mermaid"], then renderMermaidDiagrams upgrades it
    const mmdHost = doc.createElement('div');
    renderMarkdown(doc, mmdHost, '```mermaid\nsequenceDiagram\nA->>B: Ping\n```', [], () => {});
    assert.ok(mmdHost.querySelector('.assistant-code-block[data-language="mermaid"]'));
    await renderMermaidDiagrams(mmdHost);
    const upgradedCard = mmdHost.querySelector('.assistant-diagram-card');
    assert.ok(upgradedCard, 'renderMermaidDiagrams replaces mermaid code block with interactive Diagram Card');
    assert.equal(upgradedCard.getAttribute('data-diagram-type'), 'Sequence Diagram');

    disposeAllAssistantDiagrams();
    setMermaidInstance(null);
});

test('Diagram 5.1 Regression: pure-presentation layout direction switcher, error line extraction, and viewBox export normalization', () => {
    const src = 'flowchart TD\n    A["Bắt đầu"] --> B["Kết thúc"]';
    assert.equal(detectFlowchartDirection(src), 'TD');
    const lr = changeFlowchartDirection(src, 'LR');
    assert.equal(lr, 'flowchart LR\n    A["Bắt đầu"] --> B["Kết thúc"]');
    assert.equal(detectFlowchartDirection(lr), 'LR');
    // Must not alter non-flowchart diagrams
    assert.equal(changeFlowchartDirection('sequenceDiagram\nA->>B: Hi', 'LR'), null);

    // Error line extraction
    assert.equal(extractMermaidErrorLine(new Error('Parse error on line 4:\nUnexpected token')), 4);
    assert.equal(extractMermaidErrorLine(new Error('Unknown error')), null);

    // ViewBox-aware export SVG normalization (fixes tiny 200x300 collapsed PNG bug!)
    const responsiveSvg = '<svg id="m1" width="100%" viewBox="0 0 1240 680" style="max-width:1240px;"><rect width="1240" height="680"/></svg>';
    const dims = extractSvgDimensions(responsiveSvg);
    assert.deepEqual({ width: dims.width, height: dims.height }, { width: 1240, height: 680 });
    const standalone = buildStandaloneExportSvg(responsiveSvg);
    assert.equal(standalone.width, 1240);
    assert.equal(standalone.height, 680);
    assert.ok(standalone.svg.includes('width="1240" height="680"'));
    assert.ok(standalone.svg.includes('xmlns="http://www.w3.org/2000/svg"'));
});

test('Diagram 5.1 Regression: hardened SVG/directive security, LRU render cache, and zero unsaved preview mutation', async () => {
    const calls = installMockMermaid();
    clearDiagramRenderCache();

    // Hardened directive & SVG sanitizer checks
    assert.equal(validateMermaidSource('%%{init:{"maxTextSize":999999}}%%\nflowchart TD\nA-->B').valid, false);
    assert.equal(validateMermaidSource('flowchart TD\nA-->B\nclick A href "javascript:alert(1)"').valid, false);
    const evilSvg = '<svg><style>@import url("https://evil.test/x.css");</style><animateTransform/><link href="https://evil.test"/><rect/></svg>';
    const cleaned = sanitizeSvgMarkup(evilSvg).serialized;
    assert.ok(!/@import/i.test(cleaned));
    assert.ok(!/<animateTransform/i.test(cleaned));
    assert.ok(!/<link/i.test(cleaned));

    // LRU Cache prevents redundant mermaid.render() calls on identical diagram source
    const doc = makeDoc();
    const card1 = renderDiagramCard(doc, 'flowchart TD\nA --> B');
    await new Promise(r => setTimeout(r, 15));
    const card2 = renderDiagramCard(doc, 'flowchart TD\nA --> B');
    await new Promise(r => setTimeout(r, 15));
    assert.equal(calls.length, 1, 'Second identical diagram served from bounded LRU cache');
    assert.equal(getDiagramCacheSize(), 1);

    // Unsaved Live Preview cancel (Escape) MUST NOT mutate card stateObj.lastSerializedSvg!
    const stateObj = {
        title: 'Test',
        diagramType: 'Flowchart',
        originalSource: 'flowchart TD\nA --> B',
        editedSource: 'flowchart TD\nA --> B',
        lastSerializedSvg: '<svg id="original"></svg>',
    };
    openDiagramEditorModal(doc, stateObj, {});
    const ta = doc.body.querySelector('.assistant-code-fallback-textarea');
    ta.value = 'flowchart TD\nA --> B\nB --> C';
    ta.dispatch('input');
    await new Promise(r => setTimeout(r, 340)); // wait for debounced live preview
    doc.dispatch('keydown', { key: 'Escape' });
    assert.equal(stateObj.lastSerializedSvg, '<svg id="original"></svg>', 'Cancelled editor preview did not corrupt card export SVG');
    assert.equal(stateObj.editedSource, 'flowchart TD\nA --> B');

    // Mobile split tabs toggle cleanly
    openDiagramEditorModal(doc, stateObj, {});
    const previewTab = doc.body.querySelectorAll('button').find(b => b.textContent.includes('Xem trước'));
    const splitEl = doc.body.querySelector('.assistant-diagram-split');
    assert.equal(splitEl.getAttribute('data-mobile-pane'), 'editor');
    previewTab.click();
    assert.equal(splitEl.getAttribute('data-mobile-pane'), 'preview');
    closeActiveRichModal();

    disposeAllAssistantDiagrams();
    clearDiagramRenderCache();
    setMermaidInstance(null);
});

test('Diagram 5.1 Regression: safe structural node highlighting selects node, related edges & clears on re-click', () => {
    const doc = makeDoc();
    const svg = doc.createElement('svg');
    const nA = doc.createElement('g');
    nA.className = 'node';
    nA.setAttribute('id', 'eds1_flowchart-A-0');
    const nB = doc.createElement('g');
    nB.className = 'node';
    nB.setAttribute('id', 'eds1_flowchart-B-1');
    const nC = doc.createElement('g');
    nC.className = 'node';
    nC.setAttribute('id', 'eds1_flowchart-C-2');
    const edgeAB = doc.createElement('path');
    edgeAB.className = 'flowchart-link LS-A LE-B';
    const edgeBC = doc.createElement('path');
    edgeBC.className = 'flowchart-link LS-B LE-C';
    svg.append(nA, nB, nC, edgeAB, edgeBC);

    const cleanup = attachSafeNodeInteraction(svg, null);
    // Simulate click on node A
    svg.dispatch('click', { target: nA });
    assert.equal(nA.classList.contains('is-node-selected'), true);
    assert.equal(nB.classList.contains('is-node-related'), true);
    assert.equal(nC.classList.contains('is-dimmed'), true);
    assert.equal(edgeAB.classList.contains('is-edge-related'), true);
    assert.equal(edgeBC.classList.contains('is-dimmed'), true);

    // Re-click node A clears selection
    svg.dispatch('click', { target: nA });
    assert.equal(nA.classList.contains('is-node-selected'), false);
    assert.equal(nC.classList.contains('is-dimmed'), false);
    cleanup();
});
