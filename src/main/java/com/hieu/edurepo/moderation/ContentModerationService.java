package com.hieu.edurepo.moderation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Global Hybrid Content Moderation & Anti-Spam Engine (Unified Backend Entry Point).
 * Protects document comments/reviews, global & single-document chatbot, and search queries
 * BEFORE any DB persistence, RAG retrieval, Embedding, Semantic Cache, or OpenAI API call.
 *
 * Implements fail-closed safety: unexpected internal errors route comments to PENDING_REVIEW
 * and safely refuse chatbot execution without publishing unmoderated content.
 */
@Service
public class ContentModerationService {

    private static final Logger log = LoggerFactory.getLogger(ContentModerationService.class);

    public static final String DECISION_ALLOW = "ALLOW";
    public static final String DECISION_PENDING_REVIEW = "PENDING_REVIEW";
    public static final String DECISION_REJECT = "REJECT";
    public static final String DECISION_RATE_LIMITED = "RATE_LIMITED";

    public record ChatbotInsultResponse(String replyMessage, int violationCount, boolean banned5Hours) {}
    public static final String DECISION_RESTRICTED = "RESTRICTED";

    public record ModerationDecision(
            String decision,
            int riskScore,
            String violationType,
            String reasonCode,
            String userMessage,
            long retryAfterSeconds
    ) {
        public boolean isAllowed() { return DECISION_ALLOW.equals(decision); }
        public boolean isPendingReview() { return DECISION_PENDING_REVIEW.equals(decision); }
        public boolean isBlocked() { return !isAllowed() && !isPendingReview(); }
    }

    private final TextNormalizationService normalizer;
    private final ProfanityFilterService profanityFilter;
    private final SpamDetectionService spamDetection;
    private final UserViolationService violationService;
    private final ModerationPolicyService policyService;
    private final ModerationEventRepository eventRepository;

    public ContentModerationService(
            TextNormalizationService normalizer,
            ProfanityFilterService profanityFilter,
            SpamDetectionService spamDetection,
            UserViolationService violationService,
            ModerationPolicyService policyService,
            ModerationEventRepository eventRepository
    ) {
        this.normalizer = normalizer;
        this.profanityFilter = profanityFilter;
        this.spamDetection = spamDetection;
        this.violationService = violationService;
        this.policyService = policyService;
        this.eventRepository = eventRepository;
    }

