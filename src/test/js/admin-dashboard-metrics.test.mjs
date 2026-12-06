import test from 'node:test';
import assert from 'node:assert/strict';
import { initAdminDashboard } from '../../main/resources/static/js/modules/admin-dashboard.js';

function createElement(initial = {}) {
    const handlers = new Map();
    const attrs = new Map(Object.entries(initial.attrs || {}));
    const classes = new Set(initial.classes || []);
    return {
        dataset: { ...(initial.dataset || {}) },
        textContent: initial.textContent ?? '',
        classList: {
            add: (...names) => names.forEach((n) => classes.add(n)),
            remove: (...names) => names.forEach((n) => classes.delete(n)),
            toggle: (name, force) => {
                if (force === undefined) {
                    if (classes.has(name)) { classes.delete(name); return false; }
                    classes.add(name); return true;
                }
                if (force) classes.add(name);
                else classes.delete(name);
                return force;
            },
            contains: (name) => classes.has(name)
        },
        setAttribute: (k, v) => attrs.set(k, String(v)),
        getAttribute: (k) => attrs.get(k) ?? null,
        addEventListener: (event, fn) => {
            if (!handlers.has(event)) handlers.set(event, []);
            handlers.get(event).push(fn);
        },
        trigger: (event, payload = {}) => {
            (handlers.get(event) || []).forEach((fn) => fn(payload));
        }
    };
}

test('admin dashboard KPI period switcher fetches DAY/WEEK/MONTH/YEAR without baseline clamping and restores ALL', async () => {
    const counters = {
        userCount: createElement({ dataset: { countUp: '1248' }, textContent: '1.248' }),
        documentCount: createElement({ dataset: { countUp: '433' }, textContent: '433' }),
        pendingCount: createElement({ dataset: { countUp: '48' }, textContent: '48' }),
        publishedCount: createElement({ dataset: { countUp: '322' }, textContent: '322' }),
        rejectedCount: createElement({ dataset: { countUp: '24' }, textContent: '24' }),
        totalViews: createElement({ dataset: { countUp: '298010' }, textContent: '298.010' }),
        totalDownloads: createElement({ dataset: { countUp: '99088' }, textContent: '99.088' })
    };
    const noteEl = createElement({ textContent: 'Toàn bộ thời gian' });
    const viewsSubEl = createElement({ textContent: 'Tổng lượt truy cập học liệu' });
    const downloadsSubEl = createElement({ textContent: 'Tổng lượt tải học liệu' });
    const metricsGrid = createElement();

    const tabs = ['ALL', 'DAY', 'WEEK', 'MONTH', 'YEAR'].map((period) =>
        createElement({
            dataset: { metricsPeriod: period },
            classes: period === 'ALL' ? ['dashboard-period-tab', 'is-active'] : ['dashboard-period-tab'],
            attrs: { 'aria-selected': String(period === 'ALL') }
        })
    );
    const tabsRoot = createElement({ dataset: { metricsApiUrl: '/admin/dashboard/metrics' } });
    tabsRoot.querySelectorAll = (sel) => (sel === '[data-metrics-period]' ? tabs : []);

    const selectorMap = {
        '.kpi-users [data-count-up]': counters.userCount,
        '.kpi-documents [data-count-up]': counters.documentCount,
        '.kpi-pending [data-count-up]': counters.pendingCount,
        '.kpi-published [data-count-up]': counters.publishedCount,
        '.kpi-rejected [data-count-up]': counters.rejectedCount,
        '.kpi-views [data-count-up]': counters.totalViews,
        '.kpi-downloads [data-count-up]': counters.totalDownloads,
        '.dashboard-period-tabs[data-metrics-api-url]': tabsRoot,
        '[data-dashboard-metrics]': metricsGrid,
        '[data-metrics-period-note]': noteEl,
        '[data-kpi-views-sub]': viewsSubEl,
        '[data-kpi-downloads-sub]': downloadsSubEl,
        '[data-audit-chart]': null,
        '[data-dashboard-echarts]': null
    };

    const dashboard = createElement({ dataset: { metricsPeriod: 'ALL' } });
    dashboard.querySelector = (sel) => selectorMap[sel] ?? null;
    dashboard.querySelectorAll = (sel) => {
        if (sel === '[data-count-up]') return Object.values(counters);
        return [];
    };

    const mockDoc = {
        querySelector: (sel) => (sel === '[data-admin-dashboard]' ? dashboard : null)
    };

    const originalFetch = globalThis.fetch;
    const requestedUrls = [];
    globalThis.fetch = async (url) => {
        const str = String(url);
        requestedUrls.push(str);
        const period = new URL(str).searchParams.get('period');
        if (period === 'DAY') {
            return {
                ok: true,
                json: async () => ({
                    period: 'DAY',
                    periodLabel: 'Hôm nay',
                    rangeDescription: 'Hôm nay (05/12/2026)',
                    viewsSubtitle: 'Lượt truy cập hôm nay',
                    downloadsSubtitle: 'Lượt tải hôm nay',
                    userCount: 18,
                    documentCount: 4,
                    pendingCount: 2,
                    publishedCount: 1,
                    rejectedCount: 1,
                    totalViews: 520,
                    totalDownloads: 130
                })
            };
        }
        return {
            ok: true,
            json: async () => ({
                period: 'ALL',
                periodLabel: 'Toàn bộ thời gian',
                rangeDescription: 'Toàn bộ thời gian',
                viewsSubtitle: 'Tổng lượt truy cập học liệu',
                downloadsSubtitle: 'Tổng lượt tải học liệu',
                userCount: 120,
                documentCount: 433,
                pendingCount: 48,
                publishedCount: 322,
                rejectedCount: 24,
                totalViews: 298010,
                totalDownloads: 99088
            })
        };
    };

    try {
        initAdminDashboard(mockDoc);

        // Chuyển sang Ngày -> hiển thị đúng số liệu thật (không bị kẹp >= 1248 hay >= 92056)
        tabs[1].trigger('click');
        await new Promise((r) => setImmediate(r));

        assert.equal(requestedUrls.length, 1);
        assert.match(requestedUrls[0], /\/admin\/dashboard\/metrics\?period=DAY$/);
        assert.equal(counters.userCount.dataset.countUp, '18');
        assert.equal(counters.documentCount.dataset.countUp, '4');
        assert.equal(counters.totalViews.dataset.countUp, '520');
        assert.equal(counters.totalDownloads.dataset.countUp, '130');
        assert.equal(noteEl.textContent, 'Hôm nay (05/12/2026)');
        assert.equal(viewsSubEl.textContent, 'Lượt truy cập hôm nay');
        assert.equal(downloadsSubEl.textContent, 'Lượt tải hôm nay');
        assert.equal(tabs[1].classList.contains('is-active'), true);
        assert.equal(tabs[0].classList.contains('is-active'), false);

        // Quay lại Tất cả
        tabs[0].trigger('click');
        await new Promise((r) => setImmediate(r));
        assert.equal(counters.userCount.dataset.countUp, '1248');
        assert.equal(counters.publishedCount.dataset.countUp, '322');
        assert.equal(noteEl.textContent, 'Toàn bộ thời gian');
        assert.equal(viewsSubEl.textContent, 'Tổng lượt truy cập học liệu');
    } finally {
        globalThis.fetch = originalFetch;
    }
});
