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
import { renderStructuredBlocks, ALLOWED_STRUCTURED_TYPES } from '../../main/resources/static/js/assistant-mentor.js';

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

test('memory hints stay relevant and confirmation codes never become suggestions', () => {
    const hints = buildFollowUpSuggestions({question: 'Bạn nhớ gì về tôi?', answer: 'Mình đã ghi nhớ sở thích học của bạn.', intent: 'PERSONAL_MEMORY_RECALL'});
    assert.ok(hints.length && hints.every(h => h.includes('nhớ') && !h.includes('tài liệu')));
    assert.deepEqual(buildFollowUpSuggestions({question: 'Hủy agcfm_1234567890abcdef', answer: 'Đã hủy yêu cầu chờ xác nhận của bạn.'}), []);
});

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

test('follow-up suggestions favor the asked Java topic over an incidental Spring Security source', () => {
    const items = buildFollowUpSuggestions({
        question: 'Chọn 3 tài liệu Java trong kho EduRepo, so sánh bằng bảng, nêu ưu nhược điểm và đề xuất tài liệu học trước.',
        answer: '| Tài liệu | Mức độ |\n|---|---|\n| Think Java | Cơ bản |\n| Spring Security Reference | Nâng cao |\n| Introduction to Programming Using Java | Cơ bản |\n\nHọc Think Java trước.',
        sources: [{ documentTitle: 'Think Java' }],
        scope: 'GLOBAL'
    });
    assert.ok(items.some(item => /Java/i.test(item)));
    assert.ok(items.some(item => /3 tài liệu Java/i.test(item)), 'Must stay anchored to the 3 Java documents');
    assert.ok(items.some(item => /thứ tự|bài tập|kết hợp/i.test(item)), 'Must suggest learning order, beginner exercises, or how to combine');
    assert.ok(items.every(item => !/dạng bảng|so sánh bằng bảng/i.test(item)), 'Must not repeat table comparison request');
    assert.ok(items.every(item => !/xác thực|phân quyền|bảo mật/i.test(item)));
});