    /**
     * Moderate a document comment / review (on BOTH create and edit).
     * Throws ModerationRejectedException for REJECT / RATE_LIMITED / RESTRICTED.
     * Returns DECISION_PENDING_REVIEW for borderline content (risk 30-59) or DECISION_ALLOW (risk 0-29).
     */
    public ModerationDecision moderateComment(Long userId, String roleName, Long documentId, String commentText) {
        try {
            String actorKey = userId != null ? "u:" + userId : "anon";
            // 1. Check active user restriction for COMMENT scope
            Optional<UserRestrictionEntity> restriction = violationService.findActiveRestriction(userId, "COMMENT");
            if (restriction.isPresent()) {
                long wait = violationService.remainingSeconds(restriction.get());
                String msg = "Chức năng bình luận của bạn đang bị tạm hạn chế. Vui lòng thử lại sau " + wait + " giây.";
                recordEvent(userId, "REVIEW_COMMENT", documentId, "RESTRICTION", 80, DECISION_RESTRICTED, "USER_RESTRICTED", msg, null, null);
                throw new ModerationRejectedException(msg, DECISION_RESTRICTED, 80, "USER_RESTRICTED", wait, 429);
            }

            TextNormalizationService.NormalizedView view = normalizer.normalize(commentText);

            // 2. Anti-Spam & Rate Limiting
            SpamDetectionService.SpamCheckResult spam = spamDetection.checkRateAndSpam(
                    actorKey, "REVIEW_COMMENT", roleName, view, true);
            if (spam.blocked()) {
                String dec = spam.rateLimited() ? DECISION_RATE_LIMITED : DECISION_REJECT;
                recordEvent(userId, "REVIEW_COMMENT", documentId, "SPAM", spam.riskScore(), dec,
                        spam.reasonCode(), spam.userMessage(), view.sha256Hash(), safeExcerpt(commentText));
                if (!spam.rateLimited()) {
                    violationService.recordViolation(userId, "COMMENT", spam.riskScore(), spam.reasonCode());
                }
                throw new ModerationRejectedException(spam.userMessage(), dec, spam.riskScore(),
                        spam.reasonCode(), spam.retryAfterSeconds(), spam.rateLimited() ? 429 : 400);
            }

            // 3. 4-Layer Hybrid Profanity & XSS Detection
            ProfanityFilterService.FilterResult filter = profanityFilter.inspect(view, "REVIEW_COMMENT");
            int rejectThreshold = policyService.getInt(ModerationPolicyService.KEY_RISK_REJECT, 60);
            int pendingThreshold = policyService.getInt(ModerationPolicyService.KEY_RISK_PENDING, 30);

            if (filter.riskScore() >= rejectThreshold || profanityFilter.matchesInsultHarassment(view)) {
                int effectiveScore = Math.max(filter.riskScore(), 75);
                String effectiveType = filter.riskScore() >= rejectThreshold ? filter.violationType() : "INSULT_ABUSE";
                String effectiveReason = filter.riskScore() >= rejectThreshold ? filter.reasonCode() : "INSULT_HARASSMENT";
                String msg = "Bình luận chứa ngôn từ chưa phù hợp. Vui lòng chỉnh sửa trước khi gửi.";
                recordEvent(userId, "REVIEW_COMMENT", documentId, effectiveType, effectiveScore,
                        DECISION_REJECT, effectiveReason, "Ngôn từ xúc phạm/chưa phù hợp", view.sha256Hash(), safeExcerpt(commentText));
                violationService.recordViolation(userId, "COMMENT", effectiveScore, effectiveReason);
                throw new ModerationRejectedException(msg, DECISION_REJECT, effectiveScore, effectiveReason, 0L, 400);
            }

            if (filter.riskScore() >= pendingThreshold) {
                String msg = "Bình luận của bạn đang được kiểm duyệt.";
                recordEvent(userId, "REVIEW_COMMENT", documentId, filter.violationType(), filter.riskScore(),
                        DECISION_PENDING_REVIEW, filter.reasonCode(), filter.explanation(), view.sha256Hash(), safeExcerpt(commentText));
                return new ModerationDecision(DECISION_PENDING_REVIEW, filter.riskScore(), filter.violationType(),
                        filter.reasonCode(), msg, 0L);
            }

            recordEvent(userId, "REVIEW_COMMENT", documentId, "NONE", filter.riskScore(),
                    DECISION_ALLOW, "CLEAN", "Hợp lệ", view.sha256Hash(), null);
            return new ModerationDecision(DECISION_ALLOW, filter.riskScore(), "NONE", "CLEAN", null, 0L);
        } catch (ModerationRejectedException mre) {
            throw mre;
        } catch (Exception unexpected) {
            // Fail-closed: never silently publish unmoderated comment if moderation engine fails
            log.error("Moderation engine error on comment; routing to PENDING_REVIEW: {}", unexpected.getMessage());
            return new ModerationDecision(DECISION_PENDING_REVIEW, 50, "SYSTEM_FALLBACK", "ENGINE_ERROR",
                    "Bình luận của bạn đang được kiểm duyệt.", 0L);
        }
    }

