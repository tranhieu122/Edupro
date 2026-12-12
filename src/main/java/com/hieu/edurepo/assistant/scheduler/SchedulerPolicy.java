package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Backend Governance Policy for Intelligent Task Scheduler (§5, §6, §7, §8, §10, §20, §26).
 *
 * <p>Enforces:
 * <ul>
 *   <li>Strict backend priority determination: users and LLMs can NEVER elevate a task to {@code P0_CRITICAL}.</li>
 *   <li>Bounded Priority Aging: prevents starvation of low-priority tasks while NEVER crossing into P0 or bypassing RBAC.</li>
 *   <li>Conservative resource-aware gating: when hardware telemetry is {@code UNAVAILABLE} or stale, heavy tasks defer safely.</li>
 *   <li>Adaptive batch sizing with hysteresis (requires stable window — never flips on 1 transient spike).</li>
 * </ul>
 */
@Component
public class SchedulerPolicy {

    /** Strict allowlist of task types accepted by the Scheduler (§2: never executes unlisted tools). */
    private static final Set<String> ALLOWED_TASK_TYPES = Set.of(
            "CHAT_INFERENCE",
            "RAG_RETRIEVAL",
            "DOC_RECOMMENDATION",
            "REFLECTION_AUDIT",
            "SECURITY_AUDIT",
            "MEMORY_CONSOLIDATION",
            "MAINTENANCE_HEALTH_CHECK",
            "MAINTENANCE_SAFE_CLEANUP",
            "KNOWLEDGE_GAP_ANALYSIS",
            "KNOWLEDGE_VERIFICATION",
            "PDF_EXTRACTION",
            "OCR_PROCESSING",
            "DOCUMENT_CHUNKING",
            "EMBEDDING_BATCH",
            "NIGHT_AGENT_CYCLE",
            "DATASET_EXPORT",
            "GGUF_PACKAGING",
            "GPU_FINE_TUNING",
            "DATA_INTEGRITY_INCIDENT",
            "SELF_HEALING_RECOVERY",
            "ADAPTIVE_LEARNING_JOB"
    );

    private final SchedulerProperties props;
    private volatile int currentBatchSize = 10;
    private volatile int consecutiveHealthyResourceWindows = 0;

    @Autowired
    public SchedulerPolicy(SchedulerProperties props) {
        this.props = props;
    }

    public boolean isAllowedTaskType(String taskType) {
        return taskType != null && ALLOWED_TASK_TYPES.contains(taskType.strip().toUpperCase(Locale.ROOT));
    }

    /**
     * Resolves backend-enforced priority (§5):
     * - Only backend system/ADMIN for {@code DATA_INTEGRITY_INCIDENT} may receive {@code P0_CRITICAL}.
     * - Interactive chatbot inference gets {@code P1_HIGH}.
     * - Normal users or LLMs attempting to claim {@code P0_CRITICAL} are downgraded to {@code P2_NORMAL}.
     */
    public TaskPriority resolveAuthorizedPriority(
            String taskType,
            TaskPriority requested,
            Set<RoleName> roles,
            AgentIdentity agent
    ) {
        String tt = taskType == null ? "" : taskType.strip().toUpperCase(Locale.ROOT);
        boolean isAdmin = roles != null && roles.contains(RoleName.ADMIN);

        if ("DATA_INTEGRITY_INCIDENT".equals(tt) && isAdmin) {
            return TaskPriority.P0_CRITICAL;
        }
        if ("CHAT_INFERENCE".equals(tt)) {
            return TaskPriority.P1_HIGH;
        }
        if ("RAG_RETRIEVAL".equals(tt) || "DOC_RECOMMENDATION".equals(tt) || "REFLECTION_AUDIT".equals(tt)) {
            return TaskPriority.P2_NORMAL;
        }
        if ("KNOWLEDGE_GAP_ANALYSIS".equals(tt) || "KNOWLEDGE_VERIFICATION".equals(tt) || "MAINTENANCE_HEALTH_CHECK".equals(tt)) {
            return TaskPriority.P3_LOW;
        }
        if ("MEMORY_CONSOLIDATION".equals(tt) || "DATASET_EXPORT".equals(tt) || "NIGHT_AGENT_CYCLE".equals(tt)
                || "MAINTENANCE_SAFE_CLEANUP".equals(tt) || "GPU_FINE_TUNING".equals(tt)) {
            return TaskPriority.P4_BACKGROUND;
        }
        // Reject user/LLM self-escalation to P0_CRITICAL
        if (requested == null || requested == TaskPriority.P0_CRITICAL) {
            return TaskPriority.P2_NORMAL;
        }
        return requested;
    }

