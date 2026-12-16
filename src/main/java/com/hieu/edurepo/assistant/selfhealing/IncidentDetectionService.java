package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.AgentTaskRecord;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskLifecycleStatus;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.IncidentSignal;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * Intelligent Incident Detection Service (§4).
 *
 * <p>Filters noise vs actionable faults using confirmation rules, occurrence thresholds, and real telemetry.
 * Never treats every benign warning or transient single blip as a recovery incident.</p>
 */
@Service
public class IncidentDetectionService {

    private final SystemHealthMonitor systemHealthMonitor;
    private final IntelligentTaskSchedulerService schedulerService;
    private final DataLeakageProtectionService dlpService;

    @Autowired
    public IncidentDetectionService(
            @Autowired(required = false) SystemHealthMonitor systemHealthMonitor,
            @Autowired(required = false) IntelligentTaskSchedulerService schedulerService,
            @Autowired(required = false) DataLeakageProtectionService dlpService
    ) {
        this.systemHealthMonitor = systemHealthMonitor;
        this.schedulerService = schedulerService;
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
    }

    /**
     * Evaluates whether a raw signal qualifies as a confirmed actionable incident (§4).
     * Rejects benign INFO/HEALTHY notifications, single unconfirmed metric blips below threshold,
     * and normal empty-content answers.
     */
    public boolean isActionableIncident(IncidentSignal signal) {
        if (signal == null) return false;
        String code = normalize(signal.errorCode());
        String msg = normalize(signal.message());

        // Benign / normal operational signals are NOT incidents
        if (code.equals("OK") || code.equals("HEALTHY") || code.equals("INFO")
                || code.equals("NONE") || code.equals("CONTENT_GAP_ONLY")) {
            return false;
        }
        // Always treat confirmed security, integrity, outage, OOM, deadlock, stuck task as immediately actionable
        if (code.contains("SECURITY") || code.contains("INJECTION") || code.contains("UNAUTHORIZED")
                || code.contains("INTEGRITY") || code.contains("CORRUPT")
                || code.contains("OOM") || code.contains("DISCONNECT") || code.contains("DOWN")
                || code.contains("DEADLOCK") || code.contains("STUCK") || code.contains("DUPLICATE_TASK")) {
            return true;
        }
        // Metric threshold breach requires actual threshold exceedance or confirmed repeated occurrences
        if (signal.thresholdValue() > 0 && signal.metricValue() > 0) {
            if (signal.metricValue() < signal.thresholdValue()) {
                return false;
            }
            return signal.confirmedFailure() || signal.consecutiveOccurrences() >= 2;
        }
        // Unconfirmed transient warning with single occurrence is suppressed to avoid false alarms
        if (!signal.confirmedFailure() && signal.consecutiveOccurrences() < 2) {
            return false;
        }
        return !code.isBlank() || !msg.isBlank();
    }

