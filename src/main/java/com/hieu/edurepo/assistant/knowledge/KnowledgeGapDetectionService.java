package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceAgentService;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Knowledge Gap Detection Engine (§4, §5, §6, §19).
 *
 * <p>Strictly distinguishes genuine knowledge gaps from technical failures, out-of-scope queries,
 * unclear prompts, and unauthorized access attempts. Classifies all 10 gap types accurately,
 * never concludes {@code OUTDATED_KNOWLEDGE} without version/factual evidence, and routes
 * technical RAG/indexing/embedding gaps to {@link MaintenanceAgentService} instead of falsely
 * recommending new document uploads.</p>
 */
@Service("agentKnowledgeGapDetectionService")
public class KnowledgeGapDetectionService {

    private final KnowledgeAgentPolicy policy;
    private final KnowledgeTopicClusteringService clusteringService;
    private final KnowledgeDemandAnalysisService demandService;
    private final KnowledgePriorityService priorityService;
    private final KnowledgeRecommendationService recommendationService;
    private final KnowledgeMapService mapService;
    private final MaintenanceAgentService maintenanceAgent;
    private final DataLeakageProtectionService dlpService;

    @Autowired
    public KnowledgeGapDetectionService(
            KnowledgeAgentPolicy policy,
            KnowledgeTopicClusteringService clusteringService,
            KnowledgeDemandAnalysisService demandService,
            KnowledgePriorityService priorityService,
            KnowledgeRecommendationService recommendationService,
            KnowledgeMapService mapService,
            @Autowired(required = false) MaintenanceAgentService maintenanceAgent,
            @Autowired(required = false) DataLeakageProtectionService dlpService
    ) {
        this.policy = policy;
        this.clusteringService = clusteringService;
        this.demandService = demandService;
        this.priorityService = priorityService;
        this.recommendationService = recommendationService;
        this.mapService = mapService;
        this.maintenanceAgent = maintenanceAgent;
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
    }