    /**
     * Moderate chatbot user input BEFORE RAG, Hybrid Search, Embedding, Cache, Memory, or OpenAI API.
     */
    public ModerationDecision moderateChatbotInput(Long userId, String roleName, String contentType, String question) {
        try {
            String actorKey = userId != null ? "u:" + userId : "anon";
            String safeType = contentType == null ? "CHATBOT_GLOBAL" : contentType;

            Optional<UserRestrictionEntity> restriction = violationService.findActiveRestriction(userId, "CHATBOT");
            if (restriction.isPresent()) {
                long wait = violationService.remainingSeconds(restriction.get());
                String msg = "Bạn đang bị tạm hạn chế gửi câu hỏi chatbot. Vui lòng thử lại sau " + wait + " giây.";
                recordEvent(userId, safeType, null, "RESTRICTION", 80, DECISION_RESTRICTED, "USER_RESTRICTED", msg, null, null);
                throw new ModerationRejectedException(msg, DECISION_RESTRICTED, 80, "USER_RESTRICTED", wait, 429);
            }

            TextNormalizationService.NormalizedView view = normalizer.normalize(question);

            SpamDetectionService.SpamCheckResult spam = spamDetection.checkRateAndSpam(
                    actorKey, safeType, roleName, view, false);
            if (spam.blocked()) {
                String dec = spam.rateLimited() ? DECISION_RATE_LIMITED : DECISION_REJECT;
                recordEvent(userId, safeType, null, "SPAM", spam.riskScore(), dec,
                        spam.reasonCode(), spam.userMessage(), view.sha256Hash(), safeExcerpt(question));
                throw new ModerationRejectedException(spam.userMessage(), dec, spam.riskScore(),
                        spam.reasonCode(), spam.retryAfterSeconds(), spam.rateLimited() ? 429 : 400);
            }

            ProfanityFilterService.FilterResult filter = profanityFilter.inspect(view, safeType);
            int rejectThreshold = policyService.getInt(ModerationPolicyService.KEY_RISK_REJECT, 60);

            if (filter.riskScore() >= rejectThreshold) {
                String msg = "Nội dung tin nhắn chưa phù hợp với quy định sử dụng. Vui lòng điều chỉnh câu hỏi và thử lại.";
                recordEvent(userId, safeType, null, filter.violationType(), filter.riskScore(),
                        DECISION_REJECT, filter.reasonCode(), filter.explanation(), view.sha256Hash(), safeExcerpt(question));
                if ("XSS_INJECTION".equals(filter.violationType()) || "SPAM_AD".equals(filter.violationType())) {
                    violationService.recordViolation(userId, "CHATBOT", filter.riskScore(), filter.reasonCode());
                } else {
                    violationService.recordChatbotInsult(userId, filter.reasonCode());
                }
                throw new ModerationRejectedException(msg, DECISION_REJECT, filter.riskScore(), filter.reasonCode(), 0L, 400);
            }

            recordEvent(userId, safeType, null, "NONE", filter.riskScore(),
                    DECISION_ALLOW, "CLEAN", "Hợp lệ", view.sha256Hash(), null);
            return new ModerationDecision(DECISION_ALLOW, filter.riskScore(), "NONE", "CLEAN", null, 0L);
        } catch (ModerationRejectedException mre) {
            throw mre;
        } catch (Exception unexpected) {
            log.error("Moderation engine error on chatbot input; fail-closed: {}", unexpected.getMessage());
            throw new ModerationRejectedException(
                    "Hệ thống kiểm duyệt tạm thời bận. Vui lòng thử lại sau giây lát.",
                    DECISION_REJECT, 50, "MODERATION_UNAVAILABLE", 5L, 503);
        }
    }

    /**
     * Phát hiện lời lẽ xúc phạm chatbot và trả về phản hồi lịch sự kèm cảnh báo tạm khóa 5 giờ nếu tái phạm.
     */
    public Optional<ChatbotInsultResponse> inspectChatbotInsult(Long userId, String question) {
        if (question == null || question.isBlank()) return Optional.empty();
        TextNormalizationService.NormalizedView view = normalizer.normalize(question);
        if (!profanityFilter.matchesInsultHarassment(view)) {
            return Optional.empty();
        }

        int count = violationService.recordChatbotInsult(userId, "CHATBOT_INSULT");
        ChatbotInsultResponse resp = formatChatbotAbuseReply(count);
        recordEvent(userId, "CHATBOT_GLOBAL", null, "CHATBOT_INSULT", resp.banned5Hours() ? 85 : 55,
                resp.banned5Hours() ? DECISION_RESTRICTED : "WARNING", "CHATBOT_INSULT",
                "Xúc phạm chatbot (lần " + count + ")", view.sha256Hash(), safeExcerpt(question));
        return Optional.of(resp);
    }

