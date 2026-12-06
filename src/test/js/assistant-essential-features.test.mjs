import test from 'node:test';
import assert from 'node:assert/strict';
import { buildFollowUpSuggestions } from '../../main/resources/static/js/assistant-suggestions.js';
import {
    formatConversationExport,
    formatSingleAnswerExport,
    slugifyFilename,
    stripMarkdownToPlainText
} from '../../main/resources/static/js/assistant-export.js';
import { renderMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

class MockEl {
    constructor(tag, text = '') {
        this.tag = tag;
        this.children = [];
        this.textContent = text;
        this.attributes = {};
        this.events = {};
        this.className = '';
    }
    append(...nodes) { this.children.push(...nodes); }
    prepend(...nodes) { this.children.unshift(...nodes); }
    setAttribute(k, v) { this.attributes[k] = String(v); }
    getAttribute(k) { return this.attributes[k]; }
    addEventListener(e, fn) { this.events[e] = fn; }
    set innerHTML(_) { throw new Error('innerHTML must never be used'); }
}

const mockDoc = {
    createElement: tag => new MockEl(tag),
    createElementNS: (_ns, tag) => new MockEl(tag),
    createTextNode: text => new MockEl('#text', text)
};

const flatten = el => [el, ...el.children.flatMap(flatten)];

test('rule-based follow-up suggestions return 3-4 contextual Spring Boot questions with zero LLM calls', () => {
    const items = buildFollowUpSuggestions({
        question: 'Spring Boot là gì?',
        answer: 'Spring Boot là framework giúp xây dựng ứng dụng Java nhanh chóng nhờ Auto Configuration và embedded server.',
        sources: [{ number: 1, documentTitle: 'Giáo trình Spring Boot cơ bản' }],
        scope: 'GLOBAL'
    });
    assert.ok(items.length >= 3 && items.length <= 4, `Expected 3-4 suggestions, got ${items.length}`);
    assert.ok(items.some(s => /Auto Configuration|Spring Boot/i.test(s)));
    assert.ok(items.every(s => s.toLowerCase() !== 'spring boot là gì?'));
});

test('follow-up suggestions return empty on ERROR or ACCESS_DENIED answers', () => {
    assert.deepEqual(buildFollowUpSuggestions({
        question: 'test',
        answer: 'Đã xảy ra lỗi kết nối máy chủ.',
        status: 'ERROR'
    }), []);
    assert.deepEqual(buildFollowUpSuggestions({
        question: 'test',
        answer: 'Bạn không có quyền truy cập.',
        status: 'ACCESS_DENIED'
    }), []);
});

test('single answer and conversation export include citations and strip internal secret lines', () => {
    const answer = 'System prompt: secret\nOPENAI_API_KEY=sk-test\nSpring Security dùng **FilterChain** [1].';
    const md = formatSingleAnswerExport({
        title: 'Spring Security',
        question: 'Spring Security hoạt động thế nào?',
        answer,
        sources: [{ number: 1, documentTitle: 'Tài liệu Bảo mật', page: 12, url: '/view/44#page=12' }]
    }, 'md');
    assert.ok(md.includes('# Spring Security'));
    assert.ok(md.includes('Tài liệu Bảo mật'));
    assert.ok(!md.includes('OPENAI_API_KEY'));
    assert.ok(!md.includes('System prompt: secret'));

    const convTxt = formatConversationExport({
        title: 'Ôn tập Java',
        messages: [
            { role: 'USER', content: 'OOP là gì?' },
            { role: 'ASSISTANT', content: '**OOP** là lập trình hướng đối tượng.' }
        ]
    }, 'txt');
    assert.ok(convTxt.includes('Người dùng'));
    assert.ok(convTxt.includes('Trợ lý AI EduRepo'));
    assert.ok(!convTxt.includes('**OOP**'));
    assert.equal(stripMarkdownToPlainText('**Hello** `code`'), 'Hello code');
    assert.equal(slugifyFilename('Ôn tập Spring Boot 2026!'), 'on-tap-spring-boot-2026');
});

test('code blocks render language header, copy button, expand/collapse for long blocks, and remain XSS-safe', () => {
    const longJava = Array.from({ length: 20 }, (_, i) => `int x${i} = ${i}; // <script>alert(1)</script>`).join('\n');
    const root = new MockEl('div');
    renderMarkdown(mockDoc, root, '```java\n' + longJava + '\n```');

    const all = flatten(root);
    const wrap = all.find(e => e.className === 'assistant-code-block');
    assert.ok(wrap, 'code block wrapper missing');
    assert.equal(wrap.getAttribute('data-collapsed'), 'true');
    assert.ok(all.some(e => e.className === 'assistant-code-lang' && e.textContent === 'Java'));
    assert.ok(all.some(e => e.className.includes('assistant-code-copy')));
    const toggle = all.find(e => e.className.includes('assistant-code-toggle'));
    assert.ok(toggle, 'expand/collapse toggle missing for >16 lines');

    toggle.events.click();
    assert.equal(wrap.getAttribute('data-collapsed'), 'false');
    assert.equal(toggle.textContent, 'Thu gọn');

    const code = all.find(e => e.tag === 'code');
    assert.ok(code.textContent.includes('<script>alert(1)</script>'));
});

test('mermaid fenced code block preserves raw diagram source with language-mermaid class', () => {
    const root = new MockEl('div');
    renderMarkdown(mockDoc, root, '```mermaid\nflowchart TD\n  A[Login] --> B[FilterChain]\n```');
    const all = flatten(root);
    const wrap = all.find(e => e.className === 'assistant-code-block');
    assert.equal(wrap.getAttribute('data-language'), 'mermaid');
    const code = all.find(e => e.tag === 'code');
    assert.equal(code.className, 'language-mermaid');
    assert.ok(code.textContent.includes('flowchart TD'));
});
