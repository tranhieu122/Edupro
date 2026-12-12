package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Task Retry (9 Error Categories + Exponential Backoff with Jitter) &amp;
 * Type-Aware Timeout Governance Service (§14, §15).
 */
@Service
public class TaskRetryAndTimeoutService {

    private final SchedulerProperties props;

    @Autowired
    public TaskRetryAndTimeoutService(SchedulerProperties props) {
        this.props = props;
    }

    public TaskErrorCategory classifyError(Throwable ex, String errorCode) {
        String code = errorCode == null ? "" : errorCode.toUpperCase(Locale.ROOT);
        String msg = (ex == null || ex.getMessage() == null ? "" : ex.getMessage()).toLowerCase(Locale.ROOT);

        if (code.contains("SECURITY") || code.contains("FORBIDDEN") || code.contains("RBAC") || ex instanceof SecurityException) {
            return TaskErrorCategory.SECURITY_DENIED;
        }
        if (code.contains("INVALID") || ex instanceof IllegalArgumentException) {
            return TaskErrorCategory.INVALID_INPUT;
        }
        if (code.contains("INTEGRITY") || msg.contains("constraint") || msg.contains("corrupt")) {
            return TaskErrorCategory.DATA_INTEGRITY_ERROR;
        }
        if (code.contains("PERMANENT") || msg.contains("file_not_found") || msg.contains("unsupported")) {
            return TaskErrorCategory.PERMANENT_ERROR;
        }
        if (code.contains("RATE") || msg.contains("429") || msg.contains("rate limit")) {
            return TaskErrorCategory.RATE_LIMITED;
        }
        if (code.contains("TIMEOUT") || msg.contains("timed out") || msg.contains("timeout")) {
            return TaskErrorCategory.CONNECTION_TIMEOUT;
        }
        if (code.contains("RESOURCE") || msg.contains("busy") || msg.contains("unavailable")) {
            return TaskErrorCategory.RESOURCE_UNAVAILABLE;
        }
        if (code.contains("TRANSIENT") || msg.contains("connection reset") || msg.contains("temporary") || msg.contains("refused")) {
            return TaskErrorCategory.TRANSIENT_ERROR;
        }
        return TaskErrorCategory.UNKNOWN_ERROR;
    }

    /**
     * Strictly determines whether a failed task may be safely auto-retried (§14).
     * NEVER retries security denials, invalid inputs, permanent/integrity errors, or uncertain-side-effect writes!
     */
    public boolean isRetryable(AgentTaskRecord task, TaskErrorCategory category) {
        if (task == null || category == null) return false;
        if (task.retryCount() >= Math.min(task.maxRetries(), props.getMaxRetries())) return false;
        if (task.writeOperationWithUncertainSideEffect()) return false; // Never blindly replay uncertain writes!
        return switch (category) {
            case TRANSIENT_ERROR, RESOURCE_UNAVAILABLE, CONNECTION_TIMEOUT, RATE_LIMITED -> true;
            case PERMANENT_ERROR, SECURITY_DENIED, INVALID_INPUT, DATA_INTEGRITY_ERROR, UNKNOWN_ERROR -> false;
        };
    }

    /** Exponential backoff with bounded ±15% jitter: default ~5s -> ~15s -> ~45s (§14). */
    public long computeBackoffMs(int nextAttemptNumber) {
        int exp = Math.max(0, Math.min(nextAttemptNumber - 1, 5));
        long base = props.getBaseRetryDelayMs() * (long) Math.pow(3, exp);
        long jitterRange = Math.max(1L, base / 7);
        long jitter = ThreadLocalRandom.current().nextLong(-jitterRange, jitterRange + 1);
        return Math.max(10L, base + jitter);
    }

    /** Task-type specific default execution timeout (§15 — never one-size-fits-all!). */
    public long resolveExecutionTimeoutMs(String taskType, long requestedTimeoutMs) {
        if (requestedTimeoutMs > 0L) return requestedTimeoutMs;
        String tt = taskType == null ? "" : taskType.strip().toUpperCase(Locale.ROOT);
        return switch (tt) {
            case "MAINTENANCE_HEALTH_CHECK", "SECURITY_AUDIT" -> 10_000L;
            case "RAG_RETRIEVAL", "DOC_RECOMMENDATION" -> 25_000L;
            case "REFLECTION_AUDIT" -> 60_000L;
            case "CHAT_INFERENCE" -> 120_000L;
            case "OCR_PROCESSING", "EMBEDDING_BATCH", "PDF_EXTRACTION" -> 180_000L;
            case "NIGHT_AGENT_CYCLE", "GPU_FINE_TUNING", "GGUF_PACKAGING" -> 600_000L;
            default -> 30_000L;
        };
    }
}