    /**
     * Dynamic Priority Aging (§6): lifts long-waiting P4/P3/P2 tasks progressively to prevent starvation,
     * while strictly capping boosted priority at {@code P1_HIGH} (NEVER crosses into P0_CRITICAL!).
     */
    public TaskPriority computeEffectivePriority(AgentTaskRecord task, Instant now) {
        TaskPriority base = task.priority();
        if (!props.isPriorityAgingEnabled() || base == TaskPriority.P0_CRITICAL || base == TaskPriority.P1_HIGH) {
            return base;
        }
        Instant created;
        try {
            created = Instant.parse(task.createdAtUtc());
        } catch (Exception ex) {
            return base;
        }
        long waitSeconds = Math.max(0L, Duration.between(created, now).getSeconds());
        long steps = waitSeconds / Math.max(1L, props.getPriorityAgingStepSeconds());
        // Deadline urgency bonus (within 60s of deadline -> +1 boost, still capped at P1_HIGH)
        if (task.deadlineUtc() != null && !task.deadlineUtc().isBlank()) {
            try {
                long secsLeft = Duration.between(now, Instant.parse(task.deadlineUtc())).getSeconds();
                if (secsLeft <= 60L) steps += 1;
            } catch (Exception ignored) {}
        }
        int newRank = Math.max(TaskPriority.P1_HIGH.rank(), base.rank() - (int) Math.min(3L, steps));
        for (TaskPriority tp : TaskPriority.values()) {
            if (tp.rank() == newRank) return tp;
        }
        return base;
    }

    /**
     * Evaluates whether system resources can safely accept a task (§7, §10, §26).
     * Conservative rule: if telemetry is UNAVAILABLE, heavy background tasks defer (never assumed available!).
     */
    public Optional<String> checkResourceEligibility(
            TaskResourceClass resClass,
            TaskPriority priority,
            ResourceSample sample,
            boolean interactiveUserActive
    ) {
        if (!props.isResourceAwareEnabled()) return Optional.empty();
        // User-First rule (§11): P0/P1 interactive tasks proceed unless hardware is in hard OOM danger
        boolean isHeavyBackground = (resClass == TaskResourceClass.CPU_HEAVY
                || resClass == TaskResourceClass.EMBEDDING_WORKLOAD
                || resClass == TaskResourceClass.GPU_TRAINING
                || resClass == TaskResourceClass.DISK_HEAVY)
                && priority.rank() >= TaskPriority.P3_LOW.rank();

        if (props.isUserFirst() && interactiveUserActive && isHeavyBackground) {
            return Optional.of("USER_FIRST_DEFERRAL: Ưu tiên chatbot người dùng đang hoạt động.");
        }
        if (sample == null) {
            if (isHeavyBackground) {
                return Optional.of("RESOURCE_TELEMETRY_UNAVAILABLE: Chế độ bảo thủ tạm hoãn tác vụ nặng khi thiếu chỉ số tài nguyên.");
            }
            return Optional.empty();
        }
        if (sample.cpuPercent() != null && sample.cpuPercent() >= 85.0 && isHeavyBackground) {
            return Optional.of("CPU_OVERLOAD: CPU đang ở mức " + sample.cpuPercent() + "% — tạm hoãn tác vụ nặng.");
        }
        if (sample.ramPercent() != null && sample.ramPercent() >= 85.0 && priority.rank() >= TaskPriority.P2_NORMAL.rank()) {
            return Optional.of("RAM_OVERLOAD: RAM đang ở mức " + sample.ramPercent() + "% — tạm hoãn tránh OOM.");
        }
        if (sample.jvmHeapPercent() != null && sample.jvmHeapPercent() >= 85.0 && priority.rank() >= TaskPriority.P2_NORMAL.rank()) {
            return Optional.of("JVM_HEAP_OVERLOAD: JVM Heap đang ở mức " + sample.jvmHeapPercent() + "%.");
        }
        if ((resClass == TaskResourceClass.GPU_INFERENCE || resClass == TaskResourceClass.GPU_TRAINING
                || (resClass == TaskResourceClass.EMBEDDING_WORKLOAD && props.isEmbeddingUsesGpu()))
                && sample.vramPercent() != null && sample.vramPercent() >= 90.0 && priority.rank() >= TaskPriority.P2_NORMAL.rank()) {
            return Optional.of("VRAM_OVERLOAD: VRAM đang ở mức " + sample.vramPercent() + "% trên RTX 2050 4 GB.");
        }
        if (resClass == TaskResourceClass.DISK_HEAVY && sample.diskUsagePercent() != null && sample.diskUsagePercent() >= 88.0) {
            return Optional.of("DISK_NEARLY_FULL: Ổ đĩa đang sử dụng " + sample.diskUsagePercent() + "% — tạm dừng tác vụ ghi lớn.");
        }
        if (isHeavyBackground && sample.cpuPercent() == null && sample.ramPercent() == null) {
            return Optional.of("RESOURCE_SENSORS_UNAVAILABLE: Chế độ bảo thủ không chạy tác vụ nặng khi cảm biến UNAVAILABLE.");
        }
        return Optional.empty();
    }

