import test from 'node:test';
import assert from 'node:assert/strict';
import {
    ALLOWED_CHART_TYPES,
    normalizeChartSpec,
    parseChartJsonBlock,
    canRenderChartType,
    recommendChartTypes,
    analyzeTableForChart,
    buildChartSpecFromTable,
    computeGrowthRate,
    computeMovingAverage,
    computeCumulativeSum,
    computeFrequencyDistribution,
    computeChartStatistics,
    buildEChartsOption,
    renderChartCard,
} from '../../main/resources/static/js/assistant-chart.js';
import { disposeAllAssistantCharts as disposeRenderedCharts, updateStreamingMarkdown, renderMarkdown, renderStreamingMarkdown } from '../../main/resources/static/js/assistant-markdown.js';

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
    replaceChildren(...nodes) { for (const child of [...this.children]) child.remove(); this.append(...nodes); }
    appendChild(n) { this.append(n); return n; }
    contains(target) {
        if (this === target) return true;
        return this.children.some(c => typeof c.contains === 'function' && c.contains(target));
    }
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

test('intelligent chart selection recommends bar, line, donut, radar, heatmap and enforces negative/unit guards', () => {
    // 1. Time-series -> Line
    const ts = normalizeChartSpec({
        title: 'Xu hướng lượt tải theo tháng',
        categories: ['Tháng 1', 'Tháng 2', 'Tháng 3', 'Tháng 4'],
        series: [{ name: 'Lượt tải', values: [120, 180, 150, 240], unit: 'lượt' }],
    });
    assert.equal(ts.chartType, 'line');
    assert.ok(ts.supportedChartTypes.includes('area'));

    // 2. Proportion -> Donut / Pie
    const share = normalizeChartSpec({
        title: 'Cơ cấu tài liệu theo khoa',
        categories: ['CNTT', 'Kinh tế', 'Ngoại ngữ'],
        series: [{ name: 'Tài liệu', values: [50, 30, 20] }],
    });
    assert.equal(share.chartType, 'donut');
    assert.ok(share.supportedChartTypes.includes('pie'));

    // 3. Negative values MUST block Pie & Donut
    const neg = normalizeChartSpec({
        title: 'Biến động lợi nhuận',
        chartType: 'pie',
        categories: ['Q1', 'Q2', 'Q3'],
        series: [{ name: 'Chênh lệch', values: [-15, 20, 35] }],
    });
    assert.equal(canRenderChartType('pie', neg), false);
    assert.equal(canRenderChartType('donut', neg), false);
    assert.notEqual(neg.chartType, 'pie');

    // 4. Mixed units MUST block Radar & Stacked Bar
    const mixed = normalizeChartSpec({
        title: 'Chi phí đa tiền tệ',
        chartType: 'radar',
        categories: ['Mục A', 'Mục B', 'Mục C'],
        series: [
            { name: 'Nội địa', values: [100, 200, 300], unit: 'VND' },
            { name: 'Quốc tế', values: [10, 20, 30], unit: 'USD' },
        ],
    });
    assert.equal(canRenderChartType('radar', mixed), false);
    assert.equal(canRenderChartType('stacked_bar', mixed), false);
    assert.notEqual(mixed.chartType, 'radar');

    // 5. Multi-series compatible -> Radar & Heatmap & Grouped Bar supported
    const multi = normalizeChartSpec({
        title: 'Đánh giá năng lực học tập',
        categories: ['Java', 'SQL', 'Thuật toán', 'Mạng'],
        series: [
            { name: 'Kỳ 1', values: [7.5, 8.0, 6.5, 7.0], unit: 'điểm' },
            { name: 'Kỳ 2', values: [8.8, 8.5, 8.0, 7.8], unit: 'điểm' },
        ],
    });
    assert.equal(canRenderChartType('radar', multi), true);
    assert.equal(canRenderChartType('heatmap', multi), true);
    assert.equal(canRenderChartType('grouped_bar', multi), true);
});

test('statistical engine preserves zeros vs nulls, avoids division by zero, and computes MA/cumSum/histogram', () => {
    assert.equal(computeGrowthRate(50, 0), null, 'must never divide by zero');
    assert.equal(computeGrowthRate(120, 100), 20);
    assert.deepEqual(computeMovingAverage([10, 20, 30, 40], 2), [10, 15, 25, 35]);
    assert.deepEqual(computeCumulativeSum([10, 0, null, 25]), [10, 10, null, 35]);

    const hist = computeFrequencyDistribution([1, 2, 3, 4, 5, 6, 7, 8], 4);
    assert.equal(hist.counts.reduce((a, b) => a + b, 0), 8);

    const spec = normalizeChartSpec({
        title: 'Lượt xem theo tháng',
        categories: ['Tháng 1', 'Tháng 2', 'Tháng 3', 'Tháng 4'],
        series: [{ name: 'Lượt xem', values: [0, null, 100, 150] }],
    });
    // Zero stays 0, missing stays null!
    assert.equal(spec.series[0].values[0], 0);
    assert.equal(spec.series[0].values[1], null);

    const stats = computeChartStatistics(spec);
    assert.equal(stats.primary.count, 3);
    assert.equal(stats.primary.missingCount, 1);
    assert.equal(stats.primary.sum, 250);
    assert.equal(stats.primary.max, 150);
    assert.equal(stats.primary.min, 0);
    assert.equal(stats.primary.growthRate, 50);
});

