/**
 * User Dashboard interactive analytics & live refresh (ECharts 6.1.0).
 * - Fetches /user/dashboard/metrics?period=ALL|DAY|WEEK|MONTH|YEAR
 * - Renders 7-day personal learning trend (line chart) & top categories (donut chart)
 * - Auto-refreshes via SSE `realtime:changed` and 10-second polling while tab is visible
 */

import {attachChartViewer, formatChartNumber} from './chart-viewer.js';

const POLL_INTERVAL_MS = 10000;
const SSE_DEBOUNCE_MS = 700;
const DONUT_COLORS = ['#2563eb', '#0d9488', '#7c3aed', '#d97706', '#e11d48', '#0284c7'];

const numberFormat = new Intl.NumberFormat('vi-VN');

function formatCompact(value) {
    const n = Number(value) || 0;
    if (n >= 1000000) return `${(n / 1000000).toFixed(1).replace(/\.0$/, '')}M`;
    if (n >= 1000) return `${(n / 1000).toFixed(1).replace(/\.0$/, '')}k`;
    return String(n);
}

function formatRating(avg, count) {
    if (!count || count <= 0) return '0,00 ★';
    return `${Number(avg || 0).toFixed(2).replace('.', ',')} ★`;
}

function formatClock(date) {
    return date.toLocaleTimeString('vi-VN', {
        hour: '2-digit',
        minute: '2-digit',
        second: '2-digit',
        hour12: false
    });
}

function loadEcharts() {
    if (window.echarts) return Promise.resolve(window.echarts);
    return new Promise((resolve) => {
        const existing = document.querySelector('script[data-echarts-bundle]');
        if (existing) {
            existing.addEventListener('load', () => resolve(window.echarts || null), { once: true });
            existing.addEventListener('error', () => resolve(null), { once: true });
            return;
        }
        const script = document.createElement('script');
        script.src = '/js/vendor/echarts-6.1.0.min.js';
        script.dataset.echartsBundle = 'true';
        script.onload = () => resolve(window.echarts || null);
        script.onerror = () => resolve(null);
        document.head.appendChild(script);
    });
}

