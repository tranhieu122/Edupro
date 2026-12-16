/**
 * EduRepo Advanced Table Rendering Engine 2.0 (Zero-API · Light Mode · XSS-Safe).
 * 100% client-side Vanilla JS · 0 OpenAI API calls · 0 external table libraries.
 *
 * Pipeline:
 * 1. Automatic Table Recognition (Markdown, Safe HTML Table, JSON Array, Structured JSON, CSV, TSV, Structured List)
 * 2. Row/Column Normalization & Security Hardening (DoS limits, Prototype Pollution guard, CSV Formula Injection guard)
 * 3. Smart Data Type Detection (13 types, leading-zero ID preservation, unit isolation, ambiguous-date guard)
 * 4. Smart Locale Formatting & Conditional Formatting (semantic badges + icons, progress bars, safe min/max)
 * 5. Table Calculation Engine (sum, avg, median, min, max, range, count — scope-aware: full / filtered / page)
 * 6. Interactive UI: Vietnamese diacritic-insensitive search + column scope + safe <mark> highlight,
 *    3-state sorting (asc -> desc -> original), multi-condition filters, compact toolbar + export menu,
 *    singleton Fullscreen Modal with focus & scroll restore, sticky header & optional sticky first column,
 *    adaptive pagination for 50–1,000+ rows, and streaming-safe Markdown table handling.
 */

import { decorateButtonIcon, flashCopyFeedback } from './assistant-ui-icons.js';
import { bindImeSafeInput, closeActiveRichModal, getActiveRichModal, openManagedRichModal, toggleRichDropdown } from './assistant-modal-manager.js';

const MAX_ROWS = 5000;
const MAX_COLS = 40;
const MAX_INPUT_CHARS = 500_000;
const FORBIDDEN_KEYS = new Set(['__proto__', 'prototype', 'constructor']);

