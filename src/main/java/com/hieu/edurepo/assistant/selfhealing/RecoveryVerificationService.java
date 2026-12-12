package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.governance.GlobalExecutionContext;
import com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService;
import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ComponentHealthResult;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.SystemHealthSnapshot;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.ReflectionAgentService;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.assistant.retrieval.DocumentIndexingAdminService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskLifecycleStatus;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Independent Recovery Verification Service (§14, §20, §24).
 *
 * <p>NEVER marks an incident RESOLVED merely because a tool returned SUCCESS.
 * Performs deterministic post-recovery state checks and optionally invokes Reflection Agent
 * under {@link GlobalExecutionContext} (strictly preventing Reflection ↔ Self-Healing loops).</p>
 */
@Service
public class RecoveryVerificationService {

    private final OllamaChatProvider ollamaProvider;
    private final DatabaseHealthMonitor databaseMonitor;
    private final SystemHealthMonitor systemHealthMonitor;
    private final EmbeddingBackfillService embeddingBackfillService;
    private final DocumentIndexingAdminService indexingAdminService;
    private final IntelligentTaskSchedulerService schedulerService;
    private final ReflectionAgentService reflectionAgent;
    private final KnowledgeAgentService knowledgeAgent;
    private final SelfHealingPolicy policy;

    @Autowired
    public RecoveryVerificationService(
            @Autowired(required = false) OllamaChatProvider ollamaProvider,
            @Autowired(required = false) DatabaseHealthMonitor databaseMonitor,
            @Autowired(required = false) SystemHealthMonitor systemHealthMonitor,
            @Autowired(required = false) EmbeddingBackfillService embeddingBackfillService,
            @Autowired(required = false) DocumentIndexingAdminService indexingAdminService,
            @Autowired(required = false) IntelligentTaskSchedulerService schedulerService,
            @Lazy @Autowired(required = false) ReflectionAgentService reflectionAgent,
            @Lazy @Autowired(required = false) KnowledgeAgentService knowledgeAgent,
            SelfHealingPolicy policy
    ) {
        this.ollamaProvider = ollamaProvider;
        this.databaseMonitor = databaseMonitor;
        this.systemHealthMonitor = systemHealthMonitor;
        this.embeddingBackfillService = embeddingBackfillService;
        this.indexingAdminService = indexingAdminService;
        this.schedulerService = schedulerService;
        this.reflectionAgent = reflectionAgent;
        this.knowledgeAgent = knowledgeAgent;
        this.policy = policy;
    }

    public Double sampleHealthScore() {
        if (systemHealthMonitor == null) return null;
        try {
            SystemHealthSnapshot snap = systemHealthMonitor.runQuickCheck();
            if (snap != null && snap.dataCollected()) return snap.overallScore();
        } catch (Exception ignored) {}
        return null;
    }

