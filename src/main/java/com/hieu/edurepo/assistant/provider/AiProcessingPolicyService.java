package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AiProcessingMode;
import org.springframework.stereotype.Service;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Quản lý chính sách AI Processing Mode (LOCAL / HYBRID / ADVANCED),
 * Circuit Breaker cho OpenAI provider và đo lường hiệu năng/tài nguyên thực tế.
 */
@Service
public class AiProcessingPolicyService {

    public enum ProcessingSource {
        LOCAL_ENGINE("Local Engine"),
        MEMORY_CACHE("Memory Cache"),
        HYBRID_RETRIEVAL("Hybrid Retrieval"),
        OPENAI("OpenAI"),
        MIXED_PROCESSING("Mixed Processing");

        private final String label;
        ProcessingSource(String label) { this.label = label; }
        public String label() { return label; }
    }

    public record TelemetrySnapshot(
            String processingMode,
            String embeddingProviderMode,
            long totalQueries,
            long localQueries,
            long openAiQueries,
            double zeroApiCallRatePercent,
            long localEmbeddingCount,
            long fallbackCount,
            boolean openAiCircuitOpen,
            int consecutiveOpenAiFailures,
            String lastOpenAiError,
            Map<String, Long> providerErrors,
            long p50LatencyMs,
            long p95LatencyMs,
            long p99LatencyMs,
            double processCpuLoadPercent,
            long usedMemoryMb,
            long maxMemoryMb,
            double memoryUsagePercent,
            String updatedBy,
            String updatedAt
    ) {}

    private static final int LATENCY_WINDOW = 512;

    private final AssistantProperties properties;
    private final AtomicReference<AiProcessingMode> runtimeMode;
    private final AtomicReference<String> updatedBy = new AtomicReference<>("system-default");
    private final AtomicReference<Instant> updatedAt = new AtomicReference<>(Instant.now());

    // Circuit breaker state for OpenAI
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong circuitOpenUntilMs = new AtomicLong(0L);
    private final AtomicReference<String> lastOpenAiError = new AtomicReference<>("NONE");

    // Live telemetry counters (real runtime measurements, never fabricated)
    private final AtomicLong totalQueries = new AtomicLong(0);
    private final AtomicLong localQueries = new AtomicLong(0);
    private final AtomicLong openAiQueries = new AtomicLong(0);
    private final AtomicLong localEmbeddingCount = new AtomicLong(0);
    private final AtomicLong fallbackCount = new AtomicLong(0);
    private final ConcurrentHashMap<String, AtomicLong> providerErrors = new ConcurrentHashMap<>();

    // Bounded ring buffer for real P50/P95/P99 latencies
    private final long[] latencyRing = new long[LATENCY_WINDOW];
    private final AtomicInteger latencyCursor = new AtomicInteger(0);
    private final AtomicInteger latencySamples = new AtomicInteger(0);

    public AiProcessingPolicyService(AssistantProperties properties) {
        this.properties = properties;
        this.runtimeMode = new AtomicReference<>(
                AiProcessingMode.parseOrDefault(properties.getProcessingMode(), AiProcessingMode.HYBRID));
    }

    public AiProcessingMode currentMode() {
        return runtimeMode.get();
    }

    public boolean isStrictLocal() {
        return runtimeMode.get() == AiProcessingMode.LOCAL;
    }

    public boolean isOpenAiAllowed() {
        return runtimeMode.get() != AiProcessingMode.LOCAL;
    }

    /** Only ROLE_ADMIN controllers should call this method. */
    public AiProcessingMode updateMode(AiProcessingMode newMode, String actorUsername) {
        Objects.requireNonNull(newMode, "newMode is required");
        runtimeMode.set(newMode);
        properties.setProcessingMode(newMode.name());
        updatedBy.set(actorUsername != null && !actorUsername.isBlank() ? actorUsername : "admin");
        updatedAt.set(Instant.now());
        if (newMode != AiProcessingMode.LOCAL) {
            resetCircuitBreaker();
        }
        return newMode;
    }

    public boolean isOpenAiCircuitOpen() {
        long openUntil = circuitOpenUntilMs.get();
        if (openUntil <= 0L) return false;
        if (System.currentTimeMillis() >= openUntil) {
            // Half-open transition: allow next probe attempt
            circuitOpenUntilMs.compareAndSet(openUntil, 0L);
            return false;
        }
        return true;
    }

    public void recordOpenAiSuccess() {
        consecutiveFailures.set(0);
        circuitOpenUntilMs.set(0L);
        lastOpenAiError.set("NONE");
    }

