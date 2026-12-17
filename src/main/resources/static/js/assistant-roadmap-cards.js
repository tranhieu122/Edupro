/**
 * EduRepo ChatGPT-5-Grade Visual Roadmap, Resource & Time-Split Card Renderers.
 * 100% pure DOM API · ZERO innerHTML · ZERO external dependencies · XSS-hardened.
 * Compatible with both browser DOM and minimal mock Element test harnesses
 * (never assigns svg.className, guards .classList/.style/.dataset/.replaceChildren).
 */

const SVG_NS = 'http://www.w3.org/2000/svg';
const MAX_JSON_CHARS = 50_000;
const MAX_ROADMAP_STEPS = 24;
const MAX_RESOURCE_ITEMS = 24;
const MAX_TIMESPLIT_SEGMENTS = 12;
const FORBIDDEN_KEYS = new Set(['__proto__', 'prototype', 'constructor']);

const RICH_CARD_FENCE_LANGS = new Set(['roadmap', 'resources', 'time-split', 'timesplit', 'kpi-strip', 'metrics', 'week-plan', 'weekplan']);

const VALID_ACCENTS = new Set(['slate', 'teal', 'blue', 'indigo', 'violet', 'emerald', 'amber', 'rose']);
const ACCENT_SYNONYMS = {
    gray: 'slate',
    grey: 'slate',
    neutral: 'slate',
    zinc: 'slate',
    cyan: 'teal',
    aqua: 'teal',
    sky: 'blue',
    navy: 'indigo',
    purple: 'violet',
    lavender: 'violet',
    green: 'emerald',
    mint: 'emerald',
    orange: 'amber',
    yellow: 'amber',
    gold: 'amber',
    red: 'rose',
    pink: 'rose',
    crimson: 'rose',
};

const ROADMAP_ACCENT_CYCLE = ['slate', 'slate', 'teal', 'teal', 'blue', 'blue', 'violet'];
const RESOURCE_ACCENT_CYCLE = ['blue', 'teal', 'amber', 'indigo', 'violet', 'emerald', 'slate', 'rose'];
const TIMESPLIT_ACCENT_CYCLE = ['slate', 'blue', 'teal', 'amber', 'indigo', 'violet', 'emerald', 'rose'];

const ACCENT_PALETTE = {
    slate: { bar: '#64748b', bg: '#f1f5f9', bgEnd: '#e2e8f0', text: '#334155', border: '#cbd5e1' },
    teal: { bar: '#0d9488', bg: '#f0fdfa', bgEnd: '#ccfbf1', text: '#115e59', border: '#99f6e4' },
    blue: { bar: '#2563eb', bg: '#eff6ff', bgEnd: '#dbeafe', text: '#1e40af', border: '#bfdbfe' },
    indigo: { bar: '#4f46e5', bg: '#eef2ff', bgEnd: '#e0e7ff', text: '#3730a3', border: '#c7d2fe' },
    violet: { bar: '#7c3aed', bg: '#f5f3ff', bgEnd: '#ede9fe', text: '#5b21b6', border: '#ddd6fe' },
    emerald: { bar: '#059669', bg: '#ecfdf5', bgEnd: '#d1fae5', text: '#065f46', border: '#a7f3d0' },
    amber: { bar: '#d97706', bg: '#fffbeb', bgEnd: '#fef3c7', text: '#92400e', border: '#fde68a' },
    rose: { bar: '#e11d48', bg: '#fff1f2', bgEnd: '#ffe4e6', text: '#9f1239', border: '#fecdd3' },
};

const LOCAL_COVER_ROUTE_RE = /^\/(?:documents|repository)\/[1-9]\d*\/cover(?:\?v=[0-9a-zA-Z._-]+)?$/;

export function isRichCardFenceLang(lang) {
    return RICH_CARD_FENCE_LANGS.has(String(lang || '').trim().toLowerCase());
}

function cleanText(value, maxLen = 400) {
    if (value === null || value === undefined) return '';
    const text = String(value).replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/g, '').trim();
    if (!text) return '';
    return text.length > maxLen ? text.slice(0, maxLen).trimEnd() + '…' : text;
}

function repairMinorJsonTypos(raw) {
    let s = raw.trim();
    // 1. Fix duplicated or stray orphan object key before a real "key": value pair
    //    e.g. {"provider":"Helsinki","description","description":"Khóa học..."}
    s = s.replace(/([,{]\s*)"([A-Za-z0-9_]+)"\s*,\s*"\2"\s*:/g, '$1"$2":');
    s = s.replace(/([,{]\s*)"[A-Za-z0-9_]+"\s*,\s*("[A-Za-z0-9_]+"\s*:)/g, '$1$2');
    // 2. Remove trailing commas before closing object/array brackets
    s = s.replace(/,\s*([}\]])/g, '$1');
    // 3. Insert missing comma between adjacent objects }{
    s = s.replace(/}\s*\{/g, '},{');
    return s;
}

function safeParseJson(raw) {
    if (typeof raw !== 'string') return null;
    const trimmed = raw.trim();
    if (!trimmed || trimmed.length > MAX_JSON_CHARS) return null;
    if (!(trimmed.startsWith('{') || trimmed.startsWith('['))) return null;
    const reviver = (key, value) => (FORBIDDEN_KEYS.has(key) ? undefined : value);
    try {
        return JSON.parse(trimmed, reviver);
    } catch {
        const repaired = repairMinorJsonTypos(trimmed);
        if (repaired === trimmed) return null;
        try {
            return JSON.parse(repaired, reviver);
        } catch {
            return null;
        }
    }
}

function sanitizeCustomColor(raw) {
    const str = String(raw ?? '').trim();
    if (/^#[0-9a-f]{3,8}$/i.test(str) || /^(?:rgb|hsl)a?\([\d\s.,%/-]+\)$/i.test(str)) {
        return str;
    }
    return null;
}

function resolveAccent(rawColor, fallbackAccent = 'slate') {
    const token = String(rawColor ?? '').trim().toLowerCase();
    if (VALID_ACCENTS.has(token)) {
        return { accent: token, customColor: null };
    }
    if (ACCENT_SYNONYMS[token]) {
        return { accent: ACCENT_SYNONYMS[token], customColor: null };
    }
    const customColor = sanitizeCustomColor(rawColor);
    return { accent: fallbackAccent, customColor };
}

/**
 * Allows internal relative paths (`/...` without `//` or `\`) and safe `http://`/`https://` URLs
 * without embedded credentials or control characters. Rejects `javascript:`, `data:`, `vbscript:`, etc.
 */
export function sanitizeResourceLinkUrl(raw) {
    if (typeof raw !== 'string') return null;
    const trimmed = raw.trim();
    if (!trimmed || /[\u0000-\u001f\u007f]/.test(trimmed)) return null;
    if (trimmed.startsWith('/')) {
        if (trimmed.startsWith('//') || trimmed.includes('\\')) return null;
        return trimmed;
    }
    try {
        const parsed = new URL(trimmed);
        if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null;
        if (parsed.username || parsed.password) return null;
        if (!parsed.hostname) return null;
        return parsed.href;
    } catch {
        return null;
    }
}

/**
 * Allows local EduRepo cover endpoints (`/documents/{id}/cover`, `/repository/{id}/cover`)
 * or safe `https://` URLs without credentials or control characters.
 * Rejects `http:`, `data:`, `javascript:`, `file:`, etc.
 */
export function sanitizeCoverUrl(raw) {
    if (typeof raw !== 'string') return null;
    const trimmed = raw.trim();
    if (!trimmed || /[\u0000-\u001f\u007f]/.test(trimmed)) return null;
    if (LOCAL_COVER_ROUTE_RE.test(trimmed)) {
        return trimmed;
    }
    try {
        const parsed = new URL(trimmed);
        if (parsed.protocol !== 'https:') return null;
        if (parsed.username || parsed.password) return null;
        if (!parsed.hostname) return null;
        return parsed.href;
    } catch {
        return null;
    }
}