test('buildEChartsOption generates valid safe options across all priority chart types and escapes tooltip XSS', () => {
    const multiSpec = normalizeChartSpec({
        title: 'So sánh <script>alert(1)</script>',
        categories: ['CNTT', 'Kinh tế', 'Cơ khí', 'Điện tử'],
        series: [
            { name: '<b>Xem</b>', values: [100, 200, 150, 180], unit: 'lượt' },
            { name: 'Tải', values: [40, 90, 60, 75], unit: 'lượt' },
        ],
    });

    for (const type of ['bar', 'horizontal_bar', 'grouped_bar', 'stacked_bar', 'line', 'area', 'radar', 'scatter', 'heatmap', 'combo']) {
        const opt = buildEChartsOption(multiSpec, { chartType: type });
        assert.ok(opt && Array.isArray(opt.series) && opt.series.length >= 1, `option failed for ${type}`);
    }

    // Verify tooltip formatter escapes XSS payload
    const opt = buildEChartsOption(multiSpec, { chartType: 'bar' });
    const tipHtml = opt.tooltip.formatter([{
        axisValueLabel: '<img src=x onerror=alert(1)>',
        seriesName: '<b>Xem</b>',
        seriesIndex: 0,
        value: 100,
    }]);
    assert.ok(!tipHtml.includes('<img'));
    assert.ok(!tipHtml.includes('<b>'));
    assert.ok(tipHtml.includes('&lt;img'));

    // Single-series Pie, Donut, Funnel, Gauge, Histogram
    const singleSpec = normalizeChartSpec({
        title: 'Cơ cấu',
        categories: ['A', 'B', 'C', 'D'],
        series: [{ name: 'SL', values: [10, 20, 30, 40] }],
    });
    for (const type of ['pie', 'donut', 'funnel', 'gauge', 'histogram']) {
        const o = buildEChartsOption(singleSpec, { chartType: type });
        assert.ok(o.series.length === 1, `single option failed for ${type}`);
    }
    assert.ok(ALLOWED_CHART_TYPES.length >= 15);
});

test('Table-to-Chart and Chart-to-Table bidirectional integration works seamlessly with 0 API calls', () => {
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const md = [
        '| Khoa | Lượt xem | Lượt tải |',
        '| --- | ---: | ---: |',
        '| CNTT | 1200 | 450 |',
        '| Kinh tế | 850 | 310 |',
        '| Ngoại ngữ | 640 | 220 |',
    ].join('\n');

    renderMarkdown(doc, root, md, new Set(), () => {});
    const all = flatten(root);

    // Chartable table automatically gets 'Biểu đồ' button
    const chartBtn = all.find(e => e.tag === 'button' && e.textContent === 'Biểu đồ');
    assert.ok(chartBtn, 'Table-to-Chart button should appear on numeric tables');

    // Clicking 'Biểu đồ' renders inline Chart Studio with X/Y selectors & SVG fallback chart
    chartBtn.events.click();
    const afterClick = flatten(root);
    assert.ok(afterClick.some(e => e.className === 'assistant-t2c-panel'));
    assert.ok(afterClick.some(e => e.className === 'assistant-chart-card'));
    assert.ok(afterClick.some(e => e.tag === 'svg' && e.attributes.class === 'assistant-chart-svg-fallback'));

    // Clicking 'Quay lại bảng' restores table and disposes chart cleanly
    const backBtn = afterClick.find(e => e.tag === 'button' && e.textContent === 'Quay lại bảng');
    assert.ok(backBtn);
    backBtn.events.click();
    assert.equal(chartBtn.textContent, 'Biểu đồ');
});

