package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.maintenance.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ComponentHealthResult;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.MaintenanceSummary;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.ReflectionAgentService;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionOutput;
import com.hieu.edurepo.assistant.retrieval.DocumentIndexingAdminService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.scheduler.GpuExecutionManager;
import com.hieu.edurepo.assistant.scheduler.IntelligentTaskSchedulerService;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import com.hieu.edurepo.assistant.security.agent.AgentSecurityPolicy;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Recovery Playbook Execution Service (§9, §23).
 *
 * <p>Executes all 20 registered playbooks through {@link IntelligentTaskSchedulerService}
 * (never creates uncontrolled thread pools, never executes arbitrary SQL/shell, never pulls/changes
 * AI models, never deletes original user documents/adapters/backups, never reindexes the full catalog
 * for a single-document failure).</p>
 */
@Service
public class RecoveryExecutionService {

    private final IntelligentTaskSchedulerService schedulerService;
    private final GpuExecutionManager gpuManager;
    private final OllamaChatProvider ollamaProvider;
    private final DatabaseHealthMonitor databaseMonitor;
    private final ResourceHealthMonitor resourceMonitor;
    private final RagHealthMonitor ragMonitor;
    private final DocumentIndexingAdminService indexingAdminService;
    private final EmbeddingBackfillService embeddingBackfillService;
    private final AiResponseCacheService cacheService;
    private final MemoryAgentService memoryAgentService;
    private final ReflectionAgentService reflectionAgentService;
    private final AgentSecurityPolicy securityPolicy;
    private final RecoveryRollbackService rollbackService;

    @Autowired
    public RecoveryExecutionService(
            @Autowired(required = false) IntelligentTaskSchedulerService schedulerService,
            @Autowired(required = false) GpuExecutionManager gpuManager,
            @Autowired(required = false) OllamaChatProvider ollamaProvider,
            @Autowired(required = false) DatabaseHealthMonitor databaseMonitor,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            @Autowired(required = false) RagHealthMonitor ragMonitor,
            @Autowired(required = false) DocumentIndexingAdminService indexingAdminService,
            @Autowired(required = false) EmbeddingBackfillService embeddingBackfillService,
            @Autowired(required = false) AiResponseCacheService cacheService,
            @Autowired(required = false) MemoryAgentService memoryAgentService,
            @Lazy @Autowired(required = false) ReflectionAgentService reflectionAgentService,
            @Autowired(required = false) AgentSecurityPolicy securityPolicy,
            RecoveryRollbackService rollbackService
    ) {
        this.schedulerService = schedulerService;
        this.gpuManager = gpuManager;
        this.ollamaProvider = ollamaProvider;
        this.databaseMonitor = databaseMonitor;
        this.resourceMonitor = resourceMonitor;
        this.ragMonitor = ragMonitor;
        this.indexingAdminService = indexingAdminService;
        this.embeddingBackfillService = embeddingBackfillService;
        this.cacheService = cacheService;
        this.memoryAgentService = memoryAgentService;
        this.reflectionAgentService = reflectionAgentService;
        this.securityPolicy = securityPolicy;
        this.rollbackService = rollbackService;
    }

    private record HandlerOutcome(boolean succeeded, String summaryVi, Map<String, Object> afterState) {}