/**
 * Extracts a crisp 2–4 character monogram from a course/book title for fallback emblem covers.
 */
export function extractMonogram(title, provider = '') {
    const src = cleanText(title, 120) || cleanText(provider, 80) || 'ED';
    // Match short leading alphanumeric code tokens like CS50, CS50x, SQL, MIT, AWS, DSA, OOP, JDK
    const codeMatch = src.match(/^([A-Za-z]{2,4}\d{0,2}[A-Za-z]?)(?:[\s:–—\-]|$)/);
    if (codeMatch) {
        const token = codeMatch[1];
        if (/\d/.test(token) || token === token.toUpperCase()) {
            return token.slice(0, 4).toUpperCase();
        }
    }
    const words = src
        .replace(/[^\p{L}\p{N}\s]+/gu, ' ')
        .trim()
        .split(/\s+/)
        .filter(Boolean);
    if (words.length === 0) return 'ED';
    if (words.length === 1) {
        return words[0].slice(0, 3).toUpperCase();
    }
    const stopWords = new Set(['va', 'và', 'cua', 'của', 'cho', 'voi', 'với', 'the', 'of', 'and', 'for', 'to', 'in', 'on', 'a', 'an']);
    const meaningful = words.filter(w => !stopWords.has(w.toLowerCase()));
    const chosen = meaningful.length >= 2 ? meaningful : words;
    return chosen.slice(0, 3).map(w => [...w][0] || '').join('').toUpperCase().slice(0, 3) || 'ED';
}

function createSvgNode(doc, tag, attrs = {}) {
    const node = doc.createElementNS(SVG_NS, tag);
    for (const [key, val] of Object.entries(attrs)) {
        if (val !== undefined && val !== null) {
            node.setAttribute(key, String(val));
        }
    }
    return node;
}

function createResourceFallbackSvg(doc, item) {
    const palette = ACCENT_PALETTE[item.accent] || ACCENT_PALETTE.slate;
    const monogram = extractMonogram(item.title, item.provider);
    const badgeHint = cleanText(item.badge || '', 14);

    const svg = createSvgNode(doc, 'svg', {
        class: 'assistant-resource-fallback',
        'data-accent': item.accent,
        viewBox: '0 0 108 108',
        width: '108',
        height: '108',
        role: 'img',
        'aria-label': item.title,
    });

    svg.append(
        createSvgNode(doc, 'rect', {
            x: '0',
            y: '0',
            width: '108',
            height: '108',
            rx: '14',
            fill: '#f7f8fa',
        }),
        createSvgNode(doc, 'circle', {
            cx: '90',
            cy: '18',
            r: '4.5',
            fill: palette.bar,
        }),
        createSvgNode(doc, 'rect', {
            x: '1',
            y: '1',
            width: '106',
            height: '106',
            rx: '13',
            fill: 'none',
            stroke: '#e5e7eb',
            'stroke-width': '1.25',
        })
    );

    const monoText = createSvgNode(doc, 'text', {
        x: '54',
        y: badgeHint ? '50' : '56',
        'text-anchor': 'middle',
        'dominant-baseline': 'central',
        'font-size': monogram.length >= 4 ? '21' : monogram.length === 3 ? '24' : '28',
        'font-weight': '800',
        'letter-spacing': '-0.02em',
        fill: '#111827',
    });
    monoText.textContent = monogram;
    svg.append(monoText);

    if (badgeHint) {
        const subText = createSvgNode(doc, 'text', {
            x: '54',
            y: '79',
            'text-anchor': 'middle',
            'dominant-baseline': 'central',
            'font-size': '10',
            'font-weight': '600',
            'letter-spacing': '0.02em',
            fill: '#4b5563',
        });
        subText.textContent = badgeHint;
        svg.append(subText);
    }

    return svg;
}

function replaceContainerWithNode(container, replacement) {
    if (typeof container.replaceChildren === 'function') {
        container.replaceChildren(replacement);
        return;
    }
    if (Array.isArray(container.children)) {
        container.children.length = 0;
        container.append(replacement);
    }
}

// ============================================================================
// 1. Vertical Timeline Roadmap Card (```roadmap)
// ============================================================================

export function parseRoadmapJsonBlock(raw) {
    const parsed = safeParseJson(raw);
    if (!parsed || typeof parsed !== 'object') return null;

    const rawSteps = Array.isArray(parsed)
        ? parsed
        : (Array.isArray(parsed.steps)
            ? parsed.steps
            : (Array.isArray(parsed.items)
                ? parsed.items
                : (Array.isArray(parsed.milestones) ? parsed.milestones : null)));
    if (!rawSteps || rawSteps.length === 0) return null;

    const title = Array.isArray(parsed) ? '' : cleanText(parsed.title ?? parsed.heading ?? '', 200);
    const steps = [];

    for (let i = 0; i < rawSteps.length && steps.length < MAX_ROADMAP_STEPS; i++) {
        const item = rawSteps[i];
        if (!item || typeof item !== 'object' || Array.isArray(item)) continue;

        const period = cleanText(item.period ?? item.label ?? item.phase ?? item.month ?? item.week ?? '', 80);
        const stepTitle = cleanText(item.title ?? item.name ?? item.heading ?? '', 200);
        const rawSubtitle = item.subtitle ?? item.topics ?? item.description ?? item.summary ?? '';
        const subtitle = Array.isArray(rawSubtitle)
            ? cleanText(rawSubtitle.map(v => cleanText(v, 100)).filter(Boolean).join(', '), 420)
            : cleanText(rawSubtitle, 420);

        if (!stepTitle && !period) continue;

        const defaultAccent = ROADMAP_ACCENT_CYCLE[steps.length % ROADMAP_ACCENT_CYCLE.length];
        const { accent, customColor } = resolveAccent(item.color ?? item.accent, defaultAccent);

        steps.push({
            period,
            title: stepTitle || period,
            subtitle,
            accent,
            customColor,
        });
    }

    if (steps.length === 0) return null;
    return { title, steps };
}

export function renderRoadmapCard(doc, spec) {
    if (!spec || !Array.isArray(spec.steps) || spec.steps.length === 0) return null;

    const section = doc.createElement('section');
    section.className = 'assistant-roadmap-card';
    section.setAttribute('aria-label', spec.title || 'Tổng quan lộ trình học tập');

    if (spec.title) {
        const header = doc.createElement('div');
        header.className = 'assistant-roadmap-header';
        const heading = doc.createElement('h4');
        heading.className = 'assistant-roadmap-card-title';
        heading.textContent = spec.title;
        header.append(heading);
        section.append(header);
    }

    for (const step of spec.steps) {
        const row = doc.createElement('div');
        row.className = 'assistant-roadmap-step';
        row.setAttribute('data-accent', step.accent);

        const bar = doc.createElement('span');
        bar.className = 'assistant-roadmap-bar';
        bar.setAttribute('aria-hidden', 'true');
        if (step.customColor) {
            bar.setAttribute('style', `background-color:${step.customColor}`);
        }

        const body = doc.createElement('div');
        body.className = 'assistant-roadmap-body';

        if (step.period) {
            const periodEl = doc.createElement('span');
            periodEl.className = 'assistant-roadmap-period';
            periodEl.textContent = step.period;
            body.append(periodEl);
        }

        if (step.title) {
            const titleEl = doc.createElement('strong');
            titleEl.className = 'assistant-roadmap-title';
            titleEl.textContent = step.title;
            body.append(titleEl);
        }

        if (step.subtitle) {
            const subtitleEl = doc.createElement('p');
            subtitleEl.className = 'assistant-roadmap-subtitle';
            subtitleEl.textContent = step.subtitle;
            body.append(subtitleEl);
        }

        row.append(bar, body);
        section.append(row);
    }

    return section;
}

// ============================================================================
// 2. Editorial Course & Book Resource Cards (```resources)
// ============================================================================

