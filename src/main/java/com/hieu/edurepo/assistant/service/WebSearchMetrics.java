package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.WebSearchProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thu thập chỉ số Micrometer chi tiết cho pipeline tìm kiếm Internet của Admin:
 * latency từng giai đoạn, TTFT, P50/P95/P99, cache hit/miss, số lượt gọi OpenAI/web_search,
 * token usage và chi phí ước tính. Không lưu nội dung câu hỏi hay thông tin nhạy cảm.
 */
@Component
public class WebSearchMetrics {

    private static final WebSearchMetrics NOOP = new WebSearchMetrics(null, new WebSearchProperties());

    private final MeterRegistry registry;
    private final WebSearchProperties properties;
    private final LongAdder estimatedMicroDollars = new LongAdder();

    @Autowired
    public WebSearchMetrics(@Autowired(required = false) MeterRegistry registry,
                            WebSearchProperties properties) {
        this.registry = registry;
        this.properties = properties != null ? properties : new WebSearchProperties();
    }

    public static WebSearchMetrics noop() {
        return NOOP;
    }

    public void recordStageLatency(String stage, long millis) {
        if (registry == null || stage == null || stage.isBlank()) return;
        Timer.builder("edurepo.websearch.stage.latency")
                .tag("stage", stage)
                .publishPercentiles(0.5, 0.95)
                .register(registry)
                .record(Duration.ofMillis(Math.max(0L, millis)));
    }

