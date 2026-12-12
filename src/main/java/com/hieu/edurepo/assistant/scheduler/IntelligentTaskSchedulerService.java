package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import com.hieu.edurepo.assistant.scheduler.GpuExecutionManager.GpuLease;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import com.hieu.edurepo.assistant.scheduler.TaskDependencyService.DependencyResolution;
import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import com.hieu.edurepo.assistant.security.agent.SecurityAgentService;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * EduRepo Agent 7.0 – Phase 06: Unified Intelligent Task Scheduler Service (§3–§28).
 *
 * <p>Centralized, bounded, RBAC-enforced, resource-aware, GPU-safe task orchestrator supporting:
 * 5 Priority Tiers (P0..P4) + FIFO + Priority Aging, User-First Scheduling, Adaptive Concurrency,
 * DAG Dependency &amp; Cycle Detection, Per-Dependency Circuit Breaker, Safe Transient Retry with
 * Exponential Backoff + Jitter, 5 Timeout Types, Cooperative Pause/Resume/Cancellation,
 * Idempotency Duplicate Prevention, Backpressure, Reflection Post-Verification, Memory Experience
 * Recording, Restart Interrupted-Task Detection, and Missed Night-Schedule Bounded Catch-Up.</p>
 */
@Service
public class IntelligentTaskSchedulerService {

    private static final Logger log = LoggerFactory.getLogger(IntelligentTaskSchedulerService.class);
    private static final int MAX_STORED_TASKS = 1200;

    @FunctionalInterface
    public interface TaskWork {
        String run(TaskExecutionContext ctx) throws Exception;
    }

    @FunctionalInterface
    public interface PrincipalRoleResolver {
        Set<RoleName> resolveCurrentRoles(long ownerId, Set<RoleName> submittedRoles);
    }

    private static final class ManagedTask {
        final long sequence;
        volatile AgentTaskRecord record;
        final TaskWork work;
        final Predicate<String> verifier;
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        final AtomicBoolean pauseRequested = new AtomicBoolean(false);
        volatile Future<?> runningFuture = null;
        volatile Instant nextEligibleAt = Instant.EPOCH;

        ManagedTask(long seq, AgentTaskRecord rec, TaskWork work, Predicate<String> verifier) {
            this.sequence = seq;
            this.record = rec;
            this.work = work;
            this.verifier = verifier;
        }
    }

    private final SchedulerProperties properties;
    private final SchedulerPolicy policy;
    private final GpuExecutionManager gpuManager;
    private final TaskDependencyService dependencyService;
    private final TaskCircuitBreakerService circuitBreakerService;
    private final TaskRetryAndTimeoutService retryTimeoutService;
    private final SchedulerMetricsService metricsService;
    private final ResourceHealthMonitor resourceMonitor;
    private final SecurityAgentService securityAgent;
    private final DataLeakageProtectionService dlpService;
    private final MemoryAgentService memoryAgent;
    private final AssistantProperties assistantProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    private final ConcurrentHashMap<String, ManagedTask> tasksById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> idempotencyIndex = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<TaskStateTransition>> stateHistory = new ConcurrentHashMap<>();
    private final List<MissedScheduleRecord> missedSchedules = Collections.synchronizedList(new ArrayList<>());

    private final EnumMap<TaskResourceClass, Semaphore> resourceSemaphores = new EnumMap<>(TaskResourceClass.class);
    private final AtomicLong sequenceGen = new AtomicLong(0);
    private final AtomicInteger activeInteractiveCount = new AtomicInteger(0);
    private final AtomicBoolean maintenanceQueuePaused = new AtomicBoolean(false);
    private final AtomicBoolean backgroundIntakePaused = new AtomicBoolean(false);
    private volatile PrincipalRoleResolver roleResolver = (ownerId, submitted) -> submitted;

    private final ExecutorService workerPool;

    @Autowired
    public IntelligentTaskSchedulerService(
            SchedulerProperties properties,
            SchedulerPolicy policy,
            GpuExecutionManager gpuManager,
            TaskDependencyService dependencyService,
            TaskCircuitBreakerService circuitBreakerService,
            TaskRetryAndTimeoutService retryTimeoutService,
            SchedulerMetricsService metricsService,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            @Autowired(required = false) SecurityAgentService securityAgent,
            @Autowired(required = false) DataLeakageProtectionService dlpService,
            @Autowired(required = false) MemoryAgentService memoryAgent,
            @Autowired(required = false) AssistantProperties assistantProperties,
            ObjectMapper objectMapper
    ) {
        this(properties, policy, gpuManager, dependencyService, circuitBreakerService, retryTimeoutService,
                metricsService, resourceMonitor, securityAgent, dlpService, memoryAgent, assistantProperties,
                objectMapper, Clock.systemUTC());
    }

    public IntelligentTaskSchedulerService(
            SchedulerProperties properties,
            SchedulerPolicy policy,
            GpuExecutionManager gpuManager,
            TaskDependencyService dependencyService,
            TaskCircuitBreakerService circuitBreakerService,
            TaskRetryAndTimeoutService retryTimeoutService,
            SchedulerMetricsService metricsService,
            ResourceHealthMonitor resourceMonitor,
            SecurityAgentService securityAgent,
            DataLeakageProtectionService dlpService,
            MemoryAgentService memoryAgent,
            AssistantProperties assistantProperties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.properties = properties;
        this.policy = policy;
        this.gpuManager = gpuManager;
        this.dependencyService = dependencyService;
        this.circuitBreakerService = circuitBreakerService;
        this.retryTimeoutService = retryTimeoutService;
        this.metricsService = metricsService;
        this.resourceMonitor = resourceMonitor;
        this.securityAgent = securityAgent;
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
        this.memoryAgent = memoryAgent;
        this.assistantProperties = assistantProperties;
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;

        resourceSemaphores.put(TaskResourceClass.CPU_LIGHT, new Semaphore(properties.getMaxCpuLightConcurrency(), true));
        resourceSemaphores.put(TaskResourceClass.CPU_HEAVY, new Semaphore(properties.getMaxCpuHeavyConcurrency(), true));
        resourceSemaphores.put(TaskResourceClass.EMBEDDING_WORKLOAD, new Semaphore(properties.getMaxEmbeddingConcurrency(), true));
        resourceSemaphores.put(TaskResourceClass.DISK_HEAVY, new Semaphore(properties.getMaxDiskHeavyConcurrency(), true));

        int maxThreads = Math.max(4, properties.getMaxCpuLightConcurrency() + properties.getMaxCpuHeavyConcurrency()
                + properties.getMaxLlmConcurrency() + properties.getMaxEmbeddingConcurrency() + 2);
        this.workerPool = new ThreadPoolExecutor(
                2, maxThreads, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(Math.max(32, properties.getMaxQueueSize())),
                Thread.ofPlatform().daemon().name("edurepo-sched-worker-", 0).factory(),
                new ThreadPoolExecutor.AbortPolicy());

        loadPersistedStateAndMarkInterrupted();
    }