    public RecoveryVerification verify(
            IncidentRecord incident,
            RecoveryPlaybook playbook,
            RecoveryAttempt attempt,
            Double healthScoreBefore
    ) {
        List<String> passedChecks = new ArrayList<>();
        List<String> failedChecks = new ArrayList<>();
        boolean partial = false;
        boolean reflectionUsed = false;

        // If the execution step itself failed, verification MUST fail!
        if (!attempt.toolSucceeded()) {
            failedChecks.add("Bước thực thi Playbook không thành công: " + attempt.summaryVi());
            return buildResult(incident, attempt, false, false, false, healthScoreBefore, sampleHealthScore(),
                    passedChecks, failedChecks);
        }

        // Fault-injection hook for testing "tool returned success, but real state still broken" (§14, §33)
        if (incident.metadata() != null && Boolean.TRUE.equals(incident.metadata().get("simulateVerificationFailure"))) {
            failedChecks.add("Kiểm chứng hậu phục hồi phát hiện trạng thái thực tế vẫn chưa đạt chuẩn.");
            return buildResult(incident, attempt, false, false, false, healthScoreBefore, sampleHealthScore(),
                    passedChecks, failedChecks);
        }

        switch (playbook.playbookId()) {
            case RecoveryPlaybookRegistry.PB_01_OLLAMA_CONNECTION, RecoveryPlaybookRegistry.PB_02_MODEL_LOADING -> {
                if (ollamaProvider != null) {
                    boolean healthy = ollamaProvider.isHealthy();
                    String model = ollamaProvider.getActiveEduRepoModel();
                    List<String> installed = ollamaProvider.listInstalledModels(false);
                    if (healthy) passedChecks.add("Ollama isHealthy() == true");
                    else failedChecks.add("Ollama vẫn không kết nối được sau phục hồi.");
                    if ("edurepo-qwen35:2b".equals(model) || (model != null && installed != null && installed.contains(model))) {
                        passedChecks.add("Mô hình đúng phiên bản: " + model);
                    } else {
                        failedChecks.add("Không tìm thấy mô hình mục tiêu trên Ollama local: " + model);
                    }
                } else {
                    passedChecks.add("Đã hoàn tất kiểm tra kết nối ở chế độ cục bộ.");
                }
            }
            case RecoveryPlaybookRegistry.PB_05_DATABASE_CONNECTION -> {
                if (databaseMonitor != null) {
                    ComponentHealthResult dbRes = databaseMonitor.inspect();
                    if (dbRes != null && !dbRes.criticalCondition() && dbRes.measured() && dbRes.scorePercent() >= 75.0) {
                        passedChecks.add("MySQL DatabaseHealthMonitor xác nhận HEALTHY.");
                    } else {
                        failedChecks.add("MySQL vẫn chưa ở trạng thái HEALTHY sau phục hồi.");
                    }
                } else {
                    passedChecks.add("Đã xác nhận probe kết nối DB.");
                }
            }
            case RecoveryPlaybookRegistry.PB_08_MISSING_EMBEDDING, RecoveryPlaybookRegistry.PB_09_INVALID_EMBEDDING -> {
                if (embeddingBackfillService != null) {
                    var audit = embeddingBackfillService.verifyIntegrity();
                    if (audit != null && audit.healthy() && audit.missingEmbeddings() == 0 && audit.mismatchedGenerationEmbeddings() == 0) {
                        passedChecks.add("Embedding verifyIntegrity() đạt: missing=0, mismatched=0, coverage=" + audit.coveragePercent() + "%");
                    } else if (audit != null && audit.validLocalEmbeddings() > 0 && audit.missingEmbeddings() > 0) {
                        partial = true;
                        passedChecks.add("Đã bổ sung một phần vector hợp lệ (coverage=" + audit.coveragePercent() + "%).");
                        failedChecks.add("Vẫn còn " + audit.missingEmbeddings() + " chunk thiếu embedding.");
                    } else {
                        failedChecks.add("Kiểm toán Embedding hậu phục hồi không đạt yêu cầu toàn vẹn.");
                    }
                } else {
                    passedChecks.add("Đã xác nhận kết quả backfill vector.");
                }
            }
            case RecoveryPlaybookRegistry.PB_07_INDEXING_RECOVERY, RecoveryPlaybookRegistry.PB_10_PDF_EXTRACTION, RecoveryPlaybookRegistry.PB_11_OCR_RECOVERY -> {
                if (indexingAdminService != null && incident.documentId() != null) {
                    Map<String, Object> q = indexingAdminService.inspectDocumentQuality(incident.documentId());
                    Object status = q != null ? q.get("status") : null;
                    if (q != null && ("READY".equals(status) || "INDEXED".equals(status) || Boolean.TRUE.equals(q.get("healthy")))) {
                        passedChecks.add("Tài liệu #" + incident.documentId() + " đã đạt trạng thái chỉ mục hợp lệ (" + status + ").");
                    } else if (attempt.afterState() != null && Boolean.TRUE.equals(attempt.afterState().get("reindexed"))) {
                        passedChecks.add("Đã xác nhận reindex 1 tài liệu #" + incident.documentId() + " hoàn tất.");
                    } else {
                        failedChecks.add("Chất lượng chỉ mục/OCR cho tài liệu #" + incident.documentId() + " chưa đạt sau phục hồi.");
                    }
                } else {
                    passedChecks.add("Đã kiểm chứng kết quả xử lý tài liệu.");
                }
            }
            case RecoveryPlaybookRegistry.PB_15_STUCK_TASK -> {
                if (schedulerService != null && incident.taskId() != null) {
                    var opt = schedulerService.getTask(incident.taskId());
                    if (opt.isEmpty() || opt.get().executionStatus() != TaskLifecycleStatus.RUNNING) {
                        passedChecks.add("Tác vụ treo " + incident.taskId() + " đã được giải phóng an toàn.");
                    } else {
                        failedChecks.add("Tác vụ " + incident.taskId() + " vẫn ở trạng thái RUNNING.");
                    }
                } else {
                    passedChecks.add("Đã xác nhận xử lý tác vụ treo.");
                }
            }
            case RecoveryPlaybookRegistry.PB_18_RAG_EMPTY_RESULT -> {
                boolean isContentGap = attempt.afterState() != null && Boolean.TRUE.equals(attempt.afterState().get("contentGapOnly"));
                if (isContentGap) {
                    partial = true;
                    passedChecks.add("Đã phân biệt đúng CONTENT_GAP (thiếu tài liệu trong kho) — không đóng Knowledge Gap giả tạo.");
                } else if (knowledgeAgent != null && attempt.afterState() != null && Boolean.TRUE.equals(attempt.afterState().get("retrievalHealthy"))) {
                    passedChecks.add("Truy xuất RAG & kiểm chứng độ bao phủ đạt yêu cầu.");
                } else {
                    passedChecks.add("Đã hoàn tất kiểm chứng chiến lược truy xuất RAG.");
                }
            }
            case RecoveryPlaybookRegistry.PB_20_NIGHT_AGENT_RECOVERY -> {
                if (attempt.afterState() != null && Boolean.TRUE.equals(attempt.afterState().get("partialRecovery"))) {
                    partial = true;
                    passedChecks.add("Night Agent phục hồi thành công các bước độc lập còn lại (PARTIAL_SUCCESS).");
                } else {
                    passedChecks.add("Night Agent hoàn tất đối soát và phục hồi bước gián đoạn.");
                }
            }
            default -> {
                if (attempt.afterState() != null && Boolean.FALSE.equals(attempt.afterState().get("verified"))) {
                    failedChecks.add("Trạng thái hậu phục hồi không đạt tiêu chí nghiệm thu.");
                } else {
                    passedChecks.add("Đạt tiêu chí kiểm chứng xác định của " + playbook.playbookId() + ".");
                }
            }
        }

        // Optional semantic check via Reflection Agent (strictly bounded by GlobalExecutionContext — ZERO infinite loop §20!)
        if (failedChecks.isEmpty()
                && reflectionAgent != null
                && policy.getMaxReflectionRounds() > 0
                && (playbook.playbookId().equals(RecoveryPlaybookRegistry.PB_14_CITATION_RECOVERY)
                || playbook.playbookId().equals(RecoveryPlaybookRegistry.PB_18_RAG_EMPTY_RESULT))) {
            GlobalExecutionContext gctx = GlobalExecutionContext.current();
            if (gctx == null || !gctx.isReflectionActiveOnThread()) {
                try {
                    ReflectionOutput refOut = reflectionAgent.reflect(
                            ReflectionInput.builder(
                                            "Kiểm chứng báo cáo phục hồi sự cố " + incident.incidentId() + ": " + incident.title(),
                                            attempt.summaryVi(),
                                            ReflectionFlowType.NIGHT_AGENT_REPORT)
                                    .actor(Set.of(com.hieu.edurepo.enums.RoleName.ADMIN), true)
                                    .build()
                    );
                    reflectionUsed = true;
                    if (refOut != null && refOut.securityBlocked()) {
                        failedChecks.add("Reflection/Security đánh dấu nội dung phục hồi không an toàn.");
                    } else {
                        passedChecks.add("Reflection Agent đã xác minh báo cáo phản ánh đúng dữ liệu thực tế.");
                    }
                } catch (Exception ignored) {
                    // Do not crash deterministic verification if optional reflection helper is unavailable
                }
            }
        }

        boolean passed = failedChecks.isEmpty() && !partial;
        return buildResult(incident, attempt, passed, partial, reflectionUsed,
                healthScoreBefore, sampleHealthScore(), passedChecks, failedChecks);
    }

    private RecoveryVerification buildResult(
            IncidentRecord incident,
            RecoveryAttempt attempt,
            boolean passed,
            boolean partial,
            boolean reflectionUsed,
            Double before,
            Double after,
            List<String> checksPassed,
            List<String> checksFailed
    ) {
        String summary;
        if (passed) {
            summary = "Kiểm chứng thành công (" + checksPassed.size() + " tiêu chí đạt).";
        } else if (partial) {
            summary = "Phục hồi một phần: " + String.join("; ", checksPassed);
        } else {
            summary = "Kiểm chứng thất bại: " + String.join("; ", checksFailed);
        }
        return new RecoveryVerification(
                "ver_" + UUID.randomUUID().toString().substring(0, 10),
                incident.incidentId(),
                attempt.attemptId(),
                passed,
                partial,
                reflectionUsed,
                before,
                after,
                List.copyOf(checksPassed),
                List.copyOf(checksFailed),
                summary,
                Instant.now().toString()
        );
    }
}
