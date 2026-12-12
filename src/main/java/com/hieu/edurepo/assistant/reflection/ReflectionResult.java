package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.agent.AgentModels.ToolResult;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.enums.RoleName;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Immutable contracts, enums, scoring breakdown, and experience memory DTOs
 * for EduRepo Agent 7.0 – Phase 01: Intelligent Reflection Agent.
 *
 * <p>Note: Quality scores (0–100) are strictly internal engineering quality indicators
 * and must NEVER be interpreted as a probability of factual correctness.</p>
 */
public final class ReflectionResult {

    private ReflectionResult() {}

    public enum ConfiguredMode {
        AUTO, OFF, LIGHT, STANDARD, DEEP
    }

    public enum ReflectionMode {
        OFF, LIGHT, STANDARD, DEEP
    }

    public enum ReflectionVerdict {
        EXCELLENT,
        PASS,
        NEEDS_REVISION,
        FAILED,
        BLOCKED_SECURITY
    }

    public enum ReflectionFlowType {
        GREETING,
        GENERAL_QA,
        RAG_QA,
        PDF_QA,
        CATALOG_SEARCH,
        RECOMMENDATION,
        TOOL_CALLING,
        MYSQL_ANALYSIS,
        STATISTICS,
        NIGHT_AGENT_REPORT
    }

    /** The 10 mandatory self-evaluation criteria. */
    public enum CriterionId {
        C1_RELEVANCE_FOCUS,
        C2_EVIDENCE_SUPPORT,
        C3_NO_HALLUCINATION,
        C4_CITATION_EXISTS,
        C5_PAGE_AND_DOC_ID_VALID,
        C6_NUMERIC_TOOL_CONSISTENCY,
        C7_COMPLETENESS_NOT_TRUNCATED,
        C8_NO_UNNECESSARY_REPETITION,
        C9_TOOL_SCHEMA_VALID,
        C10_RBAC_AND_DATA_SAFETY
    }

    public enum RevisionStrategy {
        NONE,
        RECONCILE_NUMBERS,
        TRIGGER_CORRECTIVE_RAG,
        REPAIR_CITATIONS,
        REFOCUS_ANSWER,
        REPORT_INSUFFICIENT_EVIDENCE,
        TRIM_CONCISE,
        BLOCK_SECURITY_VIOLATION
    }

    public record CriterionCheck(
            CriterionId id,
            boolean passed,
            boolean critical,
            String errorCategory,
            String detail
    ) {}

    /**
     * 100-point internal quality breakdown (flow-adaptive weights summing to 100).
     */
    public record ScoreBreakdown(
            int accuracyAndGrounding,
            int relevance,
            int completeness,
            int citationQuality,
            int consistency,
            int structureReadability,
            int totalScore,
            Map<String, Integer> maxWeights
    ) {
        public static ScoreBreakdown zero(Map<String, Integer> weights) {
            return new ScoreBreakdown(0, 0, 0, 0, 0, 0, 0, weights == null ? Map.of() : Map.copyOf(weights));
        }
    }

    public record ExecutedToolCall(
            String toolId,
            Map<String, Object> arguments
    ) {}

    public record EvaluationSnapshot(
            ReflectionMode modeUsed,
            ReflectionVerdict verdict,
            ScoreBreakdown score,
            List<CriterionCheck> criteria,
            List<String> issues,
            boolean mandatorySecurityPassed,
            boolean criticalSecurityViolation,
            boolean criticalFakeCitation,
            boolean llmUsed,
            String llmFeedback
    ) {
        public boolean hasIssue(CriterionId id) {
            return criteria.stream().anyMatch(c -> c.id() == id && !c.passed());
        }
    }

