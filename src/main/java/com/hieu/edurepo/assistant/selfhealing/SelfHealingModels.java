package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskResourceClass;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.RiskLevel;
import com.hieu.edurepo.enums.RoleName;

import java.util.*;

/**
 * Domain models, enums, strict 18-state Incident Lifecycle state machine, and DTO contracts
 * for EduRepo Agent 7.0 – Phase 07: Intelligent Self-Healing Agent (§4–§30).
 */
public final class SelfHealingModels {

    private SelfHealingModels() {}

    /** 16 standardized incident groups (§5). */
    public enum IncidentType {
        RAG_FAILURE,
        INDEXING_FAILURE,
        EMBEDDING_FAILURE,
        EXTRACTION_FAILURE,
        OCR_FAILURE,
        CACHE_FAILURE,
        MEMORY_FAILURE,
        DATABASE_FAILURE,
        CHAT_API_FAILURE,
        TOOL_FAILURE,
        SCHEDULER_FAILURE,
        RESOURCE_EXHAUSTED,
        DATA_INTEGRITY_FAILURE,
        SECURITY_INCIDENT,
        PERFORMANCE_DEGRADATION,
        UNKNOWN_FAILURE
    }

    /** 4 severity levels (§5). LLMs may NEVER downgrade SECURITY_INCIDENT or DATA_INTEGRITY_FAILURE. */
    public enum IncidentSeverity {
        P0_CRITICAL(0),
        P1_HIGH(1),
        P2_MEDIUM(2),
        P3_LOW(3);

        private final int rank;
        IncidentSeverity(int rank) { this.rank = rank; }
        public int rank() { return rank; }
    }

    /** 6 recoverability classifications (§5). */
    public enum Recoverability {
        AUTO_RECOVERABLE,
        CONDITIONALLY_RECOVERABLE,
        APPROVAL_REQUIRED,
        MANUAL_INTERVENTION_REQUIRED,
        NON_RECOVERABLE,
        UNKNOWN
    }

    /** 4 graduated self-healing autonomy levels (§13). No unrestricted full-auto mode exists. */
    public enum HealingLevel {
        LEVEL_0_MONITOR_ONLY(0),
        LEVEL_1_SAFE_AUTO_RECOVERY(1),
        LEVEL_2_CONTROLLED_RECOVERY(2),
        LEVEL_3_APPROVAL_REQUIRED(3);

        private final int tier;
        HealingLevel(int tier) { this.tier = tier; }
        public int tier() { return tier; }

        /** Parses aliases like MONITOR_ONLY, SAFE_AUTO_RECOVERY, etc. */
        public static HealingLevel parseFlexible(String raw) {
            if (raw == null || raw.isBlank()) return LEVEL_0_MONITOR_ONLY;
            String n = raw.strip().toUpperCase(Locale.ROOT);
            return switch (n) {
                case "MONITOR_ONLY", "LEVEL_0", "LEVEL_0_MONITOR_ONLY" -> LEVEL_0_MONITOR_ONLY;
                case "SAFE_AUTO_RECOVERY", "LEVEL_1", "LEVEL_1_SAFE_AUTO_RECOVERY" -> LEVEL_1_SAFE_AUTO_RECOVERY;
                case "CONTROLLED_RECOVERY", "LEVEL_2", "LEVEL_2_CONTROLLED_RECOVERY" -> LEVEL_2_CONTROLLED_RECOVERY;
                case "APPROVAL_REQUIRED", "LEVEL_3", "LEVEL_3_APPROVAL_REQUIRED" -> LEVEL_3_APPROVAL_REQUIRED;
                default -> throw new IllegalArgumentException("Cấp độ tự phục hồi không hợp lệ: " + raw);
            };
        }
    }

    /** 6 playbook lifecycle states (§8). Only APPROVED or ACTIVE playbooks may auto-execute. */
    public enum PlaybookStatus {
        DRAFT,
        TESTED,
        APPROVED,
        ACTIVE,
        DISABLED,
        DEPRECATED;

        public boolean isAutoExecutable() {
            return this == APPROVED || this == ACTIVE;
        }
    }

