package com.hieu.edurepo.assistant.learning;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.security.agent.PromptInjectionDetector;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.InjectionSource;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Module 04 – Feedback Learning Engine (EduRepo Agent 8.0 – Phase 08, §6).
 *
 * <p>Pipeline: {@code Collection → Validation (anti-spam, prompt injection, feedback poisoning) →
 * Classification (explicit vs implicit behavioral) → Quality Scoring → Experience Update →
 * Isolated Dataset Candidate}. Never assumes every thumbs-up is factually correct and NEVER
 * inserts unverified feedback directly into training sets.</p>
 */
@Service
public class FeedbackLearningService {

    private static final int MAX_FEEDBACK_HISTORY = 1_000;
    private static final long MAX_TRACKED_RATE_USERS = 10_000L;
    private static final long MAX_DEDUP_KEYS = 25_000L;

    private final AdaptiveLearningPolicy policy;
    private final PromptInjectionDetector injectionDetector;
    private final DataLeakageProtectionService dlpService;
    private final ExperienceMemoryService experienceMemory;
    private final AutomatedDatasetService datasetService;
    private final Clock clock;

    private final Deque<FeedbackRecord> records = new ConcurrentLinkedDeque<>();
    private final Cache<Long, Deque<Instant>> userRateWindow = Caffeine.newBuilder()
            .maximumSize(MAX_TRACKED_RATE_USERS)
            .expireAfterAccess(Duration.ofMinutes(5))
            .build();
    private final Cache<String, String> messageUserDedup = Caffeine.newBuilder()
            .maximumSize(MAX_DEDUP_KEYS)
            .expireAfterWrite(Duration.ofHours(24))
            .build();

