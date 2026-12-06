package com.hieu.edurepo.assistant.memory;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Centralized tunable configuration for EduRepo AI Memory 3.0
 * (Adaptive Hybrid Long-Term Memory, Reranking, Context Budget Manager & Adaptive Feedback).
 *
 * NOTE: Memory token limits apply strictly to conversational/long-term memory and
 * NEVER alter Document RAG chunk limits or AI Document Upload metadata limits.
 */
@Component
@ConfigurationProperties(prefix = "edurepo.ai.memory")
public class AiMemoryProperties {

    /** Hybrid memory retrieval weights (Section 5: 45/25/15/10/5 default). */
    private volatile double semanticWeight = 0.45d;
    private volatile double keywordWeight = 0.25d;
    private volatile double contextWeight = 0.15d;
    private volatile double qualityWeight = 0.10d;
    private volatile double recencyWeight = 0.05d;

    /** Reranking funnel limits (Section 6: 20 -> 10 -> max 5, <= 2500 tokens). */
    private volatile int retrievalCandidates = 20;
    private volatile int rerankingCandidates = 10;
    private volatile int finalMemories = 5;
    private volatile int memoryTokenBudget = 2500;

    /** Semantic Cache 3-tier bands (Section 4): >= directReuse reuse directly; [reference, directReuse) reference context. */
    private volatile double semanticDirectThreshold = 0.95d;
    private volatile double semanticReferenceThreshold = 0.85d;

    /** Context Budget Manager allocations (Section 8). */
    private volatile int totalContextTokenBudget = 12000;
    private volatile int systemPromptTokenBudget = 1200;
    private volatile int currentQuestionTokenBudget = 800;
    private volatile int recentHistoryTokenBudget = 1600;
    private volatile int ragDocumentTokenBudget = 4200;
    private volatile int webSearchTokenBudget = 1200;
    private volatile int reservedOutputTokens = 1500;

    /** Adaptive feedback thresholds (Section 11). */
    private volatile int negativeFeedbackFlagThreshold = 1;
    private volatile int negativeFeedbackInvalidateThreshold = 2;

    /** Scheduled batch consolidation toggle (zero-LLM background job). */
    private volatile boolean scheduledConsolidationEnabled = true;

    public double getSemanticWeight() { return semanticWeight; }
    public void setSemanticWeight(double v) { this.semanticWeight = clamp01(v); }

    public double getKeywordWeight() { return keywordWeight; }
    public void setKeywordWeight(double v) { this.keywordWeight = clamp01(v); }

    public double getContextWeight() { return contextWeight; }
    public void setContextWeight(double v) { this.contextWeight = clamp01(v); }

    public double getQualityWeight() { return qualityWeight; }
    public void setQualityWeight(double v) { this.qualityWeight = clamp01(v); }

    public double getRecencyWeight() { return recencyWeight; }
    public void setRecencyWeight(double v) { this.recencyWeight = clamp01(v); }

    public int getRetrievalCandidates() { return retrievalCandidates; }
    public void setRetrievalCandidates(int v) { this.retrievalCandidates = Math.max(5, Math.min(100, v)); }

    public int getRerankingCandidates() { return rerankingCandidates; }
    public void setRerankingCandidates(int v) { this.rerankingCandidates = Math.max(3, Math.min(50, v)); }

    public int getFinalMemories() { return finalMemories; }
    public void setFinalMemories(int v) { this.finalMemories = Math.max(1, Math.min(20, v)); }

    public int getMemoryTokenBudget() { return memoryTokenBudget; }
    public void setMemoryTokenBudget(int v) { this.memoryTokenBudget = Math.max(200, Math.min(8000, v)); }

    public double getSemanticDirectThreshold() { return semanticDirectThreshold; }
    public void setSemanticDirectThreshold(double v) { this.semanticDirectThreshold = Math.max(0.70d, Math.min(0.999d, v)); }

    public double getSemanticReferenceThreshold() { return semanticReferenceThreshold; }
    public void setSemanticReferenceThreshold(double v) { this.semanticReferenceThreshold = Math.max(0.50d, Math.min(0.99d, v)); }

    public int getTotalContextTokenBudget() { return totalContextTokenBudget; }
    public void setTotalContextTokenBudget(int v) { this.totalContextTokenBudget = Math.max(2000, v); }

    public int getSystemPromptTokenBudget() { return systemPromptTokenBudget; }
    public void setSystemPromptTokenBudget(int v) { this.systemPromptTokenBudget = Math.max(200, v); }

    public int getCurrentQuestionTokenBudget() { return currentQuestionTokenBudget; }
    public void setCurrentQuestionTokenBudget(int v) { this.currentQuestionTokenBudget = Math.max(100, v); }

    public int getRecentHistoryTokenBudget() { return recentHistoryTokenBudget; }
    public void setRecentHistoryTokenBudget(int v) { this.recentHistoryTokenBudget = Math.max(200, v); }

    public int getRagDocumentTokenBudget() { return ragDocumentTokenBudget; }
    public void setRagDocumentTokenBudget(int v) { this.ragDocumentTokenBudget = Math.max(800, v); }

    public int getWebSearchTokenBudget() { return webSearchTokenBudget; }
    public void setWebSearchTokenBudget(int v) { this.webSearchTokenBudget = Math.max(200, v); }

    public int getReservedOutputTokens() { return reservedOutputTokens; }
    public void setReservedOutputTokens(int v) { this.reservedOutputTokens = Math.max(300, v); }

    public int getNegativeFeedbackFlagThreshold() { return negativeFeedbackFlagThreshold; }
    public void setNegativeFeedbackFlagThreshold(int v) { this.negativeFeedbackFlagThreshold = Math.max(1, v); }

    public int getNegativeFeedbackInvalidateThreshold() { return negativeFeedbackInvalidateThreshold; }
    public void setNegativeFeedbackInvalidateThreshold(int v) { this.negativeFeedbackInvalidateThreshold = Math.max(1, v); }

    public boolean isScheduledConsolidationEnabled() { return scheduledConsolidationEnabled; }
    public void setScheduledConsolidationEnabled(boolean v) { this.scheduledConsolidationEnabled = v; }

    private static double clamp01(double v) {
        if (!Double.isFinite(v)) return 0.0d;
        return Math.max(0.0d, Math.min(1.0d, v));
    }
}
