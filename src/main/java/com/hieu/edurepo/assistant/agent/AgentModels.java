package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.enums.RoleName;

import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Core immutable contracts, Execution Modes, Tool Metadata, State Machine,
 * and Execution Trace DTOs for EduRepo AI Agent &amp; Intelligent Tool Calling 6.0.
 */
public final class AgentModels {

    private AgentModels() {}

    public enum ExecutionMode {
        MODE_0_DIRECT,
        MODE_1_LOCAL_TOOL,
        MODE_2_STANDARD_RAG,
        MODE_3_SINGLE_TOOL,
        MODE_4_MULTI_TOOL,
        MODE_5_BOUNDED_AGENTIC,
        MODE_6_CLARIFICATION
    }

    public enum ToolRiskLevel {
        LOW_RISK,
        MEDIUM_RISK,
        HIGH_RISK,
        FORBIDDEN
    }

    public enum CachePolicy {
        NONE,
        SHARED_PUBLIC_TTL,
        USER_SCOPED_TTL,
        SHORT_STATS_TTL
    }

    public enum ToolStatus {
        SUCCESS,
        PARTIAL,
        ERROR,
        DENIED,
        CONFIRMATION_REQUIRED,
        TIMEOUT,
        CANCELLED
    }

    /**
     * Explicit Agent Task State Machine with enforced transition table.
     */
    public enum AgentState {
        CREATED,
        PLANNING,
        WAITING_FOR_CONFIRMATION,
        READY,
        RUNNING,
        VALIDATING,
        COMPLETED,
        PARTIALLY_COMPLETED,
        FAILED,
        CANCELLED,
        TIMED_OUT,
        BLOCKED;

        private static final Map<AgentState, Set<AgentState>> ALLOWED_TRANSITIONS = Map.ofEntries(
                Map.entry(CREATED, EnumSet.of(PLANNING, READY, BLOCKED, CANCELLED, FAILED)),
                Map.entry(PLANNING, EnumSet.of(READY, WAITING_FOR_CONFIRMATION, BLOCKED, CANCELLED, FAILED, TIMED_OUT)),
                Map.entry(WAITING_FOR_CONFIRMATION, EnumSet.of(READY, RUNNING, CANCELLED, TIMED_OUT, BLOCKED)),
                Map.entry(READY, EnumSet.of(RUNNING, WAITING_FOR_CONFIRMATION, BLOCKED, CANCELLED, FAILED)),
                Map.entry(RUNNING, EnumSet.of(VALIDATING, WAITING_FOR_CONFIRMATION, PARTIALLY_COMPLETED, FAILED, CANCELLED, TIMED_OUT, BLOCKED)),
                Map.entry(VALIDATING, EnumSet.of(COMPLETED, PARTIALLY_COMPLETED, FAILED, CANCELLED)),
                Map.entry(COMPLETED, EnumSet.noneOf(AgentState.class)),
                Map.entry(PARTIALLY_COMPLETED, EnumSet.noneOf(AgentState.class)),
                Map.entry(FAILED, EnumSet.noneOf(AgentState.class)),
                Map.entry(CANCELLED, EnumSet.noneOf(AgentState.class)),
                Map.entry(TIMED_OUT, EnumSet.noneOf(AgentState.class)),
                Map.entry(BLOCKED, EnumSet.noneOf(AgentState.class))
        );

        public boolean canTransitionTo(AgentState next) {
            return next != null && ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).contains(next);
        }

