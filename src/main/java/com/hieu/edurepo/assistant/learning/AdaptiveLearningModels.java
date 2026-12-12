package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.enums.RoleName;

import java.util.*;

/**
 * Unified immutable models and enums for EduRepo Agent 8.0 – Phase 08:
 * Adaptive Learning &amp; Continuous Improvement (Modules 01–12).
 */
public final class AdaptiveLearningModels {

    private AdaptiveLearningModels() {}

    // --- Module 01: Experience Memory ---

    public enum ExperienceScope {
        USER_PRIVATE,
        SHARED_VERIFIED,
        ADMIN_OPERATIONAL
    }

    public enum ExperienceTier {
        SHORT_TERM,
        LONG_TERM
    }

    public record ExperienceRecord(
            String experienceId,
            String taskType,
            String intent,
            ExperienceScope scope,
            ExperienceTier tier,
            Long ownerId,
            String sanitizedContext,
            String strategyUsed,
            List<String> toolsSelected,
            String executionOutcome,
            boolean succeeded,
            double confidenceScore,
            double decayWeight,
            long durationMs,
            String userFeedback,
            String agentVersion,
            String modelVersion,
            String contentHash,
            float[] embeddingVector,
            int usageCount,
            String createdAtUtc,
            String lastUsedAtUtc,
            String expiresAtUtc
    ) {}

    public record ExperienceWriteRequest(
            String taskType,
            String intent,
            ExperienceScope scope,
            ExperienceTier tier,
            Long ownerId,
            Set<RoleName> actorRoles,
            String rawContext,
            String strategyUsed,
            List<String> toolsSelected,
            String executionOutcome,
            boolean succeeded,
            double confidenceScore,
            long durationMs,
            String userFeedback,
            String modelVersion
    ) {}

    public record ExperienceQuery(
            String queryText,
            String intent,
            long actorId,
            Set<RoleName> actorRoles,
            boolean includeShortTerm,
            int maxResults
    ) {}

    public record ExperienceMatch(
            ExperienceRecord record,
            double similarityScore,
            double effectiveRankScore
    ) {}

    // --- Module 02: Failure Memory & Root Cause Learning ---

    /** All 11 mandatory failure classifications (§4). */
    public enum FailureCategory {
        RAG_RETRIEVAL_FAILURE,
        EMBEDDING_FAILURE,
        TOOL_EXECUTION_FAILURE,
        INTENT_CLASSIFICATION_FAILURE,
        CONTEXT_UNDERSTANDING_FAILURE,
        DATABASE_FAILURE,
        MODEL_INFERENCE_FAILURE,
        HALLUCINATION_DETECTION,
        PERMISSION_VIOLATION,
        RESOURCE_EXHAUSTION,
        RECOVERY_FAILURE
    }

    public record FailureMemoryRecord(
            String failureId,
            String incidentId,
            String errorFingerprint,
            FailureCategory category,
            String rootCauseSummaryVi,
            String verifiedFixPlaybookId,
            List<String> verifiedFixSteps,
            int recurrenceCount,
            int recoveryAttempts,
            int recoverySuccesses,
            boolean lastVerifiedOk,
            String firstSeenAtUtc,
            String lastSeenAtUtc
    ) {}

    public record FailureRecoveryGuidance(
            boolean matchedPastFailure,
            FailureCategory category,
            String errorFingerprint,
            FailureMemoryRecord pastRecord,
            String recommendedPlaybookId,
            boolean delegatedToSelfHealing,
            String selfHealingStatus,
            String summaryVi
    ) {}

    // --- Module 03: Adaptive RAG Intelligence ---

    public enum QueryComplexity {
        SIMPLE,
        MODERATE,
        COMPLEX_MULTI_HOP
    }

    public record RagStrategyProfile(
            String strategyVersionId,
            String strategyName,
            int topK,
            double retrievalThreshold,
            double rerankingThreshold,
            int contextWindowTokens,
            double semanticWeight,
            double keywordWeight,
            String queryDecompositionMode,
            int maxExtraRetrievalRounds,
            String status, // BASELINE, ACTIVE, CANDIDATE, ROLLED_BACK, ARCHIVED
            String parentVersionId,
            String createdBy,
            String createdAtUtc
    ) {}