    /**
     * Evaluates an incoming signal and decides whether to:
     * (a) exclude (technical outage / out-of-scope / unclear / unauthorized),
     * (b) classify as RETRIEVAL_GAP and route to Maintenance Agent, or
     * (c) record/update one of the 10 Knowledge Gap types with Priority &amp; Recommendation.
     */
    public GapDetectionOutcome processSignal(
            KnowledgeSignal signal,
            Map<String, KnowledgeGapRecord> gapStore,
            Map<String, Integer> liveDocCountByTopic
    ) {
        if (signal == null) {
            return excluded("NULL_SIGNAL", false);
        }
        // 1. Security / Unauthorized access exclusion (§4, §6, §17)
        if (signal.unauthorizedAccessAttempt()) {
            return excluded("UNAUTHORIZED_ACCESS_EXCLUDED", false);
        }
        // 2. Infrastructure outage exclusion — NEVER blame missing knowledge when MySQL or ChatApi is down (§6)
        if (!signal.mysqlHealthy()) {
            routeTechnicalIssueToMaintenance("MySQL unavailable during knowledge gap check");
            return excluded("MYSQL_OUTAGE_TECHNICAL_ERROR", true);
        }
        if (!signal.chatApiHealthy()) {
            routeTechnicalIssueToMaintenance("ChatApi unavailable during knowledge gap check");
            return excluded("CHAT_API_OUTAGE_TECHNICAL_ERROR", true);
        }

        // 3. Query validity & academic scope check (§4, §6)
        String sanitized = dlpService.inspectAndRedact(signal.queryText() == null ? "" : signal.queryText(), true).sanitizedText();
        String folded = QueryNormalizationService.fold(sanitized);
        Optional<String> invalidReason = policy.checkQueryValidity(folded);
        if (invalidReason.isPresent()) {
            return excluded(invalidReason.get(), false);
        }

        // 4. Cluster into topic (never storing raw private prompt) and record anti-spam demand
        TopicCluster topic = clusteringService.resolveOrCreateTopic(sanitized, signal.userId(), null);
        boolean hasGapSignal = signal.matchedPublishedDocsCount() == 0
                || signal.matchedUnindexedOrMissingEmbDocsCount() > 0
                || signal.retrievalEvidenceQuality() < 0.70
                || signal.reflectionFlaggedInsufficient()
                || signal.hasConflictInSources()
                || (signal.practicalExampleRequested() && !signal.hasPracticalExamplesInDocs())
                || (!signal.hasMatchingLanguageInDocs() && signal.requestedLanguage() != null && !signal.requestedLanguage().isBlank())
                || (!signal.hasMatchingSkillLevelInDocs() && signal.requestedSkillLevel() != null && signal.requestedSkillLevel() != SkillLevel.GENERAL)
                || hasVerifiedVersionOutdated(signal)
                || signal.ragTechnicalError()
                || signal.embeddingTechnicalError();

        demandService.recordDemand(topic.topicId(), topic.domainName(), signal.userId(), hasGapSignal, signal.timestampUtc());

        // 5. Well-covered healthy query -> NOT a knowledge gap!
        if (!hasGapSignal) {
            return excluded("KNOWLEDGE_SUFFICIENTLY_COVERED", false);
        }

        // 6. Distinguish technical RAG/Indexing/Embedding fault vs Knowledge Gap (§6, §19)
        boolean technicalRetrievalCause = signal.ragTechnicalError()
                || signal.embeddingTechnicalError()
                || signal.matchedUnindexedOrMissingEmbDocsCount() > 0;

        KnowledgeGapType gapType = classifyGapType(signal, topic, technicalRetrievalCause, liveDocCountByTopic);
        boolean routedToMaint = false;
        if (gapType == KnowledgeGapType.RETRIEVAL_GAP) {
            routeTechnicalIssueToMaintenance("RETRIEVAL_GAP detected for topic " + topic.topicName()
                    + " (unindexed/missingEmb=" + signal.matchedUnindexedOrMissingEmbDocsCount()
                    + ", ragErr=" + signal.ragTechnicalError() + ", embErr=" + signal.embeddingTechnicalError() + ")");
            routedToMaint = true;
        }

        // 7. Compute real Demand, Coverage, and 6-Factor Priority (§9, §10)
        TopicDemandStats demand = demandService.computeTopicDemand(topic, Instant.now());
        double coverage = topic.coverageLevel() == CoverageLevel.INSUFFICIENT_EVIDENCE
                ? (signal.matchedPublishedDocsCount() == 0 ? 0.0 : Math.min(70.0, signal.retrievalEvidenceQuality() * 75.0))
                : topic.coverageScore();
        double existingQuality = signal.matchedPublishedDocsCount() == 0 ? 0.0 : Math.min(100.0, signal.retrievalEvidenceQuality() * 100.0);
        double academicImportance = mapService.academicImportanceOf(topic.topicId());

        var prio = priorityService.score(
                demand.normalizedDemandScore(), coverage, demand.uniqueUsers(),
                existingQuality, demand.growthRatePercent(), academicImportance);

        String now = signal.timestampUtc() == null || signal.timestampUtc().isBlank() ? Instant.now().toString() : signal.timestampUtc();
        String key = topic.topicId() + "|" + gapType.name();
        KnowledgeGapRecord existing = gapStore.get(key);
        String gapId = existing != null ? existing.gapId() : "gap_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        double confidence = computeConfidence(signal, gapType);
        String severity = prio.tier() == PriorityTier.CRITICAL ? "CRITICAL"
                : (prio.tier() == PriorityTier.HIGH ? "HIGH" : (prio.tier() == PriorityTier.MEDIUM ? "MEDIUM" : "LOW"));
        GapLifecycleStatus nextStatus = existing == null
                ? (routedToMaint ? GapLifecycleStatus.ANALYZING : GapLifecycleStatus.CONFIRMED)
                : (existing.status() == GapLifecycleStatus.RESOLVED ? GapLifecycleStatus.REOPENED : existing.status());

        KnowledgeGapRecord rec = new KnowledgeGapRecord(
                gapId,
                topic.topicId(),
                topic.topicName(),
                topic.domainName(),
                gapType,
                nextStatus,
                severity,
                prio.tier(),
                prio.totalScore(),
                demand.normalizedDemandScore(),
                coverage,
                confidence,
                Math.max(demand.totalQueries(), existing == null ? 1 : existing.questionCount() + 1),
                Math.max(demand.uniqueUsers(), 1),
                signal.matchedPublishedDocsCount(),
                topic.relatedKeywords(),
                "source=" + signal.source() + ",evidenceQuality=" + signal.retrievalEvidenceQuality(),
                buildRootCause(gapType, signal, topic),
                routedToMaint,
                existing != null ? existing.createdAtUtc() : now,
                now,
                now,
                null
        );
        gapStore.put(key, rec);

        KnowledgeRecommendation recommendation = recommendationService.generateRecommendation(
                rec, signal.requestedSkillLevel(), signal.requestedLanguage());

        return new GapDetectionOutcome(true, false, null, routedToMaint, rec, recommendation);
    }

