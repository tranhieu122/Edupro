package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.reflection.ReflectionAgentService;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Maintenance Report &amp; Morning Digest Service (§17, §19, §22).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Reflection verification (§17) checks concrete before/after defect counts and post-conditions —
 *       NEVER marks a maintenance run verified solely because no exception was thrown.</li>
 *   <li>Morning Digest (§22) explicitly separates <b>factualMetrics</b>, <b>aiInsights</b>,
 *       and <b>pendingRecommendations</b>.</li>
 *   <li>Persists verified maintenance experiences into Phase 03 {@link MemoryAgentService} Episodic Memory (§19)
 *       without ever auto-training the LLM.</li>
 * </ul>
 */
@Service
public class MaintenanceReportService {

    public record ReflectionVerificationOutcome(
            boolean verified,
            String summary,
            int defectsBefore,
            int defectsAfter,
            int newDefectsIntroduced
    ) {}

    private final ReflectionAgentService reflectionAgent;
    private final MemoryAgentService memoryAgent;

    @Autowired
    public MaintenanceReportService(
            @Autowired(required = false) ReflectionAgentService reflectionAgent,
            @Autowired(required = false) MemoryAgentService memoryAgent
    ) {
        this.reflectionAgent = reflectionAgent;
        this.memoryAgent = memoryAgent;
    }

    /**
     * Verifies a maintenance run via concrete before/after state + optional Reflection Agent audit (§17).
     */
    public ReflectionVerificationOutcome verifyMaintenanceRun(
            SystemHealthSnapshot before,
            SystemHealthSnapshot after,
            List<MaintenanceTaskResult> executedTasks,
            boolean dryRun
    ) {
        int defBefore = countActionableDefects(before);
        int defAfter = countActionableDefects(after);
        int newDefects = Math.max(0, defAfter - defBefore);
        boolean anyFailed = executedTasks != null && executedTasks.stream()
                .anyMatch(t -> t.status() == MaintenanceTaskStatus.FAILED
                        || t.status() == MaintenanceTaskStatus.TIMED_OUT
                        || t.status() == MaintenanceTaskStatus.BLOCKED_SECURITY);

        boolean dataMeasured = before != null && after != null && before.dataCollected() && after.dataCollected();
        boolean scoreDidNotRegress = dataMeasured && after.overallScore() >= before.overallScore() - 0.5;
        boolean verified = dataMeasured && !anyFailed && newDefects == 0 && scoreDidNotRegress;

        String baseSummary = String.format(
                "Kiểm chứng bảo trì (%s): điểm sức khỏe %.1f → %.1f | lỗi trước/sau: %d → %d | lỗi phát sinh mới: %d | kết luận: %s.",
                dryRun ? "DRY-RUN" : "THỰC THI",
                before == null ? 0.0 : before.overallScore(),
                after == null ? 0.0 : after.overallScore(),
                defBefore, defAfter, newDefects,
                verified ? "ĐẠT NGHIỆM THU" : "CHƯA ĐẠT (CẦN XEM LẠI)");

        if (reflectionAgent != null) {
            try {
                var out = reflectionAgent.reflect(ReflectionInput.builder(
                                "Kiểm chứng báo cáo bảo trì hệ thống EduRepo", baseSummary, ReflectionFlowType.NIGHT_AGENT_REPORT)
                        .actor(Set.of(RoleName.ADMIN), true)
                        .modelVersion("edurepo-qwen35:2b")
                        .build());
                if (out.securityBlocked()) {
                    verified = false;
                }
                baseSummary = out.finalAnswer();
            } catch (Exception ignored) {}
        }

        // Persist verified non-dry-run experience into Phase 03 Episodic Memory (§19)
        if (!dryRun && verified && memoryAgent != null && executedTasks != null && !executedTasks.isEmpty()) {
            List<String> keys = executedTasks.stream().map(MaintenanceTaskResult::taskKey).distinct().toList();
            memoryAgent.recordEpisodicEvent(
                    AgentIdentity.NIGHT_AGENT,
                    "MAINTENANCE_CYCLE",
                    "Phát hiện " + defBefore + " lỗi hệ thống trước bảo trì",
                    keys,
                    "Thực thi " + executedTasks.size() + " tác vụ bảo trì an toàn: " + String.join(", ", keys),
                    "VERIFIED",
                    true,
                    "edurepo-qwen35:2b",
                    before == null ? 0 : (int) Math.round(before.overallScore()),
                    after == null ? 0 : (int) Math.round(after.overallScore()),
                    true
            );
        }

        return new ReflectionVerificationOutcome(verified, baseSummary, defBefore, defAfter, newDefects);
    }

