import {loadEcharts} from './audit-chart.js';
import {attachChartViewer, formatChartNumber} from './chart-viewer.js';

const charts = [];
const observers = [];
const number = value => Number(value).toLocaleString('vi-VN');
const reduced = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;
const FONT_FAMILY = "'Be Vietnam Pro', -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif";

export function disposeDashboardCharts() {
    observers.splice(0).forEach(observer => observer.disconnect());
    charts.splice(0).forEach(chart => chart.dispose());
}

function createChart(echarts, host, option) {
    if (!host || !host.isConnected) return null;
    const chart = echarts.init(host, null, {renderer: 'canvas'});
    charts.push(chart);
    if (option && Object.keys(option).length > 0) {
        chart.setOption({
            aria: {show: true},
            animationDuration: reduced() ? 0 : 600,
            animationDurationUpdate: reduced() ? 0 : 360,
            animationEasing: 'cubicOut',
            animationEasingUpdate: 'cubicInOut',
            ...option
        });
    }
    if (typeof ResizeObserver !== 'undefined') {
        const observer = new ResizeObserver(() => chart.resize());
        observer.observe(host);
        observers.push(observer);
    }
    return chart;
}

function drawTrend(echarts, root) {
    const host = root.querySelector('[data-audit-trend]');
    if (!host) return;
    const points = [...root.querySelectorAll('[data-audit-trend-point]')].map(node => ({
        date: node.dataset.date, success: Number(node.dataset.success), failure: Number(node.dataset.failure)
    }));
    const select = root.querySelector('[data-audit-trend-resolution]');
    const chart = createChart(echarts, host, {});
    if (!chart) return;
    let latestRows = [];
    let latestStats = [];
    const bucket = (date, resolution) => {
        if (resolution === 'year') return date.slice(0, 4);
        if (resolution === 'month') return date.slice(0, 7);
        if (resolution === 'week') {
            const day = new Date(`${date}T00:00:00Z`);
            day.setUTCDate(day.getUTCDate() - (day.getUTCDay() + 6) % 7);
            return day.toISOString().slice(0, 10);
        }
        return date;
    };
    function update() {
        const grouped = new Map();
        for (const point of points) {
            const key = bucket(point.date, select.value);
            const value = grouped.get(key) || {success: 0, failure: 0};
            value.success += point.success;
            value.failure += point.failure;
            grouped.set(key, value);
        }
        const labels = [...grouped.keys()];
        const values = [...grouped.values()];
        const compact = window.matchMedia('(max-width: 640px)').matches;
        const formatDate = date => {
            if (select.value === 'year') return date;
            if (select.value === 'month') return `${date.slice(5, 7)}/${date.slice(0, 4)}`;
            return `${date.slice(8, 10)}/${date.slice(5, 7)}`;
        };
        const totalSuccess = values.reduce((sum, item) => sum + item.success, 0);
        const totalFailure = values.reduce((sum, item) => sum + item.failure, 0);
        const totalEvents = totalSuccess + totalFailure;
        const successRate = totalEvents > 0
            ? `${(totalSuccess * 100 / totalEvents).toLocaleString('vi-VN', {maximumFractionDigits: 1})}%`
            : '—';
        latestRows = labels.map((label, idx) => ({
            'Mốc thời gian': formatDate(label),
            'Tổng sự kiện': values[idx].success + values[idx].failure,
            'Thành công': values[idx].success,
            'Thất bại': values[idx].failure
        }));
        latestStats = [
            {label: 'Tổng sự kiện', value: totalEvents, formatted: formatChartNumber(totalEvents)},
            {label: 'Thành công', value: totalSuccess, formatted: formatChartNumber(totalSuccess)},
            {label: 'Thất bại', value: totalFailure, formatted: formatChartNumber(totalFailure)},
            {label: 'Tỷ lệ thành công', formatted: successRate}
        ];
        const peakIdx = values.reduce((best, cur, i) => ((cur.success + cur.failure) > (values[best].success + values[best].failure) ? i : best), 0);
        const peakLabel = labels.length ? formatDate(labels[peakIdx]) : '—';
        const peakCount = values.length ? (values[peakIdx].success + values[peakIdx].failure) : 0;
        const avgPerBucket = labels.length ? Math.round(totalEvents / labels.length) : 0;
        const insightEl = root.querySelector('[data-audit-trend-insights]');
        if (insightEl && labels.length) {
            insightEl.hidden = false;
            insightEl.replaceChildren();
            const chips = [
                {k: 'Đỉnh hoạt động', v: `${peakLabel} (${number(peakCount)} sự kiện)`},
                {k: 'Trung bình mỗi mốc', v: `${number(avgPerBucket)} sự kiện`},
                {k: 'Số mốc hiển thị', v: `${number(labels.length)} mốc`},
                {k: 'Tỷ lệ thành công', v: successRate}
            ];
            for (const c of chips) {
                const item = document.createElement('div');
                item.className = 'audit-trend-insight-chip';
                const span = document.createElement('span');
                span.textContent = c.k;
                const strong = document.createElement('strong');
                strong.textContent = c.v;
                item.append(span, strong);
                insightEl.append(item);
            }
        }
        chart.setOption({
            aria: {show: true},
            animationDuration: reduced() ? 0 : 550,
            color: ['#4f46e5', '#10b981', '#ef4444'],
            grid: {top: 34, right: compact ? 14 : 24, bottom: labels.length > 20 ? 58 : 34, left: compact ? 42 : 52},
            legend: {
                show: true,
                top: 2,
                right: compact ? 0 : 12,
                icon: 'circle',
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 16,
                textStyle: {color: '#475569', fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: 600}
            },
            tooltip: {
                trigger: 'axis', confine: true, backgroundColor: 'rgba(15, 23, 42, 0.92)', borderColor: 'rgba(255, 255, 255, 0.1)', borderWidth: 1,
                borderRadius: 12, extraCssText: 'box-shadow: 0 16px 36px -8px rgba(15, 23, 42, 0.36); backdrop-filter: blur(10px);',
                textStyle: {color: '#f8fafc', fontFamily: FONT_FAMILY, fontSize: 12.5}, padding: [11, 15],
                axisPointer: {type: 'line', lineStyle: {color: '#818cf8', width: 1.5, type: 'dashed'}},
                formatter: items => {
                    const total = items.find(i => i.seriesName === 'Tổng sự kiện')?.value ?? 0;
                    const ok = items.find(i => i.seriesName === 'Thành công')?.value ?? 0;
                    const rate = total > 0 ? `${(ok * 100 / total).toLocaleString('vi-VN', {maximumFractionDigits: 1})}%` : '—';
                    const rows = items.map(item =>
                        `<div style="display:flex;align-items:center;justify-content:space-between;gap:18px;margin-top:4px;">` +
                        `<span>${item.marker} ${item.seriesName}</span>` +
                        `<b style="font-variant-numeric:tabular-nums;">${number(item.value)}</b></div>`
                    ).join('');
                    return `<strong style="display:block;margin-bottom:4px;color:#e2e8f0">${items[0]?.axisValue ?? ''}</strong>${rows}` +
                        `<div style="margin-top:6px;padding-top:6px;border-top:1px solid rgba(255,255,255,0.1);font-size:11.5px;color:#94a3b8;display:flex;justify-content:space-between;gap:16px;">` +
                        `<span>Tỷ lệ thành công</span><strong style="color:#a7f3d0;">${rate}</strong></div>`;
                }
            },
            xAxis: {type: 'category', data: labels, boundaryGap: false,
                axisLine: {lineStyle: {color: '#d9e2ee'}}, axisTick: {show: false},
                axisLabel: {color: '#64748b', fontFamily: FONT_FAMILY, margin: 14, hideOverlap: true, formatter: formatDate}},
            yAxis: {type: 'value', min: 0, minInterval: 1,
                axisLine: {show: false}, axisTick: {show: false},
                axisLabel: {color: '#64748b', fontFamily: FONT_FAMILY, formatter: number},
                splitLine: {lineStyle: {color: '#edf2f7', type: 'dashed'}}},
            dataZoom: labels.length > 20 ? [
                {type: 'inside', zoomOnMouseWheel: false, moveOnMouseWheel: true},
                {type: 'slider', bottom: 8, height: 18, borderColor: 'transparent', fillerColor: 'rgba(79,70,229,.16)',
                    backgroundColor: '#f1f5f9', handleStyle: {color: '#4f46e5', borderColor: '#fff', borderWidth: 2}, showDetail: false}
            ] : [],
            series: [
                {name: 'Tổng sự kiện', type: 'line', smooth: .36, symbol: 'circle', symbolSize: 7,
                    showSymbol: labels.length <= 12, emphasis: {focus: 'series', scale: 1.3},
                    lineStyle: {width: 3, cap: 'round', shadowColor: 'rgba(79, 70, 229, 0.22)', shadowBlur: 10, shadowOffsetY: 4},
                    itemStyle: {borderColor: '#fff', borderWidth: 2},
                    data: values.map(value => value.success + value.failure),
                    areaStyle: {color: {type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
                        colorStops: [{offset: 0, color: 'rgba(99, 102, 241, 0.22)'}, {offset: 0.85, color: 'rgba(99, 102, 241, 0.02)'}, {offset: 1, color: 'rgba(99, 102, 241, 0)'}]}}},
                {name: 'Thành công', type: 'line', smooth: .36, showSymbol: false, emphasis: {focus: 'series'},
                    lineStyle: {width: 2.2, cap: 'round'}, data: values.map(value => value.success)},
                {name: 'Thất bại', type: 'line', smooth: .36, showSymbol: false, emphasis: {focus: 'series'},
                    lineStyle: {width: 2.2, type: 'dashed', cap: 'round'}, data: values.map(value => value.failure)}
            ]
        }, true);
        host._chartViewerRefreshStats?.();
    }
    select.addEventListener('change', update);
    update();
    attachChartViewer({
        chart,
        host,
        title: 'Xu hướng hoạt động nhật ký hệ thống',
        getRows: () => latestRows,
        getStats: () => latestStats
    });
}

