package com.hieu.edurepo.assistant.knowledge;

import java.util.*;

/**
 * Core contracts, 10 Knowledge Gap types (§5), 11-state Lifecycle (§14),
 * Coverage &amp; Priority tiers (§10, §13), Knowledge Map edges (§12),
 * Demand analytics (§9), Recommendations (§11), and Verification DTOs (§15)
 * for EduRepo Agent 7.0 – Phase 05: Intelligent Knowledge Gap Detection.
 */
public final class KnowledgeModels {

    private KnowledgeModels() {}

    /** 10 classified Knowledge Gap types (§5). */
    public enum KnowledgeGapType {
        MISSING_KNOWLEDGE,
        INSUFFICIENT_KNOWLEDGE,
        OUTDATED_KNOWLEDGE,
        LOW_QUALITY_KNOWLEDGE,
        RETRIEVAL_GAP,
        LANGUAGE_GAP,
        SKILL_LEVEL_GAP,
        PRACTICAL_EXAMPLE_GAP,
        KNOWLEDGE_CONFLICT,
        LEARNING_PATH_GAP
    }

    /** 11-state Knowledge Gap Lifecycle (§14). */
    public enum GapLifecycleStatus {
        DETECTED,
        ANALYZING,
        CONFIRMED,
        RECOMMENDED,
        WAITING_FOR_DOCUMENTS,
        IN_PROGRESS,
        VERIFYING,
        PARTIALLY_RESOLVED,
        RESOLVED,
        REOPENED,
        DISMISSED
    }

    /** Priority tier (§10). */
    public enum PriorityTier {
        CRITICAL,    // 90–100
        HIGH,        // 75–89
        MEDIUM,      // 50–74
        LOW,         // 25–49
        MONITORING   // < 25
    }

    /** Coverage level (§13). Never fabricates scores when insufficient evidence exists. */
    public enum CoverageLevel {
        WELL_COVERED,          // 90–100
        GOOD_COVERAGE,         // 75–89
        PARTIAL_COVERAGE,      // 50–74
        LOW_COVERAGE,          // 25–49
        KNOWLEDGE_GAP,         // < 25
        INSUFFICIENT_EVIDENCE  // not enough real data yet
    }

    public enum SkillLevel {
        BEGINNER,
        INTERMEDIATE,
        ADVANCED,
        GENERAL
    }

    public enum RecommendationAction {
        ADD_TEXTBOOK,
        ADD_PDF_DOCUMENT,
        ADD_PRACTICAL_GUIDE,
        ADD_EXERCISES,
        ADD_SAMPLE_CODE,
        ADD_UPDATED_EDITION,
        ADD_BEGINNER_MATERIAL,
        ADD_ADVANCED_MATERIAL,
        ADD_BILINGUAL_MATERIAL,
        IMPROVE_METADATA,
        CHECK_OR_IMPROVE_INDEXING
    }

    public enum RelationType {
        PARENT_OF,
        PREREQUISITE_OF,
        FOUNDATION_OF,
        ADVANCED_OF,
        RELATED_TO
    }

    /** Input signal from user Q&amp;A, RAG, Corrective RAG, Reflection Agent, search history, or negative feedback (§4, §6). */
    public record KnowledgeSignal(
            String signalId,
            String source, // USER_QA, SEARCH_HISTORY, RAG_EMPTY, LOW_RELEVANCE, CORRECTIVE_RAG, REFLECTION, NEGATIVE_FEEDBACK
            long userId,
            String queryText,
            String requestedLanguage,
            SkillLevel requestedSkillLevel,
            boolean practicalExampleRequested,
            String requestedVersionHint, // e.g. "Spring Boot 4", "Java 25" — required to verify OUTDATED_KNOWLEDGE
            String existingDocVersionHint,
            int matchedPublishedDocsCount,
            int matchedUnindexedOrMissingEmbDocsCount,
            double retrievalEvidenceQuality, // 0..1
            boolean hasConflictInSources,
            boolean hasPracticalExamplesInDocs,
            boolean hasMatchingLanguageInDocs,
            boolean hasMatchingSkillLevelInDocs,
            boolean reflectionFlaggedInsufficient,
            boolean mysqlHealthy,
            boolean chatApiHealthy,
            boolean ragTechnicalError,
            boolean embeddingTechnicalError,
            boolean unauthorizedAccessAttempt,
            String timestampUtc
    ) {}

