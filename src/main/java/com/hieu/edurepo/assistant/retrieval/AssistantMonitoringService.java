package com.hieu.edurepo.assistant.retrieval;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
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
    public void recordContextResolution(String type, String source, boolean clarification) {
        if (registry == null) return;
        registry.counter("edurepo.context.resolution", "type", type, "source", source,
                "used", Boolean.toString(!"NONE".equals(type)),
                "clarification", Boolean.toString(clarification), "cost", "UNKNOWN").increment();
        // Deterministic resolution makes no provider call. No usage/pricing => UNKNOWN.
        registry.counter("edurepo.context.model.calls").increment(0);
    }
    private static final Logger log = LoggerFactory.getLogger(AssistantMonitoringService.class);
    private static final AssistantMonitoringService NOOP = new AssistantMonitoringService(null);

    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, LongAdder> strategyCounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LongAdder> evidenceStatusCounts = new ConcurrentHashMap<>();
    private final LongAdder rag5TotalTraces = new LongAdder();
    private final LongAdder rag5TotalSelectedChunks = new LongAdder();
    private final LongAdder rag5CorrectiveTriggered = new LongAdder();
    private final LongAdder rag5CorrectiveRecovered = new LongAdder();
    private final LongAdder rag5CompressionTokensSaved = new LongAdder();
    private final LongAdder rag5RerankCalls = new LongAdder();
    private final LongAdder rag5RerankLatencyTotalMs = new LongAdder();
    private final LongAdder rag5VerificationTotal = new LongAdder();
    private final LongAdder rag5VerificationPassed = new LongAdder();
    private final LongAdder rag5CitationValidChecks = new LongAdder();
    private final LongAdder rag5CitationInvalidChecks = new LongAdder();
    private final AtomicLong rag5LastTraceAtEpochMs = new AtomicLong(0L);

    // ---- AI Agent & Intelligent Tool Calling 6.0 Online Operational Telemetry ----
    private final LongAdder agent6TotalTasks = new LongAdder();
    private final LongAdder agent6CompletedTasks = new LongAdder();
    private final LongAdder agent6PartialTasks = new LongAdder();
    private final LongAdder agent6FailedTasks = new LongAdder();
    private final LongAdder agent6BlockedTasks = new LongAdder();
    private final LongAdder agent6CancelledTasks = new LongAdder();
    private final LongAdder agent6ConfirmationTriggered = new LongAdder();
    private final LongAdder agent6DuplicatePrevented = new LongAdder();
    private final LongAdder agent6TotalToolCalls = new LongAdder();
    private final LongAdder agent6ToolSuccesses = new LongAdder();
    private final LongAdder agent6ToolFailures = new LongAdder();
    private final LongAdder agent6ToolDenials = new LongAdder();
    private final LongAdder agent6ToolCacheHits = new LongAdder();
    private final LongAdder agent6TotalTaskLatencyMs = new LongAdder();
    private final LongAdder agent6TotalToolLatencyMs = new LongAdder();
    private final ConcurrentHashMap<String, LongAdder> agent6ModeCounts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LongAdder> agent6ToolCounts = new ConcurrentHashMap<>();
    private final AtomicLong agent6LastTaskAtEpochMs = new AtomicLong(0L);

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

    /**
     * Records verified Advanced RAG 5.0 pipeline execution trace metrics (zero PII / secrets).
     */
    public void recordRag5Execution(
            String scope,
            String retrievalLevel,
            int subQueriesCount,
            int candidatesFound,
            int selectedChunks,
            String evidenceStatus,
            int correctiveAttempts,
            boolean correctiveRecovered,
            String rerankerUsed,
            long rerankLatencyMs,
            int compressionTokensSaved,
            long totalRetrievalLatencyMs
    ) {
        String safeScope = safeCode(scope, "GLOBAL");
        String safeLevel = safeCode(retrievalLevel, "LEVEL_2_STANDARD_HYBRID");
        String safeEvidence = safeCode(evidenceStatus, "SUFFICIENT_EVIDENCE");
        String safeReranker = safeCode(rerankerUsed, "JAVA_LOCAL");

        rag5TotalTraces.increment();
        rag5TotalSelectedChunks.add(Math.max(0, selectedChunks));
        strategyCounts.computeIfAbsent(safeLevel, k -> new LongAdder()).increment();
        evidenceStatusCounts.computeIfAbsent(safeEvidence, k -> new LongAdder()).increment();
        if (correctiveAttempts > 0) {
            rag5CorrectiveTriggered.increment();
            if (correctiveRecovered) rag5CorrectiveRecovered.increment();
        }
        if (compressionTokensSaved > 0) {
            rag5CompressionTokensSaved.add(compressionTokensSaved);
        }
        if (rerankLatencyMs >= 0 && !"NONE".equals(safeReranker)) {
            rag5RerankCalls.increment();
            rag5RerankLatencyTotalMs.add(rerankLatencyMs);
        }
        rag5LastTraceAtEpochMs.set(System.currentTimeMillis());

        log.info("Assistant rag5_trace: requestId={} scope={} strategy={} subQueries={} candidates={} selected={} evidenceStatus={} correctiveAttempts={} reranker={} rerankMs={} compressionSavedTokens={} retrievalMs={}",
                requestId(), safeScope, safeLevel, Math.max(0, subQueriesCount), Math.max(0, candidatesFound),
                Math.max(0, selectedChunks), safeEvidence, Math.max(0, correctiveAttempts), safeReranker,
                Math.max(0L, rerankLatencyMs), Math.max(0, compressionTokensSaved), Math.max(0L, totalRetrievalLatencyMs));

        if (registry != null) {
            registry.counter("edurepo.assistant.rag5.strategy", "scope", safeScope, "level", safeLevel).increment();
            registry.counter("edurepo.assistant.rag5.evidence", "scope", safeScope, "status", safeEvidence).increment();
            if (correctiveAttempts > 0) {
                registry.counter("edurepo.assistant.rag5.corrective", "recovered", Boolean.toString(correctiveRecovered)).increment();
            }
            if (compressionTokensSaved > 0) {
                registry.counter("edurepo.assistant.rag5.compression.tokens_saved").increment(compressionTokensSaved);
            }
            if (rerankLatencyMs >= 0 && !"NONE".equals(safeReranker)) {
                Timer.builder("edurepo.assistant.rag5.rerank.latency")
                        .tag("reranker", safeReranker)
                        .register(registry)
                        .record(Duration.ofMillis(rerankLatencyMs));
            }
        }
    }

    public void recordAnswerVerification(boolean passed, boolean citationValid, int warningCount) {
        rag5VerificationTotal.increment();
        if (passed) rag5VerificationPassed.increment();
        if (citationValid) rag5CitationValidChecks.increment();
        else rag5CitationInvalidChecks.increment();
        if (registry != null) {
            registry.counter("edurepo.assistant.rag5.verification",
                    "passed", Boolean.toString(passed),
                    "citation_valid", Boolean.toString(citationValid)).increment();
        }
    }

    /** Online operational telemetry snapshot for Admin RAG 5.0 Benchmark Dashboard (never fabricated). */
    public Map<String, Object> rag5Snapshot() {
        long traces = rag5TotalTraces.sum();
        long selectedSum = rag5TotalSelectedChunks.sum();
        long corrTrig = rag5CorrectiveTriggered.sum();
        long corrRec = rag5CorrectiveRecovered.sum();
        long rerankCalls = rag5RerankCalls.sum();
        long rerankMs = rag5RerankLatencyTotalMs.sum();
        long verTotal = rag5VerificationTotal.sum();
        long verPass = rag5VerificationPassed.sum();
        long citValid = rag5CitationValidChecks.sum();
        long citTotal = citValid + rag5CitationInvalidChecks.sum();

        Map<String, Long> strategies = new LinkedHashMap<>();
        for (String key : java.util.List.of("LEVEL_0_DIRECT", "LEVEL_1_FAST_RAG", "LEVEL_2_STANDARD_HYBRID", "LEVEL_3_MULTI_STEP")) {
            strategies.put(key, strategyCounts.getOrDefault(key, new LongAdder()).sum());
        }
        Map<String, Long> evidence = new LinkedHashMap<>();
        for (String key : java.util.List.of("SUFFICIENT_EVIDENCE", "PARTIAL_EVIDENCE", "WEAK_EVIDENCE", "NO_EVIDENCE", "CONFLICTING_EVIDENCE")) {
            evidence.put(key, evidenceStatusCounts.getOrDefault(key, new LongAdder()).sum());
        }

        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("metricsType", "ONLINE_OPERATIONAL");
        snap.put("totalRagTraces", traces);
        snap.put("avgSelectedChunks", traces == 0 ? 0.0 : Math.round((selectedSum * 100.0) / traces) / 100.0);
        snap.put("strategyDistribution", strategies);
        snap.put("evidenceDistribution", evidence);
        snap.put("correctiveTriggeredCount", corrTrig);
        snap.put("correctiveRecoveredCount", corrRec);
        snap.put("correctiveRatePercent", traces == 0 ? 0.0 : Math.round((corrTrig * 10000.0) / traces) / 100.0);
        snap.put("noEvidenceRatePercent", traces == 0 ? 0.0
                : Math.round((evidence.getOrDefault("NO_EVIDENCE", 0L) * 10000.0) / traces) / 100.0);
        snap.put("compressionTokensSavedTotal", rag5CompressionTokensSaved.sum());
        snap.put("avgRerankLatencyMs", rerankCalls == 0 ? 0.0 : Math.round((rerankMs * 100.0) / rerankCalls) / 100.0);
        snap.put("verificationTotal", verTotal);
        snap.put("verificationPassRatePercent", verTotal == 0 ? 100.0 : Math.round((verPass * 10000.0) / verTotal) / 100.0);
        snap.put("citationValidityPercent", citTotal == 0 ? 100.0 : Math.round((citValid * 10000.0) / citTotal) / 100.0);
        snap.put("lastTraceAtEpochMs", rag5LastTraceAtEpochMs.get());
        return snap;
    }

    public void recordAgent6Task(String mode, String finalState, int toolCalls, int modelCalls,
                                 long durationMs, boolean blocked, boolean confirmationRequired) {
        String safeMode = safeCode(mode, "MODE_3_SINGLE_TOOL");
        String safeState = safeCode(finalState, "COMPLETED");
        long safeDuration = Math.max(0L, durationMs);
        agent6TotalTasks.increment();
        agent6TotalTaskLatencyMs.add(safeDuration);
        agent6ModeCounts.computeIfAbsent(safeMode, k -> new LongAdder()).increment();
        if (blocked || "BLOCKED".equals(safeState)) {
            agent6BlockedTasks.increment();
        } else if (confirmationRequired || "WAITING_FOR_CONFIRMATION".equals(safeState)) {
            agent6ConfirmationTriggered.increment();
        } else if ("COMPLETED".equals(safeState)) {
            agent6CompletedTasks.increment();
        } else if ("PARTIALLY_COMPLETED".equals(safeState)) {
            agent6PartialTasks.increment();
        } else if ("CANCELLED".equals(safeState)) {
            agent6CancelledTasks.increment();
        } else {
            agent6FailedTasks.increment();
        }
        agent6LastTaskAtEpochMs.set(System.currentTimeMillis());

        log.info("Assistant agent6_task: requestId={} mode={} finalState={} toolCalls={} modelCalls={} durationMs={}",
                requestId(), safeMode, safeState, Math.max(0, toolCalls), Math.max(0, modelCalls), safeDuration);

        if (registry != null) {
            registry.counter("edurepo.assistant.agent6.tasks", "mode", safeMode, "state", safeState).increment();
            Timer.builder("edurepo.assistant.agent6.task.latency")
                    .tag("mode", safeMode)
                    .register(registry)
                    .record(Duration.ofMillis(safeDuration));
        }
    }

    public void recordAgent6ToolCall(String toolId, String status, long durationMs, boolean cacheHit) {
        String safeTool = (toolId == null || toolId.isBlank()) ? "unknown" : toolId.strip();
        String safeStatus = safeCode(status, "SUCCESS");
        long safeDuration = Math.max(0L, durationMs);
        agent6TotalToolCalls.increment();
        agent6TotalToolLatencyMs.add(safeDuration);
        agent6ToolCounts.computeIfAbsent(safeTool, k -> new LongAdder()).increment();
        if (cacheHit) agent6ToolCacheHits.increment();
        if ("SUCCESS".equals(safeStatus) || "PARTIAL".equals(safeStatus) || "CONFIRMATION_REQUIRED".equals(safeStatus)) {
            agent6ToolSuccesses.increment();
        } else if ("DENIED".equals(safeStatus)) {
            agent6ToolDenials.increment();
        } else {
            agent6ToolFailures.increment();
        }
        if (registry != null) {
            registry.counter("edurepo.assistant.agent6.tools", "tool", safeTool, "status", safeStatus,
                    "cache_hit", Boolean.toString(cacheHit)).increment();
        }
    }

    public void recordAgent6DuplicatePrevented() {
        agent6DuplicatePrevented.increment();
        if (registry != null) {
            registry.counter("edurepo.assistant.agent6.duplicate_prevented").increment();
        }
    }

    /** Online operational telemetry snapshot for Admin AI Agent 6.0 Dashboard (zero fabricated metrics). */
    public Map<String, Object> agent6Snapshot() {
        long totalTasks = agent6TotalTasks.sum();
        long completed = agent6CompletedTasks.sum();
        long partial = agent6PartialTasks.sum();
        long failed = agent6FailedTasks.sum();
        long blocked = agent6BlockedTasks.sum();
        long cancelled = agent6CancelledTasks.sum();
        long confirmations = agent6ConfirmationTriggered.sum();
        long totalTools = agent6TotalToolCalls.sum();
        long toolSuccess = agent6ToolSuccesses.sum();
        long toolFailures = agent6ToolFailures.sum();
        long toolDenials = agent6ToolDenials.sum();
        long toolCacheHits = agent6ToolCacheHits.sum();

        Map<String, Long> modeDist = new LinkedHashMap<>();
        for (String m : java.util.List.of("MODE_0_DIRECT", "MODE_1_LOCAL_TOOL", "MODE_2_STANDARD_RAG",
                "MODE_3_SINGLE_TOOL", "MODE_4_MULTI_TOOL", "MODE_5_BOUNDED_AGENTIC", "MODE_6_CLARIFICATION")) {
            modeDist.put(m, agent6ModeCounts.getOrDefault(m, new LongAdder()).sum());
        }
        Map<String, Long> toolUsage = new LinkedHashMap<>();
        agent6ToolCounts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()))
                .limit(12)
                .forEach(e -> toolUsage.put(e.getKey(), e.getValue().sum()));

        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("metricsType", "ONLINE_OPERATIONAL");
        snap.put("totalTasks", totalTasks);
        snap.put("completedTasks", completed);
        snap.put("partialTasks", partial);
        snap.put("failedTasks", failed);
        snap.put("blockedTasks", blocked);
        snap.put("cancelledTasks", cancelled);
        snap.put("confirmationTriggered", confirmations);
        snap.put("duplicatePrevented", agent6DuplicatePrevented.sum());
        snap.put("taskCompletionRatePercent", totalTasks == 0 ? 100.0
                : Math.round(((completed + partial + confirmations) * 10000.0) / totalTasks) / 100.0);
        snap.put("totalToolCalls", totalTools);
        snap.put("avgToolCallsPerTask", totalTasks == 0 ? 0.0 : Math.round((totalTools * 100.0) / totalTasks) / 100.0);
        snap.put("toolSuccessRatePercent", totalTools == 0 ? 100.0
                : Math.round((toolSuccess * 10000.0) / totalTools) / 100.0);
        snap.put("toolFailureCount", toolFailures);
        snap.put("toolDenialCount", toolDenials);
        snap.put("toolCacheHits", toolCacheHits);
        snap.put("toolCacheHitRatePercent", totalTools == 0 ? 0.0
                : Math.round((toolCacheHits * 10000.0) / totalTools) / 100.0);
        snap.put("avgTaskLatencyMs", totalTasks == 0 ? 0.0
                : Math.round((agent6TotalTaskLatencyMs.sum() * 100.0) / totalTasks) / 100.0);
        snap.put("avgToolLatencyMs", totalTools == 0 ? 0.0
                : Math.round((agent6TotalToolLatencyMs.sum() * 100.0) / totalTools) / 100.0);
        snap.put("modeDistribution", modeDist);
        snap.put("topTools", toolUsage);
        snap.put("lastTaskAtEpochMs", agent6LastTaskAtEpochMs.get());
        return snap;
    }
}
