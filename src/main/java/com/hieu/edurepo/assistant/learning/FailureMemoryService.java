package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.selfhealing.IncidentDetectionService;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Module 02 – Failure Memory &amp; Root Cause Learning (EduRepo Agent 8.0 – Phase 08, §4).
 *
 * <p>Directly integrates with Phase 07 {@link SelfHealingAgentService}. Classifies all 11
 * failure categories, looks up verified past remedies by Error Fingerprint, delegates bounded
 * recovery to Self-Healing Agent, tracks recurrence rates, and records newly verified lessons.
 * Strictly forbids autonomous code modification, schema changes, or destructive operations.</p>
 */
@Service
public class FailureMemoryService {

    private final AdaptiveLearningPolicy policy;
    private final SelfHealingAgentService selfHealingAgent;
    private final IncidentDetectionService detectionService;
    private final ExperienceMemoryService experienceMemory;

    private final ConcurrentHashMap<String, FailureMemoryRecord> failuresByFingerprint = new ConcurrentHashMap<>();

    @Autowired
    public FailureMemoryService(
            AdaptiveLearningPolicy policy,
            @Lazy @Autowired(required = false) SelfHealingAgentService selfHealingAgent,
            @Autowired(required = false) IncidentDetectionService detectionService,
            ExperienceMemoryService experienceMemory
    ) {
        this.policy = policy;
        this.selfHealingAgent = selfHealingAgent;
        this.detectionService = detectionService;
        this.experienceMemory = experienceMemory;
    }

    /** Classifies raw error signals into all 11 mandatory §4 FailureCategory values. */
    public FailureCategory classifyFailure(String errorCode, String message, String sourceComponent) {
        String c = ((errorCode == null ? "" : errorCode) + " "
                + (message == null ? "" : message) + " "
                + (sourceComponent == null ? "" : sourceComponent)).toUpperCase(Locale.ROOT);

        if (c.contains("PERMISSION") || c.contains("RBAC") || c.contains("UNAUTHORIZED") || c.contains("SECURITY") || c.contains("INJECTION")) {
            return FailureCategory.PERMISSION_VIOLATION;
        }
        if (c.contains("HALLUCINAT") || c.contains("FAKE_CITATION") || c.contains("FABRICAT")) {
            return FailureCategory.HALLUCINATION_DETECTION;
        }
        if (c.contains("RECOVERY_FAIL") || c.contains("ROLLBACK_FAIL") || c.contains("SELF_HEAL")) {
            return FailureCategory.RECOVERY_FAILURE;
        }
        if (c.contains("VRAM") || c.contains("OOM") || c.contains("RAM_PRESSURE") || c.contains("DISK_PRESSURE") || c.contains("RESOURCE_EXHAUST")) {
            return FailureCategory.RESOURCE_EXHAUSTION;
        }
        if (c.contains("EMBEDDING") || c.contains("VECTOR") || c.contains("NAN_VECTOR")) {
            return FailureCategory.EMBEDDING_FAILURE;
        }
        if (c.contains("MYSQL") || c.contains("JDBC") || c.contains("DEADLOCK") || c.contains("DATABASE") || c.contains("SQL")) {
            return FailureCategory.DATABASE_FAILURE;
        }
        if (c.contains("OLLAMA") || c.contains("MODEL_LOAD") || c.contains("INFERENCE") || c.contains("LLM")) {
            return FailureCategory.MODEL_INFERENCE_FAILURE;
        }
        if (c.contains("INTENT")) {
            return FailureCategory.INTENT_CLASSIFICATION_FAILURE;
        }
        if (c.contains("CONTEXT") || c.contains("AMBIGU") || c.contains("COREF")) {
            return FailureCategory.CONTEXT_UNDERSTANDING_FAILURE;
        }
        if (c.contains("TOOL") || c.contains("SCHEMA")) {
            return FailureCategory.TOOL_EXECUTION_FAILURE;
        }
        return FailureCategory.RAG_RETRIEVAL_FAILURE;
    }

