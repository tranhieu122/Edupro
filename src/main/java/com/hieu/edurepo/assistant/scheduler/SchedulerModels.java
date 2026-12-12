package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;

import java.util.*;

/**
 * Standardized Agent Task contract (§4), 5 Priority Tiers (§5), 6 Resource Classes (§8),
 * 18-State Lifecycle State Machine (§12), 9 Error Categories (§14), 5 Timeout Types (§15),
 * 8 Scheduling Policies (§21), and Circuit Breaker models (§18).
 */
public final class SchedulerModels {

    private SchedulerModels() {}

    /** 5 backend-governed priority tiers (§5). */
    public enum TaskPriority {
        P0_CRITICAL(0),
        P1_HIGH(1),
        P2_NORMAL(2),
        P3_LOW(3),
        P4_BACKGROUND(4);

        private final int rank;
        TaskPriority(int rank) { this.rank = rank; }
        public int rank() { return rank; }
    }

    /** 6 task resource classes (§8). */
    public enum TaskResourceClass {
        CPU_LIGHT,
        CPU_HEAVY,
        GPU_INFERENCE,
        EMBEDDING_WORKLOAD,
        GPU_TRAINING,
        DISK_HEAVY
    }

    /** 8 scheduling policies (§21). */
    public enum SchedulingPolicyType {
        IMMEDIATE,
        SCHEDULED,
        RESOURCE_AWARE,
        IDLE_ONLY,
        NIGHT_ONLY,
        DEPENDENCY_BASED,
        APPROVAL_REQUIRED,
        PERIODIC
    }

    /** 18 standardized lifecycle states (§12). */
    public enum TaskLifecycleStatus {
        CREATED,
        QUEUED,
        WAITING_FOR_RESOURCES,
        WAITING_FOR_DEPENDENCIES,
        WAITING_FOR_APPROVAL,
        SCHEDULED,
        RUNNING,
        PAUSING,
        PAUSED,
        VERIFYING,
        COMPLETED,
        FAILED,
        RETRYING,
        TIMED_OUT,
        CANCELLING,
        CANCELLED,
        SKIPPED,
        INTERRUPTED;

        public boolean isTerminal() {
            return this == COMPLETED || this == FAILED || this == TIMED_OUT
                    || this == CANCELLED || this == SKIPPED || this == INTERRUPTED;
        }
    }

    /** 9 error categories for Retry governance (§14). */
    public enum TaskErrorCategory {
        TRANSIENT_ERROR,
        PERMANENT_ERROR,
        RESOURCE_UNAVAILABLE,
        CONNECTION_TIMEOUT,
        RATE_LIMITED,
        SECURITY_DENIED,
        INVALID_INPUT,
        DATA_INTEGRITY_ERROR,
        UNKNOWN_ERROR
    }

    /** 5 distinct timeout categories (§15). */
    public enum TimeoutType {
        QUEUE_TIMEOUT,
        RESOURCE_WAIT_TIMEOUT,
        EXECUTION_TIMEOUT,
        DEPENDENCY_TIMEOUT,
        APPROVAL_TIMEOUT
    }

    public enum CancellationState {
        NONE,
        REQUESTED,
        CANCELLED
    }

    public enum CircuitBreakerState {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    public enum DependencyTarget {
        MYSQL,
        OLLAMA,
        EMBEDDING_SERVICE,
        OCR_SERVICE,
        DOCUMENT_EXTRACTION,
        LOCAL_RAG,
        INTERNAL_TOOL
    }