    @PreDestroy
    public void shutdown() {
        workerPool.shutdownNow();
        try {
            workerPool.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    public void setRoleResolver(PrincipalRoleResolver resolver) {
        if (resolver != null) this.roleResolver = resolver;
    }

    public void setMaintenanceQueuePaused(boolean paused) { this.maintenanceQueuePaused.set(paused); }
    public boolean isMaintenanceQueuePaused() { return maintenanceQueuePaused.get(); }
    public void setBackgroundIntakePaused(boolean paused) { this.backgroundIntakePaused.set(paused); }
    public boolean isBackgroundIntakePaused() { return backgroundIntakePaused.get(); }

    /** Interactive user chatbot activity hooks for User-First Scheduling (§11). */
    public void beginInteractiveUserActivity() { activeInteractiveCount.incrementAndGet(); }
    public void endInteractiveUserActivity() { activeInteractiveCount.updateAndGet(v -> Math.max(0, v - 1)); }
    public boolean isInteractiveUserActive() { return activeInteractiveCount.get() > 0; }

    /**
     * Submits a standardized Agent Task with full §4 validation, DLP secret check, Security Agent RBAC,
     * Idempotency duplicate prevention, Backpressure limits, and DAG cycle validation.
     */
    public AgentTaskRecord submitTask(AgentTaskSubmission sub, TaskWork work, Predicate<String> verifier) {
        if (!properties.isEnabled()) {
            throw new IllegalStateException("SCHEDULER_DISABLED: Intelligent Task Scheduler đang tắt theo cấu hình.");
        }
        if (sub == null || sub.taskName() == null || sub.taskName().isBlank()) {
            throw new IllegalArgumentException("INVALID_TASK: Thiếu tên nhiệm vụ.");
        }
        if (!policy.isAllowedTaskType(sub.taskType())) {
            throw new IllegalArgumentException("INVALID_TASK_TYPE: Loại nhiệm vụ không nằm trong danh sách được cấp quyền (" + sub.taskType() + ").");
        }
        if (sub.executionPrincipal() == null || sub.executionPrincipal().isBlank()) {
            throw new IllegalArgumentException("INVALID_PRINCIPAL: Nhiệm vụ bắt buộc phải có Execution Principal rõ ràng.");
        }
        // §4: Never store passwords, OTP, tokens or secrets in task metadata/payload!
        String inspectText = sub.taskName() + " " + (sub.safeMetadata() == null ? "" : sub.safeMetadata().toString());
        var dlp = dlpService.inspectAndRedact(inspectText, false);
        if (dlp.leakDetected()) {
            throw new SecurityException("TASK_PAYLOAD_SECRET_BLOCKED: Không được lưu mật khẩu, OTP hoặc token trong Task Payload.");
        }

        // Security Agent validation on task creation (§24)
        Set<RoleName> effectiveRoles = roleResolver.resolveCurrentRoles(sub.ownerId(),
                sub.principalRoles() == null ? Set.of() : sub.principalRoles());
        if (securityAgent != null) {
            var sec = securityAgent.validateUserRequest(
                    sub.requestId() == null ? "sched-create" : sub.requestId(),
                    sub.agentType() == null ? AgentIdentity.CHAT_AGENT : sub.agentType(),
                    sub.ownerId(), effectiveRoles, sub.taskName());
            if (sec.isBlocked()) {
                throw new SecurityException("SCHEDULER_SECURITY_DENIED: " + sec.code());
            }
        }

        // §5: Backend determines priority (users/LLMs can NEVER self-set P0_CRITICAL)
        TaskPriority resolvedPrio = policy.resolveAuthorizedPriority(
                sub.taskType(), sub.requestedPriority(), effectiveRoles, sub.agentType());

        // Pause background intake guard (§16)
        if (backgroundIntakePaused.get() && resolvedPrio.rank() >= TaskPriority.P3_LOW.rank()) {
            throw new RejectedExecutionException("BACKGROUND_INTAKE_PAUSED: Hệ thống đang tạm dừng tiếp nhận tác vụ nền.");
        }

        // §17: Idempotency / Duplicate task prevention
        if (sub.idempotencyKey() != null && !sub.idempotencyKey().isBlank()) {
            String existingId = idempotencyIndex.get(sub.idempotencyKey().strip());
            if (existingId != null) {
                ManagedTask existing = tasksById.get(existingId);
                if (existing != null && existing.record.executionStatus() != TaskLifecycleStatus.FAILED
                        && existing.record.executionStatus() != TaskLifecycleStatus.CANCELLED
                        && existing.record.executionStatus() != TaskLifecycleStatus.TIMED_OUT) {
                    metricsService.recordDuplicatePrevented();
                    return existing.record;
                }
            }
        }

        // §19: Backpressure checks (separate interactive headroom for P0/P1 so background never blocks chatbot!)
        enforceBackpressure(sub.ownerId(), sub.agentType(), resolvedPrio);

        String now = clock.instant().toString();
        String taskId = "tsk_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        List<String> deps = sub.dependencyTaskIds() == null ? List.of() : List.copyOf(sub.dependencyTaskIds());
        // §13: DAG cycle detection BEFORE accepting task
        dependencyService.registerDependencies(taskId, deps);

        TaskResourceClass resClass = sub.resourceClass() == null ? TaskResourceClass.CPU_LIGHT : sub.resourceClass();
        Set<SchedulingPolicyType> pols = (sub.policies() == null || sub.policies().isEmpty())
                ? Set.of(SchedulingPolicyType.IMMEDIATE) : Set.copyOf(sub.policies());
        long execTimeout = retryTimeoutService.resolveExecutionTimeoutMs(sub.taskType(), sub.executionTimeoutMs());
        long queueTimeout = sub.queueTimeoutMs() > 0L ? sub.queueTimeoutMs() : 300_000L;
        int maxRetries = Math.max(0, Math.min(sub.maxRetries() > 0 ? sub.maxRetries() : properties.getMaxRetries(), properties.getMaxRetries()));

        AgentTaskRecord created = new AgentTaskRecord(
                taskId, sub.taskName().strip(), sub.taskType().strip().toUpperCase(Locale.ROOT),
                sub.agentType() == null ? AgentIdentity.CHAT_AGENT : sub.agentType(),
                sub.requestId(), sub.ownerId(), sub.executionPrincipal(), effectiveRoles,
                resolvedPrio, resolvedPrio, resClass, pols, sub.externalDependency(),
                sub.estimatedDurationMs() > 0 ? sub.estimatedDurationMs() : 1000L,
                now, sub.scheduledAtUtc() != null ? sub.scheduledAtUtc() : now, null, null,
                sub.deadlineUtc(), execTimeout, queueTimeout, 0, maxRetries, deps,
                null, // Progress starts NULL (UNMEASURABLE) — never fabricates fake % (§31)
                TaskLifecycleStatus.CREATED, sub.idempotencyKey(), CancellationState.NONE,
                null, null, null, null, sub.supportsCheckpoint(), sub.writeOperationWithUncertainSideEffect(),
                0L, 0L);

        ManagedTask mt = new ManagedTask(sequenceGen.incrementAndGet(), created,
                work != null ? work : ctx -> "OK", verifier);
        evictOldTerminalTasksIfNeeded();
        tasksById.put(taskId, mt);
        if (sub.idempotencyKey() != null && !sub.idempotencyKey().isBlank()) {
            idempotencyIndex.put(sub.idempotencyKey().strip(), taskId);
        }
        recordTransition(taskId, null, TaskLifecycleStatus.CREATED, "Task registered", sub.executionPrincipal());
        metricsService.recordSubmitted(created);

        // Determine initial non-CREATED state via strict State Machine (§12)
        if (pols.contains(SchedulingPolicyType.APPROVAL_REQUIRED) && !sub.adminApproved()) {
            transition(mt, TaskLifecycleStatus.WAITING_FOR_APPROVAL, "Chờ Quản trị viên phê duyệt.", "scheduler", null);
        } else if (!deps.isEmpty()) {
            transition(mt, TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES, "Chờ " + deps.size() + " nhiệm vụ phụ thuộc hoàn thành.", "scheduler", null);
        } else {
            transition(mt, TaskLifecycleStatus.QUEUED, "Đưa vào hàng đợi ưu tiên " + resolvedPrio.name(), "scheduler", null);
        }
        persistStateSafely();
        return mt.record;
    }

    /** Lightweight periodic dispatcher tick (no busy-wait: skips immediately when disabled or idle, Phase 06.5 BUG-10). */
    @org.springframework.scheduling.annotation.Scheduled(
            fixedDelayString = "${app.agent.scheduler.dispatch-interval-ms:2500}",
            initialDelayString = "15000")
    public void scheduledDispatchTick() {
        if (!properties.isEnabled()) return;
        boolean hasWork = tasksById.values().stream()
                .anyMatch(m -> !m.record.executionStatus().isTerminal() && m.record.executionStatus() != TaskLifecycleStatus.RUNNING);
        if (!hasWork) return;
        try {
            dispatchReadyTasks();
        } catch (Exception ex) {
            log.debug("Scheduled dispatch tick skipped: {}", ex.getMessage());
        }
    }

    /**
     * Dispatches all currently eligible tasks in strict (EffectivePriority, FIFO) order.
     * Returns the list of task IDs dispatched in this cycle.
     */
    public List<String> dispatchReadyTasks() {
        if (!properties.isEnabled()) return List.of();
        Instant now = clock.instant();
        Map<String, AgentTaskRecord> snapMap = snapshotRecords();
        ResourceSample latestRes = resourceMonitor != null ? resourceMonitor.getLatestSample().orElse(null) : null;
        boolean interactiveActive = isInteractiveUserActive();

        // 1. Evaluate dependencies & queue timeouts & priority aging
        List<ManagedTask> candidates = new ArrayList<>();
        for (ManagedTask mt : tasksById.values()) {
            AgentTaskRecord r = mt.record;
            if (r.executionStatus().isTerminal() || r.executionStatus() == TaskLifecycleStatus.RUNNING
                    || r.executionStatus() == TaskLifecycleStatus.PAUSED || r.executionStatus() == TaskLifecycleStatus.WAITING_FOR_APPROVAL) {
                continue;
            }
            if (now.isBefore(mt.nextEligibleAt)) continue;

            // Queue Timeout check (§15)
            try {
                long waitedMs = Duration.between(Instant.parse(r.createdAtUtc()), now).toMillis();
                if (r.queueTimeoutMs() > 0 && waitedMs > r.queueTimeoutMs()) {
                    transition(mt, TaskLifecycleStatus.TIMED_OUT, "QUEUE_TIMEOUT sau " + waitedMs + " ms chờ hàng đợi.", "scheduler", "QUEUE_TIMEOUT");
                    metricsService.recordTimedOut(mt.record);
                    propagateDependencyFailure(mt.record.taskId());
                    continue;
                }
            } catch (Exception ignored) {}

            // Dependency resolution check (§13)
            if (r.executionStatus() == TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES) {
                DependencyResolution dr = dependencyService.evaluateDependencies(r.taskId(), snapMap);
                if (dr == DependencyResolution.UPSTREAM_FAILED) {
                    transition(mt, TaskLifecycleStatus.SKIPPED, "Nhiệm vụ phụ thuộc phía trước đã thất bại/hủy.", "scheduler", "DEPENDENCY_FAILED");
                    propagateDependencyFailure(mt.record.taskId());
                    continue;
                } else if (dr == DependencyResolution.READY) {
                    transition(mt, TaskLifecycleStatus.QUEUED, "Tất cả nhiệm vụ phụ thuộc đã hoàn thành.", "scheduler", null);
                } else {
                    continue;
                }
            }

            // Refresh dynamic priority aging (§6)
            TaskPriority eff = policy.computeEffectivePriority(mt.record, now);
            if (eff != mt.record.effectivePriority()) {
                mt.record = withEffectivePriority(mt.record, eff);
            }

            if (mt.record.executionStatus() == TaskLifecycleStatus.QUEUED
                    || mt.record.executionStatus() == TaskLifecycleStatus.WAITING_FOR_RESOURCES
                    || mt.record.executionStatus() == TaskLifecycleStatus.RETRYING) {
                candidates.add(mt);
            }
        }

        // 2. Sort by (effectivePriority.rank(), FIFO sequence) (§5, §6)
        candidates.sort(Comparator.comparingInt((ManagedTask m) -> m.record.effectivePriority().rank())
                .thenComparingLong(m -> m.sequence));

        List<String> dispatched = new ArrayList<>();
        for (ManagedTask mt : candidates) {
            AgentTaskRecord r = mt.record;
            // Maintenance queue pause guard
            if (maintenanceQueuePaused.get() && r.effectivePriority().rank() >= TaskPriority.P3_LOW.rank()) {
                continue;
            }
            // Night-only policy guard (§21)
            if (r.policies().contains(SchedulingPolicyType.NIGHT_ONLY) && !isNightWindow(now)) {
                setDelayReason(mt, "NIGHT_ONLY: Chờ khung giờ bảo trì ban đêm.");
                continue;
            }
            // Idle-only policy guard (§21)
            if (r.policies().contains(SchedulingPolicyType.IDLE_ONLY) && interactiveActive) {
                setDelayReason(mt, "IDLE_ONLY: Chờ hệ thống ít người dùng.");
                continue;
            }
            // Circuit Breaker guard (§18)
            if (r.externalDependency() != null && !circuitBreakerService.allowExecution(r.externalDependency())) {
                transition(mt, TaskLifecycleStatus.WAITING_FOR_RESOURCES,
                        "CIRCUIT_BREAKER_OPEN: Dịch vụ " + r.externalDependency() + " đang tạm ngắt mạch bảo vệ.", "scheduler", null);
                metricsService.recordResourceDeferral();
                continue;
            }
            // Resource-Aware & User-First guard (§7, §11, §26)
            Optional<String> resBlock = policy.checkResourceEligibility(r.resourceClass(), r.effectivePriority(), latestRes, interactiveActive);
            if (resBlock.isPresent()) {
                transition(mt, TaskLifecycleStatus.WAITING_FOR_RESOURCES, resBlock.get(), "scheduler", null);
                metricsService.recordResourceDeferral();
                continue;
            }
            // Re-validate principal roles right before execution (§24: user role may have changed while waiting!)
            Set<RoleName> liveRoles = roleResolver.resolveCurrentRoles(r.ownerId(), r.principalRoles());
            if (r.priority() == TaskPriority.P0_CRITICAL && !liveRoles.contains(RoleName.ADMIN)) {
                transition(mt, TaskLifecycleStatus.FAILED, "SECURITY_DENIED: Quyền thực thi đã thay đổi trong lúc chờ.", "security", "SECURITY_ROLE_REVOKED");
                metricsService.recordFailed(mt.record);
                continue;
            }
            if (liveRoles.isEmpty() && r.ownerId() > 0) {
                transition(mt, TaskLifecycleStatus.FAILED, "SECURITY_DENIED: Người dùng đã bị thu hồi quyền trước khi thực thi.", "security", "SECURITY_ROLE_REVOKED");
                metricsService.recordFailed(mt.record);
                continue;
            }

            // Try acquire GPU or Resource-class permit non-blocking
            boolean needsGpu = r.resourceClass() == TaskResourceClass.GPU_INFERENCE
                    || r.resourceClass() == TaskResourceClass.GPU_TRAINING
                    || (r.resourceClass() == TaskResourceClass.EMBEDDING_WORKLOAD && properties.isEmbeddingUsesGpu());
            if (needsGpu) {
                if (gpuManager.isGpuBusy()) {
                    transition(mt, TaskLifecycleStatus.WAITING_FOR_RESOURCES, "GPU_BUSY: Chờ GPU RTX 2050 sẵn sàng.", "scheduler", null);
                    metricsService.recordResourceDeferral();
                    continue;
                }
            } else {
                Semaphore sem = resourceSemaphores.getOrDefault(r.resourceClass(), resourceSemaphores.get(TaskResourceClass.CPU_LIGHT));
                if (!sem.tryAcquire()) {
                    transition(mt, TaskLifecycleStatus.WAITING_FOR_RESOURCES, "CONCURRENCY_LIMIT: Đạt giới hạn đồng thời nhóm " + r.resourceClass(), "scheduler", null);
                    metricsService.recordResourceDeferral();
                    continue;
                }
                dispatchAsync(mt, null, sem);
                dispatched.add(r.taskId());
                continue;
            }

            // Acquire GPU lease for GPU task
            try {
                Optional<GpuLease> leaseOpt = gpuManager.tryAcquire(r.taskId(), r.agentType().name(), 5L);
                if (leaseOpt.isEmpty()) {
                    transition(mt, TaskLifecycleStatus.WAITING_FOR_RESOURCES, "GPU_BUSY: Không thể cấp GPU lease (đang bận hoặc đang huấn luyện).", "scheduler", null);
                    metricsService.recordResourceDeferral();
                    continue;
                }
                dispatchAsync(mt, leaseOpt.get(), null);
                dispatched.add(r.taskId());
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
        }
        return dispatched;
    }

    private void dispatchAsync(ManagedTask mt, GpuLease gpuLease, Semaphore cpuSem) {
        Instant startInstant = clock.instant();
        long waitedMs = 0L;
        try { waitedMs = Math.max(0L, Duration.between(Instant.parse(mt.record.createdAtUtc()), startInstant).toMillis()); } catch (Exception ignored) {}
        mt.record = withStartAndWait(mt.record, startInstant.toString(), waitedMs);
        transition(mt, TaskLifecycleStatus.RUNNING, "Bắt đầu thực thi trên worker pool.", "scheduler", null);

        boolean interactive = mt.record.effectivePriority() == TaskPriority.P1_HIGH || "CHAT_INFERENCE".equals(mt.record.taskType());
        if (interactive) beginInteractiveUserActivity();

        CompletableFuture<Void> executionFuture = CompletableFuture.runAsync(() -> {
            long t0 = System.nanoTime();
            // Worker thread owns GpuLease / cpuSem strictly inside try/finally so caller timeout NEVER releases GPU prematurely (§9)!
            try {
                TaskExecutionContext ctx = new TaskExecutionContext() {
                    @Override public String taskId() { return mt.record.taskId(); }
                    @Override public boolean isCancellationRequested() { return mt.cancelRequested.get() || Thread.currentThread().isInterrupted(); }
                    @Override public boolean isPauseRequested() { return mt.pauseRequested.get(); }
                    @Override public void checkCancelOrPause() throws InterruptedException {
                        if (isCancellationRequested()) throw new InterruptedException("TASK_CANCELLED_COOPERATIVELY");
                        if (isPauseRequested()) throw new InterruptedException("TASK_PAUSED_COOPERATIVELY");
                    }
                    @Override public void reportProgress(double percent) {
                        double clamped = Math.max(0.0, Math.min(100.0, Math.round(percent * 10.0) / 10.0));
                        synchronized (mt) {
                            if (!mt.record.executionStatus().isTerminal()) {
                                mt.record = withProgress(mt.record, clamped);
                            }
                        }
                    }
                    @Override public int recommendedBatchSize(int defaultBatch) {
                        ResourceSample s = resourceMonitor != null ? resourceMonitor.getLatestSample().orElse(null) : null;
                        return policy.computeAdaptiveBatchSize(defaultBatch, s, isInteractiveUserActive());
                    }
                };

                String resultRef = mt.work.run(ctx);
                long execMs = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);

                if (mt.record.executionStatus() == TaskLifecycleStatus.TIMED_OUT) {
                    return; // Timed out while finishing; do not overwrite TIMED_OUT status
                }
                if (mt.cancelRequested.get()) {
                    transition(mt, TaskLifecycleStatus.CANCELLED, "Đã hủy an toàn tại điểm kiểm tra.", "scheduler", null);
                    metricsService.recordCancelled(mt.record);
                    propagateDependencyFailure(mt.record.taskId());
                    return;
                }
                if (mt.pauseRequested.get()) {
                    transition(mt, TaskLifecycleStatus.PAUSED, "Đã tạm dừng an toàn tại điểm kiểm tra.", "scheduler", null);
                    return;
                }

                // §12, §23: VERIFYING step (Reflection / Post-condition verification before COMPLETED!)
                transition(mt, TaskLifecycleStatus.VERIFYING, "Đang kiểm chứng điều kiện hoàn thành.", "reflection", null);
                boolean verified = mt.verifier == null || mt.verifier.test(resultRef);
                if (!verified) {
                    transition(mt, TaskLifecycleStatus.FAILED, "REFLECTION_VERIFICATION_FAILED: Kết quả không đạt tiêu chí nghiệm thu.", "reflection", "VERIFICATION_FAILED");
                    mt.record = withExecDuration(mt.record, execMs, resultRef);
                    metricsService.recordFailed(mt.record);
                    propagateDependencyFailure(mt.record.taskId());
                    return;
                }

                if (mt.record.externalDependency() != null) {
                    circuitBreakerService.recordSuccess(mt.record.externalDependency());
                }
                mt.record = withExecDuration(mt.record, execMs, resultRef);
                transition(mt, TaskLifecycleStatus.COMPLETED, "Hoàn thành và đã kiểm chứng.", "scheduler", null);
                metricsService.recordCompleted(mt.record);
                recordExperienceToMemory(mt.record);
                persistStateSafely();
            } catch (InterruptedException ie) {
                if (mt.pauseRequested.get()) {
                    transition(mt, TaskLifecycleStatus.PAUSED, "Tạm dừng hợp tác tại điểm an toàn.", "scheduler", null);
                } else if (mt.record.executionStatus() != TaskLifecycleStatus.TIMED_OUT) {
                    transition(mt, TaskLifecycleStatus.CANCELLED, "Hủy hợp tác tại điểm an toàn.", "scheduler", null);
                    metricsService.recordCancelled(mt.record);
                    propagateDependencyFailure(mt.record.taskId());
                }
            } catch (Throwable ex) {
                long execMs = Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
                mt.record = withExecDuration(mt.record, execMs, null);
                if (mt.record.externalDependency() != null) {
                    circuitBreakerService.recordFailure(mt.record.externalDependency(), ex.getMessage());
                }
                handleExecutionFailure(mt, ex);
            } finally {
                if (gpuLease != null) gpuLease.close();
                if (cpuSem != null) cpuSem.release();
                if (interactive) endInteractiveUserActivity();
                mt.runningFuture = null;
            }
        }, workerPool);

        mt.runningFuture = executionFuture;

        // Bounded Execution Timeout watcher (§15) — NEVER releases GPU prematurely while worker still runs!
        long execTimeoutMs = mt.record.executionTimeoutMs();
        CompletableFuture.delayedExecutor(execTimeoutMs, TimeUnit.MILLISECONDS).execute(() -> {
            if (!executionFuture.isDone() && mt.record.executionStatus() == TaskLifecycleStatus.RUNNING) {
                mt.cancelRequested.set(true);
                executionFuture.cancel(true);
                transition(mt, TaskLifecycleStatus.TIMED_OUT,
                        "EXECUTION_TIMEOUT sau " + execTimeoutMs + " ms (chờ worker dừng an toàn trước khi trả GPU).",
                        "scheduler", "EXECUTION_TIMEOUT");
                metricsService.recordTimedOut(mt.record);
                propagateDependencyFailure(mt.record.taskId());
            }
        });
    }

    private void handleExecutionFailure(ManagedTask mt, Throwable ex) {
        TaskErrorCategory cat = retryTimeoutService.classifyError(ex, ex.getMessage());
        if (retryTimeoutService.isRetryable(mt.record, cat)) {
            int nextRetry = mt.record.retryCount() + 1;
            long delayMs = retryTimeoutService.computeBackoffMs(nextRetry);
            mt.record = withRetryIncrement(mt.record, nextRetry, cat.name(), ex.getMessage());
            mt.nextEligibleAt = clock.instant().plusMillis(delayMs);
            transition(mt, TaskLifecycleStatus.RETRYING,
                    "Lỗi tạm thời (" + cat + ") — thử lại lần " + nextRetry + " sau " + delayMs + " ms.", "scheduler", cat.name());
        } else {
            transition(mt, TaskLifecycleStatus.FAILED,
                    "Lỗi không thể tự thử lại (" + cat + "): " + ex.getMessage(), "scheduler", cat.name());
            metricsService.recordFailed(mt.record);
            propagateDependencyFailure(mt.record.taskId());
        }
        persistStateSafely();
    }

    // -------------------------------------------------------------------------
    // §16, §22, §30: Admin Operations (Pause, Resume, Cancel, Retry, Reprioritize, Catch-Up)
    // -------------------------------------------------------------------------

    public boolean pauseTask(String taskId, String actor) {
        ManagedTask mt = tasksById.get(taskId);
        if (mt == null || mt.record.executionStatus().isTerminal()) return false;
        mt.pauseRequested.set(true);
        if (mt.record.executionStatus() == TaskLifecycleStatus.RUNNING) {
            transition(mt, TaskLifecycleStatus.PAUSING, "Yêu cầu tạm dừng hợp tác.", actor, null);
        } else {
            transition(mt, TaskLifecycleStatus.PAUSED, "Đã tạm dừng trong hàng đợi.", actor, null);
        }
        return true;
    }

    public boolean resumeTask(String taskId, String actor, Set<RoleName> actorRoles) {
        ManagedTask mt = tasksById.get(taskId);
        if (mt == null || mt.record.executionStatus() != TaskLifecycleStatus.PAUSED) return false;
        if (actorRoles == null || !actorRoles.contains(RoleName.ADMIN)) {
            throw new SecurityException("Chỉ Admin được phép tiếp tục nhiệm vụ đã tạm dừng.");
        }
        mt.pauseRequested.set(false);
        String note = mt.record.supportsCheckpoint()
                ? "Tiếp tục từ checkpoint gần nhất."
                : "Tiếp tục (nhiệm vụ chưa có checkpoint — có thể chạy lại từ đầu).";
        transition(mt, TaskLifecycleStatus.QUEUED, note, actor, null);
        return true;
    }

    public boolean cancelTask(String taskId, String actor) {
        ManagedTask mt = tasksById.get(taskId);
        if (mt == null || mt.record.executionStatus().isTerminal()) return false;
        mt.cancelRequested.set(true);
        if (mt.record.executionStatus() == TaskLifecycleStatus.RUNNING) {
            transition(mt, TaskLifecycleStatus.CANCELLING, "Yêu cầu hủy tại điểm an toàn.", actor, null);
            Future<?> f = mt.runningFuture;
            if (f != null) f.cancel(true);
        } else {
            transition(mt, TaskLifecycleStatus.CANCELLED, "Đã hủy trước khi thực thi.", actor, null);
            metricsService.recordCancelled(mt.record);
            propagateDependencyFailure(taskId);
        }
        return true;
    }

    public boolean manualRetryTask(String taskId, String actor, Set<RoleName> actorRoles) {
        ManagedTask mt = tasksById.get(taskId);
        if (mt == null) return false;
        if (actorRoles == null || !actorRoles.contains(RoleName.ADMIN)) {
            throw new SecurityException("Chỉ Admin được phép retry thủ công.");
        }
        if (mt.record.executionStatus() != TaskLifecycleStatus.FAILED && mt.record.executionStatus() != TaskLifecycleStatus.TIMED_OUT) {
            return false;
        }
        if (mt.record.writeOperationWithUncertainSideEffect()) {
            throw new IllegalStateException("Không tự động retry tác vụ ghi có kết quả chưa xác định.");
        }
        mt.cancelRequested.set(false);
        mt.pauseRequested.set(false);
        mt.nextEligibleAt = Instant.EPOCH;
        AgentTaskRecord r = mt.record;
        mt.record = new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), clock.instant().toString(), null, null, r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount() + 1, Math.max(r.maxRetries(), r.retryCount() + 1),
                r.dependencies(), null, TaskLifecycleStatus.QUEUED, r.idempotencyKey(),
                CancellationState.NONE, null, null, null, null, r.supportsCheckpoint(),
                r.writeOperationWithUncertainSideEffect(), 0L, 0L);
        recordTransition(taskId, r.executionStatus(), TaskLifecycleStatus.QUEUED, "Manual retry by Admin", actor);
        return true;
    }