    /**
     * Full 7-step failure learning loop (§4):
     * Classify → Root Cause → Lookup Past Failure → Retrieve Verified Fix →
     * Delegate Bounded Recovery (if permitted) → Verify → Record Updated Failure Lesson.
     */
    public FailureRecoveryGuidance handleAndLearnFromFailure(
            IncidentSignal signal,
            boolean attemptSelfHealingIfAllowed
    ) {
        if (!policy.isEnabled() || signal == null) {
            return new FailureRecoveryGuidance(false, FailureCategory.RECOVERY_FAILURE, "none",
                    null, null, false, "DISABLED", "Adaptive Learning đang bị tắt.");
        }

        FailureCategory category = classifyFailure(signal.errorCode(), signal.message(), signal.sourceComponent());
        String fp = detectionService != null
                ? detectionService.computeFingerprint(signal)
                : ("fp_" + Integer.toHexString((signal.sourceComponent() + "|" + signal.errorCode() + "|" + signal.affectedResource()).hashCode()));

        FailureMemoryRecord past = failuresByFingerprint.get(fp);
        boolean matchedPast = past != null;
        String recommendedPb = (past != null && past.lastVerifiedOk()) ? past.verifiedFixPlaybookId() : null;

        boolean delegated = false;
        String shStatus = "NOT_DELEGATED";
        String incidentId = null;
        String rootCause = signal.message() == null ? category.name() : signal.message();
        boolean verifiedRecovered = false;
        String usedPlaybook = recommendedPb;
        List<String> fixSteps = past != null ? past.verifiedFixSteps() : List.of();

        // Delegate bounded recovery to Phase 07 Self-Healing Agent (NEVER bypasses RBAC or modifies code/schema!)
        if (attemptSelfHealingIfAllowed && selfHealingAgent != null && category != FailureCategory.PERMISSION_VIOLATION) {
            delegated = true;
            SelfHealingOutcome out = selfHealingAgent.reportAndHandle(signal, false, false);
            if (out.incident() != null) {
                IncidentRecord inc = out.incident();
                incidentId = inc.incidentId();
                shStatus = inc.status().name();
                if (inc.rca() != null) rootCause = inc.rca().rootCauseSummaryVi();
                if (inc.selectedPlaybookId() != null) usedPlaybook = inc.selectedPlaybookId();
                verifiedRecovered = inc.status() == IncidentStatus.RESOLVED;
                if (verifiedRecovered && usedPlaybook != null) {
                    fixSteps = List.of("Áp dụng Playbook " + usedPlaybook + " qua Phase 07 Self-Healing và kiểm chứng đạt.");
                }
            } else {
                shStatus = "FILTERED_OR_REJECTED";
            }
        }

        String now = Instant.now().toString();
        final String finalIncidentId = incidentId;
        final String finalRootCause = rootCause;
        final String finalPlaybook = usedPlaybook;
        final List<String> finalSteps = fixSteps;
        final boolean finalDelegated = delegated;
        final boolean finalRecovered = verifiedRecovered;

        FailureMemoryRecord updated = failuresByFingerprint.compute(fp, (k, cur) -> {
            if (cur == null) {
                return new FailureMemoryRecord(
                        "fail_" + UUID.randomUUID().toString().substring(0, 10),
                        finalIncidentId, fp, category, finalRootCause,
                        finalRecovered ? finalPlaybook : null,
                        finalRecovered ? finalSteps : List.of(),
                        1,
                        finalDelegated ? 1 : 0,
                        finalRecovered ? 1 : 0,
                        finalRecovered,
                        now, now);
            }
            return new FailureMemoryRecord(
                    cur.failureId(),
                    finalIncidentId != null ? finalIncidentId : cur.incidentId(),
                    fp, category,
                    finalRootCause != null ? finalRootCause : cur.rootCauseSummaryVi(),
                    finalRecovered && finalPlaybook != null ? finalPlaybook : cur.verifiedFixPlaybookId(),
                    finalRecovered && !finalSteps.isEmpty() ? finalSteps : cur.verifiedFixSteps(),
                    cur.recurrenceCount() + 1,
                    cur.recoveryAttempts() + (finalDelegated ? 1 : 0),
                    cur.recoverySuccesses() + (finalRecovered ? 1 : 0),
                    finalDelegated ? finalRecovered : cur.lastVerifiedOk(),
                    cur.firstSeenAtUtc(), now);
        });

        // Also record verified failure lesson into Experience Memory (Module 01)
        if (experienceMemory != null) {
            experienceMemory.recordExperience(new ExperienceWriteRequest(
                    "FAILURE_RECOVERY",
                    category.name(),
                    ExperienceScope.ADMIN_OPERATIONAL,
                    ExperienceTier.LONG_TERM,
                    0L, Set.of(RoleName.ADMIN),
                    "Fingerprint=" + fp + " | " + finalRootCause,
                    finalPlaybook != null ? finalPlaybook : "DIAGNOSIS_ONLY",
                    finalPlaybook != null ? List.of(finalPlaybook) : List.of(),
                    shStatus,
                    finalRecovered,
                    finalRecovered ? 0.90 : 0.40,
                    0L, null, "edurepo-qwen35:2b"));
        }

        String summary = matchedPast
                ? "Nhận diện lỗi lặp lại (" + category + ", tái phát #" + updated.recurrenceCount()
                  + "); phương án xác minh trước đó: " + (recommendedPb == null ? "Chưa có" : recommendedPb)
                  + " -> trạng thái: " + shStatus
                : "Đã phân loại lỗi mới (" + category + ") và lưu Failure Memory -> trạng thái: " + shStatus;

        return new FailureRecoveryGuidance(
                matchedPast, category, fp, updated,
                updated.verifiedFixPlaybookId(), delegated, shStatus, summary);
    }

    public Optional<FailureMemoryRecord> findByFingerprint(String fingerprint) {
        return fingerprint == null ? Optional.empty() : Optional.ofNullable(failuresByFingerprint.get(fingerprint));
    }

    public List<FailureMemoryRecord> listAll() {
        return failuresByFingerprint.values().stream()
                .sorted(Comparator.comparingInt(FailureMemoryRecord::recurrenceCount).reversed())
                .toList();
    }

    public Map<String, Object> getSummaryMetrics() {
        int totalUnique = failuresByFingerprint.size();
        int recurringUnique = 0;
        int totalOccurrences = 0;
        int totalAttempts = 0;
        int totalSuccesses = 0;
        Map<String, Integer> byCategory = new LinkedHashMap<>();

        for (FailureMemoryRecord r : failuresByFingerprint.values()) {
            totalOccurrences += r.recurrenceCount();
            if (r.recurrenceCount() > 1) recurringUnique++;
            totalAttempts += r.recoveryAttempts();
            totalSuccesses += r.recoverySuccesses();
            byCategory.merge(r.category().name(), r.recurrenceCount(), Integer::sum);
        }

        double recurringRate = totalUnique == 0 ? 0.0 : round2((recurringUnique * 100.0) / totalUnique);
        double recoveryRate = totalAttempts == 0 ? 0.0 : round2((totalSuccesses * 100.0) / totalAttempts);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("memorizedUniqueFailures", totalUnique);
        m.put("totalFailureOccurrences", totalOccurrences);
        m.put("recurringFailurePatterns", recurringUnique);
        m.put("recurringFailureRatePercent", recurringRate);
        m.put("recoverySuccessRatePercent", recoveryRate);
        m.put("byCategory", byCategory);
        return m;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