    /** Evidence certainty levels for Root Cause Analysis (§7). */
    public enum RootCauseCertainty {
        VERIFIED_CAUSE,
        PROBABLE_CAUSE,
        UNVERIFIED_HYPOTHESIS,
        UNKNOWN
    }

    /** Distinguishes automatic recovery vs manual admin resolution vs dismissal (§29). */
    public enum ResolutionMode {
        AUTO_RECOVERED,
        MANUAL_ADMIN_RESOLVED,
        PARTIAL_RECOVERY,
        DISMISSED
    }

    /** 18 standardized Incident Lifecycle states (§16). */
    public enum IncidentStatus {
        DETECTED,
        CLASSIFIED,
        DIAGNOSING,
        DIAGNOSED,
        WAITING_FOR_RESOURCES,
        WAITING_FOR_APPROVAL,
        RECOVERY_PLANNED,
        RECOVERING,
        VERIFYING,
        MONITORING,
        RESOLVED,
        PARTIALLY_RESOLVED,
        ROLLBACK_REQUIRED,
        ROLLED_BACK,
        ESCALATED,
        FAILED,
        REOPENED,
        DISMISSED
    }

    /** Strict Incident Lifecycle State Machine (§16): forbids illegal transitions. */
    public static final class IncidentStateMachine {
        private static final Map<IncidentStatus, Set<IncidentStatus>> ALLOWED = new EnumMap<>(IncidentStatus.class);

