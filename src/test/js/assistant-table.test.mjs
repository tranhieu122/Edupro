import test from 'node:test';
import assert from 'node:assert/strict';
import {
    stripVietnameseDiacritics,
    parseNumericValue,
    parseDurationMinutes,
    parseDateTimestamp,
    classifyColumn,
    classifyStatus,
    detectCellType,
    detectColumnSchema,
    formatSmartCell,
    computeColumnStats,
    detectStructuredTable,
    buildTableFromTemplate,
    hasIncompleteTrailingTable,
    prepareStreamingMarkdown,
    neutralizeCsvFormula,
    serializeTableToCsv,
    serializeTableToMarkdown,
    serializeTableToTsv,
    serializeTableToExcelXml,
    renderEnhancedTable,
} from '../../main/resources/static/js/assistant-table.js';
import { renderMarkdown, renderStreamingMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

class FakeElement {
    constructor(tag, text = '') {
        this.tag = tag;
        this.tagName = tag.toUpperCase();
        this.nodeType = tag === '#text' ? 3 : 1;
        this.nodeValue = tag === '#text' ? text : null;
        this.children = [];
        this.parentNode = null;
        this.textContent = text;
        this.events = {};
        this.attributes = {};
        this.className = '';
        this.hidden = false;
        this.disabled = false;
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
    prepend(...nodes) {
        for (const n of nodes.reverse()) {
            if (!n) continue;
            n.parentNode = this;
            this.children.unshift(n);
        }
    }
    replaceChild(newNode, oldNode) {
        const idx = this.children.indexOf(oldNode);
        if (idx !== -1) {
            oldNode.parentNode = null;
            newNode.parentNode = this;
            this.children[idx] = newNode;
        }
        return oldNode;
    }
    remove() {
        if (this.parentNode) {
            const idx = this.parentNode.children.indexOf(this);
            if (idx !== -1) this.parentNode.children.splice(idx, 1);
            this.parentNode = null;
        }
    }
    setAttribute(name, value) { this.attributes[name] = String(value); }
    getAttribute(name) { return this.attributes[name] ?? null; }
    addEventListener(event, handler) { this.events[event] = handler; }
    focus() { this.focused = true; }
    set innerHTML(_) { throw new Error('XSS violation: innerHTML must never be used'); }
}

function makeFakeDoc(withBody = false) {
    const body = withBody ? new FakeElement('body') : null;
    const listeners = {};
    return {
        body,
        listeners,
        createElement: (tag) => new FakeElement(tag),
        createTextNode: (text) => new FakeElement('#text', text),
        addEventListener: (ev, fn) => { listeners[ev] = fn; },
        removeEventListener: (ev) => { delete listeners[ev]; },
    };
}

const fakeDoc = makeFakeDoc(false);
const flatten = (el) => [el, ...(el.children || []).flatMap(flatten)];

test('detectStructuredTable recognizes JSON Array (localized roadmap), Structured JSON, Clean HTML Table, CSV, TSV, Structured List and rejects prose', () => {
    // 1. Roadmap JSON with field localization
    const roadmap = detectStructuredTable(JSON.stringify([
        { month: 'Tháng 1', topic: 'Java Core & OOP', duration: '4 tuần', expectedOutcome: 'Xây dựng ứng dụng CLI' },
        { month: 'Tháng 2', topic: 'Spring Boot & JPA', duration: '4 tuần', expectedOutcome: 'REST API hoàn chỉnh' },
    ]), { localizeHeaders: true });
    assert.ok(roadmap);
    assert.equal(roadmap.sourceType, 'JSON_ARRAY');
    assert.deepEqual(roadmap.headers, ['Tháng', 'Trọng tâm', 'Thời lượng', 'Kết quả hướng tới']);
    assert.equal(roadmap.rows.length, 2);

    // 2. Structured JSON object { columns, rows }
    const sqlStats = detectStructuredTable(JSON.stringify({
        columns: ['Khoa', 'Tài liệu', 'Lượt tải'],
        rows: [['CNTT', 45, 1200], ['Kinh tế', 30, 850]],
    }));
    assert.ok(sqlStats);
    assert.equal(sqlStats.sourceType, 'STRUCTURED_JSON');
    assert.equal(sqlStats.rows[0][2], '1200');

    // 3. Clean HTML Table with embedded script stripped safely
    const htmlTable = detectStructuredTable(
        '<table><tr><th>Công nghệ</th><th>Điểm</th></tr><tr><td>Java<script>alert(1)</script></td><td>9.5</td></tr></table>'
    );
    assert.ok(htmlTable);
    assert.equal(htmlTable.sourceType, 'HTML_TABLE');
    assert.equal(htmlTable.rows[0][0], 'Java');

    // 4. CSV with quoted commas & TSV
    const csv = detectStructuredTable('STT,Tên tài liệu,Lượt tải\n1,"Giáo trình Java, tập 1",120\n2,Bài tập Spring Boot,85');
    assert.equal(csv.sourceType, 'CSV');
    assert.equal(csv.rows[0][1], 'Giáo trình Java, tập 1');

    const tsv = detectStructuredTable('Cột A\tCột B\nGiá trị 1\t100\nGiá trị 2\t200');
    assert.equal(tsv.sourceType, 'TSV');

    // 5. Structured colon/pipe list
    const listTbl = detectStructuredTable(
        '- Tháng: 1 | Trọng tâm: Java Core | Thời lượng: 4 tuần\n- Tháng: 2 | Trọng tâm: Spring Boot | Thời lượng: 4 tuần'
    );
    assert.ok(listTbl);
    assert.equal(listTbl.sourceType, 'STRUCTURED_LIST');
    assert.deepEqual(listTbl.headers, ['Tháng', 'Trọng tâm', 'Thời lượng']);

    // 6. Rejects ordinary prose & prototype pollution keys
    assert.equal(detectStructuredTable('Đây là đoạn văn tiếng Việt bình thường, có dấu phẩy, không phải bảng.'), null);
    const polluted = detectStructuredTable('[{"__proto__":{"polluted":true},"Môn":"Java","Điểm":9}]');
    assert.ok(polluted);
    assert.ok(!polluted.headers.includes('__proto__'));
    assert.equal(({}).polluted, undefined);
});

test('smart data type detection preserves leading-zero IDs, detects dates/durations/negative numbers, and refuses mixed-unit sums', () => {
    // Leading-zero codes MUST NOT become numbers
    assert.equal(parseNumericValue('012345'), null);
    assert.equal(parseNumericValue('0987654321'), null);
    assert.equal(detectCellType('012345'), 'CODE');
    assert.equal(formatSmartCell('012345', 'narrow', { type: 'CODE' }), '012345');

    // Negative numbers, Vietnamese thousands, currency, percentages, sizes
    assert.deepEqual(parseNumericValue('-15.5'), { value: -15.5, kind: 'number', unit: '', isInt: false });
    assert.equal(parseNumericValue('1.250').value, 1250);
    assert.equal(parseNumericValue('250.000đ').value, 250000);
    assert.equal(parseNumericValue('250.000đ').unit, 'VND');
    assert.equal(parseNumericValue('92.5%').kind, 'percent');
    assert.equal(parseNumericValue('12.5 MB').unit, 'MB');

    // Dates & ambiguous date guard
    assert.ok(parseDateTimestamp('2026-03-15') !== null);
    assert.ok(parseDateTimestamp('15/03/2026') !== null);
    assert.equal(parseDateTimestamp('01/02/2026', false), null, 'must not guess ambiguous DD/MM without schema/header');
    assert.ok(parseDateTimestamp('01/02/2026', true) !== null);

    // Durations
    assert.equal(parseDurationMinutes('30 phút'), 30);
    assert.equal(parseDurationMinutes('2 giờ'), 120);
    assert.equal(parseDurationMinutes('1 tuần'), 60 * 24 * 7);

    // Mixed units protection: refuse summing KB + MB or VND + USD
    const mixedSchema = detectColumnSchema('Chi phí', ['100.000đ', '$50']);
    assert.equal(mixedSchema.mixedUnits, true);
    assert.equal(mixedSchema.summable, false);
    assert.equal(computeColumnStats(['100.000đ', '$50'], mixedSchema), null);

    // Non-summable STT column
    const sttSchema = detectColumnSchema('STT', ['1', '2', '3']);
    assert.equal(sttSchema.summable, false);

    // Explicit ratio-percent formatting only with schema
    assert.equal(formatSmartCell('0.85', 'numeric', { type: 'DECIMAL' }), '0,85');
    assert.equal(formatSmartCell('0.85', 'numeric', { type: 'DECIMAL', format: 'ratio-percent' }), '85%');
});

test('calculation engine computes sum, avg, median, min, max, range accurately including negative numbers', () => {
    const stats = computeColumnStats(['10', '20', '30', '-10', '50']);
    assert.equal(stats.count, 5);
    assert.equal(stats.sum, 100);
    assert.equal(stats.avg, 20);
    assert.equal(stats.median, 20);
    assert.equal(stats.min, -10);
    assert.equal(stats.max, 50);
    assert.equal(stats.range, 60);
});

test('CSV Formula Injection neutralization, Markdown, TSV and Excel XML exports work without mutating raw data', () => {
    assert.equal(neutralizeCsvFormula('=SUM(A1:A2)'), "'=SUM(A1:A2)");
    assert.equal(neutralizeCsvFormula('+1+1'), "'+1+1");
    assert.equal(neutralizeCsvFormula('-2+3'), "'-2+3");
    assert.equal(neutralizeCsvFormula('@CMD'), "'@CMD");
    assert.equal(neutralizeCsvFormula('-15.5'), '-15.5');

    const rawRows = [['=HYPERLINK("http://evil")', '-15.5'], ['B, "C" | D', '100']];
    const csv = serializeTableToCsv(['Tên', 'Giá trị'], rawRows);
    assert.ok(csv.startsWith('\uFEFF'));
    assert.ok(csv.includes('"\'=HYPERLINK(""http://evil"")"'));
    assert.equal(rawRows[0][0], '=HYPERLINK("http://evil")', 'raw data in memory must never be mutated');

    const md = serializeTableToMarkdown(['Tên', 'Điểm'], [['A | B', '9.5']], ['left', 'right']);
    assert.ok(md.includes('A \\| B'));
    assert.ok(md.includes(':--- | ---:'));

    const tsv = serializeTableToTsv(['Tên', 'Giá trị'], [['=1+1', '10']]);
    assert.ok(tsv.includes("'=1+1\t10"));

    const xls = serializeTableToExcelXml(['Tên', 'Điểm'], [['<script>alert(1)</script>', '9.5']]);
    assert.ok(xls.includes('&lt;script&gt;alert(1)&lt;/script&gt;'));
    assert.ok(!xls.includes('<script>'));
    assert.ok(xls.includes('<Data ss:Type="Number">9.5</Data>'));
});

test('interactive table supports Vietnamese accent-insensitive search, column search, 3-state sort, multi-filter, and filtered row values', () => {
    const headers = ['Tên tài liệu', 'Danh mục', 'Lượt tải', 'Trạng thái'];
    const rows = [
        ['Giáo trình Tiếng Việt', 'Văn học', '2', 'Hoàn thành'],
        ['Spring Boot Nâng Cao', 'CNTT', '100', 'Đang xử lý'],
        ['Cấu trúc dữ liệu', 'CNTT', '10', 'Hoàn thành'],
        ['Kinh tế vi mô', 'Kinh tế', '45', 'Chờ duyệt'],
        ['Phân tích hệ thống', 'CNTT', '80', 'Thất bại'],
    ];

    const card = renderEnhancedTable(fakeDoc, { headers, rows });
    const all = flatten(card);
    const ths = all.filter(e => e.tag === 'th');
    const tbody = all.find(e => e.tag === 'tbody');

    // Numeric sorting: 2, 10, 45, 80, 100 (NOT lexicographical 10, 100, 2!)
    ths[2].events.click(); // asc
    assert.deepEqual(tbody.children.map(tr => tr.children[2].attributes['data-raw-value']), ['2', '10', '45', '80', '100']);
    ths[2].events.click(); // desc
    assert.deepEqual(tbody.children.map(tr => tr.children[2].attributes['data-raw-value']), ['100', '80', '45', '10', '2']);
    ths[2].events.click(); // 3rd click -> restore original order!
    assert.deepEqual(tbody.children.map(tr => tr.children[2].attributes['data-raw-value']), ['2', '100', '10', '45', '80']);

    // Status semantic badges render icon + text (never color alone)
    assert.ok(all.some(e => e.className === 'at-status-badge is-success' && e.textContent.includes('✓')));
    assert.ok(all.some(e => e.className === 'at-status-badge is-danger' && e.textContent.includes('✕')));

    // Vietnamese diacritic-insensitive search: 'tieng viet' matches 'Giáo trình Tiếng Việt'
    const search = all.find(e => e.tag === 'input' && e.className === 'assistant-table-search');
    search.value = 'tieng viet';
    search.events.input();
    assert.equal(tbody.children.length, 1);
    assert.equal(tbody.children[0].children[0].attributes['data-raw-value'], 'Giáo trình Tiếng Việt');

    // Empty state when no match
    search.value = 'khong-ton-tai-xyz';
    search.events.input();
    assert.equal(tbody.children.length, 1);
    assert.equal(tbody.children[0].className, 'assistant-table-empty-row');

    // Clear search & test multi-condition filter (Danh mục = CNTT AND Lượt tải >= 50)
    const clearBtn = all.find(e => e.tag === 'button' && e.className.includes('is-clear-search'));
    clearBtn.events.click();
    assert.equal(tbody.children.length, 5);

    const catSelect = all.find(e => e.tag === 'select' && e.attributes['aria-label'] === 'Lọc theo Danh mục');
    const minNum = all.find(e => e.tag === 'input' && e.attributes['aria-label'] === 'Lượt tải tối thiểu');
    catSelect.value = 'CNTT';
    catSelect.events.change();
    minNum.value = '50';
    minNum.events.input();
    assert.equal(tbody.children.length, 2); // 100 and 80

    assert.equal(all.find(e => e.tag === 'tfoot'), undefined);
    assert.deepEqual(tbody.children.map(row => row.children[2].attributes['data-raw-value']).sort(), ['100','80']);

    // Reset button restores full 5 rows
    const resetBtn = all.find(e => e.tag === 'button' && e.className.includes('is-reset-btn'));
    resetBtn.events.click();
    assert.equal(tbody.children.length, 5);
});

test('singleton Fullscreen Modal preserves live DOM, single close button, Escape key and citations', () => {
    const doc = makeFakeDoc(true);
    const host = doc.createElement('div');
    doc.body.appendChild(host);

    let cited = null;
    const md = '| Công nghệ | Định nghĩa | Nguồn |\n| :--- | :--- | :---: |\n| Java | Ngôn ngữ lập trình | [1] |\n| Spring | Framework | [2] |';
    renderMarkdown(doc, host, md, new Set([1, 2]), (n) => { cited = n; });

    const expandBtn = flatten(host).find(e => e.tag === 'button' && e.textContent === 'Phóng to');
    assert.ok(expandBtn);
    expandBtn.events.click();

    // Exactly 1 modal, 1 close button
    const modals = flatten(doc.body).filter(e => e.attributes.role === 'dialog');
    assert.equal(modals.length, 1);
    const closeBtns = flatten(modals[0]).filter(e => e.className === 'assistant-table-modal-close');
    assert.equal(closeBtns.length, 1);

    // Citation inside modal still triggers original handler!
    const citeBtn = flatten(modals[0]).find(e => e.tag === 'button' && e.className === 'citation assistant-citation');
    assert.ok(citeBtn);
    citeBtn.events.click();
    assert.equal(cited, 1);

    // Escape closes modal and restores table back into host + focuses trigger button
    doc.listeners.keydown({ key: 'Escape', preventDefault() {} });
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 0);
    assert.ok(flatten(host).some(e => e.className === 'assistant-table-card'));
    assert.equal(expandBtn.focused, true);
});

test('streaming table safety drops incomplete trailing row without breaking completed rows and handles Stop cleanly', () => {
    const partialMd = [
        'Kết quả so sánh:',
        '| Ngôn ngữ | Kiểu |',
        '| --- | --- |',
        '| Java | Tĩnh |',
        '| Python | Đang gõ dở',
    ].join('\n');

    assert.equal(hasIncompleteTrailingTable(partialMd), true);
    const prep = prepareStreamingMarkdown(partialMd);
    assert.equal(prep.hasIncompleteTable, true);
    assert.ok(prep.safeMarkdown.includes('| Java | Tĩnh |'));
    assert.ok(!prep.safeMarkdown.includes('Đang gõ dở'));

    const root = new FakeElement('div');
    renderStreamingMarkdown(fakeDoc, root, partialMd, new Set(), () => {}, { stopped: true });
    const all = flatten(root);
    const tbody = all.find(e => e.tag === 'tbody');
    assert.equal(tbody.children.length, 1, 'only the complete Java row is rendered');
    assert.ok(all.some(e => e.className === 'assistant-table-streaming-hint' && e.textContent.includes('đã dừng')));
});

test('Markdown renderer preserves code blocks containing pipe tables, multiple consecutive tables, escaped pipes and XSS safety', () => {
    const root = new FakeElement('div');
    const md = [
        '| Cột A | Cột B |',
        '| :--- | ---: |',
        '| A \\| B | 10 |',
        '',
        '| X | Y |',
        '| --- | --- |',
        '| `<img src=x onerror=alert(1)>` | [Link](javascript:alert(1)) |',
        '',
        '```markdown',
        '| Đây là code | Không phải bảng |',
        '| --- | --- |',
        '| 1 | 2 |',
        '```',
    ].join('\n');

    renderMarkdown(fakeDoc, root, md, new Set(), () => {});
    const all = flatten(root);

    // Exactly 2 rendered smart tables (code block markdown table MUST remain <pre><code>!)
    assert.equal(all.filter(e => e.className === 'assistant-table-card').length, 2);
    assert.ok(all.some(e => e.tag === 'code' && e.textContent.includes('| Đây là code |')));
    // No javascript: links
    assert.equal(all.filter(e => e.tag === 'a' && String(e.attributes.href || '').startsWith('javascript:')).length, 0);
    // Alignment classes applied
    assert.ok(all.some(e => e.tag === 'th' && e.className.includes('at-align-right')));
});

test('adaptive pagination keeps DOM node count O(pageSize) for 1,000-row datasets while searching full dataset', async () => {
    const headers = ['Mã', 'Tài liệu', 'Điểm', 'Tiến độ'];
    const rows = Array.from({ length: 1000 }, (_, i) => [
        `DOC-${String(i + 1).padStart(4, '0')}`,
        `Tài liệu học tập số ${i + 1}`,
        String((i % 10) + 1),
        `${i % 101}%`,
    ]);

    const card = renderEnhancedTable(fakeDoc, { headers, rows });
    const all = flatten(card);
    const tbody = all.find(e => e.tag === 'tbody');
    assert.equal(tbody.children.length, 25, 'adaptive pagination renders only 25 rows in DOM on page 1');

    // Pagination next button advances to page 2
    const nextBtn = all.find(e => e.tag === 'button' && e.textContent.includes('Sau'));
    assert.ok(nextBtn);
    nextBtn.events.click();
    assert.equal(tbody.children[0].children[0].attributes['data-raw-value'], 'DOC-0026');

    assert.equal(all.find(e => e.tag === 'tfoot'), undefined);
    const search = all.find(e => e.tag === 'input' && e.type === 'search');
    search.value = 'DOC-0999';
    search.events.input();
    await new Promise(resolve => setTimeout(resolve, 200));
    assert.equal(tbody.children.length, 1);
    assert.equal(tbody.children[0].children[0].attributes['data-raw-value'], 'DOC-0999');
});

test('buildTableFromTemplate and stripVietnameseDiacritics work reliably with zero API calls', () => {
    assert.equal(stripVietnameseDiacritics('Đồ án Công nghệ Thông tin'), 'do an cong nghe thong tin');
    const tbl = buildTableFromTemplate('roadmap', [
        { month: 'Tháng 1', topic: 'Java', duration: '4 tuần', expectedOutcome: 'OOP' },
    ], { localizeHeaders: true });
    assert.deepEqual(tbl.headers, ['Tháng', 'Trọng tâm', 'Thời lượng', 'Kết quả hướng tới']);
});

test('document links in Markdown tables auto-render book cover thumbnails with error fallback and clean raw export', () => {
    const md = [
        '| Tài liệu | Lượt tải |',
        '| :--- | ---: |',
        '| [Giáo trình Think Java](/view/331) | 231 |',
        '| [Tài liệu cá nhân](/documents/42) | 12 |',
        '| [Nguồn ngoài](https://example.com/book) | 5 |',
    ].join('\n');
    const host = fakeDoc.createElement('div');
    renderMarkdown(fakeDoc, host, md, new Set(), () => {});
    const all = flatten(host);
    const covers = all.filter(e => e.tag === 'img' && String(e.className || '').includes('at-doc-cover'));
    assert.equal(covers.length, 2, 'only internal EduRepo document links render cover thumbnails');
    assert.equal(covers[0].attributes.src, '/repository/331/cover');
    assert.equal(covers[1].attributes.src, '/documents/42/cover');
    // Error fallback hides cover link gracefully
    const firstCoverLink = covers[0].parentNode;
    assert.equal(firstCoverLink.hidden, false);
    covers[0].events.error();
    assert.equal(firstCoverLink.hidden, true);
    // Document cell wraps link inside .at-doc-info while keeping original raw value for export
    const firstTd = all.find(e => e.tag === 'td' && String(e.className || '').includes('is-doc-cell'));
    assert.equal(firstTd.attributes['data-raw-value'], '[Giáo trình Think Java](/view/331)');
    const infoLink = flatten(firstTd).find(e => e.tag === 'a' && e.attributes.href === '/view/331' && !String(e.className || '').includes('at-doc-cover-link'));
    assert.ok(infoLink);
    assert.equal(flatten(infoLink).map(e => e.textContent).join(''), 'Giáo trình Think Java');
});