        public boolean isTerminal() {
            return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of()).isEmpty();
        }
    }

    public record ToolMetadata(
            String toolId,
            String name,
            String friendlyLabelVi,
            String description,
            String category,
            Map<String, Object> inputSchema,
            Map<String, Object> outputSchema,
            Set<String> requiredPermissions,
            Set<RoleName> supportedRoles,
            ToolRiskLevel riskLevel,
            boolean readOnly,
            boolean requiresConfirmation,
            long timeoutMs,
            int maxRetries,
            CachePolicy cachePolicy,
            boolean idempotent,
            String resourceCost,
            boolean enabled,
            String version
    ) {}

    public record ToolExecutionContext(
            String taskId,
            String requestId,
            String sessionId,
            long actorId,
            Set<RoleName> actorRoles,
            boolean admin,
            Long scopedDocumentId,
            String idempotencyKey,
            BooleanSupplier cancelled,
            long deadlineNanos,
            Map<String, ToolResult> priorStepResults
    ) {
        public boolean isCancelled() {
            return (cancelled != null && cancelled.getAsBoolean()) || Thread.currentThread().isInterrupted();
        }

        public long remainingMillis() {
            return Math.max(0L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
        }
    }

    public record ToolResult(
            String executionId,
            String toolId,
            ToolStatus status,
            Map<String, Object> data,
            String source,
            List<String> warnings,
            String errorCode,
            long executionTimeMs,
            String resultVersion,
            String provenance,
            boolean cacheHit
    ) {
        public boolean isSuccess() {
            return status == ToolStatus.SUCCESS || status == ToolStatus.PARTIAL;
        }

        public static ToolResult success(String toolId, Map<String, Object> data, String source,
                                         String provenance, long ms, boolean cacheHit) {
            return new ToolResult(UUID.randomUUID().toString(), toolId, ToolStatus.SUCCESS,
                    data == null ? Map.of() : data, source, List.of(), null, ms, "1.0", provenance, cacheHit);
        }

        public static ToolResult error(String toolId, ToolStatus status, String errorCode, String message, long ms) {
            return new ToolResult(UUID.randomUUID().toString(), toolId, status,
                    Map.of("message", message == null ? "" : message), "AGENT",
                    List.of(errorCode == null ? "ERROR" : errorCode), errorCode, ms, "1.0", "backend", false);
        }
    }

    public record TaskStep(
            String stepId,
            String toolId,
            Map<String, Object> input,
            List<String> dependencies,
            long timeoutMs,
            boolean optional
    ) {}

    public record TaskPlan(
            String taskId,
            ExecutionMode mode,
            List<TaskStep> steps,
            int maxToolCalls,
            int maxModelCalls,
            String intentLabel,
            String rationale
    ) {}

    /** Safe user-facing step trace (no raw SQL, stack traces, secrets, or internal LLM CoT). */
    public record AgentTraceStep(
            String stepId,
            String toolId,
            String labelVi,
            String status,
            long durationMs,
            int resultCount,
            String source,
            String errorSummary
    ) {}

    public record AgentOutcome(
            boolean handled,
            String taskId,
            ExecutionMode mode,
            AgentState finalState,
            String answerMarkdown,
            String code,
            String intent,
            String source,
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents,
            List<AgentTraceStep> trace,
            int toolCallsExecuted,
            int modelCallsExecuted,
            long totalDurationMs,
            Map<String, Object> confirmationRequest,
            List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> structuredBlocks
    ) {
        public AgentOutcome(
                boolean handled,
                String taskId,
                ExecutionMode mode,
                AgentState finalState,
                String answerMarkdown,
                String code,
                String intent,
                String source,
                List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents,
                List<AgentTraceStep> trace,
                int toolCallsExecuted,
                int modelCallsExecuted,
                long totalDurationMs,
                Map<String, Object> confirmationRequest
        ) {
            this(handled, taskId, mode, finalState, answerMarkdown, code, intent, source,
                    documents, trace, toolCallsExecuted, modelCallsExecuted, totalDurationMs,
                    confirmationRequest, List.of());
        }

        public static AgentOutcome notHandled(ExecutionMode mode) {
            return new AgentOutcome(false, null, mode, AgentState.READY, null, null, null, null,
                    List.of(), List.of(), 0, 0, 0L, null, List.of());
        }
    }
}
