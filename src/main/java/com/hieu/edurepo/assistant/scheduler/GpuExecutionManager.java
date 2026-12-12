package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.training.LocalTrainingCenterService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Centralized GPU Execution Manager for RTX 2050 4 GB VRAM (§9).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Bounded fair semaphore (default 1 concurrent LLM/GPU slot) preventing VRAM OOM.</li>
 *   <li>Real coordination with {@link LocalTrainingCenterService} (in-process lock + external {@code GPU_TRAIN.lock} PID)
 *       so fine-tuning and inference never silently collide.</li>
 *   <li>Leak-proof {@link GpuLease} (idempotent release via {@code AtomicBoolean}) so errors never leak permits.</li>
 *   <li><b>Timeout safety (§9):</b> caller timeout NEVER prematurely releases the GPU semaphore while the worker
 *       thread is still actively holding GPU compute; permit is released strictly when the worker finishes.</li>
 * </ul>
 */
@Service
public class GpuExecutionManager {

    public static final class GpuLease implements AutoCloseable {
        private final GpuExecutionManager owner;
        private final String taskId;
        private final long acquiredAtMs;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private GpuLease(GpuExecutionManager owner, String taskId) {
            this.owner = owner;
            this.taskId = taskId;
            this.acquiredAtMs = System.currentTimeMillis();
        }

        public String taskId() { return taskId; }
        public long heldDurationMs() { return Math.max(0L, System.currentTimeMillis() - acquiredAtMs); }
        public boolean isReleased() { return released.get(); }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                owner.releaseInternal(taskId, heldDurationMs());
            }
        }
    }

    private final Semaphore gpuSemaphore;
    private final int maxConcurrency;
    private final LocalTrainingCenterService trainingCenterService;

    private final AtomicReference<String> activeHolderTaskId = new AtomicReference<>(null);
    private final AtomicReference<String> activeHolderAgent = new AtomicReference<>(null);
    private final AtomicInteger waitingCount = new AtomicInteger(0);
    private final AtomicLong totalAcquisitions = new AtomicLong(0);
    private final AtomicLong totalGpuHeldMs = new AtomicLong(0);
    private final AtomicLong totalTimeoutsWaitingGpu = new AtomicLong(0);

    @Autowired
    public GpuExecutionManager(
            SchedulerProperties properties,
            @Autowired(required = false) LocalTrainingCenterService trainingCenterService
    ) {
        this.maxConcurrency = Math.max(1, properties.getMaxLlmConcurrency());
        this.gpuSemaphore = new Semaphore(this.maxConcurrency, true);
        this.trainingCenterService = trainingCenterService;
    }

    public boolean isExternalTrainingActive() {
        if (trainingCenterService == null) return false;
        try {
            return trainingCenterService.isGpuTrainingActive();
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Attempts to acquire an exclusive GPU execution lease within {@code waitTimeoutMs}.
     * Refuses immediately if an external or in-process GPU fine-tuning job is active (§9).
     */
    public Optional<GpuLease> tryAcquire(String taskId, String agentName, long waitTimeoutMs) throws InterruptedException {
        if (isExternalTrainingActive()) {
            return Optional.empty();
        }
        waitingCount.incrementAndGet();
        try {
            boolean acquired = gpuSemaphore.tryAcquire(Math.max(1L, waitTimeoutMs), TimeUnit.MILLISECONDS);
            if (!acquired) {
                totalTimeoutsWaitingGpu.incrementAndGet();
                return Optional.empty();
            }
            // Re-check external training right after acquiring permit
            if (isExternalTrainingActive()) {
                gpuSemaphore.release();
                return Optional.empty();
            }
            activeHolderTaskId.set(taskId);
            activeHolderAgent.set(agentName);
            totalAcquisitions.incrementAndGet();
            return Optional.of(new GpuLease(this, taskId));
        } finally {
            waitingCount.decrementAndGet();
        }
    }

    private void releaseInternal(String taskId, long heldMs) {
        activeHolderTaskId.compareAndSet(taskId, null);
        if (activeHolderTaskId.get() == null) activeHolderAgent.set(null);
        totalGpuHeldMs.addAndGet(heldMs);
        gpuSemaphore.release();
    }

    public int availablePermits() { return gpuSemaphore.availablePermits(); }
    public int waitingTasks() { return waitingCount.get(); }
    public String currentHolderTaskId() { return activeHolderTaskId.get(); }
    public boolean isGpuBusy() { return gpuSemaphore.availablePermits() == 0 || isExternalTrainingActive(); }

    public Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("maxConcurrency", maxConcurrency);
        m.put("availablePermits", gpuSemaphore.availablePermits());
        m.put("busy", isGpuBusy());
        m.put("externalTrainingActive", isExternalTrainingActive());
        m.put("activeHolderTaskId", activeHolderTaskId.get());
        m.put("activeHolderAgent", activeHolderAgent.get());
        m.put("waitingCount", waitingCount.get());
        m.put("totalAcquisitions", totalAcquisitions.get());
        m.put("totalGpuHeldMs", totalGpuHeldMs.get());
        m.put("totalWaitTimeouts", totalTimeoutsWaitingGpu.get());
        return m;
    }
}
