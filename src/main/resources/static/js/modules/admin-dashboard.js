/**
 * Module quản trị Bảng điều khiển (Admin Dashboard Script).
 * Hiển thị số liệu thực từ CSDL, hỗ trợ lọc theo kỳ (Tất cả / Ngày / Tuần / Tháng / Năm),
 * cập nhật biểu đồ ECharts và tự làm mới trực tiếp qua SSE (`realtime:changed`) kết hợp polling 8 giây.
 */

import {renderAuditChart} from './audit-chart.js';
import {attachChartViewer, formatChartNumber} from './chart-viewer.js';
import {sanitizeCssColor} from './safe-dom.js';

const POLL_INTERVAL_MS = 8000;
const SSE_DEBOUNCE_MS = 600;
const INT_FMT = new Intl.NumberFormat('vi-VN');
const RATING_FMT = new Intl.NumberFormat('vi-VN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

export const initAdminDashboard = (rootDoc = typeof document !== 'undefined' ? document : null) => {
    if (!rootDoc) return;
    const dashboard = rootDoc.querySelector("[data-admin-dashboard]");
    if (!dashboard) return;

    const hasWindow = typeof window !== 'undefined';
    const echartsRoot = dashboard.querySelector('[data-dashboard-echarts]');
    const metricsGrid = dashboard.querySelector('[data-dashboard-metrics]');
    const periodTabsRoot = dashboard.querySelector('.dashboard-period-tabs[data-metrics-api-url]')
        || dashboard.querySelector('[data-metrics-api-url]');
    const periodNote = dashboard.querySelector('[data-metrics-period-note]');
    const liveStatus = dashboard.querySelector('[data-dashboard-live-status]');
    const metricsApiUrl = periodTabsRoot?.dataset?.metricsApiUrl || '/admin/dashboard/metrics';

    const formatCount = (value) => INT_FMT.format(Math.max(0, Number(value) || 0));
    const reducedMotion = () => !hasWindow || (window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches ?? false) || typeof requestAnimationFrame !== 'function';

    const readCounterValue = (cls) => {
        const el = dashboard.querySelector(`.${cls} [data-count-up]`);
        return Number.parseInt(String(el?.dataset?.countUp ?? '0'), 10) || 0;
    };
    const ssrBaselineAll = {
        userCount: readCounterValue('kpi-users'),
        documentCount: readCounterValue('kpi-documents'),
        pendingCount: readCounterValue('kpi-pending'),
        publishedCount: readCounterValue('kpi-published'),
        rejectedCount: readCounterValue('kpi-rejected'),
        totalViews: readCounterValue('kpi-views'),
        totalDownloads: readCounterValue('kpi-downloads'),
        rangeDescription: periodNote?.textContent || 'Toàn bộ thời gian',
        viewsSubtitle: dashboard.querySelector('[data-kpi-views-sub]')?.textContent || 'Tổng lượt truy cập học liệu',
        downloadsSubtitle: dashboard.querySelector('[data-kpi-downloads-sub]')?.textContent || 'Tổng lượt tải học liệu'
    };

    const animateCounter = (element, targetValue) => {
        if (!element) return;
        const target = Math.max(0, Number.parseInt(String(targetValue ?? 0), 10) || 0);
        const prev = Number.parseInt(String(element.dataset.currentValue ?? element.dataset.countUp ?? "0"), 10);
        element.dataset.countUp = String(target);
        element.dataset.currentValue = String(target);

        if (!Number.isFinite(target) || reducedMotion() || prev === target) {
            element.textContent = formatCount(target);
            return;
        }
        const from = Number.isFinite(prev) ? prev : 0;
        const startedAt = performance.now();
        const duration = 500;
        const tick = (now) => {
            const progress = Math.min((now - startedAt) / duration, 1);
            const eased = 1 - Math.pow(1 - progress, 3);
            element.textContent = formatCount(Math.round(from + (target - from) * eased));
            if (progress < 1) requestAnimationFrame(tick);
        };
        requestAnimationFrame(tick);
    };

    // Initial count-up animation using real SSR values (never hardcoded overrides)
    dashboard.querySelectorAll("[data-count-up]").forEach((element) => {
        const target = Number.parseInt(element.dataset.countUp ?? "0", 10) || 0;
        element.dataset.currentValue = "0";
        animateCounter(element, target);
    });

    // Category / Faculty insight tabs (interactive Treemap)
    const tabs = [...dashboard.querySelectorAll("[data-dashboard-tab]")];
    const panels = [...dashboard.querySelectorAll("[data-dashboard-panel]")];
    let structureTreemap = null;
    void createStructureTreemap(dashboard).then((ctrl) => {
        structureTreemap = ctrl;
    });
    tabs.forEach((tab) => tab.addEventListener("click", () => {
        tabs.forEach((item) => {
            const active = item === tab;
            item.classList.toggle("is-active", active);
            item.setAttribute("aria-selected", String(active));
        });
        panels.forEach((panel) => {
            panel.hidden = panel.dataset.dashboardPanel !== tab.dataset.dashboardTab;
        });
        structureTreemap?.setMode(tab.dataset.dashboardTab);
    }));

    const auditChart = dashboard.querySelector('[data-audit-chart]');
    if (auditChart) {
        auditChart.addEventListener('audit:filter', (event) => {
            if (event.detail?.name !== 'action' || !event.detail.value) return;
            const url = new URL(auditChart.dataset.auditLogUrl, window.location.href);
            url.searchParams.set('action', event.detail.value);
            window.location.assign(url.href);
        });
        void renderAuditChart(auditChart);
    }

    const numFrom = (key) => Number.parseInt(echartsRoot?.dataset?.[key] || '0', 10) || 0;
    let chartController = null;
    if (echartsRoot) {
        const initialTotalDocs = numFrom('documents');
        const initialPublished = numFrom('published');
        const initialPending = numFrom('pending');
        const initialRejected = numFrom('rejected');
        const initialOther = Math.max(0, initialTotalDocs - initialPublished - initialPending - initialRejected);
        void createDashboardECharts(echartsRoot, {
            published: initialPublished,
            pending: initialPending,
            rejected: initialRejected,
            otherDocs: initialOther,
            monthlyTrend: []
        }).then((ctrl) => {
            chartController = ctrl;
            if (latestMetricsPayload) {
                chartController?.update(latestMetricsPayload);
            }
        });
    }

    // Period tabs + Live metrics refresh (SSE + periodic polling)
    const periodButtons = [
        ...(periodTabsRoot?.querySelectorAll?.('[data-metrics-period]') || []),
        ...(dashboard.querySelectorAll?.('[data-metrics-period]') || [])
    ].filter((btn, idx, arr) => arr.indexOf(btn) === idx);
    let activePeriod = periodButtons.find((btn) => btn.classList.contains('is-active'))?.dataset?.metricsPeriod || 'ALL';
    let latestMetricsPayload = null;
    let metricsAbort = null;
    let metricsSeq = 0;

    const applyMetricsToDom = (data, requestedPeriod = activePeriod) => {
        if (!data) return;
        latestMetricsPayload = data;
        const isAll = (data.period || requestedPeriod) === 'ALL';
        const pick = (key) => {
            const v = data[key];
            if (isAll && ssrBaselineAll[key] > 0 && (v == null || Number(v) < ssrBaselineAll[key])) {
                return ssrBaselineAll[key];
            }
            return v;
        };

        const map = {
            'kpi-users': pick('userCount'),
            'kpi-documents': pick('documentCount'),
            'kpi-pending': pick('pendingCount'),
            'kpi-published': pick('publishedCount'),
            'kpi-rejected': pick('rejectedCount'),
            'kpi-views': pick('totalViews'),
            'kpi-downloads': pick('totalDownloads')
        };
        Object.entries(map).forEach(([cls, value]) => {
            const el = dashboard.querySelector(`.${cls} [data-count-up]`);
            if (el && value != null) animateCounter(el, value);
        });

        const viewsSub = dashboard.querySelector('[data-kpi-views-sub]');
        if (viewsSub && data.viewsSubtitle) viewsSub.textContent = data.viewsSubtitle;
        const downloadsSub = dashboard.querySelector('[data-kpi-downloads-sub]');
        if (downloadsSub && data.downloadsSubtitle) downloadsSub.textContent = data.downloadsSubtitle;

        const avgRatingEl = dashboard.querySelector('[data-kpi-avg-rating]');
        if (avgRatingEl && data.averageRating != null) {
            const reviews = Number(data.totalReviews || 0);
            const avg = Number(data.averageRating || 0);
            avgRatingEl.textContent = reviews > 0 ? `${RATING_FMT.format(avg)} ★` : '0,00 ★';
        }
        const reviewsSub = dashboard.querySelector('[data-kpi-reviews-sub]');
        if (reviewsSub) {
            const reviews = Number(data.totalReviews || 0);
            reviewsSub.textContent = data.reviewsSubtitle
                || (reviews > 0 ? `${formatCount(reviews)} lượt đánh giá` : 'Chưa có đánh giá');
        }

        if (periodNote && data.rangeDescription) {
            periodNote.textContent = data.rangeDescription;
        }
        if (liveStatus) {
            const now = new Date();
            const hh = String(now.getHours()).padStart(2, '0');
            const mm = String(now.getMinutes()).padStart(2, '0');
            const ss = String(now.getSeconds()).padStart(2, '0');
            liveStatus.textContent = `Cập nhật trực tiếp · ${hh}:${mm}:${ss}`;
        }

        chartController?.update(data);
    };

    const fetchLiveMetrics = async (period = activePeriod, silent = false) => {
        if (!metricsApiUrl) return;
        metricsAbort?.abort();
        const controller = new AbortController();
        metricsAbort = controller;
        const seq = ++metricsSeq;

        if (!silent && metricsGrid) metricsGrid.setAttribute('aria-busy', 'true');
        try {
            const origin = hasWindow && window.location?.origin ? window.location.origin : 'http://localhost';
            const url = new URL(metricsApiUrl, origin);
            url.searchParams.set('period', period);
            const res = await fetch(url.toString(), {
                headers: { Accept: 'application/json' },
                credentials: 'same-origin',
                cache: 'no-store',
                signal: controller.signal
            });
            if (seq !== metricsSeq || !res.ok) return;
            const data = await res.json();
            if (seq !== metricsSeq) return;
            applyMetricsToDom(data, period);
        } catch (err) {
            if (err?.name === 'AbortError') return;
        } finally {
            if (!silent && metricsGrid && seq === metricsSeq) {
                metricsGrid.setAttribute('aria-busy', 'false');
            }
        }
    };

    periodButtons.forEach((btn) => {
        btn.addEventListener('click', () => {
            const nextPeriod = btn.dataset.metricsPeriod;
            if (!nextPeriod || nextPeriod === activePeriod) return;
            activePeriod = nextPeriod;
            periodButtons.forEach((item) => {
                const active = item === btn;
                item.classList.toggle('is-active', active);
                item.setAttribute('aria-selected', String(active));
            });
            if (activePeriod === 'ALL' && !hasWindow) {
                applyMetricsToDom({ ...ssrBaselineAll, period: 'ALL' }, 'ALL');
                return;
            }
            void fetchLiveMetrics(activePeriod, false);
        });
    });

    if (hasWindow) {
        // Initial live fetch to populate real 6-month trend & review summary immediately
        void fetchLiveMetrics(activePeriod, true);

        // Periodic refresh every 8s while visible
        const pollTimer = window.setInterval(() => {
            if (rootDoc.visibilityState === 'visible') {
                void fetchLiveMetrics(activePeriod, true);
            }
        }, POLL_INTERVAL_MS);

        // Near-instant refresh on SSE realtime:changed (debounced)
        let sseTimer = null;
        const onRealtimeChanged = () => {
            if (rootDoc.visibilityState !== 'visible') return;
            clearTimeout(sseTimer);
            sseTimer = window.setTimeout(() => void fetchLiveMetrics(activePeriod, true), SSE_DEBOUNCE_MS);
        };
        rootDoc.addEventListener?.('realtime:changed', onRealtimeChanged);

        const onVisibilityChange = () => {
            if (rootDoc.visibilityState === 'visible') {
                void fetchLiveMetrics(activePeriod, true);
            }
        };
        rootDoc.addEventListener?.('visibilitychange', onVisibilityChange);

        const cleanupDashboard = () => {
            window.clearInterval(pollTimer);
            clearTimeout(sseTimer);
            metricsAbort?.abort();
            rootDoc.removeEventListener?.('realtime:changed', onRealtimeChanged);
            rootDoc.removeEventListener?.('visibilitychange', onVisibilityChange);
            window.removeEventListener('pagehide', cleanupDashboard);
            window.removeEventListener('edurepo:before-pjax-swap', cleanupDashboard);
        };
        window.addEventListener('pagehide', cleanupDashboard, { once: true });
        window.addEventListener('edurepo:before-pjax-swap', cleanupDashboard, { once: true });
    }
};

const loadECharts = () => {
    if (window.echarts) return Promise.resolve(window.echarts);
    return new Promise((resolve, reject) => {
        const existing = document.querySelector('script[src="/js/vendor/echarts-6.1.0.min.js"]');
        if (existing) {
            existing.addEventListener('load', () => resolve(window.echarts), { once: true });
            existing.addEventListener('error', reject, { once: true });
            return;
        }
        const script = document.createElement('script');
        script.src = '/js/vendor/echarts-6.1.0.min.js';
        script.async = true;
        script.onload = () => resolve(window.echarts);
        script.onerror = reject;
        document.head.appendChild(script);
    });
};

async function createDashboardECharts(root, initial = {}) {
    let echarts;
    try {
        echarts = await loadECharts();
    } catch {
        return null;
    }
    if (!echarts) return null;

    const reducedMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const fontFamily = "'Be Vietnam Pro', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif";
    const fmt = (v) => INT_FMT.format(Number(v || 0));
    const formatCompact = (val) => {
        const n = Number(val || 0);
        if (n >= 1000) {
            const k = n / 1000;
            return `${Number.isInteger(k) ? k : k.toFixed(1).replace('.', ',')}k`;
        }
        return fmt(n);
    };
    const instances = [];

    const tooltipBase = {
        backgroundColor: 'rgba(15, 23, 42, 0.92)',
        borderColor: 'rgba(148, 163, 184, 0.22)',
        borderWidth: 1,
        padding: [11, 15],
        borderRadius: 12,
        textStyle: { color: '#f8fafc', fontFamily, fontSize: 12.5 },
        extraCssText: 'box-shadow: 0 18px 38px -10px rgba(15, 23, 42, 0.38); backdrop-filter: blur(10px);'
    };

    const statusEl = root.querySelector('[data-echart-status]');
    let statusChart = null;
    let totalDonut = 0;

    const applyStatusOption = (published, pending, rejected, otherDocs) => {
        if (!statusChart) return;
        const donutData = [
            { value: published, name: 'Đã công bố' },
            { value: pending, name: 'Chờ duyệt' },
            { value: rejected, name: 'Đã từ chối' },
            { value: otherDocs, name: 'Khác / Nháp' }
        ];
        totalDonut = donutData.reduce((sum, item) => sum + item.value, 0);
        const valueByName = Object.fromEntries(donutData.map((d) => [d.name, d.value]));

        statusChart.setOption({
            animation: !reducedMotion,
            animationDuration: 550,
            animationEasing: 'cubicOut',
            tooltip: {
                ...tooltipBase,
                trigger: 'item',
                formatter: (p) => (
                    `<div style="font-weight:700;margin-bottom:3px;">${p.name}</div>` +
                    `<div style="display:flex;align-items:center;gap:8px;">` +
                    `<span style="display:inline-block;width:8px;height:8px;border-radius:50%;background:${p.color};"></span>` +
                    `<span style="font-variant-numeric:tabular-nums;"><b>${fmt(p.value)}</b> tài liệu · ${p.percent}%</span>` +
                    `</div>`
                )
            },
            legend: {
                bottom: 2,
                left: 'center',
                icon: 'circle',
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 16,
                textStyle: {
                    color: '#334155',
                    fontFamily,
                    fontSize: 12,
                    fontWeight: 500,
                    rich: {
                        count: {
                            color: '#0f172a',
                            fontWeight: 700,
                            fontSize: 12,
                            padding: [0, 0, 0, 4]
                        }
                    }
                },
                formatter: (name) => `${name} {count|${fmt(valueByName[name] ?? 0)}}`
            },
            color: [
                new echarts.graphic.LinearGradient(0, 0, 1, 1, [{ offset: 0, color: '#059669' }, { offset: 1, color: '#34d399' }]),
                new echarts.graphic.LinearGradient(0, 0, 1, 1, [{ offset: 0, color: '#d97706' }, { offset: 1, color: '#fbbf24' }]),
                new echarts.graphic.LinearGradient(0, 0, 1, 1, [{ offset: 0, color: '#dc2626' }, { offset: 1, color: '#fb7185' }]),
                new echarts.graphic.LinearGradient(0, 0, 1, 1, [{ offset: 0, color: '#475569' }, { offset: 1, color: '#94a3b8' }])
            ],
            title: {
                text: fmt(totalDonut),
                subtext: 'Tổng hồ sơ',
                left: 'center',
                top: '34%',
                itemGap: 4,
                textStyle: { fontSize: 28, fontWeight: 800, color: '#0f172a', fontFamily },
                subtextStyle: { fontSize: 12, fontWeight: 600, color: '#64748b', fontFamily }
            },
            series: [
                {
                    type: 'pie',
                    radius: ['84.5%', '86.5%'],
                    center: ['50%', '43%'],
                    silent: true,
                    animation: false,
                    label: { show: false },
                    itemStyle: { color: 'rgba(99, 102, 241, 0.14)' },
                    data: [{ value: 1 }]
                },
                {
                    name: 'Trạng thái học liệu',
                    type: 'pie',
                    radius: ['61%', '80%'],
                    center: ['50%', '43%'],
                    avoidLabelOverlap: true,
                    padAngle: 2.5,
                    itemStyle: { borderRadius: 7, borderColor: '#ffffff', borderWidth: 2.5 },
                    label: { show: false },
                    labelLine: { show: false },
                    emphasis: {
                        scale: true,
                        scaleSize: 7,
                        itemStyle: { shadowBlur: 18, shadowOffsetY: 6, shadowColor: 'rgba(15, 23, 42, 0.22)' }
                    },
                    data: donutData
                }
            ]
        });
        statusEl._chartViewerRefreshStats?.();
    };

    if (statusEl) {
        statusChart = echarts.init(statusEl, null, { renderer: 'svg' });
        instances.push(statusChart);
        applyStatusOption(
            initial.published ?? 0,
            initial.pending ?? 0,
            initial.rejected ?? 0,
            initial.otherDocs ?? 0
        );
        statusChart.on('mouseover', (p) => {
            if (p.componentType !== 'series') return;
            statusChart.setOption({ title: { text: fmt(p.value), subtext: `${p.name} (${p.percent}%)` } });
        });
        statusChart.on('mouseout', () => {
            statusChart.setOption({ title: { text: fmt(totalDonut), subtext: 'Tổng hồ sơ' } });
        });
        attachChartViewer({
            chart: statusChart,
            host: statusEl,
            title: 'Phân bố trạng thái kiểm duyệt',
            getRows: () => (statusChart.getOption().series?.find((s) => s.name === 'Trạng thái học liệu')?.data || []).map((item) => ({
                'Trạng thái': item.name,
                'Số lượng': item.value
            })),
            getStats: () => [{ label: 'Tổng hồ sơ', value: totalDonut }]
        });
    }

    const overviewEl = root.querySelector('[data-echart-overview]');
    let overviewChart = null;
    let overviewMode = 'line';
    let lastTrendPoints = initial.monthlyTrend || [];

    const applyOverviewOption = (trendPoints) => {
        if (!overviewChart) return;
        lastTrendPoints = trendPoints;
        const points = Array.isArray(trendPoints) && trendPoints.length > 0
            ? trendPoints
            : (() => {
                const now = new Date();
                return Array.from({ length: 6 }, (_, i) => {
                    const d = new Date(now.getFullYear(), now.getMonth() - (5 - i), 1);
                    return { label: `Thg ${d.getMonth() + 1}`, views: 0, downloads: 0 };
                });
            })();
        const months = points.map((p) => p.label);
        const viewsSeries = points.map((p) => Number(p.views || 0));
        const downloadsSeries = points.map((p) => Number(p.downloads || 0));
        const isBar = overviewMode === 'bar';
        const hasPeakViews = viewsSeries.some((v) => v > 0);
        const indigoGrad = new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: '#4f46e5' },
            { offset: 1, color: '#3b82f6' }
        ]);
        const emeraldGrad = new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: '#10b981' },
            { offset: 1, color: '#06b6d4' }
        ]);

        overviewChart.setOption({
            animation: !reducedMotion,
            animationDuration: 620,
            animationDurationUpdate: 420,
            animationEasing: 'cubicOut',
            animationEasingUpdate: 'cubicInOut',
            tooltip: {
                ...tooltipBase,
                trigger: 'axis',
                axisPointer: {
                    type: isBar ? 'shadow' : 'line',
                    shadowStyle: { color: 'rgba(99, 102, 241, 0.07)' },
                    lineStyle: { color: '#818cf8', width: 1.5, type: 'dashed' }
                },
                formatter: (params) => {
                    if (!Array.isArray(params) || !params.length) return '';
                    const idx = params[0].dataIndex ?? 0;
                    const label = params[0].axisValueLabel || '';
                    const viewsVal = Number(params.find((p) => p.seriesName === 'Lượt xem')?.value ?? 0);
                    const dlVal = Number(params.find((p) => p.seriesName === 'Lượt tải')?.value ?? 0);
                    const ratio = viewsVal > 0 ? ((dlVal / viewsVal) * 100).toFixed(1).replace('.', ',') : '0,0';
                    const prevViews = idx > 0 ? viewsSeries[idx - 1] : null;
                    const deltaViews = prevViews && prevViews > 0
                        ? ((viewsVal - prevViews) / prevViews) * 100
                        : null;
                    const deltaBadge = deltaViews !== null
                        ? `<span style="color:${deltaViews >= 0 ? '#6ee7b7' : '#fda4af'};font-weight:700;">${deltaViews >= 0 ? '▲ +' : '▼ '}${deltaViews.toFixed(1).replace('.', ',')}%</span>`
                        : '<span style="color:#94a3b8;">—</span>';
                    const rows = params.map((p) => (
                        `<div style="display:flex;align-items:center;justify-content:space-between;gap:18px;margin-top:4px;">` +
                        `<span style="display:inline-flex;align-items:center;gap:7px;color:#cbd5e1;">` +
                        `<span style="width:8px;height:8px;border-radius:50%;background:${p.seriesName === 'Lượt xem' ? '#6366f1' : '#10b981'};display:inline-block;"></span>${p.seriesName}</span>` +
                        `<strong style="color:#ffffff;font-variant-numeric:tabular-nums;">${fmt(p.value)}</strong>` +
                        `</div>`
                    )).join('');
                    return (
                        `<div style="font-weight:700;color:#f8fafc;margin-bottom:4px;font-size:12.5px;">${label}</div>` +
                        rows +
                        `<div style="margin-top:6px;padding-top:6px;border-top:1px solid rgba(255,255,255,0.1);font-size:11.5px;color:#94a3b8;display:flex;justify-content:space-between;gap:16px;">` +
                        `<span>Tỷ lệ tải / xem</span><strong style="color:#e2e8f0;">${ratio}%</strong></div>` +
                        `<div style="margin-top:3px;font-size:11.5px;color:#94a3b8;display:flex;justify-content:space-between;gap:16px;">` +
                        `<span>So với tháng trước</span>${deltaBadge}</div>`
                    );
                }
            },
            legend: {
                bottom: 0,
                left: 'center',
                icon: 'circle',
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 24,
                textStyle: { color: '#334155', fontFamily, fontSize: 12, fontWeight: 600 }
            },
            grid: { left: 14, right: 26, top: 38, bottom: 42, containLabel: true },
            xAxis: {
                type: 'category',
                boundaryGap: isBar,
                data: months,
                axisLabel: { color: '#64748b', fontWeight: 600, fontFamily, fontSize: 11.5, margin: 12 },
                axisLine: { lineStyle: { color: '#e2e8f0', width: 1 } },
                axisTick: { show: false },
                splitLine: { show: false }
            },
            yAxis: {
                type: 'value',
                splitNumber: 4,
                max: (val) => {
                    if (!val.max || val.max <= 0) return 10;
                    const padded = val.max * 1.18;
                    if (padded >= 1000) return Math.ceil(padded / 5000) * 5000;
                    return Math.ceil(padded / 10) * 10;
                },
                axisLabel: {
                    color: '#64748b',
                    fontFamily,
                    fontSize: 11,
                    margin: 12,
                    formatter: (val) => (val >= 1000 ? `${val / 1000}k` : String(val))
                },
                axisLine: { show: false },
                axisTick: { show: false },
                splitLine: { lineStyle: { color: '#f1f5f9', width: 1, type: 'dashed' } }
            },
            series: (() => {
                const maxViews = Math.max(0, ...viewsSeries);
                const peakViewIdx = maxViews > 0 ? viewsSeries.indexOf(maxViews) : -1;
                const viewsDataRich = viewsSeries.map((val, idx) => (
                    !isBar && idx === peakViewIdx && hasPeakViews
                        ? {
                            value: val,
                            symbolSize: 10,
                            itemStyle: {
                                color: '#4f46e5',
                                borderColor: '#ffffff',
                                borderWidth: 3,
                                shadowBlur: 12,
                                shadowColor: 'rgba(79, 70, 229, 0.45)'
                            },
                            label: {
                                show: true,
                                position: 'top',
                                distance: 10,
                                formatter: () => formatCompact(val),
                                color: '#3730a3',
                                fontFamily,
                                fontSize: 11.5,
                                fontWeight: 800,
                                backgroundColor: '#eef2ff',
                                borderColor: '#c7d2fe',
                                borderWidth: 1,
                                borderRadius: 6,
                                padding: [3, 7]
                            }
                        }
                        : val
                ));
                return [
                    isBar
                        ? {
                            name: 'Lượt xem',
                            type: 'bar',
                            barMaxWidth: 26,
                            barGap: '24%',
                            itemStyle: { color: indigoGrad, borderRadius: [8, 8, 2, 2], shadowColor: 'rgba(79, 70, 229, 0.18)', shadowBlur: 8, shadowOffsetY: 3 },
                            label: { show: true, position: 'top', distance: 6, color: '#4338ca', fontFamily, fontSize: 11, fontWeight: 700, formatter: (p) => formatCompact(p.value) },
                            labelLayout: { hideOverlap: true },
                            emphasis: { focus: 'series', itemStyle: { shadowBlur: 14, shadowColor: 'rgba(79, 70, 229, 0.32)' } },
                            data: viewsSeries
                        }
                        : {
                            name: 'Lượt xem',
                            type: 'line',
                            smooth: 0.38,
                            showSymbol: true,
                            symbol: 'circle',
                            symbolSize: 7,
                            itemStyle: { color: '#ffffff', borderColor: '#4f46e5', borderWidth: 2.5 },
                            label: {
                                show: true,
                                position: 'top',
                                distance: 9,
                                color: '#4338ca',
                                fontFamily,
                                fontSize: 11,
                                fontWeight: 700,
                                textBorderColor: '#ffffff',
                                textBorderWidth: 3,
                                formatter: (p) => formatCompact(p.value)
                            },
                            labelLayout: { hideOverlap: true },
                            emphasis: {
                                focus: 'series',
                                scale: 1.35,
                                itemStyle: {
                                    color: '#4f46e5',
                                    borderColor: '#ffffff',
                                    borderWidth: 2.5,
                                    shadowBlur: 12,
                                    shadowColor: 'rgba(79, 70, 229, 0.45)'
                                }
                            },
                            lineStyle: { width: 2.75, color: '#4f46e5', cap: 'round', join: 'round' },
                            areaStyle: {
                                color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                    { offset: 0, color: 'rgba(79, 70, 229, 0.16)' },
                                    { offset: 0.78, color: 'rgba(79, 70, 229, 0.03)' },
                                    { offset: 1, color: 'rgba(79, 70, 229, 0.0)' }
                                ])
                            },
                            markLine: hasPeakViews ? {
                                silent: true,
                                symbol: 'none',
                                lineStyle: { color: 'rgba(99, 102, 241, 0.35)', type: 'dashed', width: 1.2 },
                                label: {
                                    position: 'insideStartTop',
                                    distance: [6, 5],
                                    color: '#4f46e5',
                                    fontFamily,
                                    fontSize: 10.5,
                                    fontWeight: 700,
                                    backgroundColor: 'rgba(255, 255, 255, 0.92)',
                                    borderColor: 'rgba(99, 102, 241, 0.25)',
                                    borderWidth: 1,
                                    borderRadius: 6,
                                    padding: [2, 6],
                                    formatter: (p) => `TB xem: ${formatCompact(p.value)}`
                                },
                                data: [{ type: 'average', name: 'Trung bình' }]
                            } : undefined,
                            data: viewsDataRich
                        },
                    isBar
                        ? {
                            name: 'Lượt tải',
                            type: 'bar',
                            barMaxWidth: 26,
                            itemStyle: { color: emeraldGrad, borderRadius: [8, 8, 2, 2], shadowColor: 'rgba(16, 185, 129, 0.18)', shadowBlur: 8, shadowOffsetY: 3 },
                            label: { show: true, position: 'top', distance: 6, color: '#047857', fontFamily, fontSize: 11, fontWeight: 700, formatter: (p) => formatCompact(p.value) },
                            labelLayout: { hideOverlap: true },
                            emphasis: { focus: 'series', itemStyle: { shadowBlur: 14, shadowColor: 'rgba(16, 185, 129, 0.32)' } },
                            data: downloadsSeries
                        }
                        : {
                            name: 'Lượt tải',
                            type: 'line',
                            smooth: 0.38,
                            showSymbol: true,
                            symbol: 'circle',
                            symbolSize: 7,
                            itemStyle: { color: '#ffffff', borderColor: '#10b981', borderWidth: 2.5 },
                            label: {
                                show: true,
                                position: 'top',
                                distance: 8,
                                color: '#047857',
                                fontFamily,
                                fontSize: 11,
                                fontWeight: 700,
                                textBorderColor: '#ffffff',
                                textBorderWidth: 3,
                                // Hide labels where lines are tightly packed (< 16% of peak) to prevent overlap; full values always show on hover
                                formatter: (p) => {
                                    const idx = p.dataIndex ?? 0;
                                    const v = Number(viewsSeries[idx] ?? 0);
                                    const d = Number(p.value ?? 0);
                                    if (maxViews > 0 && Math.abs(v - d) < maxViews * 0.16 && idx !== downloadsSeries.length - 1) {
                                        return '';
                                    }
                                    return formatCompact(d);
                                }
                            },
                            labelLayout: { hideOverlap: true },
                            emphasis: {
                                focus: 'series',
                                scale: 1.35,
                                itemStyle: {
                                    color: '#10b981',
                                    borderColor: '#ffffff',
                                    borderWidth: 2.5,
                                    shadowBlur: 12,
                                    shadowColor: 'rgba(16, 185, 129, 0.45)'
                                }
                            },
                            lineStyle: { width: 2.75, color: '#10b981', cap: 'round', join: 'round' },
                            areaStyle: {
                                color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                                    { offset: 0, color: 'rgba(16, 185, 129, 0.14)' },
                                    { offset: 0.78, color: 'rgba(16, 185, 129, 0.02)' },
                                    { offset: 1, color: 'rgba(16, 185, 129, 0.0)' }
                                ])
                            },
                            data: downloadsSeries
                        }
                ];
            })()
        }, true);
        overviewEl._chartViewerRefreshStats?.();
    };

    if (overviewEl) {
        overviewChart = echarts.init(overviewEl, null, { renderer: 'svg' });
        instances.push(overviewChart);
        const overviewHead = overviewEl.closest('.dashboard-echarts-card')?.querySelector('.dashboard-echarts-card-head');
        if (overviewHead && !overviewHead.querySelector('[data-overview-mode-switch]')) {
            const switcher = document.createElement('div');
            switcher.className = 'chart-mode-switch';
            switcher.dataset.overviewModeSwitch = 'true';
            switcher.setAttribute('role', 'group');
            switcher.setAttribute('aria-label', 'Chuyển dạng biểu đồ xu hướng');
            switcher.innerHTML = `
                <button type="button" class="is-active" data-chart-mode="line" aria-pressed="true">Đường mượt</button>
                <button type="button" data-chart-mode="bar" aria-pressed="false">Cột so sánh</button>`;
            switcher.querySelectorAll('button').forEach((btn) => {
                btn.addEventListener('click', () => {
                    const nextMode = btn.dataset.chartMode;
                    if (!nextMode || nextMode === overviewMode) return;
                    overviewMode = nextMode;
                    switcher.querySelectorAll('button').forEach((item) => {
                        const active = item === btn;
                        item.classList.toggle('is-active', active);
                        item.setAttribute('aria-pressed', String(active));
                    });
                    applyOverviewOption(lastTrendPoints);
                });
            });
            overviewHead.append(switcher);
        }
        applyOverviewOption(initial.monthlyTrend || []);
        attachChartViewer({
            chart: overviewChart,
            host: overviewEl,
            title: 'Xu hướng lượt xem và lượt tải',
            getRows: () => {
                const option = overviewChart.getOption();
                const labels = option.xAxis?.[0]?.data || [];
                const numVal = (d) => (d && typeof d === 'object' ? Number(d.value ?? 0) : Number(d ?? 0));
                const views = (option.series?.find((item) => item.name === 'Lượt xem')?.data || []).map(numVal);
                const downloads = (option.series?.find((item) => item.name === 'Lượt tải')?.data || []).map(numVal);
                return labels.map((label, index) => ({
                    'Thời gian': label,
                    'Lượt xem': views[index] ?? 0,
                    'Lượt tải': downloads[index] ?? 0
                }));
            },
            getStats: () => {
                const option = overviewChart.getOption();
                const numVal = (d) => (d && typeof d === 'object' ? Number(d.value ?? 0) : Number(d ?? 0));
                const views = (option.series?.find((item) => item.name === 'Lượt xem')?.data || []).map(numVal);
                const downloads = (option.series?.find((item) => item.name === 'Lượt tải')?.data || []).map(numVal);
                const totalViews = views.reduce((sum, value) => sum + value, 0);
                const totalDownloads = downloads.reduce((sum, value) => sum + value, 0);
                const growthInfo = (values) => {
                    if (values.length <= 1 || Number(values[0]) <= 0) return { formatted: '—', tone: '' };
                    const pct = ((Number(values.at(-1)) - Number(values[0])) / Number(values[0])) * 100;
                    const sign = pct > 0 ? '+' : '';
                    return {
                        formatted: `${sign}${pct.toFixed(1).replace('.', ',')}%`,
                        tone: pct > 0 ? 'positive' : (pct < 0 ? 'negative' : '')
                    };
                };
                const viewGrowth = growthInfo(views);
                const dlGrowth = growthInfo(downloads);
                return [
                    { label: 'Tổng lượt xem', value: totalViews, formatted: formatChartNumber(totalViews), tone: 'views' },
                    { label: 'Tổng lượt tải', value: totalDownloads, formatted: formatChartNumber(totalDownloads), tone: 'downloads' },
                    { label: 'Tăng trưởng xem', formatted: viewGrowth.formatted, tone: viewGrowth.tone },
                    { label: 'Tăng trưởng tải', formatted: dlGrowth.formatted, tone: dlGrowth.tone }
                ];
            }
        });
    }

    const onResize = () => instances.forEach((c) => c.resize());
    window.addEventListener('resize', onResize);
    const resizeObserver = typeof ResizeObserver === 'function' ? new ResizeObserver(onResize) : null;
    if (resizeObserver) {
        if (statusEl) resizeObserver.observe(statusEl);
        if (overviewEl) resizeObserver.observe(overviewEl);
    }
    window.addEventListener('pagehide', () => {
        window.removeEventListener('resize', onResize);
        resizeObserver?.disconnect();
        instances.forEach((c) => c.dispose());
    }, { once: true });

    return {
        update(data) {
            if (!data) return;
            const totalDocs = Number(data.documentCount || 0);
            const published = Number(data.publishedCount || 0);
            const pending = Number(data.pendingCount || 0);
            const rejected = Number(data.rejectedCount || 0);
            const otherDocs = Math.max(0, totalDocs - published - pending - rejected);
            applyStatusOption(published, pending, rejected, otherDocs);
            if (Array.isArray(data.monthlyTrend) && data.monthlyTrend.length > 0) {
                applyOverviewOption(data.monthlyTrend);
            }
        }
    };
}

