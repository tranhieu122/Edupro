package com.hieu.edurepo.assistant.python;

import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Cached health and resource telemetry monitor for the Python AI Service.
 * Never throws or blocks Java startup/requests when Python is offline.
 */
@Service
public class PythonAiHealthService {

    private static final long CACHE_TTL_MS = 10_000L;

    private final PythonAiProperties properties;
    private final PythonAiClient client;
    private final AtomicLong lastCheckedMs = new AtomicLong(0L);
    private final AtomicReference<Map<String, Object>> cachedSnapshot = new AtomicReference<>(Map.of());

    public PythonAiHealthService(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    public Map<String, Object> snapshot(boolean forceRefresh) {
        long now = System.currentTimeMillis();
        if (!forceRefresh && (now - lastCheckedMs.get()) < CACHE_TTL_MS && !cachedSnapshot.get().isEmpty()) {
            return cachedSnapshot.get();
        }
        Map<String, Object> snap = buildSnapshot();
        cachedSnapshot.set(snap);
        lastCheckedMs.set(now);
        return snap;
    }

    private Map<String, Object> buildSnapshot() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("enabled", properties.isEnabled());
        info.put("baseUrl", properties.getBaseUrl());
        info.put("resourceProfile", properties.getResourceProfile());
        info.put("circuitOpen", client.isCircuitOpen());
        info.put("totalCalls", client.totalCalls());
        info.put("failedCalls", client.failedCalls());
        info.put("lastError", client.lastError());

        if (!properties.isEnabled()) {
            info.put("status", "DISABLED");
            info.put("ready", false);
            return Map.copyOf(info);
        }
        if (client.isCircuitOpen()) {
            info.put("status", "CIRCUIT_OPEN");
            info.put("ready", false);
            return Map.copyOf(info);
        }
        try {
            JsonNode health = client.get("/health", properties.getConnectTimeoutMillis(), false);
            info.put("status", health.path("status").asString("UP"));
            info.put("uptimeSeconds", health.path("uptime_seconds").asDouble(0.0));
            info.put("ready", true);

            try {
                JsonNode metrics = client.get("/v1/system/metrics", properties.getConnectTimeoutMillis(), true);
                info.put("pythonRssMb", metrics.path("python_rss_mb").asDouble(0.0));
                info.put("systemTotalRamMb", metrics.path("system_total_ram_mb").asDouble(0.0));
                info.put("systemUsedRamMb", metrics.path("system_used_ram_mb").asDouble(0.0));
                info.put("systemRamPercent", metrics.path("system_ram_percent").asDouble(0.0));
                info.put("processCpuPercent", metrics.path("process_cpu_percent").asDouble(0.0));
                info.put("activeRequests", metrics.path("active_requests").asInt(0));
                info.put("queuedRequests", metrics.path("queued_requests").asInt(0));
                info.put("p50LatencyMs", metrics.path("p50_latency_ms").asDouble(0.0));
                info.put("p95LatencyMs", metrics.path("p95_latency_ms").asDouble(0.0));
                info.put("embeddingModel", metrics.path("embedding_model").path("model_id").asString(properties.getEmbeddingModelId()));
            } catch (Exception ignored) {
                // Health is UP; metrics optional if token mismatch
            }
        } catch (Exception ex) {
            info.put("status", "DOWN");
            info.put("ready", false);
        }
        return Map.copyOf(info);
    }
}