function drawDonut(echarts, root) {
    const host = root.querySelector('[data-audit-donut]');
    if (!host) return;
    const success = Number(host.dataset.success);
    const failure = Number(host.dataset.failure);
    const total = success + failure;
    if (!total) { host.hidden = true; return; }
    const percent = (success * 100 / total).toLocaleString('vi-VN', {maximumFractionDigits: 2});
    const chart = createChart(echarts, host, {
        color: ['#10b981', '#ef4444'],
        tooltip: {
            trigger: 'item', confine: true,
            backgroundColor: 'rgba(15, 23, 42, 0.92)', borderColor: 'rgba(255, 255, 255, 0.1)', borderWidth: 1,
            borderRadius: 12, padding: [10, 14], textStyle: {color: '#f8fafc', fontFamily: FONT_FAMILY, fontSize: 12.5},
            extraCssText: 'box-shadow: 0 14px 32px -6px rgba(15, 23, 42, 0.34); backdrop-filter: blur(10px);',
            formatter: item => `${item.marker} ${item.name}: <b>${number(item.value)}</b> · ${item.percent.toLocaleString('vi-VN', {maximumFractionDigits: 2})}%`
        },
        title: {text: `${percent}%`, subtext: 'thành công', left: 'center', top: '39%', itemGap: 4,
            textStyle: {fontSize: 22, fontWeight: 800, color: '#0f172a', fontFamily: FONT_FAMILY},
            subtextStyle: {color: '#64748b', fontSize: 12, fontWeight: 600, fontFamily: FONT_FAMILY}},
        legend: {bottom: 0, icon: 'circle', itemWidth: 9, itemHeight: 9, itemGap: 16,
            textStyle: {color: '#475569', fontFamily: FONT_FAMILY, fontSize: 12, fontWeight: 600},
            data: ['Thành công', 'Thất bại']},
        series: [{type: 'pie', radius: ['60%', '80%'], center: ['50%', '45%'],
            padAngle: 2.5, itemStyle: {borderRadius: 8, borderColor: '#ffffff', borderWidth: 2},
            label: {show: false},
            emphasis: {scale: true, scaleSize: 6, itemStyle: {shadowBlur: 16, shadowOffsetY: 5, shadowColor: 'rgba(15, 23, 42, 0.18)'}},
            data: [
                {name: 'Thành công', value: success, result: 'SUCCESS',
                    itemStyle: {color: {type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{offset: 0, color: '#34d399'}, {offset: 1, color: '#059669'}]}}},
                {name: 'Thất bại', value: failure, result: 'FAILURE',
                    itemStyle: {color: {type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{offset: 0, color: '#f87171'}, {offset: 1, color: '#dc2626'}]}}}
            ]}]
    });
    chart?.on('mouseover', item => {
        if (item.componentType !== 'series') return;
        chart.setOption({title: {text: `${item.percent.toLocaleString('vi-VN', {maximumFractionDigits: 1})}%`, subtext: item.name}});
    });
    chart?.on('mouseout', () => {
        chart.setOption({title: {text: `${percent}%`, subtext: 'thành công'}});
    });
    chart?.on('click', item => root.dispatchEvent(new CustomEvent('audit:filter', {bubbles: true,
        detail: {name: 'result', value: item.data.result}})));
    attachChartViewer({
        chart,
        host,
        title: 'Tỷ lệ kết quả thao tác',
        getRows: () => [
            {'Kết quả': 'Thành công', 'Số sự kiện': success, 'Tỷ lệ': `${percent}%`},
            {'Kết quả': 'Thất bại', 'Số sự kiện': failure, 'Tỷ lệ': `${(failure * 100 / total).toLocaleString('vi-VN', {maximumFractionDigits: 2})}%`}
        ],
        getStats: () => [
            {label: 'Tổng sự kiện', value: total, formatted: formatChartNumber(total)},
            {label: 'Thành công', value: success, formatted: formatChartNumber(success)},
            {label: 'Thất bại', value: failure, formatted: formatChartNumber(failure)}
        ]
    });
}

export async function renderDashboardCharts(root) {
    disposeDashboardCharts();
    if (!root) return;
    try {
        const echarts = await loadEcharts();
        if (!root.isConnected) return;
        drawTrend(echarts, root);
        drawDonut(echarts, root);
    } catch (err) {
        console.warn('[AuditDashboardCharts] Render error:', err);
    }
}
