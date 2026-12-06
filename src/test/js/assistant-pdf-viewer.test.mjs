import test from 'node:test';
import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';

const source = await readFile(new URL('../../main/resources/static/js/assistant-pdf-viewer.js', import.meta.url), 'utf8');
const mod = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'));

class SafeElement {
    constructor(tag) {
        this.tag = tag;
        this.children = [];
        this.attributes = {};
        this.dataset = {};
        this.style = {};
        this.textContent = '';
        this.className = '';
        this.classList = {
            values: new Set(),
            toggle: (name, enabled) => enabled ? this.classList.values.add(name) : this.classList.values.delete(name)
        };
    }
    set innerHTML(_) {
        throw new Error('innerHTML is forbidden in assistant-pdf-viewer.js');
    }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    replaceChildren(...nodes) { this.children = [...nodes]; }
    append(...nodes) { this.children.push(...nodes); }
}

const fakeDoc = {
    createElement: tag => new SafeElement(tag),
    getElementById: id => id === 'pdf-source-payload' ? fakeDoc._payloadEl : null,
    _payloadEl: null
};

test('renders exact percentage highlight overlays for single-line, multi-line, and end-of-page boxes', () => {
    const container = new SafeElement('div');
    const payload = {
        page: 3,
        highlightStatus: 'AVAILABLE',
        highlightBoxes: [
            { page: 3, x: 59.5, y: 168.4, width: 297.5, height: 16.84, pageWidth: 595, pageHeight: 842, blockIndex: 2, lineIndex: 0 },
            { page: 3, x: 59.5, y: 757.8, width: 238.0, height: 16.84, pageWidth: 595, pageHeight: 842, blockIndex: 2, lineIndex: 1 }
        ]
    };

    const res = mod.renderHighlightLayer(fakeDoc, container, payload, 3, true);
    assert.equal(res.status, 'AVAILABLE');
    assert.equal(res.boxes.length, 2);
    assert.equal(container.children.length, 2);
    assert.equal(container.children[0].dataset.primaryHighlight, 'true');
    assert.equal(container.children[0].style.left, '10.0000%');
    assert.equal(container.children[0].style.top, '20.0000%');
    assert.equal(container.children[0].style.width, '50.0000%');
    assert.equal(container.children[1].style.top, '90.0000%');
});

test('existing PDF annotations and PDF.js text selection never become EduRepo overlays', () => {
    const page = new SafeElement('div');
    const canvas = new SafeElement('canvas'); // PDF annotations are painted inside the canvas.
    const textLayer = new SafeElement('div'); // Browser selection belongs to PDF.js text layer.
    const overlayLayer = new SafeElement('div');
    page.append(canvas, overlayLayer, textLayer);
    const payload = { page: 2, highlightStatus: 'HIGHLIGHT_UNAVAILABLE', highlightBoxes: [] };
    const result = mod.renderHighlightLayer(fakeDoc, overlayLayer, payload, 2, true);
    assert.equal(result.status, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(overlayLayer.children.length, 0);
    assert.equal(page.children.length, 3);
});

test('runtime PDF.js failure updates the visible badge without inventing overlays', () => {
    const anchor = new SafeElement('aside');
    const badge = new SafeElement('span');
    mod.syncHighlightIndicator(anchor, badge, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(badge.textContent, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(anchor.classList.values.has('is-unavailable'), true);
    mod.syncHighlightIndicator(anchor, badge, 'AVAILABLE');
    assert.equal(badge.textContent, 'Highlight đã xác thực');
    assert.equal(anchor.classList.values.has('is-available'), true);
});

test('renders zero overlays and returns HIGHLIGHT_UNAVAILABLE when boxes missing, corrupted, status unavailable, or PDF has no text layer', () => {
    const baseBox = { page: 2, x: 50, y: 100, width: 200, height: 14, pageWidth: 595, pageHeight: 842, blockIndex: 0, lineIndex: 0 };

    // 1. Backend marked HIGHLIGHT_UNAVAILABLE
    const c1 = new SafeElement('div');
    assert.equal(mod.renderHighlightLayer(fakeDoc, c1, { page: 2, highlightStatus: 'HIGHLIGHT_UNAVAILABLE', highlightBoxes: [baseBox] }, 2, true).status, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(c1.children.length, 0);

    // 2. Missing boxes
    const c2 = new SafeElement('div');
    assert.equal(mod.renderHighlightLayer(fakeDoc, c2, { page: 2, highlightStatus: 'AVAILABLE', highlightBoxes: [] }, 2, true).status, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(c2.children.length, 0);

    // 3. PDF page without text layer (scan)
    const c3 = new SafeElement('div');
    assert.equal(mod.renderHighlightLayer(fakeDoc, c3, { page: 2, highlightStatus: 'AVAILABLE', highlightBoxes: [baseBox] }, 2, false).status, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(c3.children.length, 0);

    // 4. Out-of-bounds / mismatched-page box
    const c4 = new SafeElement('div');
    const badBox = { ...baseBox, x: 900 };
    assert.equal(mod.renderHighlightLayer(fakeDoc, c4, { page: 2, highlightStatus: 'AVAILABLE', highlightBoxes: [badBox] }, 2, true).status, 'HIGHLIGHT_UNAVAILABLE');
    assert.equal(c4.children.length, 0);
});

test('accepts only authenticated same-origin source file URLs and never reads URL query parameters or uses innerHTML', () => {
    assert.equal(mod.isSafeSourceFileUrl('/api/assistant/messages/msg-123_abc/sources/1/file'), true);
    assert.equal(mod.isSafeSourceFileUrl('/api/admin/assistant/rubric/drafts/draft-123_abc/evidence/chunk-9/file'), true);
    assert.equal(mod.isSafeSourceFileUrl('/api/reviews/ai/drafts/draft-123_abc/evidence/chunk-9/file'), true);
    assert.equal(mod.isSafeSourceFileUrl('https://evil.test/api/assistant/messages/m1/sources/1/file'), false);
    assert.equal(mod.isSafeSourceFileUrl('javascript:alert(1)'), false);
    assert.equal(mod.isSafeSourceFileUrl('/download/1'), false);

    fakeDoc._payloadEl = {
        textContent: JSON.stringify({
            fileUrl: '/api/assistant/messages/m1/sources/1/file',
            page: 2,
            quote: '<script>alert(1)</script>',
            highlightStatus: 'AVAILABLE'
        })
    };
    const parsed = mod.parseServerPayload(fakeDoc);
    assert.ok(parsed);
    assert.equal(parsed.page, 2);

    const notice = new SafeElement('div');
    mod.renderNoticeText(notice, '<script>alert(1)</script>');
    assert.equal(notice.textContent, '<script>alert(1)</script>');

    // Source code audit (strip comments): never reads URL query/hash or uses unsafe HTML sinks
    const codeOnly = source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
    assert.equal(/\binnerHTML\b/.test(codeOnly), false);
    assert.equal(/\bouterHTML\b/.test(codeOnly), false);
    assert.equal(/\binsertAdjacentHTML\b/.test(codeOnly), false);
    assert.equal(codeOnly.includes('location.search'), false);
    assert.equal(codeOnly.includes('location.hash'), false);
    assert.equal(codeOnly.includes('URLSearchParams'), false);
});
