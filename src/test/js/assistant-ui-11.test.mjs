import assert from 'node:assert/strict';
import test from 'node:test';
import {
    RESPONSE_LAYOUTS,
    chooseDocumentLayoutMode,
    classifyResponseLayout,
    deduplicateSources,
    polishNaturalOpeningText,
    sanitizeSafeImageUrl,
    sanitizeSafeUrl
} from '../../main/resources/static/js/assistant-adaptive-layout.js';
import { renderDocumentCards } from '../../main/resources/static/js/assistant-markdown.js';
import { insertResourceCard } from '../../main/resources/static/js/assistant-resource-layout.js';
import { createResponseImage } from '../../main/resources/static/js/assistant-images.js';

class MockTextNode {
    constructor(text) { this.textContent = String(text); this.parentElement = null; }
}

class MockElement {
    constructor(tag, doc) {
        this.tagName = tag.toUpperCase();
        this.ownerDocument = doc;
        this.className = '';
        this.attributes = new Map();
        this.children = [];
        this.parentElement = null;
        this.hidden = false;
        this.listeners = new Map();
        this._text = '';
        this.complete = false;
        this.naturalWidth = 120;
    }
    get classList() {
        const self = this;
        return {
            contains: name => self.className.split(/\s+/).includes(name),
            add: name => { if (!this.contains(name)) self.className = `${self.className} ${name}`.trim(); },
            remove: name => { self.className = self.className.split(/\s+/).filter(c => c && c !== name).join(' '); }
        };
    }
    get textContent() {
        return this.children.length ? this.children.map(c => c.textContent).join('') : this._text;
    }
    set textContent(v) { this.children = []; this._text = String(v ?? ''); }
    get href() { return this.attributes.get('href') || ''; }
    set href(v) { this.attributes.set('href', String(v)); }
    get src() { return this.attributes.get('src') || ''; }
    set src(v) { this.attributes.set('src', String(v)); }
    setAttribute(k, v) { this.attributes.set(k, String(v)); }
    getAttribute(k) { return this.attributes.get(k) ?? null; }
    addEventListener(type, fn) {
        if (!this.listeners.has(type)) this.listeners.set(type, []);
        this.listeners.get(type).push(fn);
    }
    dispatch(type, event = { preventDefault() {}, stopPropagation() {} }) {
        for (const fn of (this.listeners.get(type) || [])) fn(event);
    }
    append(...nodes) {
        for (const n of nodes) {
            if (!n) continue;
            const node = typeof n === 'string' ? new MockTextNode(n) : n;
            if (node.parentElement) node.parentElement.children = node.parentElement.children.filter(c => c !== node);
            node.parentElement = this;
            this.children.push(node);
        }
    }
    prepend(...nodes) {
        for (const n of [...nodes].reverse()) {
            if (!n) continue;
            const node = typeof n === 'string' ? new MockTextNode(n) : n;
            node.parentElement = this;
            this.children.unshift(node);
        }
    }
    replaceChildren(...nodes) {
        this.children.forEach(c => { c.parentElement = null; });
        this.children = [];
        this.append(...nodes);
    }
    remove() {
        if (this.parentElement) {
            this.parentElement.children = this.parentElement.children.filter(c => c !== this);
            this.parentElement = null;
        }
    }
    insertAdjacentElement(pos, el) {
        if (pos === 'beforebegin' && this.parentElement) {
            const idx = this.parentElement.children.indexOf(this);
            el.parentElement = this.parentElement;
            this.parentElement.children.splice(idx, 0, el);
        }
    }
    matches(sel) {
        return sel.split(',').some(part => {
            const s = part.trim();
            if (s.startsWith('.')) return this.classList.contains(s.slice(1));
            return this.tagName === s.toUpperCase();
        });
    }
    closest(sel) {
        for (let cur = this; cur; cur = cur.parentElement) {
            if (cur instanceof MockElement && cur.matches(sel)) return cur;
        }
        return null;
    }
    querySelectorAll(sel) {
        const out = [];
        const walk = node => {
            for (const c of node.children || []) {
                if (c instanceof MockElement) {
                    if (c.matches(sel)) out.push(c);
                    walk(c);
                }
            }
        };
        walk(this);
        return out;
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] || null; }
}

function createMockDoc() {
    return {
        createElement: tag => new MockElement(tag, null),
        createElementNS: (_ns, tag) => new MockElement(tag, null),
        createTextNode: text => new MockTextNode(text)
    };
}

function sampleDoc(id, overrides = {}) {
    return {
        id,
        title: `Giáo trình Spring Boot & Java Backend Tập ${id}`,
        authorName: 'TS. Nguyễn Văn A',
        categoryName: 'Công nghệ phần mềm',
        fileFormat: 'pdf',
        viewCount: 120,
        downloadCount: 45,
        viewUrl: `/repository/${id}`,
        downloadUrl: `/repository/${id}/download`,
        ...overrides
    };
}