    /** Computes a stable Error Fingerprint combining component, error code, and normalized resource. */
    public String computeFingerprint(IncidentSignal signal) {
        String comp = normalize(signal.sourceComponent());
        String code = normalize(signal.errorCode());
        String res = normalize(signal.affectedResource());
        String docPart = signal.documentId() != null ? "doc:" + signal.documentId() : "";
        String taskPart = signal.taskId() != null && !signal.taskId().isBlank() ? "task:" + signal.taskId().strip() : "";
        String raw = comp + "|" + code + "|" + res + "|" + docPart + "|" + taskPart;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("fp_");
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", hash[i]));
            }
            return sb.toString();
        } catch (Exception ex) {
            return "fp_" + Integer.toHexString(raw.hashCode());
        }
    }

    /** Redacts secrets and trims stack traces before storing incident diagnostics. */
    public String sanitizeDiagnosticMessage(String raw) {
        if (raw == null || raw.isBlank()) return "Không có mô tả chi tiết.";
        String redacted = dlpService.inspectAndRedact(raw, true).sanitizedText();
        // Strip raw Java stack frame lines ("at com.xxx...")
        String[] lines = redacted.split("\\R");
        StringBuilder clean = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.startsWith("at ") && trimmed.contains("(") && trimmed.endsWith(")")) {
                continue;
            }
            if (!trimmed.isEmpty()) {
                if (clean.length() > 0) clean.append(" | ");
                clean.append(trimmed);
            }
            if (clean.length() >= 480) break;
        }
        String result = clean.toString();
        return result.length() > 500 ? result.substring(0, 500) + "…" : result;
    }

    /**
     * Proactively scans real Maintenance health monitors &amp; Task Scheduler for active operational incidents.
     * Produces zero signals when all components are healthy (no false positives).
     */
    public List<IncidentSignal> scanLiveSystemSignals(String actor) {
        List<IncidentSignal> signals = new ArrayList<>();
        String principal = (actor == null || actor.isBlank()) ? "system-self-healing" : actor;
        String now = Instant.now().toString();

        if (systemHealthMonitor != null) {
            try {
                SystemHealthSnapshot snap = systemHealthMonitor.runQuickCheck();
                if (snap != null && snap.dataCollected() && snap.components() != null) {
                    for (ComponentHealthResult c : snap.components().values()) {
                        boolean isCritical = c.criticalCondition() || (c.measured() && c.scorePercent() < 50.0);
                        boolean isDegraded = !isCritical && c.measured() && c.scorePercent() < 75.0;
                        if (isCritical || isDegraded) {
                            String compName = c.component().name();
                            String code = mapComponentToErrorCode(compName, isCritical);
                            String summary = (c.criticalReason() != null && !c.criticalReason().isBlank())
                                    ? c.criticalReason() : c.statusLabel();
                            signals.add(new IncidentSignal(
                                    compName,
                                    code,
                                    summary,
                                    compName.toLowerCase(Locale.ROOT) + ":primary",
                                    null, null, null, null,
                                    principal, Set.of(RoleName.ADMIN),
                                    isCritical,
                                    2,
                                    100.0 - Math.max(0.0, c.scorePercent()),
                                    isCritical ? 40.0 : 25.0,
                                    Map.of("healthScore", c.scorePercent(), "statusLabel", String.valueOf(c.statusLabel())),
                                    now));
                        }
                    }
                }
            } catch (Exception ignored) {
                // Keep probe resilient
            }
        }

        if (schedulerService != null) {
            try {
                Map<String, Object> search = schedulerService.searchTasks(null, null, TaskLifecycleStatus.TIMED_OUT.name(), null, 0, 10);
                Object items = search.get("items");
                if (items instanceof List<?> list) {
                    for (Object o : list) {
                        if (o instanceof AgentTaskRecord rec) {
                            signals.add(new IncidentSignal(
                                    "SCHEDULER",
                                    "STUCK_TASK_TIMEOUT",
                                    "Tác vụ bị quá hạn/treo: " + rec.taskName(),
                                    "task:" + rec.taskId(),
                                    null, rec.taskId(), rec.idempotencyKey(), null,
                                    principal, Set.of(RoleName.ADMIN),
                                    true, 1, 0, 0,
                                    Map.of("taskType", rec.taskType(), "retryCount", rec.retryCount()),
                                    now));
                        }
                    }
                }
            } catch (Exception ignored) {
                // Keep probe resilient
            }
        }
        return signals;
    }

    private static String mapComponentToErrorCode(String component, boolean critical) {
        String c = normalize(component);
        if (c.contains("CHAT_API")) return "CHAT_API_DISCONNECTED";
        if (c.contains("DATABASE") || c.contains("MYSQL")) return "MYSQL_CONNECTION_FAILED";
        if (c.contains("EMBEDDING")) return "EMBEDDING_MISSING_OR_INVALID";
        if (c.contains("CACHE")) return "CACHE_INVALIDATION_NEEDED";
        if (c.contains("MEMORY")) return "MEMORY_CONFLICT_DETECTED";
        if (c.contains("RAG")) return "RAG_RETRIEVAL_DEGRADED";
        if (c.contains("RESOURCE")) return critical ? "RESOURCE_EXHAUSTED_CRITICAL" : "RAM_PRESSURE_HIGH";
        return c + "_" + (critical ? "CRITICAL" : "DEGRADED");
    }

    private static String normalize(String s) {
        return s == null ? "" : s.strip().toUpperCase(Locale.ROOT);
    }
}