    public record RagStrategyRequest(
            String question,
            QueryComplexity complexity,
            String documentType,
            String languageCode,
            double previousEvidenceScore,
            boolean evidenceSufficient
    ) {}

    public record RagStrategySelection(
            RagStrategyProfile activeProfile,
            int effectiveTopK,
            double effectiveSemanticWeight,
            double effectiveKeywordWeight,
            double effectiveRetrievalThreshold,
            double effectiveRerankingThreshold,
            int effectiveContextWindowTokens,
            boolean enableQueryDecomposition,
            int allowedExtraRetrievals,
            boolean resourceConstrained,
            String rationaleVi
    ) {}

    public record RagRetrievalOutcome(
            String strategyVersionId,
            QueryComplexity complexity,
            String languageCode,
            double evidenceScore,
            boolean citationValid,
            boolean grounded,
            long latencyMs,
            int chunksReturned,
            String recordedAtUtc
    ) {}

    // --- Module 04: Feedback Learning Engine ---

    public enum FeedbackSignalType {
        THUMBS_UP,
        THUMBS_DOWN,
        USER_CORRECTION_REQUEST,
        USER_REASK,
        CITATION_FEEDBACK,
        WRONG_INFO_REPORT,
        ADMIN_DIRECT_REVIEW
    }

    public enum FeedbackReliability {
        EXPLICIT_ADMIN_VERIFIED,
        EXPLICIT_USER,
        IMPLICIT_BEHAVIORAL
    }

    public record FeedbackSubmission(
            String messageId,
            long userId,
            Set<RoleName> userRoles,
            FeedbackSignalType signalType,
            String comment,
            String questionText,
            String answerText,
            String intent,
            boolean hasVerifiedCitations,
            double evidenceScore,
            String sourceDocumentStatus
    ) {}

    public record FeedbackRecord(
            String feedbackId,
            String messageId,
            long userId,
            FeedbackSignalType signalType,
            FeedbackReliability reliability,
            boolean positive,
            String sanitizedComment,
            double qualityScore,
            String validationStatus, // ACCEPTED, REJECTED_SPAM, REJECTED_INJECTION, REJECTED_POISONING, HELD_LOW_CONFIDENCE
            String rejectionReason,
            String experienceId,
            String datasetCandidateId,
            String createdAtUtc
    ) {}

    // --- Module 05: Intelligent Tool Selection ---

    public record ToolMetricSnapshot(
            String toolId,
            long totalCalls,
            long successCalls,
            long failureCalls,
            double successRate,
            double failureRate,
            double avgDurationMs,
            double avgResourceCost,
            int loopDetections,
            String lastErrorCode,
            String updatedAtUtc
    ) {}

    public record ToolSelectionRecommendation(
            boolean allowed,
            boolean avoidToolCall,
            boolean loopDetected,
            String primaryToolId,
            String fallbackToolId,
            int maxRetriesAllowed,
            double suitabilityScore,
            String reasonVi
    ) {}

    // --- Module 06: Adaptive Knowledge Gap Detection (9 §8 situations) ---

    public enum KnowledgeGapSituation {
        NO_RELEVANT_DOCUMENT,
        UNINDEXED_DOCUMENT,
        INDEXING_FAILED_DOCUMENT,
        RETRIEVAL_MISS,
        INSUFFICIENT_EVIDENCE,
        CONFLICTING_DOCUMENTS,
        OUT_OF_SCOPE,
        MODEL_CAPABILITY_LIMIT,
        ACCESS_DENIED
    }

    public record AdaptiveGapAssessment(
            String assessmentId,
            String topic,
            String category,
            KnowledgeGapSituation situation,
            Long documentId,
            boolean routedToReindex,
            boolean fabricatedKnowledgeAllowed, // ALWAYS false!
            String userSafeResponseVi,
            String adminRecommendationVi,
            String detectedAtUtc
    ) {}

    // --- Module 07: Automated Dataset Generation (10 §9 categories) ---