        static {
            ALLOWED.put(IncidentStatus.DETECTED, EnumSet.of(
                    IncidentStatus.CLASSIFIED, IncidentStatus.DISMISSED, IncidentStatus.ESCALATED));
            ALLOWED.put(IncidentStatus.CLASSIFIED, EnumSet.of(
                    IncidentStatus.DIAGNOSING, IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.DIAGNOSING, EnumSet.of(
                    IncidentStatus.DIAGNOSED, IncidentStatus.ESCALATED, IncidentStatus.FAILED));
            ALLOWED.put(IncidentStatus.DIAGNOSED, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.WAITING_FOR_RESOURCES,
                    IncidentStatus.WAITING_FOR_APPROVAL, IncidentStatus.MONITORING,
                    IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.WAITING_FOR_RESOURCES, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.RECOVERING,
                    IncidentStatus.ESCALATED, IncidentStatus.FAILED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.WAITING_FOR_APPROVAL, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.RECOVERING,
                    IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.RECOVERY_PLANNED, EnumSet.of(
                    IncidentStatus.RECOVERING, IncidentStatus.WAITING_FOR_RESOURCES,
                    IncidentStatus.WAITING_FOR_APPROVAL, IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.RECOVERING, EnumSet.of(
                    IncidentStatus.VERIFYING, IncidentStatus.ROLLBACK_REQUIRED,
                    IncidentStatus.FAILED, IncidentStatus.ESCALATED));
            ALLOWED.put(IncidentStatus.VERIFYING, EnumSet.of(
                    IncidentStatus.MONITORING, IncidentStatus.RESOLVED, IncidentStatus.PARTIALLY_RESOLVED,
                    IncidentStatus.ROLLBACK_REQUIRED, IncidentStatus.RECOVERY_PLANNED,
                    IncidentStatus.FAILED, IncidentStatus.ESCALATED));
            ALLOWED.put(IncidentStatus.MONITORING, EnumSet.of(
                    IncidentStatus.RESOLVED, IncidentStatus.PARTIALLY_RESOLVED,
                    IncidentStatus.REOPENED, IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.ROLLBACK_REQUIRED, EnumSet.of(
                    IncidentStatus.ROLLED_BACK, IncidentStatus.ESCALATED, IncidentStatus.FAILED));
            ALLOWED.put(IncidentStatus.ROLLED_BACK, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.ESCALATED, IncidentStatus.FAILED, IncidentStatus.RESOLVED));
            ALLOWED.put(IncidentStatus.PARTIALLY_RESOLVED, EnumSet.of(
                    IncidentStatus.RESOLVED, IncidentStatus.RECOVERY_PLANNED,
                    IncidentStatus.ESCALATED, IncidentStatus.REOPENED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.ESCALATED, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.WAITING_FOR_APPROVAL,
                    IncidentStatus.RESOLVED, IncidentStatus.DISMISSED, IncidentStatus.REOPENED));
            ALLOWED.put(IncidentStatus.FAILED, EnumSet.of(
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.ESCALATED,
                    IncidentStatus.REOPENED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.RESOLVED, EnumSet.of(
                    IncidentStatus.REOPENED));
            ALLOWED.put(IncidentStatus.REOPENED, EnumSet.of(
                    IncidentStatus.CLASSIFIED, IncidentStatus.DIAGNOSING,
                    IncidentStatus.RECOVERY_PLANNED, IncidentStatus.ESCALATED, IncidentStatus.DISMISSED));
            ALLOWED.put(IncidentStatus.DISMISSED, EnumSet.of(
                    IncidentStatus.REOPENED));
        }

        public static boolean canTransition(IncidentStatus from, IncidentStatus to) {
            if (from == null || to == null) return false;
            if (from == to) return true;
            return ALLOWED.getOrDefault(from, Set.of()).contains(to);
        }

        public static void assertTransition(IncidentStatus from, IncidentStatus to) {
            if (!canTransition(from, to)) {
                throw new IllegalStateException(
                        "Chuyển trạng thái sự cố không hợp lệ: " + from + " -> " + to);
            }
        }
    }

    /** Raw fault/telemetry signal fed into IncidentDetectionService (§4). */
    public record IncidentSignal(
            String sourceComponent,
            String errorCode,
            String message,
            String affectedResource,
            Long documentId,
            String taskId,
            String idempotencyKey,
            Long cacheId,
            String executionPrincipal,
            Set<RoleName> actorRoles,
            boolean confirmedFailure,
            int consecutiveOccurrences,
            double metricValue,
            double thresholdValue,
            Map<String, Object> metadata,
            String occurredAtUtc
    ) {
        public static IncidentSignal of(
                String sourceComponent, String errorCode, String message, String affectedResource) {
            return new IncidentSignal(
                    sourceComponent, errorCode, message, affectedResource,
                    null, null, null, null,
                    "system-self-healing", Set.of(RoleName.ADMIN),
                    true, 1, 0.0, 0.0, Map.of(), java.time.Instant.now().toString());
        }
    }

    /** Immutable incident event audit entry. */
    public record IncidentEvent(
            String eventId,
            String incidentId,
            IncidentStatus fromStatus,
            IncidentStatus toStatus,
            String eventType,
            String actor,
            String detail,
            String createdAtUtc
    ) {}

    /** Evidence-based Root Cause Analysis result (§7). */
    public record RootCauseAnalysis(
            String rcaId,
            String incidentId,
            RootCauseCertainty certainty,
            String rootCauseCandidate,
            String rootCauseSummaryVi,
            String analysisMethod,
            List<String> verifiedEvidence,
            List<String> hypotheses,
            String modelVersion,
            String embeddingVersion,
            List<String> relatedMemoryIds,
            String analyzedAtUtc
    ) {}

    /** Approved Recovery Playbook metadata (§8, §9). */
    public record RecoveryPlaybook(
            String playbookId,
            String name,
            IncidentType incidentType,
            String subCategory,
            List<String> applicableConditions,
            List<String> exclusionConditions,
            List<String> allowedTools,
            List<String> stepsVi,
            HealingLevel requiredLevel,
            RiskLevel riskLevel,
            Set<RoleName> requiredRoles,
            TaskResourceClass resourceClass,
            long timeoutMs,
            int maxAttempts,
            boolean rollbackSupported,
            boolean modifiesData,
            String rollbackPlanVi,
            String verificationCriteriaVi,
            String version,
            PlaybookStatus status,
            boolean executableHandlerImplemented
    ) {}

    /** Result of a single playbook execution attempt. */
    public record RecoveryAttempt(
            String attemptId,
            String incidentId,
            String playbookId,
            String playbookVersion,
            int attemptNumber,
            boolean dryRun,
            String schedulerTaskId,
            String executionPrincipal,
            boolean toolSucceeded,
            String outcome,
            String summaryVi,
            Map<String, Object> beforeSnapshot,
            Map<String, Object> afterState,
            String startedAtUtc,
            String completedAtUtc,
            long durationMs
    ) {}

    /** Independent verification result after execution (§14). */
    public record RecoveryVerification(
            String verificationId,
            String incidentId,
            String attemptId,
            boolean passed,
            boolean partial,
            boolean reflectionUsed,
            Double healthScoreBefore,
            Double healthScoreAfter,
            List<String> checksPassed,
            List<String> checksFailed,
            String summaryVi,
            String verifiedAtUtc
    ) {}

    /** Rollback execution record (§15). */
    public record RecoveryRollback(
            String rollbackId,
            String incidentId,
            String attemptId,
            String snapshotRef,
            boolean succeeded,
            boolean verifiedAfterRollback,
            String status,
            String detailVi,
            String executedAtUtc
    ) {}

    /** Escalation dossier handed to Admin (§18). */
    public record EscalationReport(
            String escalationId,
            String incidentId,
            String incidentTitle,
            IncidentSeverity severity,
            String affectedComponent,
            String affectedResource,
            String detectedAtUtc,
            RootCauseCertainty certainty,
            String rootCauseSummaryVi,
            List<String> attemptedPlaybooks,
            List<String> attemptResults,
            String rollbackStatus,
            String potentialImpactVi,
            List<String> recommendedManualActionsVi,
            String urgency,
            String escalatedAtUtc
    ) {}

    /** Safety guard decision (§12). */
    public record SafetyGuardDecision(
            boolean allowed,
            boolean requiresAdminApproval,
            boolean deferForResources,
            String code,
            String reasonVi
    ) {}

    /** Predictive failure warning from lightweight trend/moving-average analysis (§26). */
    public record PredictiveWarning(
            String warningId,
            String metricName,
            String component,
            double currentValue,
            double movingAverage,
            double slopePerSample,
            int consecutiveExceedCount,
            String severity,
            String messageVi,
            String recommendedPreventiveActionVi,
            String detectedAtUtc
    ) {}

    /** Main Incident record tracked across its entire 18-state lifecycle (§16, §27). */
    public record IncidentRecord(
            String incidentId,
            String correlationId,
            String errorFingerprint,
            IncidentType incidentType,
            IncidentSeverity severity,
            Recoverability recoverability,
            IncidentStatus status,
            String sourceComponent,
            String affectedResource,
            String title,
            String errorCode,
            String sanitizedMessage,
            Long documentId,
            String taskId,
            String idempotencyKey,
            Long cacheId,
            RootCauseAnalysis rca,
            String selectedPlaybookId,
            String selectedPlaybookVersion,
            int recoveryAttemptCount,
            int recurrenceCount,
            ResolutionMode resolutionMode,
            String verificationStatus,
            String executionPrincipal,
            Set<RoleName> actorRoles,
            String firstDetectedAtUtc,
            String lastDetectedAtUtc,
            String resolvedAtUtc,
            long detectionLatencyMs,
            long recoveryDurationMs,
            List<String> correlatedSignalIds,
            List<RecoveryAttempt> attempts,
            List<RecoveryVerification> verifications,
            List<RecoveryRollback> rollbacks,
            EscalationReport escalation,
            Map<String, Object> metadata
    ) {
        public IncidentRecord withStatus(IncidentStatus newStatus) {
            IncidentStateMachine.assertTransition(this.status, newStatus);
            return new IncidentRecord(
                    incidentId, correlationId, errorFingerprint, incidentType, severity, recoverability,
                    newStatus, sourceComponent, affectedResource, title, errorCode, sanitizedMessage,
                    documentId, taskId, idempotencyKey, cacheId, rca, selectedPlaybookId, selectedPlaybookVersion,
                    recoveryAttemptCount, recurrenceCount, resolutionMode, verificationStatus,
                    executionPrincipal, actorRoles, firstDetectedAtUtc, lastDetectedAtUtc, resolvedAtUtc,
                    detectionLatencyMs, recoveryDurationMs, correlatedSignalIds, attempts, verifications,
                    rollbacks, escalation, metadata);
        }
    }

    /** Overall result of running the Adaptive Recovery Loop on an incident. */
    public record SelfHealingOutcome(
            boolean accepted,
            boolean deduplicated,
            boolean dryRun,
            IncidentRecord incident,
            String messageVi
    ) {}
}
