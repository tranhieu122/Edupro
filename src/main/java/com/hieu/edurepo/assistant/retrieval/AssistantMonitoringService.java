package com.hieu.edurepo.assistant.retrieval;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Structured operational logging and Micrometer metrics for the EduRepo RAG assistant.
 * Never logs API keys, bearer tokens, session cookies, private file tokens, document text,
 * user questions, or internal filesystem paths. All trace identifiers are hashed/shortened.
 */
@Component
public class AssistantMonitoringService {
    private static final Logger log = LoggerFactory.getLogger(AssistantMonitoringService.class);
    private static final AssistantMonitoringService NOOP = new AssistantMonitoringService(null);

    private final MeterRegistry registry;

    @Autowired
    public AssistantMonitoringService(@Autowired(required = false) MeterRegistry registry) {
        this.registry = registry;
    }

    public static AssistantMonitoringService noop() {
        return NOOP;
    }

    /** Returns a short deterministic SHA-256 reference so raw tokens/UUIDs are never logged. */
    public static String safeId(String raw) {
        if (raw == null || raw.isBlank()) return "none";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String safeCode(String code, String fallback) {
        if (code != null && code.matches("[A-Z0-9_]{2,60}")) return code;
        return fallback;
    }

    private static String requestId() {
        String id = MDC.get("requestId");
        return (id == null || id.isBlank()) ? "none" : safeId(id);
    }

    public void recordOpenAiRequest(String operation, String model, int httpStatus,
                                    long latencyMs, int retryCount, String errorCode) {
        String op = (operation == null || operation.isBlank()) ? "unknown" : operation;
        String safeModel = (model == null || model.isBlank()) ? "unknown" : model;
        String code = safeCode(errorCode, "NONE");
        long safeLatency = Math.max(0L, latencyMs);
        int safeRetries = Math.max(0, retryCount);

        if ("NONE".equals(code) && httpStatus >= 200 && httpStatus < 300) {
            log.info("Assistant openai_request: requestId={} provider=openai operation={} model={} httpStatus={} latencyMs={} retryCount={} errorCode={}",
                    requestId(), op, safeModel, httpStatus, safeLatency, safeRetries, code);
        } else {
            log.warn("Assistant openai_request: requestId={} provider=openai operation={} model={} httpStatus={} latencyMs={} retryCount={} errorCode={}",
                    requestId(), op, safeModel, httpStatus, safeLatency, safeRetries, code);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.openai.requests",
                    "provider", "openai",
                    "operation", op,
                    "model", safeModel,
                    "http_status", Integer.toString(httpStatus),
                    "error_code", code).increment();
            Timer.builder("edurepo.assistant.openai.latency")
                    .tag("provider", "openai")
                    .tag("operation", op)
                    .tag("model", safeModel)
                    .register(registry)
                    .record(Duration.ofMillis(safeLatency));
        }
    }

