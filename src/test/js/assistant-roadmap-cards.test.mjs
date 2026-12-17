import test from 'node:test';
import assert from 'node:assert/strict';
import {
    extractAgentConfirmationActions,
    extractMonogram,
    isRichCardFenceLang,
    parseResourcesJsonBlock,
    parseRoadmapJsonBlock,
    parseTimeSplitJsonBlock,
    renderAgentConfirmationBar,
    sanitizeCoverUrl,
    sanitizeResourceLinkUrl,
} from '../../main/resources/static/js/assistant-roadmap-cards.js';
import {
    prepareStreamingMarkdown,
    renderMarkdown,
    renderStreamingMarkdown,
    updateStreamingMarkdown,
} from '../../main/resources/static/js/assistant-markdown.js';

// Minimal mock DOM matching assistant-markdown.test.mjs (NO classList, NO style, NO dataset,
// throwing innerHTML setter, and read-only SVGElement.className).
class Element {
    constructor(tag, text = '') {
        this.tag = tag;
        this.children = [];
        this.textContent = text;
        this.events = {};
        this.attributes = {};
        this.parentNode = null;
    }
    append(...nodes) {
        for (const n of nodes) {
            if (n && typeof n === 'object') n.parentNode = this;
            this.children.push(n);
        }
    }
    prepend(...nodes) {
        for (const n of nodes) {
            if (n && typeof n === 'object') n.parentNode = this;
        }
        this.children.unshift(...nodes);
    }
    remove() {
        if (this.parentNode) {
            const idx = this.parentNode.children.indexOf(this);
            if (idx >= 0) this.parentNode.children.splice(idx, 1);
            this.parentNode = null;
        }
    }
    setAttribute(name, value) { this.attributes[name] = String(value); }
    getAttribute(name) { return this.attributes[name] ?? null; }
    addEventListener(event, handler) { this.events[event] = handler; }
    set innerHTML(_) { throw new Error('Untrusted HTML must never be rendered'); }
}

class StreamRootElement extends Element {
    replaceChildren(...nodes) {
        this.children.length = 0;
        this.append(...nodes);
    }
}

class SvgElement extends Element {
    get className() { return { baseVal: '' }; }
    set className(_value) { throw new TypeError('SVGElement.className is read-only'); }
}

const doc = {
    createElement: tag => new Element(tag),
    createElementNS: (_ns, tag) => new SvgElement(tag),
    createTextNode: text => new Element('#text', text),
};

const flatten = el => [el, ...el.children.flatMap(flatten)];