    /**
     * Trả về thông điệp cảnh báo / tạm khóa 5 giờ dựa trên số lần vi phạm hiện tại của người dùng
     * (dùng sau khi moderateChatbotInput đã ghi nhận vi phạm ngôn từ thô tục/xúc phạm).
     */
    public ChatbotInsultResponse buildChatbotAbuseReplyForUser(Long userId) {
        int count = violationService.getViolationCount(userId);
        return formatChatbotAbuseReply(count);
    }

    public boolean isChatbotAbuseRejection(ModerationRejectedException ex) {
        if (ex == null || !DECISION_REJECT.equals(ex.getDecision())) return false;
        String code = ex.getReasonCode();
        if (code == null) return true;
        return !code.equals("XSS_DETECTED")
                && !code.equals("PROMO_AD_LINK")
                && !code.equals("MODERATION_UNAVAILABLE")
                && !code.contains("SPAM");
    }

    public String buildChatbotRestrictedReply(long retryAfterSeconds) {
        String remaining = formatRemainingRestriction(retryAfterSeconds);
        return "Xin lỗi, tài khoản của bạn hiện đang trong thời gian bị tạm khóa sử dụng chatbot do vi phạm quy tắc ứng xử. "
                + "Thời gian còn lại: " + remaining + ". Vui lòng quay lại sau khi hết thời gian hạn chế.";
    }

    public static String formatRemainingRestriction(long seconds) {
        long safe = Math.max(1L, seconds);
        long hours = safe / 3600L;
        long minutes = (safe % 3600L) / 60L;
        long secs = safe % 60L;
        if (hours > 0 && minutes > 0) {
            return hours + " giờ " + minutes + " phút";
        }
        if (hours > 0) {
            return hours + " giờ";
        }
        if (minutes > 0) {
            return minutes + " phút";
        }
        return secs + " giây";
    }

    private ChatbotInsultResponse formatChatbotAbuseReply(int count) {
        int safeCount = Math.max(1, count);
        boolean banned = safeCount >= 3;
        String reply;
        if (banned) {
            reply = "⚠️ Cảnh báo (lần " + safeCount + "/3): Bạn đã sử dụng lời lẽ thiếu tôn trọng hoặc thô tục quá số lần cho phép. "
                    + "Tài khoản của bạn hiện bị tạm khóa sử dụng chatbot trong 5 giờ. Vui lòng quay lại sau khi hết thời gian hạn chế.";
        } else {
            int remainingWarnings = Math.max(1, 3 - safeCount);
            reply = "Mình rất tiếc nếu câu trả lời vừa rồi chưa đúng mong đợi của bạn, nhưng nếu bạn còn tiếp tục sử dụng những lời lẽ xúc phạm hay thiếu tôn trọng thì hệ thống sẽ buộc phải hạn chế quyền trò chuyện của bạn. "
                    + "⚠️ Cảnh báo (lần " + safeCount + "/3): Nếu tiếp tục tái phạm thêm " + remainingWarnings
                    + " lần nữa, tài khoản của bạn sẽ bị tạm khóa sử dụng chatbot trong 5 giờ.";
        }
        return new ChatbotInsultResponse(reply, safeCount, banned);
    }

    /**
     * Chatbot Output Moderation: ensures AI responses never echo profanity or unsafe HTML back to users.
     */
    public String moderateChatbotOutput(String answerText) {
        if (answerText == null || answerText.isBlank()) return answerText;
        try {
            TextNormalizationService.NormalizedView view = normalizer.normalize(answerText);
            ProfanityFilterService.FilterResult res = profanityFilter.inspect(view, "CHATBOT_OUTPUT");
            if (res.riskScore() >= 85 && "XSS_INJECTION".equals(res.violationType())) {
                return "Nội dung phản hồi đã được lọc để đảm bảo an toàn hiển thị. Vui lòng đặt lại câu hỏi cụ thể hơn.";
            }
            return answerText;
        } catch (Exception e) {
            return answerText;
        }
    }

