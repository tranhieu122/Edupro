import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
    buildAxisTicks,
    buildPieSlices,
    computeAxisMax,
    formatEndOfBarValue,
    formatTooltipMetric,
    initDocumentRankings,
    orderRankingItems,
    orderDownloadComparison
} from '../../main/resources/static/js/modules/document-rankings.js';

function createClassList(initial = []) {
    const set = new Set(initial);
    return {
        add: (...names) => names.forEach((n) => set.add(n)),
        remove: (...names) => names.forEach((n) => set.delete(n)),
        toggle: (name, force) => {
            if (force === undefined) {
                if (set.has(name)) { set.delete(name); return false; }
                set.add(name); return true;
            }
            if (force) set.add(name);
            else set.delete(name);
            return force;
        },
        contains: (name) => set.has(name)
    };
}

function createStyle() {
    const props = new Map();
    return {
        left: '',
        top: '',
        setProperty: (k, v) => props.set(k, String(v)),
        getPropertyValue: (k) => props.get(k) || ''
    };
}

function createMockElement(tag, attrs = {}) {
    const handlers = new Map();
    const attributes = new Map(Object.entries(attrs));
    let html = '';
    let childItems = [];

    const el = {
        tagName: tag.toUpperCase(),
        dataset: { ...(attrs.dataset || {}) },
        value: attrs.value ?? '',
        checked: Boolean(attrs.checked),
        hidden: Boolean(attrs.hidden),
        style: createStyle(),
        classList: createClassList(attrs.classes || []),
        setAttribute: (k, v) => attributes.set(k, String(v)),
        getAttribute: (k) => attributes.get(k) ?? null,
        getBoundingClientRect: () => ({ left: 100, top: 120, bottom: 144, width: 220, height: 24 }),
        addEventListener: (event, fn) => {
            if (!handlers.has(event)) handlers.set(event, []);
            handlers.get(event).push(fn);
        },
        trigger: (event, payload = {}) => {
            (handlers.get(event) || []).forEach((fn) => fn(payload));
        },
        get innerHTML() {
            return html;
        },
        set innerHTML(val) {
            html = String(val);
            childItems = parseRenderedChildren(html);
        },
        querySelector: (selector) => {
            if (selector === '[data-ranking-retry]') {
                return html.includes('data-ranking-retry') ? el._retryBtn || (el._retryBtn = createMockElement('button')) : null;
            }
            return el.querySelectorAll(selector)[0] || null;
        },
        querySelectorAll: (selector) => {
            if (selector === '[data-ranking-item]') {
                return childItems;
            }
            return [];
        }
    };
    return el;
}