    @Autowired
    public FeedbackLearningService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) PromptInjectionDetector injectionDetector,
            @Autowired(required = false) DataLeakageProtectionService dlpService,
            ExperienceMemoryService experienceMemory,
            @Lazy @Autowired(required = false) AutomatedDatasetService datasetService
    ) {
        this(policy, injectionDetector, dlpService, experienceMemory, datasetService, Clock.systemUTC());
    }

    public FeedbackLearningService(
            AdaptiveLearningPolicy policy,
            PromptInjectionDetector injectionDetector,
            DataLeakageProtectionService dlpService,
            ExperienceMemoryService experienceMemory,
            AutomatedDatasetService datasetService,
            Clock clock
    ) {
        this.policy = policy;
        this.injectionDetector = injectionDetector != null ? injectionDetector : new PromptInjectionDetector();
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
        this.experienceMemory = experienceMemory;
        this.datasetService = datasetService;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public FeedbackRecord processFeedback(FeedbackSubmission sub) {
        Instant now = clock.instant();
        String fbId = "fb_" + UUID.randomUUID().toString().substring(0, 10);
        if (!policy.isEnabled() || sub == null || sub.signalType() == null) {
            return recordAndReturn(new FeedbackRecord(fbId, null, 0L, FeedbackSignalType.THUMBS_DOWN,
                    FeedbackReliability.IMPLICIT_BEHAVIORAL, false, "", 0.0,
                    "REJECTED_INVALID", "Thiếu thông tin phản hồi hoặc module đang tắt.", null, null, now.toString()));
        }

        boolean isAdmin = sub.userRoles() != null && sub.userRoles().contains(RoleName.ADMIN);
        FeedbackReliability reliability = classifyReliability(sub.signalType(), isAdmin);
        boolean positive = isPositiveSignal(sub.signalType());

        // 1. Anti-spam per-user sliding 60s window (§6, §17)
        if (!isAdmin && isSpamming(sub.userId(), now)) {
            return recordAndReturn(new FeedbackRecord(fbId, sub.messageId(), sub.userId(), sub.signalType(),
                    reliability, positive, "", 0.0, "REJECTED_SPAM",
                    "Vượt giới hạn tốc độ gửi phản hồi (" + policy.getMaxFeedbackPerUserPerMinute() + "/phút).",
                    null, null, now.toString()));
        }

        // 2. Duplicate vote / feedback manipulation guard on same (userId, messageId, signalType)
        if (sub.messageId() != null && !sub.messageId().isBlank()) {
            String voteKey = sub.userId() + ":" + sub.messageId() + ":" + sub.signalType().name();
            if (messageUserDedup.asMap().putIfAbsent(voteKey, fbId) != null) {
                return recordAndReturn(new FeedbackRecord(fbId, sub.messageId(), sub.userId(), sub.signalType(),
                        reliability, positive, "", 0.0, "REJECTED_POISONING",
                        "Phản hồi trùng lặp cho cùng một câu trả lời (chống thao túng đánh giá).",
                        null, null, now.toString()));
            }
        }

        // 3. Prompt Injection & Poisoning screening on comment, question, and answer (§6, §17)
        String comment = sub.comment() == null ? "" : sub.comment();
        var commentInj = injectionDetector.inspect(comment, InjectionSource.USER_PROMPT);
        var answerInj = sub.answerText() == null ? null : injectionDetector.inspect(sub.answerText(), InjectionSource.CHAT_HISTORY);
        if (commentInj.detected() || (answerInj != null && answerInj.detected())) {
            return recordAndReturn(new FeedbackRecord(fbId, sub.messageId(), sub.userId(), sub.signalType(),
                    reliability, positive, "[BLOCKED_INJECTION]", 0.0, "REJECTED_INJECTION",
                    "Phát hiện dấu hiệu Prompt Injection trong nội dung phản hồi — đã chặn tuyệt đối.",
                    null, null, now.toString()));
        }

        String sanitizedComment = dlpService.inspectAndRedact(comment, true).sanitizedText();

        // 4. Quality scoring — NEVER blindly assume THUMBS_UP is factually accurate (§6)!
        double qualityScore = scoreFeedbackQuality(sub, reliability, positive);
        if (positive && !isAdmin && !sub.hasVerifiedCitations() && sub.evidenceScore() < 0.50) {
            return recordAndReturn(new FeedbackRecord(fbId, sub.messageId(), sub.userId(), sub.signalType(),
                    reliability, true, sanitizedComment, qualityScore, "HELD_LOW_CONFIDENCE",
                    "Phản hồi tích cực chưa đủ bằng chứng/trích dẫn xác minh — giữ lại để kiểm duyệt, không tự đưa vào dataset.",
                    null, null, now.toString()));
        }

        // 5. Update Experience Memory with sanitized context
        String expId = null;
        if (experienceMemory != null && sub.questionText() != null && !sub.questionText().isBlank()) {
            var expOpt = experienceMemory.recordExperience(new ExperienceWriteRequest(
                    "USER_FEEDBACK_" + sub.signalType().name(),
                    sub.intent() == null ? "GENERAL_QA" : sub.intent(),
                    isAdmin ? ExperienceScope.SHARED_VERIFIED : ExperienceScope.USER_PRIVATE,
                    reliability == FeedbackReliability.IMPLICIT_BEHAVIORAL ? ExperienceTier.SHORT_TERM : ExperienceTier.LONG_TERM,
                    sub.userId(),
                    sub.userRoles(),
                    sub.questionText() + (sanitizedComment.isBlank() ? "" : " | Feedback: " + sanitizedComment),
                    positive ? "VERIFIED_ANSWER" : "NEEDS_CORRECTION",
                    List.of(),
                    positive ? "POSITIVE_FEEDBACK" : "NEGATIVE_FEEDBACK",
                    positive,
                    qualityScore,
                    0L,
                    sub.signalType().name(),
                    "edurepo-qwen35:2b"
            ));
            if (expOpt.isPresent()) expId = expOpt.get().experienceId();
        }

        // 6. Stage isolated Dataset Candidate ONLY for high-quality verified positive feedback (NEVER straight to training!)
        String candidateId = null;
        if (datasetService != null && positive && qualityScore >= 0.75
                && sub.questionText() != null && !sub.questionText().isBlank()
                && sub.answerText() != null && !sub.answerText().isBlank()) {
            var cand = datasetService.submitCandidate(new DatasetCandidateInput(
                    DatasetCategory.GROUNDED_ANSWERING,
                    isAdmin ? "VERIFIED_ANSWER" : "MODERATED_FEEDBACK",
                    "feedback:" + fbId,
                    sub.sourceDocumentStatus() == null ? "PUBLISHED" : sub.sourceDocumentStatus(),
                    sub.questionText(),
                    sub.answerText(),
                    sub.hasVerifiedCitations(),
                    false,
                    false
            ));
            if (cand != null && !"REJECTED".equals(cand.status())) {
                candidateId = cand.candidateId();
            }
        }

        return recordAndReturn(new FeedbackRecord(
                fbId, sub.messageId(), sub.userId(), sub.signalType(), reliability, positive,
                sanitizedComment, qualityScore, "ACCEPTED", null, expId, candidateId, now.toString()));
    }

    private boolean isSpamming(long userId, Instant now) {
        Deque<Instant> window = userRateWindow.get(userId, k -> new ArrayDeque<>());
        synchronized (window) {
            Instant cutoff = now.minusSeconds(60);
            while (!window.isEmpty() && window.peekFirst().isBefore(cutoff)) {
                window.pollFirst();
            }
            if (window.size() >= policy.getMaxFeedbackPerUserPerMinute()) {
                return true;
            }
            window.addLast(now);
            return false;
        }
    }

    public long getDedupCacheEstimatedSize() {
        messageUserDedup.cleanUp();
        return messageUserDedup.estimatedSize();
    }

    public long getRateWindowCacheEstimatedSize() {
        userRateWindow.cleanUp();
        return userRateWindow.estimatedSize();
    }

    private static FeedbackReliability classifyReliability(FeedbackSignalType type, boolean isAdmin) {
        if (type == FeedbackSignalType.ADMIN_DIRECT_REVIEW && isAdmin) {
            return FeedbackReliability.EXPLICIT_ADMIN_VERIFIED;
        }
        if (type == FeedbackSignalType.USER_REASK) {
            return FeedbackReliability.IMPLICIT_BEHAVIORAL;
        }
        return FeedbackReliability.EXPLICIT_USER;
    }

    private static boolean isPositiveSignal(FeedbackSignalType type) {
        return type == FeedbackSignalType.THUMBS_UP || type == FeedbackSignalType.ADMIN_DIRECT_REVIEW;
    }

    private static double scoreFeedbackQuality(FeedbackSubmission sub, FeedbackReliability rel, boolean positive) {
        double base = switch (rel) {
            case EXPLICIT_ADMIN_VERIFIED -> 0.90;
            case EXPLICIT_USER -> 0.55;
            case IMPLICIT_BEHAVIORAL -> 0.35;
        };
        if (sub.hasVerifiedCitations()) base += 0.20;
        base += Math.max(0.0, Math.min(0.20, sub.evidenceScore() * 0.20));
        if (!positive && sub.comment() != null && sub.comment().strip().length() >= 10) base += 0.10;
        return Math.round(Math.min(1.0, base) * 100.0) / 100.0;
    }

    private FeedbackRecord recordAndReturn(FeedbackRecord rec) {
        records.addFirst(rec);
        while (records.size() > MAX_FEEDBACK_HISTORY) records.pollLast();
        return rec;
    }

    public List<FeedbackRecord> listRecent(int limit) {
        return records.stream().limit(Math.max(1, limit)).toList();
    }

    public Map<String, Object> getSummaryMetrics() {
        int total = records.size(), positive = 0, negative = 0, accepted = 0, rejected = 0, held = 0;
        for (FeedbackRecord r : records) {
            if ("ACCEPTED".equals(r.validationStatus())) {
                accepted++;
                if (r.positive()) positive++; else negative++;
            } else if ("HELD_LOW_CONFIDENCE".equals(r.validationStatus())) {
                held++;
            } else {
                rejected++;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalFeedback", total);
        m.put("acceptedFeedback", accepted);
        m.put("positiveFeedback", positive);
        m.put("negativeFeedback", negative);
        m.put("heldLowConfidence", held);
        m.put("rejectedSpamOrPoisoning", rejected);
        return m;
    }
}