    public boolean reprioritizeTask(String taskId, TaskPriority newPriority, String actor, Set<RoleName> actorRoles) {
        ManagedTask mt = tasksById.get(taskId);
        if (mt == null || mt.record.executionStatus().isTerminal()) return false;
        if (actorRoles == null || !actorRoles.contains(RoleName.ADMIN)) {
            throw new SecurityException("Chỉ Admin được phép thay đổi mức ưu tiên.");
        }
        if (newPriority == null || newPriority == TaskPriority.P0_CRITICAL) {
            throw new IllegalArgumentException("Không cho phép tự nâng mức ưu tiên lên P0_CRITICAL ngoài sự cố toàn vẹn dữ liệu.");
        }
        AgentTaskRecord r = mt.record;
        mt.record = new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), newPriority, newPriority,
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), r.errorCode(), r.errorMessage(), r.delayReason(),
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), r.executionDurationMs());
        recordTransition(taskId, r.executionStatus(), r.executionStatus(), "Reprioritized to " + newPriority, actor);
        return true;
    }

    /**
     * Detects missed periodic Night Agent schedules (02:00 Asia/Ho_Chi_Minh) and enforces bounded catch-up (§22).
     * Even if backend was off for 5 days, executes at most {@code maxMissedCatchUpRuns} (default 1) catch-up!
     */
    public List<MissedScheduleRecord> evaluateMissedNightSchedules(Instant lastSuccessfulNightRun, Instant now) {
        if (lastSuccessfulNightRun == null || now == null) return List.of();
        ZoneId zone = ZoneId.of(properties.getTimezone());
        ZonedDateTime lastZ = lastSuccessfulNightRun.atZone(zone);
        ZonedDateTime nowZ = now.atZone(zone);
        long daysBetween = Math.max(0L, Duration.between(lastZ, nowZ).toDays());
        if (daysBetween < 1L) return List.of();

        int allowedCatchUp = Math.min((int) daysBetween, properties.getMaxMissedCatchUpRuns());
        List<MissedScheduleRecord> detected = new ArrayList<>();
        for (int i = 0; i < daysBetween; i++) {
            boolean catchUp = i < allowedCatchUp;
            String expected = lastZ.plusDays(i + 1).withHour(2).withMinute(0).withSecond(0).toInstant().toString();
            MissedScheduleRecord rec = new MissedScheduleRecord(
                    "NIGHT_AGENT_0200", expected, now.toString(), catchUp,
                    catchUp ? "Đã lên lịch chạy bù có giới hạn (tối đa " + properties.getMaxMissedCatchUpRuns() + " lượt)."
                            : "Bỏ qua lịch sử quá hạn để tránh quá tải hệ thống.");
            detected.add(rec);
            missedSchedules.add(rec);
        }
        return detected;
    }

    public Optional<AgentTaskRecord> getTask(String taskId) {
        ManagedTask mt = tasksById.get(taskId);
        return mt == null ? Optional.empty() : Optional.of(mt.record);
    }

    public List<TaskStateTransition> getStateHistory(String taskId) {
        return List.copyOf(stateHistory.getOrDefault(taskId, List.of()));
    }

    public Map<String, Object> searchTasks(String q, String agent, String status, String priority, int page, int size) {
        String ql = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        int p = Math.max(0, page);
        int s = Math.max(1, Math.min(size, 50));
        List<AgentTaskRecord> filtered = tasksById.values().stream()
                .map(m -> m.record)
                .filter(t -> agent == null || agent.isBlank() || t.agentType().name().equalsIgnoreCase(agent))
                .filter(t -> status == null || status.isBlank() || t.executionStatus().name().equalsIgnoreCase(status))
                .filter(t -> priority == null || priority.isBlank() || t.priority().name().equalsIgnoreCase(priority))
                .filter(t -> ql.isBlank() || t.taskId().toLowerCase(Locale.ROOT).contains(ql)
                        || t.taskName().toLowerCase(Locale.ROOT).contains(ql)
                        || t.taskType().toLowerCase(Locale.ROOT).contains(ql))
                .sorted(Comparator.comparing(AgentTaskRecord::createdAtUtc).reversed())
                .toList();
        int from = Math.min(p * s, filtered.size());
        int to = Math.min(from + s, filtered.size());
        return Map.of("total", filtered.size(), "page", p, "size", s, "items", filtered.subList(from, to));
    }

    public Map<String, Object> getAdminOverview() {
        List<AgentTaskRecord> all = tasksById.values().stream().map(m -> m.record).toList();
        long running = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.RUNNING).count();
        long queued = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.QUEUED).count();
        long waitRes = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.WAITING_FOR_RESOURCES).count();
        long waitApp = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.WAITING_FOR_APPROVAL).count();
        long completed = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.COMPLETED).count();
        long failed = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.FAILED).count();
        long retrying = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.RETRYING).count();
        long cancelled = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.CANCELLED).count();
        long timedOut = all.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.TIMED_OUT).count();

        long finished = completed + failed + timedOut;
        double compRate = finished == 0 ? 100.0 : Math.round((completed * 1000.0) / finished) / 10.0;
        double toRate = finished == 0 ? 0.0 : Math.round((timedOut * 1000.0) / finished) / 10.0;

        Map<String, Long> byAgent = new LinkedHashMap<>();
        Map<String, Long> byPriority = new LinkedHashMap<>();
        for (TaskPriority tp : TaskPriority.values()) byPriority.put(tp.name(), 0L);
        for (AgentTaskRecord t : all) {
            byAgent.merge(t.agentType().name(), 1L, Long::sum);
            byPriority.merge(t.priority().name(), 1L, Long::sum);
        }

        Map<String, Long> queues = new LinkedHashMap<>();
        queues.put("GPU_QUEUE", all.stream().filter(t -> !t.executionStatus().isTerminal() && (t.resourceClass() == TaskResourceClass.GPU_INFERENCE || t.resourceClass() == TaskResourceClass.GPU_TRAINING)).count());
        queues.put("CPU_QUEUE", all.stream().filter(t -> !t.executionStatus().isTerminal() && (t.resourceClass() == TaskResourceClass.CPU_LIGHT || t.resourceClass() == TaskResourceClass.CPU_HEAVY)).count());
        queues.put("EMBEDDING_QUEUE", all.stream().filter(t -> !t.executionStatus().isTerminal() && t.resourceClass() == TaskResourceClass.EMBEDDING_WORKLOAD).count());
        queues.put("OCR_QUEUE", all.stream().filter(t -> !t.executionStatus().isTerminal() && "OCR_PROCESSING".equals(t.taskType())).count());
        queues.put("NIGHT_AGENT_QUEUE", all.stream().filter(t -> !t.executionStatus().isTerminal() && t.agentType() == AgentIdentity.NIGHT_AGENT).count());

        ZoneId zone = ZoneId.of(properties.getTimezone());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", !properties.isEnabled() ? "DISABLED" : (maintenanceQueuePaused.get() ? "PAUSED_MAINTENANCE" : "ACTIVE"));
        out.put("maintenanceQueuePaused", maintenanceQueuePaused.get());
        out.put("backgroundIntakePaused", backgroundIntakePaused.get());
        out.put("totalTasks", all.size());
        out.put("runningTasks", running);
        out.put("queuedTasks", queued);
        out.put("waitingResourcesTasks", waitRes);
        out.put("waitingApprovalTasks", waitApp);
        out.put("completedTasks", completed);
        out.put("failedTasks", failed);
        out.put("retryingTasks", retrying);
        out.put("cancelledTasks", cancelled);
        out.put("timedOutTasks", timedOut);
        out.put("avgWaitMs", metricsService.avgWaitMs());
        out.put("p95WaitMs", metricsService.p95WaitMs());
        out.put("avgExecMs", metricsService.avgExecMs());
        out.put("completionRatePercent", compRate);
        out.put("timeoutRatePercent", toRate);
        out.put("deferredResourceTotal", metricsService.totalDeferredResource());
        out.put("duplicatesPreventedTotal", metricsService.totalDuplicatesPrevented());
        out.put("queues", queues);
        out.put("gpuManager", gpuManager.snapshot());
        out.put("circuitBreakers", circuitBreakerService.snapshotAll());
        out.put("byAgent", byAgent);
        out.put("byPriority", byPriority);
        out.put("chartDay", metricsService.buildTaskChartSeries("day", zone));
        out.put("missedSchedules", List.copyOf(missedSchedules));
        return out;
    }

    public Map<String, Object> getTaskChart(String range) {
        return metricsService.buildTaskChartSeries(range, ZoneId.of(properties.getTimezone()));
    }

    public Map<String, Object> buildMorningDigest() {
        List<AgentTaskRecord> all = tasksById.values().stream().map(m -> m.record).toList();
        List<ResourceSample> res = resourceMonitor != null ? resourceMonitor.getRecentSamples(30) : List.of();
        return metricsService.buildMorningDigest(all, res, List.copyOf(missedSchedules));
    }

    public GpuExecutionManager gpuManager() { return gpuManager; }
    public TaskCircuitBreakerService circuitBreakerService() { return circuitBreakerService; }
    public SchedulerMetricsService metricsService() { return metricsService; }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private void enforceBackpressure(long ownerId, AgentIdentity agent, TaskPriority prio) {
        long activeTotal = tasksById.values().stream().filter(m -> !m.record.executionStatus().isTerminal()).count();
        int effectiveMax = (prio == TaskPriority.P0_CRITICAL || prio == TaskPriority.P1_HIGH)
                ? (int) Math.ceil(properties.getMaxQueueSize() * 1.2)
                : properties.getMaxQueueSize();
        if (activeTotal >= effectiveMax) {
            metricsService.recordBackpressureRejected();
            throw new RejectedExecutionException("SCHEDULER_BACKPRESSURE_QUEUE_FULL: Hàng đợi đã đạt giới hạn " + effectiveMax);
        }
        if (ownerId > 0 && prio.rank() >= TaskPriority.P2_NORMAL.rank()) {
            long userPending = tasksById.values().stream()
                    .filter(m -> !m.record.executionStatus().isTerminal() && m.record.ownerId() == ownerId).count();
            if (userPending >= properties.getMaxTasksPerUser()) {
                metricsService.recordBackpressureRejected();
                throw new RejectedExecutionException("SCHEDULER_BACKPRESSURE_USER_QUOTA: Người dùng #" + ownerId + " vượt giới hạn tác vụ đồng thời.");
            }
        }
        if (agent != null) {
            long agentPending = tasksById.values().stream()
                    .filter(m -> !m.record.executionStatus().isTerminal() && m.record.agentType() == agent).count();
            if (agentPending >= properties.getMaxTasksPerAgent()) {
                metricsService.recordBackpressureRejected();
                throw new RejectedExecutionException("SCHEDULER_BACKPRESSURE_AGENT_QUOTA: Agent " + agent + " vượt giới hạn hàng đợi.");
            }
        }
    }

    private void propagateDependencyFailure(String failedTaskId) {
        for (String downId : dependencyService.findDownstreamTasks(failedTaskId)) {
            ManagedTask down = tasksById.get(downId);
            if (down != null && down.record.executionStatus() == TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES) {
                transition(down, TaskLifecycleStatus.SKIPPED, "Bỏ qua do nhiệm vụ phụ thuộc " + failedTaskId + " thất bại.", "scheduler", "DEPENDENCY_FAILED");
                propagateDependencyFailure(downId);
            }
        }
    }

    private void transition(ManagedTask mt, TaskLifecycleStatus target, String reason, String actor, String errorCode) {
        synchronized (mt) {
            TaskLifecycleStatus current = mt.record.executionStatus();
            if (!SchedulerModels.isValidTransition(current, target)) {
                log.debug("Blocked invalid state transition {} -> {} for {}", current, target, mt.record.taskId());
                return;
            }
            AgentTaskRecord r = mt.record;
            String completedAt = target.isTerminal() ? clock.instant().toString() : r.completedAtUtc();
            CancellationState canc = target == TaskLifecycleStatus.CANCELLED ? CancellationState.CANCELLED
                    : (target == TaskLifecycleStatus.CANCELLING ? CancellationState.REQUESTED : r.cancellationStatus());
            String delay = (target == TaskLifecycleStatus.WAITING_FOR_RESOURCES || target == TaskLifecycleStatus.WAITING_FOR_DEPENDENCIES)
                    ? reason : r.delayReason();
            mt.record = new AgentTaskRecord(
                    r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                    r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                    r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                    r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), completedAt, r.deadlineUtc(),
                    r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                    r.progressPercent(), target, r.idempotencyKey(), canc, r.resultReference(),
                    errorCode != null ? errorCode : r.errorCode(),
                    (target == TaskLifecycleStatus.FAILED || target == TaskLifecycleStatus.TIMED_OUT) ? reason : r.errorMessage(),
                    delay, r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(),
                    r.waitDurationMs(), r.executionDurationMs());
            recordTransition(r.taskId(), current, target, reason, actor);
        }
    }

    private void recordTransition(String taskId, TaskLifecycleStatus from, TaskLifecycleStatus to, String reason, String actor) {
        stateHistory.computeIfAbsent(taskId, k -> Collections.synchronizedList(new ArrayList<>()))
                .add(new TaskStateTransition(taskId, from, to, reason, actor, clock.instant().toString()));
    }

    private void recordExperienceToMemory(AgentTaskRecord r) {
        if (memoryAgent == null) return;
        try {
            memoryAgent.recordEpisodicEvent(
                    r.agentType(), "SCHEDULER_" + r.taskType(),
                    "Thực thi " + r.taskName() + " (" + r.resourceClass() + ", wait=" + r.waitDurationMs() + "ms)",
                    List.of("intelligent_scheduler"),
                    "Hoàn thành trong " + r.executionDurationMs() + "ms (retry=" + r.retryCount() + ")",
                    "COMPLETED", true, "edurepo-qwen35:2b", null, null, true);
        } catch (Exception ignored) {}
    }

    private boolean isNightWindow(Instant now) {
        int hour = now.atZone(ZoneId.of(properties.getTimezone())).getHour();
        return hour >= 0 && hour < 6;
    }

    private Map<String, AgentTaskRecord> snapshotRecords() {
        Map<String, AgentTaskRecord> m = new HashMap<>();
        for (Map.Entry<String, ManagedTask> e : tasksById.entrySet()) m.put(e.getKey(), e.getValue().record);
        return m;
    }

    private void evictOldTerminalTasksIfNeeded() {
        if (tasksById.size() < MAX_STORED_TASKS) return;
        tasksById.values().stream()
                .filter(m -> m.record.executionStatus().isTerminal())
                .sorted(Comparator.comparing(m -> m.record.createdAtUtc()))
                .limit(100)
                .map(m -> m.record.taskId())
                .toList()
                .forEach(tasksById::remove);
    }

    private synchronized void persistStateSafely() {
        try {
            Path f = resolveStoreFile();
            Files.createDirectories(f.getParent());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("savedAtUtc", clock.instant().toString());
            payload.put("tasks", tasksById.values().stream().map(m -> m.record).toList());
            Files.writeString(f, objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload), StandardCharsets.UTF_8);
        } catch (Exception ignored) {}
    }

    /** §28: Detects tasks that were RUNNING/VERIFYING before backend restart and marks them INTERRUPTED. */
    private void loadPersistedStateAndMarkInterrupted() {
        Path f = resolveStoreFile();
        if (!Files.exists(f)) return;
        try {
            var root = objectMapper.readTree(Files.readString(f, StandardCharsets.UTF_8));
            if (root.has("tasks") && root.get("tasks").isArray()) {
                for (var node : root.get("tasks")) {
                    AgentTaskRecord r = objectMapper.treeToValue(node, AgentTaskRecord.class);
                    if (r == null || r.taskId() == null) continue;
                    AgentTaskRecord restored = r;
                    if (r.executionStatus() == TaskLifecycleStatus.RUNNING || r.executionStatus() == TaskLifecycleStatus.VERIFYING) {
                        restored = new AgentTaskRecord(
                                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), clock.instant().toString(),
                                r.deadlineUtc(), r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(),
                                r.dependencies(), r.progressPercent(), TaskLifecycleStatus.INTERRUPTED,
                                r.idempotencyKey(), r.cancellationStatus(), r.resultReference(),
                                "BACKEND_RESTART_INTERRUPTED",
                                "Nhiệm vụ bị gián đoạn do khởi động lại backend — không tự chạy lại thao tác ghi chưa xác định.",
                                r.delayReason(), r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(),
                                r.waitDurationMs(), r.executionDurationMs());
                    }
                    tasksById.put(restored.taskId(), new ManagedTask(sequenceGen.incrementAndGet(), restored, ctx -> "OK", null));
                    if (restored.idempotencyKey() != null && !restored.idempotencyKey().isBlank()) {
                        idempotencyIndex.put(restored.idempotencyKey(), restored.taskId());
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private Path resolveStoreFile() {
        String dir = assistantProperties != null ? assistantProperties.getLocalTrainerDir() : "local-trainer";
        Path base = (dir == null || dir.isBlank()) ? Path.of("local-trainer") : Path.of(dir);
        return base.resolve("reports").resolve("scheduler_state.json").toAbsolutePath().normalize();
    }

    private static void setDelayReason(ManagedTask mt, String reason) {
        AgentTaskRecord r = mt.record;
        mt.record = new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), r.errorCode(), r.errorMessage(), reason,
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), r.executionDurationMs());
    }

    private static AgentTaskRecord withEffectivePriority(AgentTaskRecord r, TaskPriority eff) {
        return new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), eff,
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), r.errorCode(), r.errorMessage(), r.delayReason(),
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), r.executionDurationMs());
    }

    private static AgentTaskRecord withStartAndWait(AgentTaskRecord r, String startedAt, long waitedMs) {
        return new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), startedAt, r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), r.errorCode(), r.errorMessage(), null,
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), waitedMs, r.executionDurationMs());
    }

    private static AgentTaskRecord withProgress(AgentTaskRecord r, double pct) {
        return new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                pct, r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), r.errorCode(), r.errorMessage(), r.delayReason(),
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), r.executionDurationMs());
    }

    private static AgentTaskRecord withExecDuration(AgentTaskRecord r, long execMs, String resultRef) {
        return new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), r.retryCount(), r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                resultRef != null ? resultRef : r.resultReference(), r.errorCode(), r.errorMessage(), r.delayReason(),
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), execMs);
    }

    public boolean isEnabled() {
        return properties != null && properties.isEnabled();
    }

    private static AgentTaskRecord withRetryIncrement(AgentTaskRecord r, int nextRetry, String code, String msg) {
        return new AgentTaskRecord(
                r.taskId(), r.taskName(), r.taskType(), r.agentType(), r.requestId(), r.ownerId(),
                r.executionPrincipal(), r.principalRoles(), r.priority(), r.effectivePriority(),
                r.resourceClass(), r.policies(), r.externalDependency(), r.estimatedDurationMs(),
                r.createdAtUtc(), r.scheduledAtUtc(), r.startedAtUtc(), r.completedAtUtc(), r.deadlineUtc(),
                r.executionTimeoutMs(), r.queueTimeoutMs(), nextRetry, r.maxRetries(), r.dependencies(),
                r.progressPercent(), r.executionStatus(), r.idempotencyKey(), r.cancellationStatus(),
                r.resultReference(), code, msg, r.delayReason(),
                r.supportsCheckpoint(), r.writeOperationWithUncertainSideEffect(), r.waitDurationMs(), r.executionDurationMs());
    }
}
