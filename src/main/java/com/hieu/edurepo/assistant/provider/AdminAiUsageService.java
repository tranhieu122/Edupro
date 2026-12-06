package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.cache.AiResponseCacheEventEntity;
import com.hieu.edurepo.assistant.cache.AiResponseCacheEventRepository;
import com.hieu.edurepo.assistant.cache.AiResponseCacheRepository;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * AI Cost & Usage Analytics Service (Phase 14.4).
 * Aggregates real request counts, token counts, configured-pricing USD cost estimates,
 * cache savings, TTFT/latency from Micrometer, error rate, and provider availability.
 */
@Service
@Transactional(readOnly = true)
public class AdminAiUsageService {

    private final AiResponseCacheEventRepository eventRepository;
    private final AiResponseCacheRepository cacheRepository;
    private final AiCostPricingProperties pricingProperties;
    private final AssistantProperties assistantProperties;
    @Autowired(required = false)
    private MeterRegistry meterRegistry;

    public AdminAiUsageService(
            AiResponseCacheEventRepository eventRepository,
            AiResponseCacheRepository cacheRepository,
            AiCostPricingProperties pricingProperties,
            AssistantProperties assistantProperties
    ) {
        this.eventRepository = eventRepository;
        this.cacheRepository = cacheRepository;
        this.pricingProperties = pricingProperties;
        this.assistantProperties = assistantProperties;
    }

    public Map<String, Object> buildUsageSummary(int days) {
        int safeDays = Math.max(1, Math.min(90, days));
        LocalDateTime to = LocalDateTime.now();
        LocalDateTime from = to.minusDays(safeDays);

        List<AiResponseCacheEventEntity> events = eventRepository.findByPeriod(from, to);
        long totalRequests = events.size();
        long cacheHits = 0;
        long llmCalls = 0;
        long totalSavedInputTokens = 0;
        long totalSavedOutputTokens = 0;
        long totalLatencyMs = 0;
        Map<String, Long> hitsByOutcome = new LinkedHashMap<>();

        for (AiResponseCacheEventEntity ev : events) {
            String outcome = ev.getEventType() != null ? ev.getEventType() : "UNKNOWN";
            hitsByOutcome.merge(outcome, 1L, Long::sum);
            if (outcome.contains("HIT")) {
                cacheHits++;
                totalSavedInputTokens += Math.max(0, ev.getSavedInputTokens());
                totalSavedOutputTokens += Math.max(0, ev.getSavedOutputTokens());
            } else {
                llmCalls++;
            }
            totalLatencyMs += Math.max(0, ev.getLatencyMs());
        }

        String activeModel = assistantProperties != null ? assistantProperties.getOpenAiModel() : pricingProperties.getStandardModel();
        double estimatedCacheSavingsUsd = pricingProperties.estimateCostUsd(activeModel, totalSavedInputTokens, totalSavedOutputTokens);
        double avgLatencyMs = totalRequests > 0 ? Math.round((double) totalLatencyMs / totalRequests * 100.0) / 100.0 : 0.0;
        double cacheHitRate = totalRequests > 0 ? Math.round(((double) cacheHits / totalRequests) * 10000.0) / 100.0 : 0.0;

        double avgTtftMs = readTimerMeanMs("edurepo.assistant.stream.ttft");
        double avgStreamDurationMs = readTimerMeanMs("edurepo.assistant.stream.duration");
        long streamErrorCount = readCounterSum("edurepo.assistant.stream.requests", "error");
        long streamSuccessCount = readCounterSum("edurepo.assistant.stream.requests", "success");
        long totalStreamRequests = streamErrorCount + streamSuccessCount;
        double streamErrorRatePct = totalStreamRequests > 0
                ? Math.round(((double) streamErrorCount / totalStreamRequests) * 10000.0) / 100.0
                : 0.0;

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("periodDays", safeDays);
        summary.put("pricingEffectiveDate", pricingProperties.getPricingEffectiveDate());
        summary.put("pricingTableInputPerMillionUsd", pricingProperties.getInputPricePerMillionUsd());
        summary.put("pricingTableOutputPerMillionUsd", pricingProperties.getOutputPricePerMillionUsd());
        summary.put("activeProvider", pricingProperties.getDefaultProvider());
        summary.put("providerConfigured", assistantProperties != null && assistantProperties.ready());
        summary.put("activeModel", activeModel);
        summary.put("fastModel", pricingProperties.getFastModel());
        summary.put("reasoningModel", pricingProperties.getReasoningModel());
        summary.put("totalRequests", totalRequests);
        summary.put("cacheHits", cacheHits);
        summary.put("llmMissCalls", llmCalls);
        summary.put("cacheHitRatePercent", cacheHitRate);
        summary.put("cachedEntriesTotal", cacheRepository.count());
        summary.put("savedInputTokens", totalSavedInputTokens);
        summary.put("savedOutputTokens", totalSavedOutputTokens);
        summary.put("estimatedCacheSavingsUsd", Math.round(estimatedCacheSavingsUsd * 100000.0) / 100000.0);
        summary.put("avgResponseLatencyMs", avgLatencyMs);
        summary.put("avgStreamTtftMs", avgTtftMs);
        summary.put("avgStreamDurationMs", avgStreamDurationMs);
        summary.put("streamErrorRatePercent", streamErrorRatePct);
        summary.put("eventsByOutcome", hitsByOutcome);
        return summary;
    }

    private double readTimerMeanMs(String metricName) {
        if (meterRegistry == null) return 0.0;
        Timer timer = meterRegistry.find(metricName).timer();
        if (timer == null || timer.count() == 0) return 0.0;
        return Math.round(timer.mean(TimeUnit.MILLISECONDS) * 100.0) / 100.0;
    }

    private long readCounterSum(String metricName, String outcomeTag) {
        if (meterRegistry == null) return 0L;
        var counter = meterRegistry.find(metricName).tag("outcome", outcomeTag).counter();
        return counter != null ? (long) counter.count() : 0L;
    }
}
