import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { renderMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

function createStubDoc() {
    class NodeStub {
        constructor(tag) {
            this.tag = tag;
            this.children = [];
            this.attrs = {};
            this._text = '';
        }
        get textContent() { return this.children.length ? this.children.map(c => c.textContent).join('') : this._text; }
        set textContent(v) { this._text = String(v ?? ''); this.children = []; }
        append(...ns) { for (const n of ns) if (n) this.children.push(n); }
        setAttribute(k, v) { this.attrs[k] = String(v); }
        getAttribute(k) { return this.attrs[k] ?? null; }
        addEventListener() {}
    }
    return {
        createElement: (t) => new NodeStub(t),
        createTextNode: (t) => { const n = new NodeStub('#text'); n._text = String(t ?? ''); return n; },
    };
}

test('UX/UI 6.0 Regression: multiple bold phrases on one line preserve surrounding Vietnamese spaces', () => {
    const doc = createStubDoc();
    const host = doc.createElement('div');
    const md = 'Hệ thống kết hợp **tìm kiếm ngữ nghĩa (70%)** và **tìm kiếm từ khóa BM25 (30%)** với **0 lượt gọi OpenAI bổ sung**.';
    renderMarkdown(doc, host, md, new Set(), () => {});
    const rendered = host.textContent;
    assert.equal(
        rendered,
        'Hệ thống kết hợp tìm kiếm ngữ nghĩa (70%) và tìm kiếm từ khóa BM25 (30%) với 0 lượt gọi OpenAI bổ sung.'
    );
});

test('UX/UI 6.0 Regression: spaced bold span trims inner whitespace without affecting adjacent words', () => {
    const doc = createStubDoc();
    const host = doc.createElement('div');
    renderMarkdown(doc, host, 'Chạy ** 100% cục bộ ** trên trình duyệt.', new Set(), () => {});
    assert.equal(host.textContent, 'Chạy 100% cục bộ trên trình duyệt.');
});

test('UX/UI 6.0 Workspace & Script Contract: topbar, sidebar 30-day group, IME guard, and lightbox scroll lock exist', () => {
    const html = fs.readFileSync('src/main/resources/templates/assistant/workspace.html', 'utf8');
    assert.ok(html.includes('id="toggle-sidebar-btn"'), 'Desktop sidebar collapse button present');
    assert.ok(html.includes('id="chat-topbar-title"'), 'Compact topbar title present');
    assert.ok(html.includes('id="chat-topbar-scope"'), 'Compact topbar scope pill present');
    assert.ok(html.includes('assistant-ux-6.css'), 'Design System 6.0 stylesheet linked');

    const js = fs.readFileSync('src/main/resources/static/js/assistant.js', 'utf8');
    assert.ok(js.includes("'30 ngày trước'"), '30-day sidebar time group implemented');
    assert.ok(js.includes('composerImeComposing'), 'Explicit Vietnamese IME composition guard implemented');
    assert.ok(js.includes('event.keyCode !== 229'), 'Windows Chrome/Edge IME keyCode 229 guard implemented');
    assert.ok(js.includes('is-user-actions'), 'User message Copy/Edit actions implemented');
    assert.ok(!js.includes('Xuất .md'), 'Markdown export action button removed from assistant toolbar');
    assert.ok(js.includes('edurepo-ai-thinking'), 'Modern AI thinking indicator implemented');
    assert.ok(js.includes('lightboxPrevOverflow'), 'Image Lightbox locks and restores body overflow');
});