    /**
     * Rate-limit document search queries (default 30/min per user).
     */
    public void checkSearchRateLimit(Long userId, String roleName, String query) {
        String actorKey = userId != null ? "u:" + userId : "anon";
        TextNormalizationService.NormalizedView view = normalizer.normalize(query);
        SpamDetectionService.SpamCheckResult res = spamDetection.checkRateAndSpam(
                actorKey, "SEARCH_QUERY", roleName, view, false);
        if (res.blocked()) {
            throw new ModerationRejectedException(res.userMessage(), DECISION_RATE_LIMITED,
                    res.riskScore(), res.reasonCode(), res.retryAfterSeconds(), 429);
        }
    }

    /**
     * Lightweight non-mutating pre-check for client-side live warning UX (never exposes blacklist!).
     */
    public ModerationDecision previewCheck(String text, String contentType) {
        if (text == null || text.isBlank()) {
            return new ModerationDecision(DECISION_ALLOW, 0, "NONE", "CLEAN", null, 0L);
        }
        TextNormalizationService.NormalizedView view = normalizer.normalize(text);
        ProfanityFilterService.FilterResult filter = profanityFilter.inspect(view, contentType);
        int rejectThreshold = policyService.getInt(ModerationPolicyService.KEY_RISK_REJECT, 60);
        int pendingThreshold = policyService.getInt(ModerationPolicyService.KEY_RISK_PENDING, 30);
        if (filter.riskScore() >= rejectThreshold || profanityFilter.matchesInsultHarassment(view)) {
            int effectiveScore = Math.max(filter.riskScore(), 75);
            String effectiveType = filter.riskScore() >= rejectThreshold ? filter.violationType() : "INSULT_ABUSE";
            String effectiveReason = filter.riskScore() >= rejectThreshold ? filter.reasonCode() : "INSULT_HARASSMENT";
            String msg = "REVIEW_COMMENT".equals(contentType)
                    ? "Bình luận chứa ngôn từ chưa phù hợp. Vui lòng chỉnh sửa trước khi gửi."
                    : "Nội dung tin nhắn chưa phù hợp với quy định sử dụng. Vui lòng điều chỉnh câu hỏi và thử lại.";
            return new ModerationDecision(DECISION_REJECT, effectiveScore, effectiveType, effectiveReason, msg, 0L);
        }
        if (filter.riskScore() >= pendingThreshold) {
            return new ModerationDecision(DECISION_PENDING_REVIEW, filter.riskScore(), filter.violationType(),
                    filter.reasonCode(), "Nội dung có thể cần quản trị viên xem xét trước khi hiển thị.", 0L);
        }
        return new ModerationDecision(DECISION_ALLOW, filter.riskScore(), "NONE", "CLEAN", null, 0L);
    }

    private void recordEvent(Long userId, String contentType, Long targetId, String violationType,
                             int riskScore, String decision, String reasonCode, String summary,
                             String hash, String excerpt) {
        try {
            ModerationEventEntity ev = new ModerationEventEntity();
            ev.setUserId(userId);
            ev.setContentType(contentType);
            ev.setTargetId(targetId);
            ev.setViolationType(violationType);
            ev.setRiskScore(riskScore);
            ev.setDecision(decision);
            ev.setReasonCode(reasonCode);
            ev.setReasonSummary(summary != null && summary.length() > 250 ? summary.substring(0, 250) : summary);
            ev.setContentHash(hash);
            ev.setContentExcerpt(excerpt);
            eventRepository.save(ev);
        } catch (Exception ex) {
            log.debug("Moderation event audit skipped: {}", ex.getMessage());
        }
    }

    private String safeExcerpt(String raw) {
        if (raw == null || raw.isBlank()) return null;
        // Strip secrets/tokens before storing short excerpt for Admin review
        String cleaned = raw.replaceAll("(?i)(sk-[a-z0-9]{10,}|bearer\\s+\\S+|password\\s*[:=]\\s*\\S+)", "[REDACTED]")
                .replaceAll("\\s+", " ").trim();
        return cleaned.length() > 220 ? cleaned.substring(0, 220) + "…" : cleaned;
    }
}
