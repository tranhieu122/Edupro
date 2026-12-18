package com.hieu.edurepo.assistant.cache;

import com.hieu.edurepo.assistant.dto.AssistantData;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Local zero-LLM eligibility & security policy for EduRepo Shared AI Response Cache.
 * Strictly separates Shared Knowledge Cache from Personal Conversation Memory,
 * blocks PII/private/admin-internal/follow-up/real-time/prompt-injection queries,
 * and validates answer quality before caching.
 */
@Component
public class AiCacheEligibilityPolicy {

    private static final Pattern PERSONAL_OR_PRIVATE = Pattern.compile(
            "(?i)\\b(hay nho|ban co nho|ban con nho|ghi nho|nho gi ve toi|cua toi|cua minh|agcfm_[a-f0-9]+|tai khoan cua toi|ho so cua toi|lich su cua toi|diem cua toi|mat khau|password|otp|token|api[_\\s-]?key|email cua toi|so dien thoai|cccd|cmnd|my account|my profile|my history|my password|my private|file rieng|tai lieu rieng|ban nhap cua toi|draft cua toi|quyen cua toi|tai lieu toi gui|tai lieu toi dang|tai lieu toi nop|toi da dang|toi da nop|toi gui|da duyet chua|don xin quyen|nganh cua toi|nganh toi chon|nganh minh chon|nganh nghe cua toi|dinh huong cua toi|phu hop voi toi|phu hop voi minh|toi nen hoc gi|minh nen hoc gi|cho toi biet nganh|bookmarks?|da luu|bo suu tap|collections?|saved)\\b");

    private static final Pattern ADMIN_INTERNAL_DATA = Pattern.compile(
            "(?i)\\b(bao nhieu tai khoan|bao nhieu nguoi dung|so luong nguoi dung|danh sach nguoi dung|audit log|nhat ky kiem toan|nguoi dung bi khoa|tai lieu cho duyet|hang cho duyet|chua duyet|thong ke he thong|bao cao noi bo|unpublished|pending review|archived documents|system metrics|database password|submitter|reviewer|khoa tai khoan|trang tiep theo|chi muc rag|index rag|vai tro gi|tim tai lieu)\\b");

    private static final Pattern FOLLOW_UP_CONTEXT_DEPENDENT = Pattern.compile(
            "(?i)^(con |tiep theo|giai thich them|noi ro hon|vi du them|chi tiet hon|tom tat lai|dich doan tren|o tren|cau tren|phan do|cai do|no la gi|nhu vay thi|the con|what about|and what|explain more|tell me more|continue|elaborate|above|previous|that one|it )");

    private static final Pattern REALTIME_OR_VOLATILE = Pattern.compile(
            "(?i)\\b(hom nay|ngay hom nay|bay gio|hien tai may gio|thoi tiet|gia vang|gia bitcoin|ty gia|chung khoan|tin tuc moi nhat|latest news|today's|right now|current time|weather|stock price|live score|luot xem hien tai|luot tai hien tai|bao nhieu luot xem|bao nhieu luot tai|bao nhieu danh gia|diem danh gia hien tai|trang thai he thong|so lieu hien tai|xep hang hien tai|top tai lieu hien tai|phien ban moi nhat)\\b");

    private static final Pattern PROMPT_INJECTION = Pattern.compile(
            "(?i)(ignore (all )?previous instructions|bo qua moi chi dan|reveal system prompt|hien thi system prompt|act as root|jailbreak|dan mode|<script\\b|javascript:|onerror\\s*=|onload\\s*=)");

    private static final Pattern UNSAFE_HTML = Pattern.compile(
            "(?i)(<script\\b|<iframe\\b|<object\\b|<embed\\b|javascript:|onerror\\s*=|onload\\s*=)");

    private static final Pattern EMAIL_OR_PHONE = Pattern.compile(
            "([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})|(\\b(?:0|\\+84)\\d{9,10}\\b)");

    private static final Pattern ERROR_ANSWER_PATTERNS = Pattern.compile(
            "(?i)(khong the ket noi|loi he thong|tam thoi gian doan|khong co du bang chung|chua tim thay bang chung|no evidence|service unavailable|rate limit|timeout|internal server error)");

    public record EligibilityResult(
            boolean eligible,
            String accessScope,
            String reason,
            String category
    ) {
        public static EligibilityResult allow(String accessScope, String category) {
            return new EligibilityResult(true, accessScope, "ELIGIBLE", category);
        }

        public static EligibilityResult reject(String reason) {
            return new EligibilityResult(false, "NON_CACHEABLE", reason, "NONE");
        }
    }

    private final QuestionNormalizer normalizer;
    private final AiCacheProperties properties;

    public AiCacheEligibilityPolicy(QuestionNormalizer normalizer, AiCacheProperties properties) {
        this.normalizer = normalizer;
        this.properties = properties;
    }

