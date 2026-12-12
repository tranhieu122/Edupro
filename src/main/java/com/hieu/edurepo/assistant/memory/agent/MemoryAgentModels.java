package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;

import java.util.*;

/**
 * Core contracts, 7-state lifecycle, 6-tier visibility isolation, and 6-factor ranking models
 * for EduRepo Agent 7.0 – Phase 03: Intelligent Memory Agent.
 */
public final class MemoryAgentModels {

    private MemoryAgentModels() {}

    public enum MemoryType {
        WORKING,
        SHORT_TERM,
        LONG_TERM,
        EPISODIC,
        SEMANTIC,
        PROCEDURAL,
        SHARED_AGENT
    }

    /** 7 lifecycle states (§9). */
    public enum LifecycleStatus {
        ACTIVE,
        VERIFIED,
        STALE,
        CONFLICTED,
        QUARANTINED,
        ARCHIVED,
        EXPIRED
    }

    /** 6 strict visibility isolation scopes (§4.7). */
    public enum VisibilityScope {
        PERSONAL,
        SESSION,
        TASK,
        ADMIN_ONLY,
        PUBLIC_KNOWLEDGE,
        SHARED_OPERATIONAL
    }

    /** Configurable 6-factor Memory Ranking weights (§6). */
    public record RankingWeights(
            double semanticSimilarity,
            double keywordRelevance,
            double importance,
            double recency,
            double reliability,
            double usage
    ) {
        public static RankingWeights defaults() {
            return new RankingWeights(0.35, 0.20, 0.15, 0.10, 0.15, 0.05);
        }
    }

    /** Core persisted memory record with full §13 metadata. */
    public record MemoryRecord(
            String memoryId,
            MemoryType memoryType,
            Long ownerId,
            String sessionId,
            String agentId,
            VisibilityScope visibilityScope,
            String sourceReference,
            String contentHash,
            String topic,
            String content,
            double importanceScore,
            double reliabilityScore,
            int usageCount,
            int successCount,
            LifecycleStatus lifecycleStatus,
            String verificationStatus,
            String embeddingVersion,
            float[] embeddingVector,
            String modelVersion,
            String createdAtUtc,
            String updatedAtUtc,
            String lastAccessedAtUtc,
            String expirationAtUtc,
            long versionNumber
    ) {}

    /** Episodic experience event (§4.4). */
    public record EpisodicEvent(
            String eventId,
            String occurredAtUtc,
            String agentId,
            String taskType,
            String causeSummary,
            List<String> toolsUsed,
            String strategyApplied,
            String outcomeStatus,
            String verificationStatus,
            String modelVersion,
            Integer scoreBefore,
            Integer scoreAfter,
            boolean reusable
    ) {}

    /** Verified operational procedure (§4.6). */
    public record ProcedureRecord(
            String procedureId,
            String procedureKey,
            String title,
            String triggerCondition,
            List<String> steps,
            List<String> allowedTools,
            String stopCondition,
            String expectedOutcome,
            int version,
            String approvalStatus,
            String updatedAtUtc
    ) {}

    /** Memory conflict resolution audit record (§8). */
    public record ConflictRecord(
            String conflictId,
            String olderMemoryId,
            String newerMemoryId,
            String conflictType,
            String resolutionSummary,
            String resolvedBy,
            String resolvedAtUtc
    ) {}

    /** Working Memory state for an active task (§4.1, ready for future Persistent Task State). */
    public record WorkingMemoryState(
            String taskId,
            long ownerId,
            String agentId,
            String goal,
            String currentStep,
            List<String> toolsUsed,
            Map<String, Object> intermediateResults,
            List<String> unmetConditions,
            List<String> errors,
            String resumeHint,
            String updatedAtUtc
    ) {}

    /** Short-term conversation turn (§4.2). */
    public record ShortTermTurn(
            String role,
            String content,
            String detectedEntity,
            String timestampUtc
    ) {}

    /** Multi-tier retrieval request (§5). */
    public record MemoryQuery(
            String queryText,
            long actorId,
            Set<RoleName> actorRoles,
            AgentIdentity requestingAgent,
            String sessionId,
            String taskId,
            Set<MemoryType> preferredTypes,
            boolean dynamicStatsQuery,
            int maxResults
    ) {}

    /** Ranked retrieval hit with normalized score components. */
    public record RankedMemoryHit(
            MemoryRecord record,
            double totalScore,
            double semanticScore,
            double keywordScore,
            double importanceScore,
            double recencyScore,
            double reliabilityScore,
            double usageScore
    ) {}

    /** Multi-tier retrieval result bundle. */
    public record RetrievalBundle(
            List<String> tiersConsulted,
            WorkingMemoryState workingMemory,
            List<ShortTermTurn> shortTermTurns,
            String shortTermSummary,
            List<RankedMemoryHit> rankedMemories,
            List<EpisodicEvent> recalledExperiences,
            List<ProcedureRecord> matchedProcedures,
            boolean dynamicStatsBypassedCache,
            boolean degradedWithoutEmbedding,
            long durationMs
    ) {}

    /** Memory consolidation & nightly maintenance summary (§7, §12). */
    public record MaintenanceSummary(
            String runId,
            String completedAtUtc,
            int totalRecordsScanned,
            int duplicatesMerged,
            int expiredMarked,
            int staleMarked,
            int conflictsDetected,
            int conflictsResolved,
            int missingEmbeddingsDetected,
            int experiencesConsolidated,
            List<String> notes
    ) {}
}