    /**
     * Builds the upgraded Morning Digest (§22) strictly separating Fact Metrics, AI Insights, and Pending Recommendations.
     */
    public Map<String, Object> buildMorningDigest(
            SystemHealthSnapshot before,
            SystemHealthSnapshot after,
            List<MaintenanceTaskResult> executedTasks,
            List<MaintenanceTaskResult> pendingApprovalTasks,
            List<GroupedLogAnomaly> logAnomalies,
            ReflectionVerificationOutcome verification
    ) {
        SystemHealthSnapshot current = after != null ? after : before;
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("healthScoreBefore", before == null ? 0.0 : before.overallScore());
        facts.put("healthScoreAfter", current == null ? 0.0 : current.overallScore());
        facts.put("healthGrade", current == null ? HealthGrade.NOT_COLLECTED.name() : current.grade().name());
        facts.put("coveragePercent", current == null ? 0.0 : current.coveragePercent());
        facts.put("documentsChecked", metricOf(current, HealthComponent.DOCUMENT_HEALTH, "documentsChecked", 0));
        facts.put("chunksChecked", metricOf(current, HealthComponent.CHUNK_HEALTH, "chunksChecked", 0));
        facts.put("embeddingsChecked", metricOf(current, HealthComponent.EMBEDDING_HEALTH, "embeddingsChecked", 0));
        facts.put("newFindingsDetected", current == null ? 0 : current.allFindings().size());
        facts.put("safeTasksExecuted", executedTasks == null ? 0 : executedTasks.size());
        facts.put("unresolvedDefects", countActionableDefects(current));
        facts.put("pendingAdminApprovals", pendingApprovalTasks == null ? 0 : pendingApprovalTasks.size());
        facts.put("diskFreeGb", metricOf(current, HealthComponent.RESOURCE_HEALTH, "diskFreeGb", "UNAVAILABLE"));
        facts.put("resourceStatus", current != null && current.components().containsKey(HealthComponent.RESOURCE_HEALTH)
                ? current.components().get(HealthComponent.RESOURCE_HEALTH).metrics() : Map.of());
        facts.put("reflectionVerified", verification != null && verification.verified());

        List<String> aiInsights = new ArrayList<>();
        if (current != null) {
            if (current.criticalOverride()) {
                aiInsights.add("[CẢNH BÁO NGHIÊM TRỌNG] " + current.criticalOverrideReason());
            }
            for (ComponentHealthResult c : current.components().values()) {
                if (c.measured() && c.scorePercent() < 80.0) {
                    aiInsights.add("Thành phần " + c.component().name() + " có dấu hiệu suy giảm (" + c.scorePercent() + "/100).");
                }
            }
        }
        if (logAnomalies != null && !logAnomalies.isEmpty()) {
            aiInsights.add("Phân tích log phát hiện " + logAnomalies.size() + " nhóm lỗi lặp lại cần theo dõi.");
        }
        if (aiInsights.isEmpty()) {
            aiInsights.add("Các thành phần đã đo lường hiện hoạt động ổn định trong ngưỡng an toàn.");
        }

        List<String> pendingRecs = new ArrayList<>();
        if (current != null) {
            for (MaintenanceFinding f : current.allFindings()) {
                if (f.recommendation() != null && !f.recommendation().isBlank() && !pendingRecs.contains(f.recommendation())) {
                    pendingRecs.add(f.recommendation());
                }
            }
        }
        if (pendingApprovalTasks != null && !pendingApprovalTasks.isEmpty()) {
            pendingRecs.add("Có " + pendingApprovalTasks.size() + " tác vụ rủi ro trung bình/cao đang chờ Quản trị viên phê duyệt trước khi thực thi.");
        }

        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("generatedAtUtc", Instant.now().toString());
        digest.put("disclaimer", "Phân tách rõ: factualMetrics = số liệu đo thật; aiInsights = nhận định hệ thống; pendingRecommendations = đề xuất chưa tự động thực thi.");
        digest.put("factualMetrics", facts);
        digest.put("aiInsights", aiInsights);
        digest.put("pendingRecommendations", pendingRecs);
        digest.put("verificationSummary", verification == null ? "" : verification.summary());
        return digest;
    }

    /** Formats a human-readable Markdown export of the latest maintenance report (§21). */
    public String exportMarkdownReport(MaintenanceRunReport run) {
        if (run == null) return "# EduRepo Maintenance Report\n\nChưa có chu kỳ bảo trì nào được thực hiện.";
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo Bảo trì Hệ thống AI EduRepo (Agent 7.0 – Phase 04)\n\n");
        sb.append("- **Run ID:** `").append(run.runId()).append("`\n");
        sb.append("- **Chế độ:** ").append(run.runMode()).append(run.dryRun() ? " (DRY RUN)" : "").append("\n");
        sb.append("- **Trạng thái:** ").append(run.status()).append("\n");
        sb.append("- **System Health Score:** ").append(run.scoreBefore()).append(" → **").append(run.scoreAfter())
                .append("/100** (`").append(run.gradeAfter()).append("`, độ bao phủ: ").append(run.coveragePercent()).append("%)\n");
        sb.append("- **Kiểm chứng Reflection:** ").append(run.reflectionVerified() ? "ĐẠT" : "CHƯA ĐẠT")
                .append(" — ").append(run.reflectionSummary()).append("\n\n");
        sb.append("## Danh sách phát hiện (" + (run.snapshotAfter() == null ? 0 : run.snapshotAfter().allFindings().size()) + ")\n");
        if (run.snapshotAfter() != null) {
            for (MaintenanceFinding f : run.snapshotAfter().allFindings()) {
                sb.append("- **[").append(f.severity()).append("] ").append(f.component()).append(" / ").append(f.category())
                        .append(":** ").append(f.summary()).append(" *(Đề xuất: ").append(f.recommendation()).append(")*\n");
            }
        }
        return sb.toString();
    }

    private static int countActionableDefects(SystemHealthSnapshot snap) {
        if (snap == null || snap.allFindings() == null) return 0;
        return (int) snap.allFindings().stream()
                .filter(f -> f.severity() == FindingSeverity.WARNING
                        || f.severity() == FindingSeverity.ERROR
                        || f.severity() == FindingSeverity.CRITICAL)
                .count();
    }

    private static Object metricOf(SystemHealthSnapshot snap, HealthComponent comp, String key, Object fallback) {
        if (snap == null || snap.components() == null) return fallback;
        ComponentHealthResult r = snap.components().get(comp);
        if (r == null || r.metrics() == null) return fallback;
        return r.metrics().getOrDefault(key, fallback);
    }
}
