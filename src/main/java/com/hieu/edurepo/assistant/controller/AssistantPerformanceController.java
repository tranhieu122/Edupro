package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.service.WebSearchMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Process-lifetime aggregate metrics only; never returns prompts or account identifiers. */
@RestController
public class AssistantPerformanceController {
    private final MeterRegistry registry;
    private final EmbeddingService embeddings;
    private final WebSearchMetrics webSearchMetrics;
    @Autowired(required = false)
    private AssistantMonitoringService monitoring;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.agent.AgentToolResultCache agentToolCache;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.agent.AgentToolRegistry agentToolRegistry;

    public AssistantPerformanceController(MeterRegistry registry, EmbeddingService embeddings) {
        this(registry, embeddings, WebSearchMetrics.noop());
    }

    @Autowired
    public AssistantPerformanceController(MeterRegistry registry,
                                          EmbeddingService embeddings,
                                          @Autowired(required = false) WebSearchMetrics webSearchMetrics) {
        this.registry = registry;
        this.embeddings = embeddings;
        this.webSearchMetrics = webSearchMetrics != null ? webSearchMetrics : WebSearchMetrics.noop();
    }

    @GetMapping("/api/admin/assistant/performance")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> summary() {
        var cache = embeddings.queryCacheStats();
        double requests = sum("edurepo.assistant.responses", null, null);
        double failed = sum("edurepo.assistant.responses", "outcome", "ERROR");
        double noEvidence = sum("edurepo.assistant.responses", "outcome", "NO_EVIDENCE");
        Timer response = registry.find("edurepo.assistant.response.latency").timer();
        long p95 = 0;
        if (response != null && response.count() > 0) {
            for (var percentile : response.takeSnapshot().percentileValues()) {
                if (Math.abs(percentile.percentile() - 0.95) < 0.001)
                    p95 = Math.round(percentile.value(TimeUnit.MILLISECONDS));
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("period", "since_startup");
        result.put("requests", Math.round(requests));
        result.put("meanLatencyMs", response == null || response.count() == 0 ? null
                : Math.round(response.mean(TimeUnit.MILLISECONDS)));
        result.put("p95LatencyMs", response == null || response.count() == 0 ? null : p95);
        result.put("errorRatePercent", requests == 0 ? 0 : Math.round(failed * 100 / requests));
        result.put("noEvidenceRatePercent", requests == 0 ? 0 : Math.round(noEvidence * 100 / requests));
        result.put("openAiChatCalls", Math.round(sum("edurepo.assistant.openai.requests", "operation", "chat")));
        result.put("openAiEmbeddingCalls", Math.round(sum("edurepo.assistant.openai.requests", "operation", "embedding")));
        result.put("inputTokens", Math.round(sum("edurepo.assistant.tokens", "direction", "input")));
        result.put("outputTokens", Math.round(sum("edurepo.assistant.tokens", "direction", "output")));
        result.put("embeddingCacheHits", cache.hitCount());
        result.put("embeddingCacheMisses", cache.missCount());
        result.put("embeddingCacheHitRatePercent", cache.requestCount() == 0 ? 0 : Math.round(cache.hitRate() * 100));
        result.put("embeddingCacheEvictions", cache.evictionCount());
        result.put("embeddingCacheEntries", embeddings.queryCacheSize());
        result.put("webSearch", webSearchMetrics.snapshot());
        result.put("rag5", monitoring != null ? monitoring.rag5Snapshot() : AssistantMonitoringService.noop().rag5Snapshot());
        Map<String, Object> agent6 = new LinkedHashMap<>(monitoring != null
                ? monitoring.agent6Snapshot() : AssistantMonitoringService.noop().agent6Snapshot());
        if (agentToolCache != null) agent6.put("toolCache", agentToolCache.snapshot());
        if (agentToolRegistry != null) {
            agent6.put("registeredToolsCount", agentToolRegistry.size());
            agent6.put("toolInventory", agentToolRegistry.inventorySnapshot());
        }
        result.put("agent6", agent6);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }

    private double sum(String name, String tag, String value) {
        return registry.find(name).counters().stream()
                .filter(counter -> tag == null || value.equals(counter.getId().getTag(tag)))
                .mapToDouble(Counter::count).sum();
    }
}
