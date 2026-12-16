package com.hieu.edurepo.assistant.governance;

import com.hieu.edurepo.assistant.security.agent.DataLeakageProtectionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Centralized Error Classification &amp; Safe Handling Governance (Phase 06.5 – §18).
 *
 * <p>Standardizes all 14 error categories, attaches Correlation ID &amp; root cause metadata,
 * guarantees zero stack-trace or secret leakage in user-facing messages, NEVER turns
 * {@code UNKNOWN_ERROR} into {@code SUCCESS}, and NEVER auto-retries unknown errors on writes.</p>
 */
@Service
public class AgentErrorGovernance {

    public enum StandardErrorCode {
        VALIDATION_ERROR,
        SECURITY_DENIED,
        DATABASE_ERROR,
        DATA_INTEGRITY_ERROR,
        LLM_ERROR,
        RAG_ERROR,
        EMBEDDING_ERROR,
        MEMORY_ERROR,
        SCHEDULER_ERROR,
        RESOURCE_EXHAUSTED,
        TIMEOUT,
        TRANSIENT_ERROR,
        PERMANENT_ERROR,
        UNKNOWN_ERROR
    }

    public record StandardizedAgentError(
            StandardErrorCode errorCode,
            String correlationId,
            String agent,
            String serviceName,
            String rootCauseSanitized,
            String userSafeMessageVi,
            String severity,
            boolean retryable,
            String affectedResource,
            String timestampUtc,
            String handlingStatus
    ) {}

    private static final int MAX_RECENT_ERRORS = 300;
    private final DataLeakageProtectionService dlpService;
    private final Deque<StandardizedAgentError> recentErrors = new ConcurrentLinkedDeque<>();

    @Autowired
    public AgentErrorGovernance(@Autowired(required = false) DataLeakageProtectionService dlpService) {
        this.dlpService = dlpService != null ? dlpService : new DataLeakageProtectionService(null);
    }

    public StandardizedAgentError recordAndClassify(
            Throwable ex,
            String agent,
            String serviceName,
            String affectedResource,
            boolean writeOperation
    ) {
        GlobalExecutionContext ctx = GlobalExecutionContext.current();
        String corrId = ctx != null ? ctx.correlationId() : "corr_" + UUID.randomUUID().toString().substring(0, 10);
        StandardErrorCode code = classify(ex);
        String rawMsg = ex == null ? "Unknown error" : (ex.getClass().getSimpleName() + ": " + String.valueOf(ex.getMessage()));
        String sanitizedRoot = dlpService.inspectAndRedact(rawMsg, true).sanitizedText();
        if (sanitizedRoot.length() > 280) sanitizedRoot = sanitizedRoot.substring(0, 280) + "…";

        // Never auto-retry UNKNOWN_ERROR, SECURITY_DENIED, VALIDATION_ERROR, DATA_INTEGRITY_ERROR, or writes with uncertain state!
        boolean retryable = !writeOperation && (code == StandardErrorCode.TRANSIENT_ERROR || code == StandardErrorCode.TIMEOUT);
        String severity = switch (code) {
            case SECURITY_DENIED, DATA_INTEGRITY_ERROR, DATABASE_ERROR, RESOURCE_EXHAUSTED -> "CRITICAL";
            case LLM_ERROR, RAG_ERROR, EMBEDDING_ERROR, SCHEDULER_ERROR, TIMEOUT -> "ERROR";
            case VALIDATION_ERROR, TRANSIENT_ERROR, MEMORY_ERROR -> "WARNING";
            default -> "ERROR";
        };

        String safeUserMsg = switch (code) {
            case SECURITY_DENIED -> "Bạn không có quyền thực hiện thao tác này.";
            case VALIDATION_ERROR -> "Yêu cầu chưa hợp lệ. Vui lòng kiểm tra lại thông tin đầu vào.";
            case RESOURCE_EXHAUSTED -> "Hệ thống đang chịu tải cao, tác vụ đã được tạm hoãn để bảo vệ ổn định.";
            case TIMEOUT -> "Yêu cầu vượt quá thời gian xử lý cho phép. Vui lòng thử lại sau giây lát.";
            default -> "Hệ thống gặp sự cố nội bộ trong quá trình xử lý (Mã tham chiếu: " + corrId + ").";
        };

        StandardizedAgentError err = new StandardizedAgentError(
                code, corrId, agent == null ? "UNKNOWN" : agent,
                serviceName == null ? "UNKNOWN" : serviceName,
                sanitizedRoot, safeUserMsg, severity, retryable,
                affectedResource == null ? "N/A" : affectedResource,
                Instant.now().toString(), "LOGGED_HANDLED");
        recentErrors.addFirst(err);
        while (recentErrors.size() > MAX_RECENT_ERRORS) recentErrors.pollLast();
        return err;
    }

    public StandardErrorCode classify(Throwable ex) {
        if (ex == null) return StandardErrorCode.UNKNOWN_ERROR;
        if (ex instanceof SecurityException) return StandardErrorCode.SECURITY_DENIED;
        if (ex instanceof IllegalArgumentException) return StandardErrorCode.VALIDATION_ERROR;
        if (ex instanceof java.util.concurrent.TimeoutException) return StandardErrorCode.TIMEOUT;
        if (ex instanceof java.util.concurrent.RejectedExecutionException) return StandardErrorCode.RESOURCE_EXHAUSTED;
        if (ex instanceof OutOfMemoryError) return StandardErrorCode.RESOURCE_EXHAUSTED;

        String msg = ex.getMessage() == null ? "" : ex.getMessage().toLowerCase(Locale.ROOT);
        if (msg.contains("security") || msg.contains("rbac") || msg.contains("forbidden")) return StandardErrorCode.SECURITY_DENIED;
        if (msg.contains("mysql") || msg.contains("hikari") || msg.contains("jdbc") || msg.contains("sql")) return StandardErrorCode.DATABASE_ERROR;
        if (msg.contains("integrity") || msg.contains("corrupt") || msg.contains("constraint")) return StandardErrorCode.DATA_INTEGRITY_ERROR;
        if ((msg.contains("chatapi") || msg.contains("chat_api")) || msg.contains("llm")) return StandardErrorCode.LLM_ERROR;
        if (msg.contains("embedding") || msg.contains("vector")) return StandardErrorCode.EMBEDDING_ERROR;
        if (msg.contains("rag") || msg.contains("chunk")) return StandardErrorCode.RAG_ERROR;
        if (msg.contains("memory")) return StandardErrorCode.MEMORY_ERROR;
        if (msg.contains("scheduler") || msg.contains("dependency") || msg.contains("queue")) return StandardErrorCode.SCHEDULER_ERROR;
        if (msg.contains("timeout") || msg.contains("timed out")) return StandardErrorCode.TIMEOUT;
        if (msg.contains("transient") || msg.contains("connection reset") || msg.contains("temporary")) return StandardErrorCode.TRANSIENT_ERROR;
        if (msg.contains("permanent") || msg.contains("file_not_found")) return StandardErrorCode.PERMANENT_ERROR;
        return StandardErrorCode.UNKNOWN_ERROR;
    }

    public List<StandardizedAgentError> recentErrors(int limit) {
        return recentErrors.stream().limit(Math.max(1, limit)).toList();
    }
}