function parseRenderedChildren(html) {
    const items = [];
    const anchorRegex = /<a\s+[^>]*data-ranking-item[^>]*>([\s\S]*?)<\/a>/g;
    let match;
    while ((match = anchorRegex.exec(html)) !== null) {
        const fullTag = match[0];
        const hrefMatch = fullTag.match(/href="([^"]+)"/);
        const docIdMatch = fullTag.match(/data-document-id="([^"]+)"/);
        const ratioMatch = fullTag.match(/--bar-ratio:\s*([^;"]+)/);
        const fill = createMockElement('span');
        if (ratioMatch) {
            fill.style.setProperty('--bar-ratio', ratioMatch[1].trim());
        }
        const row = createMockElement('a', {
            href: hrefMatch ? hrefMatch[1] : '',
            dataset: { documentId: docIdMatch ? docIdMatch[1] : '' }
        });
        row.href = hrefMatch ? hrefMatch[1] : '';
        row.innerHTML = match[1];
        row.querySelector = (sel) => (sel === '.ranking-bar-fill' ? fill : null);
        items.push(row);
    }
    return items;
}

function createRankingCard(type, hasMinReviews = false, comparison = false) {
    const periods = ['DAY', 'WEEK', 'MONTH', 'YEAR', 'ALL'].map((p) =>
        createMockElement('button', {
            dataset: { rankingPeriod: p },
            classes: p === 'ALL' ? ['is-active'] : []
        })
    );
    const limitSelect = createMockElement('select', { value: '5' });
    const periodSelect = createMockElement('select', { value: 'GLOBAL' });
    const localDates = createMockElement('div', { hidden: true });
    const localFrom = createMockElement('input');
    const localTo = createMockElement('input');
    const compareSelect = comparison ? createMockElement('select', { value: 'MONTH' }) : null;
    const viewToggle = createMockElement('button');
    const refreshButton = createMockElement('button');
    const minReviewsInput = hasMinReviews ? createMockElement('input', { value: '3' }) : null;
    const body = createMockElement('div');
    const card = createMockElement('article', { dataset: { rankingType: type } });

    card.querySelector = (sel) => {
        if (sel === '[data-ranking-body]') return body;
        if (sel === '[data-ranking-limit]') return limitSelect;
        if (sel === '[data-ranking-period-select]') return periodSelect;
        if (sel === '[data-ranking-local-dates]') return localDates;
        if (sel === '[data-ranking-local-from]') return localFrom;
        if (sel === '[data-ranking-local-to]') return localTo;
        if (sel === '[data-ranking-compare-select]') return compareSelect;
        if (sel === '[data-ranking-view-toggle]') return viewToggle;
        if (sel === '[data-ranking-refresh]') return refreshButton;
        if (sel === '[data-ranking-min-reviews]') return minReviewsInput;
        return null;
    };
    card.querySelectorAll = (sel) => {
        if (sel === '[data-ranking-period]') return periods;
        return [];
    };

    return { card, body, periods, periodSelect, localDates, localFrom, localTo, compareSelect, viewToggle, refreshButton, limitSelect, minReviewsInput };
}

function buildHarness({ comparison = false } = {}) {
    const viewsCard = createRankingCard('VIEWS', false);
    const downloadsCard = createRankingCard('DOWNLOADS', false, comparison);
    const ratingsCard = createRankingCard('RATINGS', true);
    const tooltip = createMockElement('div', { hidden: true });
    const globalPeriodSelect = createMockElement('select', { value: 'ALL' });
    const globalDates = createMockElement('div', { hidden: true });
    const globalFrom = createMockElement('input');
    const globalTo = createMockElement('input');
    const section = createMockElement('section', {
        dataset: {
            apiUrl: '/api/rankings/documents',
            detailBaseUrl: '/repository',
            defaultMinReviews: '3'
        }
    });

    section.querySelector = (sel) => sel === '[data-ranking-tooltip]' ? tooltip
        : sel === '[data-ranking-global-period]' ? globalPeriodSelect
        : sel === '[data-ranking-global-dates]' ? globalDates
        : sel === '[data-ranking-global-from]' ? globalFrom
        : sel === '[data-ranking-global-to]' ? globalTo : null;
    section.querySelectorAll = (sel) =>
        sel === '[data-ranking-card]' ? [viewsCard.card, downloadsCard.card, ratingsCard.card] : [];

    const root = {
        querySelectorAll: (sel) => (sel === '[data-document-rankings]' ? [section] : [])
    };

    return { root, viewsCard, downloadsCard, ratingsCard, tooltip, globalPeriodSelect, globalDates, globalFrom, globalTo };
}

test('all ranked columns run from the highest value at left to the lowest at right', async () => {
    const source = [
        { documentId: 11, title: 'Ít', value: 1, viewCount: 1, downloadCount: 1, averageRating: 3.2, reviewCount: 8 },
        { documentId: 33, title: 'Nhiều', value: 90, viewCount: 90, downloadCount: 90, averageRating: 4.9, reviewCount: 20 },
        { documentId: 22, title: 'Vừa', value: 25, viewCount: 25, downloadCount: 25, averageRating: 4.4, reviewCount: 12 }
    ];
    assert.deepEqual(orderRankingItems('DOWNLOADS', source).map((item) => item.documentId), [33, 22, 11]);
    assert.deepEqual(orderRankingItems('RATINGS', source).map((item) => item.rank), [1, 2, 3]);
    assert.equal(source[0].rank, undefined);
    assert.deepEqual(orderDownloadComparison([
        { documentId: 11, currentCount: 1, previousCount: 5 },
        { documentId: 33, currentCount: 90, previousCount: 2 },
        { documentId: 22, currentCount: 25, previousCount: 1 }
    ]).map((item) => item.documentId), [33, 22, 11]);

    const harness = buildHarness();
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async () => ({ ok: true, json: async () => ({ period: 'ALL', items: source }) });
    try {
        initDocumentRankings(harness.root);
        await new Promise((resolve) => setImmediate(resolve));
        for (const card of [harness.downloadsCard, harness.ratingsCard]) {
            const html = card.body.innerHTML;
            assert.ok(html.indexOf('data-document-id="33"') < html.indexOf('data-document-id="22"'));
            assert.ok(html.indexOf('data-document-id="22"') < html.indexOf('data-document-id="11"'));
        }
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('global and local custom dates filter only their intended charts', async () => {
    const harness = buildHarness();
    const fetchedUrls = [];
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async (url) => {
        fetchedUrls.push(String(url));
        return { ok: true, json: async () => ({ period: 'CUSTOM', items: [] }) };
    };
    try {
        initDocumentRankings(harness.root);
        await new Promise((resolve) => setImmediate(resolve));
        fetchedUrls.length = 0;
        harness.globalFrom.value = '2025-12-31';
        harness.globalTo.value = '2026-01-02';
        harness.globalPeriodSelect.value = 'CUSTOM';
        harness.globalPeriodSelect.trigger('change');
        await new Promise((resolve) => setImmediate(resolve));
        assert.equal(harness.globalDates.hidden, false);
        assert.equal(fetchedUrls.length, 3);
        assert.ok(fetchedUrls.every((url) => url.includes('period=CUSTOM')
            && url.includes('fromDate=2025-12-31') && url.includes('toDate=2026-01-02')));

        fetchedUrls.length = 0;
        harness.viewsCard.localFrom.value = '2026-11-01';
        harness.viewsCard.localTo.value = '2026-11-30';
        harness.viewsCard.periodSelect.value = 'CUSTOM';
        harness.viewsCard.periodSelect.trigger('change');
        await new Promise((resolve) => setImmediate(resolve));
        assert.equal(harness.viewsCard.localDates.hidden, false);
        assert.equal(fetchedUrls.length, 1);
        assert.ok(fetchedUrls[0].includes('type=VIEWS') && fetchedUrls[0].includes('fromDate=2026-11-01'));
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('charts render API response values directly without illustrative overrides', async () => {
    const realData = {
        period: 'ALL', periodLabel: 'Toàn bộ thời gian',
        items: [
            { rank: 1, documentId: 1, title: 'Tài liệu A', value: 420, downloadCount: 420, viewCount: 420, averageRating: 4.9, reviewCount: 25 },
            { rank: 2, documentId: 2, title: 'Tài liệu B', value: 260, downloadCount: 260, viewCount: 260, averageRating: 4.6, reviewCount: 18 },
            { rank: 3, documentId: 3, title: 'Tài liệu C', value: 145, downloadCount: 145, viewCount: 145, averageRating: 4.3, reviewCount: 12 }
        ]
    };

    const harness = buildHarness();
    const originalFetch = globalThis.fetch;
    let requestCount = 0;
    globalThis.fetch = async () => {
        requestCount++;
        return { ok: true, json: async () => realData };
    };
    try {
        const controllers = initDocumentRankings(harness.root);
        await new Promise((resolve) => setImmediate(resolve));
        assert.equal(requestCount, 3);
        assert.equal(controllers[0].state.lastData.items[0].value, 420);
        assert.match(harness.viewsCard.body.innerHTML, /ranking-pie-insights/);
        assert.match(harness.downloadsCard.body.innerHTML, /ranking-column-insights/);
        assert.match(harness.ratingsCard.body.innerHTML, /ranking-rating-columns/);
        assert.match(harness.ratingsCard.body.innerHTML, /Số đánh giá ghi dưới mỗi cột/);
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('small positive download values remain visible without changing their labels', async () => {
    const harness = buildHarness();
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async () => ({ ok: true, json: async () => ({
        period: 'ALL', periodLabel: 'Toàn bộ thời gian', items: [
            { rank: 1, documentId: 1, title: 'Nhiều lượt tải', value: 640, downloadCount: 640, reviewCount: 10 },
            { rank: 2, documentId: 2, title: 'Một lượt tải', value: 1, downloadCount: 1, reviewCount: 10 }
        ]
    }) });
    try {
        initDocumentRankings(harness.root);
        await new Promise((resolve) => setImmediate(resolve));
        const html = harness.downloadsCard.body.innerHTML;
        assert.match(html, /data-positive style="height: 0\.1%;"/);
        assert.match(html, /ranking-col-value">1<\/span>/);
        assert.match(html, /cao tối thiểu 6px/);
        const css = readFileSync(new URL('../../main/resources/static/css/components/ranking-square-bars.css', import.meta.url), 'utf8');
        assert.match(css, /\.ranking-col-bar\[data-positive\]\s*\{ min-height: 6px; \}/);
        assert.match(css, /min-width: max\(100%, var\(--chart-min-width\)\)/);
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('download comparison switches month, quarter, year and uses the real comparison endpoint', async () => {
    const source = { period: 'ALL', periodLabel: 'Toàn bộ thời gian', items: [
        { rank: 1, documentId: 7, title: 'Giáo trình Java', detailUrl: '/repository/7', value: 207 }
    ] };

    const harness = buildHarness({ comparison: true });
    const fetchedUrls = [];
    const originalFetch = globalThis.fetch;
    globalThis.fetch = async (url) => {
        fetchedUrls.push(String(url));
        const strUrl = String(url);
        if (strUrl.includes('download-comparison')) {
            if (strUrl.includes('period=QUARTER')) {
                return { ok: true, json: async () => ({ period: 'QUARTER', previousLabel: 'Quý 3/2026', currentLabel: 'Quý 4/2026', items: [
                    { rank: 1, documentId: 7, title: 'Giáo trình Java', detailUrl: '/repository/7', previousCount: 60, currentCount: 95 }
                ] }) };
            }
            if (strUrl.includes('period=YEAR')) {
                return { ok: true, json: async () => ({ period: 'YEAR', previousLabel: 'Năm 2025', currentLabel: 'Năm 2026', items: [
                    { rank: 1, documentId: 7, title: 'Giáo trình Java', detailUrl: '/repository/7', previousCount: 80, currentCount: 120 }
                ] }) };
            }
            return { ok: true, json: async () => ({ period: 'MONTH', previousLabel: 'Tháng 11/2026', currentLabel: 'Tháng 12/2026', items: [
                { rank: 1, documentId: 7, title: 'Giáo trình Java', detailUrl: '/repository/7', previousCount: 20, currentCount: 45 }
            ] }) };
        }
        return { ok: true, json: async () => source };
    };
    try {
        initDocumentRankings(harness.root);
        await new Promise((resolve) => setImmediate(resolve));
        assert.match(harness.downloadsCard.body.innerHTML, /ranking-compare-chart/);
        assert.match(harness.downloadsCard.body.innerHTML, /Tháng 11\/2026/);
        assert.ok(fetchedUrls.some((url) => url.includes('download-comparison') && url.includes('period=MONTH')));

        harness.downloadsCard.compareSelect.value = 'QUARTER';
        harness.downloadsCard.compareSelect.trigger('change');
        await new Promise((resolve) => setImmediate(resolve));
        assert.ok(fetchedUrls.some((url) => url.includes('download-comparison') && url.includes('period=QUARTER')));
        assert.match(harness.downloadsCard.body.innerHTML, /Quý 3\/2026/);
        assert.match(harness.downloadsCard.body.innerHTML, /95/);

        harness.downloadsCard.compareSelect.value = 'YEAR';
        harness.downloadsCard.compareSelect.trigger('change');
        await new Promise((resolve) => setImmediate(resolve));
        assert.ok(fetchedUrls.some((url) => url.includes('download-comparison') && url.includes('period=YEAR')));
        assert.match(harness.downloadsCard.body.innerHTML, /Năm 2025/);
        assert.match(harness.downloadsCard.body.innerHTML, /120/);

        harness.downloadsCard.viewToggle.trigger('click');
        assert.match(harness.downloadsCard.body.innerHTML, /<table class="ranking-data-table">/);
        assert.match(harness.downloadsCard.body.innerHTML, /Thay đổi/);
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('axis scale and value formatters format views, downloads, and 5-star ratings accurately', () => {
    assert.equal(computeAxisMax('RATINGS', [{ value: 4.9 }]), 5);
    assert.deepEqual(buildAxisTicks('RATINGS', 5), ['0', '1', '2', '3', '4', '5']);
    assert.equal(computeAxisMax('VIEWS', [{ value: 0 }]), 4);
    assert.ok(computeAxisMax('VIEWS', [{ value: 37 }]) >= 37);

    const ratingBarText = formatEndOfBarValue('RATINGS', { averageRating: 4.85, reviewCount: 12 });
    assert.match(ratingBarText, /4[.,]85 \/ 5 · 12 đánh giá/);
    assert.match(formatTooltipMetric('RATINGS', { averageRating: 4.85, reviewCount: 12 }), /12 đánh giá/);
    assert.match(formatTooltipMetric('VIEWS', { viewCount: 1250 }, 40), /40,0%|40\.0%/);

    const slices = buildPieSlices('VIEWS', [
        { rank: 1, value: 60 },
        { rank: 2, value: 40 }
    ]);
    assert.equal(slices.length, 2);
    assert.equal(Math.round(slices[0].sharePercent), 60);
    assert.equal(Math.round(slices[1].sharePercent), 40);
    assert.match(slices[0].pathData, /^M\s/);
    for (const slice of slices) {
        assert.equal((slice.pathData.match(/\bA\s/g) || []).length, 2, 'only the inner and outer ring edges are curved');
        assert.equal((slice.pathData.match(/\bL\s/g) || []).length, 1, 'the slice end is a straight radial edge');
        assert.match(slice.pathData, /\sZ$/, 'the other radial edge closes straight');
    }
    const ratingSlices = buildPieSlices('RATINGS', [
        { rank: 1, averageRating: 4.9, reviewCount: 20 },
        { rank: 2, averageRating: 4.8, reviewCount: 10 }
    ]);
    assert.equal(Math.round(ratingSlices[0].sharePercent), 67);
});

test('three chart types initialize independently, render links/tooltips, and filter changes only call the affected chart API', async () => {
    const { root, viewsCard, downloadsCard, ratingsCard, tooltip, globalPeriodSelect } = buildHarness();
    const fetchedUrls = [];
    const originalFetch = globalThis.fetch;

    globalThis.fetch = async (url) => {
        fetchedUrls.push(String(url));
        const parsed = new URL(url);
        const type = parsed.searchParams.get('type');
        const period = parsed.searchParams.get('period');
        const limit = Number(parsed.searchParams.get('limit'));
        const minReviews = Number(parsed.searchParams.get('minReviews') || '3');

        if (type === 'DOWNLOADS' && period === 'DAY') {
            return {
                ok: true,
                json: async () => ({ type, period, periodLabel: 'Hôm nay', limit, minReviews: 3, items: [] })
            };
        }
        if (type === 'VIEWS' && period === 'WEEK') {
            return {
                ok: false,
                status: 500,
                json: async () => ({ message: 'Lỗi máy chủ giả lập' })
            };
        }

        return {
            ok: true,
            json: async () => ({
                type,
                period,
                periodLabel: 'Toàn bộ thời gian',
                limit,
                minReviews,
                items: [
                    {
                        rank: 1,
                        documentId: 101,
                        title: 'Giáo trình Kiến trúc Phần mềm',
                        categoryName: 'Công nghệ thông tin',
                        authorName: 'PGS.TS. Nguyễn Văn A',
                        detailUrl: '/repository/101',
                        value: type === 'RATINGS' ? 4.9 : 120,
                        viewCount: type === 'VIEWS' ? 120 : null,
                        downloadCount: type === 'DOWNLOADS' ? 120 : null,
                        averageRating: type === 'RATINGS' ? 4.9 : null,
                        reviewCount: type === 'RATINGS' ? 8 : null
                    }
                ]
            })
        };
    };

    try {
        initDocumentRankings(root);
        await new Promise((r) => setImmediate(r));

        // 1. Khởi tạo gọi đúng 3 request độc lập cho VIEWS, DOWNLOADS, RATINGS
        assert.equal(fetchedUrls.length, 3);
        assert.ok(viewsCard.body.innerHTML.includes('href="/repository/101"'));
        assert.ok(viewsCard.body.innerHTML.includes('Giáo trình Kiến trúc Phần mềm'));
        assert.ok(viewsCard.body.innerHTML.includes('1 tài liệu'));
        assert.ok(viewsCard.body.innerHTML.includes('ranking-pie-svg'));
        assert.ok(!viewsCard.body.innerHTML.includes('data-pie-legend'));
        assert.ok(downloadsCard.body.innerHTML.includes('ranking-column-stage'));
        assert.ok(ratingsCard.body.innerHTML.includes('ranking-rating-columns'));
        assert.ok(!ratingsCard.body.innerHTML.includes('ranking-lollipop-stage'));
        assert.ok(ratingsCard.body.innerHTML.includes('8 đánh giá'));
        assert.match(viewsCard.body.innerHTML, /<svg class="ranking-pie-svg"/);

        // A shared time filter updates all three charts; a local override stays independent.
        fetchedUrls.length = 0;
        globalPeriodSelect.value = 'LAST_7_DAYS';
        globalPeriodSelect.trigger('change');
        await new Promise((r) => setImmediate(r));
        assert.equal(fetchedUrls.length, 3);
        assert.ok(fetchedUrls.every((url) => url.includes('period=LAST_7_DAYS')));

        fetchedUrls.length = 0;
        viewsCard.periodSelect.value = 'MONTH';
        viewsCard.periodSelect.trigger('change');
        await new Promise((r) => setImmediate(r));
        assert.equal(fetchedUrls.length, 1);
        assert.match(fetchedUrls[0], /type=VIEWS.*period=MONTH/);

        fetchedUrls.length = 0;
        globalPeriodSelect.value = 'LAST_30_DAYS';
        globalPeriodSelect.trigger('change');
        await new Promise((r) => setImmediate(r));
        assert.equal(fetchedUrls.length, 2);
        assert.ok(fetchedUrls.every((url) => !url.includes('type=VIEWS')));

        // Switching views uses the last API response without fetching again.
        fetchedUrls.length = 0;
        viewsCard.viewToggle.trigger('click');
        assert.match(viewsCard.body.innerHTML, /<table class="ranking-data-table">/);
        assert.equal(fetchedUrls.length, 0);
        viewsCard.viewToggle.trigger('click');
        assert.match(viewsCard.body.innerHTML, /<svg class="ranking-pie-svg"/);

        // Di chuột vào chú giải hiển thị tooltip đầy đủ thông tin
        const firstBar = viewsCard.body.querySelectorAll('[data-ranking-item]')[0];
        firstBar.trigger('pointerenter', { clientX: 200, clientY: 180 });
        assert.equal(tooltip.hidden, false);
        assert.match(tooltip.innerHTML, /Giáo trình Kiến trúc Phần mềm/);
        assert.match(tooltip.innerHTML, /PGS\.TS\. Nguyễn Văn A/);
        assert.match(tooltip.innerHTML, /class="ranking-tooltip-cover document-cover-image" src="\/repository\/101\/cover"/);
        firstBar.trigger('pointerleave');
        assert.equal(tooltip.hidden, true);

        // 3. Đổi bộ lọc trên biểu đồ DOWNLOADS sang Ngày (DAY) -> chỉ gọi thêm 1 API cho DOWNLOADS và hiện trạng thái rỗng
        fetchedUrls.length = 0;
        const downloadsDayBtn = downloadsCard.periods.find((b) => b.dataset.rankingPeriod === 'DAY');
        downloadsDayBtn.trigger('click');
        await new Promise((r) => setImmediate(r));

        assert.equal(fetchedUrls.length, 1);
        assert.match(fetchedUrls[0], /type=DOWNLOADS/);
        assert.match(fetchedUrls[0], /period=DAY/);
        assert.ok(downloadsCard.body.innerHTML.includes('data-ranking-empty'));
        // Hai biểu đồ còn lại giữ nguyên dữ liệu, không bị tải lại
        assert.ok(viewsCard.body.innerHTML.includes('Giáo trình Kiến trúc Phần mềm'));
        assert.ok(ratingsCard.body.innerHTML.includes('Giáo trình Kiến trúc Phần mềm'));

        // 4. Đổi Top 10 và ngưỡng đánh giá tối thiểu = 5 trên biểu đồ RATINGS
        fetchedUrls.length = 0;
        ratingsCard.limitSelect.value = '10';
        ratingsCard.limitSelect.trigger('change');
        await new Promise((r) => setImmediate(r));
        assert.equal(fetchedUrls.length, 1);
        assert.match(fetchedUrls[0], /type=RATINGS.*limit=10/);

        fetchedUrls.length = 0;
        ratingsCard.minReviewsInput.value = '5';
        ratingsCard.minReviewsInput.trigger('change');
        await new Promise((r) => setImmediate(r));
        assert.equal(fetchedUrls.length, 1);
        assert.match(fetchedUrls[0], /minReviews=5/);

        // 5. Trạng thái lỗi hiển thị thông báo rõ ràng kèm nút Thử lại
        const viewsWeekBtn = viewsCard.periods.find((b) => b.dataset.rankingPeriod === 'WEEK');
        viewsWeekBtn.trigger('click');
        await new Promise((r) => setImmediate(r));
        assert.ok(viewsCard.body.innerHTML.includes('data-ranking-error'));
        assert.ok(viewsCard.body.innerHTML.includes('Lỗi máy chủ giả lập'));
        assert.ok(viewsCard.body.innerHTML.includes('data-ranking-retry'));
    } finally {
        globalThis.fetch = originalFetch;
    }
});

test('analytics cards keep compact filters and readable chart styles', () => {
    const css = readFileSync(
        new URL('../../main/resources/static/css/components/analytics-dashboard.css', import.meta.url),
        'utf8'
    );
    assert.match(css, /\.ranking-analytics-shell \.ranking-charts-grid\s*\{\s*grid-template-columns:\s*1fr/);
    assert.match(css, /\.ranking-analytics-shell \.ranking-filter-bar\s*\{[\s\S]*?flex-flow:\s*row wrap/);
    assert.match(css, /\.ranking-analytics-shell \.ranking-card-body\s*\{[\s\S]*?min-height:\s*0/);
    assert.match(css, /\.ranking-analytics-shell \.ranking-horizontal-title\s*\{[\s\S]*?-webkit-line-clamp:\s*3/);
    assert.match(css, /\.ranking-tooltip-preview\s*\{\s*display:\s*grid/);
    assert.match(css, /\.ranking-filter-disclosure:not\(\[open\]\)[\s\S]*?display:\s*none/);
    assert.match(css, /\.ranking-column-stage\s*\{/);
    const squareCss = readFileSync(
        new URL('../../main/resources/static/css/components/ranking-square-bars.css', import.meta.url),
        'utf8'
    );
    assert.match(squareCss, /\.ranking-chart-card\.theme-amber \.ranking-col-bar\s*\{ background: #f59e0b; \}/);
    assert.match(squareCss, /border-radius:\s*0/);
});