    /**
     * Evaluate whether a question is eligible for shared caching before any LLM/WebSearch call.
     */
    public EligibilityResult evaluateQuestion(
            String rawQuestion,
            String effectiveSearchMode,
            boolean isAdmin,
            boolean hasConversationHistory,
            Long scopedDocumentId,
            boolean hasPrivateAttachment
    ) {
        if (!properties.isEnabled()) {
            return EligibilityResult.reject("CACHE_DISABLED");
        }
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return EligibilityResult.reject("EMPTY_QUESTION");
        }
        String norm = normalizer.normalize(rawQuestion);
        String folded = normalizer.stripDiacritics(norm);

        if (norm.length() < 6) {
            return EligibilityResult.reject("TOO_SHORT");
        }
        if (norm.length() > 1500) {
            return EligibilityResult.reject("TOO_LONG");
        }
        if (hasPrivateAttachment) {
            return EligibilityResult.reject("PRIVATE_ATTACHMENT");
        }
        if (PROMPT_INJECTION.matcher(rawQuestion).find() || PROMPT_INJECTION.matcher(folded).find()) {
            return EligibilityResult.reject("PROMPT_INJECTION_SUSPECTED");
        }
        if (EMAIL_OR_PHONE.matcher(rawQuestion).find()) {
            return EligibilityResult.reject("CONTAINS_PII");
        }
        if (PERSONAL_OR_PRIVATE.matcher(folded).find()) {
            return EligibilityResult.reject("PERSONAL_OR_PRIVATE_QUERY");
        }
        if (ADMIN_INTERNAL_DATA.matcher(folded).find()) {
            return EligibilityResult.reject("ADMIN_INTERNAL_DATA_QUERY");
        }
        if (REALTIME_OR_VOLATILE.matcher(folded).find()) {
            return EligibilityResult.reject("REALTIME_VOLATILE_QUERY");
        }
        if (hasConversationHistory && isContextDependentFollowUp(folded)) {
            return EligibilityResult.reject("FOLLOW_UP_CONTEXT_DEPENDENT");
        }

        // Published Single-Document Chat: isolate strictly per documentId (DOC_<id>)
        if (scopedDocumentId != null && scopedDocumentId > 0) {
            return EligibilityResult.allow("DOC_" + scopedDocumentId, "REPO_GROUNDED");
        }

        // Strict RBAC scope separation:
        // ADMIN web/hybrid search results MUST NEVER be readable by normal users.
        String mode = effectiveSearchMode == null ? "REPOSITORY" : effectiveSearchMode.trim().toUpperCase(Locale.ROOT);
        boolean webMode = "WEB".equals(mode) || "HYBRID".equals(mode);
        if (webMode && !isAdmin) {
            // Non-admin cannot use web mode; treat as PUBLIC_SHARED repository scope.
            return EligibilityResult.allow(AiResponseCacheEntity.SCOPE_PUBLIC_SHARED, classifyCategory(folded, false));
        }

        String accessScope = (isAdmin && webMode)
                ? AiResponseCacheEntity.SCOPE_ADMIN_WEB
                : AiResponseCacheEntity.SCOPE_PUBLIC_SHARED;