    public enum DatasetCategory {
        INTENT_CLASSIFICATION,
        TOOL_SELECTION,
        MULTI_STEP_REASONING,
        GROUNDED_ANSWERING,
        ERROR_RECOVERY,
        SECURITY_REFUSAL,
        CONVERSATION_UNDERSTANDING,
        RAG_RETRIEVAL_STRATEGY,
        KNOWLEDGE_GAP_DETECTION,
        ADAPTIVE_PLANNING
    }

    public record DatasetCandidateInput(
            DatasetCategory category,
            String sourceType, // PUBLISHED_DOC, VERIFIED_ANSWER, VERIFIED_EXPERIENCE, VERIFIED_RECOVERY, MODERATED_FEEDBACK, VALID_TOOL_RECORD, VERIFIED_TEST
            String sourceReference,
            String sourceDocumentStatus, // Must be PUBLISHED when from a document!
            String promptText,
            String responseText,
            boolean citationsVerified,
            boolean jsonExpected,
            boolean containsPrivateData
    ) {}

    public record DatasetCandidateRecord(
            String candidateId,
            DatasetCategory category,
            String sourceType,
            String sourceReference,
            String promptText,
            String responseText,
            String contentHash,
            double qualityScore,
            String splitBucket, // UNASSIGNED, TRAIN, VALIDATION, TEST
            String status,      // PENDING_APPROVAL, APPROVED, REJECTED
            String rejectionReason,
            String datasetVersionId,
            String reviewedBy,
            String createdAtUtc,
            String reviewedAtUtc
    ) {}

    public record DatasetVersionRecord(
            String datasetVersionId,
            int totalCandidates,
            int approvedSamples,
            int rejectedSamples,
            int trainCount,
            int valCount,
            int testCount,
            double avgQualityScore,
            String checksumSha256,
            String status, // STAGED, APPROVED, ARCHIVED
            String createdBy,
            String createdAtUtc
    ) {}

    // --- Module 09 & 10: Continuous Evaluation & Model Registry ---

    public enum ModelDeploymentStatus {
        CANDIDATE,
        TRAINING,
        EVALUATING,
        VALIDATED,
        APPROVED,
        CANARY,
        PRODUCTION,
        REJECTED,
        ARCHIVED
    }

    /** All 16 mandatory evaluation metrics (§11). */
    public record EvaluationMetricsSnapshot(
            double answerCorrectness,
            double groundedness,
            double citationAccuracy,
            double retrievalRelevance,
            double retrievalRecall,
            double intentAccuracy,
            double toolSelectionAccuracy,
            double toolExecutionSuccessRate,
            double hallucinationRate,
            double recoverySuccessRate,
            double recurringFailureRate,
            double avgResponseLatencyMs,
            double p95ResponseLatencyMs,
            double memoryUsageMb,
            double vramUsageMb,
            double securityRefusalAccuracy
    ) {}

    public record EvaluationRunRecord(
            String evaluationId,
            String candidateLabel,
            String baselineLabel,
            String modelVersionId,
            String strategyVersionId,
            EvaluationMetricsSnapshot candidateMetrics,
            EvaluationMetricsSnapshot baselineMetrics,
            boolean passedGate,
            List<String> failedChecks,
            String verdictSummaryVi,
            String evaluatedAtUtc
    ) {}

    public record ModelVersionRecord(
            String modelVersionId,
            String modelName,
            String baseModel,
            String adapterVersion,
            String datasetVersionId,
            String strategyVersionId,
            Map<String, Object> trainingParameters,
            EvaluationMetricsSnapshot evaluationMetrics,
            String artifactChecksum,
            ModelDeploymentStatus deploymentStatus,
            int vramRequiredMb,
            int ramRequiredMb,
            String rollbackTargetId,
            String createdBy,
            String createdAtUtc,
            String updatedAtUtc
    ) {}

    // --- Module 12: Adaptive Night Job ---

    public record LearningJobRecord(
            String jobId,
            String jobType,
            String idempotencyKey,
            String status, // RUNNING, CHECKPOINTED, COMPLETED, PARTIAL_SUCCESS, CANCELLED, FAILED
            String checkpointStep,
            int retryCount,
            int maxRetries,
            String actor,
            Map<String, Object> summary,
            String startedAtUtc,
            String completedAtUtc
    ) {}
}
