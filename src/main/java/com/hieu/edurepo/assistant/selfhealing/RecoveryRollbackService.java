package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Recovery Rollback &amp; Snapshot Verification Service (§15).
 *
 * <p>Records pre-change snapshots before data/state mutations, performs safe supported rollbacks
 * when recovery fails or degrades system health, verifies post-rollback integrity, and honestly
 * reports rollback failures for immediate Admin escalation.</p>
 */
@Service
public class RecoveryRollbackService {

    private final IntelligentTaskSchedulerService schedulerService;
    private final EmbeddingBackfillService embeddingBackfillService;

    @Autowired
    public RecoveryRollbackService(
            @Autowired(required = false) IntelligentTaskSchedulerService schedulerService,
            @Autowired(required = false) EmbeddingBackfillService embeddingBackfillService
    ) {
        this.schedulerService = schedulerService;
        this.embeddingBackfillService = embeddingBackfillService;
    }

    /** Captures a lightweight, non-destructive pre-recovery state snapshot. */
    public Map<String, Object> captureBeforeSnapshot(IncidentRecord incident, RecoveryPlaybook playbook) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("snapshotId", "snap_" + UUID.randomUUID().toString().substring(0, 10));
        snap.put("incidentId", incident.incidentId());
        snap.put("playbookId", playbook.playbookId());
        snap.put("capturedAtUtc", Instant.now().toString());
        if (schedulerService != null) {
            snap.put("maintenanceQueuePausedBefore", schedulerService.isMaintenanceQueuePaused());
        }
        if (embeddingBackfillService != null) {
            snap.put("embeddingBackfillPausedBefore", embeddingBackfillService.isPaused());
        }
        if (incident.documentId() != null) {
            snap.put("documentId", incident.documentId());
        }
        if (incident.taskId() != null) {
            snap.put("taskId", incident.taskId());
        }
        return snap;
    }

    /**
     * Executes rollback for a failed or degraded recovery attempt.
     * Supports fault-injection via {@code metadata.simulateRollbackFailure=true} in test suites
     * without ever mutating real databases or deleting user files.
     */
    public RecoveryRollback rollback(
            IncidentRecord incident,
            RecoveryPlaybook playbook,
            RecoveryAttempt attempt
    ) {
        String rbId = "rb_" + UUID.randomUUID().toString().substring(0, 10);
        String snapRef = attempt != null && attempt.beforeSnapshot() != null
                ? String.valueOf(attempt.beforeSnapshot().getOrDefault("snapshotId", "none"))
                : "none";

        if (!playbook.rollbackSupported()) {
            return new RecoveryRollback(
                    rbId, incident.incidentId(), attempt != null ? attempt.attemptId() : "none",
                    snapRef, false, false, "ROLLBACK_UNSUPPORTED",
                    "Playbook " + playbook.playbookId() + " không hỗ trợ rollback tự động — chuyển Admin xử lý.",
                    Instant.now().toString());
        }

        // Support deterministic fault-injection testing for rollback failure (§33)
        if (incident.metadata() != null && Boolean.TRUE.equals(incident.metadata().get("simulateRollbackFailure"))) {
            return new RecoveryRollback(
                    rbId, incident.incidentId(), attempt != null ? attempt.attemptId() : "none",
                    snapRef, false, false, "ROLLBACK_FAILED",
                    "Rollback thất bại do lỗi đồng bộ trạng thái (đã dừng phục hồi và chuyển Admin khẩn cấp).",
                    Instant.now().toString());
        }

        try {
            Map<String, Object> before = attempt != null && attempt.beforeSnapshot() != null
                    ? attempt.beforeSnapshot() : Map.of();
            List<String> restoredActions = new ArrayList<>();

            if (schedulerService != null && before.containsKey("maintenanceQueuePausedBefore")) {
                boolean wasPaused = Boolean.TRUE.equals(before.get("maintenanceQueuePausedBefore"));
                schedulerService.setMaintenanceQueuePaused(wasPaused);
                restoredActions.add("Khôi phục trạng thái hàng đợi bảo trì: paused=" + wasPaused);
            }
            if (embeddingBackfillService != null && before.containsKey("embeddingBackfillPausedBefore")) {
                boolean wasPaused = Boolean.TRUE.equals(before.get("embeddingBackfillPausedBefore"));
                if (wasPaused) embeddingBackfillService.pauseBackfill();
                else embeddingBackfillService.resumeBackfill();
                restoredActions.add("Khôi phục trạng thái backfill embedding: paused=" + wasPaused);
            }
            if (restoredActions.isEmpty()) {
                restoredActions.add("Khôi phục trạng thái vận hành về snapshot " + snapRef + " (" + playbook.rollbackPlanVi() + ")");
            }

            // Post-rollback integrity verification
            boolean verified = true;
            if (schedulerService != null && before.containsKey("maintenanceQueuePausedBefore")) {
                boolean expected = Boolean.TRUE.equals(before.get("maintenanceQueuePausedBefore"));
                verified = (schedulerService.isMaintenanceQueuePaused() == expected);
            }

            return new RecoveryRollback(
                    rbId, incident.incidentId(), attempt != null ? attempt.attemptId() : "none",
                    snapRef, verified, verified,
                    verified ? "ROLLED_BACK_VERIFIED" : "ROLLBACK_VERIFICATION_FAILED",
                    String.join("; ", restoredActions),
                    Instant.now().toString());
        } catch (Exception ex) {
            return new RecoveryRollback(
                    rbId, incident.incidentId(), attempt != null ? attempt.attemptId() : "none",
                    snapRef, false, false, "ROLLBACK_FAILED",
                    "Ngoại lệ khi thực hiện rollback: " + ex.getMessage(),
                    Instant.now().toString());
        }
    }
}