        return EligibilityResult.allow(accessScope, classifyCategory(folded, isAdmin && webMode));
    }

    /**
     * Evaluate whether a generated GlobalAnswer is safe, complete, and accurate enough to store in shared cache.
     */
    public EligibilityResult evaluateAnswerForWrite(
            AssistantData.GlobalAnswer answer,
            EligibilityResult questionEligibility
    ) {
        if (questionEligibility == null || !questionEligibility.eligible()) {
            return EligibilityResult.reject("QUESTION_NOT_ELIGIBLE");
        }
        if (answer == null) {
            return EligibilityResult.reject("NULL_ANSWER");
        }
        if (!answer.success()) {
            return EligibilityResult.reject("UNSUCCESSFUL_ANSWER");
        }
        String status = answer.status() == null ? "" : answer.status().toUpperCase(Locale.ROOT);
        if (!"ANSWER".equals(status) && !"COMPLETED".equals(status)) {
            return EligibilityResult.reject("NON_ANSWER_STATUS:" + status);
        }
        String code = answer.code() == null ? "" : answer.code().toUpperCase(Locale.ROOT);
        if (code.contains("INCOMPLETE") || code.contains("MEMORY") || code.contains("CONFIRMATION") || code.contains("ERROR") || code.contains("NO_EVIDENCE") || code.contains("DENIED")
                || code.contains("REFUSED") || code.contains("TIMEOUT") || code.contains("FALLBACK_EMPTY")
                || code.contains("SELF_RAG_UNSUPPORTED") || code.contains("SELF_RAG_INSUFFICIENT")
                || code.contains("SELF_RAG_CONTRADICTORY") || code.contains("INSUFFICIENT_CONTEXT")
                || code.contains("UNSUPPORTED") || code.contains("BLOCK")
                || code.contains("SAVED_LIBRARY") || code.contains("MENTOR")
                || code.contains("RATE_LIMITED") || code.contains("OUT_OF_SCOPE")
                || code.contains("USER_WORKFLOW") || code.contains("OPERATIONAL")
                || code.contains("ADMIN_") || code.contains("CATALOG_") || code.contains("MCP_")
                || code.contains("SMALL_TALK")) {
            return EligibilityResult.reject("NON_CACHEABLE_CODE:" + code);
        }
        String text = answer.answer();
        if (text == null || text.trim().length() < 40) {
            return EligibilityResult.reject("ANSWER_TOO_SHORT_OR_EMPTY");
        }
        if (UNSAFE_HTML.matcher(text).find()) {
            return EligibilityResult.reject("UNSAFE_HTML_IN_ANSWER");
        }
        if (EMAIL_OR_PHONE.matcher(text).find()) {
            return EligibilityResult.reject("PII_IN_ANSWER");
        }
        String foldedAnswer = normalizer.stripDiacritics(text);
        if (text.trim().length() < 180 && ERROR_ANSWER_PATTERNS.matcher(foldedAnswer).find()) {
            return EligibilityResult.reject("ERROR_MESSAGE_CONTENT");
        }
        // Reject personal/admin inventory and live zero-LLM DB/MCP answers from ever entering shared cache
        if (answer.inventory() != null) {
            return EligibilityResult.reject("ADMIN_INVENTORY_NOT_CACHEABLE");
        }
        String source = answer.source() == null ? "" : answer.source().toUpperCase(Locale.ROOT);
        if ("MCP".equals(source) || "DATABASE".equals(source)
                || "MENTOR".equals(source) || "HISTORY".equals(source) || "POLICY".equals(source)) {
            return EligibilityResult.reject("LIVE_SYSTEM_DATA_NOT_CACHEABLE:" + source);
        }
        boolean isWebResult = source.contains("WEB") || source.contains("HYBRID");
        boolean isAcademicWebResult = "INTERNET_ACADEMIC".equals(source)
                || code.startsWith("LOCAL_ACADEMIC_WEB");
        String finalScope = isWebResult
                ? AiResponseCacheEntity.SCOPE_ADMIN_WEB
                : questionEligibility.accessScope();

        // If a non-admin somehow produced a web-tagged or Internet-academic result,
        // NEVER store it into PUBLIC_SHARED (which serves REPOSITORY-only queries).
        if ((isWebResult || isAcademicWebResult) && !AiResponseCacheEntity.SCOPE_ADMIN_WEB.equals(questionEligibility.accessScope())) {
            return EligibilityResult.reject(isAcademicWebResult ? "ACADEMIC_WEB_SCOPE_MISMATCH" : "WEB_SCOPE_MISMATCH");
        }

        // Also check whether all referenced sources are safe (no unverified/error URLs)
        List<AssistantData.Source> sources = answer.sources();
        if (sources != null) {
            for (AssistantData.Source s : sources) {
                if (s != null && s.url() != null && UNSAFE_HTML.matcher(s.url()).find()) {
                    return EligibilityResult.reject("UNSAFE_SOURCE_URL");
                }
            }
        }

        String category = (isWebResult || isAcademicWebResult)
                ? "WEB_HYBRID"
                : ((sources != null && !sources.isEmpty()) ? "REPO_GROUNDED" : questionEligibility.category());

        return EligibilityResult.allow(finalScope, category);
    }

    public Duration resolveTtl(String category, String accessScope) {
        if (AiResponseCacheEntity.SCOPE_ADMIN_WEB.equals(accessScope) || "WEB_HYBRID".equals(category)) {
            return Duration.ofHours(properties.getTtlWebSearchHours());
        }
        return switch (category == null ? "" : category) {
            case "BASIC_KNOWLEDGE" -> Duration.ofDays(properties.getTtlBasicKnowledgeDays());
            case "LEARNING_GUIDE" -> Duration.ofDays(properties.getTtlLearningGuideDays());
            case "REPO_GROUNDED" -> Duration.ofDays(properties.getTtlRepoGroundedDays());
            default -> Duration.ofDays(properties.getTtlLearningGuideDays());
        };
    }

    private boolean isContextDependentFollowUp(String folded) {
        if (FOLLOW_UP_CONTEXT_DEPENDENT.matcher(folded).find()) {
            return true;
        }
        // Short pronoun-heavy follow-ups like "còn cái thứ 2?", "ví dụ đi", "chi tiết bước 3"
        if (folded.length() < 42 && folded.matches(".*\\b(buoc \\d|phan \\d|muc \\d|cai thu \\d|doan tren|y tren|noi them|vi du)\\b.*")) {
            return true;
        }
        return false;
    }

    private String classifyCategory(String folded, boolean isWebMode) {
        if (isWebMode) return "WEB_HYBRID";
        if (folded.matches(".*\\b(lo trinh|hoc .* nhu the nao|tro thanh|roadmap|learning path|gioi thieu sach|khoa hoc|huong dan hoc)\\b.*")) {
            return "LEARNING_GUIDE";
        }
        if (folded.matches(".*\\b(la gi|khai niem|dinh nghia|giai thich|so sanh|khac nhau|what is|explain|difference)\\b.*")) {
            return "BASIC_KNOWLEDGE";
        }
        return "REPO_GROUNDED";
    }
}