test('roadmap card renders vertical timeline with auto-cycled accents, aliases, and zero list tags', () => {
    const root = new Element('div');
    const md = [
        '```roadmap',
        JSON.stringify({
            title: 'Tổng quan lộ trình 7 tháng',
            milestones: [
                { phase: 'Tháng 1', title: 'Nền tảng lập trình', topics: ['Java cơ bản', 'Git'] },
                { label: 'Tháng 2', title: 'OOP & DSA', description: 'Cấu trúc dữ liệu, thuật toán' },
                { period: 'Tháng 3', title: 'SQL & CSDL', subtitle: 'PostgreSQL, thiết kế schema' },
                { period: 'Tháng 4', title: 'Spring Boot Core', subtitle: 'DI, REST API' },
                { period: 'Tháng 5', title: 'Spring Data & Security', subtitle: 'JPA, JWT' },
                { period: 'Tháng 6', title: 'Testing & Docker', subtitle: 'JUnit 5, CI/CD' },
                { period: 'Tháng 7', title: 'Capstone Project', subtitle: 'Deploy production' },
            ],
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md);
    const all = flatten(root);

    const card = all.find(e => e.tag === 'section' && e.className === 'assistant-roadmap-card');
    assert.ok(card, 'renders <section class="assistant-roadmap-card">');
    assert.ok(!all.some(e => ['ul', 'ol', 'li', 'a'].includes(e.tag)), 'never emits <ul><li><a>');

    const titleEl = all.find(e => e.className === 'assistant-roadmap-card-title');
    assert.equal(titleEl?.textContent, 'Tổng quan lộ trình 7 tháng');

    const steps = all.filter(e => e.className === 'assistant-roadmap-step');
    assert.equal(steps.length, 7);
    assert.deepEqual(
        steps.map(s => s.attributes['data-accent']),
        ['slate', 'slate', 'teal', 'teal', 'blue', 'blue', 'violet']
    );

    const firstSubtitle = flatten(steps[0]).find(e => e.className === 'assistant-roadmap-subtitle');
    assert.equal(firstSubtitle?.textContent, 'Java cơ bản, Git');
    assert.ok(all.filter(e => e.className === 'assistant-roadmap-bar').length === 7);
});

test('roadmap invalid JSON falls back safely to a code block', () => {
    const root = new Element('div');
    renderMarkdown(doc, root, '```roadmap\n{not valid json\n```');
    const all = flatten(root);
    assert.equal(all.filter(e => e.className === 'assistant-roadmap-card').length, 0);
    assert.ok(all.some(e => e.tag === 'code'));
});

test('resources card supports EduRepo covers, https covers, error fallback SVG monogram, aliases, and default CTAs', () => {
    const root = new Element('div');
    const md = [
        '```resources',
        JSON.stringify({
            resources: [
                {
                    title: 'CS50x: Introduction to Computer Science',
                    author: 'Đại học Harvard · Miễn phí',
                    summary: 'Khóa học nhập môn khoa học máy tính kinh điển.',
                    url: 'https://cs50.harvard.edu/x/',
                    cta: 'Truy cập khóa học',
                    imageUrl: 'https://cdn.example.org/cs50.png',
                    type: 'Khóa học',
                    accent: 'amber',
                },
                {
                    title: 'Giáo trình Java Core & OOP',
                    meta: 'EduRepo · Khoa CNTT',
                    description: 'Tài liệu nội bộ kèm bài tập thực hành.',
                    url: '/view/42',
                    coverUrl: '/documents/42/cover',
                    badge: 'EduRepo',
                },
                {
                    title: 'Designing Data-Intensive Applications',
                    subtitle: 'Martin Kleppmann',
                    description: 'Sách kinh điển về hệ thống phân tán.',
                    cover: '/repository/88/cover',
                    badge: 'Giáo trình',
                },
                {
                    title: 'Clean Code',
                    provider: 'Robert C. Martin',
                    description: 'Không có ảnh bìa — hiển thị monogram trực tiếp.',
                    url: 'https://example.org/clean-code',
                },
            ],
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md);
    const all = flatten(root);

    const list = all.find(e => e.tag === 'section' && e.className === 'assistant-resources-list');
    assert.ok(list, 'renders <section class="assistant-resources-list">');
    assert.ok(!all.some(e => ['ul', 'ol', 'li'].includes(e.tag)), 'never uses <ul><li> so widget post-processing never collides');

    const items = all.filter(e => e.tag === 'article' && e.className === 'assistant-resource-item');
    assert.equal(items.length, 4);

    // Item 1: external https cover + error fallback swaps cleanly to SVG monogram without throwing on svg.className
    const img1 = flatten(items[0]).find(e => e.tag === 'img');
    assert.equal(img1?.attributes.src, 'https://cdn.example.org/cs50.png');
    assert.equal(img1?.attributes.loading, 'lazy');
    assert.equal(img1?.attributes.decoding, 'async');
    assert.equal(img1?.attributes.referrerpolicy, 'no-referrer');
    assert.equal(typeof img1?.events.error, 'function');

    // Trigger image error -> replaced by inline SVG monogram (.assistant-resource-fallback)
    img1.events.error();
    assert.equal(flatten(items[0]).filter(e => e.tag === 'img').length, 0);
    const fallbackSvg1 = flatten(items[0]).find(e => e.tag === 'svg');
    assert.equal(fallbackSvg1?.attributes.class, 'assistant-resource-fallback');
    assert.ok(flatten(fallbackSvg1).some(e => e.tag === 'text' && e.textContent === 'CS50'));

    // Item 2: /documents/42/cover + clickable title + default EduRepo CTA label
    const img2 = flatten(items[1]).find(e => e.tag === 'img');
    assert.equal(img2?.attributes.src, '/documents/42/cover');
    const link2 = flatten(items[1]).find(e => e.className === 'assistant-resource-link');
    assert.equal(link2?.attributes.href, '/view/42');
    assert.equal(link2?.textContent, 'Xem trong EduRepo');
    assert.equal(link2?.attributes.rel, 'noopener noreferrer');

    // Item 3: /repository/88/cover accepted, known classic book resolves directly to its official homepage (no Google detour)
    const img3 = flatten(items[2]).find(e => e.tag === 'img');
    assert.equal(img3?.attributes.src, '/repository/88/cover');
    const links3 = flatten(items[2]).filter(e => e.className?.includes('assistant-resource-link'));
    assert.equal(links3.length, 1);
    assert.equal(links3[0].attributes.href, 'https://dataintensive.net/');
    assert.equal(links3[0].textContent, 'Xem giáo trình');

    // Item 4: no coverUrl -> crisp inline SVG monogram directly, default external CTA label
    assert.equal(flatten(items[3]).filter(e => e.tag === 'img').length, 0);
    const fallbackSvg4 = flatten(items[3]).find(e => e.tag === 'svg');
    assert.equal(fallbackSvg4?.attributes.class, 'assistant-resource-fallback');
    assert.ok(flatten(fallbackSvg4).some(e => e.tag === 'text' && e.textContent === 'CC'));
    const link4 = flatten(items[3]).find(e => e.className === 'assistant-resource-link');
    assert.equal(link4?.textContent, 'Truy cập tài liệu');
});

test('resource cards without explicit url resolve directly to official docs or learning platforms instead of Google', () => {
    const root = new Element('div');
    const md = [
        '```resources',
        JSON.stringify({
            items: [
                {
                    title: 'Node.js, Express, and MongoDB Bootcamp',
                    provider: 'Udemy / Pluralsight',
                    description: 'Học phần nhập môn Node.js và Express.',
                    badge: 'Khóa học',
                },
                {
                    title: 'MDN Web Docs: HTTP protocol overview',
                    provider: 'Mozilla Developer Network',
                    description: 'Tài liệu chuẩn quốc tế về HTTP.',
                    badge: 'Tài liệu',
                },
                {
                    title: 'Spring Academy',
                    provider: 'Spring',
                    description: 'Khóa học chính thức về Spring Boot.',
                    badge: 'Khóa học',
                },
                {
                    title: 'Tài liệu chuyên đề tự chọn ít gặp XYZ',
                    provider: 'Nhóm nghiên cứu ABC',
                    description: 'Nguồn không nằm trong danh mục định sẵn.',
                    badge: 'Tài liệu',
                },
            ],
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md);
    const items = flatten(root).filter(e => e.tag === 'article' && e.className === 'assistant-resource-item');
    assert.equal(items.length, 4);

    const link0 = flatten(items[0]).find(e => e.className === 'assistant-resource-link');
    assert.ok(link0?.attributes.href.startsWith('https://www.udemy.com/courses/search/?q='), 'Udemy bootcamp opens directly on Udemy');
    assert.equal(link0?.textContent, 'Mở trên Udemy');

    const link1 = flatten(items[1]).find(e => e.className === 'assistant-resource-link');
    assert.equal(link1?.attributes.href, 'https://developer.mozilla.org/en-US/docs/Web/HTTP/Overview');
    assert.equal(link1?.textContent, 'Đọc trên MDN');

    const link2 = flatten(items[2]).find(e => e.className === 'assistant-resource-link');
    assert.equal(link2?.attributes.href, 'https://spring.academy/');
    assert.equal(link2?.textContent, 'Truy cập khóa học');

    const link3 = flatten(items[3]).find(e => e.className === 'assistant-resource-link');
    assert.ok(link3?.attributes.href.startsWith('https://www.google.com/search?q='));
    assert.equal(link3?.textContent, 'Mở tài liệu');
});

test('time-split and timesplit alias render proportional segments, auto-formatted durations, and legend', () => {
    const root = new Element('div');
    const md = [
        '```time-split',
        JSON.stringify({
            total: '4 giờ/ngày',
            segments: [
                { label: 'Đọc giáo trình và lý thuyết', minutes: 60, duration: '60 phút', color: 'slate' },
                { label: 'Thực hành code', value: 120, color: 'blue' },
                { label: 'Làm dự án cuối khóa', weight: 60, color: 'teal' },
            ],
        }),
        '```',
        '',
        '```timesplit',
        JSON.stringify({
            items: [
                { label: 'Lý thuyết', minutes: 45 },
                { label: 'Lab', minutes: 75 },
            ],
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, root, md);
    const all = flatten(root);

    const cards = all.filter(e => e.tag === 'section' && e.className === 'assistant-timesplit-card');
    assert.equal(cards.length, 2);

    const firstSegs = flatten(cards[0]).filter(e => e.className === 'assistant-timesplit-segment');
    assert.equal(firstSegs.length, 3);
    assert.equal(firstSegs[0].attributes.style, 'flex-grow:60');
    assert.equal(firstSegs[1].attributes.style, 'flex-grow:120');
    assert.equal(firstSegs[2].attributes['data-accent'], 'teal');

    const firstDurations = flatten(cards[0]).filter(e => e.className === 'assistant-timesplit-duration').map(e => e.textContent);
    assert.deepEqual(firstDurations, ['60 phút', '120 phút', '60 phút']);

    const secondTotal = flatten(cards[1]).find(e => e.className === 'assistant-timesplit-total');
    assert.equal(secondTotal?.textContent, '2 giờ/ngày');
});

test('upgraded interactive checklist card preserves previousElementSibling invariant and live progress updates', () => {
    const root = new Element('div');
    renderMarkdown(doc, root, '- [x] Nắm vững Java Core\n- [ ] Xây dựng REST API\n- [ ] Triển khai Docker\n- [ ] Viết test tự động');

    const all = flatten(root);
    const card = all.find(e => e.tag === 'section' && e.className === 'assistant-checklist-card');
    assert.ok(card, 'wraps checklist in <section class="assistant-checklist-card">');

    // Critical DOM invariant: summary (.assistant-checklist-progress) is immediate previousElementSibling of list (.assistant-checklist)
    assert.equal(card.children.length, 2);
    assert.equal(card.children[0].className, 'assistant-checklist-progress');
    assert.equal(card.children[1].className, 'assistant-checklist');

    const list = card.children[1];
    const progress = flatten(card.children[0]).find(e => e.tag === 'progress');
    const countEl = flatten(card.children[0]).find(e => e.className === 'assistant-checklist-count');
    const pctEl = flatten(card.children[0]).find(e => e.className === 'assistant-checklist-pct');
    const inputs = flatten(list).filter(e => e.tag === 'input');
    const rows = list.children;

    assert.equal(progress.max, 4);
    assert.equal(progress.value, 1);
    assert.equal(countEl.textContent, '1/4 mục tiêu');
    assert.equal(pctEl.textContent, '25%');
    assert.equal(rows[0].attributes['data-checked'], 'true');
    assert.equal(rows[1].attributes['data-checked'], 'false');

    // Toggle two checkboxes and fire change on list
    inputs[1].checked = true;
    inputs[2].checked = true;
    list.events.change();

    assert.equal(progress.value, 3);
    assert.equal(countEl.textContent, '3/4 mục tiêu');
    assert.equal(pctEl.textContent, '75%');
    assert.equal(rows[1].attributes['data-checked'], 'true');
    assert.equal(rows[2].attributes['data-checked'], 'true');
});

test('XSS neutralization blocks javascript:, data:, credential URLs, HTML payloads, and prototype pollution', () => {
    assert.equal(sanitizeResourceLinkUrl('javascript:alert(1)'), null);
    assert.equal(sanitizeResourceLinkUrl('data:text/html,<script>alert(1)</script>'), null);
    assert.equal(sanitizeResourceLinkUrl('//evil.test/phish'), null);
    assert.equal(sanitizeResourceLinkUrl('/\\evil.test'), null);
    assert.equal(sanitizeResourceLinkUrl('https://user:secret@evil.test/course'), null);
    assert.equal(sanitizeResourceLinkUrl('https://example.org/course'), 'https://example.org/course');
    assert.equal(sanitizeResourceLinkUrl('/view/99'), '/view/99');

    assert.equal(sanitizeCoverUrl('http://insecure.example/img.png'), null);
    assert.equal(sanitizeCoverUrl('data:image/svg+xml,<svg onload=alert(1)>'), null);
    assert.equal(sanitizeCoverUrl('javascript:alert(1)'), null);
    assert.equal(sanitizeCoverUrl('https://user:pass@cdn.example/a.png'), null);
    assert.equal(sanitizeCoverUrl('/documents/12/cover'), '/documents/12/cover');
    assert.equal(sanitizeCoverUrl('/repository/12/cover'), '/repository/12/cover');
    assert.equal(sanitizeCoverUrl('https://cdn.example.org/cover.jpg'), 'https://cdn.example.org/cover.jpg');

    // Prototype pollution guard across all 3 parsers
    const pollutedRoadmap = parseRoadmapJsonBlock('{"__proto__":{"roadmapPolluted":true},"steps":[{"period":"T1","title":"Safe"}]}');
    const pollutedResources = parseResourcesJsonBlock('{"constructor":{"prototype":{"resPolluted":true}},"items":[{"title":"<img src=x onerror=alert(1)>","url":"javascript:alert(1)","coverUrl":"javascript:alert(1)"}]}');
    const pollutedTime = parseTimeSplitJsonBlock('{"__proto__":{"timePolluted":true},"segments":[{"label":"<script>x</script>","minutes":30}]}');

    assert.ok(pollutedRoadmap);
    assert.ok(pollutedResources);
    assert.ok(pollutedTime);
    assert.equal(({}).roadmapPolluted, undefined);
    assert.equal(({}).resPolluted, undefined);
    assert.equal(({}).timePolluted, undefined);
    assert.equal(pollutedResources.items[0].url, null);
    assert.equal(pollutedResources.items[0].coverUrl, null);

    // Rendering untrusted payloads never invokes innerHTML and keeps markup inert text
    const root = new Element('div');
    renderMarkdown(doc, root, [
        '```resources',
        JSON.stringify({
            items: [{
                title: '<img src=x onerror=alert(1)>',
                provider: '<script>alert(2)</script>',
                description: 'An toàn tuyệt đối',
                url: 'javascript:alert(3)',
                coverUrl: 'data:text/html,evil',
            }],
        }),
        '```',
    ].join('\n'));
    const all = flatten(root);
    assert.equal(all.filter(e => e.tag === 'a').length, 0, 'dangerous href rejected');
    assert.equal(all.filter(e => e.tag === 'img').length, 0, 'dangerous cover rejected and swapped to monogram SVG');
    assert.equal(all.filter(e => e.tag === 'script').length, 0);
    assert.ok(all.some(e => e.className === 'assistant-resource-title' && e.textContent === '<img src=x onerror=alert(1)>'));

    // Oversized JSON (>50KB) rejected safely
    const huge = '{"steps":[' + '{"period":"T1","title":"A"},'.repeat(3000) + '{"period":"T2","title":"B"}]}';
    assert.equal(parseRoadmapJsonBlock(huge), null);
});

test('streaming safety holds back unclosed roadmap/resources/time-split fences and avoids multi-block false positives', () => {
    // 1. Closed roadmap followed by prose must NOT be treated as incomplete!
    const completedRoadmapWithProse = [
        '```roadmap',
        '{"title":"Lộ trình","steps":[{"period":"Tháng 1","title":"Java"}]}',
        '```',
        '',
        'Đoạn văn tiếp theo đã hoàn thành.',
    ].join('\n');

    const closedPrep = prepareStreamingMarkdown(completedRoadmapWithProse);
    assert.equal(closedPrep.hasIncompleteRichCard, false);
    assert.equal(closedPrep.incompleteRichCardType, null);
    assert.equal(closedPrep.hasIncompleteChart, false);
    assert.equal(closedPrep.safeMarkdown, completedRoadmapWithProse);

    // 2. Closed roadmap followed by unclosed resources holds back ONLY the unclosed resources fence
    const partialResources = [
        '```roadmap',
        '{"title":"Lộ trình","steps":[{"period":"Tháng 1","title":"Java"}]}',
        '```',
        '',
        '```resources',
        '{"items":[{"title":"CS50x","provider":"Harvard',
    ].join('\n');

    const prepRes = prepareStreamingMarkdown(partialResources);
    assert.equal(prepRes.hasIncompleteRichCard, true);
    assert.equal(prepRes.incompleteRichCardType, 'resources');
    assert.ok(prepRes.safeMarkdown.includes('"title":"Lộ trình"'));
    assert.ok(!prepRes.safeMarkdown.includes('CS50x'));

    const rootRes = new Element('div');
    renderStreamingMarkdown(doc, rootRes, partialResources);
    const allRes = flatten(rootRes);
    assert.equal(allRes.filter(e => e.className === 'assistant-roadmap-card').length, 1);
    assert.equal(allRes.filter(e => e.className === 'assistant-resources-list').length, 0);
    assert.ok(allRes.some(e => e.className === 'assistant-table-streaming-hint'
        && e.textContent === 'Đang tải danh sách khóa học & giáo trình…'));

    // 3. Unclosed roadmap & time-split streaming hints
    const rootRoad = new Element('div');
    renderStreamingMarkdown(doc, rootRoad, 'Giới thiệu:\n```roadmap\n{"title":"7 tháng","steps":[{"period":"T1');
    assert.ok(flatten(rootRoad).some(e => e.className === 'assistant-table-streaming-hint'
        && e.textContent === 'Đang dựng lộ trình học…'));

    const rootTime = new Element('div');
    renderStreamingMarkdown(doc, rootTime, 'Phân bổ:\n```timesplit\n{"total":"4h","segments":[{"label":"Code');
    assert.ok(flatten(rootTime).some(e => e.className === 'assistant-table-streaming-hint'
        && e.textContent === 'Đang tạo biểu đồ phân bổ thời gian…'));

    // 4. Stopped state shows Vietnamese stopped hint
    const rootStopped = new Element('div');
    renderStreamingMarkdown(doc, rootStopped, 'Phân bổ:\n```time-split\n{"total":"4h"', new Set(), () => {}, { stopped: true });
    assert.ok(flatten(rootStopped).some(e => e.className === 'assistant-table-streaming-hint'
        && e.textContent.includes('đã dừng')));

    // 5. Live updateStreamingMarkdown shows hint during stream and replaces cleanly on close
    const streamRoot = new StreamRootElement('div');
    updateStreamingMarkdown(doc, streamRoot, 'Mở đầu.\n\n```roadmap\n{"title":"T1","steps":[{"period":"Tháng 1"');
    assert.ok(flatten(streamRoot).some(e => e.className === 'assistant-table-streaming-hint'
        && e.textContent === 'Đang dựng lộ trình học…'));
    updateStreamingMarkdown(doc, streamRoot, 'Mở đầu.\n\n```roadmap\n{"title":"T1","steps":[{"period":"Tháng 1","title":"Java"}]}\n```');
    assert.equal(flatten(streamRoot).filter(e => e.className === 'assistant-table-streaming-hint').length, 0);
    assert.equal(flatten(streamRoot).filter(e => e.className === 'assistant-roadmap-card').length, 1);
});

test('helper exports identify rich card fence languages and extract clean monograms', () => {
    assert.equal(isRichCardFenceLang('roadmap'), true);
    assert.equal(isRichCardFenceLang('RESOURCES'), true);
    assert.equal(isRichCardFenceLang('time-split'), true);
    assert.equal(isRichCardFenceLang('timesplit'), true);
    assert.equal(isRichCardFenceLang('javascript'), false);

    assert.equal(extractMonogram('CS50x: Introduction to CS'), 'CS50');
    assert.equal(extractMonogram('Giáo trình Cơ sở dữ liệu'), 'GTC');
    assert.equal(extractMonogram('Docker'), 'DOC');
});


test('kpi-strip and interactive week-plan accordion render safely and update live day progress', () => {
    const root = new Element('div');
    renderMarkdown(doc, root, [
        '```kpi-strip',
        JSON.stringify({
            items: [
                { label: 'Thời gian học', value: '28 giờ' },
                { label: 'Thời lượng mỗi ngày', value: '4 giờ' },
                { label: 'Bài tập mục tiêu', value: '40 bài' },
            ],
        }),
        '```',
        '',
        '```week-plan',
        JSON.stringify({
            title: 'Tiến độ tuần 1',
            days: [
                {
                    day: 'Ngày 1',
                    duration: '4 giờ',
                    title: 'Làm quen với Java',
                    theory: ['Phân biệt JDK, JVM và JRE', 'Cấu trúc chương trình Java'],
                    practice: 'Viết 3 chương trình console đơn giản.',
                },
                {
                    day: 'Ngày 2',
                    duration: '4 giờ',
                    title: 'Biến và kiểu dữ liệu',
                    theory: ['Kiểu dữ liệu nguyên thủy'],
                    practice: 'Giải 6 bài tập về biến.',
                },
            ],
        }),
        '```',
    ].join('\n'));

    const all = flatten(root);
    assert.equal(all.filter(e => e.className === 'assistant-kpi-cell').length, 3);
    const titleEl = all.find(e => e.className === 'assistant-weekplan-title');
    const countEl = all.find(e => e.className === 'assistant-weekplan-count');
    const progress = all.find(e => e.className === 'assistant-weekplan-progress');
    const checkboxes = all.filter(e => e.className === 'assistant-weekplan-checkbox');
    const bodies = all.filter(e => e.className === 'assistant-weekplan-day-body');
    const toggles = all.filter(e => e.className === 'assistant-weekplan-day-toggle');

    assert.equal(titleEl.textContent, 'Lịch học tuần 1');
    assert.equal(countEl.textContent, '2 ngày');
    assert.equal(progress, undefined, 'No progress bar on 7-day schedule card');
    assert.equal(checkboxes.length, 0, 'No checkboxes on 7-day schedule card');
    assert.equal(bodies[0].hidden, false, 'Day 1 expanded by default');
    assert.equal(bodies[1].hidden, true, 'Day 2 collapsed by default');

    // Expand Day 2 via click, then collapse back, and verify "Mở tất cả / Thu gọn"
    toggles[1].events.click();
    assert.equal(bodies[1].hidden, false);
    const toggleAll = all.find(e => e.className === 'assistant-weekplan-toggle-all');
    assert.equal(toggleAll?.textContent, 'Thu gọn');
    toggleAll.events.click();
    assert.equal(bodies[0].hidden, true);
    assert.equal(bodies[1].hidden, true);
    assert.equal(toggleAll?.textContent, 'Mở tất cả');
    toggleAll.events.click();
    assert.equal(bodies[0].hidden, false);
    assert.equal(bodies[1].hidden, false);

    // Streaming incomplete week-plan fence is held cleanly
    const streamPrep = prepareStreamingMarkdown('## Lịch học\n```week-plan\n{"days":[{"day":"Ngày 1"');
    assert.equal(streamPrep.hasIncompleteRichCard, true);
    assert.equal(streamPrep.incompleteRichCardType, 'week-plan');
});

test('extractAgentConfirmationActions and renderAgentConfirmationBar support one-click confirm/cancel and StudyActions', () => {
    const token = 'agcfm_0123456789abcdef0123456789abcdef';
    const previewMd = `### Yêu cầu xác nhận trước khi thực thi\n- Mã xác nhận: \`${token}\`\nGửi **Xác nhận ${token}** để thực thi.`;
    const spec = extractAgentConfirmationActions(previewMd);
    assert.equal(spec?.kind, 'CONFIRMATION_GATE');
    assert.equal(spec?.actions.length, 2);
    assert.equal(spec?.actions[0].prompt, `Xác nhận ${token}`);
    assert.equal(spec?.actions[1].prompt, `Hủy ${token}`);

    // Already confirmed / cancelled / expired responses do NOT show confirm buttons again
    assert.equal(extractAgentConfirmationActions(`Đã hủy yêu cầu chờ xác nhận \`${token}\`.`), null);
    assert.equal(extractAgentConfirmationActions(`Mã xác nhận \`${token}\` không tồn tại hoặc đã hết hạn.`), null);

    // One-click button fires prompt once and disables both buttons
    const sent = [];
    const bar = renderAgentConfirmationBar(doc, spec, (prompt) => sent.push(prompt));
    const buttons = flatten(bar).filter(e => e.tag === 'button');
    assert.equal(buttons.length, 2);
    buttons[0].events.click();
    buttons[0].events.click(); // duplicate click ignored
    assert.deepEqual(sent, [`Xác nhận ${token}`]);
    assert.equal(buttons[0].disabled, true);
    assert.equal(buttons[1].disabled, true);

    // StudyActions consent tokens also render one-click quick buttons
    const studySpec = extractAgentConfirmationActions(
        'Trong 20 phút, gửi **Tạo bộ sưu tập abcdef1234** để lưu hoặc **Lưu mục tiêu abcdef1234** để ghi nhớ.'
    );
    assert.equal(studySpec?.kind, 'STUDY_ACTIONS');
    assert.deepEqual(studySpec?.actions.map(a => a.prompt), [
        'Tạo bộ sưu tập abcdef1234',
        'Lưu mục tiêu abcdef1234',
    ]);
});

test('malformed resources JSON with duplicate orphan key auto-repairs and resolves JUnit 5 & roadmap.sh directly', () => {
    const root = new Element('div');
    const brokenResourcesJson = '{"items":[{"title":"The Java Tutorials - Learning the Java Language","provider":"Oracle / Dev.java","description":"Tài liệu chính thức từ Oracle.","url":"","linkLabel":"Đọc tài liệu","coverUrl":"","badge":"Tài liệu","accent":"blue"},{"title":"Java Programming Mooc","provider":"University of Helsinki","description","description":"Khóa học lập trình Java nổi tiếng toàn cầu.","url":"","linkLabel":"Truy cập khóa học","coverUrl":"","badge":"Khóa học","accent":"teal"},{"title":"JUnit 5 User Guide","provider":"JUnit Team","description":"Hướng dẫn kiểm thử đơn vị.","url":"","badge":"Tài liệu","accent":"slate"},{"title":"Backend Developer Roadmap","provider":"roadmap.sh","description":"Lộ trình chuẩn Backend Developer.","url":"","badge":"Tài liệu","accent":"indigo"},]}';
    const md = '```resources\n' + brokenResourcesJson + '\n```';

    renderMarkdown(doc, root, md);
    const items = flatten(root).filter(e => e.tag === 'article' && e.className === 'assistant-resource-item');
    assert.equal(items.length, 4, 'Repaired resources JSON must render all 4 cards instead of raw code block');

    const links = items.map(card => flatten(card).find(e => e.className === 'assistant-resource-link')?.attributes.href);
    assert.equal(links[0], 'https://docs.oracle.com/javase/tutorial/');
    assert.equal(links[1], 'https://java-programming.mooc.fi/');
    assert.equal(links[2], 'https://junit.org/junit5/docs/current/user-guide/');
    assert.equal(links[3], 'https://roadmap.sh/backend');
});