/**
 * Resolves a real, direct official destination URL (official documentation, university MOOC,
 * book homepage, or learning platform catalog page) when the LLM omits `url` on an external
 * resource card — avoiding unnecessary Google Search detours.
 */
const OFFICIAL_RESOURCE_DESTINATIONS = [
    // MDN Web Docs
    { match: (t, p) => (t.includes('mdn') || p.includes('mozilla')) && /\bhttp\b/.test(t), url: 'https://developer.mozilla.org/en-US/docs/Web/HTTP/Overview', label: 'Đọc trên MDN' },
    { match: (t, p) => (t.includes('mdn') || p.includes('mozilla')) && /\b(javascript|js)\b/.test(t), url: 'https://developer.mozilla.org/en-US/docs/Web/JavaScript', label: 'Đọc trên MDN' },
    { match: (t, p) => (t.includes('mdn') || p.includes('mozilla')) && /\bhtml\b/.test(t), url: 'https://developer.mozilla.org/en-US/docs/Web/HTML', label: 'Đọc trên MDN' },
    { match: (t, p) => (t.includes('mdn') || p.includes('mozilla')) && /\bcss\b/.test(t), url: 'https://developer.mozilla.org/en-US/docs/Web/CSS', label: 'Đọc trên MDN' },
    { match: (t, p) => t.includes('mdn') || p.includes('mozilla'), url: 'https://developer.mozilla.org/en-US/docs/Learn', label: 'Đọc trên MDN' },

    // University MOOCs & Open Curricula
    { match: t => t.includes('cs50') && (t.includes('sql') || t.includes('database')), url: 'https://cs50.harvard.edu/sql/', label: 'Truy cập khóa học' },
    { match: t => t.includes('cs50p') || (t.includes('cs50') && t.includes('python')), url: 'https://cs50.harvard.edu/python/', label: 'Truy cập khóa học' },
    { match: t => t.includes('cs50w') || (t.includes('cs50') && t.includes('web')), url: 'https://cs50.harvard.edu/web/', label: 'Truy cập khóa học' },
    { match: t => t.includes('cs50') && /\bai\b/.test(t), url: 'https://cs50.harvard.edu/ai/', label: 'Truy cập khóa học' },
    { match: t => t.includes('cs50'), url: 'https://cs50.harvard.edu/x/', label: 'Truy cập khóa học' },
    { match: (t, p) => (t.includes('mooc.fi') || p.includes('helsinki')) && t.includes('java'), url: 'https://java-programming.mooc.fi/', label: 'Truy cập khóa học' },
    { match: (t, p) => (t.includes('mooc.fi') || p.includes('helsinki')) && t.includes('python'), url: 'https://programming-24.mooc.fi/', label: 'Truy cập khóa học' },
    { match: t => t.includes('full stack open') || t.includes('fullstackopen'), url: 'https://fullstackopen.com/en/', label: 'Truy cập khóa học' },
    { match: t => t.includes('odin project'), url: 'https://www.theodinproject.com/', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('freecodecamp') || p.includes('freecodecamp'), url: 'https://www.freecodecamp.org/learn/', label: 'Truy cập khóa học' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bspring\s*boot\b/.test(t), url: 'https://roadmap.sh/spring-boot', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bjava\b/.test(t), url: 'https://roadmap.sh/java', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bback[\s-]?end\b/.test(t), url: 'https://roadmap.sh/backend', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bfront[\s-]?end\b/.test(t), url: 'https://roadmap.sh/frontend', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bdevops\b/.test(t), url: 'https://roadmap.sh/devops', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bpython\b/.test(t), url: 'https://roadmap.sh/python', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bsql\b/.test(t), url: 'https://roadmap.sh/sql', label: 'Mở roadmap.sh' },
    { match: (t, p) => (t.includes('roadmap.sh') || p.includes('roadmap.sh')) && /\bfull[\s-]?stack\b/.test(t), url: 'https://roadmap.sh/full-stack', label: 'Mở roadmap.sh' },
    { match: (t, p) => t.includes('roadmap.sh') || p.includes('roadmap.sh'), url: 'https://roadmap.sh/', label: 'Mở roadmap.sh' },
    { match: t => t.includes('missing semester'), url: 'https://missing.csail.mit.edu/', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('mit opencourseware') || p.includes('mit opencourseware'), url: 'https://ocw.mit.edu/', label: 'Mở MIT OCW' },

    // Java & Spring Ecosystem
    { match: (t, p) => t.includes('the java tutorials') || (p.includes('oracle') && /\bjava\b/.test(t) && !p.includes('dev.java')), url: 'https://docs.oracle.com/javase/tutorial/', label: 'Đọc trên Oracle' },
    { match: (t, p) => t.includes('dev.java') || t.includes('learn java') || p.includes('dev.java'), url: 'https://dev.java/learn/', label: 'Đọc giáo trình' },
    { match: (t, p) => t.includes('java programming mooc') || (t.includes('mooc') && t.includes('java')), url: 'https://java-programming.mooc.fi/', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('spring academy') || p.includes('spring academy'), url: 'https://spring.academy/', label: 'Truy cập khóa học' },
    { match: t => t.includes('spring guides') || t.includes('spring.io/guides'), url: 'https://spring.io/guides', label: 'Đọc tài liệu' },
    { match: t => t.includes('spring security in action'), url: 'https://www.manning.com/books/spring-security-in-action-second-edition', label: 'Xem giáo trình' },
    { match: t => t.includes('spring start here'), url: 'https://www.manning.com/books/spring-start-here', label: 'Xem giáo trình' },
    { match: t => t.includes('spring security') && (t.includes('doc') || t.includes('reference') || t.includes('official')), url: 'https://docs.spring.io/spring-security/reference/', label: 'Đọc tài liệu' },
    { match: t => t.includes('spring boot') && (t.includes('doc') || t.includes('reference') || t.includes('official')), url: 'https://docs.spring.io/spring-boot/', label: 'Đọc tài liệu' },
    { match: (t, p) => t.includes('junit') || p.includes('junit'), url: 'https://junit.org/junit5/docs/current/user-guide/', label: 'Đọc JUnit 5 Docs' },
    { match: (t, p) => t.includes('mockito') || p.includes('mockito'), url: 'https://site.mockito.org/', label: 'Đọc tài liệu Mockito' },
    { match: (t, p) => t.includes('hibernate') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://hibernate.org/orm/documentation/', label: 'Đọc Hibernate Docs' },
    { match: (t, p) => /\bmaven\b/.test(t) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://maven.apache.org/guides/getting-started/', label: 'Đọc Maven Docs' },
    { match: (t, p) => /\bgradle\b/.test(t) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://docs.gradle.org/current/userguide/userguide.html', label: 'Đọc Gradle Docs' },
    { match: (t, p) => /\bkafka\b/.test(t) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://kafka.apache.org/documentation/', label: 'Đọc Kafka Docs' },
    { match: t => t.includes('head first java'), url: 'https://www.oreilly.com/library/view/head-first-java/9781492091646/', label: 'Xem giáo trình' },
    { match: t => t.includes('effective java'), url: 'https://www.oreilly.com/library/view/effective-java-3rd/9780134686097/', label: 'Xem giáo trình' },
    { match: (t, p) => t.includes('baeldung') || p.includes('baeldung'), url: 'https://www.baeldung.com/', label: 'Đọc trên Baeldung' },

    // JavaScript / TypeScript / Node.js / Web Frameworks
    { match: t => t.includes('eloquent javascript'), url: 'https://eloquentjavascript.net/', label: 'Đọc giáo trình' },
    { match: (t, p) => t.includes('javascript.info') || t.includes('modern javascript tutorial') || p.includes('javascript.info'), url: 'https://javascript.info/', label: 'Đọc giáo trình' },
    { match: t => t.includes("you don't know js") || t.includes('ydkjs'), url: 'https://github.com/getify/You-Dont-Know-JS', label: 'Đọc trên GitHub' },
    { match: (t, p) => (t.includes('node.js') || t.includes('nodejs')) && !p.includes('udemy') && !p.includes('coursera') && !p.includes('pluralsight') && (t.includes('doc') || t.includes('learn') || t.includes('official') || t.includes('guide')), url: 'https://nodejs.org/en/learn/getting-started/introduction-to-nodejs', label: 'Đọc trên Node.js' },
    { match: (t, p) => t.includes('express') && !p.includes('udemy') && !p.includes('coursera') && !p.includes('pluralsight') && (t.includes('doc') || t.includes('guide') || t.includes('official')), url: 'https://expressjs.com/en/starter/installing.html', label: 'Đọc trên Express' },
    { match: (t, p) => t.includes('nestjs') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://docs.nestjs.com/', label: 'Đọc tài liệu NestJS' },
    { match: (t, p) => t.includes('typescript') && (t.includes('handbook') || t.includes('doc') || p.includes('microsoft')), url: 'https://www.typescriptlang.org/docs/handbook/intro.html', label: 'Đọc tài liệu TS' },
    { match: (t, p) => /\breact\b/.test(t) && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('learn') || t.includes('official') || p.includes('meta')), url: 'https://react.dev/learn', label: 'Đọc trên React.dev' },
    { match: (t, p) => (t.includes('next.js') || t.includes('nextjs')) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://nextjs.org/learn', label: 'Học trên Next.js' },
    { match: (t, p) => /\bvue\b/.test(t) && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('guide') || t.includes('official')), url: 'https://vuejs.org/guide/introduction.html', label: 'Đọc tài liệu Vue' },
    { match: (t, p) => t.includes('angular') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('learn') || t.includes('official')), url: 'https://angular.dev/tutorials', label: 'Đọc tài liệu Angular' },
    { match: t => t.includes('tailwind') && (t.includes('doc') || t.includes('official')), url: 'https://tailwindcss.com/docs', label: 'Đọc Tailwind Docs' },

    // Databases & Caching
    { match: (t, p) => t.includes('sqlbolt') || p.includes('sqlbolt'), url: 'https://sqlbolt.com/', label: 'Truy cập SQLBolt' },
    { match: (t, p) => t.includes('mysql') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('manual') || t.includes('reference')), url: 'https://dev.mysql.com/doc/refman/8.4/en/', label: 'Đọc MySQL Docs' },
    { match: (t, p) => (t.includes('postgresql') || t.includes('postgres')) && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('tutorial') || t.includes('official')), url: 'https://www.postgresql.org/docs/current/tutorial.html', label: 'Đọc PostgreSQL Docs' },
    { match: (t, p) => t.includes('mongodb') && !p.includes('udemy') && !p.includes('coursera') && !p.includes('pluralsight') && (t.includes('university') || t.includes('doc') || t.includes('learn') || p.includes('mongodb')), url: 'https://learn.mongodb.com/', label: 'Mở MongoDB Learn' },
    { match: (t, p) => t.includes('redis') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('university') || t.includes('doc') || t.includes('learn') || p.includes('redis')), url: 'https://redis.io/docs/latest/', label: 'Đọc Redis Docs' },
    { match: t => t.includes('designing data-intensive applications') || /\bddia\b/.test(t), url: 'https://dataintensive.net/', label: 'Xem giáo trình' },

    // Algorithms, Architecture & Software Engineering Classics
    { match: t => t.includes('grokking algorithms'), url: 'https://www.manning.com/books/grokking-algorithms-second-edition', label: 'Xem giáo trình' },
    { match: t => t.includes('cracking the coding interview'), url: 'https://www.crackingthecodinginterview.com/', label: 'Xem giáo trình' },
    { match: t => t.includes('clean architecture'), url: 'https://www.oreilly.com/library/view/clean-architecture-a/9780134494272/', label: 'Xem giáo trình' },
    { match: t => t.includes('clean code'), url: 'https://www.oreilly.com/library/view/clean-code-a/9780136083238/', label: 'Xem giáo trình' },
    { match: t => t.includes('system design primer'), url: 'https://github.com/donnemartin/system-design-primer', label: 'Đọc trên GitHub' },
    { match: (t, p) => t.includes('refactoring.guru') || t.includes('refactoring guru') || p.includes('refactoring'), url: 'https://refactoring.guru/design-patterns', label: 'Đọc trên Refactoring.Guru' },
    { match: (t, p) => t.includes('leetcode') || p.includes('leetcode'), url: 'https://leetcode.com/problemset/', label: 'Mở LeetCode' },
    { match: (t, p) => t.includes('neetcode') || p.includes('neetcode'), url: 'https://neetcode.io/roadmap', label: 'Mở NeetCode' },
    { match: (t, p) => t.includes('hackerrank') || p.includes('hackerrank'), url: 'https://www.hackerrank.com/dashboard', label: 'Mở HackerRank' },

    // DevOps, Cloud, Linux, Security & Git
    { match: (t, p) => t.includes('docker') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('get started') || t.includes('doc') || t.includes('compose') || p.includes('docker')), url: 'https://docs.docker.com/get-started/', label: 'Đọc Docker Docs' },
    { match: (t, p) => (t.includes('kubernetes') || /\bk8s\b/.test(t)) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://kubernetes.io/docs/tutorials/', label: 'Đọc Kubernetes Docs' },
    { match: (t, p) => t.includes('pro git') || t.includes('git-scm') || p.includes('git-scm'), url: 'https://git-scm.com/book/en/v2', label: 'Đọc sách Pro Git' },
    { match: (t, p) => t.includes('owasp') || p.includes('owasp'), url: 'https://owasp.org/www-project-top-ten/', label: 'Đọc trên OWASP' },
    { match: (t, p) => t.includes('portswigger') || t.includes('web security academy') || p.includes('portswigger'), url: 'https://portswigger.net/web-security', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('tryhackme') || p.includes('tryhackme'), url: 'https://tryhackme.com/', label: 'Mở TryHackMe' },
    { match: (t, p) => t.includes('hack the box') || p.includes('hack the box'), url: 'https://academy.hackthebox.com/', label: 'Mở HTB Academy' },
    { match: t => t.includes('linux journey'), url: 'https://linuxjourney.com/', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('github actions') || (p.includes('github') && t.includes('ci/cd')), url: 'https://docs.github.com/en/actions', label: 'Đọc GitHub Actions' },
    { match: (t, p) => t.includes('nginx') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://nginx.org/en/docs/', label: 'Đọc Nginx Docs' },
    { match: (t, p) => (t.includes('openapi') || t.includes('swagger')) && !p.includes('udemy') && !p.includes('coursera'), url: 'https://swagger.io/docs/', label: 'Đọc OpenAPI Docs' },
    { match: (t, p) => t.includes('postman') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://learning.postman.com/docs/introduction/overview/', label: 'Đọc Postman Docs' },
    { match: (t, p) => t.includes('aws skill builder') || p.includes('aws'), url: 'https://skillbuilder.aws/', label: 'Mở AWS Skill Builder' },

    // Python, Data, AI/ML, Mobile & Systems Languages
    { match: (t, p) => t.includes('automate the boring stuff'), url: 'https://automatetheboringstuff.com/', label: 'Đọc giáo trình' },
    { match: (t, p) => t.includes('fast.ai') || t.includes('fastai') || p.includes('fast.ai'), url: 'https://course.fast.ai/', label: 'Truy cập khóa học' },
    { match: (t, p) => t.includes('kaggle') || p.includes('kaggle'), url: 'https://www.kaggle.com/learn', label: 'Mở Kaggle Learn' },
    { match: (t, p) => t.includes('pytorch') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://pytorch.org/tutorials/', label: 'Đọc PyTorch Tutorials' },
    { match: (t, p) => t.includes('scikit-learn') || t.includes('sklearn'), url: 'https://scikit-learn.org/stable/user_guide.html', label: 'Đọc Scikit-Learn Docs' },
    { match: (t, p) => t.includes('fastapi') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://fastapi.tiangolo.com/tutorial/', label: 'Đọc FastAPI Docs' },
    { match: (t, p) => t.includes('django') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('doc') || t.includes('tutorial') || t.includes('official')), url: 'https://docs.djangoproject.com/en/stable/intro/tutorial01/', label: 'Đọc Django Docs' },
    { match: (t, p) => t.includes('python') && !p.includes('udemy') && !p.includes('coursera') && (t.includes('official') || t.includes('doc') || t.includes('tutorial')), url: 'https://docs.python.org/3/tutorial/', label: 'Đọc Python Docs' },
    { match: (t, p) => t.includes('flutter') && !p.includes('udemy') && !p.includes('coursera'), url: 'https://docs.flutter.dev/get-started', label: 'Đọc Flutter Docs' },
    { match: (t, p) => t.includes('android') && (p.includes('google') || t.includes('developer') || t.includes('compose') || t.includes('kotlin')), url: 'https://developer.android.com/courses', label: 'Mở Android Developers' },
    { match: (t, p) => t.includes('tour of go') || t.includes('go.dev') || (t.includes('golang') && t.includes('doc')), url: 'https://go.dev/tour/welcome/1', label: 'Học trên Go.dev' },
    { match: (t, p) => t.includes('rust') && (t.includes('book') || t.includes('programming language') || p.includes('rust')), url: 'https://doc.rust-lang.org/book/', label: 'Đọc The Rust Book' },
    { match: (t, p) => t.includes('learncpp') || t.includes('learn c++'), url: 'https://www.learncpp.com/', label: 'Đọc giáo trình' },
    { match: (t, p) => p.includes('microsoft learn') || t.includes('microsoft learn'), url: 'https://learn.microsoft.com/en-us/training/', label: 'Mở Microsoft Learn' },
];

const PLATFORM_DIRECT_DESTINATIONS = [
    { token: 'udemy', label: 'Mở trên Udemy', buildUrl: q => `https://www.udemy.com/courses/search/?q=${encodeURIComponent(q)}` },
    { token: 'coursera', label: 'Mở trên Coursera', buildUrl: q => `https://www.coursera.org/search?query=${encodeURIComponent(q)}` },
    { token: 'pluralsight', label: 'Mở trên Pluralsight', buildUrl: q => `https://www.pluralsight.com/search?q=${encodeURIComponent(q)}` },
    { token: 'edx', label: 'Mở trên edX', buildUrl: q => `https://www.edx.org/search?q=${encodeURIComponent(q)}` },
    { token: 'udacity', label: 'Mở trên Udacity', buildUrl: q => `https://www.udacity.com/catalog?searchValue=${encodeURIComponent(q)}` },
    { token: 'codecademy', label: 'Mở trên Codecademy', buildUrl: q => `https://www.codecademy.com/search?query=${encodeURIComponent(q)}` },
    { token: 'datacamp', label: 'Mở trên DataCamp', buildUrl: q => `https://www.datacamp.com/search?q=${encodeURIComponent(q)}` },
    { token: 'oreilly', label: "Mở trên O'Reilly", buildUrl: q => `https://www.oreilly.com/search/?q=${encodeURIComponent(q)}` },
    { token: "o'reilly", label: "Mở trên O'Reilly", buildUrl: q => `https://www.oreilly.com/search/?q=${encodeURIComponent(q)}` },
    { token: 'manning', label: 'Mở trên Manning', buildUrl: q => `https://www.manning.com/search?q=${encodeURIComponent(q)}` },
    { token: 'packt', label: 'Mở trên Packt', buildUrl: q => `https://www.packtpub.com/en-us/search?query=${encodeURIComponent(q)}` },
    { token: 'youtube', label: 'Mở trên YouTube', buildUrl: q => `https://www.youtube.com/results?search_query=${encodeURIComponent(q)}` },
    { token: 'github', label: 'Mở trên GitHub', buildUrl: q => `https://github.com/search?q=${encodeURIComponent(q)}&type=repositories` },
    { token: 'w3schools', label: 'Mở trên W3Schools', buildUrl: () => 'https://www.w3schools.com/' },
    { token: 'geeksforgeeks', label: 'Mở trên GeeksforGeeks', buildUrl: () => 'https://www.geeksforgeeks.org/' },
    { token: 'fullstack.edu.vn', label: 'Mở trên F8', buildUrl: () => 'https://fullstack.edu.vn/courses' },
    { token: 'viblo', label: 'Mở trên Viblo', buildUrl: q => `https://viblo.asia/search?q=${encodeURIComponent(q)}` },
];

export function resolveDirectResourceDestination(title, provider = '', badge = '') {
    const cleanTitle = cleanText(title, 200);
    const cleanProvider = cleanText(provider, 160);
    if (!cleanTitle || /[<>]/.test(cleanTitle)) return null;

    const t = cleanTitle.toLowerCase();
    const p = cleanProvider.toLowerCase();

    for (const rule of OFFICIAL_RESOURCE_DESTINATIONS) {
        if (rule.match(t, p)) {
            return { url: rule.url, label: rule.label, direct: true };
        }
    }

    const combined = `${p} ${t}`;
    for (const platform of PLATFORM_DIRECT_DESTINATIONS) {
        if (combined.includes(platform.token)) {
            return { url: platform.buildUrl(cleanTitle), label: platform.label, direct: true };
        }
    }

    const query = cleanProvider ? `${cleanTitle} ${cleanProvider}` : cleanTitle;
    const badgeLower = String(badge || '').toLowerCase();
    const fallbackLabel = badgeLower.includes('khóa')
        ? 'Truy cập khóa học'
        : (badgeLower.includes('giáo trình') || badgeLower.includes('sách') ? 'Xem giáo trình' : 'Mở tài liệu');
    return {
        url: `https://www.google.com/search?q=${encodeURIComponent(query)}`,
        label: fallbackLabel,
        direct: false,
    };
}

export function parseResourcesJsonBlock(raw) {
    const parsed = safeParseJson(raw);
    if (!parsed || typeof parsed !== 'object') return null;

    const rawItems = Array.isArray(parsed)
        ? parsed
        : (Array.isArray(parsed.items)
            ? parsed.items
            : (Array.isArray(parsed.resources) ? parsed.resources : null));
    if (!rawItems || rawItems.length === 0) return null;

    const title = Array.isArray(parsed) ? '' : cleanText(parsed.title ?? '', 180);
    const items = [];

    for (let i = 0; i < rawItems.length && items.length < MAX_RESOURCE_ITEMS; i++) {
        const entry = rawItems[i];
        if (!entry || typeof entry !== 'object' || Array.isArray(entry)) continue;

        const itemTitle = cleanText(entry.title ?? entry.name ?? '', 220);
        if (!itemTitle) continue;

        const provider = cleanText(entry.provider ?? entry.author ?? entry.meta ?? entry.subtitle ?? '', 160);
        const description = cleanText(entry.description ?? entry.summary ?? '', 560);
        const rawUrlVal = String(entry.url ?? entry.href ?? entry.link ?? '').trim();
        let url = sanitizeResourceLinkUrl(rawUrlVal);
        const unsafeRawUrl = Boolean(rawUrlVal) && !url;
        const coverUrl = sanitizeCoverUrl(entry.coverUrl ?? entry.image ?? entry.imageUrl ?? entry.cover ?? '');
        const badge = cleanText(entry.badge ?? entry.type ?? '', 48);

        let linkLabel = cleanText(entry.linkLabel ?? entry.cta ?? entry.actionLabel ?? '', 80);
        if (!url && !unsafeRawUrl) {
            const resolved = resolveDirectResourceDestination(itemTitle, provider, badge);
            if (resolved) {
                url = resolved.url;
                if (!linkLabel || /^tìm\s+/i.test(linkLabel)) {
                    linkLabel = resolved.label;
                }
            }
        }
        if (url && !linkLabel) {
            linkLabel = (url.startsWith('/view/') || url.startsWith('/repository/'))
                ? 'Xem trong EduRepo'
                : 'Truy cập tài liệu';
        }

        const defaultAccent = RESOURCE_ACCENT_CYCLE[items.length % RESOURCE_ACCENT_CYCLE.length];
        const { accent } = resolveAccent(entry.accent ?? entry.color, defaultAccent);

        items.push({
            title: itemTitle,
            provider,
            description,
            url,
            linkLabel,
            coverUrl,
            badge,
            accent,
        });
    }

    if (items.length === 0) return null;
    return { title, items };
}

export function renderResourcesCard(doc, spec) {
    if (!spec || !Array.isArray(spec.items) || spec.items.length === 0) return null;

    const section = doc.createElement('section');
    section.className = 'assistant-resources-list';
    section.setAttribute('aria-label', spec.title || 'Danh sách khóa học và giáo trình');

    if (spec.title) {
        const header = doc.createElement('div');
        header.className = 'assistant-resources-header';
        const heading = doc.createElement('h4');
        heading.className = 'assistant-resources-heading';
        heading.textContent = spec.title;
        header.append(heading);
        section.append(header);
    }

    for (const item of spec.items) {
        const article = doc.createElement('article');
        article.className = 'assistant-resource-item';
        article.setAttribute('data-accent', item.accent);

        const media = doc.createElement('div');
        media.className = 'assistant-resource-media';
        media.setAttribute('data-accent', item.accent);

        if (item.coverUrl) {
            const img = doc.createElement('img');
            img.className = 'assistant-resource-cover';
            img.src = item.coverUrl;
            img.alt = item.title;
            img.loading = 'lazy';
            img.decoding = 'async';
            img.referrerPolicy = 'no-referrer';
            img.setAttribute('src', item.coverUrl);
            img.setAttribute('alt', item.title);
            img.setAttribute('loading', 'lazy');
            img.setAttribute('decoding', 'async');
            img.setAttribute('referrerpolicy', 'no-referrer');
            img.addEventListener?.('error', () => {
                replaceContainerWithNode(media, createResourceFallbackSvg(doc, item));
            });
            media.append(img);
        } else {
            media.append(createResourceFallbackSvg(doc, item));
        }

        const body = doc.createElement('div');
        body.className = 'assistant-resource-body';

        if (item.badge) {
            const badgeEl = doc.createElement('span');
            badgeEl.className = 'assistant-resource-badge';
            badgeEl.setAttribute('data-accent', item.accent);
            badgeEl.textContent = item.badge;
            body.append(badgeEl);
        }

        const titleEl = doc.createElement('h4');
        titleEl.className = 'assistant-resource-title';
        if (item.url) {
            const titleLink = doc.createElement('a');
            titleLink.className = 'assistant-resource-title-link';
            titleLink.setAttribute('href', item.url);
            titleLink.setAttribute('target', '_blank');
            titleLink.setAttribute('rel', 'noopener noreferrer');
            titleLink.textContent = item.title;
            titleEl.append(titleLink);
        } else {
            titleEl.textContent = item.title;
        }
        body.append(titleEl);

        if (item.provider) {
            const providerEl = doc.createElement('div');
            providerEl.className = 'assistant-resource-provider';
            providerEl.textContent = item.provider;
            body.append(providerEl);
        }

        if (item.description) {
            const descEl = doc.createElement('p');
            descEl.className = 'assistant-resource-desc';
            descEl.textContent = item.description;
            body.append(descEl);
        }

        if (item.url) {
            const actions = doc.createElement('div');
            actions.className = 'assistant-resource-actions';
            const link = doc.createElement('a');
            link.className = 'assistant-resource-link';
            link.setAttribute('href', item.url);
            link.setAttribute('target', '_blank');
            link.setAttribute('rel', 'noopener noreferrer');
            link.textContent = item.linkLabel;
            actions.append(link);
            body.append(actions);
        }

        article.append(media, body);
        section.append(article);
    }

    return section;
}

// ============================================================================
// 3. Daily Time-Allocation Segmented Bar Card (```time-split / ```timesplit)
// ============================================================================

function parsePositiveMinutes(seg) {
    const candidates = [seg.minutes, seg.value, seg.weight];
    for (const c of candidates) {
        const n = Number(c);
        if (Number.isFinite(n) && n > 0) return n;
    }
    const hours = Number(seg.hours);
    if (Number.isFinite(hours) && hours > 0) return hours * 60;
    const durText = String(seg.duration || '').trim();
    const hourMatch = durText.match(/^(\d+(?:[.,]\d+)?)\s*(?:giờ|gio|h|hr|hours?)/i);
    if (hourMatch) {
        const val = Number(hourMatch[1].replace(',', '.'));
        if (Number.isFinite(val) && val > 0) return val * 60;
    }
    const minMatch = durText.match(/^(\d+(?:[.,]\d+)?)\s*(?:phút|phut|min|m)/i);
    if (minMatch) {
        const val = Number(minMatch[1].replace(',', '.'));
        if (Number.isFinite(val) && val > 0) return val;
    }
    return null;
}

function formatMinutesLabel(minutes) {
    const rounded = Math.round(minutes * 10) / 10;
    return `${rounded} phút`;
}

function formatTotalMinutes(sumMinutes) {
    if (sumMinutes >= 60 && sumMinutes % 60 === 0) {
        return `${sumMinutes / 60} giờ/ngày`;
    }
    if (sumMinutes >= 60) {
        const hours = Math.round((sumMinutes / 60) * 10) / 10;
        return `${hours} giờ/ngày`;
    }
    return formatMinutesLabel(sumMinutes);
}

export function parseTimeSplitJsonBlock(raw) {
    const parsed = safeParseJson(raw);
    if (!parsed || typeof parsed !== 'object') return null;

    const rawSegments = Array.isArray(parsed)
        ? parsed
        : (Array.isArray(parsed.segments)
            ? parsed.segments
            : (Array.isArray(parsed.items) ? parsed.items : null));
    if (!rawSegments || rawSegments.length === 0) return null;

    const segments = [];
    let totalMinutes = 0;

    for (let i = 0; i < rawSegments.length && segments.length < MAX_TIMESPLIT_SEGMENTS; i++) {
        const seg = rawSegments[i];
        if (!seg || typeof seg !== 'object' || Array.isArray(seg)) continue;

        const label = cleanText(seg.label ?? seg.title ?? seg.name ?? '', 160);
        const minutes = parsePositiveMinutes(seg);
        if (!label || !minutes) continue;

        const duration = cleanText(seg.duration ?? '', 60) || formatMinutesLabel(minutes);
        const defaultAccent = TIMESPLIT_ACCENT_CYCLE[segments.length % TIMESPLIT_ACCENT_CYCLE.length];
        const { accent, customColor } = resolveAccent(seg.color ?? seg.accent, defaultAccent);

        totalMinutes += minutes;
        segments.push({ label, minutes, duration, accent, customColor });
    }

    if (segments.length === 0) return null;

    const total = Array.isArray(parsed)
        ? formatTotalMinutes(totalMinutes)
        : (cleanText(parsed.total ?? parsed.title ?? '', 80) || formatTotalMinutes(totalMinutes));

    return { total, segments, totalMinutes };
}

export function renderTimeSplitCard(doc, spec) {
    if (!spec || !Array.isArray(spec.segments) || spec.segments.length === 0) return null;

    const section = doc.createElement('section');
    section.className = 'assistant-timesplit-card';
    section.setAttribute('aria-label', `Phân bổ thời gian học: ${spec.total}`);

    const totalEl = doc.createElement('div');
    totalEl.className = 'assistant-timesplit-total';
    totalEl.textContent = spec.total;
    section.append(totalEl);

    const bar = doc.createElement('div');
    bar.className = 'assistant-timesplit-bar';
    bar.setAttribute('role', 'img');
    bar.setAttribute(
        'aria-label',
        spec.segments.map(s => `${s.label} ${s.duration}`).join(', ')
    );

    const legend = doc.createElement('div');
    legend.className = 'assistant-timesplit-legend';

    for (const seg of spec.segments) {
        const segSpan = doc.createElement('span');
        segSpan.className = 'assistant-timesplit-segment';
        segSpan.setAttribute('data-accent', seg.accent);
        const styleParts = [`flex-grow:${seg.minutes}`];
        if (seg.customColor) {
            styleParts.push(`background-color:${seg.customColor}`);
        }
        segSpan.setAttribute('style', styleParts.join(';'));
        segSpan.setAttribute('title', `${seg.label}: ${seg.duration}`);
        bar.append(segSpan);

        const row = doc.createElement('div');
        row.className = 'assistant-timesplit-row';
        row.setAttribute('data-accent', seg.accent);

        const rowLeft = doc.createElement('span');
        rowLeft.className = 'assistant-timesplit-row-label';

        const dot = doc.createElement('span');
        dot.className = 'assistant-timesplit-dot';
        dot.setAttribute('data-accent', seg.accent);
        dot.setAttribute('aria-hidden', 'true');
        if (seg.customColor) {
            dot.setAttribute('style', `background-color:${seg.customColor}`);
        }

        const labelEl = doc.createElement('span');
        labelEl.className = 'assistant-timesplit-label';
        labelEl.textContent = seg.label;

        rowLeft.append(dot, labelEl);

        const durationEl = doc.createElement('strong');
        durationEl.className = 'assistant-timesplit-duration';
        durationEl.textContent = seg.duration;

        row.append(rowLeft, durationEl);
        legend.append(row);
    }

    section.append(bar, legend);
    return section;
}


// ============================================================================
// 4. Weekly Summary KPI Strip Card (```kpi-strip / ```metrics)
// ============================================================================

export function parseKpiStripJsonBlock(raw) {
    const parsed = safeParseJson(raw);
    if (!parsed || typeof parsed !== 'object') return null;
    const rawItems = Array.isArray(parsed)
        ? parsed
        : (Array.isArray(parsed.items)
            ? parsed.items
            : (Array.isArray(parsed.metrics) ? parsed.metrics : null));
    if (!rawItems || rawItems.length === 0) return null;

    const items = [];
    for (let i = 0; i < rawItems.length && items.length < 6; i++) {
        const entry = rawItems[i];
        if (!entry || typeof entry !== 'object' || Array.isArray(entry)) continue;
        const label = cleanText(entry.label ?? entry.title ?? entry.name ?? '', 80);
        const value = cleanText(entry.value ?? entry.metric ?? entry.text ?? '', 60);
        if (!label || !value) continue;
        items.push({ label, value });
    }
    if (items.length === 0) return null;
    return { items };
}

export function renderKpiStripCard(doc, spec) {
    if (!spec || !Array.isArray(spec.items) || spec.items.length === 0) return null;
    const section = doc.createElement('section');
    section.className = 'assistant-kpi-strip';
    section.setAttribute('aria-label', 'Tóm tắt chỉ số tuần học');
    section.setAttribute('data-count', String(spec.items.length));

    for (const item of spec.items) {
        const cell = doc.createElement('div');
        cell.className = 'assistant-kpi-cell';

        const labelEl = doc.createElement('span');
        labelEl.className = 'assistant-kpi-label';
        labelEl.textContent = item.label;

        const valueEl = doc.createElement('strong');
        valueEl.className = 'assistant-kpi-value';
        valueEl.textContent = item.value;

        cell.append(labelEl, valueEl);
        section.append(cell);
    }
    return section;
}

// ============================================================================
// 5. Interactive 7-Day Weekly Schedule Accordion Card (```week-plan)
// ============================================================================

export function parseWeekPlanJsonBlock(raw) {
    const parsed = safeParseJson(raw);
    if (!parsed || typeof parsed !== 'object') return null;

    const rawDays = Array.isArray(parsed)
        ? parsed
        : (Array.isArray(parsed.days)
            ? parsed.days
            : (Array.isArray(parsed.items)
                ? parsed.items
                : (Array.isArray(parsed.schedule) ? parsed.schedule : null)));
    if (!rawDays || rawDays.length === 0) return null;

    const title = Array.isArray(parsed)
        ? 'Lịch học tuần'
        : cleanText(parsed.title ?? parsed.heading ?? 'Lịch học tuần', 120);

    const days = [];
    for (let i = 0; i < rawDays.length && days.length < 14; i++) {
        const entry = rawDays[i];
        if (!entry || typeof entry !== 'object' || Array.isArray(entry)) continue;
        const day = cleanText(entry.day ?? entry.label ?? `Ngày ${days.length + 1}`, 40);
        const duration = cleanText(entry.duration ?? entry.hours ?? entry.time ?? '', 40);
        const dayTitle = cleanText(entry.title ?? entry.topic ?? entry.name ?? '', 180);
        if (!dayTitle && !day) continue;

        const rawTheory = entry.theory ?? entry.topics ?? entry.concepts ?? entry.knowledge ?? [];
        const theory = Array.isArray(rawTheory)
            ? rawTheory.map(v => cleanText(v, 220)).filter(Boolean).slice(0, 10)
            : (typeof rawTheory === 'string' && rawTheory.trim() ? [cleanText(rawTheory, 260)] : []);

        const rawPractice = entry.practice ?? entry.exercise ?? entry.exercises ?? entry.task ?? '';
        const practice = Array.isArray(rawPractice)
            ? rawPractice.map(v => cleanText(v, 220)).filter(Boolean).join(' · ')
            : cleanText(rawPractice, 420);

        days.push({
            day,
            duration,
            title: dayTitle || day,
            theory,
            practice,
        });
    }
    if (days.length === 0) return null;
    return { title, days };
}

export function renderWeekPlanCard(doc, spec) {
    if (!spec || !Array.isArray(spec.days) || spec.days.length === 0) return null;
    const total = spec.days.length;

    const section = doc.createElement('section');
    section.className = 'assistant-weekplan-card';
    const rawHeaderTitle = spec.title || 'Lịch học chi tiết';
    const headerTitle = /^tiến độ\s+/i.test(rawHeaderTitle)
        ? rawHeaderTitle.replace(/^tiến độ\s+/i, 'Lịch học ')
        : rawHeaderTitle;
    section.setAttribute('aria-label', headerTitle);

    const header = doc.createElement('div');
    header.className = 'assistant-weekplan-header';

    const headerTop = doc.createElement('div');
    headerTop.className = 'assistant-weekplan-header-row';

    const titleEl = doc.createElement('strong');
    titleEl.className = 'assistant-weekplan-title';
    titleEl.textContent = headerTitle;

    const headerMeta = doc.createElement('div');
    headerMeta.className = 'assistant-weekplan-header-meta';

    const countEl = doc.createElement('span');
    countEl.className = 'assistant-weekplan-count';
    countEl.textContent = `${total} ngày`;

    const toggleAllBtn = doc.createElement('button');
    toggleAllBtn.type = 'button';
    toggleAllBtn.className = 'assistant-weekplan-toggle-all';
    toggleAllBtn.textContent = 'Mở tất cả';

    headerMeta.append(countEl, toggleAllBtn);
    headerTop.append(titleEl, headerMeta);
    header.append(headerTop);
    section.append(header);

    const list = doc.createElement('div');
    list.className = 'assistant-weekplan-days';
    const expandableEntries = [];

    const syncToggleAllLabel = () => {
        if (expandableEntries.length === 0) return;
        const allOpen = expandableEntries.every(e => !e.body.hidden);
        toggleAllBtn.textContent = allOpen ? 'Thu gọn' : 'Mở tất cả';
        toggleAllBtn.setAttribute('aria-pressed', allOpen ? 'true' : 'false');
    };

    toggleAllBtn.addEventListener('click', () => {
        if (expandableEntries.length === 0) return;
        const shouldExpand = expandableEntries.some(e => e.body.hidden);
        for (const entry of expandableEntries) {
            entry.body.hidden = !shouldExpand;
            entry.row.setAttribute('data-expanded', shouldExpand ? 'true' : 'false');
            entry.toggleBtn.setAttribute('aria-expanded', shouldExpand ? 'true' : 'false');
        }
        syncToggleAllLabel();
    });

    spec.days.forEach((dayItem, idx) => {
        const hasBody = dayItem.theory.length > 0 || Boolean(dayItem.practice);
        const expandedInitial = idx === 0 && hasBody;

        const row = doc.createElement('article');
        row.className = 'assistant-weekplan-day';
        row.setAttribute('data-expanded', expandedInitial ? 'true' : 'false');

        const head = doc.createElement('div');
        head.className = 'assistant-weekplan-day-head';

        const toggleBtn = doc.createElement('button');
        toggleBtn.type = 'button';
        toggleBtn.className = 'assistant-weekplan-day-toggle';
        toggleBtn.setAttribute('aria-expanded', expandedInitial ? 'true' : 'false');

        const metaPill = doc.createElement('span');
        metaPill.className = 'assistant-weekplan-day-pill';
        metaPill.textContent = dayItem.duration ? `${dayItem.day} · ${dayItem.duration}` : dayItem.day;

        const dayTitleEl = doc.createElement('span');
        dayTitleEl.className = 'assistant-weekplan-day-title';
        dayTitleEl.textContent = dayItem.title;

        const chevron = doc.createElement('span');
        chevron.className = 'assistant-weekplan-chevron';
        chevron.setAttribute('aria-hidden', 'true');
        chevron.textContent = '▾';

        toggleBtn.append(metaPill, dayTitleEl);
        if (hasBody) toggleBtn.append(chevron);

        head.append(toggleBtn);
        row.append(head);

        if (hasBody) {
            const body = doc.createElement('div');
            body.className = 'assistant-weekplan-day-body';
            body.hidden = !expandedInitial;

            if (dayItem.theory.length > 0) {
                const theoryBlock = doc.createElement('div');
                theoryBlock.className = 'assistant-weekplan-section';

                const theoryLabel = doc.createElement('span');
                theoryLabel.className = 'assistant-weekplan-section-label';
                theoryLabel.textContent = 'Kiến thức cần học';
                theoryBlock.append(theoryLabel);

                const theoryList = doc.createElement('ul');
                theoryList.className = 'assistant-weekplan-theory-list';
                for (const point of dayItem.theory) {
                    const li = doc.createElement('li');
                    li.textContent = point;
                    theoryList.append(li);
                }
                theoryBlock.append(theoryList);
                body.append(theoryBlock);
            }

            if (dayItem.practice) {
                const practiceBlock = doc.createElement('div');
                practiceBlock.className = 'assistant-weekplan-practice';

                const practiceLabel = doc.createElement('span');
                practiceLabel.className = 'assistant-weekplan-section-label';
                practiceLabel.textContent = 'Thực hành';

                const practiceText = doc.createElement('p');
                practiceText.className = 'assistant-weekplan-practice-text';
                practiceText.textContent = dayItem.practice;

                practiceBlock.append(practiceLabel, practiceText);
                body.append(practiceBlock);
            }

            expandableEntries.push({ row, body, toggleBtn });

            toggleBtn.addEventListener('click', () => {
                const nowExpanded = body.hidden;
                body.hidden = !nowExpanded;
                row.setAttribute('data-expanded', nowExpanded ? 'true' : 'false');
                toggleBtn.setAttribute('aria-expanded', nowExpanded ? 'true' : 'false');
                syncToggleAllLabel();
            });

            row.append(body);
        }

        list.append(row);
    });

    if (expandableEntries.length <= 1) {
        toggleAllBtn.hidden = true;
    } else {
        syncToggleAllLabel();
    }

    section.append(list);
    return section;
}

// ============================================================================
// 6. One-Click Agent Confirmation Action Bar (agcfm_* & StudyActions tokens)
// ============================================================================

export function extractAgentConfirmationActions(markdownText) {
    if (typeof markdownText !== 'string' || !markdownText.trim()) return null;

    // 1. AgentConfirmationGate token (agcfm_<hex>)
    const gateMatch = markdownText.match(/\b(agcfm_[a-f0-9]{16,64})\b/i);
    if (gateMatch && !/đã\s+(?:xác\s+nhận|hủy|thực\s+thi)|không\s+tồn\s+tại|đã\s+hết\s+hạn/i.test(markdownText)) {
        const token = gateMatch[1];
        return {
            kind: 'CONFIRMATION_GATE',
            token,
            title: 'Xác nhận thao tác AI Agent',
            note: 'Mã xác nhận dùng một lần · Không có thay đổi nào được ghi trước khi bạn bấm xác nhận.',
            actions: [
                { id: 'confirm', label: 'Xác nhận & Thực thi', prompt: `Xác nhận ${token}`, variant: 'primary' },
                { id: 'cancel', label: 'Hủy thao tác', prompt: `Hủy ${token}`, variant: 'secondary' },
            ],
        };
    }

    // 2. StudyActions one-time consent buttons (Tạo bộ sưu tập <10-hex> / Lưu mục tiêu <10-hex>)
    const colMatch = markdownText.match(/Tạo\s+bộ\s+sưu\s+tập\s+([a-f0-9]{10})\b/i);
    const goalMatch = markdownText.match(/Lưu\s+mục\s+tiêu\s+([a-f0-9]{10})\b/i);
    if (colMatch || goalMatch) {
        const actions = [];
        if (colMatch) {
            actions.push({
                id: 'create_collection',
                label: 'Lưu thành bộ sưu tập',
                prompt: `Tạo bộ sưu tập ${colMatch[1]}`,
                variant: 'primary',
            });
        }
        if (goalMatch) {
            actions.push({
                id: 'save_goal',
                label: 'Lưu mục tiêu học',
                prompt: `Lưu mục tiêu ${goalMatch[1]}`,
                variant: 'secondary',
            });
        }
        return {
            kind: 'STUDY_ACTIONS',
            token: (colMatch || goalMatch)[1],
            title: 'Thao tác nhanh cho lộ trình này',
            note: 'Xác nhận một lần · Chỉ áp dụng cho phiên trò chuyện hiện tại.',
            actions,
        };
    }

    return null;
}

export function renderAgentConfirmationBar(doc, spec, onSendPrompt) {
    if (!doc || !spec || !Array.isArray(spec.actions) || spec.actions.length === 0) return null;

    const card = doc.createElement('section');
    card.className = 'agent-confirm-card';
    card.setAttribute('data-confirm-kind', spec.kind || 'CONFIRMATION_GATE');
    card.setAttribute('aria-label', spec.title || 'Xác nhận thao tác AI Agent');

    const header = doc.createElement('div');
    header.className = 'agent-confirm-header';

    const title = doc.createElement('strong');
    title.className = 'agent-confirm-title';
    title.textContent = spec.title || 'Xác nhận thao tác';

    const badge = doc.createElement('span');
    badge.className = 'agent-confirm-badge';
    badge.textContent = 'Cần xác nhận 1 lần';

    header.append(title, badge);
    card.append(header);

    if (spec.note) {
        const note = doc.createElement('p');
        note.className = 'agent-confirm-note';
        note.textContent = spec.note;
        card.append(note);
    }

    const row = doc.createElement('div');
    row.className = 'agent-confirm-actions';
    const buttons = [];

    for (const act of spec.actions) {
        const btn = doc.createElement('button');
        btn.type = 'button';
        btn.className = `agent-confirm-btn agent-confirm-btn--${act.variant === 'primary' ? 'primary' : 'secondary'}`;
        btn.textContent = act.label;
        btn.addEventListener('click', () => {
            if (btn.disabled) return;
            for (const other of buttons) {
                other.disabled = true;
            }
            btn.textContent = act.id === 'cancel' ? 'Đang hủy…' : 'Đang gửi xác nhận…';
            card.setAttribute('data-submitted', 'true');
            if (typeof onSendPrompt === 'function') {
                onSendPrompt(act.prompt);
            }
        });
        buttons.push(btn);
        row.append(btn);
    }

    card.append(row);
    return card;
}