    /**
     * Adaptive Batch Processing with hysteresis (§20):
     * shrinks immediately under RAM/CPU pressure, grows only after >= 3 consecutive healthy windows.
     */
    public synchronized int computeAdaptiveBatchSize(int requestedDefault, ResourceSample sample, boolean interactiveUserActive) {
        int safeDefault = Math.max(1, Math.min(requestedDefault, 32));
        if (interactiveUserActive) {
            consecutiveHealthyResourceWindows = 0;
            currentBatchSize = Math.max(1, Math.min(currentBatchSize, 2));
            return currentBatchSize;
        }
        if (sample == null || (sample.ramPercent() != null && sample.ramPercent() >= 80.0)
                || (sample.cpuPercent() != null && sample.cpuPercent() >= 80.0)) {
            consecutiveHealthyResourceWindows = 0;
            currentBatchSize = Math.max(2, safeDefault / 3);
            return currentBatchSize;
        }
        boolean plentyFree = (sample.ramPercent() == null || sample.ramPercent() < 65.0)
                && (sample.cpuPercent() == null || sample.cpuPercent() < 65.0);
        if (plentyFree) {
            consecutiveHealthyResourceWindows++;
            if (consecutiveHealthyResourceWindows >= 3) {
                currentBatchSize = Math.min(24, Math.max(safeDefault, currentBatchSize + 2));
            } else {
                currentBatchSize = Math.min(safeDefault, Math.max(currentBatchSize, 4));
            }
        } else {
            consecutiveHealthyResourceWindows = 0;
            currentBatchSize = Math.min(safeDefault, Math.max(4, currentBatchSize));
        }
        return currentBatchSize;
    }

    public int concurrencyLimitFor(TaskResourceClass resClass, ResourceSample sample) {
        int base = switch (resClass) {
            case CPU_LIGHT -> props.getMaxCpuLightConcurrency();
            case CPU_HEAVY -> props.getMaxCpuHeavyConcurrency();
            case GPU_INFERENCE, GPU_TRAINING -> props.getMaxLlmConcurrency();
            case EMBEDDING_WORKLOAD -> props.getMaxEmbeddingConcurrency();
            case DISK_HEAVY -> props.getMaxDiskHeavyConcurrency();
        };
        // Adaptive throttle under elevated load (§10)
        if (sample != null && resClass == TaskResourceClass.CPU_LIGHT
                && ((sample.cpuPercent() != null && sample.cpuPercent() >= 75.0)
                || (sample.ramPercent() != null && sample.ramPercent() >= 80.0))) {
            return Math.max(1, base / 2);
        }
        return base;
    }

    public SchedulerProperties properties() { return props; }
}
