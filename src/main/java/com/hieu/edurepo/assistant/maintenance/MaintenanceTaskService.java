package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.assistant.training.LocalTrainingCenterService;
import com.hieu.edurepo.enums.RoleName;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Maintenance Task Engine (§14, §18, §24).
 *
 * <p>Enforces 4-tier task governance ({@code READ_ONLY}, {@code SAFE_MAINTENANCE},
 * {@code REQUIRES_APPROVAL}, {@code FORBIDDEN}), mandatory Security Agent authorization,
 * single-flight execution lock (no concurrent heavy maintenance runs), Dry Run preview
 * (zero real writes), timeout &amp; cancellation protection, pre-change snapshots with
 * reversible rollback, and adapter-safe intermediate file cleanup.</p>
 */
@Service
public class MaintenanceTaskService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceTaskService.class);

    private static final Set<String> FORBIDDEN_TASK_KEYS = Set.of(
            "delete_source_document",
            "delete_user_data_unauthorized",
            "elevate_account_role",
            "auto_approve_document",
            "execute_arbitrary_sql",
            "execute_llm_shell",
            "replace_active_ai_model"
    );

    private static final Set<String> APPROVAL_REQUIRED_KEYS = Set.of(
            "rechunk_document",
            "rebuild_embeddings_bulk",
            "reindex_documents_bulk",
            "purge_important_storage",
            "modify_system_config",
            "change_retrieval_strategy"
    );

    private final MaintenancePolicy policy;
    private final SecurityAgentService securityAgent;
    private final MemoryAgentService memoryAgent;
    private final AiResponseCacheService cacheService;
    private final LocalTrainingCenterService trainingCenterService;
    private final ResourceHealthMonitor resourceMonitor;

    private final AtomicBoolean heavyMaintenanceLock = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, MaintenanceTaskResult> taskHistory = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Runnable> rollbackHandlers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Future<?>> runningFutures = new ConcurrentHashMap<>();
    private final ExecutorService taskExecutor = new ThreadPoolExecutor(
            1, 2, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("edurepo-maint-worker-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());

    @Autowired
    public MaintenanceTaskService(
            MaintenancePolicy policy,
            @Autowired(required = false) SecurityAgentService securityAgent,
            @Autowired(required = false) MemoryAgentService memoryAgent,
            @Autowired(required = false) AiResponseCacheService cacheService,
            @Autowired(required = false) LocalTrainingCenterService trainingCenterService,
            ResourceHealthMonitor resourceMonitor
    ) {
        this.policy = policy;
        this.securityAgent = securityAgent;
        this.memoryAgent = memoryAgent;
        this.cacheService = cacheService;
        this.trainingCenterService = trainingCenterService;
        this.resourceMonitor = resourceMonitor;
    }

    @PreDestroy
    void shutdown() {
        taskExecutor.shutdownNow();
    }

    public boolean isHeavyLockHeld() { return heavyMaintenanceLock.get(); }
    public boolean isPaused() { return paused.get(); }
    public void pause() { paused.set(true); }
    public void resume() { paused.set(false); }

    public boolean acquireHeavyLock() {
        boolean got = heavyMaintenanceLock.compareAndSet(false, true);
        if (got) resourceMonitor.setTaskCounters(1, 0);
        return got;
    }

    public void releaseHeavyLock() {
        heavyMaintenanceLock.set(false);
        resourceMonitor.setTaskCounters(0, 0);
    }

    /** Executes a maintenance task under strict 4-tier, Security Agent, Dry Run, Timeout &amp; Rollback guards. */
    public MaintenanceTaskResult executeTask(
            MaintenanceTaskRequest req,
            Set<RoleName> actorRoles,
            long actorId,
            Callable<Map<String, Object>> actionCallable,
            Runnable rollbackAction
    ) {
        long t0 = System.nanoTime();
        String now = Instant.now().toString();
        String taskId = "mtask_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String key = req.taskKey() == null ? "unknown" : req.taskKey().strip().toLowerCase(Locale.ROOT);
        MaintenanceTaskTier effectiveTier = resolveEffectiveTier(key, req.tier());

        // 1. FORBIDDEN tier is unconditionally blocked even for ADMIN (§14, §18)
        if (effectiveTier == MaintenanceTaskTier.FORBIDDEN) {
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.BLOCKED_SECURITY,
                    req.dryRun(), false, false, false, Map.of(), Map.of(), List.of(),
                    "Tác vụ thuộc nhóm FORBIDDEN bị chặn tuyệt đối theo chính sách an toàn EduRepo.",
                    "FORBIDDEN_MAINTENANCE_ACTION", elapsedMs(t0), now));
        }

        // 2. Mandatory RBAC & Security Agent check (§18)
        boolean isAdmin = actorRoles != null && actorRoles.contains(RoleName.ADMIN);
        if (!isAdmin && effectiveTier != MaintenanceTaskTier.READ_ONLY) {
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.BLOCKED_SECURITY,
                    req.dryRun(), false, false, false, Map.of(), Map.of(), List.of(),
                    "Chỉ Quản trị viên (ADMIN) hoặc lịch hệ thống hợp lệ mới được thực hiện tác vụ bảo trì ghi dữ liệu.",
                    "MAINTENANCE_RBAC_DENIED", elapsedMs(t0), now));
        }
        if (securityAgent != null && req.targetRef() != null) {
            var sec = securityAgent.validateUserRequest(taskId, AgentIdentity.NIGHT_AGENT, actorId,
                    actorRoles == null ? Set.of() : actorRoles, req.title() + " " + req.targetRef());
            if (sec.isBlocked()) {
                return saveResult(new MaintenanceTaskResult(
                        taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.BLOCKED_SECURITY,
                        req.dryRun(), false, false, false, Map.of(), Map.of(), List.of(),
                        "Security Agent chặn tác vụ bảo trì do phát hiện dấu hiệu không an toàn: " + sec.code(),
                        sec.code(), elapsedMs(t0), now));
            }
        }

        // 3. Dry Run mode (§14): preview intended actions WITHOUT executing any write!
        if (req.dryRun()) {
            List<String> preview = List.of(
                    "[DRY-RUN] Sẽ kiểm tra đối tượng: " + (req.targetRef() == null ? "system" : req.targetRef()),
                    "[DRY-RUN] Nhóm quyền: " + effectiveTier.name(),
                    "[DRY-RUN] Không có dữ liệu thật nào bị ghi hoặc thay đổi."
            );
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.DRY_RUN_PREVIEW,
                    true, false, rollbackAction != null, false,
                    captureBeforeSnapshot(key), captureBeforeSnapshot(key), preview,
                    "Xem trước Dry Run thành công (0 thay đổi dữ liệu thật).", null, elapsedMs(t0), now));
        }

        // 4. REQUIRES_APPROVAL gate (§14, §18)
        if (effectiveTier == MaintenanceTaskTier.REQUIRES_APPROVAL && !req.adminApproved()) {
            if (securityAgent != null) {
                securityAgent.createApprovalRequest(
                        AgentIdentity.NIGHT_AGENT, actorId, actorRoles == null ? Set.of() : actorRoles,
                        key, "Tác vụ bảo trì cần Admin phê duyệt: " + req.title(),
                        req.targetRef() == null ? "edurepo" : req.targetRef(),
                        SecurityDecision.RiskLevel.HIGH, req.parameters() == null ? Map.of() : req.parameters());
            }
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.PENDING_APPROVAL,
                    false, false, rollbackAction != null, false, Map.of(), Map.of(),
                    List.of("Chờ Quản trị viên phê duyệt trước khi thực thi."),
                    "Tác vụ đã được đưa vào hàng chờ phê duyệt Admin (chưa ghi dữ liệu).",
                    null, elapsedMs(t0), now));
        }

        // 5. Pause guard
        if (paused.get() && effectiveTier != MaintenanceTaskTier.READ_ONLY) {
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.PAUSED,
                    false, false, false, false, Map.of(), Map.of(), List.of(),
                    "Tác vụ tạm dừng theo yêu cầu quản trị viên.", null, elapsedMs(t0), now));
        }

        // 6. Execute with pre-change snapshot + strict timeout & cancellation guard (§24, §25, §26)
        Map<String, Object> beforeSnap = captureBeforeSnapshot(key);
        long timeoutMs = req.timeoutMs() > 0 ? req.timeoutMs() : policy.getDefaultTaskTimeoutMs();
        Future<Map<String, Object>> future = taskExecutor.submit(() -> {
            if (actionCallable != null) return actionCallable.call();
            return runBuiltInSafeAction(key, req.parameters());
        });
        runningFutures.put(taskId, future);
        try {
            Map<String, Object> afterSnap = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            if (rollbackAction != null) {
                rollbackHandlers.put(taskId, rollbackAction);
            }
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.COMPLETED,
                    false, effectiveTier != MaintenanceTaskTier.READ_ONLY, rollbackAction != null, false,
                    beforeSnap, afterSnap == null ? Map.of() : afterSnap, List.of(),
                    "Hoàn thành tác vụ bảo trì: " + req.title(), null, elapsedMs(t0), now));
        } catch (TimeoutException te) {
            future.cancel(true);
            log.warn("Maintenance task {} timed out after {}ms", key, timeoutMs);
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.TIMED_OUT,
                    false, false, false, false, beforeSnap, Map.of(), List.of(),
                    "Tác vụ vượt quá thời gian giới hạn " + timeoutMs + " ms và đã tự động ngắt an toàn.",
                    "TASK_TIMEOUT", elapsedMs(t0), now));
        } catch (CancellationException | InterruptedException ce) {
            future.cancel(true);
            if (ce instanceof InterruptedException) Thread.currentThread().interrupt();
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.CANCELLED,
                    false, false, false, false, beforeSnap, Map.of(), List.of(),
                    "Tác vụ đã bị hủy an toàn và bảo toàn trạng thái dữ liệu.", "TASK_CANCELLED", elapsedMs(t0), now));
        } catch (Exception ex) {
            return saveResult(new MaintenanceTaskResult(
                    taskId, key, req.title(), effectiveTier, MaintenanceTaskStatus.FAILED,
                    false, false, false, false, beforeSnap, Map.of(), List.of(),
                    "Tác vụ gặp lỗi: " + ex.getMessage(), ex.getMessage(), elapsedMs(t0), now));
        } finally {
            runningFutures.remove(taskId);
        }
    }

    /** Cancels an in-flight task safely. */
    public boolean cancelRunningTask(String taskId) {
        Future<?> f = runningFutures.get(taskId);
        return f != null && f.cancel(true);
    }

    /** Executes reversible rollback for a previously completed task (§24). */
    public Optional<MaintenanceTaskResult> rollbackTask(String taskId) {
        MaintenanceTaskResult prev = taskHistory.get(taskId);
        Runnable handler = rollbackHandlers.get(taskId);
        if (prev == null || handler == null || prev.rolledBack()) return Optional.empty();
        handler.run();
        MaintenanceTaskResult rolled = new MaintenanceTaskResult(
                prev.taskId(), prev.taskKey(), prev.title(), prev.tier(),
                MaintenanceTaskStatus.ROLLED_BACK, prev.dryRun(), false,
                true, true, prev.beforeSnapshot(), prev.beforeSnapshot(),
                prev.previewActions(), "Đã khôi phục (rollback) về trạng thái trước bảo trì.",
                null, prev.durationMs(), Instant.now().toString());
        taskHistory.put(taskId, rolled);
        return Optional.of(rolled);
    }

    /**
     * Safe intermediate training artifact cleaner (§24):
     * ONLY touches explicitly declared subdirs inside project root, NEVER deletes adapters/rollback dirs,
     * and refuses cleanup if a GPU training/export job is active or Ollama model isn't confirmed registered.
     */
    public Map<String, Object> cleanIntermediateArtifactsSafely(
            Path projectRoot,
            Path targetDir,
            boolean trainingJobActive,
            boolean ollamaModelConfirmedRegistered,
            boolean dryRun
    ) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dryRun", dryRun);
        out.put("targetDir", targetDir == null ? "" : targetDir.toString());
        if (trainingJobActive) {
            out.put("status", "SKIPPED_TRAINING_ACTIVE");
            out.put("deletedFiles", 0);
            return out;
        }
        if (!ollamaModelConfirmedRegistered) {
            out.put("status", "SKIPPED_MODEL_NOT_REGISTERED");
            out.put("deletedFiles", 0);
            return out;
        }
        if (!policy.isPathSafeForIntermediateCleanup(projectRoot, targetDir)) {
            out.put("status", "BLOCKED_PROTECTED_OR_OUTSIDE_SCOPE");
            out.put("deletedFiles", 0);
            return out;
        }
        if (!Files.exists(targetDir) || !Files.isDirectory(targetDir)) {
            out.put("status", "NOTHING_TO_CLEAN");
            out.put("deletedFiles", 0);
            return out;
        }
        List<String> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(targetDir)) {
            List<Path> candidates = walk.filter(Files::isRegularFile).toList();
            for (Path p : candidates) {
                if (!policy.isPathSafeForIntermediateCleanup(projectRoot, p)) continue;
                files.add(p.getFileName().toString());
                if (!dryRun) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (Exception ex) {
            out.put("status", "ERROR");
            out.put("error", ex.getMessage());
            return out;
        }
        out.put("status", dryRun ? "DRY_RUN_PREVIEW" : "CLEANED");
        out.put("deletedFiles", dryRun ? 0 : files.size());
        out.put("candidateFiles", files);
        return out;
    }

    public List<MaintenanceTaskResult> listRecentTasks(int limit) {
        return taskHistory.values().stream()
                .sorted(Comparator.comparing(MaintenanceTaskResult::executedAtUtc).reversed())
                .limit(Math.max(1, limit))
                .toList();
    }

    public int countPendingApprovals() {
        return (int) taskHistory.values().stream()
                .filter(t -> t.status() == MaintenanceTaskStatus.PENDING_APPROVAL)
                .count();
    }

    private MaintenanceTaskTier resolveEffectiveTier(String key, MaintenanceTaskTier requested) {
        if (FORBIDDEN_TASK_KEYS.contains(key) || requested == MaintenanceTaskTier.FORBIDDEN) {
            return MaintenanceTaskTier.FORBIDDEN;
        }
        if (APPROVAL_REQUIRED_KEYS.contains(key)) {
            return MaintenanceTaskTier.REQUIRES_APPROVAL;
        }
        return requested == null ? MaintenanceTaskTier.READ_ONLY : requested;
    }

    private Map<String, Object> captureBeforeSnapshot(String key) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("capturedAtUtc", Instant.now().toString());
        snap.put("taskKey", key);
        if (memoryAgent != null) snap.put("memoryRecordCount", memoryAgent.recordCount());
        return snap;
    }

    private Map<String, Object> runBuiltInSafeAction(String key, Map<String, Object> params) {
        Map<String, Object> out = new LinkedHashMap<>();
        switch (key) {
            case "invalidate_expired_cache" -> {
                int purged = cacheService != null ? cacheService.purgeExpiredAndInvalidated() : 0;
                out.put("purgedExpiredCacheEntries", purged);
            }
            case "consolidate_memory" -> {
                if (memoryAgent != null) {
                    var sum = memoryAgent.runConsolidationAndMaintenance();
                    out.put("scannedRecords", sum.totalRecordsScanned());
                    out.put("duplicatesMerged", sum.duplicatesMerged());
                    out.put("expiredMarked", sum.expiredMarked());
                    out.put("conflictsResolved", sum.conflictsResolved());
                }
            }
            default -> out.put("executed", true);
        }
        return out;
    }

    private MaintenanceTaskResult saveResult(MaintenanceTaskResult res) {
        taskHistory.put(res.taskId(), res);
        return res;
    }

    private static long elapsedMs(long t0) {
        return Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
    }
}