    public void recordOpenAiFailure(String errorCode) {
        String safeCode = (errorCode == null || errorCode.isBlank()) ? "OPENAI_UNAVAILABLE" : errorCode;
        lastOpenAiError.set(safeCode);
        providerErrors.computeIfAbsent("openai:" + safeCode, k -> new AtomicLong()).incrementAndGet();
        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= properties.getCircuitBreakerFailureThreshold()) {
            long openMs = properties.getCircuitBreakerOpenSeconds() * 1000L;
            circuitOpenUntilMs.set(System.currentTimeMillis() + openMs);
        }
    }

    public void recordProviderError(String provider, String errorCode) {
        String key = (provider == null ? "unknown" : provider) + ":" + (errorCode == null ? "ERROR" : errorCode);
        providerErrors.computeIfAbsent(key, k -> new AtomicLong()).incrementAndGet();
    }

    public void resetCircuitBreaker() {
        consecutiveFailures.set(0);
        circuitOpenUntilMs.set(0L);
    }

    public void recordQueryHandled(ProcessingSource source, long latencyMs) {
        totalQueries.incrementAndGet();
        if (source == ProcessingSource.OPENAI || source == ProcessingSource.MIXED_PROCESSING) {
            openAiQueries.incrementAndGet();
        } else {
            localQueries.incrementAndGet();
        }
        recordLatency(latencyMs);
    }

    public void recordLocalEmbeddings(int count) {
        if (count > 0) {
            localEmbeddingCount.addAndGet(count);
        }
    }

    public void recordFallback(String reason) {
        fallbackCount.incrementAndGet();
        if (reason != null && !reason.isBlank()) {
            providerErrors.computeIfAbsent("fallback:" + reason, k -> new AtomicLong()).incrementAndGet();
        }
    }

    public void recordLatency(long latencyMs) {
        long clamped = Math.max(0L, latencyMs);
        int idx = Math.floorMod(latencyCursor.getAndIncrement(), LATENCY_WINDOW);
        latencyRing[idx] = clamped;
        latencySamples.updateAndGet(prev -> Math.min(LATENCY_WINDOW, prev + 1));
    }

    public TelemetrySnapshot snapshot() {
        long total = totalQueries.get();
        long local = localQueries.get();
        long openAi = openAiQueries.get();
        double zeroRate = total > 0 ? Math.round((local * 1000.0) / total) / 10.0 : 100.0;

        long[] sortedLatencies = copySortedLatencies();
        long p50 = percentile(sortedLatencies, 0.50);
        long p95 = percentile(sortedLatencies, 0.95);
        long p99 = percentile(sortedLatencies, 0.99);

        Runtime rt = Runtime.getRuntime();
        long maxMemMb = Math.max(1L, rt.maxMemory() / (1024L * 1024L));
        long usedMemMb = Math.max(0L, (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L));
        double memPct = Math.round((usedMemMb * 1000.0) / maxMemMb) / 10.0;
        double cpuPct = readProcessCpuLoadPercent();

        Map<String, Long> errMap = new LinkedHashMap<>();
        providerErrors.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> errMap.put(e.getKey(), e.getValue().get()));

        return new TelemetrySnapshot(
                runtimeMode.get().name(),
                properties.getEmbeddingProviderMode(),
                total,
                local,
                openAi,
                zeroRate,
                localEmbeddingCount.get(),
                fallbackCount.get(),
                isOpenAiCircuitOpen(),
                consecutiveFailures.get(),
                lastOpenAiError.get(),
                Map.copyOf(errMap),
                p50,
                p95,
                p99,
                cpuPct,
                usedMemMb,
                maxMemMb,
                memPct,
                updatedBy.get(),
                updatedAt.get().toString()
        );
    }

    private long[] copySortedLatencies() {
        int n = latencySamples.get();
        if (n <= 0) return new long[0];
        long[] copy = Arrays.copyOf(latencyRing, n);
        Arrays.sort(copy);
        return copy;
    }

    private static long percentile(long[] sorted, double p) {
        if (sorted.length == 0) return 0L;
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
    }

    private static double readProcessCpuLoadPercent() {
        try {
            var bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sunOs) {
                double load = sunOs.getProcessCpuLoad();
                if (load >= 0.0 && Double.isFinite(load)) {
                    return Math.round(load * 1000.0) / 10.0;
                }
            }
        } catch (Throwable ignored) {
            // Fall back safely on restricted JVMs
        }
        return -1.0;
    }
}
