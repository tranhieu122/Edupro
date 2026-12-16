// ECharts is loaded only on the audit log page. The server-rendered list stays usable
// if JavaScript, the chart library, or canvas rendering is unavailable.
import {attachChartViewer} from './chart-viewer.js';

let libraryPromise;
let instance;
let resizeObserver;

const escapeHtml = value => String(value).replace(/[&<>"']/g, character => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
}[character]));

export function loadEcharts() {
    if (window.echarts) return Promise.resolve(window.echarts);
    if (!libraryPromise) {
        libraryPromise = new Promise((resolve, reject) => {
            const script = document.createElement('script');
            script.src = new URL('../vendor/echarts-6.1.0.min.js', import.meta.url).href;
            script.async = true;
            script.onload = () => window.echarts ? resolve(window.echarts) : reject(new Error('ECharts unavailable'));
            script.onerror = () => reject(new Error('ECharts unavailable'));
            document.head.append(script);
        }).catch(error => {
            libraryPromise = null;
            throw error;
        });
    }
    return libraryPromise;
}

export function disposeAuditChart() {
    resizeObserver?.disconnect();
    resizeObserver = null;
    instance?.dispose();
    instance = null;
}

export async function renderAuditChart(root) {
    disposeAuditChart();
    const host = root?.querySelector('[data-audit-echarts]');
    const details = root?.querySelector('[data-audit-chart-data]');
    if (!host || !details) return;
    const source = [...root.querySelectorAll('[data-audit-action-source]')]
        .map(row => ({action: row.dataset.action, name: row.dataset.label, count: Number(row.dataset.count)}))
        .filter(row => row.action && row.name && Number.isFinite(row.count));
    if (!source.length) return;
    try {
        const echarts = await loadEcharts();
        if (!host.isConnected || !root.isConnected) return;
        host.hidden = false;
        const chart = echarts.init(host, null, {renderer: 'svg'});
        instance = chart;
        const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
        const total = Number(host.dataset.total) || 0;
        const topSelect = root.querySelector('[data-audit-top]');
        const orderSelect = root.querySelector('[data-audit-order]');
        const unitSelect = root.querySelector('[data-audit-unit]');
        const otherToggle = root.querySelector('[data-audit-other]');
        const otherList = root.querySelector('[data-audit-other-list]');
        const formatPercent = count => total ? `${(count * 100 / total).toLocaleString('vi-VN', {maximumFractionDigits: 2})}%` : '0%';
        function draw() {
            const compact = window.matchMedia('(max-width: 640px)').matches;
            const limit = topSelect.value === 'all' ? source.length : Number(topSelect.value);
            const selected = source.slice(0, limit);
            const remaining = source.slice(limit);
            const rows = [...selected];
            if (otherToggle.checked && remaining.length) rows.push({action: '', name: 'Các hành động khác',
                count: remaining.reduce((sum, item) => sum + item.count, 0), other: true});
            rows.sort((a, b) => (orderSelect.value === 'asc' ? a.count - b.count : b.count - a.count) || a.name.localeCompare(b.name, 'vi'));
            const percent = unitSelect.value === 'percent';
            const visibleCount = Math.min(rows.length, 12);
            host.style.height = `${Math.max(290, visibleCount * 38 + 68)}px`;
            chart.resize();
            const isDark = document.documentElement.dataset.theme === 'dark' || document.documentElement.classList.contains('dark');
            const labelColor = isDark ? '#f8fafc' : '#000000';
            const gridLineColor = isDark ? 'rgba(148, 163, 184, 0.18)' : '#e2e8f0';
            const trackColor = isDark ? 'rgba(148, 163, 184, 0.14)' : '#f1f5f9';
            const shortPercent = count => total ? `${(count * 100 / total).toLocaleString('vi-VN', {maximumFractionDigits: 1})}%` : '0%';
            chart.setOption({
                aria: {show: true},
                animationDuration: reducedMotion ? 0 : 520,
                animationDurationUpdate: reducedMotion ? 0 : 340,
                animationEasing: 'cubicOut',
                animationDelay: idx => reducedMotion ? 0 : Math.min(idx * 28, 280),
                grid: {top: 10, right: compact ? 74 : 118, bottom: 42, left: compact ? 112 : 196},
                tooltip: {
                    trigger: 'item', confine: true,
                    backgroundColor: '#0f172a', borderColor: 'rgba(255, 255, 255, 0.1)', borderWidth: 1,
                    borderRadius: 10, padding: [10, 14], textStyle: {color: '#f8fafc', fontSize: 12.5},
                    extraCssText: 'box-shadow: 0 12px 28px -6px rgba(15, 23, 42, 0.35);',
                    formatter: item => `<div style="font-weight:700;margin-bottom:3px;">${escapeHtml(item.name)}</div><strong style="color:#93c5fd">${Number(item.data.count).toLocaleString('vi-VN')} sự kiện · ${formatPercent(item.data.count)}</strong>`
                },
                dataZoom: rows.length > 12 ? [{type: 'slider', yAxisIndex: 0, start: 0, end: 12 / rows.length * 100, right: 4, width: 10}] : [],
                xAxis: {type: 'value', min: 0, minInterval: percent ? undefined : 1,
                    name: percent ? 'Tỷ lệ trên tổng (%)' : 'Số sự kiện', nameLocation: 'middle', nameGap: 26,
                    nameTextStyle: {color: labelColor, fontSize: 11.5, fontWeight: 700},
                    axisLine: {show: false}, axisTick: {show: false}, splitLine: {lineStyle: {color: gridLineColor, type: 'dashed'}},
                    axisLabel: {color: labelColor, fontSize: 11, fontWeight: 600,
                        formatter: value => percent ? `${value}%` : Number(value).toLocaleString('vi-VN')}},
                yAxis: {type: 'category', inverse: true, data: rows.map(row => row.name),
                    axisLine: {show: false}, axisTick: {show: false},
                    axisLabel: {color: labelColor, fontSize: compact ? 11 : 12.5, fontWeight: 650, width: compact ? 102 : 186,
                        overflow: 'truncate', ellipsis: '…', interval: 0}},
                series: [{type: 'bar', barWidth: compact ? 15 : 18,
                    showBackground: true,
                    backgroundStyle: {color: trackColor, borderRadius: 999},
                    emphasis: {itemStyle: {shadowBlur: 14, shadowColor: 'rgba(79, 70, 229, 0.32)'}},
                    data: rows.map((row, idx) => ({name: row.name, action: row.action, other: row.other,
                        count: row.count, value: percent ? +(row.count * 100 / total).toFixed(2) : row.count,
                        itemStyle: {
                            color: row.other
                                ? '#94a3b8'
                                : idx === 0
                                    ? {type: 'linear', x: 0, y: 0, x2: 1, y2: 0, colorStops: [{offset: 0, color: '#4338ca'}, {offset: 1, color: '#6366f1'}]}
                                    : idx <= 2
                                        ? {type: 'linear', x: 0, y: 0, x2: 1, y2: 0, colorStops: [{offset: 0, color: '#1d4ed8'}, {offset: 1, color: '#3b82f6'}]}
                                        : {type: 'linear', x: 0, y: 0, x2: 1, y2: 0, colorStops: [{offset: 0, color: '#2563eb'}, {offset: 1, color: '#60a5fa'}]},
                            borderRadius: 999
                        }})),
                    label: {show: true, position: 'right', distance: 8, color: labelColor, fontSize: 12, fontWeight: 800,
                        formatter: item => percent
                            ? formatPercent(item.data.count)
                            : compact
                                ? Number(item.data.count).toLocaleString('vi-VN')
                                : `${Number(item.data.count).toLocaleString('vi-VN')} (${shortPercent(item.data.count)})`}}]
            }, true);
            otherList.hidden = true;
        }
        for (const control of [topSelect, orderSelect, unitSelect, otherToggle]) control.addEventListener('change', draw);
        chart.on('click', item => {
            if (item.data?.other) {
                const limit = topSelect.value === 'all' ? source.length : Number(topSelect.value);
                const remaining = source.slice(limit);
                otherList.replaceChildren();
                const heading = document.createElement('strong');
                heading.textContent = `Các hành động khác (${remaining.length})`;
                otherList.append(heading);
                const list = document.createElement('ul');
                for (const row of remaining) {
                    const entry = document.createElement('li');
                    entry.textContent = `${row.name}: ${row.count.toLocaleString('vi-VN')}`;
                    list.append(entry);
                }
                otherList.append(list);
                otherList.hidden = false;
            } else if (item.data?.action) {
                root.dispatchEvent(new CustomEvent('audit:filter', {bubbles: true,
                    detail: {name: 'action', value: item.data.action}}));
            }
        });
        draw();
        attachChartViewer({
            chart,
            host,
            title: 'Hành động được ghi nhận nhiều nhất',
            getRows: () => (chart.getOption().series?.[0]?.data || []).map((item) => ({
                'Hành động': item.name,
                'Số sự kiện': item.count ?? item.value ?? 0
            })),
            getStats: () => {
                const topAction = [...source].sort((a, b) => b.count - a.count)[0];
                const stats = [
                    { label: 'Tổng sự kiện', value: total },
                    { label: 'Loại hành động', value: source.length }
                ];
                if (topAction) {
                    stats.push({
                        label: 'Hành động nhiều nhất',
                        formatted: `${topAction.name} (${formatPercent(topAction.count)})`
                    });
                }
                return stats;
            }
        });
        details.open = false;
        resizeObserver = new ResizeObserver(() => chart.resize());
        resizeObserver.observe(host);
    } catch (_) {
        host.hidden = true;
        details.open = true;
        disposeAuditChart();
    }
}