test('Adaptive Response Layout Engine classifies all 10 response types and falls back safely', () => {
    assert.equal(classifyResponseLayout({ content: 'Xin chào, mình có thể giúp gì cho bạn?' }), RESPONSE_LAYOUTS.TEXT_RESPONSE);
    assert.equal(classifyResponseLayout({ documents: [sampleDoc(1)], content: 'Gợi ý ngắn.' }), RESPONSE_LAYOUTS.DOCUMENT_RECOMMENDATION);
    assert.equal(classifyResponseLayout({ documents: [sampleDoc(1)], content: 'Phân tích chi tiết tài liệu: '.repeat(20) }), RESPONSE_LAYOUTS.DOCUMENT_ANALYSIS);
    assert.equal(classifyResponseLayout({ documents: [sampleDoc(1), sampleDoc(2), sampleDoc(3)] }), RESPONSE_LAYOUTS.DOCUMENT_COLLECTION);
    assert.equal(classifyResponseLayout({ content: '| A | B |\n|---|---|\n| 1 | 2 |' }), RESPONSE_LAYOUTS.COMPARISON);
    assert.equal(classifyResponseLayout({ content: '```java\nSystem.out.println("Hi");\n```' }), RESPONSE_LAYOUTS.CODE_RESPONSE);
    assert.equal(classifyResponseLayout({ content: '![Bìa](/repository/5/cover)' }), RESPONSE_LAYOUTS.IMAGE_RESPONSE);
    assert.equal(classifyResponseLayout({ structuredBlocks: [{ type: 'roadmap' }], content: 'Lộ trình học' }), RESPONSE_LAYOUTS.ROADMAP_RESPONSE);
    assert.equal(classifyResponseLayout({ code: 'WEB_RESEARCH', sources: [{ title: 'Spring Docs', url: 'https://spring.io' }] }), RESPONSE_LAYOUTS.RESEARCH_RESPONSE);
    assert.equal(classifyResponseLayout({ content: '| A | B |\n|---|---|\n| 1 | 2 |\n\n```java\nint x = 1;\n```' }), RESPONSE_LAYOUTS.MIXED_RESPONSE);
    // Safe fallback on malformed/null input
    assert.equal(classifyResponseLayout(null), RESPONSE_LAYOUTS.TEXT_RESPONSE);
});

test('Document Card 2.0 chooses horizontal (1-2), grid (3-4), and collection with Xem thêm (5+)', () => {
    assert.equal(chooseDocumentLayoutMode(1), 'horizontal');
    assert.equal(chooseDocumentLayoutMode(2), 'horizontal');
    assert.equal(chooseDocumentLayoutMode(3), 'grid');
    assert.equal(chooseDocumentLayoutMode(4), 'grid');
    assert.equal(chooseDocumentLayoutMode(6), 'collection');

    const doc = createMockDoc();
    const container = doc.createElement('div');
    let openedItem = null;
    const docs = [1, 2, 3, 4, 5, 6].map(i => sampleDoc(i));
    renderDocumentCards(doc, container, docs, 'Danh sách học liệu Spring Boot', {
        onOpenDetail: item => { openedItem = item; }
    });

    const section = container.querySelector('.assistant-document-results');
    assert.equal(section.getAttribute('data-doc-layout'), 'collection');

    const cards = container.querySelectorAll('.assistant-document-result-card');
    assert.equal(cards.length, 6);
    assert.equal(cards[0].hidden, false);
    assert.equal(cards[3].hidden, false);
    assert.equal(cards[4].hidden, true);
    assert.equal(cards[5].hidden, true);

    // No caption below cover image; title appears once in body
    assert.equal(cards[0].querySelector('.assistant-cited-image-caption'), null);
    assert.equal(cards[0].querySelectorAll('.assistant-document-result-title').length, 1);

    // Clicking "Xem thêm 2 tài liệu" expands hidden cards
    const moreBtn = container.querySelector('.assistant-document-more-btn');
    assert.ok(moreBtn);
    assert.equal(moreBtn.textContent, 'Xem thêm 2 tài liệu');
    moreBtn.dispatch('click');
    assert.equal(cards[4].hidden, false);
    assert.equal(cards[5].hidden, false);
    assert.equal(moreBtn.textContent, 'Thu gọn danh sách');

    // Clicking "Chi tiết" triggers onOpenDetail callback
    const detailBtn = cards[0].querySelector('.assistant-document-action-ghost');
    detailBtn.dispatch('click');
    assert.equal(openedItem.id, 1);
});