test('memory follow-up suggestions stay on remembered info even after F5 when intent code is omitted', () => {
    const afterSave = buildFollowUpSuggestions({
        question: 'Hãy nhớ giúp tôi nhãn QA_VERIFY_1 là học Java 4 giờ mỗi ngày',
        answer: 'Mình đã lưu thông tin này lại cho bạn rồi. Khi cần xem hoặc chỉnh sửa, bạn cứ mở mục **Bộ nhớ cá nhân** nhé.',
        scope: 'GLOBAL'
    });
    assert.ok(afterSave.length >= 2);
    assert.ok(afterSave.every(h => /nhớ/i.test(h) && !/tài liệu|học liệu/i.test(h)));

    const afterRecallF5 = buildFollowUpSuggestions({
        question: 'Nhớ gì về tôi?',
        answer: 'Mình vẫn nhớ — nhãn QA_VERIFY_1 là học Java 4 giờ mỗi ngày.',
        scope: 'GLOBAL'
    });
    assert.ok(afterRecallF5.length >= 2);
    assert.ok(afterRecallF5.every(h => /nhớ/i.test(h) && !/tài liệu|học liệu/i.test(h)));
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

test('renderStructuredBlocks renders agent_trace accordion and interactive practice quiz safely', async () => {
    assert.ok(ALLOWED_STRUCTURED_TYPES.has('agent_trace'));
    const origDoc = globalThis.document;
    class MentorMockEl extends MockEl {
        constructor(tag, text = '') {
            super(tag, text);
            this.classList = {
                add: (...cls) => {
                    this.className = `${this.className} ${cls.join(' ')}`.trim();
                }
            };
        }
    }
    globalThis.document = {
        createElement: tag => new MentorMockEl(tag),
        createElementNS: (_ns, tag) => new MentorMockEl(tag),
        createTextNode: text => new MentorMockEl('#text', text)
    };
    try {
        let submittedSkill = null;
        let submittedScore = null;
        const container = renderStructuredBlocks([
            {
                type: 'agent_trace',
                title: 'Quá trình xử lý của AI Agent',
                payload: {
                    finalState: 'COMPLETED',
                    totalDurationMs: 1450,
                    steps: [
                        { stepId: 'step_search', toolId: 'search_documents', labelVi: 'Tìm tài liệu Java', status: 'SUCCESS', durationMs: 80, resultCount: 3, source: 'DATABASE' },
                        { stepId: 'step_quiz', toolId: 'generate_practice_quiz', labelVi: 'Tạo bài kiểm tra', status: 'SUCCESS', durationMs: 12, resultCount: 2, source: 'LEARNING_AGENT' }
                    ]
                }
            },
            {
                type: 'quiz',
                title: 'Bài kiểm tra thực hành: Java OOP',
                payload: {
                    mode: 'practice',
                    skillName: 'Java OOP',
                    questions: [
                        {
                            question: 'Đóng gói (Encapsulation) dùng từ khóa nào cho thuộc tính?',
                            options: ['private', 'public static'],
                            correctIndex: 0,
                            explanation: 'Thuộc tính private kết hợp getter/setter bảo vệ dữ liệu.',
                            concept: 'Encapsulation',
                            sourceTitle: 'Think Java',
                            sourceUrl: '/view/331'
                        },
                        {
                            question: 'So sánh nội dung String dùng gì?',
                            options: ['==', '.equals()'],
                            correctIndex: 1,
                            explanation: '.equals() so sánh nội dung ký tự của chuỗi.',
                            concept: 'String equals',
                            sourceTitle: 'Intro Java',
                            sourceUrl: '/view/330'
                        }
                    ]
                }
            }
        ], {
            onSubmitQuiz: async (skill, score) => {
                submittedSkill = skill;
                submittedScore = score;
                return true;
            },
            onSendPrompt: () => {}
        });

        assert.ok(container);
        const all = flatten(container);
        assert.ok(all.some(e => e.tag === 'details' && e.className.includes('mentor-agent-trace')));
        assert.ok(all.some(e => e.className === 'mentor-trace-step-label' && e.textContent === 'Tìm tài liệu Java'));

        // Select right answer for Q1 (index 0) and wrong answer for Q2 (index 0 instead of 1) -> 50%
        const radios = all.filter(e => e.tag === 'input' && e.type === 'radio');
        assert.equal(radios.length, 4);
        radios[0].events.change();
        radios[2].events.change();

        const submitBtn = all.find(e => e.tag === 'button' && e.textContent.includes('Chấm điểm'));
        assert.ok(submitBtn);
        await submitBtn.events.click();
        assert.equal(submittedSkill, 'Java OOP');
        assert.equal(submittedScore, 50);

        const afterAll = flatten(container);
        assert.ok(afterAll.some(e => e.tag === 'button' && e.textContent.includes('Ôn lại phần vừa làm sai')));
    } finally {
        globalThis.document = origDoc;
    }
});

test('renderStructuredBlocks renders Tier 3 study_guide card with interactive checklist progress', async () => {
    assert.ok(ALLOWED_STRUCTURED_TYPES.has('study_guide'));
    const origDoc = globalThis.document;
    class GuideMockEl extends MockEl {
        constructor(tag, text = '') {
            super(tag, text);
            this.style = {};
            this.classList = {
                add: (...cls) => { this.className = `${this.className} ${cls.join(' ')}`.trim(); },
                remove: (...cls) => {
                    const rm = new Set(cls);
                    this.className = this.className.split(/\s+/).filter(c => c && !rm.has(c)).join(' ');
                }
            };
        }
    }
    globalThis.document = {
        createElement: tag => new GuideMockEl(tag),
        createElementNS: (_ns, tag) => new GuideMockEl(tag),
        createTextNode: text => new GuideMockEl('#text', text)
    };
    try {
        const container = renderStructuredBlocks([
            {
                type: 'study_guide',
                title: 'Đề cương ôn tập: Java Backend',
                payload: {
                    topic: 'Java Backend',
                    mode: 'exam_guide',
                    sourceCount: 2,
                    sources: [
                        { order: 1, refTag: 'D1', documentId: 401, title: 'Think Java', url: '/view/401', stageLabel: 'Nền tảng / Nhập môn', excerpt: 'Biến, vòng lặp, OOP.' },
                        { order: 2, refTag: 'D2', documentId: 402, title: 'Spring Security', url: 'javascript:alert(1)', stageLabel: 'Chuyên sâu / Tham khảo', excerpt: 'JWT & RBAC.' }
                    ],
                    checklist: [
                        'Nắm trọng tâm [D1] Think Java',
                        'Ôn lại kiến thức [D2] Spring Security'
                    ]
                }
            }
        ], {});

        assert.ok(container);
        const all = flatten(container);
        assert.ok(all.some(e => e.className.includes('mentor-study-guide-card')));
        // Safe internal link rendered as <a>, unsafe javascript: URL downgraded to <strong>
        assert.ok(all.some(e => e.tag === 'a' && e.href === '/view/401'));
        assert.ok(!all.some(e => e.tag === 'a' && String(e.href || '').includes('javascript:')));

        const checkboxes = all.filter(e => e.tag === 'input' && e.type === 'checkbox');
        assert.equal(checkboxes.length, 2);
        checkboxes[0].checked = true;
        checkboxes[0].events.change();

        const statusLine = all.find(e => e.className === 'mentor-card-meta' && e.textContent.includes('Tiến độ ôn tập'));
        assert.ok(statusLine);
        assert.ok(statusLine.textContent.includes('1/2 mục (50%)'));
    } finally {
        globalThis.document = origDoc;
    }
});
