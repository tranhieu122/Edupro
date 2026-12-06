package com.hieu.edurepo.assistant.python;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Configuration properties for the internal Java -> Python AI Service bridge.
 * Disabled by default ({@code app.assistant.python.enabled=false}) for safe rollout and instant rollback.
 */
@Component
@ConfigurationProperties(prefix = "app.assistant.python")
public class PythonAiProperties {

    private boolean enabled = false;
    private String baseUrl = "http://127.0.0.1:8001";
    private String serviceToken = "";
    private String resourceProfile = "LIGHT";
    private int connectTimeoutMillis = 1500;
    private int embeddingTimeoutMillis = 3000;
    private int rerankTimeoutMillis = 4000;
    private int nlpTimeoutMillis = 3000;
    private int documentTimeoutMillis = 8000;
    private int maxRetries = 1;
    private int circuitBreakerFailureThreshold = 3;
    private int circuitBreakerOpenSeconds = 30;
    private int maxResponseBytes = 4 * 1024 * 1024;
    private String embeddingModelId = "edurepo-python-vi-en-semantic-v1";
    private int embeddingDimensions = 384;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) {
        this.baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "http://127.0.0.1:8001" : baseUrl.strip().replaceAll("/+$", "");
    }

    public String getServiceToken() { return serviceToken; }
    public void setServiceToken(String serviceToken) { this.serviceToken = serviceToken == null ? "" : serviceToken.strip(); }

    public String getResourceProfile() { return resourceProfile; }
    public void setResourceProfile(String value) {
        if (value == null || value.isBlank()) { this.resourceProfile = "LIGHT"; return; }
        String norm = value.strip().toUpperCase(Locale.ROOT);
        this.resourceProfile = ("LIGHT".equals(norm) || "BALANCED".equals(norm) || "PERFORMANCE".equals(norm)) ? norm : "LIGHT";
    }

    public int getConnectTimeoutMillis() { return connectTimeoutMillis; }
    public void setConnectTimeoutMillis(int ms) { this.connectTimeoutMillis = Math.clamp(ms, 200, 15000); }

    public int getEmbeddingTimeoutMillis() { return embeddingTimeoutMillis; }
    public void setEmbeddingTimeoutMillis(int ms) { this.embeddingTimeoutMillis = Math.clamp(ms, 300, 30000); }

    public int getRerankTimeoutMillis() { return rerankTimeoutMillis; }
    public void setRerankTimeoutMillis(int ms) { this.rerankTimeoutMillis = Math.clamp(ms, 300, 30000); }

    public int getNlpTimeoutMillis() { return nlpTimeoutMillis; }
    public void setNlpTimeoutMillis(int ms) { this.nlpTimeoutMillis = Math.clamp(ms, 300, 30000); }

    public int getDocumentTimeoutMillis() { return documentTimeoutMillis; }
    public void setDocumentTimeoutMillis(int ms) { this.documentTimeoutMillis = Math.clamp(ms, 500, 60000); }

    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = Math.clamp(maxRetries, 0, 2); }

    public int getCircuitBreakerFailureThreshold() { return circuitBreakerFailureThreshold; }
    public void setCircuitBreakerFailureThreshold(int threshold) { this.circuitBreakerFailureThreshold = Math.clamp(threshold, 1, 20); }

    public int getCircuitBreakerOpenSeconds() { return circuitBreakerOpenSeconds; }
    public void setCircuitBreakerOpenSeconds(int seconds) { this.circuitBreakerOpenSeconds = Math.clamp(seconds, 5, 300); }

    public int getMaxResponseBytes() { return maxResponseBytes; }
    public void setMaxResponseBytes(int bytes) { this.maxResponseBytes = Math.clamp(bytes, 65536, 16 * 1024 * 1024); }

    public String getEmbeddingModelId() { return embeddingModelId; }
    public void setEmbeddingModelId(String modelId) {
        if (modelId != null && !modelId.isBlank()) this.embeddingModelId = modelId.strip();
    }

    public int getEmbeddingDimensions() { return embeddingDimensions; }
    public void setEmbeddingDimensions(int dims) { this.embeddingDimensions = Math.clamp(dims, 32, 4096); }
}
