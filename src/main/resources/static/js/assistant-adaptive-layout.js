/**
 * EduRepo Chatbot Response UI/UX 11.0
 * Adaptive Response Layout Engine, Source Deduplication, and Safe URL/Metadata Helpers.
 *
 * Pure ES module (DOM-agnostic helpers + optional DOM inspection) for easy unit & regression testing.
 */

export const RESPONSE_LAYOUTS = Object.freeze({
    TEXT_RESPONSE: 'TEXT_RESPONSE',
    DOCUMENT_RECOMMENDATION: 'DOCUMENT_RECOMMENDATION',
    DOCUMENT_ANALYSIS: 'DOCUMENT_ANALYSIS',
    DOCUMENT_COLLECTION: 'DOCUMENT_COLLECTION',
    COMPARISON: 'COMPARISON',
    IMAGE_RESPONSE: 'IMAGE_RESPONSE',
    CODE_RESPONSE: 'CODE_RESPONSE',
    ROADMAP_RESPONSE: 'ROADMAP_RESPONSE',
    RESEARCH_RESPONSE: 'RESEARCH_RESPONSE',
    MIXED_RESPONSE: 'MIXED_RESPONSE'
});

const RESEARCH_CODES = new Set([
    'WEB_RESEARCH',
    'HYBRID_RESEARCH',
    'INTERNAL_ADVICE',
    'LOCAL_ACADEMIC_WEB',
    'LOCAL_ACADEMIC_WEB_FALLBACK'
]);

/**
 * Selects optimal multi-document presentation mode based on item count:
 * - 1-2 items: 'horizontal' (cover on left 100-140px, details on right)
 * - 3-4 items: 'grid' (balanced 2-column grid on desktop, stacks cleanly on mobile)
 * - 5+ items:  'collection' (shows initial 4 items + "Xem thêm" toggle)
 */
export function chooseDocumentLayoutMode(count) {
    const n = Number(count) || 0;
    if (n <= 2) return 'horizontal';
    if (n <= 4) return 'grid';
    return 'collection';
}

/**
 * Classifies the response into one of 10 adaptive layout types.
 * Prioritizes structured backend metadata (documents, structuredBlocks, sources, code, intent)
 * and safely falls back to TEXT_RESPONSE when unrecognized.
 */
export function classifyResponseLayout(message = {}, domSignals = null) {
    const msg = message && typeof message === 'object' ? message : {};
    const docs = Array.isArray(msg.documents) ? msg.documents : [];
    const sources = Array.isArray(msg.sources) ? msg.sources : [];
    const blocks = Array.isArray(msg.structuredBlocks) ? msg.structuredBlocks : [];
    const content = String(msg.content || msg.resultMessage || '');
    const code = String(msg.code || '').toUpperCase();
    const intent = String(msg.intent || '').toUpperCase();

    const hasRoadmapBlock = blocks.some(b => {
        const t = String(b?.type || '').toLowerCase();
        return t === 'roadmap' || t === 'tutor_lesson_card' || t === 'progress';
    }) || intent.includes('ROADMAP') || intent.startsWith('AI_TUTOR_');

    const hasTable = domSignals?.hasTable ?? /(?:^|\n)\|[^|\n]+\|[^|\n]+\|\s*\n\|[\s:|-]+\|/.test(content);
    const hasCode = domSignals?.hasCode ?? /```[a-zA-Z0-9_+-]*\n[\s\S]+?```/.test(content);
    const hasImages = domSignals?.hasImages ?? /!\[[^\]]*\]\((?:https:\/\/|\/repository\/)/.test(content);
    const hasResearch = RESEARCH_CODES.has(code) || sources.length > 0;

    // 1. Structured Roadmap / Learning Mentor takes priority
    if (hasRoadmapBlock) {
        return RESPONSE_LAYOUTS.ROADMAP_RESPONSE;
    }

    // 2. Structured document results from backend
    if (docs.length >= 5) {
        return RESPONSE_LAYOUTS.DOCUMENT_COLLECTION;
    }
    if (docs.length >= 3) {
        return RESPONSE_LAYOUTS.DOCUMENT_COLLECTION;
    }
    if (docs.length === 1 || docs.length === 2) {
        if (content.trim().length >= 280 && docs.length === 1) {
            return RESPONSE_LAYOUTS.DOCUMENT_ANALYSIS;
        }
        return RESPONSE_LAYOUTS.DOCUMENT_RECOMMENDATION;
    }

    // 3. Detect multi-component mixed responses vs single focused layouts
    const richDimensions = [hasTable, hasCode, hasImages, hasResearch].filter(Boolean).length;
    if (richDimensions >= 2) {
        if (hasResearch && !hasTable && !hasCode) return RESPONSE_LAYOUTS.RESEARCH_RESPONSE;
        return RESPONSE_LAYOUTS.MIXED_RESPONSE;
    }

    if (hasTable) return RESPONSE_LAYOUTS.COMPARISON;
    if (hasCode) return RESPONSE_LAYOUTS.CODE_RESPONSE;
    if (hasImages) return RESPONSE_LAYOUTS.IMAGE_RESPONSE;
    if (hasResearch) return RESPONSE_LAYOUTS.RESEARCH_RESPONSE;

    return RESPONSE_LAYOUTS.TEXT_RESPONSE;
}