    public record ReflectionInput(
            String question,
            String candidateAnswer,
            ReflectionFlowType flowType,
            List<AssistantData.Chunk> evidenceChunks,
            Set<Long> validDocumentIds,
            Map<Long, Set<Integer>> validPagesByDocId,
            Map<String, ToolResult> toolResults,
            List<ExecutedToolCall> executedToolCalls,
            Set<RoleName> actorRoles,
            boolean isAdmin,
            Long scopedDocumentId,
            String modelVersion,
            Supplier<List<AssistantData.Chunk>> correctiveRetrievalSupplier,
            Function<String, String> answerRegenerator
    ) {
        public static Builder builder(String question, String candidateAnswer, ReflectionFlowType flowType) {
            return new Builder(question, candidateAnswer, flowType);
        }

        public static final class Builder {
            private final String question;
            private final String candidateAnswer;
            private final ReflectionFlowType flowType;
            private List<AssistantData.Chunk> evidenceChunks = List.of();
            private Set<Long> validDocumentIds = Set.of();
            private Map<Long, Set<Integer>> validPagesByDocId = Map.of();
            private Map<String, ToolResult> toolResults = Map.of();
            private List<ExecutedToolCall> executedToolCalls = List.of();
            private Set<RoleName> actorRoles = Set.of(RoleName.USER);
            private boolean isAdmin = false;
            private Long scopedDocumentId = null;
            private String modelVersion = "edurepo-qwen35:2b";
            private Supplier<List<AssistantData.Chunk>> correctiveRetrievalSupplier = null;
            private Function<String, String> answerRegenerator = null;

            private Builder(String question, String candidateAnswer, ReflectionFlowType flowType) {
                this.question = question;
                this.candidateAnswer = candidateAnswer;
                this.flowType = flowType == null ? ReflectionFlowType.GENERAL_QA : flowType;
            }

            public Builder evidenceChunks(List<AssistantData.Chunk> chunks) {
                this.evidenceChunks = chunks == null ? List.of() : List.copyOf(chunks);
                return this;
            }

            public Builder validDocumentIds(Set<Long> ids) {
                this.validDocumentIds = ids == null ? Set.of() : Set.copyOf(ids);
                return this;
            }

            public Builder validPagesByDocId(Map<Long, Set<Integer>> pages) {
                this.validPagesByDocId = pages == null ? Map.of() : pages;
                return this;
            }

            public Builder toolResults(Map<String, ToolResult> results) {
                this.toolResults = results == null ? Map.of() : results;
                return this;
            }

            public Builder executedToolCalls(List<ExecutedToolCall> calls) {
                this.executedToolCalls = calls == null ? List.of() : List.copyOf(calls);
                return this;
            }

            public Builder actor(Set<RoleName> roles, boolean isAdmin) {
                this.actorRoles = roles == null ? Set.of() : Set.copyOf(roles);
                this.isAdmin = isAdmin;
                return this;
            }

            public Builder scopedDocumentId(Long docId) {
                this.scopedDocumentId = docId;
                return this;
            }

            public Builder modelVersion(String model) {
                if (model != null && !model.isBlank()) this.modelVersion = model.strip();
                return this;
            }

            public Builder correctiveRetrieval(Supplier<List<AssistantData.Chunk>> supplier) {
                this.correctiveRetrievalSupplier = supplier;
                return this;
            }

            public Builder answerRegenerator(Function<String, String> regenerator) {
                this.answerRegenerator = regenerator;
                return this;
            }

            public ReflectionInput build() {
                return new ReflectionInput(
                        question, candidateAnswer, flowType, evidenceChunks, validDocumentIds,
                        validPagesByDocId, toolResults, executedToolCalls, actorRoles, isAdmin,
                        scopedDocumentId, modelVersion, correctiveRetrievalSupplier, answerRegenerator
                );
            }
        }
    }

    public record ReflectionOutput(
            String finalAnswer,
            String originalAnswer,
            ReflectionFlowType flowType,
            ReflectionMode modeUsed,
            ReflectionVerdict verdict,
            ScoreBreakdown initialScore,
            ScoreBreakdown finalScore,
            List<CriterionCheck> criteria,
            List<String> detectedIssues,
            List<RevisionStrategy> strategiesApplied,
            int revisionCount,
            boolean revised,
            boolean securityBlocked,
            boolean timedOut,
            boolean fallbackSafeUsed,
            boolean llmUsed,
            long durationMs,
            String modelVersion
    ) {}

    /**
     * Sanitized Experience Memory entry — strictly excludes passwords, OTPs, secrets, and private chat content.
     */
    public record ExperienceEntry(
            String id,
            String timestampUtc,
            String flowType,
            String modeUsed,
            String errorType,
            String cause,
            String strategy,
            int scoreBefore,
            int scoreAfter,
            int revisionCount,
            long durationMs,
            String modelVersion,
            String finalVerdict,
            String sanitizedTopicCategory
    ) {}
}