export function initUserDashboard() {
    const root = document.querySelector('[data-user-dashboard]');
    if (!root) return;

    const tabs = Array.from(root.querySelectorAll('[data-user-metrics-period]'));
    const grid = root.querySelector('[data-user-metrics-grid]');
    const rangeLabel = root.querySelector('[data-user-metrics-range]');
    const liveStatus = root.querySelector('[data-user-dash-live-status]');
    const trendCanvas = root.querySelector('[data-user-chart-trend]');
    const categoryCanvas = root.querySelector('[data-user-chart-categories]');

    let currentPeriod = root.getAttribute('data-metrics-period') || 'ALL';
    let trendChart = null;
    let categoryChart = null;
    let inFlight = null;
    let pollTimer = null;
    let sseTimer = null;
    let disposed = false;

    const setText = (selector, text) => {
        const el = root.querySelector(selector);
        if (el) el.textContent = text;
    };

    const setActiveTab = (period) => {
        tabs.forEach((btn) => {
            const active = btn.getAttribute('data-user-metrics-period') === period;
            btn.classList.toggle('is-active', active);
            btn.setAttribute('aria-selected', active ? 'true' : 'false');
        });
    };

    const renderCharts = (metrics) => {
        if (!window.echarts) return;

        if (trendCanvas) {
            if (!trendChart) {
                trendChart = window.echarts.init(trendCanvas);
            }
            const points = Array.isArray(metrics.activityTrend) ? metrics.activityTrend : [];
            const labels = points.map((p) => p.label);
            const views = points.map((p) => Number(p.views) || 0);
            const downloads = points.map((p) => Number(p.downloads) || 0);
            const maxVal = Math.max(4, ...views, ...downloads);

            trendChart.setOption({
                animationDuration: 350,
                tooltip: {
                    trigger: 'axis',
                    backgroundColor: '#0f172a',
                    borderWidth: 0,
                    textStyle: { color: '#f8fafc', fontSize: 12 }
                },
                legend: {
                    bottom: 0,
                    icon: 'circle',
                    itemWidth: 9,
                    itemHeight: 9,
                    textStyle: { color: '#475569', fontSize: 12 }
                },
                grid: { top: 28, right: 20, bottom: 36, left: 40 },
                xAxis: {
                    type: 'category',
                    boundaryGap: false,
                    data: labels,
                    axisLine: { lineStyle: { color: '#e2e8f0' } },
                    axisLabel: { color: '#475569', fontSize: 12 }
                },
                yAxis: {
                    type: 'value',
                    min: 0,
                    minInterval: 1,
                    max: Math.ceil(maxVal * 1.15),
                    splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } },
                    axisLabel: { color: '#64748b', fontSize: 11, formatter: formatCompact }
                },
                series: [
                    {
                        name: 'Lượt xem',
                        type: 'line',
                        smooth: true,
                        showSymbol: true,
                        symbol: 'circle',
                        symbolSize: 7,
                        data: views,
                        lineStyle: { width: 2.5, color: '#2563eb' },
                        itemStyle: { color: '#2563eb', borderColor: '#ffffff', borderWidth: 2 },
                        areaStyle: {
                            color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                { offset: 0, color: 'rgba(37, 99, 235, 0.22)' },
                                { offset: 1, color: 'rgba(37, 99, 235, 0.01)' }
                            ])
                        },
                        label: {
                            show: true,
                            position: 'top',
                            distance: 6,
                            color: '#1d4ed8',
                            fontSize: 11,
                            fontWeight: 600,
                            formatter: ({ value }) => (value > 0 ? formatCompact(value) : '')
                        }
                    },
                    {
                        name: 'Lượt tải',
                        type: 'line',
                        smooth: true,
                        showSymbol: true,
                        symbol: 'circle',
                        symbolSize: 7,
                        data: downloads,
                        lineStyle: { width: 2.5, color: '#0d9488' },
                        itemStyle: { color: '#0d9488', borderColor: '#ffffff', borderWidth: 2 },
                        areaStyle: {
                            color: new window.echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                { offset: 0, color: 'rgba(13, 148, 136, 0.18)' },
                                { offset: 1, color: 'rgba(13, 148, 136, 0.01)' }
                            ])
                        },
                        label: {
                            show: true,
                            position: 'bottom',
                            distance: 6,
                            color: '#0f766e',
                            fontSize: 11,
                            fontWeight: 600,
                            formatter: ({ value }) => (value > 0 ? formatCompact(value) : '')
                        }
                    }
                ]
            }, true);
            trendCanvas._chartViewerRefreshStats?.();
            attachChartViewer({
                chart: trendChart,
                host: trendCanvas,
                title: 'Xu hướng học tập',
                getRows: () => {
                    const option = trendChart.getOption();
                    const labels = option.xAxis?.[0]?.data || [];
                    const views = option.series?.find((item) => item.name === 'Lượt xem')?.data || [];
                    const downloads = option.series?.find((item) => item.name === 'Lượt tải')?.data || [];
                    return labels.map((label, index) => ({ 'Thời gian': label, 'Lượt xem': views[index] ?? 0, 'Lượt tải': downloads[index] ?? 0 }));
                },
                getStats: () => {
                    const option = trendChart.getOption();
                    const views = option.series?.find((item) => item.name === 'Lượt xem')?.data || [];
                    const downloads = option.series?.find((item) => item.name === 'Lượt tải')?.data || [];
                    return [
                        { label: 'Tổng lượt xem', formatted: formatChartNumber(views.reduce((sum, value) => sum + Number(value || 0), 0)) },
                        { label: 'Tổng lượt tải', formatted: formatChartNumber(downloads.reduce((sum, value) => sum + Number(value || 0), 0)) }
                    ];
                }
            });
        }

        if (categoryCanvas) {
            if (!categoryChart) {
                categoryChart = window.echarts.init(categoryCanvas);
            }
            const categories = Array.isArray(metrics.topCategories) ? metrics.topCategories : [];
            const hasData = categories.length > 0;
            const pieData = hasData
                ? categories.map((item, idx) => ({
                    name: item.name,
                    value: Number(item.count) || 0,
                    itemStyle: { color: DONUT_COLORS[idx % DONUT_COLORS.length] }
                }))
                : [{ name: 'Chưa có dữ liệu', value: 1, itemStyle: { color: '#e2e8f0' } }];

            categoryChart.setOption({
                animationDuration: 350,
                tooltip: {
                    trigger: 'item',
                    backgroundColor: '#0f172a',
                    borderWidth: 0,
                    textStyle: { color: '#f8fafc', fontSize: 12 },
                    formatter: (params) => (hasData
                        ? `${params.name}: <b>${numberFormat.format(params.value)}</b> (${params.percent}%)`
                        : 'Chưa có lịch sử tương tác học liệu')
                },
                legend: {
                    bottom: 0,
                    icon: 'circle',
                    itemWidth: 9,
                    itemHeight: 9,
                    textStyle: { color: '#475569', fontSize: 12 }
                },
                series: [
                    {
                        name: 'Chủ đề',
                        type: 'pie',
                        radius: ['46%', '72%'],
                        center: ['50%', '44%'],
                        avoidLabelOverlap: true,
                        itemStyle: { borderRadius: 6, borderColor: '#ffffff', borderWidth: 2 },
                        label: { show: false },
                        emphasis: {
                            label: { show: true, fontSize: 13, fontWeight: 700, color: '#0f172a' }
                        },
                        data: pieData
                    }
                ]
            }, true);
            categoryCanvas._chartViewerRefreshStats?.();
            attachChartViewer({
                chart: categoryChart,
                host: categoryCanvas,
                title: 'Chủ đề bạn quan tâm',
                getRows: () => (categoryChart.getOption().series?.[0]?.data || []).map((item) => ({ 'Chủ đề': item.name, 'Số lượt': item.value })),
                getStats: () => [{ label: 'Tổng lượt tương tác', formatted: formatChartNumber((categoryChart.getOption().series?.[0]?.data || []).reduce((sum, item) => sum + Number(item.value || 0), 0)) }]
            });
        }
    };

    const applyMetrics = (metrics) => {
        if (!metrics) return;
        currentPeriod = metrics.period || currentPeriod;
        root.setAttribute('data-metrics-period', currentPeriod);
        setActiveTab(currentPeriod);

        if (rangeLabel && metrics.rangeDescription) {
            rangeLabel.textContent = metrics.rangeDescription;
        }
        setText('[data-user-kpi-views]', numberFormat.format(Number(metrics.viewsCount) || 0));
        setText('[data-user-kpi-views-sub]', metrics.viewsSubtitle || 'Lượt xem tài liệu');
        setText('[data-user-kpi-downloads]', numberFormat.format(Number(metrics.downloadsCount) || 0));
        setText('[data-user-kpi-downloads-sub]', metrics.downloadsSubtitle || 'Lượt tải tài liệu');
        setText('[data-user-kpi-bookmarks]', numberFormat.format(Number(metrics.bookmarksCount) || 0));
        setText('[data-user-kpi-collections]', numberFormat.format(Number(metrics.collectionsCount) || 0));
        setText('[data-user-kpi-rating]', formatRating(metrics.averageRatingGiven, metrics.reviewsCount));
        setText('[data-user-kpi-reviews-sub]', metrics.reviewsSubtitle || 'Chưa gửi đánh giá nào');
        setText('[data-user-kpi-weekly]', numberFormat.format(Number(metrics.weeklyInteractions) || 0));

        if (liveStatus) {
            liveStatus.textContent = `Cập nhật lúc ${formatClock(new Date())}`;
        }
        renderCharts(metrics);
    };

    const refresh = async (period = currentPeriod, { silent = false } = {}) => {
        if (disposed) return;
        if (inFlight) return inFlight;

        if (!silent && grid) {
            grid.classList.add('is-loading');
            grid.setAttribute('aria-busy', 'true');
        }

        const url = `/user/dashboard/metrics?period=${encodeURIComponent(period)}`;
        inFlight = fetch(url, {
            headers: { Accept: 'application/json' },
            credentials: 'same-origin'
        })
            .then((res) => (res.ok ? res.json() : null))
            .then((data) => {
                if (!disposed && data) {
                    applyMetrics(data);
                }
            })
            .catch(() => {
                // Keep current displayed metrics on transient network errors
            })
            .finally(() => {
                inFlight = null;
                if (grid) {
                    grid.classList.remove('is-loading');
                    grid.setAttribute('aria-busy', 'false');
                }
            });

        return inFlight;
    };

    tabs.forEach((btn) => {
        btn.addEventListener('click', () => {
            const nextPeriod = btn.getAttribute('data-user-metrics-period');
            if (!nextPeriod || nextPeriod === currentPeriod) return;
            currentPeriod = nextPeriod;
            setActiveTab(currentPeriod);
            void refresh(currentPeriod, { silent: false });
        });
    });

    const onRealtimeChanged = () => {
        if (disposed || document.visibilityState !== 'visible') return;
        if (sseTimer) clearTimeout(sseTimer);
        sseTimer = setTimeout(() => {
            sseTimer = null;
            void refresh(currentPeriod, { silent: true });
        }, SSE_DEBOUNCE_MS);
    };

    const onVisibilityChange = () => {
        if (!disposed && document.visibilityState === 'visible') {
            void refresh(currentPeriod, { silent: true });
        }
    };

    const onResize = () => {
        trendChart?.resize();
        categoryChart?.resize();
    };

    const cleanup = () => {
        disposed = true;
        if (pollTimer) clearInterval(pollTimer);
        if (sseTimer) clearTimeout(sseTimer);
        document.removeEventListener('realtime:changed', onRealtimeChanged);
        document.removeEventListener('visibilitychange', onVisibilityChange);
        window.removeEventListener('resize', onResize);
        trendChart?.dispose();
        categoryChart?.dispose();
        trendChart = null;
        categoryChart = null;
    };

    document.addEventListener('realtime:changed', onRealtimeChanged);
    document.addEventListener('visibilitychange', onVisibilityChange);
    window.addEventListener('resize', onResize);
    window.addEventListener('pagehide', cleanup, { once: true });

    pollTimer = setInterval(() => {
        if (!disposed && document.visibilityState === 'visible') {
            void refresh(currentPeriod, { silent: true });
        }
    }, POLL_INTERVAL_MS);

    void loadEcharts().then(() => refresh(currentPeriod, { silent: true }));
}