    private KnowledgeGapType classifyGapType(
            KnowledgeSignal s,
            TopicCluster topic,
            boolean technicalRetrievalCause,
            Map<String, Integer> docCounts
    ) {
        // Priority 1: Technical retrieval/indexing/embedding issue when doc actually exists -> RETRIEVAL_GAP (§6)
        if (technicalRetrievalCause) {
            return KnowledgeGapType.RETRIEVAL_GAP;
        }
        // Priority 2: Conflicting sources
        if (s.hasConflictInSources()) {
            return KnowledgeGapType.KNOWLEDGE_CONFLICT;
        }
        // Priority 3: Verified version mismatch -> OUTDATED_KNOWLEDGE (§5.3)
        if (hasVerifiedVersionOutdated(s)) {
            return KnowledgeGapType.OUTDATED_KNOWLEDGE;
        }
        // Priority 4: Totally missing documents
        if (s.matchedPublishedDocsCount() <= 0) {
            return KnowledgeGapType.MISSING_KNOWLEDGE;
        }
        // Priority 5: Specific targeted gaps when docs exist (language / skill level / practical examples)
        if (s.requestedLanguage() != null && !s.requestedLanguage().isBlank() && !s.hasMatchingLanguageInDocs()) {
            return KnowledgeGapType.LANGUAGE_GAP;
        }
        if (s.requestedSkillLevel() != null && s.requestedSkillLevel() != SkillLevel.GENERAL && !s.hasMatchingSkillLevelInDocs()) {
            return KnowledgeGapType.SKILL_LEVEL_GAP;
        }
        if (s.practicalExampleRequested() && !s.hasPracticalExamplesInDocs()) {
            return KnowledgeGapType.PRACTICAL_EXAMPLE_GAP;
        }
        // Priority 6: Missing learning-path prerequisite (§5.10, §12)
        if (docCounts != null && !mapService.findMissingPrerequisites(topic.topicId(), docCounts).isEmpty()
                && s.retrievalEvidenceQuality() >= 0.50) {
            return KnowledgeGapType.LEARNING_PATH_GAP;
        }
        if (s.retrievalEvidenceQuality() < 0.40) {
            return KnowledgeGapType.LOW_QUALITY_KNOWLEDGE;
        }
        return KnowledgeGapType.INSUFFICIENT_KNOWLEDGE;
    }

    /** Strictly requires concrete version evidence to classify OUTDATED_KNOWLEDGE (§5.3). */
    private static boolean hasVerifiedVersionOutdated(KnowledgeSignal s) {
        return s.requestedVersionHint() != null && !s.requestedVersionHint().isBlank()
                && s.existingDocVersionHint() != null && !s.existingDocVersionHint().isBlank()
                && !s.requestedVersionHint().trim().equalsIgnoreCase(s.existingDocVersionHint().trim());
    }

    private static double computeConfidence(KnowledgeSignal s, KnowledgeGapType type) {
        double c = 0.72;
        if (s.reflectionFlaggedInsufficient()) c += 0.12;
        if (type == KnowledgeGapType.MISSING_KNOWLEDGE || type == KnowledgeGapType.RETRIEVAL_GAP) c += 0.10;
        if (type == KnowledgeGapType.OUTDATED_KNOWLEDGE && hasVerifiedVersionOutdated(s)) c += 0.14;
        return Math.min(0.99, Math.round(c * 100.0) / 100.0);
    }

    private static String buildRootCause(KnowledgeGapType type, KnowledgeSignal s, TopicCluster topic) {
        return switch (type) {
            case RETRIEVAL_GAP -> "Tài liệu đã tồn tại nhưng chưa lập chỉ mục/thiếu embedding hoặc gặp lỗi truy xuất RAG — đã chuyển Maintenance Agent kiểm tra.";
            case OUTDATED_KNOWLEDGE -> "Tài liệu hiện có (" + s.existingDocVersionHint() + ") cũ hơn phiên bản được hỏi (" + s.requestedVersionHint() + ").";
            case KNOWLEDGE_CONFLICT -> "Các nguồn tài liệu về " + topic.topicName() + " có thông tin mâu thuẫn chưa xác minh.";
            case MISSING_KNOWLEDGE -> "Chưa có tài liệu PUBLISHED nào phù hợp với chủ đề " + topic.topicName() + ".";
            case LANGUAGE_GAP -> "Thiếu tài liệu ngôn ngữ [" + s.requestedLanguage() + "] cho chủ đề " + topic.topicName() + ".";
            case SKILL_LEVEL_GAP -> "Thiếu tài liệu trình độ " + s.requestedSkillLevel() + " cho chủ đề " + topic.topicName() + ".";
            case PRACTICAL_EXAMPLE_GAP -> "Có lý thuyết nhưng thiếu bài tập/ví dụ thực hành cho " + topic.topicName() + ".";
            case LOW_QUALITY_KNOWLEDGE -> "Chất lượng bằng chứng từ tài liệu hiện có thấp (" + s.retrievalEvidenceQuality() + ").";
            case LEARNING_PATH_GAP -> "Thiếu học liệu cho kiến thức tiên quyết trước khi học " + topic.topicName() + ".";
            case INSUFFICIENT_KNOWLEDGE -> "Tài liệu hiện có chưa đủ nội dung chi tiết cho câu hỏi về " + topic.topicName() + ".";
        };
    }

    private void routeTechnicalIssueToMaintenance(String message) {
        if (maintenanceAgent != null) {
            try {
                maintenanceAgent.logAnalyzer().ingestLogLine("WARN Retrieval/Technical gap signal: " + message, Instant.now().toString());
            } catch (Exception ignored) {}
        }
    }

    private static GapDetectionOutcome excluded(String reason, boolean routedToMaint) {
        return new GapDetectionOutcome(false, true, reason, routedToMaint, null, null);
    }
}