test('fenced ```chart JSON renders directly in Markdown (live, cache, F5) with Chart-to-Table toggle, Fullscreen and cleanup', () => {
    const doc = makeFakeDoc(true);
    const host = doc.createElement('div');
    doc.body.appendChild(host);

    const md = [
        'Thống kê tải tài liệu:',
        '```chart',
        JSON.stringify({
            title: 'Thống kê học liệu theo quý',
            chartType: 'bar',
            categories: ['Q1', 'Q2', 'Q3', 'Q4'],
            series: [{ name: 'Lượt tải', values: [120, 210, 190, 320], unit: 'lượt' }],
            dataSource: 'MySQL EduRepo',
            citation: '[1]',
        }),
        '```',
    ].join('\n');

    renderMarkdown(doc, host, md, new Set(), () => {});
    const all = flatten(host);

    const chartCard = all.find(e => e.className === 'assistant-chart-card');
    assert.ok(chartCard, 'fenced chart block should render as interactive chart card');
    assert.ok(!all.some(e => e.tag === 'pre'), 'should not show raw JSON code block');

    // KPI summary strip rendered
    assert.ok(all.some(e => e.className === 'assistant-chart-kpi-row'));

    // Chart-to-Table toggle creates interactive smart table
    const viewTableBtn = all.find(e => e.tag === 'button' && e.textContent === 'Xem bảng');
    assert.ok(viewTableBtn);
    viewTableBtn.events.click();
    assert.ok(flatten(chartCard).some(e => e.className === 'assistant-table-card'));

    // Fullscreen modal opens with single dialog and closes on Escape
    const expandBtn = all.find(e => e.tag === 'button' && e.textContent === 'Phóng to');
    expandBtn.events.click();
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 1);
    doc.listeners.keydown({ key: 'Escape', preventDefault() {} });
    assert.equal(flatten(doc.body).filter(e => e.attributes.role === 'dialog').length, 0);
    assert.equal(expandBtn.focused, true);

    // Cleanup disposes registered chart cleanly (zero leak)
    disposeRenderedCharts(host);
    assert.equal(chartCard._chartCleanup, null);
});

test('streaming chart safety holds back incomplete fenced chart JSON and handles Stop cleanly', () => {
    const doc = makeFakeDoc(false);
    const root = doc.createElement('div');
    const partialChartMd = [
        'Phân tích dữ liệu:',
        '```chart',
        '{"title":"Đang tải","categories":["A","B"],"series":[{"name":"X","values":[10',
    ].join('\n');

    renderStreamingMarkdown(doc, root, partialChartMd, new Set(), () => {}, { stopped: true });
    const all = flatten(root);
    assert.equal(all.filter(e => e.className === 'assistant-chart-card').length, 0);
    assert.ok(all.some(e => e.className === 'assistant-table-streaming-hint' && e.textContent.includes('biểu đồ')));
});

test('security hardening blocks prototype pollution, untrusted callbacks, and samples oversized datasets cleanly', () => {
    // Rejects callback functions in spec
    assert.equal(normalizeChartSpec({
        title: 'Evil',
        categories: ['A'],
        series: [{ name: 'X', values: [1] }],
        formatter: () => 'hacked',
    }), null);

    // Prototype pollution guard
    const spec = parseChartJsonBlock('{"__proto__":{"chartPolluted":true},"title":"Safe","categories":["A","B"],"series":[{"name":"S","values":[10,20]}]}');
    assert.ok(spec);
    assert.equal(({}).chartPolluted, undefined);

    // Oversized 1,200-point dataset -> controlled sampling + explicit notice + animation disabled
    const bigCats = Array.from({ length: 1200 }, (_, i) => `Ngày ${i + 1}`);
    const bigVals = Array.from({ length: 1200 }, (_, i) => (i * 13) % 100);
    const bigSpec = normalizeChartSpec({
        title: 'Truy cập 1200 ngày',
        categories: bigCats,
        series: [{ name: 'Lượt truy cập', values: bigVals }],
    });
    assert.equal(bigSpec.isSampled, true);
    assert.equal(bigSpec.rawPointCount, 1200);
    assert.equal(bigSpec.categories.length, 500);
    const bigOpt = buildEChartsOption(bigSpec);
    assert.equal(bigOpt.animation, false, 'animation must disable for large datasets');
    assert.ok(Array.isArray(bigOpt.dataZoom), 'dataZoom enabled automatically for > 12 categories');
});

test('analyzeTableForChart and buildChartSpecFromTable handle CSV/MySQL tabular inputs cleanly', () => {
    const headers = ['Tháng', 'Doanh thu', 'Chi phí'];
    const rows = [['Tháng 1', '100', '60'], ['Tháng 2', '150', '80'], ['Tháng 3', '200', '95']];
    const analysis = analyzeTableForChart(headers, rows);
    assert.equal(analysis.chartable, true);
    assert.equal(analysis.defaultX, 0);
    assert.equal(analysis.yCols.length, 2);

    const spec = buildChartSpecFromTable({ headers, rows, xColIdx: 0, yColIndices: [1, 2] });
    assert.equal(spec.series.length, 2);
    assert.equal(spec.chartType, 'line');
});

test('stream deltas preserve complete blocks and replace only the growing tail', () => {
    const doc = makeFakeDoc();
    const root = doc.createElement('div');
    updateStreamingMarkdown(doc, root, 'First paragraph.\n\nPartial');
    const [first, tail] = root.children;
    updateStreamingMarkdown(doc, root, 'First paragraph.\n\nPartial text.');
    assert.equal(root.children.length, 2);
    assert.equal(root.children[0], first);
    assert.notEqual(root.children[1], tail);
    assert.ok(flatten(root.children[1]).some(el => el.textContent === 'Partial text.'));
});