    public void recordEmbedding(String model, int dimensions, int chunkCount,
                                int validVectors, int invalidVectors, String status, String errorCode) {
        String safeModel = (model == null || model.isBlank()) ? "unknown" : model;
        String safeStatus = safeCode(status, "UNKNOWN");
        String code = safeCode(errorCode, "NONE");

        if ("READY".equals(safeStatus)) {
            log.info("Assistant embedding_event: requestId={} model={} dimensions={} chunks={} validVectors={} invalidVectors={} status={} errorCode={}",
                    requestId(), safeModel, dimensions, chunkCount, validVectors, invalidVectors, safeStatus, code);
        } else {
            log.warn("Assistant embedding_event: requestId={} model={} dimensions={} chunks={} validVectors={} invalidVectors={} status={} errorCode={}",
                    requestId(), safeModel, dimensions, chunkCount, validVectors, invalidVectors, safeStatus, code);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.embedding.batches",
                    "model", safeModel,
                    "dimensions", Integer.toString(dimensions),
                    "status", safeStatus,
                    "error_code", code).increment();
            if (validVectors > 0) {
                registry.counter("edurepo.assistant.embedding.vectors",
                        "model", safeModel, "result", "valid").increment(validVectors);
            }
            if (invalidVectors > 0) {
                registry.counter("edurepo.assistant.embedding.vectors",
                        "model", safeModel, "result", "invalid").increment(invalidVectors);
            }
            if ("KEYWORD_FALLBACK".equals(safeStatus)) {
                registry.counter("edurepo.assistant.embedding.fallback",
                        "error_code", code).increment();
            }
        }
    }

    public void recordCacheAccess(String region, boolean hit) {
        if (registry != null && "embedding_query".equals(region))
            registry.counter("edurepo.assistant.cache.access", "region", region,
                    "result", hit ? "hit" : "miss").increment();
    }

    public void recordResponse(String scope, String status, long latencyMs) {
        if (registry == null) return;
        String safeScope = "DOCUMENT".equals(scope) ? "DOCUMENT" : "GLOBAL";
        String outcome = "NO_EVIDENCE".equals(status) ? "NO_EVIDENCE"
                : "ERROR".equals(status) ? "ERROR" : "COMPLETED";
        registry.counter("edurepo.assistant.responses", "scope", safeScope, "outcome", outcome).increment();
        Timer.builder("edurepo.assistant.response.latency")
                .publishPercentiles(0.5, 0.95)
                .register(registry).record(Duration.ofMillis(Math.max(0, latencyMs)));
    }

    /**
     * Ghi nhận các chỉ số hiệu năng streaming chuẩn Production: TTFT (Time To First Token),
     * tổng thời gian stream và tỷ lệ COMPLETED / CANCELLED / ERROR (không bao giờ ghi nội dung nhạy cảm).
     */
    public void recordStreamMetrics(String mode, String outcome, long ttftMs, long totalLatencyMs) {
        String safeMode = safeCode(mode, "RAG_STREAM");
        String safeOutcome = safeCode(outcome, "COMPLETED");
        if (registry != null) {
            registry.counter("edurepo.assistant.stream.requests",
                    "mode", safeMode,
                    "outcome", safeOutcome).increment();
            if (ttftMs >= 0L) {
                Timer.builder("edurepo.assistant.stream.ttft")
                        .tag("mode", safeMode)
                        .publishPercentiles(0.5, 0.95)
                        .register(registry)
                        .record(Duration.ofMillis(ttftMs));
            }
            if (totalLatencyMs >= 0L) {
                Timer.builder("edurepo.assistant.stream.duration")
                        .tag("mode", safeMode)
                        .tag("outcome", safeOutcome)
                        .publishPercentiles(0.5, 0.95)
                        .register(registry)
                        .record(Duration.ofMillis(totalLatencyMs));
            }
        }
    }

    public void recordTokenUsage(String operation, int inputTokens, int outputTokens) {
        if (registry == null) return;
        String safeOperation = "embedding".equals(operation) ? "embedding" : "chat";
        if (inputTokens > 0)
            registry.counter("edurepo.assistant.tokens", "operation", safeOperation, "direction", "input")
                    .increment(inputTokens);
        if (outputTokens > 0)
            registry.counter("edurepo.assistant.tokens", "operation", safeOperation, "direction", "output")
                    .increment(outputTokens);
    }

    public void recordRetrieval(String scope, String retrievalMode, int candidates, int selected,
                                int permissionRejected, int staleRejected, boolean noEvidence, long latencyMs) {
        String safeScope = (scope == null || scope.isBlank()) ? "UNKNOWN" : scope;
        String mode = safeCode(retrievalMode, "KEYWORD_FALLBACK");
        String outcome = noEvidence ? "NO_EVIDENCE" : "EVIDENCE";
        long safeLatency = Math.max(0L, latencyMs);

        log.info("Assistant retrieval_event: requestId={} scope={} retrievalMode={} candidates={} selected={} permissionRejected={} staleRejected={} outcome={} latencyMs={}",
                requestId(), safeScope, mode, Math.max(0, candidates), Math.max(0, selected),
                Math.max(0, permissionRejected), Math.max(0, staleRejected), outcome, safeLatency);

        if (registry != null) {
            registry.counter("edurepo.assistant.retrieval.requests",
                    "scope", safeScope,
                    "mode", mode,
                    "outcome", outcome).increment();
            if (permissionRejected > 0) {
                registry.counter("edurepo.assistant.retrieval.rejected",
                        "scope", safeScope, "reason", "PERMISSION").increment(permissionRejected);
            }
            if (staleRejected > 0) {
                registry.counter("edurepo.assistant.retrieval.rejected",
                        "scope", safeScope, "reason", "STALE_INDEX").increment(staleRejected);
            }
            if (noEvidence) {
                registry.counter("edurepo.assistant.retrieval.no_evidence",
                        "scope", safeScope, "mode", mode).increment();
            }
            Timer.builder("edurepo.assistant.retrieval.latency")
                    .tag("scope", safeScope)
                    .tag("mode", mode)
                    .register(registry)
                    .record(Duration.ofMillis(safeLatency));
        }
    }

    public void recordIndex(String status, String indexId, long documentId, Instant startedAt,
                            Instant finishedAt, int succeededChunks, int failedChunks, String errorCode) {
        String safeStatus = safeCode(status, "UNKNOWN");
        String code = safeCode(errorCode, "NONE");
        long durationMs = (startedAt != null && finishedAt != null)
                ? Math.max(0L, Duration.between(startedAt, finishedAt).toMillis()) : 0L;

        if ("INDEX_FAILED".equals(safeStatus) || "NO_CHUNKS".equals(safeStatus)) {
            log.warn("Assistant index_event: requestId={} status={} indexRef={} documentId={} startedAt={} finishedAt={} durationMs={} succeededChunks={} failedChunks={} errorCode={}",
                    requestId(), safeStatus, safeId(indexId), documentId,
                    startedAt == null ? "none" : startedAt,
                    finishedAt == null ? "none" : finishedAt,
                    durationMs, Math.max(0, succeededChunks), Math.max(0, failedChunks), code);
        } else {
            log.info("Assistant index_event: requestId={} status={} indexRef={} documentId={} startedAt={} finishedAt={} durationMs={} succeededChunks={} failedChunks={} errorCode={}",
                    requestId(), safeStatus, safeId(indexId), documentId,
                    startedAt == null ? "none" : startedAt,
                    finishedAt == null ? "none" : finishedAt,
                    durationMs, Math.max(0, succeededChunks), Math.max(0, failedChunks), code);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.index.jobs",
                    "status", safeStatus,
                    "error_code", code).increment();
            if (succeededChunks > 0) {
                registry.counter("edurepo.assistant.index.chunks", "result", "succeeded").increment(succeededChunks);
            }
            if (failedChunks > 0) {
                registry.counter("edurepo.assistant.index.chunks", "result", "failed").increment(failedChunks);
            }
            if (startedAt != null && finishedAt != null) {
                Timer.builder("edurepo.assistant.index.duration")
                        .tag("status", safeStatus)
                        .register(registry)
                        .record(Duration.ofMillis(durationMs));
            }
        }
    }

    public void recordCitation(String event, String messageId, int sourceNumber, String locationType) {
        String safeEvent = safeCode(event, "UNKNOWN");
        String safeLocation = safeCode(locationType, "UNKNOWN");

        if ("HIGHLIGHT_AVAILABLE".equals(safeEvent)) {
            log.info("Assistant citation_event: requestId={} event={} messageRef={} sourceNumber={} locationType={}",
                    requestId(), safeEvent, safeId(messageId), sourceNumber, safeLocation);
        } else {
            log.warn("Assistant citation_event: requestId={} event={} messageRef={} sourceNumber={} locationType={}",
                    requestId(), safeEvent, safeId(messageId), sourceNumber, safeLocation);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.citation.events",
                    "event", safeEvent,
                    "location_type", safeLocation).increment();
        }
    }

    public void recordPrivateFile(String event, String tokenOrRef, String errorCode) {
        String safeEvent = safeCode(event, "UNKNOWN");
        String code = safeCode(errorCode, "NONE");

        if ("UPLOAD_SUCCESS".equals(safeEvent) || "CLEANUP_SUCCESS".equals(safeEvent)) {
            log.info("Assistant private_file_event: requestId={} event={} fileRef={} errorCode={}",
                    requestId(), safeEvent, safeId(tokenOrRef), code);
        } else {
            log.warn("Assistant private_file_event: requestId={} event={} fileRef={} errorCode={}",
                    requestId(), safeEvent, safeId(tokenOrRef), code);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.private_file.events",
                    "event", safeEvent,
                    "error_code", code).increment();
        }
    }

    public void recordFeedback(String event, String messageId, String rating) {
        String safeEvent = safeCode(event, "UNKNOWN");
        String safeRating = ("HELPFUL".equals(rating) || "UNHELPFUL".equals(rating)) ? rating : "NONE";

        if ("SUBMITTED".equals(safeEvent)) {
            log.info("Assistant feedback_event: requestId={} event={} messageRef={} rating={}",
                    requestId(), safeEvent, safeId(messageId), safeRating);
        } else {
            log.warn("Assistant feedback_event: requestId={} event={} messageRef={} rating={}",
                    requestId(), safeEvent, safeId(messageId), safeRating);
        }

        if (registry != null) {
            registry.counter("edurepo.assistant.feedback.events",
                    "event", safeEvent).increment();
        }
    }
}