    /** Strict State Machine transition validator (§12). Rejects invalid state jumps. */
    public static boolean isValidTransition(TaskLifecycleStatus from, TaskLifecycleStatus to) {
        if (from == null) return to == TaskLifecycleStatus.CREATED;
        if (from == to) return true;
        return switch (from) {
            case CREATED -> EnumSet.of(TaskLifecycleStatus.QUEUED, TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES,
                    TaskLifecycleStatus.WAITING_FOR_APPROVAL, TaskLifecycleStatus.WAITING_FOR_RESOURCES,
                    TaskLifecycleStatus.SCHEDULED, TaskLifecycleStatus.FAILED, TaskLifecycleStatus.CANCELLED,
                    TaskLifecycleStatus.SKIPPED).contains(to);
            case QUEUED, SCHEDULED -> EnumSet.of(TaskLifecycleStatus.WAITING_FOR_RESOURCES,
                    TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES, TaskLifecycleStatus.WAITING_FOR_APPROVAL,
                    TaskLifecycleStatus.RUNNING, TaskLifecycleStatus.PAUSED, TaskLifecycleStatus.CANCELLING,
                    TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.TIMED_OUT, TaskLifecycleStatus.SKIPPED,
                    TaskLifecycleStatus.FAILED).contains(to);
            case WAITING_FOR_RESOURCES, WAITING_FOR_DEPENDENCIES, WAITING_FOR_APPROVAL -> EnumSet.of(
                    TaskLifecycleStatus.QUEUED, TaskLifecycleStatus.SCHEDULED, TaskLifecycleStatus.RUNNING,
                    TaskLifecycleStatus.PAUSED, TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.TIMED_OUT,
                    TaskLifecycleStatus.SKIPPED, TaskLifecycleStatus.FAILED).contains(to);
            case RUNNING -> EnumSet.of(TaskLifecycleStatus.PAUSING, TaskLifecycleStatus.PAUSED,
                    TaskLifecycleStatus.VERIFYING, TaskLifecycleStatus.COMPLETED, TaskLifecycleStatus.FAILED,
                    TaskLifecycleStatus.RETRYING, TaskLifecycleStatus.TIMED_OUT, TaskLifecycleStatus.CANCELLING,
                    TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.INTERRUPTED).contains(to);
            case PAUSING -> EnumSet.of(TaskLifecycleStatus.PAUSED, TaskLifecycleStatus.COMPLETED,
                    TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.FAILED).contains(to);
            case PAUSED -> EnumSet.of(TaskLifecycleStatus.QUEUED, TaskLifecycleStatus.RUNNING,
                    TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.SKIPPED).contains(to);
            case VERIFYING -> EnumSet.of(TaskLifecycleStatus.COMPLETED, TaskLifecycleStatus.FAILED,
                    TaskLifecycleStatus.RETRYING).contains(to);
            case RETRYING -> EnumSet.of(TaskLifecycleStatus.QUEUED, TaskLifecycleStatus.WAITING_FOR_RESOURCES,
                    TaskLifecycleStatus.RUNNING, TaskLifecycleStatus.FAILED, TaskLifecycleStatus.CANCELLED).contains(to);
            case CANCELLING -> EnumSet.of(TaskLifecycleStatus.CANCELLED, TaskLifecycleStatus.COMPLETED,
                    TaskLifecycleStatus.FAILED).contains(to);
            case COMPLETED, FAILED, TIMED_OUT, CANCELLED, SKIPPED, INTERRUPTED -> false;
        };
    }

    /** Task state transition audit log entry (§12). */
    public record TaskStateTransition(
            String taskId,
            TaskLifecycleStatus fromStatus,
            TaskLifecycleStatus toStatus,
            String reason,
            String actor,
            String transitionedAtUtc
    ) {}

    /** Submission payload for registering a standardized Agent Task (§4). */
    public record AgentTaskSubmission(
            String taskName,
            String taskType,
            AgentIdentity agentType,
            String requestId,
            long ownerId,
            String executionPrincipal,
            Set<RoleName> principalRoles,
            TaskPriority requestedPriority,
            TaskResourceClass resourceClass,
            Set<SchedulingPolicyType> policies,
            DependencyTarget externalDependency,
            long estimatedDurationMs,
            String scheduledAtUtc,
            String deadlineUtc,
            long executionTimeoutMs,
            long queueTimeoutMs,
            int maxRetries,
            List<String> dependencyTaskIds,
            String idempotencyKey,
            boolean writeOperationWithUncertainSideEffect,
            boolean supportsCheckpoint,
            boolean adminApproved,
            Map<String, Object> safeMetadata
    ) {}

    /** Standardized Agent Task snapshot with all 26 required §4 fields. Progress is null when unmeasurable (§31). */
    public record AgentTaskRecord(
            String taskId,
            String taskName,
            String taskType,
            AgentIdentity agentType,
            String requestId,
            long ownerId,
            String executionPrincipal,
            Set<RoleName> principalRoles,
            TaskPriority priority,
            TaskPriority effectivePriority,
            TaskResourceClass resourceClass,
            Set<SchedulingPolicyType> policies,
            DependencyTarget externalDependency,
            long estimatedDurationMs,
            String createdAtUtc,
            String scheduledAtUtc,
            String startedAtUtc,
            String completedAtUtc,
            String deadlineUtc,
            long executionTimeoutMs,
            long queueTimeoutMs,
            int retryCount,
            int maxRetries,
            List<String> dependencies,
            Double progressPercent, // null = UNMEASURABLE (never fabricates fake progress!)
            TaskLifecycleStatus executionStatus,
            String idempotencyKey,
            CancellationState cancellationStatus,
            String resultReference,
            String errorCode,
            String errorMessage,
            String delayReason,
            boolean supportsCheckpoint,
            boolean writeOperationWithUncertainSideEffect,
            long waitDurationMs,
            long executionDurationMs
    ) {}

    /** Cooperative cancellation/pause context passed into executing task handlers (§16). */
    public interface TaskExecutionContext {
        String taskId();
        boolean isCancellationRequested();
        boolean isPauseRequested();
        void checkCancelOrPause() throws InterruptedException;
        void reportProgress(double percent);
        int recommendedBatchSize(int defaultBatch);
    }

    /** Missed periodic schedule record for Night Agent bounded catch-up (§22). */
    public record MissedScheduleRecord(
            String scheduleName,
            String expectedRunAtUtc,
            String detectedAtUtc,
            boolean catchUpScheduled,
            String note
    ) {}
}