    public void recordTotalResponse(SearchStrategy strategy, String outcome, long totalMs, long ttftMs) {
        if (registry == null) return;
        String strat = strategy == null ? SearchStrategy.FAST_SEARCH.name() : strategy.name();
        String safeOutcome = outcome == null ? "ERROR" : outcome;
        registry.counter("edurepo.websearch.requests",
                "strategy", strat,
                "outcome", safeOutcome).increment();
        Timer.builder("edurepo.websearch.total.latency")
                .tag("strategy", strat)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry)
                .record(Duration.ofMillis(Math.max(0L, totalMs)));
        if (ttftMs > 0) {
            Timer.builder("edurepo.websearch.ttft.latency")
                    .tag("strategy", strat)
                    .publishPercentiles(0.5, 0.95, 0.99)
                    .register(registry)
                    .record(Duration.ofMillis(ttftMs));
        }
    }

    public void recordProviderUsage(String stage, int openAiCalls, int webSearchCalls,
                                    int inputTokens, int outputTokens) {
        recordProviderUsage(stage, openAiCalls, webSearchCalls, inputTokens, 0, outputTokens, 0);
    }

    public double estimateCostUsd(int inputTokens, int cachedInputTokens, int outputTokens, int webSearchCalls) {
        int safeIn = Math.max(0, inputTokens);
        int safeCached = Math.min(safeIn, Math.max(0, cachedInputTokens));
        int uncachedIn = safeIn - safeCached;
        return (uncachedIn * properties.getInputPricePerMillionUsd()
                + safeCached * properties.getCachedInputPricePerMillionUsd()
                + Math.max(0, outputTokens) * properties.getOutputPricePerMillionUsd()) / 1_000_000.0
                + Math.max(0, webSearchCalls) * properties.getWebSearchCallPriceUsd();
    }

    public void recordProviderUsage(String stage, int openAiCalls, int webSearchCalls,
                                    int inputTokens, int cachedInputTokens,
                                    int outputTokens, int reasoningTokens) {
        double costUsd = estimateCostUsd(inputTokens, cachedInputTokens, outputTokens, webSearchCalls);
        estimatedMicroDollars.add(Math.round(costUsd * 1_000_000.0));
        if (registry == null) return;
        String safeStage = stage == null ? "unknown" : stage;
        if (openAiCalls > 0) {
            registry.counter("edurepo.websearch.openai.calls", "stage", safeStage).increment(openAiCalls);
        }
        if (webSearchCalls > 0) {
            registry.counter("edurepo.websearch.tool.calls", "stage", safeStage).increment(webSearchCalls);
        }
        if (inputTokens > 0) {
            registry.counter("edurepo.websearch.tokens", "direction", "input").increment(inputTokens);
        }
        if (cachedInputTokens > 0) {
            registry.counter("edurepo.websearch.tokens", "direction", "cached_input").increment(cachedInputTokens);
        }
        if (outputTokens > 0) {
            registry.counter("edurepo.websearch.tokens", "direction", "output").increment(outputTokens);
        }
        if (reasoningTokens > 0) {
            registry.counter("edurepo.websearch.tokens", "direction", "reasoning").increment(reasoningTokens);
        }
    }

    public void recordFallback(String reason) {
        if (registry == null) return;
        registry.counter("edurepo.websearch.fallbacks",
                "reason", reason == null || reason.isBlank() ? "UNKNOWN" : reason).increment();
    }

    public void recordCacheAccess(String region, boolean hit) {
        if (registry == null) return;
        registry.counter("edurepo.websearch.cache.access",
                "region", region == null ? "search" : region,
                "result", hit ? "hit" : "miss").increment();
    }

    public void recordTimeout(SearchStrategy strategy) {
        if (registry == null) return;
        registry.counter("edurepo.websearch.timeouts",
                "strategy", strategy == null ? SearchStrategy.FAST_SEARCH.name() : strategy.name()).increment();
    }

    public void recordError(SearchStrategy strategy, String code) {
        if (registry == null) return;
        registry.counter("edurepo.websearch.errors",
                "strategy", strategy == null ? SearchStrategy.FAST_SEARCH.name() : strategy.name(),
                "code", code == null ? "UNKNOWN" : code).increment();
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> map = new LinkedHashMap<>();
        long totalRequests = Math.round(sumCounter("edurepo.websearch.requests", null, null));
        long successCount = Math.round(sumCounter("edurepo.websearch.requests", "outcome", "SUCCESS"));
        long partialCount = Math.round(sumCounter("edurepo.websearch.requests", "outcome", "PARTIAL"));
        long timeoutCount = Math.round(sumCounter("edurepo.websearch.timeouts", null, null));
        long errorCount = Math.round(sumCounter("edurepo.websearch.errors", null, null));

        long fastCount = Math.round(sumCounter("edurepo.websearch.requests", "strategy", "FAST_SEARCH"));
        long balancedCount = Math.round(sumCounter("edurepo.websearch.requests", "strategy", "BALANCED_SEARCH"));
        long deepCount = Math.round(sumCounter("edurepo.websearch.requests", "strategy", "DEEP_SEARCH"));

        long cacheHits = Math.round(sumCounter("edurepo.websearch.cache.access", "result", "hit"));
        long cacheMisses = Math.round(sumCounter("edurepo.websearch.cache.access", "result", "miss"));
        long cacheTotal = cacheHits + cacheMisses;

        long openAiCalls = Math.round(sumCounter("edurepo.websearch.openai.calls", null, null));
        long webSearchCalls = Math.round(sumCounter("edurepo.websearch.tool.calls", null, null));
        long inputTokens = Math.round(sumCounter("edurepo.websearch.tokens", "direction", "input"));
        long cachedInputTokens = Math.round(sumCounter("edurepo.websearch.tokens", "direction", "cached_input"));
        long outputTokens = Math.round(sumCounter("edurepo.websearch.tokens", "direction", "output"));
        long reasoningTokens = Math.round(sumCounter("edurepo.websearch.tokens", "direction", "reasoning"));
        long fallbackCount = Math.round(sumCounter("edurepo.websearch.fallbacks", null, null));

        PercentileStats totalStats = aggregateTimers("edurepo.websearch.total.latency");
        PercentileStats ttftStats = aggregateTimers("edurepo.websearch.ttft.latency");

        Map<String, Long> stageMeanMs = new LinkedHashMap<>();
        for (String stage : new String[]{"routing", "context_retrieval", "planning", "web_search", "source_validation", "synthesis"}) {
            Timer timer = registry == null ? null : registry.find("edurepo.websearch.stage.latency").tag("stage", stage).timer();
            stageMeanMs.put(stage, timer == null || timer.count() == 0 ? 0L : Math.round(timer.mean(TimeUnit.MILLISECONDS)));
        }

        double totalCostUsd = estimatedMicroDollars.sum() / 1_000_000.0;

        map.put("totalRequests", totalRequests);
        map.put("successCount", successCount + partialCount);
        map.put("successRatePercent", totalRequests == 0 ? 0 : Math.round((successCount + partialCount) * 100.0 / totalRequests));
        map.put("timeoutCount", timeoutCount);
        map.put("timeoutRatePercent", totalRequests == 0 ? 0 : Math.round(timeoutCount * 100.0 / totalRequests));
        map.put("errorCount", errorCount);
        map.put("errorRatePercent", totalRequests == 0 ? 0 : Math.round(errorCount * 100.0 / totalRequests));

        map.put("meanLatencyMs", totalStats.meanMs());
        map.put("p50LatencyMs", totalStats.p50Ms());
        map.put("p95LatencyMs", totalStats.p95Ms());
        map.put("p99LatencyMs", totalStats.p99Ms());
        map.put("meanTtftMs", ttftStats.meanMs());
        map.put("p50TtftMs", ttftStats.p50Ms());
        map.put("p95TtftMs", ttftStats.p95Ms());

        map.put("cacheHits", cacheHits);
        map.put("cacheMisses", cacheMisses);
        map.put("cacheHitRatePercent", cacheTotal == 0 ? 0 : Math.round(cacheHits * 100.0 / cacheTotal));

        map.put("model", properties.getModel());
        map.put("openAiCalls", openAiCalls);
        map.put("webSearchCalls", webSearchCalls);
        map.put("inputTokens", inputTokens);
        map.put("cachedInputTokens", cachedInputTokens);
        map.put("outputTokens", outputTokens);
        map.put("reasoningTokens", reasoningTokens);
        map.put("fallbackCount", fallbackCount);
        map.put("estimatedCostUsd", Math.round(totalCostUsd * 10_000.0) / 10_000.0);
        map.put("avgCostPerQuestionUsd", totalRequests == 0 ? 0.0 : Math.round((totalCostUsd / totalRequests) * 100_000.0) / 100_000.0);

        map.put("strategyCounts", Map.of(
                "FAST_SEARCH", fastCount,
                "BALANCED_SEARCH", balancedCount,
                "DEEP_SEARCH", deepCount
        ));
        map.put("stageMeanMs", stageMeanMs);
        return map;
    }

    private double sumCounter(String name, String tag, String value) {
        if (registry == null) return 0.0;
        return registry.find(name).counters().stream()
                .filter(c -> tag == null || value.equals(c.getId().getTag(tag)))
                .mapToDouble(Counter::count)
                .sum();
    }

    private PercentileStats aggregateTimers(String name) {
        if (registry == null) return new PercentileStats(0, 0, 0, 0);
        var timers = registry.find(name).timers();
        long count = 0;
        double totalMs = 0;
        long maxP50 = 0, maxP95 = 0, maxP99 = 0;
        for (Timer timer : timers) {
            if (timer.count() == 0) continue;
            count += timer.count();
            totalMs += timer.totalTime(TimeUnit.MILLISECONDS);
            for (ValueAtPercentile vp : timer.takeSnapshot().percentileValues()) {
                long ms = Math.round(vp.value(TimeUnit.MILLISECONDS));
                if (Math.abs(vp.percentile() - 0.50) < 0.001) maxP50 = Math.max(maxP50, ms);
                else if (Math.abs(vp.percentile() - 0.95) < 0.001) maxP95 = Math.max(maxP95, ms);
                else if (Math.abs(vp.percentile() - 0.99) < 0.001) maxP99 = Math.max(maxP99, ms);
            }
        }
        long mean = count == 0 ? 0 : Math.round(totalMs / count);
        return new PercentileStats(mean, maxP50, maxP95, maxP99);
    }

    private record PercentileStats(long meanMs, long p50Ms, long p95Ms, long p99Ms) {}
}
