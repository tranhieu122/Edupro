package com.hieu.edurepo.assistant.maintenance;

import java.util.*;

/**
 * Core contracts, enums, 9-component health snapshots, 4-tier maintenance tasks,
 * intelligent log analysis, rollback records, and Morning Digest DTOs
 * for EduRepo Agent 7.0 – Phase 04: Intelligent Maintenance Agent.
 */
public final class MaintenanceModels {

    private MaintenanceModels() {}

    public enum HealthComponent {
        RAG_RETRIEVAL,
        DOCUMENT_HEALTH,
        CHUNK_HEALTH,
        EMBEDDING_HEALTH,
        DATABASE_HEALTH,
        MEMORY_HEALTH,
        CACHE_HEALTH,
        CHAT_API_HEALTH,
        RESOURCE_HEALTH
    }

    /** Overall health grade (§13). Never returns HEALTHY when monitoring has not been collected. */
    public enum HealthGrade {
        NOT_COLLECTED,
        EXCELLENT,
        HEALTHY,
        WARNING,
        DEGRADED,
        CRITICAL
    }

    public enum FindingSeverity {
        INFO,
        WARNING,
        ERROR,
        CRITICAL
    }

    /** 4-tier maintenance task governance (§14). */
    public enum MaintenanceTaskTier {
        READ_ONLY,
        SAFE_MAINTENANCE,
        REQUIRES_APPROVAL,
        FORBIDDEN
    }

    public enum MaintenanceTaskStatus {
        PLANNED,
        DRY_RUN_PREVIEW,
        PENDING_APPROVAL,
        RUNNING,
        COMPLETED,
        VERIFIED,
        PAUSED,
        CANCELLED,
        TIMED_OUT,
        BLOCKED_SECURITY,
        ROLLED_BACK,
        FAILED
    }

    /** Log fault categories (§16). */
    public enum LogErrorCategory {
        DATABASE_CONNECTION_ERROR,
        CHAT_API_CONNECTION_ERROR,
        OUT_OF_MEMORY,
        EMBEDDING_FAILURE,
        EXTRACTION_FAILURE,
        INDEXING_FAILURE,
        RETRIEVAL_FAILURE,
        CACHE_FAILURE,
        SECURITY_VIOLATION,
        TOOL_EXECUTION_FAILURE,
        GENERAL_INFO
    }

    /** Individual diagnostic finding produced by any of the 9 monitors. */
    public record MaintenanceFinding(
            String findingId,
            HealthComponent component,
            FindingSeverity severity,
            String category,
            String targetRef,
            String summary,
            String recommendation,
            boolean autoSafeFixAvailable,
            String detectedAtUtc
    ) {}

    /** Single monitor health evaluation with explicit measurement coverage (§13). */
    public record ComponentHealthResult(
            HealthComponent component,
            boolean measured,
            double scorePercent, // 0..100 when measured, -1 when NOT measured (never counted as 100%)
            double weight,
            double weightedContribution,
            boolean criticalCondition,
            String criticalReason,
            String statusLabel,
            Map<String, Object> metrics,
            List<MaintenanceFinding> findings,
            String checkedAtUtc
    ) {}

    /** Aggregated 100-point System Health Score snapshot (§13). */
    public record SystemHealthSnapshot(
            String snapshotId,
            boolean dataCollected,
            double overallScore,
            HealthGrade grade,
            double coveragePercent,
            boolean criticalOverride,
            String criticalOverrideReason,
            Map<HealthComponent, ComponentHealthResult> components,
            List<MaintenanceFinding> allFindings,
            String checkedAtUtc
    ) {}

    /** Single resource telemetry sample with nullable fields for UNAVAILABLE sensors (§12). */
    public record ResourceSample(
            Double cpuPercent,
            Double ramPercent,
            Double jvmHeapPercent,
            Double gpuPercent,
            Double vramPercent,
            Double diskUsagePercent,
            Double diskFreeGb,
            Double gpuTempC,
            int threadCount,
            int activeTasks,
            int queueSize,
            String sampledAtUtc
    ) {
        public Map<String, Object> toDisplayMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cpuPercent", cpuPercent == null ? "UNAVAILABLE" : cpuPercent);
            m.put("ramPercent", ramPercent == null ? "UNAVAILABLE" : ramPercent);
            m.put("jvmHeapPercent", jvmHeapPercent == null ? "UNAVAILABLE" : jvmHeapPercent);
            m.put("gpuPercent", gpuPercent == null ? "UNAVAILABLE" : gpuPercent);
            m.put("vramPercent", vramPercent == null ? "UNAVAILABLE" : vramPercent);
            m.put("diskUsagePercent", diskUsagePercent == null ? "UNAVAILABLE" : diskUsagePercent);
            m.put("diskFreeGb", diskFreeGb == null ? "UNAVAILABLE" : diskFreeGb);
            m.put("gpuTempC", gpuTempC == null ? "UNAVAILABLE" : gpuTempC);
            m.put("threadCount", threadCount);
            m.put("activeTasks", activeTasks);
            m.put("queueSize", queueSize);
            m.put("sampledAtUtc", sampledAtUtc);
            return m;
        }
    }

    /** Definition & execution request for a Maintenance Task (§14). */
    public record MaintenanceTaskRequest(
            String taskKey,
            String title,
            MaintenanceTaskTier tier,
            String targetRef,
            boolean dryRun,
            boolean adminApproved,
            String requestedBy,
            long timeoutMs,
            Map<String, Object> parameters
    ) {}

    /** Pre-change snapshot & execution outcome supporting rollback (§24). */
    public record MaintenanceTaskResult(
            String taskId,
            String taskKey,
            String title,
            MaintenanceTaskTier tier,
            MaintenanceTaskStatus status,
            boolean dryRun,
            boolean dataModified,
            boolean rollbackSupported,
            boolean rolledBack,
            Map<String, Object> beforeSnapshot,
            Map<String, Object> afterSnapshot,
            List<String> previewActions,
            String summary,
            String errorMessage,
            long durationMs,
            String executedAtUtc
    ) {}

    /** Grouped log anomaly summary (§16). */
    public record GroupedLogAnomaly(
            String signature,
            LogErrorCategory category,
            FindingSeverity severity,
            int occurrenceCount,
            String firstSeenUtc,
            String lastSeenUtc,
            String sampleMessageSanitized,
            String impactLevel
    ) {}

    /** Complete maintenance cycle report with Reflection verification & Morning Digest (§20, §22). */
    public record MaintenanceRunReport(
            String runId,
            String runMode,
            String trigger,
            String actor,
            boolean dryRun,
            String status,
            double scoreBefore,
            double scoreAfter,
            HealthGrade gradeAfter,
            double coveragePercent,
            SystemHealthSnapshot snapshotBefore,
            SystemHealthSnapshot snapshotAfter,
            List<MaintenanceTaskResult> executedTasks,
            List<MaintenanceTaskResult> pendingApprovalTasks,
            List<GroupedLogAnomaly> logAnomalies,
            boolean reflectionVerified,
            String reflectionSummary,
            Map<String, Object> morningDigest,
            long durationMs,
            String startedAtUtc,
            String completedAtUtc
    ) {}
}