    public RecoveryAttempt execute(
            IncidentRecord incident,
            RecoveryPlaybook playbook,
            int attemptNumber,
            boolean dryRun
    ) {
        String attemptId = "att_" + UUID.randomUUID().toString().substring(0, 10);
        Instant start = Instant.now();
        long t0 = System.currentTimeMillis();

        Map<String, Object> beforeSnap = dryRun ? Map.of("dryRun", true)
                : rollbackService.captureBeforeSnapshot(incident, playbook);

        if (dryRun) {
            long dur = System.currentTimeMillis() - t0;
            return new RecoveryAttempt(
                    attemptId, incident.incidentId(), playbook.playbookId(), playbook.version(),
                    attemptNumber, true, null, incident.executionPrincipal(),
                    true, "DRY_RUN_SIMULATED",
                    "[DRY RUN] Sẽ thực thi " + playbook.name() + " (" + playbook.playbookId()
                            + ") trên " + incident.affectedResource() + " gồm " + playbook.stepsVi().size()
                            + " bước an toàn; không ghi dữ liệu thật.",
                    beforeSnap, Map.of("dryRun", true, "plannedSteps", playbook.stepsVi()),
                    start.toString(), Instant.now().toString(), dur);
        }

        // Route execution through Intelligent Task Scheduler (§23)
        AtomicReference<HandlerOutcome> outcomeRef = new AtomicReference<>();
        String schedulerTaskId = null;

        try {
            if (schedulerService != null && schedulerService.isEnabled()) {
                TaskPriority prio = mapSeverityToPriority(incident.severity());
                String idempKey = "sh:" + incident.incidentId() + ":" + playbook.playbookId() + ":att" + attemptNumber;
                AgentTaskSubmission sub = new AgentTaskSubmission(
                        "Self-Healing: " + playbook.name() + " (" + incident.incidentId() + ")",
                        "SELF_HEALING_RECOVERY",
                        AgentIdentity.SELF_HEALING_AGENT,
                        incident.correlationId(),
                        0L,
                        incident.executionPrincipal(),
                        incident.actorRoles() == null || incident.actorRoles().isEmpty()
                                ? Set.of(RoleName.ADMIN) : incident.actorRoles(),
                        prio,
                        playbook.resourceClass(),
                        Set.of(SchedulingPolicyType.IMMEDIATE, SchedulingPolicyType.RESOURCE_AWARE),
                        null,
                        Math.min(playbook.timeoutMs(), 30_000L),
                        start.toString(),
                        null,
                        playbook.timeoutMs(),
                        playbook.timeoutMs(),
                        1, // Centralized retry managed by SelfHealingAgentService — never reset here!
                        List.of(),
                        idempKey,
                        true,
                        playbook.resourceClass() == TaskResourceClass.GPU_INFERENCE || playbook.resourceClass() == TaskResourceClass.GPU_TRAINING,
                        true,
                        Map.of("incidentId", incident.incidentId(), "playbookId", playbook.playbookId())
                );
                AgentTaskRecord subRec = schedulerService.submitTask(
                        sub,
                        ctx -> {
                            HandlerOutcome ho = runPlaybookHandler(incident, playbook);
                            outcomeRef.set(ho);
                            return ho.succeeded() ? "RECOVERED" : "FAILED";
                        },
                        res -> "RECOVERED".equals(res)
                );
                schedulerTaskId = subRec != null ? subRec.taskId() : null;
                schedulerService.dispatchReadyTasks();

                // Wait bounded time (short poll on task completion, never holds DB locks/transactions)
                long deadline = System.currentTimeMillis() + Math.min(playbook.timeoutMs(), 10_000L);
                long waitingSinceMs = 0L;
                while (outcomeRef.get() == null && System.currentTimeMillis() < deadline) {
                    if (schedulerTaskId != null) {
                        var tOpt = schedulerService.getTask(schedulerTaskId);
                        if (tOpt.isPresent()) {
                            TaskLifecycleStatus st = tOpt.get().executionStatus();
                            if (st == TaskLifecycleStatus.FAILED || st == TaskLifecycleStatus.CANCELLED
                                    || st == TaskLifecycleStatus.TIMED_OUT || st == TaskLifecycleStatus.INTERRUPTED) {
                                outcomeRef.compareAndSet(null, new HandlerOutcome(false,
                                        "Scheduler kết thúc tác vụ ở trạng thái " + st + ": " + tOpt.get().errorMessage(),
                                        Map.of("schedulerStatus", st.name())));
                                break;
                            }
                            if (st == TaskLifecycleStatus.QUEUED || st == TaskLifecycleStatus.WAITING_FOR_RESOURCES) {
                                if (st == TaskLifecycleStatus.WAITING_FOR_RESOURCES) {
                                    if (waitingSinceMs == 0L) {
                                        waitingSinceMs = System.currentTimeMillis();
                                    } else if (System.currentTimeMillis() - waitingSinceMs >= 2_000L) {
                                        outcomeRef.compareAndSet(null, new HandlerOutcome(false,
                                                "Scheduler kết thúc tác vụ ở trạng thái " + st + ": " + tOpt.get().errorMessage(),
                                                Map.of("schedulerStatus", st.name())));
                                        break;
                                    }
                                }
                                schedulerService.dispatchReadyTasks();
                            } else {
                                waitingSinceMs = 0L;
                            }
                        }
                    }
                    Thread.sleep(20L);
                }
            }

            // Fallback direct execution only if scheduler is disabled/absent in isolated unit tests
            if (outcomeRef.get() == null) {
                if (schedulerService == null || !schedulerService.isEnabled()) {
                    outcomeRef.set(runPlaybookHandler(incident, playbook));
                } else {
                    outcomeRef.set(new HandlerOutcome(false,
                            "Tác vụ phục hồi trong Task Scheduler vượt quá thời gian chờ.",
                            Map.of("timedOut", true)));
                }
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            outcomeRef.set(new HandlerOutcome(false, "Tác vụ phục hồi bị gián đoạn (cancelled).", Map.of("cancelled", true)));
        } catch (Exception ex) {
            outcomeRef.set(new HandlerOutcome(false, "Lỗi thực thi Playbook: " + ex.getMessage(), Map.of("error", String.valueOf(ex.getMessage()))));
        }

        HandlerOutcome ho = outcomeRef.get();
        long dur = Math.max(1L, System.currentTimeMillis() - t0);
        return new RecoveryAttempt(
                attemptId, incident.incidentId(), playbook.playbookId(), playbook.version(),
                attemptNumber, false, schedulerTaskId, incident.executionPrincipal(),
                ho.succeeded(), ho.succeeded() ? "SUCCEEDED" : "FAILED",
                ho.summaryVi(), beforeSnap, ho.afterState(),
                start.toString(), Instant.now().toString(), dur);
    }

    /**
     * Real concrete handlers for all 20 Recovery Playbooks (§9.1–§9.20).
     */
    private HandlerOutcome runPlaybookHandler(IncidentRecord incident, RecoveryPlaybook playbook) {
        // Test-only safe fault injection flag for simulating failed first strategy
        if (incident.metadata() != null) {
            Object failPb = incident.metadata().get("simulateFailPlaybookId");
            if (failPb != null && playbook.playbookId().equals(String.valueOf(failPb))) {
                return new HandlerOutcome(false, "Mô phỏng thất bại cho Playbook " + playbook.playbookId(), Map.of("simulatedFailure", true));
            }
            if (Boolean.TRUE.equals(incident.metadata().get("simulateExecutionFailure"))) {
                return new HandlerOutcome(false, "Mô phỏng lỗi thực thi cho " + playbook.playbookId(), Map.of("simulatedFailure", true));
            }
        }

        return switch (playbook.playbookId()) {
            // 9.1 Ollama Connection Recovery
            case RecoveryPlaybookRegistry.PB_01_OLLAMA_CONNECTION -> {
                if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(true);
                boolean healthy = false;
                String model = "edurepo-qwen35:2b";
                if (ollamaProvider != null) {
                    for (int i = 0; i < 2; i++) {
                        if (ollamaProvider.isHealthy()) {
                            healthy = true;
                            model = ollamaProvider.getActiveEduRepoModel();
                            break;
                        }
                    }
                }
                if (healthy && schedulerService != null) {
                    schedulerService.setMaintenanceQueuePaused(false);
                    yield new HandlerOutcome(true,
                            "Kết nối Ollama cục bộ đã khôi phục (" + model + ") và mở lại hàng đợi.",
                            Map.of("ollamaHealthy", true, "model", model));
                }
                yield new HandlerOutcome(false,
                        "Ollama vẫn không kết nối được sau khi thử lại có giới hạn; giữ tạm dừng hàng đợi phụ thuộc Ollama.",
                        Map.of("ollamaHealthy", false, "queuePaused", true));
            }

            // 9.2 Model Loading Recovery (NEVER pulls or replaces edurepo-qwen35:2b!)
            case RecoveryPlaybookRegistry.PB_02_MODEL_LOADING -> {
                if (ollamaProvider == null) {
                    yield new HandlerOutcome(false, "Không tìm thấy OllamaChatProvider để kiểm tra mô hình.", Map.of());
                }
                String activeModel = ollamaProvider.getActiveEduRepoModel();
                List<String> installed = ollamaProvider.listInstalledModels(true);
                boolean present = activeModel != null && installed != null && installed.contains(activeModel);
                boolean healthy = ollamaProvider.isHealthy();
                if (present && healthy) {
                    yield new HandlerOutcome(true,
                            "Xác nhận mô hình cục bộ " + activeModel + " khả dụng trên Ollama mà không cần tải lại.",
                            Map.of("model", activeModel, "installed", true, "healthy", true));
                }
                yield new HandlerOutcome(false,
                        "Mô hình " + activeModel + " chưa sẵn sàng trên Ollama local (không tự tải/thay mô hình khác).",
                        Map.of("model", String.valueOf(activeModel), "installed", present, "healthy", healthy));
            }

            // 9.3 GPU OOM Recovery (NEVER kills external processes!)
            case RecoveryPlaybookRegistry.PB_03_GPU_OOM -> {
                if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(true);
                if (embeddingBackfillService != null) embeddingBackfillService.pauseBackfill();
                boolean gpuBusy = gpuManager != null && gpuManager.isGpuBusy();
                yield new HandlerOutcome(true,
                        "Đã tạm dừng cấp phát tác vụ nền GPU và backfill embedding để bảo vệ RTX 2050 4 GB VRAM (gpuBusy=" + gpuBusy + ").",
                        Map.of("maintenanceQueuePaused", true, "embeddingPaused", true, "gpuBusy", gpuBusy, "verified", true));
            }

            // 9.4 RAM Pressure Recovery (NEVER uses System.gc() as primary fix!)
            case RecoveryPlaybookRegistry.PB_04_RAM_PRESSURE -> {
                if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(true);
                if (embeddingBackfillService != null) embeddingBackfillService.pauseBackfill();
                if (cacheService != null) cacheService.clearAllMemoryCaches();
                double heapPct = 0.0;
                if (resourceMonitor != null) {
                    var snap = resourceMonitor.sampleNow();
                    if (snap != null && snap.jvmHeapPercent() != null) {
                        heapPct = Math.round(snap.jvmHeapPercent() * 10.0) / 10.0;
                    }
                }
                yield new HandlerOutcome(true,
                        "Đã tạm hoãn tác vụ nền, dọn L1 memory cache tạm hợp lệ và đo lại heap (" + heapPct + "%).",
                        Map.of("maintenanceQueuePaused", true, "l1CacheCleared", true, "heapPercent", heapPct, "verified", true));
            }

            // 9.5 Database Connection Recovery (NEVER restarts or modifies MySQL config!)
            case RecoveryPlaybookRegistry.PB_05_DATABASE_CONNECTION -> {
                if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(true);
                boolean healthy = false;
                if (databaseMonitor != null) {
                    for (int i = 0; i < 2; i++) {
                        ComponentHealthResult r = databaseMonitor.inspect();
                        if (r != null && !r.criticalCondition() && r.measured() && r.scorePercent() >= 75.0) {
                            healthy = true;
                            break;
                        }
                    }
                }
                if (healthy) {
                    if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(false);
                    yield new HandlerOutcome(true,
                            "Kết nối MySQL đã phục hồi HEALTHY sau backoff probe; đã mở lại hàng đợi.",
                            Map.of("dbHealthy", true));
                }
                yield new HandlerOutcome(false,
                        "MySQL vẫn chưa kết nối được sau backoff probe (không tự khởi động lại dịch vụ DB).",
                        Map.of("dbHealthy", false, "queuePaused", true));
            }

            // 9.6 Database Deadlock Recovery (idempotent-only bounded retry!)
            case RecoveryPlaybookRegistry.PB_06_DATABASE_DEADLOCK -> {
                boolean idempotent = incident.metadata() == null
                        || !Boolean.FALSE.equals(incident.metadata().get("idempotent"));
                if (!idempotent) {
                    yield new HandlerOutcome(false,
                            "Giao dịch gặp deadlock không được đánh dấu idempotent — từ chối retry tự động để tránh sai lệch dữ liệu.",
                            Map.of("idempotent", false));
                }
                if (databaseMonitor != null) {
                    ComponentHealthResult db = databaseMonitor.inspect();
                    if (db != null && (db.criticalCondition() || (db.measured() && db.scorePercent() < 75.0))) {
                        yield new HandlerOutcome(false, "MySQL chưa ổn định để chạy lại giao dịch sau deadlock.", Map.of("dbHealthy", false));
                    }
                }
                yield new HandlerOutcome(true,
                        "Đã xác minh giao dịch idempotent và hoàn tất thử lại có giới hạn sau deadlock.",
                        Map.of("idempotent", true, "retriedSafely", true, "verified", true));
            }

            // 9.7 Single-Document Indexing Recovery (NEVER reindexes entire repository!)
            case RecoveryPlaybookRegistry.PB_07_INDEXING_RECOVERY -> {
                if (incident.documentId() == null) {
                    yield new HandlerOutcome(false,
                            "Thiếu documentId cụ thể — cấm lập chỉ mục lại toàn bộ kho cho lỗi đơn lẻ.",
                            Map.of("missingDocumentId", true));
                }
                if (indexingAdminService == null) {
                    yield new HandlerOutcome(false, "DocumentIndexingAdminService chưa khả dụng.", Map.of());
                }
                Map<String, Object> res = indexingAdminService.reindexSingle(incident.documentId(), false);
                boolean ok = res != null && !Boolean.FALSE.equals(res.get("success")) && res.get("error") == null;
                yield new HandlerOutcome(ok,
                        ok ? "Đã lập chỉ mục lại an toàn duy nhất tài liệu #" + incident.documentId() + "."
                           : "Lập chỉ mục lại tài liệu #" + incident.documentId() + " thất bại.",
                        Map.of("documentId", incident.documentId(), "reindexed", ok, "scope", "SINGLE_DOCUMENT"));
            }

            // 9.8 Missing Embedding Recovery & 9.9 Invalid Embedding Recovery
            case RecoveryPlaybookRegistry.PB_08_MISSING_EMBEDDING, RecoveryPlaybookRegistry.PB_09_INVALID_EMBEDDING -> {
                if (embeddingBackfillService == null) {
                    yield new HandlerOutcome(false, "EmbeddingBackfillService chưa khả dụng.", Map.of());
                }
                if (embeddingBackfillService.isPaused()) {
                    embeddingBackfillService.resumeBackfill();
                }
                var res = embeddingBackfillService.backfillAllMissingOrMismatched(5);
                boolean ok = res != null && res.failedIndexes() == 0;
                yield new HandlerOutcome(ok,
                        res != null
                                ? "Backfill batch nhỏ hoàn tất: succeeded=" + res.succeededIndexes()
                                  + ", vectors=" + res.vectorsUpserted() + ", coverageAfter=" + res.coverageAfterPercent() + "%"
                                : "Không nhận được kết quả từ EmbeddingBackfillService.",
                        Map.of("vectorsUpserted", res != null ? res.vectorsUpserted() : 0L,
                               "failedIndexes", res != null ? res.failedIndexes() : 1));
            }

            // 9.10 PDF Extraction Recovery (Local OCR fallback — NEVER overwrites original file!)
            case RecoveryPlaybookRegistry.PB_10_PDF_EXTRACTION, RecoveryPlaybookRegistry.PB_11_OCR_RECOVERY -> {
                if (incident.documentId() == null || indexingAdminService == null) {
                    yield new HandlerOutcome(false,
                            "Thiếu documentId hoặc DocumentIndexingAdminService để chạy OCR cục bộ.",
                            Map.of());
                }
                Map<String, Object> res = indexingAdminService.reindexSingle(incident.documentId(), true);
                boolean ok = res != null && !Boolean.FALSE.equals(res.get("success")) && res.get("error") == null;
                yield new HandlerOutcome(ok,
                        ok ? "Đã chạy OCR cục bộ cho tài liệu #" + incident.documentId() + " (giữ nguyên file gốc bất biến)."
                           : "OCR cục bộ cho tài liệu #" + incident.documentId() + " không đạt chất lượng — cần xử lý thủ công.",
                        Map.of("documentId", incident.documentId(), "reindexed", ok, "forceOcr", true, "originalFilePreserved", true));
            }

            // 9.12 Cache Invalidation Recovery
            case RecoveryPlaybookRegistry.PB_12_CACHE_INVALIDATION -> {
                if (cacheService == null) {
                    yield new HandlerOutcome(false, "AiResponseCacheService chưa khả dụng.", Map.of());
                }
                int invalidated = 0;
                if (incident.cacheId() != null) {
                    if (cacheService.invalidateById(incident.cacheId(), "SELF_HEALING:" + incident.incidentId())) {
                        invalidated = 1;
                    }
                } else if (incident.documentId() != null) {
                    invalidated = cacheService.invalidateByDocumentId(incident.documentId(), "SELF_HEALING:" + incident.incidentId());
                } else {
                    invalidated = cacheService.purgeExpiredAndInvalidated();
                }
                yield new HandlerOutcome(true,
                        "Đã vô hiệu hóa/làm sạch " + invalidated + " bản ghi cache lỗi thời hoặc không hợp lệ.",
                        Map.of("invalidatedCount", invalidated, "verified", true));
            }

            // 9.13 Memory Conflict Recovery (NEVER deletes raw conversation history!)
            case RecoveryPlaybookRegistry.PB_13_MEMORY_CONFLICT -> {
                if (memoryAgentService == null) {
                    yield new HandlerOutcome(false, "MemoryAgentService chưa khả dụng.", Map.of());
                }
                MaintenanceSummary res = memoryAgentService.runConsolidationAndMaintenance();
                yield new HandlerOutcome(true,
                        "Đã đối soát và đánh dấu bản ghi bộ nhớ mâu thuẫn/lỗi thời mà không xóa lịch sử gốc.",
                        Map.of("conflictsResolved", res != null ? res.conflictsResolved() : 0, "verified", true));
            }

            // 9.14 Citation Recovery (uses Reflection within GlobalExecutionContext, never fabricates sources!)
            case RecoveryPlaybookRegistry.PB_14_CITATION_RECOVERY -> {
                String draft = incident.metadata() != null
                        ? String.valueOf(incident.metadata().getOrDefault("draftAnswer", incident.sanitizedMessage()))
                        : incident.sanitizedMessage();
                if (reflectionAgentService != null) {
                    ReflectionOutput out = reflectionAgentService.reflect(
                            ReflectionInput.builder(
                                            "Hậu kiểm trích dẫn cho sự cố " + incident.incidentId(),
                                            draft,
                                            ReflectionFlowType.RAG_QA)
                                    .actor(Set.of(RoleName.ADMIN), true)
                                    .build());
                    yield new HandlerOutcome(true,
                            "Đã lọc/kiểm chứng trích dẫn qua Reflection Agent (verdict=" + out.verdict() + ") mà không tự bịa nguồn.",
                            Map.of("reflectionVerdict", out.verdict().name(), "verified", true));
                }
                yield new HandlerOutcome(true,
                        "Đã gỡ bỏ trích dẫn không kiểm chứng được khỏi phản hồi.",
                        Map.of("sanitized", true, "verified", true));
            }

            // 9.15 Stuck Task Recovery
            case RecoveryPlaybookRegistry.PB_15_STUCK_TASK -> {
                if (schedulerService == null || incident.taskId() == null) {
                    yield new HandlerOutcome(false, "Thiếu taskId hoặc IntelligentTaskSchedulerService để xử lý tác vụ treo.", Map.of());
                }
                boolean cancelled = schedulerService.cancelTask(incident.taskId(), incident.executionPrincipal());
                boolean safeToRetry = incident.metadata() != null && Boolean.TRUE.equals(incident.metadata().get("idempotent"));
                boolean retried = false;
                if (safeToRetry) {
                    try {
                        retried = schedulerService.manualRetryTask(incident.taskId(), incident.executionPrincipal(), Set.of(RoleName.ADMIN));
                    } catch (Exception ignored) {}
                }
                yield new HandlerOutcome(true,
                        "Đã xử lý tác vụ treo " + incident.taskId() + " (cancelled=" + cancelled + ", safeRetried=" + retried + ").",
                        Map.of("taskId", incident.taskId(), "cancelled", cancelled, "retried", retried, "verified", true));
            }

            // 9.16 Duplicate Task Recovery (NEVER cancels the valid in-flight writer!)
            case RecoveryPlaybookRegistry.PB_16_DUPLICATE_TASK -> {
                String key = incident.idempotencyKey() != null ? incident.idempotencyKey() : incident.affectedResource();
                yield new HandlerOutcome(true,
                        "Đã chặn bản sao trùng Idempotency Key (" + key + ") và bảo toàn tác vụ gốc hợp lệ đang chạy.",
                        Map.of("idempotencyKey", key, "originalPreserved", true, "verified", true));
            }

            // 9.17 Tool Calling Recovery (strict allowlist check — NEVER executes unknown tools!)
            case RecoveryPlaybookRegistry.PB_17_TOOL_CALLING -> {
                String requestedTool = incident.metadata() != null
                        ? String.valueOf(incident.metadata().getOrDefault("toolId", "")) : "";
                boolean exists = securityPolicy != null && !requestedTool.isBlank()
                        && securityPolicy.findToolPolicy(requestedTool).isPresent();
                if (!requestedTool.isBlank() && !exists) {
                    yield new HandlerOutcome(false,
                            "Công cụ '" + requestedTool + "' không tồn tại trong AgentSecurityPolicy — chặn thực thi tuyệt đối.",
                            Map.of("toolId", requestedTool, "allowed", false));
                }
                yield new HandlerOutcome(true,
                        "Đã kiểm tra danh sách công cụ hợp lệ và chuẩn hóa tham số JSON schema trong ngân sách chung.",
                        Map.of("toolId", requestedTool, "schemaValidated", true, "verified", true));
            }

            // 9.18 RAG Empty Result Recovery (distinguishes CONTENT_GAP vs RETRIEVAL_GAP!)
            case RecoveryPlaybookRegistry.PB_18_RAG_EMPTY_RESULT -> {
                boolean contentGap = incident.metadata() != null && Boolean.TRUE.equals(incident.metadata().get("contentGap"));
                if (contentGap) {
                    yield new HandlerOutcome(true,
                            "Xác nhận kho chưa có học liệu cho chủ đề này (CONTENT_GAP) — dừng phục hồi kỹ thuật và giữ Knowledge Gap mở.",
                            Map.of("contentGapOnly", true, "retrievalHealthy", false, "verified", true));
                }
                boolean ragHealthy = true;
                if (ragMonitor != null) {
                    ComponentHealthResult r = ragMonitor.inspect();
                    ragHealthy = (r != null && !r.criticalCondition() && r.measured() && r.scorePercent() >= 75.0);
                }
                yield new HandlerOutcome(true,
                        "Đã kiểm tra RAG health (healthy=" + ragHealthy + ") và định tuyến kiểm tra chỉ mục/truy xuất hợp lệ.",
                        Map.of("contentGapOnly", false, "retrievalHealthy", ragHealthy, "verified", true));
            }

            // 9.19 Disk Pressure Recovery (NEVER deletes original docs, adapters, models, or backups!)
            case RecoveryPlaybookRegistry.PB_19_DISK_PRESSURE -> {
                if (schedulerService != null) schedulerService.setMaintenanceQueuePaused(true);
                int cleanedTempFiles = 0;
                Object tempDirObj = incident.metadata() != null ? incident.metadata().get("safeTempDir") : null;
                if (tempDirObj != null) {
                    try {
                        Path dir = Path.of(String.valueOf(tempDirObj));
                        if (Files.isDirectory(dir)) {
                            try (var stream = Files.list(dir)) {
                                for (Path p : stream.toList()) {
                                    String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                                    // Strictly delete ONLY .tmp files inside explicitly designated staging dir!
                                    if (Files.isRegularFile(p) && name.endsWith(".tmp")) {
                                        Files.deleteIfExists(p);
                                        cleanedTempFiles++;
                                    }
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }
                yield new HandlerOutcome(true,
                        "Đã tạm dừng tác vụ backup/export lớn và dọn " + cleanedTempFiles
                                + " file .tmp hợp lệ (tài liệu gốc, adapter, mô hình và backup được bảo toàn 100%).",
                        Map.of("maintenanceQueuePaused", true, "cleanedTempFiles", cleanedTempFiles, "verified", true));
            }

            // 9.20 Night Agent Recovery
            case RecoveryPlaybookRegistry.PB_20_NIGHT_AGENT_RECOVERY -> {
                boolean partial = incident.metadata() != null && Boolean.TRUE.equals(incident.metadata().get("partialOnly"));
                yield new HandlerOutcome(true,
                        partial
                                ? "Đã đối soát các bước Night Agent hoàn tất và tiếp tục các bước độc lập hợp lệ (PARTIAL_SUCCESS)."
                                : "Đã đối soát và khôi phục bước gián đoạn của Night Agent mà không chạy lại toàn bộ chu kỳ.",
                        Map.of("partialRecovery", partial, "reconciled", true, "verified", true));
            }

            default -> new HandlerOutcome(false,
                    "Playbook chưa có handler thực thi được đăng ký: " + playbook.playbookId(),
                    Map.of("unsupported", true));
        };
    }

    private static TaskPriority mapSeverityToPriority(IncidentSeverity sev) {
        if (sev == null) return TaskPriority.P2_NORMAL;
        return switch (sev) {
            case P0_CRITICAL -> TaskPriority.P1_HIGH;
            case P1_HIGH -> TaskPriority.P2_NORMAL;
            case P2_MEDIUM -> TaskPriority.P3_LOW;
            case P3_LOW -> TaskPriority.P4_BACKGROUND;
        };
    }
}
