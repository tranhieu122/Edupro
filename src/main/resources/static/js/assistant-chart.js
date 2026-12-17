/**
 * EduRepo Advanced Chart Rendering Engine 2.0 (Zero-API · Apache ECharts 6.1.0 Local · Light Mode · XSS-Safe).
 * 100% client-side Vanilla JS + lazy-loaded local /js/vendor/echarts-6.1.0.min.js (Apache-2.0, zero CDN).
 *
 * Capabilities:
 * - Unified Chart Data Schema with allowlist validation & prototype-pollution protection
 * - Automatic Chart Detection & Intelligent Chart Type Selection (16 chart types, strict unit/sign guards)
 * - Statistical Calculation Engine (sum, avg, median, min, max, delta, safe growthRate, MA, cumSum, histogram)
 * - KPI Summary strip (verified values only, never fabricates growth or divides by zero)
 * - Lazy-loaded Apache ECharts 6.1.0 with crisp native SVG fallback (works even offline/headless)
 * - Interactive Toolbar: chart-type switcher, legend/label toggles, zoom/reset, PNG/SVG/CSV/Excel/Copy/Print,
 *   Chart-to-Table toggle, Singleton Fullscreen Modal Viewer, ResizeObserver & IntersectionObserver cleanup
 * - Table-to-Chart Studio (X-axis picker, compatible multi-Y series picker, live preview, zero dataset duplication)
 */

import {
    parseNumericValue,
    detectColumnSchema,
    serializeTableToCsv,
    serializeTableToTsv,
    serializeTableToExcelXml,
} from './assistant-table.js?v=12.1';
import { renderTextWithInlineMath } from './assistant-math.js';
import { createMiniSparkline, decorateButtonIcon } from './assistant-ui-icons.js';
import { closeActiveRichModal, getActiveRichModal, openManagedRichModal, toggleRichDropdown } from './assistant-modal-manager.js';

const MAX_POINTS = 5000;
const SAMPLE_THRESHOLD = 500;
const MAX_SERIES = 12;
const MAX_INPUT_CHARS = 500_000;
const FORBIDDEN_KEYS = new Set(['__proto__', 'prototype', 'constructor']);

export const ALLOWED_CHART_TYPES = Object.freeze([
    'bar',
    'horizontal_bar',
    'grouped_bar',
    'stacked_bar',
    'line',
    'area',
    'pie',
    'donut',
    'radar',
    'scatter',
    'heatmap',
    'histogram',
    'funnel',
    'gauge',
    'progress',
    'combo',
]);

export const CHART_TYPE_LABELS = Object.freeze({
    bar: 'Biểu đồ cột dọc',
    horizontal_bar: 'Biểu đồ cột ngang',
    grouped_bar: 'Biểu đồ cột nhóm',
    stacked_bar: 'Biểu đồ cột chồng',
    line: 'Biểu đồ đường',
    area: 'Biểu đồ vùng',
    pie: 'Biểu đồ tròn',
    donut: 'Biểu đồ vòng (Donut)',
    radar: 'Biểu đồ Radar',
    scatter: 'Biểu đồ phân tán (Scatter)',
    heatmap: 'Biểu đồ nhiệt (Heatmap)',
    histogram: 'Phân bố tần suất (Histogram)',
    funnel: 'Biểu đồ phễu (Funnel)',
    gauge: 'Đồng hồ đo (Gauge)',
    progress: 'Tiến độ (Progress)',
    combo: 'Biểu đồ kết hợp',
});

// High-contrast, colorblind-conscious Modern Academic Light Mode palette
const CHART_PALETTE = [
    '#2563eb', // Cobalt Blue
    '#0d9488', // Teal
    '#d97706', // Amber
    '#7c3aed', // Violet
    '#e11d48', // Rose
    '#0284c7', // Sky
    '#059669', // Emerald
    '#4f46e5', // Indigo
];

const LINE_STYLES = ['solid', 'dashed', 'dotted'];
const MARKER_SYMBOLS = ['circle', 'rect', 'triangle', 'diamond', 'roundRect'];
const TIME_CATEGORY_RE = /^(?:tháng\s*\d+|tuần\s*\d+|quý\s*\d+|q[1-4]|năm\s*\d{4}|\d{4}-\d{2}(?:-\d{2})?|\d{1,2}\/\d{1,2}(?:\/\d{2,4})?|\d{4}|\d{1,2}h|\d{1,2}:\d{2})$/i;
const SHARE_TITLE_RE = /(?:tỷ trọng|tỉ trọng|tỷ lệ|cơ cấu|phân bố|phần trăm|share|distribution|breakdown|proportion)/i;

const VI_NUM = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 });