async function createStructureTreemap(dashboard) {
    const wrap = dashboard.querySelector('[data-structure-treemap]');
    const canvas = wrap?.querySelector('[data-echart-structure]');
    const breakdownEl = wrap?.querySelector('[data-structure-breakdown]');
    const emptyEl = wrap?.querySelector('[data-structure-empty]');
    if (!wrap || !canvas) return null;

    let echarts;
    try {
        echarts = await loadECharts();
    } catch {
        return null;
    }
    if (!echarts) return null;

    const reducedMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    const fontFamily = "'Be Vietnam Pro', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif";
    const palette = [
        '#2563eb', '#0d9488', '#6366f1', '#0ea5e9',
        '#10b981', '#f59e0b', '#8b5cf6', '#06b6d4'
    ];

    const readSource = (mode) => {
        const container = wrap.querySelector(`[data-structure-source="${mode}"]`);
        if (!container) return [];
        return [...container.querySelectorAll('[data-name]')]
            .map((el) => ({
                name: el.dataset.name || 'Khác',
                value: Math.max(0, Number.parseInt(el.dataset.count || '0', 10) || 0)
            }))
            .filter((item) => item.value > 0)
            .sort((a, b) => b.value - a.value);
    };

    const chart = echarts.init(canvas, null, { renderer: 'svg' });

    const setActiveRow = (idx) => {
        if (!breakdownEl) return;
        breakdownEl.querySelectorAll('[data-structure-idx]').forEach((row) => {
            row.classList.toggle('is-active', Number(row.dataset.structureIdx) === idx);
        });
    };

    chart.on('mouseover', (p) => {
        if (typeof p.dataIndex === 'number') setActiveRow(p.dataIndex);
    });
    chart.on('mouseout', () => setActiveRow(-1));

    const renderMode = (mode) => {
        const items = readSource(mode);
        const total = items.reduce((sum, item) => sum + item.value, 0);
        const layoutEl = wrap.querySelector('.dashboard-structure-layout');
        if (!items.length || total <= 0) {
            if (layoutEl) layoutEl.hidden = true;
            canvas.hidden = true;
            if (breakdownEl) breakdownEl.innerHTML = '';
            if (emptyEl) {
                emptyEl.hidden = false;
                emptyEl.textContent = mode === 'faculty' ? 'Chưa có dữ liệu khoa.' : 'Chưa có dữ liệu danh mục.';
            }
            return;
        }
        if (layoutEl) layoutEl.hidden = false;
        canvas.hidden = false;
        if (emptyEl) emptyEl.hidden = true;

        const data = items.map((item, index) => {
            const pctNum = (item.value * 100) / total;
            const pct = pctNum.toFixed(1).replace('.', ',');
            const color = palette[index % palette.length];
            return {
                name: item.name,
                value: item.value,
                rank: index + 1,
                percentNum: pctNum,
                percentText: pct,
                color,
                itemStyle: {
                    color,
                    borderRadius: 8,
                    borderColor: '#ffffff',
                    borderWidth: 2
                }
            };
        });

        chart.setOption({
            animation: !reducedMotion,
            animationDuration: 520,
            animationEasing: 'cubicOut',
            title: {
                text: INT_FMT.format(total),
                subtext: mode === 'faculty' ? 'Tổng học liệu' : 'Tổng tài liệu',
                left: 'center',
                top: '41%',
                itemGap: 4,
                textStyle: {
                    color: '#000000',
                    fontFamily,
                    fontSize: 28,
                    fontWeight: 800
                },
                subtextStyle: {
                    color: '#000000',
                    fontFamily,
                    fontSize: 12,
                    fontWeight: 700
                }
            },
            tooltip: {
                trigger: 'item',
                backgroundColor: '#0f172a',
                borderColor: 'rgba(255, 255, 255, 0.08)',
                borderWidth: 1,
                padding: [10, 14],
                borderRadius: 10,
                textStyle: { color: '#f8fafc', fontFamily, fontSize: 12.5 },
                extraCssText: 'box-shadow: 0 12px 28px -8px rgba(15, 23, 42, 0.35);',
                formatter: (p) => {
                    const d = p.data || {};
                    return `<div style="font-weight:700;margin-bottom:4px;">#${d.rank || ''} · ${p.name}</div>`
                        + `<div style="font-variant-numeric:tabular-nums;"><b>${INT_FMT.format(Number(p.value || 0))}</b> tài liệu · <b>${d.percentText || '0,0'}%</b></div>`;
                }
            },
            series: [{
                type: 'pie',
                radius: ['58%', '84%'],
                center: ['50%', '50%'],
                padAngle: 3,
                avoidLabelOverlap: true,
                label: { show: false },
                labelLine: { show: false },
                emphasis: {
                    scale: true,
                    scaleSize: 7,
                    itemStyle: {
                        shadowBlur: 18,
                        shadowOffsetY: 6,
                        shadowColor: 'rgba(15, 23, 42, 0.2)'
                    }
                },
                data
            }]
        }, true);

        if (breakdownEl) {
            breakdownEl.textContent = '';
            const maxVal = data[0]?.value || 1;
            data.forEach((d, idx) => {
                const row = document.createElement('div');
                row.className = 'dashboard-structure-row';
                row.tabIndex = 0;
                row.dataset.structureIdx = String(idx);
                const targetWidth = `${Math.max(4, (d.value * 100) / maxVal).toFixed(1)}%`;
                const safeColor = sanitizeCssColor(d.color, '#2563eb');

                const head = document.createElement('div');
                head.className = 'dashboard-structure-row-head';

                const titleWrap = document.createElement('div');
                titleWrap.className = 'dashboard-structure-row-title';
                const dot = document.createElement('span');
                dot.className = 'dashboard-structure-dot';
                dot.style.background = safeColor;
                const rank = document.createElement('span');
                rank.className = 'dashboard-structure-rank';
                rank.setAttribute('data-rank', String(d.rank));
                rank.textContent = `#${d.rank}`;
                const nameEl = document.createElement('strong');
                nameEl.className = 'dashboard-structure-name';
                nameEl.textContent = d.name ?? '';
                titleWrap.append(dot, rank, nameEl);

                const metaWrap = document.createElement('div');
                metaWrap.className = 'dashboard-structure-row-meta';
                const valEl = document.createElement('b');
                valEl.textContent = INT_FMT.format(d.value);
                const pctEl = document.createElement('span');
                pctEl.textContent = `${d.percentText}%`;
                metaWrap.append(valEl, pctEl);
                head.append(titleWrap, metaWrap);

                const track = document.createElement('div');
                track.className = 'dashboard-structure-bar-track';
                const fillEl = document.createElement('span');
                fillEl.className = 'dashboard-structure-bar-fill';
                fillEl.style.width = reducedMotion ? targetWidth : '0%';
                fillEl.style.background = safeColor;
                track.appendChild(fillEl);

                row.append(head, track);
                if (!reducedMotion) {
                    requestAnimationFrame(() => {
                        fillEl.style.width = targetWidth;
                    });
                }
                const focusRow = () => {
                    setActiveRow(idx);
                    chart.dispatchAction({ type: 'highlight', seriesIndex: 0, dataIndex: idx });
                    chart.dispatchAction({ type: 'showTip', seriesIndex: 0, dataIndex: idx });
                };
                const blurRow = () => {
                    setActiveRow(-1);
                    chart.dispatchAction({ type: 'downplay', seriesIndex: 0, dataIndex: idx });
                    chart.dispatchAction({ type: 'hideTip' });
                };
                row.addEventListener('mouseenter', focusRow);
                row.addEventListener('mouseleave', blurRow);
                row.addEventListener('focus', focusRow);
                row.addEventListener('blur', blurRow);
                breakdownEl.appendChild(row);
            });
        }
        chart.resize();
        canvas._currentMode = mode;
        canvas._chartViewerRefreshStats?.();
    };

    const initialTab = dashboard.querySelector('[data-dashboard-tab].is-active')?.dataset?.dashboardTab || 'category';
    renderMode(initialTab);
    attachChartViewer({
        chart,
        host: canvas,
        title: 'Cơ cấu học liệu',
        getRows: () => (chart.getOption().series?.[0]?.data || []).map((item) => ({
            'Khoa / danh mục': item.name,
            'Số học liệu': item.value,
            'Tỷ lệ': `${item.percentText ?? ''}%`
        })),
        getStats: () => {
            const items = chart.getOption().series?.[0]?.data || [];
            const total = items.reduce((sum, item) => sum + Number(item.value || 0), 0);
            const top = items[0];
            const isFaculty = canvas._currentMode === 'faculty';
            const stats = [
                { label: 'Tổng học liệu', value: total },
                { label: isFaculty ? 'Số khoa' : 'Số danh mục', value: items.length }
            ];
            if (top) {
                stats.push({
                    label: 'Dẫn đầu',
                    formatted: `${top.name} (${top.percentText}%)`
                });
            }
            return stats;
        }
    });

    const onResize = () => chart.resize();
    window.addEventListener('resize', onResize);
    const ro = typeof ResizeObserver === 'function' ? new ResizeObserver(onResize) : null;
    if (ro) ro.observe(canvas);
    window.addEventListener('pagehide', () => {
        window.removeEventListener('resize', onResize);
        ro?.disconnect();
        chart.dispose();
    }, { once: true });

    return { setMode: renderMode };
}