/** Strict URL validator preventing javascript:, data:, vbscript:, credentials, or control chars. */
export function sanitizeSafeUrl(rawUrl) {
    const value = String(rawUrl || '').trim();
    if (!value || /[\u0000-\u001f\u007f\\]/.test(value)) return null;
    if (/^\/(?!\/)[^\s"'<>]+$/.test(value)) return value;
    try {
        const parsed = new URL(value);
        if ((parsed.protocol === 'https:' || parsed.protocol === 'http:')
                && !parsed.username && !parsed.password) {
            return parsed.href;
        }
    } catch {
        return null;
    }
    return null;
}

/** Validates an internal EduRepo cover URL or safe HTTPS image URL. */
export function sanitizeSafeImageUrl(rawUrl) {
    const value = String(rawUrl || '').trim();
    if (!value || /[\u0000-\u001f\u007f\\]/.test(value)) return null;
    if (/^\/repository\/[1-9]\d*\/cover(?:\?[^#]*)?$/.test(value)) return value;
    try {
        const parsed = new URL(value);
        if (parsed.protocol === 'https:' && !parsed.username && !parsed.password) {
            return parsed.href;
        }
    } catch {
        return null;
    }
    return null;
}

/**
 * Deduplicates citation/source records without inventing any fields.
 * Clearly distinguishes internal EduRepo documents vs Internet sources.
 */
export function deduplicateSources(rawSources = []) {
    if (!Array.isArray(rawSources) || rawSources.length === 0) return [];
    const seen = new Set();
    const out = [];
    for (const src of rawSources) {
        if (!src || typeof src !== 'object') continue;
        const safeUrl = sanitizeSafeUrl(src.url || src.viewUrl);
        const docId = Number.isSafeInteger(Number(src.documentId)) && Number(src.documentId) > 0
            ? Number(src.documentId) : null;
        const page = src.page != null && Number.isFinite(Number(src.page)) ? Number(src.page) : null;
        const isInternal = Boolean(
            docId != null
            || (safeUrl && /^\/(?:repository|view|api\/assistant\/messages)\//.test(safeUrl))
        );
        const dedupKey = docId != null
            ? `doc:${docId}:p:${page ?? 'none'}`
            : (safeUrl ? `url:${safeUrl.toLowerCase()}` : `num:${src.number ?? out.length}:${String(src.title || '').trim().toLowerCase()}`);
        if (seen.has(dedupKey)) continue;
        seen.add(dedupKey);
        out.push({
            number: src.number ?? null,
            documentId: docId,
            title: String(src.title || src.documentTitle || (isInternal ? 'Tài liệu EduRepo' : 'Nguồn Internet')).trim(),
            url: safeUrl,
            coverUrl: docId != null ? `/repository/${docId}/cover` : sanitizeSafeImageUrl(src.coverUrl || src.imageUrl),
            page,
            quote: src.quote ? String(src.quote).trim() : '',
            authorName: src.authorName ? String(src.authorName).trim() : '',
            categoryName: src.categoryName ? String(src.categoryName).trim() : '',
            fileFormat: src.fileFormat ? String(src.fileFormat).trim().toUpperCase() : '',
            originType: isInternal ? 'INTERNAL' : 'INTERNET'
        });
    }
    return out;
}

/**
 * Strips robotic boilerplate openings (e.g. "dựa trên cơ sở dữ liệu hiện có của hệ thống, chúng tôi xin cung cấp...")
 * for both live responses and previously cached/saved history messages.
 */
export function polishNaturalOpeningText(rawText) {
    if (typeof rawText !== 'string' || !rawText.trim()) return rawText || '';
    const leading = rawText.trimStart();
    const dbProvideRe = /^(?:dựa\s+(?:trên|vào)|theo)\s+(?:cơ\s+sở\s+)?dữ\s+liệu\s+(?:hiện\s+có\s+)?(?:của\s+hệ\s+thống|hệ\s+thống|EduRepo)?[,:\s-]*(?:chúng\s+tôi|hệ\s+thống|mình|tôi)?\s*(?:xin\s+)?(?:cung\s+cấp|gửi\s+(?:đến|tới)\s+bạn|giới\s+thiệu|trình\s+bày)\s+/iu;
    const weProvideRe = /^chúng\s+tôi\s+xin\s+(?:cung\s+cấp|gửi\s+(?:đến|tới)\s+bạn|giới\s+thiệu|trình\s+bày)\s+/iu;
    const dbPrefixRe = /^(?:dựa\s+(?:trên|vào)|theo)\s+(?:cơ\s+sở\s+)?dữ\s+liệu\s+(?:hiện\s+có\s+)?(?:của\s+hệ\s+thống|hệ\s+thống)\s*[,:-]\s*/iu;

    let updated = leading.replace(dbProvideRe, 'Dưới đây là ');
    if (updated === leading) updated = leading.replace(weProvideRe, 'Dưới đây là ');
    if (updated === leading) updated = leading.replace(dbPrefixRe, '');

    if (updated !== leading) {
        updated = updated.replace(/^(Dưới đây là [^\n:]{3,160}?)\s+như\s+sau\s*:/iu, '$1:');
        if (updated.length > 0) {
            updated = updated[0].toLocaleUpperCase('vi-VN') + updated.slice(1);
        }
        return updated;
    }
    return rawText;
}