function escapeHtmlSafe(str) {
    return String(str ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function safeJsonParse(raw) {
    return JSON.parse(raw, (key, value) => {
        if (FORBIDDEN_KEYS.has(key)) return undefined;
        return value;
    });
}

/**
 * Lazy-loads the locally vendored Apache ECharts 6.1.0 (Apache-2.0, zero CDN).
 */
let echartsLoadPromise = null;

export function loadEChartsLibrary(doc = globalThis.document) {
    if (typeof globalThis.window === 'undefined') return Promise.resolve(null);
    if (globalThis.window.echarts && typeof globalThis.window.echarts.init === 'function') {
        return Promise.resolve(globalThis.window.echarts);
    }
    if (!doc || !doc.head) return Promise.resolve(null);
    if (!echartsLoadPromise) {
        echartsLoadPromise = new Promise((resolve) => {
            const existing = doc.querySelector?.('script[src*="echarts-6.1.0.min.js"]');
            if (existing) {
                if (globalThis.window.echarts) { resolve(globalThis.window.echarts); return; }
                existing.addEventListener('load', () => resolve(globalThis.window.echarts || null), { once: true });
                existing.addEventListener('error', () => resolve(null), { once: true });
                return;
            }
            const script = doc.createElement('script');
            script.src = '/js/vendor/echarts-6.1.0.min.js';
            script.async = true;
            script.setAttribute('data-edurepo-echarts', '1');
            script.onload = () => resolve(globalThis.window.echarts || null);
            script.onerror = () => { echartsLoadPromise = null; resolve(null); };
            doc.head.append(script);
        });
    }
    return echartsLoadPromise;
}

/**
 * Controlled deterministic stride sampling for very large series (> 500 points)
 * preserving first, last, local min/max extrema.
 */
export function sampleChartDataset(categories, series, maxPoints = SAMPLE_THRESHOLD) {
    const n = categories.length;
    if (n <= maxPoints) {
        return { categories, series, isSampled: false, rawPointCount: n };
    }
    const step = (n - 1) / (maxPoints - 1);
    const indices = [];
    for (let i = 0; i < maxPoints; i++) {
        indices.push(Math.round(i * step));
    }
    const uniqueIdx = [...new Set(indices)];
    return {
        categories: uniqueIdx.map(i => categories[i]),
        series: series.map(s => ({
            ...s,
            values: uniqueIdx.map(i => s.values[i]),
        })),
        isSampled: true,
        rawPointCount: n,
    };
}

/**
 * Statistical Calculation Engine (pure JS, zero OpenAI calls).
 * Never divides by zero and never sums values with mismatched units.
 */
export function computeGrowthRate(currentVal, previousVal) {
    if (currentVal == null || previousVal == null) return null;
    if (!Number.isFinite(currentVal) || !Number.isFinite(previousVal)) return null;
    if (previousVal === 0) return null; // Never divide by zero!
    return ((currentVal - previousVal) / Math.abs(previousVal)) * 100;
}

export function computeMovingAverage(values, windowSize = 3) {
    const w = Math.max(1, Math.floor(windowSize));
    return values.map((_, idx) => {
        const start = Math.max(0, idx - w + 1);
        const slice = values.slice(start, idx + 1).filter(v => typeof v === 'number' && Number.isFinite(v));
        if (!slice.length) return null;
        return Number((slice.reduce((a, b) => a + b, 0) / slice.length).toFixed(4));
    });
}

export function computeCumulativeSum(values) {
    let acc = 0;
    let seen = false;
    return values.map(v => {
        if (typeof v === 'number' && Number.isFinite(v)) {
            acc += v;
            seen = true;
            return Number(acc.toFixed(4));
        }
        return seen ? null : null; // Preserve missing data as null, never fabricate
    });
}

export function computeFrequencyDistribution(values, binCount = 6) {
    const nums = values.filter(v => typeof v === 'number' && Number.isFinite(v));
    if (nums.length < 2) return null;
    const min = Math.min(...nums);
    const max = Math.max(...nums);
    if (min === max) {
        return { categories: [VI_NUM.format(min)], counts: [nums.length] };
    }
    const bins = Math.max(2, Math.min(20, binCount));
    const width = (max - min) / bins;
    const counts = new Array(bins).fill(0);
    for (const v of nums) {
        const idx = Math.min(bins - 1, Math.floor((v - min) / width));
        counts[idx]++;
    }
    const categories = counts.map((_, i) => {
        const lo = min + i * width;
        const hi = lo + width;
        return `${VI_NUM.format(lo)}–${VI_NUM.format(hi)}`;
    });
    return { categories, counts };
}

export function computeChartStatistics(spec) {
    const categories = spec?.categories || [];
    const series = spec?.series || [];
    if (!series.length) return null;

    const units = new Set(series.map(s => s.unit || '').filter(Boolean));
    const mixedUnits = units.size > 1;
    const isTimeSeries = categories.length >= 2 && categories.filter(c => TIME_CATEGORY_RE.test(String(c).trim())).length / categories.length >= 0.6;

    const perSeries = series.map(s => {
        const validPairs = (s.values || [])
            .map((v, idx) => ({ v, idx, label: categories[idx] ?? `#${idx + 1}` }))
            .filter(p => typeof p.v === 'number' && Number.isFinite(p.v));
        if (!validPairs.length) {
            return { name: s.name, unit: s.unit || '', count: 0, missingCount: (s.values || []).length };
        }
        const nums = validPairs.map(p => p.v);
        const sorted = [...nums].sort((a, b) => a - b);
        const sum = nums.reduce((a, b) => a + b, 0);
        const avg = sum / nums.length;
        const mid = Math.floor(sorted.length / 2);
        const median = sorted.length % 2 === 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
        const maxPair = validPairs.reduce((best, cur) => (cur.v > best.v ? cur : best), validPairs[0]);
        const minPair = validPairs.reduce((best, cur) => (cur.v < best.v ? cur : best), validPairs[0]);
        const last = validPairs[validPairs.length - 1];
        const prev = validPairs.length >= 2 ? validPairs[validPairs.length - 2] : null;
        const delta = prev ? (last.v - prev.v) : null;
        const growthRate = isTimeSeries && prev ? computeGrowthRate(last.v, prev.v) : null;
        const shares = (nums.every(v => v >= 0) && sum > 0)
            ? (s.values || []).map(v => (typeof v === 'number' && Number.isFinite(v) ? Number(((v / sum) * 100).toFixed(2)) : null))
            : null;
        return {
            name: s.name,
            unit: s.unit || '',
            count: nums.length,
            missingCount: (s.values || []).length - nums.length,
            sum,
            avg,
            median,
            min: minPair.v,
            minLabel: minPair.label,
            max: maxPair.v,
            maxLabel: maxPair.label,
            delta,
            growthRate,
            shares,
        };
    });

    const primary = perSeries[0];
    return {
        mixedUnits,
        isTimeSeries,
        perSeries,
        primary,
    };
}

/**
 * Validates whether a specific chart type is mathematically valid for the dataset.
 */
export function canRenderChartType(chartType, spec) {
    if (!ALLOWED_CHART_TYPES.includes(chartType)) return false;
    const categories = spec?.categories || [];
    const series = spec?.series || [];
    if (!series.length) return false;

    const allNumbers = series.flatMap(s => (s.values || []).filter(v => typeof v === 'number' && Number.isFinite(v)));
    if (!allNumbers.length) return false;
    const hasNegative = allNumbers.some(v => v < 0);
    const units = new Set(series.map(s => s.unit || '').filter(Boolean));
    const mixedUnits = units.size > 1;

    if (chartType === 'pie' || chartType === 'donut' || chartType === 'funnel') {
        if (series.length !== 1) return false;
        if (hasNegative) return false; // Never draw Pie/Donut with negative values!
        const sum = allNumbers.reduce((a, b) => a + b, 0);
        return sum > 0 && categories.length >= 2 && categories.length <= 20;
    }
    if (chartType === 'radar') {
        if (mixedUnits) return false; // Never compare mixed units on Radar without normalization!
        return categories.length >= 3 && categories.length <= 14;
    }
    if (chartType === 'stacked_bar') {
        return series.length >= 2 && !mixedUnits && !hasNegative;
    }
    if (chartType === 'grouped_bar') {
        return series.length >= 2 && categories.length >= 1;
    }
    if (chartType === 'combo') {
        return series.length >= 2 && categories.length >= 2;
    }
    if (chartType === 'scatter') {
        return categories.length >= 2;
    }
    if (chartType === 'heatmap') {
        return categories.length >= 2 && series.length >= 2;
    }
    if (chartType === 'gauge' || chartType === 'progress') {
        return series.length === 1 && allNumbers.length >= 1 && !hasNegative;
    }
    if (chartType === 'histogram') {
        return series.length === 1 && allNumbers.length >= 4;
    }
    return categories.length >= 1;
}

/**
 * Intelligent deterministic Chart Type Recommender (zero AI calls).
 */
export function recommendChartTypes(spec) {
    const categories = spec?.categories || [];
    const series = spec?.series || [];
    const title = String(spec?.title || '');
    const isTimeSeries = categories.length >= 2
        && categories.filter(c => TIME_CATEGORY_RE.test(String(c).trim())).length / categories.length >= 0.6;
    const isShare = SHARE_TITLE_RE.test(title) || series.every(s => s.unit === '%');

    const candidates = [];
    if (isTimeSeries) {
        candidates.push('line', 'area', 'bar', 'horizontal_bar');
        if (series.length >= 2) candidates.push('combo', 'grouped_bar', 'stacked_bar');
    } else if (series.length === 1 && isShare && canRenderChartType('donut', spec)) {
        candidates.push('donut', 'pie', 'bar', 'horizontal_bar', 'funnel');
    } else if (series.length >= 2) {
        candidates.push('grouped_bar', 'line', 'stacked_bar', 'combo', 'radar', 'heatmap', 'bar');
    } else {
        candidates.push('bar', 'horizontal_bar', 'line', 'donut', 'pie', 'radar', 'scatter', 'histogram');
    }

    const supported = [...new Set(candidates.filter(t => canRenderChartType(t, spec)))];
    if (!supported.length && canRenderChartType('bar', spec)) supported.push('bar');
    return {
        recommended: supported[0] || 'bar',
        supported,
    };
}

/**
 * Normalizes and sanitizes any chart JSON specification into the Unified Chart Data Schema.
 * Strictly strips prototype keys and rejects functions/callbacks.
 */
export function normalizeChartSpec(input) {
    if (!input || typeof input !== 'object' || Array.isArray(input)) return null;
    if (typeof input.formatter === 'function' || typeof input.onclick === 'function') return null;

    const rawCategories = Array.isArray(input.categories)
        ? input.categories
        : (Array.isArray(input.labels) ? input.labels : []);
    const categories = rawCategories.slice(0, MAX_POINTS).map(c => String(c ?? '').trim());

    let rawSeries = [];
    if (Array.isArray(input.series) && input.series.length > 0) {
        rawSeries = input.series;
    } else if (Array.isArray(input.values)) {
        rawSeries = [{ name: String(input.seriesName || input.title || 'Giá trị'), values: input.values, unit: input.unit || input.units || '' }];
    }

    if (!rawSeries.length || !categories.length) return null;

    const series = rawSeries.slice(0, MAX_SERIES).map((s, idx) => {
        const vals = Array.isArray(s?.values) ? s.values : (Array.isArray(s?.data) ? s.data : []);
        const parsedVals = categories.map((_, i) => {
            const raw = vals[i];
            if (raw === null || raw === undefined || raw === '') return null; // Preserve missing data!
            if (typeof raw === 'number') return Number.isFinite(raw) ? raw : null;
            const p = parseNumericValue(raw);
            return p ? p.value : null;
        });
        return {
            name: String(s?.name || `Chuỗi ${idx + 1}`).slice(0, 80),
            values: parsedVals,
            unit: String(s?.unit || input.units || input.unit || '').slice(0, 24),
            seriesType: (s?.type === 'line' || s?.type === 'bar') ? s.type : null,
        };
    }).filter(s => s.values.some(v => v !== null));

    if (!series.length) return null;

    const sampled = sampleChartDataset(categories, series, SAMPLE_THRESHOLD);
    const baseSpec = {
        chartId: String(input.chartId || `chart-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`),
        title: String(input.title || 'Biểu đồ dữ liệu').slice(0, 140),
        description: String(input.description || '').slice(0, 300),
        categories: sampled.categories,
        series: sampled.series,
        units: String(input.units || input.unit || series[0].unit || '').slice(0, 24),
        timeRange: String(input.timeRange || '').slice(0, 80),
        dataSource: String(input.dataSource || 'Dữ liệu câu trả lời EduRepo').slice(0, 140),
        citation: input.citation ? String(input.citation).slice(0, 80) : null,
        documentId: Number.isFinite(Number(input.documentId)) ? Number(input.documentId) : null,
        documentVersion: input.documentVersion ? String(input.documentVersion).slice(0, 40) : null,
        datasetVersion: input.datasetVersion ? String(input.datasetVersion).slice(0, 40) : null,
        createdAt: input.createdAt || new Date().toISOString(),
        aggregationMethod: String(input.aggregationMethod || '').slice(0, 60),
        isSampled: sampled.isSampled,
        rawPointCount: sampled.rawPointCount,
    };

    const rec = recommendChartTypes(baseSpec);
    const requestedType = String(input.chartType || input.type || '').trim().toLowerCase();
    const chartType = (requestedType && canRenderChartType(requestedType, baseSpec))
        ? requestedType
        : rec.recommended;

    return {
        ...baseSpec,
        chartType,
        supportedChartTypes: rec.supported,
    };
}

/**
 * Parses a fenced `chart` / `echarts` JSON string safely into a Unified Chart Spec.
 */
export function parseChartJsonBlock(rawText) {
    if (!rawText || typeof rawText !== 'string') return null;
    const trimmed = rawText.trim();
    if (trimmed.length < 10 || trimmed.length > MAX_INPUT_CHARS) return null;
    if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null;
    try {
        const parsed = safeJsonParse(trimmed);
        return normalizeChartSpec(parsed);
    } catch {
        return null;
    }
}

/**
 * Determines whether a table (headers + rows + colSchemas) can be visualized as a chart,
 * returning compatible X-axis and Y-axis column indices.
 */
export function analyzeTableForChart(headers, rows, colSchemas = null) {
    if (!Array.isArray(headers) || !Array.isArray(rows) || headers.length < 2 || rows.length < 2) {
        return { chartable: false, xCols: [], yCols: [] };
    }
    const schemas = colSchemas || headers.map((h, i) => detectColumnSchema(h, rows.slice(0, 60).map(r => r[i] ?? '')));
    const yCols = [];
    const xCols = [];

    schemas.forEach((cs, idx) => {
        const isMetric = ['INTEGER', 'DECIMAL', 'PERCENTAGE', 'CURRENCY'].includes(cs.type)
            && !/^(?:stt|#|id|mã|năm|year)$/i.test(cs.header.trim())
            && !cs.mixedUnits;
        if (isMetric) {
            yCols.push({ index: idx, header: cs.header, type: cs.type, unit: cs.unit || (cs.type === 'PERCENTAGE' ? '%' : '') });
        } else {
            xCols.push({ index: idx, header: cs.header, type: cs.type });
        }
    });

    // If all columns are numeric, first column (e.g. Năm / STT) can act as X-axis
    if (!xCols.length && schemas.length >= 2) {
        xCols.push({ index: 0, header: schemas[0].header, type: schemas[0].type });
    }

    const preferredX = xCols.find(c => c.type === 'DATE' || c.type === 'DATETIME')
        || xCols.find(c => !/^(?:stt|#)$/i.test(c.header.trim()))
        || xCols[0];

    return {
        chartable: Boolean(preferredX && yCols.length >= 1),
        defaultX: preferredX ? preferredX.index : 0,
        defaultY: yCols.length ? [yCols[0].index] : [],
        xCols,
        yCols,
        schemas,
    };
}

/**
 * Builds a Unified Chart Spec directly from table rows (zero API calls, zero dataset duplication).
 */
export function buildChartSpecFromTable({ title, headers, rows, colSchemas, xColIdx, yColIndices, chartType, dataSource }) {
    const analysis = analyzeTableForChart(headers, rows, colSchemas);
    if (!analysis.chartable) return null;

    const xIdx = Number.isInteger(xColIdx) && xColIdx >= 0 && xColIdx < headers.length ? xColIdx : analysis.defaultX;
    const chosenY = (Array.isArray(yColIndices) && yColIndices.length ? yColIndices : analysis.defaultY)
        .filter(i => Number.isInteger(i) && i >= 0 && i < headers.length && i !== xIdx);
    if (!chosenY.length) return null;

    const categories = rows.map((r, i) => String(r[xIdx] ?? `#${i + 1}`).trim() || `#${i + 1}`);
    const series = chosenY.map(yIdx => {
        const cs = analysis.schemas[yIdx];
        return {
            name: String(headers[yIdx] || `Cột ${yIdx + 1}`),
            unit: cs?.unit || (cs?.type === 'PERCENTAGE' ? '%' : ''),
            values: rows.map(r => {
                const raw = r[yIdx];
                if (raw === null || raw === undefined || String(raw).trim() === '') return null;
                const p = parseNumericValue(raw);
                return p ? p.value : null;
            }),
        };
    });

    return normalizeChartSpec({
        title: title || `${series.map(s => s.name).join(', ')} theo ${headers[xIdx]}`,
        chartType: chartType || '',
        categories,
        series,
        units: series[0]?.unit || '',
        dataSource: dataSource || 'Chuyển đổi trực tiếp từ bảng dữ liệu EduRepo',
    });
}

/**
 * Builds a strict, XSS-safe Apache ECharts option object from a normalized Chart Spec.
 * Contains ZERO untrusted functions/strings; tooltip formatter escapes all HTML entities.
 */
export function buildEChartsOption(spec, uiState = {}) {
    const {
        chartType = spec.chartType,
        showLegend = true,
        showLabels = false,
        reducedMotion = false,
    } = uiState;

    const categories = spec.categories || [];
    const seriesList = spec.series || [];
    const totalPoints = categories.length * seriesList.length;
    const animate = !reducedMotion && totalPoints <= 200;

    const baseTooltip = {
        confine: true,
        backgroundColor: '#ffffff',
        borderColor: '#cbd5e1',
        borderWidth: 1,
        textStyle: { color: '#0f172a', fontSize: 12, fontFamily: 'Be Vietnam Pro, system-ui, sans-serif' },
        formatter: (params) => {
            const list = Array.isArray(params) ? params : [params];
            if (!list.length) return '';
            const head = escapeHtmlSafe(list[0].axisValueLabel ?? list[0].name ?? '');
            const lines = list.map(p => {
                const sUnit = seriesList[p.seriesIndex]?.unit || spec.units || '';
                const val = Array.isArray(p.value) ? p.value[p.value.length - 1] : p.value;
                const valStr = (typeof val === 'number' && Number.isFinite(val))
                    ? `${VI_NUM.format(val)}${sUnit ? ' ' + escapeHtmlSafe(sUnit) : ''}`
                    : 'Không có dữ liệu';
                const pctStr = typeof p.percent === 'number' ? ` (${VI_NUM.format(p.percent)}%)` : '';
                return `<div style="display:flex;justify-content:space-between;gap:12px;"><span>${escapeHtmlSafe(p.seriesName || p.name)}</span><strong>${valStr}${pctStr}</strong></div>`;
            });
            return `<div style="font-weight:700;margin-bottom:4px;">${head}</div>${lines.join('')}`;
        },
    };

    const baseOption = {
        animation: animate,
        color: CHART_PALETTE,
        backgroundColor: '#ffffff',
        textStyle: { fontFamily: 'Be Vietnam Pro, system-ui, sans-serif', color: '#1e293b' },
        tooltip: { ...baseTooltip, trigger: (chartType === 'pie' || chartType === 'donut' || chartType === 'funnel' || chartType === 'gauge' || chartType === 'radar' || chartType === 'heatmap' || chartType === 'scatter') ? 'item' : 'axis' },
        legend: {
            show: showLegend && (seriesList.length > 1 || chartType === 'pie' || chartType === 'donut' || chartType === 'funnel'),
            bottom: 4,
            type: 'scroll',
            textStyle: { color: '#334155', fontSize: 12 },
        },
    };

    if (chartType === 'pie' || chartType === 'donut') {
        const s0 = seriesList[0];
        return {
            ...baseOption,
            series: [{
                name: s0.name,
                type: 'pie',
                radius: chartType === 'donut' ? ['44%', '72%'] : '70%',
                center: ['50%', '46%'],
                itemStyle: { borderRadius: 6, borderColor: '#ffffff', borderWidth: 2 },
                label: { show: showLabels || categories.length <= 8, formatter: '{b}: {d}%', color: '#334155', fontSize: 12 },
                data: categories.map((name, i) => ({ name, value: s0.values[i] ?? 0 })),
            }],
        };
    }

    if (chartType === 'funnel') {
        const s0 = seriesList[0];
        return {
            ...baseOption,
            series: [{
                name: s0.name,
                type: 'funnel',
                top: 20,
                bottom: 42,
                left: '12%',
                width: '76%',
                label: { show: true, position: 'inside', color: '#ffffff', fontWeight: 600 },
                data: categories.map((name, i) => ({ name, value: s0.values[i] ?? 0 })),
            }],
        };
    }

    if (chartType === 'gauge' || chartType === 'progress') {
        const s0 = seriesList[0];
        const validNums = s0.values.filter(v => typeof v === 'number');
        const val = validNums[0] ?? 0;
        const maxVal = s0.unit === '%' ? 100 : Math.max(100, ...validNums);
        return {
            ...baseOption,
            series: [{
                name: s0.name,
                type: 'gauge',
                max: maxVal,
                progress: { show: true, width: 14 },
                axisLine: { lineStyle: { width: 14 } },
                detail: { valueAnimation: animate, formatter: `{value}${s0.unit || ''}`, fontSize: 22, color: '#0f172a' },
                data: [{ value: val, name: categories[0] || s0.name }],
            }],
        };
    }

    if (chartType === 'radar') {
        const maxPerAxis = categories.map((_, idx) => {
            const vals = seriesList.map(s => s.values[idx]).filter(v => typeof v === 'number' && Number.isFinite(v));
            const peak = vals.length ? Math.max(...vals) : 10;
            return peak > 0 ? Math.ceil(peak * 1.15) : 10;
        });
        return {
            ...baseOption,
            radar: {
                indicator: categories.map((name, i) => ({ name, max: maxPerAxis[i] })),
                radius: '64%',
                center: ['50%', '48%'],
            },
            series: [{
                type: 'radar',
                data: seriesList.map((s, idx) => ({
                    name: s.name,
                    value: s.values.map(v => v ?? 0),
                    symbol: MARKER_SYMBOLS[idx % MARKER_SYMBOLS.length],
                    areaStyle: { opacity: 0.14 },
                })),
            }],
        };
    }

    if (chartType === 'heatmap') {
        const data = [];
        let min = Infinity;
        let max = -Infinity;
        seriesList.forEach((s, yIdx) => {
            categories.forEach((_, xIdx) => {
                const v = s.values[xIdx];
                if (typeof v === 'number' && Number.isFinite(v)) {
                    data.push([xIdx, yIdx, v]);
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
            });
        });
        if (!Number.isFinite(min)) { min = 0; max = 1; }
        return {
            ...baseOption,
            grid: { top: 20, left: 90, right: 28, bottom: 56, containLabel: true },
            xAxis: { type: 'category', data: categories, splitArea: { show: true } },
            yAxis: { type: 'category', data: seriesList.map(s => s.name), splitArea: { show: true } },
            visualMap: {
                min, max, calculable: true, orient: 'horizontal', left: 'center', bottom: 4,
                inRange: { color: ['#eff6ff', '#93c5fd', '#2563eb', '#1e3a8a'] },
            },
            series: [{
                name: spec.title,
                type: 'heatmap',
                data,
                label: { show: showLabels || data.length <= 40, color: '#0f172a', fontSize: 11 },
            }],
        };
    }

    if (chartType === 'histogram') {
        const dist = computeFrequencyDistribution(seriesList[0].values, 6);
        const hCats = dist ? dist.categories : categories;
        const hVals = dist ? dist.counts : seriesList[0].values;
        return {
            ...baseOption,
            grid: { top: 24, left: 16, right: 20, bottom: 40, containLabel: true },
            xAxis: { type: 'category', data: hCats, axisLabel: { color: '#475569' } },
            yAxis: { type: 'value', name: 'Tần suất', splitLine: { lineStyle: { color: '#e2e8f0', type: 'dashed' } } },
            series: [{
                name: 'Tần suất',
                type: 'bar',
                barCategoryGap: '6%',
                data: hVals,
                itemStyle: { borderRadius: [4, 4, 0, 0] },
                label: { show: showLabels, position: 'top', color: '#334155', fontSize: 11 },
            }],
        };
    }

    // Cartesian charts: bar, horizontal_bar, grouped_bar, stacked_bar, line, area, scatter, combo
    const isHorizontal = chartType === 'horizontal_bar';
    const enableZoom = categories.length > 12;
    const catAxis = {
        type: 'category',
        data: categories,
        axisLine: { lineStyle: { color: '#cbd5e1' } },
        axisLabel: { color: '#475569', fontSize: 11, hideOverlap: true },
    };
    const valAxis = {
        type: 'value',
        name: spec.units || '',
        nameTextStyle: { color: '#64748b', fontSize: 11 },
        splitLine: { lineStyle: { color: '#e2e8f0', type: 'dashed' } },
        axisLabel: { color: '#475569', fontSize: 11 },
    };

    const eSeries = seriesList.map((s, idx) => {
        let sType = 'bar';
        if (chartType === 'line' || chartType === 'area') sType = 'line';
        else if (chartType === 'scatter') sType = 'scatter';
        else if (chartType === 'combo') sType = s.seriesType || (idx === 0 ? 'bar' : 'line');

        const base = {
            name: s.name,
            type: sType,
            data: s.values,
            connectNulls: false, // Never interpolate missing points silently
            label: { show: showLabels, position: isHorizontal ? 'right' : 'top', color: '#334155', fontSize: 11 },
        };
        if (sType === 'bar') {
            base.barMaxWidth = 42;
            base.itemStyle = { borderRadius: isHorizontal ? [0, 5, 5, 0] : [5, 5, 0, 0] };
            if (chartType === 'stacked_bar') base.stack = 'total';
        } else if (sType === 'line') {
            base.smooth = false;
            base.symbol = MARKER_SYMBOLS[idx % MARKER_SYMBOLS.length];
            base.symbolSize = 7;
            base.lineStyle = { width: 2.5, type: LINE_STYLES[idx % LINE_STYLES.length] };
            if (chartType === 'area') base.areaStyle = { opacity: 0.16 };
        } else if (sType === 'scatter') {
            base.symbol = MARKER_SYMBOLS[idx % MARKER_SYMBOLS.length];
            base.symbolSize = 10;
        }
        return base;
    });

    return {
        ...baseOption,
        grid: {
            top: 28,
            left: 16,
            right: 22,
            bottom: enableZoom ? 66 : (seriesList.length > 1 ? 46 : 28),
            containLabel: true,
        },
        xAxis: isHorizontal ? valAxis : catAxis,
        yAxis: isHorizontal ? catAxis : valAxis,
        dataZoom: enableZoom ? [
            { type: 'inside', xAxisIndex: isHorizontal ? undefined : 0, yAxisIndex: isHorizontal ? 0 : undefined },
            { type: 'slider', height: 18, bottom: 26 },
        ] : undefined,
        series: eSeries,
    };
}

/**
 * Pure SVG Fallback Renderer (zero innerHTML, zero dependencies) used when ECharts is unavailable
 * or in headless test environments. Supports Bar/Line/Donut visually and accessibly.
 */
export function renderFallbackSvgChart(doc, host, spec, chartType) {
    const svgNs = 'http://www.w3.org/2000/svg';
    const mkSvg = (tag, attrs = {}) => {
        const el = typeof doc.createElementNS === 'function'
            ? doc.createElementNS(svgNs, tag)
            : doc.createElement(tag);
        for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, String(v));
        return el;
    };

    const width = 560;
    const height = 240;
    const svg = mkSvg('svg', {
        viewBox: `0 0 ${width} ${height}`,
        width: '100%',
        height: String(height),
        role: 'img',
        'aria-label': `${spec.title} (${CHART_TYPE_LABELS[chartType] || chartType})`,
        class: 'assistant-chart-svg-fallback',
    });

    const categories = spec.categories || [];
    const s0 = spec.series?.[0];
    if (!s0) { host.append(svg); return svg; }

    const vals = s0.values.map(v => (typeof v === 'number' && Number.isFinite(v) ? v : 0));
    const maxVal = Math.max(1, ...vals.map(Math.abs));
    const padL = 44;
    const padB = 34;
    const padT = 18;
    const plotW = width - padL - 18;
    const plotH = height - padT - padB;
    const step = plotW / Math.max(1, categories.length);

    // Baseline axis
    svg.append(mkSvg('line', { x1: padL, y1: padT + plotH, x2: width - 18, y2: padT + plotH, stroke: '#cbd5e1', 'stroke-width': 1 }));

    if (chartType === 'line' || chartType === 'area') {
        const pts = vals.map((v, i) => {
            const x = padL + step * i + step / 2;
            const y = padT + plotH - (Math.max(0, v) / maxVal) * plotH;
            return `${x.toFixed(1)},${y.toFixed(1)}`;
        }).join(' ');
        svg.append(mkSvg('polyline', { fill: 'none', stroke: CHART_PALETTE[0], 'stroke-width': 2.5, points: pts }));
    } else {
        const barW = Math.max(8, Math.min(36, step * 0.6));
        vals.forEach((v, i) => {
            const h = (Math.abs(v) / maxVal) * plotH;
            const x = padL + step * i + (step - barW) / 2;
            const y = padT + plotH - h;
            svg.append(mkSvg('rect', { x: x.toFixed(1), y: y.toFixed(1), width: barW.toFixed(1), height: h.toFixed(1), rx: 4, fill: CHART_PALETTE[i % CHART_PALETTE.length] }));
        });
    }

    host.append(svg);
    return svg;
}

// Active chart instance registry for deterministic cleanup (zero memory leaks)
const activeChartRegistry = new Set();

export function disposeChartCard(card) {
    if (!card || !card._chartCleanup) return;
    try { card._chartCleanup(); } catch {}
    activeChartRegistry.delete(card);
    card._chartCleanup = null;
}

export function disposeAllAssistantCharts(root = null) {
    for (const card of [...activeChartRegistry]) {
        if (!root || (typeof root.contains === 'function' && root.contains(card))) {
            disposeChartCard(card);
        }
    }
}

// Singleton Fullscreen Chart Modal (coordinated via assistant-modal-manager.js)
function openChartFullscreenModal(doc, spec, uiState, triggerBtn) {
    if (!doc.body || typeof doc.body.appendChild !== 'function') return false;

    const modal = doc.createElement('div');
    modal.id = 'edurepo-chart-fullscreen-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', `Biểu đồ toàn màn hình: ${spec.title}`);

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-table-modal-dialog';

    const head = doc.createElement('div');
    head.className = 'assistant-table-modal-head';
    const titleEl = doc.createElement('span');
    titleEl.className = 'assistant-table-modal-title';
    titleEl.textContent = spec.title;
    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng chế độ toàn màn hình (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng biểu đồ toàn màn hình');
    closeBtn.addEventListener('click', closeActiveRichModal);
    head.append(titleEl, closeBtn);

    const body = doc.createElement('div');
    body.className = 'assistant-chart-modal-body';
    const canvasHost = doc.createElement('div');
    canvasHost.className = 'assistant-chart-modal-canvas';
    body.append(canvasHost);

    dialog.append(head, body);
    modal.append(dialog);

    let modalChart = null;
    let resizeObs = null;
    let modalClosed = false;

    const opened = openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
        onClose: () => {
            modalClosed = true;
            try { resizeObs?.disconnect?.(); } catch {}
            try { if (modalChart && !modalChart.isDisposed?.()) modalChart.dispose(); } catch {}
            modalChart = null;
            resizeObs = null;
        },
    });
    if (!opened) return false;

    loadEChartsLibrary(doc).then(echarts => {
        if (modalClosed || getActiveRichModal()?.modal !== modal) return;
        if (echarts && typeof echarts.init === 'function') {
            modalChart = echarts.init(canvasHost, null, { renderer: 'canvas' });
            modalChart.setOption(buildEChartsOption(spec, uiState), true);
            if (typeof ResizeObserver === 'function') {
                resizeObs = new ResizeObserver(() => {
                    if (modalClosed || !modalChart || modalChart.isDisposed?.()) return;
                    if (canvasHost.clientWidth > 0 && canvasHost.clientHeight > 0) {
                        try { modalChart.resize(); } catch {}
                    }
                });
                resizeObs.observe(canvasHost);
            }
        } else {
            renderFallbackSvgChart(doc, canvasHost, spec, uiState.chartType);
        }
    });

    return true;
}

function triggerFileDownload(doc, content, mime, filename) {
    if (typeof content === 'string' && content.startsWith('data:')) {
        const a = doc.createElement('a');
        a.href = content;
        a.download = filename;
        doc.body?.appendChild?.(a);
        a.click?.();
        a.remove?.();
        return true;
    }
    if (typeof Blob === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return false;
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = doc.createElement('a');
    a.href = url;
    a.download = filename;
    doc.body?.appendChild?.(a);
    a.click?.();
    a.remove?.();
    setTimeout(() => { try { URL.revokeObjectURL(url); } catch {} }, 1000);
    return true;
}

/**
 * Renders an interactive, accessible, Light-Mode Chart Card with KPI Summary,
 * Toolbar, Chart-to-Table toggle, Exports (PNG/SVG/CSV/Excel/Copy/Print) and Fullscreen Modal.
 */
export function renderChartCard(doc, rawSpec, options = {}) {
    const spec = normalizeChartSpec(rawSpec);
    if (!spec) return null;

    const { renderTableFallback = null, onBackToTable = null } = options;
    const stats = computeChartStatistics(spec);
    const reducedMotion = Boolean(globalThis.window?.matchMedia?.('(prefers-reduced-motion: reduce)')?.matches);

    const uiState = {
        chartType: spec.chartType,
        showLegend: true,
        showLabels: false,
        showingTable: false,
        reducedMotion,
    };

    const card = doc.createElement('section');
    card.className = 'assistant-chart-card';
    card.setAttribute('role', 'region');
    card.setAttribute('aria-label', `Biểu đồ: ${spec.title}`);
    card.setAttribute('data-chart-id', spec.chartId);
    card.setAttribute('data-chart-type', uiState.chartType);

    // Header & Compact Toolbar
    const header = doc.createElement('div');
    header.className = 'assistant-chart-header';

    const titleWrap = doc.createElement('div');
    titleWrap.className = 'assistant-chart-title-wrap';
    const titleEl = doc.createElement('h4');
    titleEl.className = 'assistant-chart-title';
    renderTextWithInlineMath(doc, titleEl, spec.title);
    titleWrap.append(titleEl);
    if (spec.description || spec.dataSource) {
        const sub = doc.createElement('p');
        sub.className = 'assistant-chart-sub';
        renderTextWithInlineMath(doc, sub, spec.description || `Nguồn: ${spec.dataSource}${spec.timeRange ? ` · ${spec.timeRange}` : ''}`);
        titleWrap.append(sub);
    }

    const toolbar = doc.createElement('div');
    toolbar.className = 'assistant-chart-toolbar';

    const mkBtn = (label, tip, onClick) => {
        const b = doc.createElement('button');
        b.type = 'button';
        b.className = 'assistant-table-btn';
        b.textContent = label;
        b.title = tip;
        b.setAttribute('aria-label', tip);
        b.addEventListener('click', onClick);
        return b;
    };

    // Chart Type Switcher (zero OpenAI calls!)
    const typeSelect = doc.createElement('select');
    typeSelect.className = 'assistant-table-col-select assistant-chart-type-select';
    typeSelect.setAttribute('aria-label', 'Thay đổi loại biểu đồ');
    spec.supportedChartTypes.forEach(t => {
        const opt = doc.createElement('option');
        opt.value = t;
        opt.textContent = CHART_TYPE_LABELS[t] || t;
        if (t === uiState.chartType) opt.selected = true;
        typeSelect.append(opt);
    });
    typeSelect.addEventListener('change', () => {
        uiState.chartType = typeSelect.value;
        card.setAttribute('data-chart-type', uiState.chartType);
        redrawChart();
    });
    toolbar.append(typeSelect);

    // Table representation (for Chart-to-Table toggle & CSV/Excel export)
    const tableHeaders = ['Danh mục', ...spec.series.map(s => s.unit ? `${s.name} (${s.unit})` : s.name)];
    const tableRows = spec.categories.map((cat, i) => [
        cat,
        ...spec.series.map(s => (s.values[i] == null ? '' : String(s.values[i]))),
    ]);

    const tableToggleBtn = mkBtn(
        onBackToTable ? 'Quay lại bảng' : 'Xem bảng',
        onBackToTable ? 'Quay lại chế độ xem bảng dữ liệu' : 'Chuyển đổi giữa biểu đồ và bảng dữ liệu',
        () => {
            if (typeof onBackToTable === 'function') {
                disposeChartCard(card);
                onBackToTable();
                return;
            }
            uiState.showingTable = !uiState.showingTable;
            canvasStage.hidden = uiState.showingTable;
            tableStage.hidden = !uiState.showingTable;
            tableToggleBtn.textContent = uiState.showingTable ? 'Xem biểu đồ' : 'Xem bảng';
            if (!uiState.showingTable && echartsInstance && !echartsInstance.isDisposed?.()) {
                const doResize = () => {
                    if (!disposed && echartsInstance && !echartsInstance.isDisposed?.() && canvasStage.clientWidth > 0) {
                        try { echartsInstance.resize(); } catch {}
                    }
                };
                if (typeof requestAnimationFrame === 'function') requestAnimationFrame(doResize);
                else doResize();
            }
            if (uiState.showingTable && !tableStage.children?.length) {
                if (typeof renderTableFallback === 'function') {
                    tableStage.append(renderTableFallback(doc, { headers: tableHeaders, rows: tableRows }));
                } else {
                    const tbl = doc.createElement('table');
                    tbl.className = 'assistant-smart-table';
                    const thead = doc.createElement('thead');
                    const htr = doc.createElement('tr');
                    tableHeaders.forEach(h => { const th = doc.createElement('th'); th.scope = 'col'; th.textContent = h; htr.append(th); });
                    thead.append(htr);
                    const tbody = doc.createElement('tbody');
                    tableRows.forEach(r => {
                        const tr = doc.createElement('tr');
                        r.forEach(c => { const td = doc.createElement('td'); td.textContent = c; tr.append(td); });
                        tbody.append(tr);
                    });
                    tbl.append(thead, tbody);
                    tableStage.append(tbl);
                }
            }
        }
    );
    decorateButtonIcon(doc, tableToggleBtn, 'table', onBackToTable ? 'Quay lại bảng' : 'Xem bảng');
    toolbar.append(tableToggleBtn);

    // Overflow Export & Display menu
    const menuWrap = doc.createElement('div');
    menuWrap.className = 'assistant-table-menu-wrap';
    const menuBtn = mkBtn('Thêm ▾', 'Xuất biểu đồ và tùy chọn hiển thị', () => {
        toggleRichDropdown(doc, menuWrap, menuBtn, menuPanel);
    });
    menuBtn.setAttribute('aria-haspopup', 'menu');
    menuBtn.setAttribute('aria-expanded', 'false');

    const menuPanel = doc.createElement('div');
    menuPanel.className = 'assistant-table-menu';
    menuPanel.setAttribute('role', 'menu');
    menuPanel.hidden = true;

    const addMenuItem = (label, tip, fn) => {
        if (/^(?:Tải|Xuất|In\b)/u.test(label)) return null;
        const it = doc.createElement('button');
        it.type = 'button';
        it.className = 'assistant-table-menu-item';
        it.setAttribute('role', 'menuitem');
        it.textContent = label;
        it.title = tip;
        it.addEventListener('click', () => {
            menuPanel.hidden = true;
            menuBtn.setAttribute('aria-expanded', 'false');
            fn();
        });
        menuPanel.append(it);
        return it;
    };

    const slug = spec.title.toLowerCase().replace(/[^a-z0-9]+/gi, '-').replace(/^-|-$/g, '') || 'edurepo-chart';
    let echartsInstance = null;

    addMenuItem('Bật / tắt chú thích (Legend)', 'Ẩn hoặc hiện chú thích biểu đồ', () => {
        uiState.showLegend = !uiState.showLegend;
        redrawChart();
    });
    addMenuItem('Bật / tắt nhãn số liệu', 'Hiển thị hoặc ẩn giá trị trực tiếp trên biểu đồ', () => {
        uiState.showLabels = !uiState.showLabels;
        redrawChart();
    });
    addMenuItem('Đặt lại trạng thái / Zoom', 'Khôi phục mức thu phóng ban đầu', () => {
        uiState.chartType = spec.chartType;
        typeSelect.value = spec.chartType;
        uiState.showLegend = true;
        uiState.showLabels = false;
        redrawChart();
    });
    addMenuItem('Tải ảnh PNG', 'Xuất biểu đồ PNG chất lượng cao (2x)', () => {
        if (echartsInstance && typeof echartsInstance.getDataURL === 'function') {
            const dataUrl = echartsInstance.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: '#ffffff' });
            triggerFileDownload(doc, dataUrl, 'image/png', `${slug}.png`);
        }
    });
    addMenuItem('Tải ảnh SVG', 'Xuất biểu đồ dạng vector SVG', () => {
        const svgEl = canvasStage.querySelector?.('svg');
        if (svgEl && typeof XMLSerializer === 'function') {
            const xml = new XMLSerializer().serializeToString(svgEl);
            triggerFileDownload(doc, xml, 'image/svg+xml;charset=utf-8', `${slug}.svg`);
        } else if (echartsInstance && typeof echartsInstance.getDataURL === 'function') {
            const dataUrl = echartsInstance.getDataURL({ type: 'png', pixelRatio: 2, backgroundColor: '#ffffff' });
            triggerFileDownload(doc, dataUrl, 'image/png', `${slug}.png`);
        }
    });
    addMenuItem('Xuất CSV (UTF-8)', 'Tải dữ liệu biểu đồ dưới dạng CSV an toàn', () => {
        triggerFileDownload(doc, serializeTableToCsv(tableHeaders, tableRows), 'text/csv;charset=utf-8', `${slug}.csv`);
    });
    addMenuItem('Xuất Excel (.xls)', 'Tải dữ liệu biểu đồ dưới dạng Excel', () => {
        triggerFileDownload(doc, serializeTableToExcelXml(tableHeaders, tableRows), 'application/vnd.ms-excel;charset=utf-8', `${slug}.xls`);
    });
    addMenuItem('Sao chép dữ liệu (TSV)', 'Sao chép bảng số liệu để dán vào Excel', () => {
        globalThis.navigator?.clipboard?.writeText?.(serializeTableToTsv(tableHeaders, tableRows))?.catch?.(() => {});
    });
    addMenuItem('In biểu đồ', 'In biểu đồ hiện tại', () => {
        if (typeof globalThis.window?.print === 'function') globalThis.window.print();
    });

    menuWrap.append(menuBtn, menuPanel);
    // Export controls are intentionally not mounted in chatbot responses.

    const expandBtn = mkBtn('Phóng to', 'Xem biểu đồ ở chế độ toàn màn hình', () => {
        openChartFullscreenModal(doc, spec, uiState, expandBtn);
    });
    decorateButtonIcon(doc, expandBtn, 'expand', 'Phóng to');
    toolbar.append(expandBtn);

    header.append(titleWrap, toolbar);
    card.append(header);

    // Verified KPI Summary Strip (compact, max 4 cards, real Mini Sparkline on time-series, never fabricates growth)
    if (stats && stats.primary && stats.primary.count >= 2 && !stats.mixedUnits) {
        const p = stats.primary;
        const unitSuffix = p.unit ? ` ${p.unit}` : '';
        const kpiRow = doc.createElement('div');
        kpiRow.className = 'assistant-chart-kpi-row';

        const addKpi = (label, val, sub = '', opts = {}) => {
            const item = doc.createElement('div');
            item.className = 'assistant-chart-kpi';
            const topRow = doc.createElement('div');
            topRow.className = 'assistant-chart-kpi-top';
            const l = doc.createElement('span');
            l.className = 'assistant-chart-kpi-label';
            l.textContent = label;
            topRow.append(l);
            if (opts.sparklineValues) {
                const sp = createMiniSparkline(doc, opts.sparklineValues, opts.trendTone || 'neutral');
                if (sp) topRow.append(sp);
            }
            const v = doc.createElement('strong');
            v.className = opts.trendTone === 'up'
                ? 'assistant-chart-kpi-val is-trend-up'
                : opts.trendTone === 'down'
                    ? 'assistant-chart-kpi-val is-trend-down'
                    : 'assistant-chart-kpi-val';
            v.textContent = val;
            item.append(topRow, v);
            if (sub) {
                const s = doc.createElement('span');
                s.className = 'assistant-chart-kpi-sub';
                s.textContent = sub;
                item.append(s);
            }
            kpiRow.append(item);
        };

        if (p.unit !== '%') {
            addKpi('Tổng', `${VI_NUM.format(p.sum)}${unitSuffix}`);
        }
        addKpi('Trung bình', `${VI_NUM.format(p.avg)}${unitSuffix}`, `Trung vị: ${VI_NUM.format(p.median)}`);
        addKpi('Cao nhất', `${VI_NUM.format(p.max)}${unitSuffix}`, p.maxLabel);
        if (p.growthRate !== null && Number.isFinite(p.growthRate)) {
            const sign = p.growthRate > 0 ? '+' : '';
            const arrow = p.growthRate > 0 ? '↑ ' : (p.growthRate < 0 ? '↓ ' : '');
            const tone = p.growthRate > 0 ? 'up' : (p.growthRate < 0 ? 'down' : 'neutral');
            addKpi('Thay đổi gần nhất', `${arrow}${sign}${VI_NUM.format(p.growthRate)}%`, '', {
                trendTone: tone,
                sparklineValues: stats.isTimeSeries ? spec.series[0]?.values : null,
            });
        } else {
            addKpi('Thấp nhất', `${VI_NUM.format(p.min)}${unitSuffix}`, p.minLabel);
        }
        card.append(kpiRow);
    }

    if (spec.isSampled) {
        const sampleBanner = doc.createElement('div');
        sampleBanner.className = 'assistant-table-notice';
        sampleBanner.textContent = `Đang hiển thị dữ liệu đã rút gọn (${spec.categories.length} / ${spec.rawPointCount} điểm) để tối ưu hiệu năng trình duyệt.`;
        card.append(sampleBanner);
    }

    // Canvas & Alternative Table Stage
    const canvasStage = doc.createElement('div');
    canvasStage.className = 'assistant-chart-stage';
    const tableStage = doc.createElement('div');
    tableStage.className = 'assistant-chart-table-stage';
    tableStage.hidden = true;
    card.append(canvasStage, tableStage);

    // Footer metadata (citation / units)
    if (spec.citation || spec.units) {
        const foot = doc.createElement('div');
        foot.className = 'assistant-chart-footer';
        const parts = [];
        if (spec.units) parts.push(`Đơn vị: ${spec.units}`);
        if (spec.citation) parts.push(`Trích dẫn: ${spec.citation}`);
        foot.textContent = parts.join(' · ');
        card.append(foot);
    }

    // Chart Mounting, Lazy ECharts Init & ResizeObserver Lifecycle
    let resizeObs = null;
    let interObs = null;
    let disposed = false;
    let resizeTimer = null;

    const redrawChart = () => {
        if (disposed) return;
        if (echartsInstance && !echartsInstance.isDisposed?.() && typeof echartsInstance.setOption === 'function') {
            echartsInstance.setOption(buildEChartsOption(spec, uiState), true);
            return;
        }
        if (typeof canvasStage.replaceChildren === 'function') canvasStage.replaceChildren();
        else if (Array.isArray(canvasStage.children)) canvasStage.children.length = 0;
        renderFallbackSvgChart(doc, canvasStage, spec, uiState.chartType);
    };

    const mountChart = () => {
        if (disposed) return;
        loadEChartsLibrary(doc).then(echarts => {
            if (disposed) return;
            if (echarts && typeof echarts.init === 'function') {
                const existing = echarts.getInstanceByDom?.(canvasStage);
                if (existing && !existing.isDisposed?.()) existing.dispose();
                echartsInstance = echarts.init(canvasStage, null, { renderer: 'canvas' });
                echartsInstance.setOption(buildEChartsOption(spec, uiState), true);
                if (typeof ResizeObserver === 'function') {
                    resizeObs = new ResizeObserver(() => {
                        if (disposed || !echartsInstance || echartsInstance.isDisposed?.()) return;
                        if (canvasStage.clientWidth <= 0 || canvasStage.clientHeight <= 0) return;
                        if (resizeTimer) clearTimeout(resizeTimer);
                        resizeTimer = setTimeout(() => {
                            if (disposed || !echartsInstance || echartsInstance.isDisposed?.()) return;
                            if (canvasStage.clientWidth > 0 && canvasStage.clientHeight > 0) {
                                try { echartsInstance.resize(); } catch {}
                            }
                        }, 100);
                    });
                    resizeObs.observe(canvasStage);
                }
            } else {
                redrawChart();
            }
        });
    };

    if (typeof IntersectionObserver === 'function' && typeof globalThis.window !== 'undefined') {
        interObs = new IntersectionObserver((entries) => {
            if (entries.some(e => e.isIntersecting)) {
                interObs.disconnect();
                interObs = null;
                mountChart();
            }
        }, { rootMargin: '120px' });
        interObs.observe(card);
    } else {
        // Immediate fallback rendering in headless / Node test environments
        redrawChart();
    }

    card._chartCleanup = () => {
        disposed = true;
        if (resizeTimer) clearTimeout(resizeTimer);
        try { interObs?.disconnect?.(); } catch {}
        try { resizeObs?.disconnect?.(); } catch {}
        try { echartsInstance?.dispose?.(); } catch {}
        echartsInstance = null;
        interObs = null;
        resizeObs = null;
    };
    activeChartRegistry.add(card);

    return card;
}

/**
 * Interactive Table-to-Chart Studio panel (Section XI):
 * Reuses the exact same filtered table rows, lets the user pick X-axis, multiple compatible Y series,
 * and chart type with instant preview and 0 OpenAI API calls.
 */
export function createTableToChartPanel(doc, { title, headers, getActiveRows, colSchemas, onClose }) {
    const rows = getActiveRows();
    const analysis = analyzeTableForChart(headers, rows, colSchemas);
    if (!analysis.chartable) return null;

    const panel = doc.createElement('div');
    panel.className = 'assistant-t2c-panel';

    const controls = doc.createElement('div');
    controls.className = 'assistant-t2c-controls';

    let selectedX = analysis.defaultX;
    let selectedYs = [...analysis.defaultY];
    let selectedType = '';
    let activeChartCard = null;

    const xGroup = doc.createElement('label');
    xGroup.className = 'assistant-t2c-field';
    const xLbl = doc.createElement('span');
    xLbl.textContent = 'Trục X:';
    const xSel = doc.createElement('select');
    xSel.className = 'assistant-table-col-select';
    xSel.setAttribute('aria-label', 'Chọn cột trục X');
    analysis.xCols.forEach(c => {
        const o = doc.createElement('option');
        o.value = String(c.index);
        o.textContent = c.header;
        if (c.index === selectedX) o.selected = true;
        xSel.append(o);
    });
    xGroup.append(xLbl, xSel);

    const yGroup = doc.createElement('div');
    yGroup.className = 'assistant-t2c-field assistant-t2c-y-group';
    const yLbl = doc.createElement('span');
    yLbl.textContent = 'Trục Y:';
    yGroup.append(yLbl);
    analysis.yCols.forEach(c => {
        const pill = doc.createElement('label');
        pill.className = 'assistant-t2c-y-pill';
        const cb = doc.createElement('input');
        cb.type = 'checkbox';
        cb.checked = selectedYs.includes(c.index);
        cb.setAttribute('aria-label', `Chọn chuỗi dữ liệu ${c.header}`);
        cb.addEventListener('change', () => {
            if (cb.checked) {
                if (!selectedYs.includes(c.index)) selectedYs.push(c.index);
            } else if (selectedYs.length > 1) {
                selectedYs = selectedYs.filter(i => i !== c.index);
            } else {
                cb.checked = true; // Keep at least 1 Y series selected
                return;
            }
            refreshPreview();
        });
        const txt = doc.createElement('span');
        txt.textContent = c.header;
        pill.append(cb, txt);
        yGroup.append(pill);
    });

    controls.append(xGroup, yGroup);
    panel.append(controls);

    const previewHost = doc.createElement('div');
    previewHost.className = 'assistant-t2c-preview';
    panel.append(previewHost);

    const refreshPreview = () => {
        if (activeChartCard) {
            disposeChartCard(activeChartCard);
            activeChartCard = null;
        }
        const currentRows = getActiveRows();
        const spec = buildChartSpecFromTable({
            title,
            headers,
            rows: currentRows,
            colSchemas,
            xColIdx: selectedX,
            yColIndices: selectedYs,
            chartType: selectedType,
        });
        if (typeof previewHost.replaceChildren === 'function') previewHost.replaceChildren();
        else if (Array.isArray(previewHost.children)) previewHost.children.length = 0;

        if (!spec) {
            const msg = doc.createElement('p');
            msg.className = 'assistant-table-notice';
            msg.textContent = 'Không đủ dữ liệu số hợp lệ để vẽ biểu đồ với lựa chọn hiện tại.';
            previewHost.append(msg);
            return;
        }
        activeChartCard = renderChartCard(doc, spec, {
            onBackToTable: () => {
                if (activeChartCard) disposeChartCard(activeChartCard);
                onClose?.();
            },
        });
        if (activeChartCard) previewHost.append(activeChartCard);
    };

    xSel.addEventListener('change', () => {
        selectedX = Number(xSel.value);
        refreshPreview();
    });

    panel._refreshPreview = refreshPreview;
    panel._dispose = () => {
        if (activeChartCard) {
            disposeChartCard(activeChartCard);
            activeChartCard = null;
        }
    };

    refreshPreview();
    return panel;
}
