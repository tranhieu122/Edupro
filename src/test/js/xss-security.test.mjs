import test from 'node:test';
import assert from 'node:assert/strict';
import { escapeHtml, sanitizeUrl, sanitizeCssColor, createEl } from '../../main/resources/static/js/modules/safe-dom.js';
import { renderMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

class MockNode {
    constructor(tag, text = '') {
        this.tag = tag;
        this.textContent = text;
        this.children = [];
        this.attributes = {};
        this.dataset = {};
        this.className = '';
    }
    append(...nodes) { this.children.push(...nodes); }
    appendChild(node) { this.children.push(node); return node; }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    getAttribute(k) { return this.attributes[k]; }
    addEventListener() {}
    set innerHTML(_) { throw new Error('innerHTML is forbidden in XSS-safe rendering'); }
}

const mockDoc = {
    createElement: (tag) => new MockNode(tag),
    createElementNS: (_ns, tag) => new MockNode(tag),
    createTextNode: (text) => new MockNode('#text', text)
};

const flatten = (node) => [node, ...(node.children || []).flatMap(flatten)];

test('escapeHtml neutralizes script, event handler, and attribute breakout payloads', () => {
    const payloads = [
        '<script>alert(1)</script>',
        '<img src=x onerror=alert(1)>',
        '" onmouseover="alert(1)',
        "' onclick='alert(1)"
    ];
    for (const payload of payloads) {
        const escaped = escapeHtml(payload);
        assert.ok(!escaped.includes('<'), `Raw < leaked for ${payload}`);
        assert.ok(!escaped.includes('>'), `Raw > leaked for ${payload}`);
        assert.ok(!escaped.includes('"'), `Raw " leaked for ${payload}`);
        assert.ok(!escaped.includes("'"), `Raw ' leaked for ${payload}`);
    }
});

test('sanitizeUrl rejects javascript:, data:, vbscript:, and protocol-relative URLs', () => {
    assert.equal(sanitizeUrl('javascript:alert(1)'), '');
    assert.equal(sanitizeUrl('JAVASCRIPT:alert(1)'), '');
    assert.equal(sanitizeUrl('data:text/html,<script>alert(1)</script>'), '');
    assert.equal(sanitizeUrl('vbscript:msgbox(1)'), '');
    assert.equal(sanitizeUrl('//evil.example/steal'), '');
    assert.equal(sanitizeUrl('/repository/42'), '/repository/42');
    assert.equal(sanitizeUrl('https://edurepo.edu.vn/docs'), 'https://edurepo.edu.vn/docs');
    assert.equal(sanitizeUrl('#section-1'), '#section-1');
});

test('sanitizeCssColor allows safe hex/rgb/hsl/var colors and rejects CSS injection', () => {
    assert.equal(sanitizeCssColor('#2563eb'), '#2563eb');
    assert.equal(sanitizeCssColor('rgb(37, 99, 235)'), 'rgb(37, 99, 235)');
    assert.equal(sanitizeCssColor('red; background-image: url(javascript:alert(1))'), '#2563eb');
});

test('createEl builds DOM without innerHTML and preserves untrusted text safely', () => {
    const row = createEl(mockDoc, 'tr', {}, [
        createEl(mockDoc, 'td', { text: '<img src=x onerror=alert(1)>' })
    ]);
    assert.equal(row.children[0].textContent, '<img src=x onerror=alert(1)>');
});

test('assistant markdown renderer neutralizes raw HTML, SVG onload, and javascript: links', () => {
    const root = new MockNode('div');
    renderMarkdown(
        mockDoc,
        root,
        'Xin chào <script>alert(1)</script> <img src=x onerror=alert(1)> [Bấm](javascript:alert(1)) và [Hợp lệ](/view/10)'
    );
    const all = flatten(root);
    assert.equal(all.filter(n => n.tag === 'script' || n.tag === 'img').length, 0);
    const links = all.filter(n => n.tag === 'a');
    assert.equal(links.length, 1);
    assert.equal(links[0].attributes.href, '/view/10');
});
