package com.hieu.edurepo.assistant.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Micrometer metrics & structured event logging for EduRepo AI Response Cache.
 * Emits all 11 required event names without logging secrets or PII.
 */
@Component
public class AiCacheMetrics {

    private static final Logger log = LoggerFactory.getLogger(AiCacheMetrics.class);
    private static final int LATENCY_WINDOW_SIZE = 2000;

    private final Counter hitCounter;
    private final Counter missCounter;
    private final Counter exactHitCounter;
    private final Counter semanticHitCounter;
    private final Counter expiredCounter;
    private final Counter invalidatedCounter;
    private final Counter rejectedCounter;
    private final Counter permissionDeniedCounter;
    private final Counter writeFailedCounter;
    private final Counter singleFlightCounter;
    private final Counter embeddingFailedCounter;

    private final Timer lookupTimer;
    private final Timer embeddingTimer;
    private final Timer vectorSearchTimer;

    private final ConcurrentLinkedDeque<Long> hitLatenciesMs = new ConcurrentLinkedDeque<>();
    private final ConcurrentLinkedDeque<Long> missLatenciesMs = new ConcurrentLinkedDeque<>();
    private final AtomicLong singleFlightCoalescedTotal = new AtomicLong(0);

    @Autowired
    public AiCacheMetrics(MeterRegistry registry) {
        this.hitCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_HIT").register(registry);
        this.missCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_MISS").register(registry);
        this.exactHitCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_EXACT_HIT").register(registry);
        this.semanticHitCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_SEMANTIC_HIT").register(registry);
        this.expiredCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_EXPIRED").register(registry);
        this.invalidatedCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_INVALIDATED").register(registry);
        this.rejectedCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_REJECTED").register(registry);
        this.permissionDeniedCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_PERMISSION_DENIED").register(registry);
        this.writeFailedCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_WRITE_FAILED").register(registry);
        this.singleFlightCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_SINGLE_FLIGHT").register(registry);
        this.embeddingFailedCounter = Counter.builder("edurepo.ai.cache.events").tag("event", "AI_CACHE_EMBEDDING_FAILED").register(registry);

        this.lookupTimer = Timer.builder("edurepo.ai.cache.lookup.duration")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
        this.embeddingTimer = Timer.builder("edurepo.ai.cache.embedding.duration")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
        this.vectorSearchTimer = Timer.builder("edurepo.ai.cache.vector_search.duration")
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry);
    }

    public void recordExactHit(String layer, Long cacheId, String scope, long latencyMs) {
        hitCounter.increment();
        exactHitCounter.increment();
        lookupTimer.record(latencyMs, TimeUnit.MILLISECONDS);
        pushLatency(hitLatenciesMs, latencyMs);
        log.info("AI_CACHE_EXACT_HIT layer={} cacheId={} scope={} latencyMs={}", layer, cacheId, scope, latencyMs);
        log.debug("AI_CACHE_HIT type=EXACT cacheId={} latencyMs={}", cacheId, latencyMs);
    }

    public void recordSemanticHit(Long cacheId, String scope, double similarity, long latencyMs) {
        hitCounter.increment();
        semanticHitCounter.increment();
        lookupTimer.record(latencyMs, TimeUnit.MILLISECONDS);
        pushLatency(hitLatenciesMs, latencyMs);
        log.info("AI_CACHE_SEMANTIC_HIT cacheId={} scope={} similarity={} latencyMs={}",
                cacheId, scope, String.format("%.4f", similarity), latencyMs);
    }

    public void recordMiss(String scope, long latencyMs) {
        missCounter.increment();
        pushLatency(missLatenciesMs, latencyMs);
        log.info("AI_CACHE_MISS scope={} latencyMs={}", scope, latencyMs);
    }

    public void recordExpired(Long cacheId) {
        expiredCounter.increment();
        log.info("AI_CACHE_EXPIRED cacheId={}", cacheId);
    }

    public void recordInvalidated(int count, String reason) {
        if (count > 0) invalidatedCounter.increment(count);
        log.info("AI_CACHE_INVALIDATED count={} reason={}", count, reason);
    }

    public void recordRejected(String stage, String reason) {
        rejectedCounter.increment();
        log.info("AI_CACHE_REJECTED stage={} reason={}", stage, reason);
    }

    public void recordPermissionDenied(Long cacheId, String expectedScope) {
        permissionDeniedCounter.increment();
        log.warn("AI_CACHE_PERMISSION_DENIED cacheId={} scope={}", cacheId, expectedScope);
    }

    public void recordWriteFailed(String reason) {
        writeFailedCounter.increment();
        log.warn("AI_CACHE_WRITE_FAILED reason={}", reason);
    }

    public void recordSingleFlightCoalesced(String keyPrefix, long waitMs) {
        singleFlightCounter.increment();
        singleFlightCoalescedTotal.incrementAndGet();
        log.info("AI_CACHE_SINGLE_FLIGHT keyPrefix={} waitMs={}", keyPrefix, waitMs);
    }

    public void recordEmbeddingFailed(String reason) {
        embeddingFailedCounter.increment();
        log.warn("AI_CACHE_EMBEDDING_FAILED reason={}", reason);
    }

    public void recordEmbeddingDuration(long durationNanos) {
        embeddingTimer.record(durationNanos, TimeUnit.NANOSECONDS);
    }

    public void recordVectorSearchDuration(long durationNanos) {
        vectorSearchTimer.record(durationNanos, TimeUnit.NANOSECONDS);
    }

    public long getSingleFlightCoalescedTotal() {
        return singleFlightCoalescedTotal.get();
    }

    public LatencySummary getHitLatencySummary() {
        return computeSummary(hitLatenciesMs);
    }

    public LatencySummary getMissLatencySummary() {
        return computeSummary(missLatenciesMs);
    }

    /** Real-time snapshot of Exact &amp; Semantic Cache hit rates for Memory Agent 7.0 analytics. */
    public java.util.Map<String, Object> snapshot() {
        double exactHits = exactHitCounter.count();
        double semanticHits = semanticHitCounter.count();
        double totalHits = hitCounter.count();
        double totalMisses = missCounter.count();
        double totalLookups = totalHits + totalMisses;
        double exactRate = totalLookups <= 0.0 ? 0.0 : Math.round((exactHits * 1000.0) / totalLookups) / 10.0;
        double semanticRate = totalLookups <= 0.0 ? 0.0 : Math.round((semanticHits * 1000.0) / totalLookups) / 10.0;
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("exactHits", (long) exactHits);
        out.put("semanticHits", (long) semanticHits);
        out.put("totalHits", (long) totalHits);
        out.put("totalMisses", (long) totalMisses);
        out.put("exactHitRatePercent", exactRate);
        out.put("semanticHitRatePercent", semanticRate);
        return out;
    }

    public record LatencySummary(double avgMs, long p50Ms, long p95Ms, long p99Ms, int sampleCount) {}

    private void pushLatency(ConcurrentLinkedDeque<Long> deque, long ms) {
        deque.addLast(Math.max(0L, ms));
        while (deque.size() > LATENCY_WINDOW_SIZE) {
            deque.pollFirst();
        }
    }

    private LatencySummary computeSummary(ConcurrentLinkedDeque<Long> deque) {
        Long[] arr = deque.toArray(new Long[0]);
        if (arr.length == 0) {
            return new LatencySummary(0.0, 0L, 0L, 0L, 0);
        }
        Arrays.sort(arr);
        long sum = 0;
        for (Long v : arr) sum += v;
        double avg = (double) sum / arr.length;
        return new LatencySummary(
                Math.round(avg * 100.0) / 100.0,
                percentile(arr, 0.50),
                percentile(arr, 0.95),
                percentile(arr, 0.99),
                arr.length
        );
    }

    private long percentile(Long[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        idx = Math.max(0, Math.min(sorted.length - 1, idx));
        return sorted[idx];
    }
}