test('Document Card 2.0 gracefully falls back when cover is missing or fails to load', () => {
    const doc = createMockDoc();
    const container = doc.createElement('div');
    const missingCoverDoc = sampleDoc(0, { id: null, viewUrl: 'https://example.org/doc', title: 'Tài liệu rất dài '.repeat(20) });
    const brokenCoverDoc = sampleDoc(99);
    renderDocumentCards(doc, container, [missingCoverDoc, brokenCoverDoc]);

    const cards = container.querySelectorAll('.assistant-document-result-card');
    assert.equal(cards[0].querySelector('.assistant-document-cover'), null);
    assert.ok(cards[0].querySelector('.assistant-document-file-icon'));

    // Simulate cover image network error -> replaced cleanly by file icon fallback
    const coverImg = cards[1].querySelector('.assistant-document-cover');
    assert.ok(coverImg);
    coverImg.dispatch('error');
    assert.equal(cards[1].querySelector('.assistant-document-cover'), null);
    assert.ok(cards[1].querySelector('.assistant-document-file-icon'));
});

test('Inline Document Preview removes duplicate captions and deduplicates identical covers', () => {
    const doc = createMockDoc();
    const body = doc.createElement('div');
    const p = doc.createElement('p');
    const c1 = doc.createElement('a');
    c1.ownerDocument = doc;
    c1.setAttribute('data-research-source-id', '1');
    const c2 = doc.createElement('a');
    c2.ownerDocument = doc;
    c2.setAttribute('data-research-source-id', '1');
    p.append(c1, c2);
    body.append(p);

    const makeCard = () => {
        const card = doc.createElement('article');
        card.ownerDocument = doc;
        const preview = doc.createElement('span');
        preview.className = 'assistant-web-resource-image has-resource-image';
        const img = doc.createElement('img');
        img.src = '/repository/15/cover';
        preview.append(img);
        const title = doc.createElement('h4');
        title.className = 'assistant-web-resource-title';
        title.textContent = 'Giáo trình Spring Security';
        card.append(preview, title);
        return card;
    };

    const placements = new WeakMap();
    insertResourceCard(c1, makeCard(), placements);
    insertResourceCard(c2, makeCard(), placements);

    // Deduplicated to 1 cover image and ZERO duplicate captions below cover
    assert.equal(body.querySelectorAll('.assistant-cited-image').length, 1);
    assert.equal(body.querySelector('.assistant-cited-image-caption'), null);
});

test('Internal EduRepo cover in createResponseImage renders without duplicate caption and blocks XSS', () => {
    const doc = createMockDoc();
    const internalCover = createResponseImage(doc, { href: '/repository/42/cover', text: 'Bìa giáo trình', title: 'Bìa giáo trình' });
    assert.ok(internalCover);
    assert.equal(internalCover.querySelector('.assistant-response-image-caption'), null);
    assert.equal(internalCover.querySelector('.assistant-response-image-source'), null);

    // XSS / unsafe image URLs rejected
    assert.equal(createResponseImage(doc, { href: 'javascript:alert(1)', text: 'x' }), null);
    assert.equal(createResponseImage(doc, { href: 'data:image/svg+xml,<svg/>', text: 'x' }), null);
});

test('Source deduplication and URL sanitization separate Internal vs Internet and reject XSS', () => {
    assert.equal(sanitizeSafeUrl('javascript:alert(1)'), null);
    assert.equal(sanitizeSafeUrl('data:text/html,<script>alert(1)</script>'), null);
    assert.equal(sanitizeSafeUrl('//evil.com/phish'), null);
    assert.equal(sanitizeSafeUrl('/repository/10'), '/repository/10');
    assert.equal(sanitizeSafeImageUrl('http://insecure.example/a.png'), null);
    assert.equal(sanitizeSafeImageUrl('/repository/10/cover'), '/repository/10/cover');

    const deduped = deduplicateSources([
        { number: 1, documentId: 10, title: 'Giáo trình Java', page: 12, url: '/repository/10' },
        { number: 1, documentId: 10, title: 'Giáo trình Java', page: 12, url: '/repository/10' },
        { number: 2, title: 'Spring Reference', url: 'https://docs.spring.io/spring-boot/' },
        { number: 3, title: 'Bad Link', url: 'javascript:alert(1)' }
    ]);
    assert.equal(deduped.length, 3);
    assert.equal(deduped[0].originType, 'INTERNAL');
    assert.equal(deduped[0].coverUrl, '/repository/10/cover');
    assert.equal(deduped[1].originType, 'INTERNET');
    assert.equal(deduped[2].url, null);
});

test('polishNaturalOpeningText rewrites robotic database-boilerplate openings cleanly', () => {
    const robotic = 'dựa trên cơ sở dữ liệu hiện có của hệ thống, chúng tôi xin cung cấp tài liệu liên quan đến phát triển **backend** như sau:';
    assert.equal(
        polishNaturalOpeningText(robotic),
        'Dưới đây là tài liệu liên quan đến phát triển **backend**:'
    );
    assert.equal(
        polishNaturalOpeningText('Spring Boot giúp xây dựng REST API nhanh chóng.'),
        'Spring Boot giúp xây dựng REST API nhanh chóng.'
    );
});