const NARROW_COL_RE = /^(?:stt|#|id|mã|tuần|tháng|ngày|năm|kỳ|học kỳ|phiên bản|version|step|bước|hạng|rank|tín chỉ|tc|sl)$/i;
const ID_OR_NON_SUM_COL_RE = /^(?:stt|#|id|mã|mã số|mã sv|mssv|sđt|điện thoại|phone|năm|year|tuần|tháng|kỳ|hạng|rank|version|phiên bản)$/i;
const NUMERIC_COL_RE = /(?:số lượng|lượt xem|lượt tải|điểm|tỷ lệ|phần trăm|%|chi phí|giá|tiền|dung lượng|kích thước|thời lượng|thời gian|ms|mb|gb|kb|usd|vnd|count|total|score|rate|latency|ram|cpu|token|tiến độ|progress)/i;
const WIDE_COL_RE = /(?:tên tài liệu|mô tả|giải thích|nội dung|trọng tâm|kết quả|mục tiêu|nhận xét|ưu điểm|nhược điểm|ghi chú|hướng dẫn|ví dụ|định nghĩa|description|explanation|summary|goal|outcome|notes?|details?|content|topic)/i;
const DATE_COL_RE = /(?:ngày|thời điểm|cập nhật|tạo lúc|hạn|deadline|date|created|updated|time)/i;
const STATUS_COL_RE = /(?:trạng thái|tình trạng|kết quả kiểm thử|status|state|result)/i;
const POSITIVE_METRIC_COL_RE = /(?:điểm|đánh giá|rating|score|lượt tải|lượt xem|tiến độ|hoàn thành|độ chính xác|accuracy|pass)/i;
const NEGATIVE_METRIC_COL_RE = /(?:chi phí|lỗi|error|fail|latency|độ trễ|thời gian chờ|ram|cpu|cost|loss)/i;

const LEADING_ZERO_CODE_RE = /^0\d{1,}$/;
const CODE_TOKEN_RE = /^(?:[A-Z]{2,6}[-_]?\d{2,}|0\d{2,}|#\d{2,})$/;
const PURE_NUMBER_RE = /^[+-]?(?:\d{1,3}(?:[.,]\d{3})+|\d+)(?:[.,]\d+)?$/;
const PERCENT_RE = /^[+-]?\d+(?:[.,]\d+)?\s*%$/;
const CURRENCY_RE = /^([+-]?\s*(?:[$€£₫])\s*\d[\d.,]*|[+-]?\d[\d.,]*\s*(?:vnd|vnđ|đ|₫|usd|eur|\$|€))$/i;
const SIZE_RE = /^(\d+(?:[.,]\d+)?)\s*(b|kb|mb|gb|tb)$/i;
const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})(?:[T\s](\d{2}):(\d{2})(?::(\d{2}))?)?$/;
const DMY_DATE_RE = /^(\d{1,2})\/(\d{1,2})\/(\d{4})(?:\s+(\d{1,2}):(\d{2}))?$/;
const DURATION_RE = /^(\d+(?:[.,]\d+)?)\s*(giây|s|sec|phút|phut|min|m|giờ|gio|h|hr|hours?|ngày|ngay|days?|tuần|tuan|weeks?|tháng|thang|months?)$/i;
const URL_RE = /^https?:\/\/[^\s<>"']+$/i;
const BOOL_TRUE_RE = /^(?:true|có|đúng|yes|bật|enabled)$/i;
const BOOL_FALSE_RE = /^(?:false|không|sai|no|tắt|disabled)$/i;

const KNOWN_FIELD_LABELS = {
    month: 'Tháng',
    week: 'Tuần',
    phase: 'Giai đoạn',
    topic: 'Trọng tâm',
    focus: 'Trọng tâm',
    duration: 'Thời lượng',
    expectedoutcome: 'Kết quả hướng tới',
    outcome: 'Kết quả hướng tới',
    goal: 'Mục tiêu',
    objective: 'Mục tiêu',
    title: 'Tên tài liệu',
    name: 'Tên',
    description: 'Mô tả',
    category: 'Danh mục',
    categoryname: 'Danh mục',
    author: 'Tác giả',
    authorname: 'Tác giả',
    department: 'Khoa / Bộ môn',
    departmentname: 'Khoa / Bộ môn',
    status: 'Trạng thái',
    score: 'Điểm số',
    rating: 'Đánh giá',
    averagerating: 'Đánh giá',
    views: 'Lượt xem',
    viewcount: 'Lượt xem',
    downloads: 'Lượt tải',
    downloadcount: 'Lượt tải',
    progress: 'Tiến độ',
    date: 'Ngày',
    createdat: 'Ngày tạo',
    updatedat: 'Cập nhật',
    notes: 'Ghi chú',
    note: 'Ghi chú',
};

const VI_COLLATOR = typeof Intl !== 'undefined' && Intl.Collator
    ? new Intl.Collator('vi', { numeric: true, sensitivity: 'base' })
    : null;

/**
 * Strips Vietnamese diacritics for accent-insensitive search without modifying original text.
 */
export function stripVietnameseDiacritics(input) {
    return String(input ?? '')
        .normalize('NFD')
        .replace(/[\u0300-\u036f]/g, '')
        .replace(/[đĐ]/g, 'd')
        .toLowerCase();
}

/**
 * Safe URL check (blocks javascript:, data:, vbscript:).
 */
function isSafeUrl(val) {
    const s = String(val || '').trim();
    if (!s || /[\u0000-\u001f\u007f]/.test(s)) return false;
    if (s.startsWith('/') && !s.startsWith('//') && !s.includes('\\')) return true;
    try {
        const u = new URL(s);
        return u.protocol === 'http:' || u.protocol === 'https:';
    } catch {
        return false;
    }
}

/**
 * Parses duration strings into comparable minutes.
 */
export function parseDurationMinutes(raw) {
    const text = String(raw ?? '').trim();
    const m = text.match(DURATION_RE);
    if (!m) return null;
    const val = Number(m[1].replace(',', '.'));
    if (!Number.isFinite(val)) return null;
    const unit = m[2].toLowerCase();
    if (/^(?:giây|s|sec)$/.test(unit)) return val / 60;
    if (/^(?:phút|phut|min|m)$/.test(unit)) return val;
    if (/^(?:giờ|gio|h|hr|hours?)$/.test(unit)) return val * 60;
    if (/^(?:ngày|ngay|days?)$/.test(unit)) return val * 60 * 24;
    if (/^(?:tuần|tuan|weeks?)$/.test(unit)) return val * 60 * 24 * 7;
    if (/^(?:tháng|thang|months?)$/.test(unit)) return val * 60 * 24 * 30;
    return null;
}

/**
 * Parses unambiguous dates (ISO YYYY-MM-DD or DD/MM/YYYY with validation).
 * Never guesses ambiguous MM/DD vs DD/MM when day/month are both <= 12 unless header/schema explicitly specifies DATE.
 */
export function parseDateTimestamp(raw, allowDmyDefault = false) {
    const text = String(raw ?? '').trim();
    const iso = text.match(ISO_DATE_RE);
    if (iso) {
        const [, y, mo, d, hh = '0', mm = '0', ss = '0'] = iso;
        const monthNum = Number(mo);
        const dayNum = Number(d);
        if (monthNum >= 1 && monthNum <= 12 && dayNum >= 1 && dayNum <= 31) {
            return {
                ts: Date.UTC(Number(y), monthNum - 1, dayNum, Number(hh), Number(mm), Number(ss)),
                hasTime: iso[4] !== undefined,
            };
        }
    }
    const dmy = text.match(DMY_DATE_RE);
    if (dmy) {
        const first = Number(dmy[1]);
        const second = Number(dmy[2]);
        const year = Number(dmy[3]);
        const hh = Number(dmy[4] || 0);
        const mm = Number(dmy[5] || 0);
        // Unambiguous DD/MM/YYYY when day > 12 or explicitly Vietnamese date column/schema
        if ((first > 12 && second >= 1 && second <= 12) || (allowDmyDefault && first >= 1 && first <= 31 && second >= 1 && second <= 12)) {
            return {
                ts: Date.UTC(year, second - 1, first, hh, mm, 0),
                hasTime: dmy[4] !== undefined,
            };
        }
    }
    return null;
}

/**
 * Parses a numeric string (Vietnamese or US format) safely without mutating the original text.
 * Preserves leading-zero codes (e.g. '012345', '0987654321') by returning null.
 */
export function parseNumericValue(raw) {
    if (raw == null) return null;
    const text = String(raw).trim();
    if (!text) return null;
    // Preserve leading-zero codes / IDs / phone numbers
    if (LEADING_ZERO_CODE_RE.test(text)) return null;

    if (PERCENT_RE.test(text)) {
        const num = Number(text.replace('%', '').trim().replace(',', '.'));
        return Number.isFinite(num) ? { value: num, kind: 'percent', unit: '%' } : null;
    }
    if (CURRENCY_RE.test(text)) {
        const unitMatch = text.match(/(vnd|vnđ|đ|₫|usd|eur|\$|€|£)/i);
        let unit = unitMatch ? unitMatch[1].toUpperCase() : 'CURRENCY';
        if (unit === 'Đ' || unit === '₫' || unit === 'VNĐ') unit = 'VND';
        if (unit === '$') unit = 'USD';
        if (unit === '€') unit = 'EUR';
        const rawDigits = text.replace(/[^\d.,-]/g, '');
        let normalized = rawDigits;
        if (/^[+-]?\d{1,3}(?:\.\d{3})+$/.test(rawDigits)) {
            normalized = rawDigits.replace(/\./g, '');
        } else if (/^[+-]?\d{1,3}(?:,\d{3})+$/.test(rawDigits)) {
            normalized = rawDigits.replace(/,/g, '');
        } else {
            normalized = rawDigits.replace(/,(?=\d{3}\b)/g, '').replace(',', '.');
        }
        const num = Number(normalized);
        return Number.isFinite(num) ? { value: num, kind: 'currency', unit } : null;
    }
    const sizeMatch = text.match(SIZE_RE);
    if (sizeMatch) {
        const num = Number(sizeMatch[1].replace(',', '.'));
        return Number.isFinite(num) ? { value: num, kind: 'size', unit: sizeMatch[2].toUpperCase() } : null;
    }
    if (PURE_NUMBER_RE.test(text)) {
        let normalized = text;
        if (/^[+-]?\d{1,3}(?:\.\d{3})+$/.test(text)) {
            normalized = text.replace(/\./g, '');
        } else if (/^[+-]?\d{1,3}(?:,\d{3})+$/.test(text)) {
            normalized = text.replace(/,/g, '');
        } else {
            normalized = text.replace(',', '.');
        }
        const num = Number(normalized);
        if (!Number.isFinite(num)) return null;
        const isInt = Number.isInteger(num) && !/[.,]\d{1,2}$/.test(text);
        return { value: num, kind: 'number', unit: '', isInt };
    }
    return null;
}

/**
 * Classifies status values into semantic categories (never relying on color alone).
 */
export function classifyStatus(raw) {
    const norm = stripVietnameseDiacritics(raw).trim();
    if (!norm) return null;
    if (/^(?:hoan thanh|da hoan thanh|completed|done|pass|passed|dat|da duyet|approved|published|da xuat ban|thanh cong|success|ready|active)$/.test(norm)) {
        return { tone: 'success', icon: '✓', label: String(raw).trim() };
    }
    if (/^(?:dang xu ly|dang hoc|in progress|in_progress|running|processing|under_review|dang duyet|partial)$/.test(norm)) {
        return { tone: 'info', icon: '◔', label: String(raw).trim() };
    }
    if (/^(?:cho duyet|chua bat dau|pending|waiting|queued|not_started|draft|nhap|canh bao|warning|revision_required)$/.test(norm)) {
        return { tone: 'warning', icon: '◷', label: String(raw).trim() };
    }
    if (/^(?:that bai|loi|failed|fail|error|rejected|tu choi|blocked|bi chan|cancelled|da huy)$/.test(norm)) {
        return { tone: 'danger', icon: '✕', label: String(raw).trim() };
    }
    return null;
}

/**
 * Detects individual cell data type among the 13 supported types.
 */
export function detectCellType(raw, headerHint = '') {
    const text = String(raw ?? '').trim();
    if (!text) return 'UNKNOWN';
    if (URL_RE.test(text)) return 'URL';
    if (LEADING_ZERO_CODE_RE.test(text) || CODE_TOKEN_RE.test(text)) return 'CODE';
    if (PERCENT_RE.test(text)) return 'PERCENTAGE';
    if (CURRENCY_RE.test(text)) return 'CURRENCY';
    if (DURATION_RE.test(text)) return 'DURATION';
    const allowDmy = DATE_COL_RE.test(headerHint);
    const dt = parseDateTimestamp(text, allowDmy);
    if (dt) return dt.hasTime ? 'DATETIME' : 'DATE';
    if (classifyStatus(text) && (STATUS_COL_RE.test(headerHint) || /^(?:COMPLETED|IN_PROGRESS|PENDING|FAILED|PASS|FAIL|Hoàn thành|Đang xử lý|Thất bại|Chờ duyệt)$/i.test(text))) {
        return 'STATUS';
    }
    if (BOOL_TRUE_RE.test(text) || BOOL_FALSE_RE.test(text)) return 'BOOLEAN';
    const num = parseNumericValue(text);
    if (num && num.kind === 'number') {
        return Number.isInteger(num.value) ? 'INTEGER' : 'DECIMAL';
    }
    return 'STRING';
}

/**
 * Detects column schema (type, units, homogeneity, sizing class, summability).
 * Respects explicit backend columnSchema when supplied.
 */
export function detectColumnSchema(headerText, sampleValues = [], explicitSchema = null) {
    const h = String(headerText || '').trim();
    const nonEmpty = sampleValues.map(v => String(v ?? '').trim()).filter(Boolean);

    if (explicitSchema && explicitSchema.type) {
        const colClass = explicitSchema.colClass || classifyColumn(h, nonEmpty, explicitSchema.type);
        return {
            header: h,
            type: explicitSchema.type,
            unit: explicitSchema.unit || '',
            mixedUnits: false,
            format: explicitSchema.format || null,
            colClass,
            summable: explicitSchema.summable ?? (['INTEGER', 'DECIMAL', 'CURRENCY'].includes(explicitSchema.type) && !ID_OR_NON_SUM_COL_RE.test(h)),
        };
    }

    if (nonEmpty.length === 0) {
        return { header: h, type: 'UNKNOWN', unit: '', mixedUnits: false, format: null, colClass: classifyColumn(h, []), summable: false };
    }

    const typeCounts = Object.create(null);
    const units = new Set();
    for (const val of nonEmpty) {
        const t = detectCellType(val, h);
        typeCounts[t] = (typeCounts[t] || 0) + 1;
        const p = parseNumericValue(val);
        if (p && p.unit) units.add(p.unit);
    }

    // Check if numbers have mixed units (e.g. KB + MB or VND + USD)
    const mixedUnits = units.size > 1;
    const singleUnit = units.size === 1 ? [...units][0] : '';

    // Leading-zero safety: if ANY cell looks like a leading-zero ID, keep column as CODE
    if (nonEmpty.some(v => LEADING_ZERO_CODE_RE.test(v))) {
        return { header: h, type: 'CODE', unit: '', mixedUnits: false, format: null, colClass: 'narrow', summable: false };
    }

    const total = nonEmpty.length;
    const numCount = (typeCounts.INTEGER || 0) + (typeCounts.DECIMAL || 0);
    let dominantType = 'STRING';
    if (numCount / total >= 0.75) {
        dominantType = (typeCounts.DECIMAL || 0) > 0 ? 'DECIMAL' : 'INTEGER';
    } else {
        for (const candidate of ['PERCENTAGE', 'CURRENCY', 'DATETIME', 'DATE', 'DURATION', 'STATUS', 'BOOLEAN', 'URL', 'CODE']) {
            if ((typeCounts[candidate] || 0) / total >= 0.7) {
                dominantType = candidate;
                break;
            }
        }
    }

    const isNonSummableHeader = ID_OR_NON_SUM_COL_RE.test(h);
    const summable = !mixedUnits
        && !isNonSummableHeader
        && (dominantType === 'INTEGER' || dominantType === 'DECIMAL' || dominantType === 'CURRENCY');

    return {
        header: h,
        type: dominantType,
        unit: singleUnit,
        mixedUnits,
        format: null,
        colClass: classifyColumn(h, nonEmpty, dominantType),
        summable,
    };
}

/**
 * Classifies a column into 'narrow' | 'numeric' | 'medium' | 'wide' for intelligent sizing.
 */
export function classifyColumn(headerText, sampleValues = [], detectedType = null) {
    const h = String(headerText || '').trim();
    if (NARROW_COL_RE.test(h)) return 'narrow';
    if (WIDE_COL_RE.test(h)) return 'wide';

    if (detectedType && ['INTEGER', 'DECIMAL', 'PERCENTAGE', 'CURRENCY'].includes(detectedType)) {
        return 'numeric';
    }

    const nonEmpty = sampleValues.map(v => String(v || '').trim()).filter(Boolean);
    if (nonEmpty.length > 0) {
        if (nonEmpty.some(v => LEADING_ZERO_CODE_RE.test(v))) return 'narrow';
        const numericHits = nonEmpty.filter(v => parseNumericValue(v) !== null).length;
        if (numericHits / nonEmpty.length >= 0.7) return 'numeric';
    }
    if (NUMERIC_COL_RE.test(h)) return 'numeric';

    const avgLen = nonEmpty.length
        ? nonEmpty.reduce((acc, s) => acc + s.length, 0) / nonEmpty.length
        : h.length;
    if (avgLen >= 42) return 'wide';
    if (avgLen <= 10 && h.length <= 12) return 'narrow';
    return 'medium';
}

/**
 * Formats a value using Vietnamese locale while strictly preserving raw value & avoiding unsafe coercion.
 */
export function formatSmartCell(rawText, colClass, colSchema = null) {
    const text = String(rawText ?? '').trim();
    if (!text) return '';
    if (colSchema?.type === 'CODE' || LEADING_ZERO_CODE_RE.test(text)) return text;

    // Explicit schema-confirmed ratio -> percent (never guessed!)
    if (colSchema?.format === 'ratio-percent') {
        const parsed = parseNumericValue(text);
        if (parsed && parsed.kind === 'number') {
            return `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(parsed.value * 100)}%`;
        }
    }

    if (colSchema?.type === 'DATE' && ISO_DATE_RE.test(text)) {
        const dt = parseDateTimestamp(text, true);
        if (dt) {
            return new Intl.DateTimeFormat('vi-VN', { day: '2-digit', month: '2-digit', year: 'numeric', timeZone: 'UTC' }).format(new Date(dt.ts));
        }
    }

    if (colClass !== 'numeric') return text;
    const parsed = parseNumericValue(text);
    if (!parsed || parsed.kind !== 'number') return text;
    const hasFraction = Math.abs(parsed.value % 1) > 1e-9;
    return new Intl.NumberFormat('vi-VN', {
        maximumFractionDigits: hasFraction ? 2 : 0
    }).format(parsed.value);
}

/**
 * Table Calculation Engine (sum, avg, median, min, max, range, count) — zero AI calls.
 * Refuses to compute across mixed units or non-summable columns (STT, ID, Year).
 */
export function computeColumnStats(rawValues, colSchema = null) {
    if (colSchema && (colSchema.mixedUnits || colSchema.summable === false)) return null;
    const nums = [];
    const units = new Set();
    for (const v of rawValues) {
        const p = parseNumericValue(v);
        if (!p) continue;
        if (p.kind !== 'number' && p.kind !== 'currency') continue;
        if (p.unit) units.add(p.unit);
        nums.push(p.value);
    }
    if (units.size > 1 || nums.length === 0) return null;
    const sorted = [...nums].sort((a, b) => a - b);
    const sum = nums.reduce((a, b) => a + b, 0);
    const mid = Math.floor(sorted.length / 2);
    const median = sorted.length % 2 === 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
    const min = sorted[0];
    const max = sorted[sorted.length - 1];
    return {
        count: nums.length,
        sum,
        avg: sum / nums.length,
        median,
        min,
        max,
        range: max - min,
        unit: units.size === 1 ? [...units][0] : '',
    };
}

function safeLocalizeKey(key, localize = false) {
    if (!localize) return key;
    const lookup = String(key || '').replace(/[_\-\s]+/g, '').toLowerCase();
    return KNOWN_FIELD_LABELS[lookup] || key;
}

function safeJsonParse(str) {
    return JSON.parse(str, (key, value) => {
        if (FORBIDDEN_KEYS.has(key)) return undefined;
        return value;
    });
}

function parseCleanHtmlTable(htmlText) {
    if (!/<table\b[\s\S]*?<\/table>/i.test(htmlText)) return null;
    const tableMatch = htmlText.match(/<table\b[^>]*>([\s\S]*?)<\/table>/i);
    if (!tableMatch) return null;
    const rowMatches = [...tableMatch[1].matchAll(/<tr\b[^>]*>([\s\S]*?)<\/tr>/gi)];
    if (rowMatches.length < 2) return null;
    const stripTags = (s) => s
        .replace(/<script\b[\s\S]*?<\/script>/gi, '')
        .replace(/<style\b[\s\S]*?<\/style>/gi, '')
        .replace(/<[^>]+>/g, '')
        .replace(/&nbsp;/gi, ' ')
        .replace(/&amp;/gi, '&')
        .replace(/&lt;/gi, '<')
        .replace(/&gt;/gi, '>')
        .replace(/&quot;/gi, '"')
        .replace(/&#39;/gi, "'")
        .trim();
    const parsedRows = rowMatches.map(m =>
        [...m[1].matchAll(/<(?:th|td)\b[^>]*>([\s\S]*?)<\/(?:th|td)>/gi)].map(c => stripTags(c[1]))
    ).filter(r => r.length >= 2);
    if (parsedRows.length < 2) return null;
    const colCount = Math.min(MAX_COLS, Math.max(...parsedRows.map(r => r.length)));
    const headers = parsedRows[0].slice(0, colCount);
    const rows = parsedRows.slice(1, MAX_ROWS + 1).map(r => {
        const padded = r.slice(0, colCount);
        while (padded.length < colCount) padded.push('');
        return padded;
    });
    return { sourceType: 'HTML_TABLE', headers, rows };
}

/**
 * Automatically detects reliable structured tabular data (JSON Array, Structured JSON,
 * Clean HTML Table, CSV, TSV, and strict key-value record lists).
 * Never forces free prose into a table and never fabricates missing fields.
 */
export function detectStructuredTable(rawText, options = {}) {
    if (!rawText || typeof rawText !== 'string') return null;
    const trimmed = rawText.trim();
    if (trimmed.length < 10 || trimmed.length > MAX_INPUT_CHARS) return null;
    const localizeHeaders = Boolean(options.localizeHeaders);

    // 1. Safe HTML Table text extraction (zero innerHTML / zero script execution)
    if (trimmed.startsWith('<table') || /<table\b/i.test(trimmed)) {
        const htmlTbl = parseCleanHtmlTable(trimmed);
        if (htmlTbl) return normalizeTableData(htmlTbl);
    }

    // 2. JSON Array or Structured JSON Object (prototype-pollution safe)
    if ((trimmed.startsWith('[') && trimmed.endsWith(']')) || (trimmed.startsWith('{') && trimmed.endsWith('}'))) {
        try {
            const parsed = safeJsonParse(trimmed);
            if (Array.isArray(parsed) && parsed.length >= 1 && parsed.every(item => item && typeof item === 'object' && !Array.isArray(item))) {
                const rawKeys = [...new Set(parsed.flatMap(obj => Object.keys(obj).filter(k => !FORBIDDEN_KEYS.has(k))))].slice(0, MAX_COLS);
                if (rawKeys.length >= 2) {
                    const headers = rawKeys.map(k => safeLocalizeKey(k, localizeHeaders));
                    const rows = parsed.slice(0, MAX_ROWS).map(obj => rawKeys.map(k => obj[k] == null ? '' : String(obj[k])));
                    return normalizeTableData({ sourceType: 'JSON_ARRAY', headers, rawKeys, rows });
                }
            } else if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                // { headers/columns, rows }
                const hdrs = Array.isArray(parsed.headers) ? parsed.headers : (Array.isArray(parsed.columns) ? parsed.columns : null);
                if (hdrs && Array.isArray(parsed.rows) && hdrs.length >= 2) {
                    const rows = parsed.rows.slice(0, MAX_ROWS).map(r =>
                        Array.isArray(r) ? r.map(c => c == null ? '' : String(c))
                            : hdrs.map(h => r?.[h] == null ? '' : String(r[h]))
                    );
                    return normalizeTableData({ sourceType: 'STRUCTURED_JSON', headers: hdrs.map(String), rows, schema: parsed.schema });
                }
                // { items / data / records: [...] }
                const arrField = ['items', 'data', 'records', 'roadmap', 'results'].find(k => Array.isArray(parsed[k]) && parsed[k].length >= 1);
                if (arrField && parsed[arrField].every(it => it && typeof it === 'object' && !Array.isArray(it))) {
                    const arr = parsed[arrField];
                    const rawKeys = [...new Set(arr.flatMap(obj => Object.keys(obj).filter(k => !FORBIDDEN_KEYS.has(k))))].slice(0, MAX_COLS);
                    if (rawKeys.length >= 2) {
                        return normalizeTableData({
                            sourceType: 'STRUCTURED_JSON',
                            headers: rawKeys.map(k => safeLocalizeKey(k, localizeHeaders)),
                            rawKeys,
                            rows: arr.slice(0, MAX_ROWS).map(obj => rawKeys.map(k => obj[k] == null ? '' : String(obj[k]))),
                        });
                    }
                }
            }
        } catch { /* Not valid JSON */ }
    }

    // 3. CSV / TSV (at least 2 non-empty lines, consistent column count >= 2)
    const lines = trimmed.split(/\r?\n/).map(l => l.trim()).filter(Boolean);
    if (lines.length >= 2 && lines.length <= MAX_ROWS + 1) {
        for (const delimiter of ['\t', ',']) {
            const parsedRows = lines.map(line => splitDelimitedLine(line, delimiter));
            const colCount = parsedRows[0].length;
            if (colCount >= 2 && colCount <= MAX_COLS && parsedRows.every(r => r.length === colCount)) {
                const avgCellLen = parsedRows[0].reduce((a, c) => a + c.length, 0) / colCount;
                if (delimiter === ',' && avgCellLen > 40) continue;
                return normalizeTableData({
                    sourceType: delimiter === '\t' ? 'TSV' : 'CSV',
                    headers: parsedRows[0],
                    rows: parsedRows.slice(1),
                });
            }
        }
    }

    // 4. Structured Key-Value Record List (strict: >= 2 lines, each with >= 2 consistent `Key: Value` pairs separated by `|`)
    if (lines.length >= 2 && lines.length <= 200) {
        const records = [];
        let consistentKeys = null;
        let valid = true;
        for (const line of lines) {
            const cleanLine = line.replace(/^[-*•]\s+/, '').trim();
            const parts = cleanLine.split(/\s*\|\s*/);
            if (parts.length < 2) { valid = false; break; }
            const rec = Object.create(null);
            const keys = [];
            for (const p of parts) {
                const kv = p.match(/^([^:]{1,40}):\s*(.*)$/);
                if (!kv) { valid = false; break; }
                const k = kv[1].trim();
                if (FORBIDDEN_KEYS.has(k)) { valid = false; break; }
                keys.push(k);
                rec[k] = kv[2].trim();
            }
            if (!valid) break;
            if (!consistentKeys) consistentKeys = keys;
            else if (keys.length !== consistentKeys.length || keys.some((k, i) => k !== consistentKeys[i])) {
                valid = false;
                break;
            }
            records.push(rec);
        }
        if (valid && consistentKeys && records.length >= 2) {
            return normalizeTableData({
                sourceType: 'STRUCTURED_LIST',
                headers: consistentKeys,
                rows: records.map(r => consistentKeys.map(k => r[k] ?? '')),
            });
        }
    }

    return null;
}

/**
 * Normalizes row widths and caps oversized datasets safely.
 */
export function normalizeTableData(data) {
    if (!data || !Array.isArray(data.headers) || data.headers.length === 0) return null;
    const headers = data.headers.slice(0, MAX_COLS).map(h => h == null ? '' : h);
    const colCount = headers.length;
    const rawRows = Array.isArray(data.rows) ? data.rows : [];
    const truncated = rawRows.length > MAX_ROWS;
    const rows = rawRows.slice(0, MAX_ROWS).map(row => {
        const arr = Array.isArray(row) ? row.slice(0, colCount) : [];
        while (arr.length < colCount) arr.push('');
        return arr;
    });
    return { ...data, headers, rows, truncated, totalSourceRows: rawRows.length };
}

function splitDelimitedLine(line, delimiter) {
    if (delimiter === '\t') return line.split('\t').map(s => s.trim());
    const cells = [];
    let current = '';
    let inQuotes = false;
    for (let i = 0; i < line.length; i++) {
        const ch = line[i];
        if (ch === '"') {
            if (inQuotes && line[i + 1] === '"') { current += '"'; i++; }
            else inQuotes = !inQuotes;
        } else if (ch === delimiter && !inQuotes) {
            cells.push(current.trim());
            current = '';
        } else {
            current += ch;
        }
    }
    cells.push(current.trim());
    return cells;
}

/**
 * Rule-based Table Template Generator (0 OpenAI calls, never fabricates missing fields).
 */
const TEMPLATE_SCHEMAS = {
    roadmap: ['Thời gian', 'Trọng tâm', 'Thời lượng', 'Kết quả hướng tới'],
    comparison: ['Tiêu chí', 'Phương án A', 'Phương án B'],
    statistics: ['Chỉ số', 'Giá trị', 'Ghi chú'],
    documents: ['Tên tài liệu', 'Danh mục', 'Tác giả', 'Lượt tải', 'Đánh giá'],
    pros_cons: ['Khía cạnh', 'Ưu điểm', 'Nhược điểm'],
    skills: ['Kỹ năng', 'Trình độ hiện tại', 'Mục tiêu'],
    scores: ['Hạng mục', 'Điểm số', 'Đánh giá'],
    progress: ['Giai đoạn', 'Trạng thái', 'Tiến độ'],
    test_results: ['Ca kiểm thử', 'Kết quả', 'Thời gian'],
    ranking: ['Hạng', 'Tên tài liệu', 'Chỉ số']
};

export function buildTableFromTemplate(templateType, records, options = {}) {
    if (!Array.isArray(records) || records.length === 0) return null;
    const first = records[0];
    if (Array.isArray(first)) {
        const headers = TEMPLATE_SCHEMAS[templateType] || first.map((_, idx) => `Cột ${idx + 1}`);
        return normalizeTableData({
            templateType,
            headers: headers.slice(0, first.length),
            rows: records.map(r => r.map(c => c == null ? '' : String(c)))
        });
    }
    if (first && typeof first === 'object') {
        const rawKeys = [...new Set(records.flatMap(r => Object.keys(r || {}).filter(k => !FORBIDDEN_KEYS.has(k))))];
        if (!rawKeys.length) return null;
        const headers = rawKeys.map(k => safeLocalizeKey(k, Boolean(options.localizeHeaders)));
        return normalizeTableData({
            templateType,
            headers,
            rawKeys,
            rows: records.map(r => rawKeys.map(k => r?.[k] == null ? '' : String(r[k])))
        });
    }
    return null;
}

/**
 * Detects an incomplete trailing Markdown table during streaming so we don't flash broken HTML.
 */
export function hasIncompleteTrailingTable(markdown) {
    if (!markdown || typeof markdown !== 'string') return false;
    const lines = markdown.trimEnd().split(/\r?\n/);
    if (lines.length === 0) return false;
    const last = lines[lines.length - 1].trim();
    if (!last.startsWith('|')) return false;
    if (lines.length === 1 || !lines[lines.length - 2].trim().startsWith('|')) {
        return true;
    }
    if (/^\|[\s:-]+(?:\|[\s:-]+)+\|?$/.test(last)) {
        return true;
    }
    return !last.endsWith('|');
}

/**
 * Streaming-safe Markdown splitter: keeps all complete table rows and trims an incomplete
 * trailing row or partial header/separator, or an unclosed trailing fenced chart / rich-card
 * block (`chart`, `echarts`, `roadmap`, `resources`, `time-split`, `timesplit`),
 * so streaming never flashes broken pipe syntax or incomplete JSON.
 */
export function prepareStreamingMarkdown(markdown) {
    if (!markdown || typeof markdown !== 'string') {
        return {
            safeMarkdown: '',
            hasIncompleteTable: false,
            hasIncompleteChart: false,
            hasIncompleteRichCard: false,
            incompleteRichCardType: null,
        };
    }

    // Line-by-line fence scanner avoids multi-block regex false positives when an earlier
    // fenced block is already closed and prose or another fence follows.
    const rawLines = markdown.split('\n');
    let offset = 0;
    let openFenceChar = null;
    let openFenceLen = 0;
    let openLang = '';
    let openStartOffset = -1;

    for (let i = 0; i < rawLines.length; i++) {
        const rawLine = rawLines[i];
        const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine;
        if (!openFenceChar) {
            const m = line.match(/^\s*(`{3,}|~{3,})\s*([^\s`~]*)/);
            if (m) {
                openFenceChar = m[1][0];
                openFenceLen = m[1].length;
                openLang = (m[2] || '').trim().toLowerCase();
                openStartOffset = offset;
            }
        } else {
            const closeRe = new RegExp(`^\\s*${openFenceChar}{${openFenceLen},}\\s*$`);
            if (closeRe.test(line)) {
                openFenceChar = null;
                openFenceLen = 0;
                openLang = '';
                openStartOffset = -1;
            }
        }
        offset += rawLine.length + 1;
    }

    if (openFenceChar !== null) {
        if (openLang === 'chart' || openLang === 'echarts') {
            return {
                safeMarkdown: markdown.slice(0, openStartOffset).trimEnd(),
                hasIncompleteTable: false,
                hasIncompleteChart: true,
                hasIncompleteRichCard: false,
                incompleteRichCardType: null,
            };
        }
        if (openLang === 'roadmap' || openLang === 'resources' || openLang === 'time-split' || openLang === 'timesplit'
                || openLang === 'kpi-strip' || openLang === 'metrics' || openLang === 'week-plan' || openLang === 'weekplan') {
            const normalizedType = openLang === 'timesplit' ? 'time-split'
                : (openLang === 'metrics' ? 'kpi-strip' : (openLang === 'weekplan' ? 'week-plan' : openLang));
            return {
                safeMarkdown: markdown.slice(0, openStartOffset).trimEnd(),
                hasIncompleteTable: false,
                hasIncompleteChart: false,
                hasIncompleteRichCard: true,
                incompleteRichCardType: normalizedType,
            };
        }
        // Inside an unclosed ordinary code fence — never misclassify code lines as incomplete tables.
        return {
            safeMarkdown: markdown,
            hasIncompleteTable: false,
            hasIncompleteChart: false,
            hasIncompleteRichCard: false,
            incompleteRichCardType: null,
        };
    }

    if (!hasIncompleteTrailingTable(markdown)) {
        return {
            safeMarkdown: markdown,
            hasIncompleteTable: false,
            hasIncompleteChart: false,
            hasIncompleteRichCard: false,
            incompleteRichCardType: null,
        };
    }
    const lines = markdown.trimEnd().split(/\r?\n/);
    // Walk backward to remove only the incomplete trailing line(s) of a table
    let cutIdx = lines.length - 1;
    const last = lines[cutIdx].trim();
    if (/^\|[\s:-]+(?:\|[\s:-]+)+\|?$/.test(last)) {
        // Incomplete header + separator without any body row yet: remove both lines while streaming
        cutIdx = Math.max(0, cutIdx - 1);
    } else if (cutIdx === 0 || !lines[cutIdx - 1].trim().startsWith('|')) {
        // Single header line only
        // cutIdx stays at last line
    } else {
        // Partial data row at bottom: drop only that incomplete row, keeping all complete rows above!
    }
    return {
        safeMarkdown: lines.slice(0, cutIdx).join('\n'),
        hasIncompleteTable: true,
        hasIncompleteChart: false,
        hasIncompleteRichCard: false,
        incompleteRichCardType: null,
    };
}

/**
 * Neutralizes CSV Formula Injection (=, +, -, @, Tab, CR) strictly for spreadsheet export
 * without mutating the underlying raw data in memory.
 */
export function neutralizeCsvFormula(val) {
    const s = String(val ?? '');
    if (!s) return s;
    // Allow plain negative numbers like -42 or -3.14 as safe numeric values
    if (/^-\d+(?:[.,]\d+)?$/.test(s.trim())) return s;
    if (/^[=+\-@\t\r]/.test(s)) {
        return `'${s}`;
    }
    return s;
}

/**
 * Builds RFC-4180 UTF-8 BOM CSV string with CSV Formula Injection protection.
 */
export function serializeTableToCsv(headers, rows) {
    const esc = (val) => {
        const safe = neutralizeCsvFormula(val);
        return /[",\r\n]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe;
    };
    const lines = [headers.map(esc).join(','), ...rows.map(r => r.map(esc).join(','))];
    return '\uFEFF' + lines.join('\r\n');
}

/**
 * Builds clean GitHub Flavored Markdown table string (escaping pipe characters safely).
 */
export function serializeTableToMarkdown(headers, rows, aligns = []) {
    const escMd = (val) => String(val ?? '').replace(/\|/g, '\\|').replace(/\r?\n/g, ' ');
    const sep = headers.map((_, i) => {
        const a = aligns[i];
        if (a === 'center') return ':---:';
        if (a === 'right') return '---:';
        if (a === 'left') return ':---';
        return '---';
    });
    return [
        `| ${headers.map(escMd).join(' | ')} |`,
        `| ${sep.join(' | ')} |`,
        ...rows.map(r => `| ${r.map(escMd).join(' | ')} |`),
    ].join('\n');
}

/**
 * Builds TSV string (safe for pasting into Excel/Google Sheets, neutralizing formula triggers).
 */
export function serializeTableToTsv(headers, rows) {
    const esc = (val) => neutralizeCsvFormula(String(val ?? '').replace(/[\t\r\n]+/g, ' '));
    return [headers.map(esc).join('\t'), ...rows.map(r => r.map(esc).join('\t'))].join('\n');
}

/**
 * Builds Excel-compatible SpreadsheetML (.xls XML) without external dependencies.
 * Neutralizes formula-like strings and escapes XML entities safely.
 */
export function serializeTableToExcelXml(headers, rows, sheetName = 'EduRepo') {
    const escXml = (s) => String(s ?? '')
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&apos;');
    const headerCells = headers.map(h => `<Cell ss:StyleID="hdr"><Data ss:Type="String">${escXml(neutralizeCsvFormula(h))}</Data></Cell>`).join('');
    const bodyRows = rows.map(row => {
        const cells = row.map(val => {
            const p = parseNumericValue(val);
            if (p && p.kind === 'number') {
                return `<Cell><Data ss:Type="Number">${p.value}</Data></Cell>`;
            }
            return `<Cell><Data ss:Type="String">${escXml(neutralizeCsvFormula(val))}</Data></Cell>`;
        }).join('');
        return `<Row>${cells}</Row>`;
    }).join('');
    return `<?xml version="1.0" encoding="UTF-8"?>`
        + `<?mso-application progid="Excel.Sheet"?>`
        + `<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet" xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">`
        + `<Styles><Style ss:ID="hdr"><Font ss:Bold="1"/><Interior ss:Color="#EEF2FF" ss:Pattern="Solid"/></Style></Styles>`
        + `<Worksheet ss:Name="${escXml(sheetName)}"><Table><Row>${headerCells}</Row>${bodyRows}</Table></Worksheet></Workbook>`;
}

function triggerDownload(doc, content, mimeType, filename) {
    if (typeof Blob === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') return false;
    try {
        const blob = new Blob([content], { type: mimeType });
        const url = URL.createObjectURL(blob);
        const a = doc.createElement('a');
        a.href = url;
        a.download = filename;
        doc.body?.appendChild?.(a);
        a.click?.();
        a.remove?.();
        setTimeout(() => { try { URL.revokeObjectURL(url); } catch {} }, 1000);
        return true;
    } catch {
        return false;
    }
}

async function safeClipboardWrite(text) {
    try {
        if (globalThis.navigator?.clipboard?.writeText) {
            await globalThis.navigator.clipboard.writeText(text);
            return true;
        }
    } catch { /* permission denied or insecure context */ }
    return false;
}

function extractPlainText(cell) {
    if (cell == null) return '';
    if (typeof cell === 'string' || typeof cell === 'number') return String(cell);
    if (typeof cell.text === 'string') return cell.text;
    if (Array.isArray(cell.tokens)) return cell.tokens.map(t => t.latex || t.text || t.raw || '').join('');
    return String(cell);
}

/**
 * Safely highlights matched search text inside DOM text nodes WITHOUT innerHTML
 * and WITHOUT touching citation buttons, code blocks, or links.
 */
function clearSearchHighlights(doc, rootEl) {
    if (!rootEl || typeof rootEl.querySelectorAll !== 'function') return;
    rootEl.querySelectorAll('mark.at-search-hit').forEach(mark => {
        const txt = doc.createTextNode(mark.textContent || '');
        mark.replaceWith?.(txt);
    });
    rootEl.normalize?.();
}

function applySearchHighlight(doc, cellEl, queryNorm) {
    if (!queryNorm || !cellEl || !cellEl.childNodes) return;
    const walk = (node) => {
        if (!node) return;
        const tag = String(node.tagName || node.tag || '').toUpperCase();
        const cls = String(node.className || '');
        if (tag === 'BUTTON' || tag === 'A' || tag === 'MARK' || tag === 'SCRIPT' || tag === 'STYLE' || tag === 'MATH' || cls.includes('assistant-math-inline') || cls.includes('katex')) return;
        if (node.nodeType === 3) {
            const text = node.nodeValue || '';
            const normText = stripVietnameseDiacritics(text);
            const idx = normText.indexOf(queryNorm);
            if (idx === -1) return;
            // Approximate match span safely when normalized length matches original length
            if (normText.length !== text.length) return;
            const before = text.slice(0, idx);
            const match = text.slice(idx, idx + queryNorm.length);
            const after = text.slice(idx + queryNorm.length);
            const frag = typeof doc.createDocumentFragment === 'function' ? doc.createDocumentFragment() : null;
            if (!frag) return;
            if (before) frag.appendChild(doc.createTextNode(before));
            const mark = doc.createElement('mark');
            mark.className = 'at-search-hit';
            mark.textContent = match;
            frag.appendChild(mark);
            if (after) frag.appendChild(doc.createTextNode(after));
            node.replaceWith?.(frag);
            return;
        }
        if (node.childNodes && node.childNodes.length) {
            [...node.childNodes].forEach(walk);
        }
    };
    walk(cellEl);
}

/**
 * Singleton Fullscreen Modal Viewer for tables (coordinated via assistant-modal-manager.js):
 * preserves live DOM, search/sort/filter state, live citation click handlers, focus trap, and scroll position.
 */
let activeTableModalCard = null;

function openFullscreenModal(doc, card, triggerBtn) {
    // Fallback for headless/minimal DOM environments without doc.body
    if (!doc.body || typeof doc.body.appendChild !== 'function') {
        if (card.classList) card.classList.toggle('is-expanded');
        else {
            const parts = String(card.className || '').split(/\s+/).filter(Boolean);
            card.className = parts.includes('is-expanded')
                ? parts.filter(c => c !== 'is-expanded').join(' ')
                : [...parts, 'is-expanded'].join(' ');
        }
        return false;
    }

    const placeholder = doc.createElement('div');
    placeholder.className = 'assistant-table-placeholder';
    placeholder.setAttribute('aria-hidden', 'true');

    if (card.parentNode) {
        card.parentNode.replaceChild(placeholder, card);
    }

    const modal = doc.createElement('div');
    modal.id = 'edurepo-table-fullscreen-modal';
    modal.className = 'assistant-table-modal-backdrop';
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    modal.setAttribute('aria-label', 'Chế độ xem toàn màn hình bảng dữ liệu');

    const dialog = doc.createElement('div');
    dialog.className = 'assistant-table-modal-dialog';

    const modalHead = doc.createElement('div');
    modalHead.className = 'assistant-table-modal-head';
    const titleEl = doc.createElement('span');
    titleEl.className = 'assistant-table-modal-title';
    titleEl.textContent = 'Xem bảng toàn màn hình';
    const closeBtn = doc.createElement('button');
    closeBtn.type = 'button';
    closeBtn.className = 'assistant-table-modal-close';
    closeBtn.textContent = '×';
    closeBtn.title = 'Đóng chế độ toàn màn hình (Esc)';
    closeBtn.setAttribute('aria-label', 'Đóng chế độ toàn màn hình');
    closeBtn.addEventListener('click', closeActiveRichModal);
    modalHead.append(titleEl, closeBtn);

    const modalBody = doc.createElement('div');
    modalBody.className = 'assistant-table-modal-body';
    if (card.classList) card.classList.add('is-in-modal');
    else card.className = `${card.className || ''} is-in-modal`.trim();
    modalBody.append(card);

    dialog.append(modalHead, modalBody);
    modal.append(dialog);

    activeTableModalCard = card;
    return openManagedRichModal(doc, {
        modal,
        triggerBtn,
        initialFocusEl: closeBtn,
        onClose: () => {
            if (activeTableModalCard === card) activeTableModalCard = null;
            if (placeholder?.parentNode && card) {
                placeholder.parentNode.replaceChild(card, placeholder);
            }
            if (card) {
                if (card.classList) card.classList.remove('is-in-modal');
                else card.className = String(card.className || '').split(/\s+/).filter(c => c !== 'is-in-modal').join(' ');
            }
        },
    });
}

function compareCells(av, bv, colSchema) {
    const aEmpty = !av;
    const bEmpty = !bv;
    if (aEmpty && bEmpty) return 0;
    if (aEmpty) return 1;
    if (bEmpty) return -1;

    if (colSchema?.type === 'DATE' || colSchema?.type === 'DATETIME') {
        const ad = parseDateTimestamp(av, true);
        const bd = parseDateTimestamp(bv, true);
        if (ad && bd) return ad.ts - bd.ts;
    }
    if (colSchema?.type === 'DURATION') {
        const ad = parseDurationMinutes(av);
        const bd = parseDurationMinutes(bv);
        if (ad !== null && bd !== null) return ad - bd;
    }
    if (!colSchema?.mixedUnits && colSchema?.type !== 'CODE') {
        const an = parseNumericValue(av);
        const bn = parseNumericValue(bv);
        if (an && bn && an.kind === bn.kind && an.unit === bn.unit) {
            return an.value - bn.value;
        }
    }
    return VI_COLLATOR
        ? VI_COLLATOR.compare(av, bv)
        : av.localeCompare(bv, 'vi', { numeric: true, sensitivity: 'base' });
}

// Optional Table-to-Chart & Table-to-Diagram bridges registered by assistant-markdown.js (avoids circular imports)
let tableChartBridge = null;
let tableDiagramBridge = null;

export function registerTableChartBridge(bridge) {
    tableChartBridge = bridge;
}

export function registerTableDiagramBridge(bridge) {
    tableDiagramBridge = bridge;
}

function resolveDocumentCoverFromHref(href) {
    const raw = String(href || '').trim();
    let m = raw.match(/^\/(?:view|repository)\/(\d+)(?:[/?#].*)?$/);
    if (m) return { href: raw, coverUrl: `/repository/${m[1]}/cover`, docId: m[1] };
    m = raw.match(/^\/documents\/(\d+)(?:\/(?:view|edit)?)?(?:[?#].*)?$/);
    if (m) return { href: raw, coverUrl: `/documents/${m[1]}/cover`, docId: m[1] };
    m = raw.match(/^\/reviews\/(\d+)(?:[/?#].*)?$/);
    if (m) return { href: raw, coverUrl: `/reviews/${m[1]}/cover`, docId: m[1] };
    return null;
}

function getElHref(el) {
    if (!el) return '';
    if (typeof el.getAttribute === 'function') return el.getAttribute('href') || '';
    if (el.attributes && el.attributes.href) return el.attributes.href;
    return el.href || '';
}

function getElTag(el) {
    return String(el?.tagName || el?.tag || '').toLowerCase();
}

function findFirstDocumentLink(node) {
    if (!node) return null;
    if (getElTag(node) === 'a') {
        const cls = String(node.className || '');
        if (!cls.includes('assistant-resource-citation')) {
            const resolved = resolveDocumentCoverFromHref(getElHref(node));
            if (resolved) return resolved;
        }
    }
    const kids = node.childNodes ? Array.from(node.childNodes) : (node.children ? Array.from(node.children) : []);
    for (const child of kids) {
        const found = findFirstDocumentLink(child);
        if (found) return found;
    }
    return null;
}

function enhanceDocumentCell(doc, td, addClassFn) {
    const docLink = findFirstDocumentLink(td);
    if (!docLink) return false;
    const kids = td.childNodes ? Array.from(td.childNodes) : (td.children ? Array.from(td.children) : []);
    if (kids.some(c => getElTag(c) === 'img' || String(c.className || '').includes('at-doc-cell'))) return false;

    const wrap = doc.createElement('div');
    wrap.className = 'at-doc-cell';

    const coverLink = doc.createElement('a');
    coverLink.className = 'at-doc-cover-link';
    coverLink.setAttribute('href', docLink.href);
    coverLink.setAttribute('tabindex', '-1');
    coverLink.setAttribute('aria-hidden', 'true');

    const img = doc.createElement('img');
    img.className = 'at-doc-cover document-cover-image';
    img.setAttribute('src', docLink.coverUrl);
    img.setAttribute('alt', '');
    img.setAttribute('loading', 'lazy');
    img.setAttribute('decoding', 'async');
    if (typeof img.addEventListener === 'function') {
        img.addEventListener('error', () => {
            coverLink.hidden = true;
        });
    }
    coverLink.append(img);

    const info = doc.createElement('div');
    info.className = 'at-doc-info';
    if (typeof td.replaceChildren === 'function') {
        for (const node of kids) info.append(node);
        wrap.append(coverLink, info);
        td.replaceChildren(wrap);
    } else {
        if (Array.isArray(td.children)) td.children.length = 0;
        for (const node of kids) info.append(node);
        wrap.append(coverLink, info);
        td.append(wrap);
    }
    if (typeof addClassFn === 'function') addClassFn(td, 'is-doc-cell');
    else td.className = td.className ? `${td.className} is-doc-cell` : 'is-doc-cell';
    return true;
}

/**
 * Unified Enhanced Table Renderer 2.0 (DOM-only, zero innerHTML, XSS-safe).
 */
export function renderEnhancedTable(doc, options) {
    const {
        headers = [],
        rows = [],
        aligns = [],
        schema = null,
        title = '',
        renderCellContent = null,
        pageSize: initialPageSize = null,
        incompleteNotice = '',
    } = options || {};

    const safeHeaders = headers.slice(0, MAX_COLS);
    const colCount = safeHeaders.length;
    const truncated = rows.length > MAX_ROWS;
    const safeRows = rows.slice(0, MAX_ROWS);

    const rawHeaders = safeHeaders.map(extractPlainText);
    const rawRows = safeRows.map(row => {
        const arr = Array.isArray(row) ? row.slice(0, colCount) : [];
        while (arr.length < colCount) arr.push('');
        return arr.map(extractPlainText);
    });

    // Detect rich schema per column
    const colSchemas = rawHeaders.map((h, colIdx) => {
        const samples = rawRows.slice(0, 60).map(r => r[colIdx] || '');
        const explicit = Array.isArray(schema) ? schema[colIdx] : (schema?.[h] || null);
        return detectColumnSchema(h, samples, explicit);
    });

    // Full-dataset baseline stats
    const fullColStats = colSchemas.map((cs, colIdx) =>
        rawRows.length >= 3 && cs.summable ? computeColumnStats(rawRows.map(r => r[colIdx]), cs) : null
    );

    const addClass = (el, cls) => {
        if (el.classList) el.classList.add(cls);
        else if (!String(el.className || '').split(/\s+/).includes(cls)) el.className = `${el.className || ''} ${cls}`.trim();
    };
    const removeClass = (el, cls) => {
        if (el.classList) el.classList.remove(cls);
        else el.className = String(el.className || '').split(/\s+/).filter(c => c && c !== cls).join(' ');
    };
    const toggleClass = (el, cls) => {
        if (el.classList) return el.classList.toggle(cls);
        const parts = String(el.className || '').split(/\s+/).filter(Boolean);
        const has = parts.includes(cls);
        el.className = (has ? parts.filter(c => c !== cls) : [...parts, cls]).join(' ');
        return !has;
    };
    const replaceKids = (parent, nodes) => {
        if (typeof parent.replaceChildren === 'function') parent.replaceChildren(...nodes);
        else if (Array.isArray(parent.children)) {
            parent.children.length = 0;
            parent.children.push(...nodes);
        }
    };

    const isMediumOrLarge = rawRows.length >= 5;
    const adaptivePageSize = initialPageSize ?? (rawRows.length >= 50 ? 25 : 0);

    // Pre-build row records preserving original order + searchable normalized text
    const rowRecords = safeRows.map((cells, rIdx) => {
        const rawVals = rawRows[rIdx];
        const normVals = rawVals.map(stripVietnameseDiacritics);
        return {
            origIndex: rIdx,
            cells: Array.isArray(cells) ? cells : rawVals,
            rawVals,
            normVals,
            normFull: normVals.join(' '),
            trEl: null, // lazily rendered for adaptive pagination!
        };
    });

    const state = {
        searchQuery: '',
        searchCol: -1, // -1 = all columns
        sortCol: -1,
        sortDir: 'none', // 'none' | 'asc' | 'desc'
        filters: new Map(), // colIdx -> { kind: 'exact'|'range', value?, min?, max? }
        pageSize: adaptivePageSize,
        page: 1,
        filteredRecords: [...rowRecords],
    };

    const card = doc.createElement('div');
    card.className = 'assistant-table-card';
    card.setAttribute('data-table-rows', String(rawRows.length));
    card.setAttribute('data-table-cols', String(colCount));
    if (colCount >= 5) addClass(card, 'is-wide-table');

    // Toolbar
    const toolbar = doc.createElement('div');
    toolbar.className = 'assistant-table-toolbar';

    const metaGroup = doc.createElement('div');
    metaGroup.className = 'assistant-table-meta-group';
    if (title) {
        const titleNode = doc.createElement('span');
        titleNode.className = 'assistant-table-title';
        titleNode.textContent = title;
        metaGroup.append(titleNode);
    }
    const meta = doc.createElement('span');
    meta.className = 'assistant-table-meta';
    meta.setAttribute('aria-live', 'polite');
    meta.textContent = `${rawRows.length} hàng · ${colCount} cột${truncated ? ' (giới hạn hiển thị)' : ''}`;
    metaGroup.append(meta);
    toolbar.append(metaGroup);

    const actions = doc.createElement('div');
    actions.className = 'assistant-table-actions';

    let searchInput = null;
    let searchColSelect = null;
    let clearSearchBtn = null;
    let filterToggleBtn = null;
    let filterBar = null;
    let resetAllBtn = null;

    const mkBtn = (label, titleText, onClick, extraCls = '') => {
        const btn = doc.createElement('button');
        btn.type = 'button';
        btn.className = extraCls ? `assistant-table-btn ${extraCls}` : 'assistant-table-btn';
        btn.textContent = label;
        btn.title = titleText;
        btn.setAttribute('aria-label', titleText);
        btn.addEventListener('click', onClick);
        return btn;
    };

    const flashBtn = (btn, tempText, fallbackText) => {
        const orig = fallbackText || btn.textContent;
        btn.textContent = tempText;
        setTimeout(() => { btn.textContent = orig; }, 1400);
    };

    if (isMediumOrLarge) {
        const searchWrap = doc.createElement('div');
        searchWrap.className = 'assistant-table-search-wrap';

        searchInput = doc.createElement('input');
        searchInput.type = 'search';
        searchInput.className = 'assistant-table-search';
        searchInput.placeholder = 'Tìm trong bảng…';
        searchInput.setAttribute('aria-label', 'Tìm kiếm trong bảng');

        searchColSelect = doc.createElement('select');
        searchColSelect.className = 'assistant-table-col-select';
        searchColSelect.setAttribute('aria-label', 'Phạm vi cột tìm kiếm');
        const allOpt = doc.createElement('option');
        allOpt.value = '-1';
        allOpt.textContent = 'Tất cả cột';
        searchColSelect.append(allOpt);
        rawHeaders.forEach((h, i) => {
            const opt = doc.createElement('option');
            opt.value = String(i);
            opt.textContent = h.slice(0, 26);
            searchColSelect.append(opt);
        });

        clearSearchBtn = mkBtn('×', 'Xóa từ khóa tìm kiếm', () => {
            searchInput.value = '';
            state.searchQuery = '';
            state.page = 1;
            applyPipeline();
        }, 'is-clear-search');
        clearSearchBtn.hidden = true;

        searchWrap.append(searchInput, searchColSelect, clearSearchBtn);
        actions.append(searchWrap);

        filterToggleBtn = mkBtn('Lọc', 'Mở bộ lọc dữ liệu bảng', () => {
            if (!filterBar) return;
            filterBar.hidden = !filterBar.hidden;
            filterToggleBtn.setAttribute('aria-expanded', String(!filterBar.hidden));
        });
        decorateButtonIcon(doc, filterToggleBtn, 'filter', 'Lọc');
        filterToggleBtn.setAttribute('aria-expanded', 'false');
        actions.append(filterToggleBtn);
    }

    const getActiveExportRows = () => state.filteredRecords.map(r => r.rawVals);

    const copyBtn = mkBtn('Sao chép', 'Sao chép bảng', async () => {
        const ok = await safeClipboardWrite(serializeTableToTsv(rawHeaders, getActiveExportRows()));
        flashCopyFeedback(doc, copyBtn, ok, 'Sao chép', 'copy');
    });
    decorateButtonIcon(doc, copyBtn, 'copy', 'Sao chép');

    // Overflow Export & View menu so toolbar stays clean & uncluttered
    const menuWrap = doc.createElement('div');
    menuWrap.className = 'assistant-table-menu-wrap';
    const menuBtn = mkBtn('Xuất ▾', 'Sao chép định dạng khác, xuất tệp và tùy chọn hiển thị', () => {
        toggleRichDropdown(doc, menuWrap, menuBtn, menuPanel);
    });
    menuBtn.setAttribute('aria-haspopup', 'menu');
    menuBtn.setAttribute('aria-expanded', 'false');

    const menuPanel = doc.createElement('div');
    menuPanel.className = 'assistant-table-menu';
    menuPanel.setAttribute('role', 'menu');
    menuPanel.hidden = true;

    const addMenuItem = (label, titleText, fn) => {
        if (/^(?:Xuất|In bảng)/u.test(label)) return null;
        const item = doc.createElement('button');
        item.type = 'button';
        item.className = 'assistant-table-menu-item';
        item.setAttribute('role', 'menuitem');
        item.textContent = label;
        item.title = titleText;
        item.addEventListener('click', () => {
            menuPanel.hidden = true;
            menuBtn.setAttribute('aria-expanded', 'false');
            fn(item);
        });
        menuPanel.append(item);
        return item;
    };

    addMenuItem('Sao chép Markdown', 'Sao chép bảng dưới dạng Markdown', async () => {
        const ok = await safeClipboardWrite(serializeTableToMarkdown(rawHeaders, getActiveExportRows(), aligns));
        flashBtn(copyBtn, ok ? 'Đã chép MD' : 'Lỗi chép', 'Sao chép');
    });
    addMenuItem('Sao chép TSV', 'Sao chép bảng dưới dạng TSV', async () => {
        const ok = await safeClipboardWrite(serializeTableToTsv(rawHeaders, getActiveExportRows()));
        flashBtn(copyBtn, ok ? 'Đã chép TSV' : 'Lỗi chép', 'Sao chép');
    });
    addMenuItem('Xuất CSV (UTF-8)', 'Tải tệp CSV an toàn chống CSV Injection', () => {
        triggerDownload(doc, serializeTableToCsv(rawHeaders, getActiveExportRows()), 'text/csv;charset=utf-8', 'edurepo-table.csv');
    });
    addMenuItem('Xuất Excel (.xls)', 'Tải tệp Excel SpreadsheetML', () => {
        triggerDownload(doc, serializeTableToExcelXml(rawHeaders, getActiveExportRows()), 'application/vnd.ms-excel;charset=utf-8', 'edurepo-table.xls');
    });
    addMenuItem('In bảng', 'In bảng dữ liệu hiện tại', () => {
        if (typeof globalThis.window?.print === 'function') globalThis.window.print();
    });
    addMenuItem('Chế độ gọn (Compact)', 'Bật hoặc tắt hiển thị gọn cho bảng nhiều cột', () => {
        toggleClass(card, 'is-compact');
    });
    if (colCount >= 4) {
        addMenuItem('Cố định cột đầu tiên', 'Bật hoặc tắt cố định cột đầu khi cuộn ngang', () => {
            toggleClass(card, 'is-sticky-first-col');
        });
    }
    menuWrap.append(menuBtn, menuPanel);

    const expandBtn = mkBtn('Phóng to', 'Mở bảng ở chế độ toàn màn hình', () => {
        if (getActiveRichModal() && activeTableModalCard === card) {
            closeActiveRichModal();
            decorateButtonIcon(doc, expandBtn, 'expand', 'Phóng to');
        } else {
            const openedModal = openFullscreenModal(doc, card, expandBtn);
            if (!openedModal) {
                const expanded = String(card.className || '').includes('is-expanded');
                decorateButtonIcon(doc, expandBtn, 'expand', expanded ? 'Thu gọn' : 'Phóng to');
            }
        }
    });
    decorateButtonIcon(doc, expandBtn, 'expand', 'Phóng to');

    let chartToggleBtn = null;
    let chartHost = null;
    let activeT2CPanel = null;
    const canVisualize = Boolean(
        tableChartBridge?.analyzeTableForChart
        && tableChartBridge?.createTableToChartPanel
        && tableChartBridge.analyzeTableForChart(rawHeaders, rawRows, colSchemas).chartable
    );
    if (canVisualize) {
        chartHost = doc.createElement('div');
        chartHost.className = 'assistant-table-chart-host';
        chartHost.hidden = true;

        const closeChartView = () => {
            if (activeT2CPanel) {
                activeT2CPanel._dispose?.();
                activeT2CPanel = null;
            }
            replaceKids(chartHost, []);
            chartHost.hidden = true;
            wrap.hidden = false;
            if (pagerBar) pagerBar.hidden = !(state.pageSize > 0 && state.filteredRecords.length > state.pageSize) && state.filteredRecords.length <= 25;
            chartToggleBtn.textContent = 'Biểu đồ';
            chartToggleBtn.setAttribute('aria-pressed', 'false');
        };

        chartToggleBtn = mkBtn('Biểu đồ', 'Tạo biểu đồ trực quan từ dữ liệu bảng này (0 API)', () => {
            if (!chartHost.hidden) {
                closeChartView();
                return;
            }
            if (diagramHost && !diagramHost.hidden) closeDiagramView();
            activeT2CPanel = tableChartBridge.createTableToChartPanel(doc, {
                title: title || '',
                headers: rawHeaders,
                getActiveRows: () => state.filteredRecords.map(r => r.rawVals),
                colSchemas,
                onClose: closeChartView,
            });
            if (!activeT2CPanel) return;
            replaceKids(chartHost, [activeT2CPanel]);
            wrap.hidden = true;
            if (pagerBar) pagerBar.hidden = true;
            chartHost.hidden = false;
            chartToggleBtn.textContent = 'Xem bảng';
            chartToggleBtn.setAttribute('aria-pressed', 'true');
        });
        decorateButtonIcon(doc, chartToggleBtn, 'chart', 'Biểu đồ');
        chartToggleBtn.setAttribute('aria-pressed', 'false');
        actions.append(chartToggleBtn);
    }

    let diagramToggleBtn = null;
    let diagramHost = null;
    let activeDiagramCard = null;
    const canDiagram = Boolean(
        tableDiagramBridge?.analyzeTableForDiagram
        && tableDiagramBridge?.buildMermaidFromTable
        && tableDiagramBridge?.renderDiagramCard
        && tableDiagramBridge.analyzeTableForDiagram(rawHeaders, rawRows).diagrammable
    );
    const closeDiagramView = () => {
        if (!diagramHost) return;
        if (activeDiagramCard) {
            tableDiagramBridge?.disposeDiagramCard?.(activeDiagramCard);
            activeDiagramCard = null;
        }
        replaceKids(diagramHost, []);
        diagramHost.hidden = true;
        wrap.hidden = false;
        if (pagerBar) pagerBar.hidden = !(state.pageSize > 0 && state.filteredRecords.length > state.pageSize) && state.filteredRecords.length <= 25;
        if (diagramToggleBtn) {
            decorateButtonIcon(doc, diagramToggleBtn, 'diagram', 'Sơ đồ');
            diagramToggleBtn.setAttribute('aria-pressed', 'false');
        }
    };
    if (canDiagram) {
        diagramHost = doc.createElement('div');
        diagramHost.className = 'assistant-table-diagram-host';
        diagramHost.hidden = true;

        diagramToggleBtn = mkBtn('Sơ đồ', 'Tạo sơ đồ trực quan từ bảng Source/Target này (0 API)', () => {
            if (!diagramHost.hidden) {
                closeDiagramView();
                return;
            }
            if (chartHost && !chartHost.hidden && chartToggleBtn) {
                chartToggleBtn.click();
            }
            const mermaidSrc = tableDiagramBridge.buildMermaidFromTable(
                rawHeaders,
                state.filteredRecords.map(r => r.rawVals)
            );
            if (!mermaidSrc) return;
            activeDiagramCard = tableDiagramBridge.renderDiagramCard(doc, mermaidSrc, {
                title: title || 'Sơ đồ từ bảng dữ liệu',
            });
            if (!activeDiagramCard) return;
            replaceKids(diagramHost, [activeDiagramCard]);
            wrap.hidden = true;
            if (pagerBar) pagerBar.hidden = true;
            diagramHost.hidden = false;
            decorateButtonIcon(doc, diagramToggleBtn, 'table', 'Xem bảng');
            diagramToggleBtn.setAttribute('aria-pressed', 'true');
        });
        decorateButtonIcon(doc, diagramToggleBtn, 'diagram', 'Sơ đồ');
        diagramToggleBtn.setAttribute('aria-pressed', 'false');
        actions.append(diagramToggleBtn);
    }

    actions.append(copyBtn, expandBtn);
    toolbar.append(actions);
    card.append(toolbar);

    // Collapsible Multi-Condition Filter Bar (for >= 5 rows)
    const filterInputs = [];
    if (isMediumOrLarge) {
        filterBar = doc.createElement('div');
        filterBar.className = 'assistant-table-filter-bar';
        filterBar.hidden = true;

        colSchemas.forEach((cs, colIdx) => {
            const distinct = [...new Set(rawRows.map(r => r[colIdx]).filter(Boolean))];
            if (cs.summable && (cs.type === 'INTEGER' || cs.type === 'DECIMAL' || cs.type === 'CURRENCY')) {
                const group = doc.createElement('div');
                group.className = 'assistant-table-filter-group';
                const lbl = doc.createElement('span');
                lbl.className = 'assistant-table-filter-label';
                lbl.textContent = `${rawHeaders[colIdx]}:`;
                const minIn = doc.createElement('input');
                minIn.type = 'number';
                minIn.className = 'assistant-table-filter-num';
                minIn.placeholder = 'Từ';
                minIn.setAttribute('aria-label', `${rawHeaders[colIdx]} tối thiểu`);
                const maxIn = doc.createElement('input');
                maxIn.type = 'number';
                maxIn.className = 'assistant-table-filter-num';
                maxIn.placeholder = 'Đến';
                maxIn.setAttribute('aria-label', `${rawHeaders[colIdx]} tối đa`);
                const onRange = () => {
                    const minVal = minIn.value === '' ? null : Number(minIn.value);
                    const maxVal = maxIn.value === '' ? null : Number(maxIn.value);
                    if (minVal === null && maxVal === null) state.filters.delete(colIdx);
                    else state.filters.set(colIdx, { kind: 'range', min: minVal, max: maxVal });
                    state.page = 1;
                    applyPipeline();
                };
                minIn.addEventListener('input', onRange);
                maxIn.addEventListener('input', onRange);
                group.append(lbl, minIn, maxIn);
                filterBar.append(group);
                filterInputs.push(() => { minIn.value = ''; maxIn.value = ''; });
            } else if (distinct.length >= 2 && distinct.length <= 15) {
                const group = doc.createElement('div');
                group.className = 'assistant-table-filter-group';
                const lbl = doc.createElement('span');
                lbl.className = 'assistant-table-filter-label';
                lbl.textContent = `${rawHeaders[colIdx]}:`;
                const sel = doc.createElement('select');
                sel.className = 'assistant-table-filter-select';
                sel.setAttribute('aria-label', `Lọc theo ${rawHeaders[colIdx]}`);
                const allO = doc.createElement('option');
                allO.value = '';
                allO.textContent = 'Tất cả';
                sel.append(allO);
                distinct.forEach(val => {
                    const o = doc.createElement('option');
                    o.value = val;
                    o.textContent = val.slice(0, 36);
                    sel.append(o);
                });
                sel.addEventListener('change', () => {
                    if (!sel.value) state.filters.delete(colIdx);
                    else state.filters.set(colIdx, { kind: 'exact', value: sel.value });
                    state.page = 1;
                    applyPipeline();
                });
                group.append(lbl, sel);
                filterBar.append(group);
                filterInputs.push(() => { sel.value = ''; });
            }
        });

        resetAllBtn = mkBtn('Đặt lại', 'Xóa tất cả bộ lọc, tìm kiếm và sắp xếp', () => {
            if (searchInput) searchInput.value = '';
            if (searchColSelect) searchColSelect.value = '-1';
            state.searchQuery = '';
            state.searchCol = -1;
            state.filters.clear();
            filterInputs.forEach(fn => fn());
            state.sortCol = -1;
            state.sortDir = 'none';
            state.page = 1;
            updateHeaderSortIndicators();
            applyPipeline();
        }, 'is-reset-btn');
        filterBar.append(resetAllBtn);
        card.append(filterBar);
    }

    // Scrollable Table Region
    const wrap = doc.createElement('div');
    wrap.className = 'assistant-table-wrap';
    wrap.setAttribute('tabindex', '0');
    wrap.setAttribute('role', 'region');
    wrap.setAttribute('aria-label', title ? `Bảng dữ liệu: ${title}` : 'Bảng dữ liệu trong câu trả lời');

    const table = doc.createElement('table');
    table.className = 'assistant-smart-table';

    // THEAD with 3-state sort (asc -> desc -> none)
    const thead = doc.createElement('thead');
    const headTr = doc.createElement('tr');
    const thNodes = [];

    const updateHeaderSortIndicators = () => {
        thNodes.forEach(({ th, sortIcon }, idx) => {
            if (state.sortCol !== idx || state.sortDir === 'none') {
                th.setAttribute('aria-sort', 'none');
                sortIcon.textContent = '⇅';
            } else {
                th.setAttribute('aria-sort', state.sortDir === 'asc' ? 'ascending' : 'descending');
                sortIcon.textContent = state.sortDir === 'asc' ? '↑' : '↓';
            }
        });
    };

    safeHeaders.forEach((cell, colIdx) => {
        const cs = colSchemas[colIdx];
        const th = doc.createElement('th');
        th.scope = 'col';
        th.className = `at-col-${cs.colClass}`;
        if (aligns[colIdx]) addClass(th, `at-align-${aligns[colIdx]}`);
        th.setAttribute('aria-sort', 'none');
        th.setAttribute('data-col-type', cs.type);
        th.tabIndex = 0;

        const labelSpan = doc.createElement('span');
        labelSpan.className = 'at-th-label';
        if (typeof renderCellContent === 'function') {
            renderCellContent(labelSpan, cell);
        } else {
            labelSpan.textContent = rawHeaders[colIdx];
        }
        const sortIcon = doc.createElement('span');
        sortIcon.className = 'at-sort-icon';
        sortIcon.setAttribute('aria-hidden', 'true');
        sortIcon.textContent = '⇅';
        th.append(labelSpan, sortIcon);

        const doSort = () => {
            if (state.sortCol !== colIdx) {
                state.sortCol = colIdx;
                state.sortDir = 'asc';
            } else if (state.sortDir === 'asc') {
                state.sortDir = 'desc';
            } else {
                state.sortCol = -1;
                state.sortDir = 'none';
            }
            state.page = 1;
            updateHeaderSortIndicators();
            applyPipeline();
        };
        th.addEventListener('click', doSort);
        th.addEventListener('keydown', (e) => {
            if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); doSort(); }
        });
        thNodes.push({ th, sortIcon });
        headTr.append(th);
    });
    thead.append(headTr);
    table.append(thead);

    // Lazily builds a single <tr> node once (preserving citations, links, and conditional styling)
    const buildRowElement = (rec) => {
        if (rec.trEl) return rec.trEl;
        const tr = doc.createElement('tr');
        tr.setAttribute('data-orig-index', String(rec.origIndex));

        for (let colIdx = 0; colIdx < colCount; colIdx++) {
            const cs = colSchemas[colIdx];
            const td = doc.createElement('td');
            const rawVal = rec.rawVals[colIdx] ?? '';
            const cellToken = rec.cells[colIdx];
            td.className = `at-col-${cs.colClass}`;
            if (aligns[colIdx]) addClass(td, `at-align-${aligns[colIdx]}`);
            td.setAttribute('data-raw-value', rawVal);
            td.title = 'Nhấn đúp để sao chép ô (Shift+nhấn đúp để sao chép hàng)';

            // Cautious conditional formatting: min/max highlight only on clear positive/comparable numeric metrics
            const stats = fullColStats[colIdx];
            if (stats && stats.max !== stats.min && !NEGATIVE_METRIC_COL_RE.test(cs.header)) {
                const parsed = parseNumericValue(rawVal);
                if (parsed && (parsed.kind === 'number' || parsed.kind === 'currency')) {
                    const isPositiveMetric = POSITIVE_METRIC_COL_RE.test(cs.header);
                    if (parsed.value === stats.max) addClass(td, isPositiveMetric ? 'is-max-val' : 'is-max-neutral');
                    else if (parsed.value === stats.min) addClass(td, isPositiveMetric ? 'is-min-val' : 'is-min-neutral');
                }
            }

            const statusMeta = cs.type === 'STATUS' ? classifyStatus(rawVal) : null;
            const pctParsed = cs.type === 'PERCENTAGE' ? parseNumericValue(rawVal) : null;

            if (typeof renderCellContent === 'function') {
                renderCellContent(td, cellToken);
                // Auto-display book cover thumbnail when cell links to an EduRepo document
                enhanceDocumentCell(doc, td, addClass);
                // Enhance plain status cell without disturbing links/citations (HTMLCollection-safe!)
                const childArr = td.children ? Array.from(td.children) : [];
                if (statusMeta && (childArr.length === 0 || childArr.every(c => c.tag === '#text'))) {
                    td.textContent = '';
                    const badge = doc.createElement('span');
                    badge.className = `at-status-badge is-${statusMeta.tone}`;
                    badge.textContent = `${statusMeta.icon} ${statusMeta.label}`;
                    td.append(badge);
                }
            } else if (statusMeta) {
                const badge = doc.createElement('span');
                badge.className = `at-status-badge is-${statusMeta.tone}`;
                badge.textContent = `${statusMeta.icon} ${statusMeta.label}`;
                td.append(badge);
            } else if (pctParsed && pctParsed.kind === 'percent' && pctParsed.value >= 0 && pctParsed.value <= 100) {
                const barWrap = doc.createElement('div');
                barWrap.className = 'at-progress-cell';
                const valSpan = doc.createElement('span');
                valSpan.className = 'at-progress-val';
                valSpan.textContent = rawVal;
                const track = doc.createElement('div');
                track.className = 'at-progress-track';
                track.setAttribute('aria-hidden', 'true');
                const fill = doc.createElement('div');
                fill.className = 'at-progress-fill';
                if (fill.style) fill.style.width = `${Math.round(pctParsed.value)}%`;
                else fill.setAttribute('data-pct', String(Math.round(pctParsed.value)));
                track.append(fill);
                barWrap.append(valSpan, track);
                td.append(barWrap);
            } else if (cs.type === 'URL' && isSafeUrl(rawVal)) {
                const a = doc.createElement('a');
                a.href = rawVal;
                a.textContent = rawVal;
                a.setAttribute('target', '_blank');
                a.setAttribute('rel', 'noopener noreferrer');
                td.append(a);
            } else {
                td.textContent = formatSmartCell(rawVal, cs.colClass, cs);
            }

            td.addEventListener('dblclick', (e) => {
                const textToCopy = e?.shiftKey ? rec.rawVals.join('\t') : rawVal;
                safeClipboardWrite(textToCopy);
                addClass(td, 'is-copied');
                setTimeout(() => removeClass(td, 'is-copied'), 700);
            });

            tr.append(td);
        }
        rec.trEl = tr;
        return tr;
    };

    const tbody = doc.createElement('tbody');
    table.append(tbody);

    // Dynamic TFOOT (scope-aware: Toàn bộ vs Đã lọc vs Trang hiện tại)
    const hasSummaryRow = false; // Do not invent aggregate content in a conversational answer.
    let tfoot = null;
    if (hasSummaryRow) {
        tfoot = doc.createElement('tfoot');
        table.append(tfoot);
    }

    const renderFooter = (activeRecords, isFiltered) => {
        if (!tfoot) return;
        const footTr = doc.createElement('tr');
        const scopeLabel = isFiltered ? 'Tổng / TB (đã lọc)' : 'Tổng / TB (toàn bộ)';
        for (let colIdx = 0; colIdx < colCount; colIdx++) {
            const cs = colSchemas[colIdx];
            const td = doc.createElement('td');
            td.className = `at-col-${cs.colClass}`;
            const st = cs.summable && activeRecords.length >= 2
                ? computeColumnStats(activeRecords.map(r => r.rawVals[colIdx]), cs)
                : null;
            if (colIdx === 0 && !st) {
                td.textContent = scopeLabel;
                addClass(td, 'at-summary-label');
            } else if (st) {
                const fmt = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 });
                const unitSuffix = st.unit ? ` ${st.unit}` : '';
                td.textContent = `${fmt.format(st.sum)}${unitSuffix} (TB: ${fmt.format(st.avg)})`;
                td.title = `Tổng: ${fmt.format(st.sum)} · Trung bình: ${fmt.format(st.avg)} · Trung vị: ${fmt.format(st.median)} · Min: ${fmt.format(st.min)} · Max: ${fmt.format(st.max)}`;
                addClass(td, 'at-summary-val');
            } else {
                td.textContent = '';
            }
            footTr.append(td);
        }
        replaceKids(tfoot, [footTr]);
    };

    // Adaptive Pagination Footer (only rendered for >= 50 rows or explicit pageSize)
    let pagerBar = null;
    let pagerInfo = null;
    let prevBtn = null;
    let nextBtn = null;
    let pageSizeSelect = null;

    if (adaptivePageSize > 0) {
        pagerBar = doc.createElement('div');
        pagerBar.className = 'assistant-table-pager';

        pagerInfo = doc.createElement('span');
        pagerInfo.className = 'assistant-table-pager-info';

        const pagerControls = doc.createElement('div');
        pagerControls.className = 'assistant-table-pager-controls';

        pageSizeSelect = doc.createElement('select');
        pageSizeSelect.className = 'assistant-table-col-select';
        pageSizeSelect.setAttribute('aria-label', 'Số hàng mỗi trang');
        [25, 50, 100, 0].forEach(sz => {
            const opt = doc.createElement('option');
            opt.value = String(sz);
            opt.textContent = sz === 0 ? 'Tất cả' : `${sz} / trang`;
            if (sz === state.pageSize) opt.selected = true;
            pageSizeSelect.append(opt);
        });
        pageSizeSelect.addEventListener('change', () => {
            state.pageSize = Number(pageSizeSelect.value);
            state.page = 1;
            applyPipeline();
        });

        prevBtn = mkBtn('← Trước', 'Trang trước', () => {
            if (state.page > 1) { state.page--; applyPipeline(); }
        });
        nextBtn = mkBtn('Sau →', 'Trang tiếp theo', () => {
            const totalPages = state.pageSize > 0 ? Math.max(1, Math.ceil(state.filteredRecords.length / state.pageSize)) : 1;
            if (state.page < totalPages) { state.page++; applyPipeline(); }
        });

        pagerControls.append(pageSizeSelect, prevBtn, nextBtn);
        pagerBar.append(pagerInfo, pagerControls);
    }

    // Core Filter + Search + Sort + Paginate + Render pipeline
    const applyPipeline = () => {
        const qNorm = stripVietnameseDiacritics(state.searchQuery).trim();
        const isFiltered = Boolean(qNorm) || state.filters.size > 0;

        let list = rowRecords.filter(rec => {
            if (qNorm) {
                if (state.searchCol >= 0 && state.searchCol < colCount) {
                    if (!rec.normVals[state.searchCol].includes(qNorm)) return false;
                } else if (!rec.normFull.includes(qNorm)) {
                    return false;
                }
            }
            for (const [colIdx, cond] of state.filters.entries()) {
                const raw = rec.rawVals[colIdx] ?? '';
                if (cond.kind === 'exact' && raw !== cond.value) return false;
                if (cond.kind === 'range') {
                    const p = parseNumericValue(raw);
                    if (!p) return false;
                    if (cond.min !== null && p.value < cond.min) return false;
                    if (cond.max !== null && p.value > cond.max) return false;
                }
            }
            return true;
        });

        if (state.sortCol >= 0 && state.sortDir !== 'none') {
            const colIdx = state.sortCol;
            const cs = colSchemas[colIdx];
            const dir = state.sortDir === 'asc' ? 1 : -1;
            list = [...list].sort((a, b) => {
                const cmp = compareCells(a.rawVals[colIdx], b.rawVals[colIdx], cs);
                return cmp !== 0 ? cmp * dir : a.origIndex - b.origIndex;
            });
        }

        state.filteredRecords = list;

        const totalFiltered = list.length;
        let visibleSlice = list;
        let totalPages = 1;
        if (state.pageSize > 0 && totalFiltered > state.pageSize) {
            totalPages = Math.max(1, Math.ceil(totalFiltered / state.pageSize));
            if (state.page > totalPages) state.page = totalPages;
            const start = (state.page - 1) * state.pageSize;
            visibleSlice = list.slice(start, start + state.pageSize);
        } else {
            state.page = 1;
        }

        if (visibleSlice.length === 0) {
            const emptyTr = doc.createElement('tr');
            emptyTr.className = 'assistant-table-empty-row';
            const emptyTd = doc.createElement('td');
            emptyTd.setAttribute('colspan', String(Math.max(1, colCount)));
            emptyTd.textContent = 'Không tìm thấy kết quả phù hợp.';
            emptyTr.append(emptyTd);
            replaceKids(tbody, [emptyTr]);
        } else {
            const renderedRows = visibleSlice.map(rec => {
                const tr = buildRowElement(rec);
                clearSearchHighlights(doc, tr);
                if (qNorm) {
                    const cells = tr.children || [];
                    if (state.searchCol >= 0 && cells[state.searchCol]) {
                        applySearchHighlight(doc, cells[state.searchCol], qNorm);
                    } else {
                        for (let i = 0; i < cells.length; i++) applySearchHighlight(doc, cells[i], qNorm);
                    }
                }
                return tr;
            });
            replaceKids(tbody, renderedRows);
        }

        if (clearSearchBtn) clearSearchBtn.hidden = !qNorm;
        meta.textContent = isFiltered
            ? `${totalFiltered}/${rawRows.length} hàng · ${colCount} cột`
            : `${rawRows.length} hàng · ${colCount} cột${truncated ? ' (giới hạn hiển thị)' : ''}`;

        if (pagerBar) {
            const showPager = state.pageSize > 0 && totalFiltered > state.pageSize;
            pagerBar.hidden = !showPager && totalFiltered <= 25;
            const startNum = totalFiltered === 0 ? 0 : (state.page - 1) * (state.pageSize || totalFiltered) + 1;
            const endNum = state.pageSize > 0 ? Math.min(totalFiltered, state.page * state.pageSize) : totalFiltered;
            pagerInfo.textContent = `Hiển thị ${startNum}–${endNum} / ${totalFiltered} hàng (Trang ${state.page}/${totalPages})`;
            prevBtn.disabled = state.page <= 1;
            nextBtn.disabled = state.page >= totalPages;
        }

        renderFooter(list, isFiltered);
        if (activeT2CPanel && chartHost && !chartHost.hidden) {
            activeT2CPanel._refreshPreview?.();
        }
    };

    // Debounced, Vietnamese IME-safe search listener (never disrupts UniKey Telex/VNI composition)
    if (searchInput) {
        let debounceTimer = null;
        bindImeSafeInput(searchInput, () => {
            state.searchQuery = String(searchInput.value || '');
            state.page = 1;
            if (debounceTimer) clearTimeout(debounceTimer);
            if (rawRows.length < 50 || !state.searchQuery) {
                applyPipeline();
            } else {
                debounceTimer = setTimeout(applyPipeline, 150);
            }
        });
        searchColSelect.addEventListener('change', () => {
            state.searchCol = Number(searchColSelect.value);
            state.page = 1;
            applyPipeline();
        });
    }

    // Initial render
    applyPipeline();

    wrap.append(table);
    card.append(wrap);
    if (chartHost) card.append(chartHost);
    if (diagramHost) card.append(diagramHost);
    if (pagerBar) card.append(pagerBar);

    if (incompleteNotice) {
        const notice = doc.createElement('div');
        notice.className = 'assistant-table-notice';
        notice.setAttribute('role', 'status');
        notice.textContent = incompleteNotice;
        card.append(notice);
    }

    return card;
}