    /** Topic Cluster (§8). Never stores raw private user prompts verbatim. */
    public record TopicCluster(
            String topicId,
            String topicKey,
            String topicName,
            String domainName,
            String parentTopicId,
            List<String> relatedKeywords,
            int questionCount,
            int uniqueUserCount,
            int existingDocumentCount,
            double coverageScore,
            CoverageLevel coverageLevel,
            double demandScore,
            double gapScore,
            String contentHash,
            float[] topicEmbedding,
            String lastDetectedAtUtc
    ) {}

    /** Full Knowledge Gap entity (§4, §5, §14, §21). */
    public record KnowledgeGapRecord(
            String gapId,
            String topicId,
            String topicName,
            String domainName,
            KnowledgeGapType gapType,
            GapLifecycleStatus status,
            String severity,
            PriorityTier priorityTier,
            double priorityScore,
            double demandScore,
            double coverageScore,
            double confidenceScore,
            int questionCount,
            int uniqueUserCount,
            int relatedDocumentCount,
            List<String> relatedKeywords,
            String evidenceReference,
            String rootCauseSummary,
            boolean routedToMaintenance,
            String createdAtUtc,
            String updatedAtUtc,
            String lastDetectedAtUtc,
            String resolvedAtUtc
    ) {}

    /** Actionable recommendation (§11). Never fabricates book titles, authors, DOIs, or URLs. */
    public record KnowledgeRecommendation(
            String recommendationId,
            String gapId,
            String topicId,
            String topicName,
            String domainName,
            RecommendationAction actionType,
            SkillLevel targetSkillLevel,
            String targetLanguage,
            PriorityTier priorityTier,
            String rationale,
            String currentDocumentsSummary,
            String missingContentOutline,
            String expectedImpact,
            String verificationPlan,
            String status, // RECOMMENDED, IN_PROGRESS, COMPLETED, DISMISSED
            String createdAtUtc
    ) {}

    /** Knowledge Map relationship edge (§12). LLM-proposed edges start as UNVERIFIED. */
    public record KnowledgeEdge(
            String relationshipId,
            String fromTopicId,
            String toTopicId,
            RelationType relationType,
            String verificationStatus, // VERIFIED, UNVERIFIED
            String sourceOrigin // RULE_BASED, CATALOG_DATA, LLM_PROPOSED
    ) {}

    /** Demand summary for a topic (§9). */
    public record TopicDemandStats(
            String topicId,
            String topicName,
            String domainName,
            int totalQueries,
            int unansweredQueries,
            int uniqueUsers,
            int spamFilteredQueries,
            double viewDownloadWeight,
            double growthRatePercent,
            double normalizedDemandScore, // 0..100
            boolean fastGrowing
    ) {}

    /** Result of verifying whether a newly published document actually resolves a Knowledge Gap (§15). */
    public record KnowledgeVerificationResult(
            String verificationId,
            String gapId,
            String topicId,
            Long documentId,
            boolean documentPublished,
            boolean documentIndexed,
            boolean chunksAndEmbeddingsValid,
            double coverageBefore,
            double coverageAfter,
            int queriesTested,
            int queriesPassed,
            boolean reflectionApproved,
            GapLifecycleStatus newStatus,
            String verdict,
            String note,
            String verifiedAtUtc
    ) {}

    /** Result of processing one incoming KnowledgeSignal (§4, §6). */
    public record GapDetectionOutcome(
            boolean gapRecorded,
            boolean excludedAsInvalidOrTechnical,
            String exclusionReason,
            boolean routedToMaintenanceAgent,
            KnowledgeGapRecord gap,
            KnowledgeRecommendation recommendation
    ) {}
}
