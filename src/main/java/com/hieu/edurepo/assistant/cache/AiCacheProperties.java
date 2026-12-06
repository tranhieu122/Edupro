package com.hieu.edurepo.assistant.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Runtime-configurable settings for EduRepo Multi-Layer AI Response Cache (L1 Caffeine + L2 MySQL + L3 Local Semantic).
 */
@Component
@ConfigurationProperties(prefix = "edurepo.ai.cache")
public class AiCacheProperties {

    private volatile boolean enabled = true;
    private volatile boolean exactEnabled = true;
    private volatile boolean semanticEnabled = true;

    /** Minimum cosine similarity for automatic semantic reuse (calibrated on Vietnamese + English dev queries). */
    private volatile double similarityThreshold = 0.86d;

    /** Secondary threshold for reference/logging band (below reuse threshold, above miss). */
    private volatile double candidateThreshold = 0.78d;

    /** L1 Caffeine bounded capacity. */
    private volatile int maxL1Entries = 1000;

    /** L1 Caffeine TTL in minutes. */
    private volatile int l1TtlMinutes = 30;

    /** L2 persistent TTLs by knowledge category. */
    private volatile int ttlBasicKnowledgeDays = 90;
    private volatile int ttlLearningGuideDays = 30;
    private volatile int ttlRepoGroundedDays = 14;
    private volatile int ttlWebSearchHours = 6;

    /** Version stamps embedded in cache key for instant bulk invalidation when prompt/knowledge/model upgrades. */
    private volatile String knowledgeVersion = "v1";
    private volatile String promptVersion = "v1";
    private volatile String modelVersion = "gpt-6-luna";

    /** Single-flight coalescing timeout to prevent request storms without deadlocking. */
    private volatile int singleFlightTimeoutSeconds = 45;

    /** Max active entries kept per partition in L3 in-memory semantic vector index. */
    private volatile int maxSemanticIndexEntries = 5000;

    /** Optional local ONNX embedding model path (e.g. models/embeddings/model.onnx). Falls back to built-in local multilingual vector engine if absent. */
    private volatile String localEmbeddingModelPath = "";

    /** Estimated USD cost per 1M input/output tokens for cost-saving analytics. */
    private volatile double inputTokenCostPerMillionUsd = 2.50d;
    private volatile double outputTokenCostPerMillionUsd = 10.00d;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isExactEnabled() { return exactEnabled; }
    public void setExactEnabled(boolean exactEnabled) { this.exactEnabled = exactEnabled; }

    public boolean isSemanticEnabled() { return semanticEnabled; }
    public void setSemanticEnabled(boolean semanticEnabled) { this.semanticEnabled = semanticEnabled; }

    public double getSimilarityThreshold() { return similarityThreshold; }
    public void setSimilarityThreshold(double similarityThreshold) {
        this.similarityThreshold = Math.max(0.50d, Math.min(0.999d, similarityThreshold));
    }

    public double getCandidateThreshold() { return candidateThreshold; }
    public void setCandidateThreshold(double candidateThreshold) {
        this.candidateThreshold = Math.max(0.40d, Math.min(0.99d, candidateThreshold));
    }

    public int getMaxL1Entries() { return maxL1Entries; }
    public void setMaxL1Entries(int maxL1Entries) { this.maxL1Entries = Math.max(50, Math.min(50_000, maxL1Entries)); }

    public int getL1TtlMinutes() { return l1TtlMinutes; }
    public void setL1TtlMinutes(int l1TtlMinutes) { this.l1TtlMinutes = Math.max(1, Math.min(1440, l1TtlMinutes)); }

    public int getTtlBasicKnowledgeDays() { return ttlBasicKnowledgeDays; }
    public void setTtlBasicKnowledgeDays(int ttlBasicKnowledgeDays) { this.ttlBasicKnowledgeDays = Math.max(1, ttlBasicKnowledgeDays); }

    public int getTtlLearningGuideDays() { return ttlLearningGuideDays; }
    public void setTtlLearningGuideDays(int ttlLearningGuideDays) { this.ttlLearningGuideDays = Math.max(1, ttlLearningGuideDays); }

    public int getTtlRepoGroundedDays() { return ttlRepoGroundedDays; }
    public void setTtlRepoGroundedDays(int ttlRepoGroundedDays) { this.ttlRepoGroundedDays = Math.max(1, ttlRepoGroundedDays); }

    public int getTtlWebSearchHours() { return ttlWebSearchHours; }
    public void setTtlWebSearchHours(int ttlWebSearchHours) { this.ttlWebSearchHours = Math.max(1, ttlWebSearchHours); }

    public String getKnowledgeVersion() { return knowledgeVersion; }
    public void setKnowledgeVersion(String knowledgeVersion) {
        if (knowledgeVersion != null && !knowledgeVersion.isBlank()) this.knowledgeVersion = knowledgeVersion.trim();
    }

    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) {
        if (promptVersion != null && !promptVersion.isBlank()) this.promptVersion = promptVersion.trim();
    }

    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) {
        if (modelVersion != null && !modelVersion.isBlank()) this.modelVersion = modelVersion.trim();
    }

    public int getSingleFlightTimeoutSeconds() { return singleFlightTimeoutSeconds; }
    public void setSingleFlightTimeoutSeconds(int singleFlightTimeoutSeconds) {
        this.singleFlightTimeoutSeconds = Math.max(5, Math.min(180, singleFlightTimeoutSeconds));
    }

    public int getMaxSemanticIndexEntries() { return maxSemanticIndexEntries; }
    public void setMaxSemanticIndexEntries(int maxSemanticIndexEntries) {
        this.maxSemanticIndexEntries = Math.max(100, Math.min(50_000, maxSemanticIndexEntries));
    }

    public String getLocalEmbeddingModelPath() { return localEmbeddingModelPath; }
    public void setLocalEmbeddingModelPath(String localEmbeddingModelPath) {
        this.localEmbeddingModelPath = localEmbeddingModelPath == null ? "" : localEmbeddingModelPath.trim();
    }

    public double getInputTokenCostPerMillionUsd() { return inputTokenCostPerMillionUsd; }
    public void setInputTokenCostPerMillionUsd(double inputTokenCostPerMillionUsd) {
        this.inputTokenCostPerMillionUsd = Math.max(0.0d, inputTokenCostPerMillionUsd);
    }

    public double getOutputTokenCostPerMillionUsd() { return outputTokenCostPerMillionUsd; }
    public void setOutputTokenCostPerMillionUsd(double outputTokenCostPerMillionUsd) {
        this.outputTokenCostPerMillionUsd = Math.max(0.0d, outputTokenCostPerMillionUsd);
    }
}
