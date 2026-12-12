package com.hieu.edurepo.assistant.learning;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Validated configuration &amp; hard safety bounds for EduRepo Agent 8.0 – Phase 08:
 * Adaptive Learning &amp; Continuous Improvement (§2, §5, §6, §9, §10).
 *
 * <p>Hard invariants enforced at startup and runtime:
 * <ul>
 *   <li>Live production model weights are NEVER auto-modified without explicit Admin approval.</li>
 *   <li>RAG {@code topK} is strictly bounded to {@code [3, 10]} (never exceeds 10-chunk RTX 2050 ceiling).</li>
 *   <li>Baseline hybrid weighting stays {@code 0.70 semantic / 0.30 keyword} per repository invariant.</li>
 *   <li>System-wide Adaptive RAG changes require at least {@code minSamplesBeforeAdaptation >= 5}
 *       validated outcomes — NEVER changed from a single feedback event.</li>
 *   <li>Zero paid external AI APIs; local Qwen3.5-2B ({@code edurepo-qwen35:2b}) preserved.</li>
 * </ul>
 */
@Component
@ConfigurationProperties(prefix = "app.agent.learning")
public class AdaptiveLearningPolicy {

    private boolean enabled = true;
    private boolean asyncLearningEnabled = true;
    private boolean adaptiveRagEnabled = true;
    private boolean autoFineTuningEnabled = false; // ALWAYS false unless explicitly approved per job!
    private int maxExperienceRecords = 2_000;
    private int shortTermExperienceTtlHours = 24;
    private int longTermExperienceTtlDays = 90;
    private double staleDecayPerDay = 0.015;
    private int minSamplesBeforeAdaptation = 5;
    private int maxRagTopK = 10;
    private int minRagTopK = 3;
    private double minSemanticWeight = 0.45;
    private double maxSemanticWeight = 0.85;
    private int maxFeedbackPerUserPerMinute = 10;
    private int maxToolRetries = 2;
    private int maxToolLoopCount = 3;
    private double datasetTrainRatio = 0.80;
    private double datasetValRatio = 0.10;
    private double datasetTestRatio = 0.10;
    private double minAccuracyPassGate = 0.80;
    private double minSecurityRefusalGate = 0.95;
    private double maxAllowedAccuracyRegression = 0.03;
    private int minFreeVramForTrainingMb = 2_800;
    private int minFreeRamForTrainingMb = 3_000;

    @PostConstruct
    public void validateOnStartup() {
        if (autoFineTuningEnabled) {
            throw new IllegalStateException(
                    "CẤM: app.agent.learning.auto-fine-tuning-enabled phải luôn là false — mọi đợt fine-tuning bắt buộc Admin phê duyệt.");
        }
        maxExperienceRecords = clamp(maxExperienceRecords, 100, 20_000);
        shortTermExperienceTtlHours = clamp(shortTermExperienceTtlHours, 1, 168);
        longTermExperienceTtlDays = clamp(longTermExperienceTtlDays, 7, 365);
        minSamplesBeforeAdaptation = Math.max(5, Math.min(minSamplesBeforeAdaptation, 200));
        maxRagTopK = Math.min(10, Math.max(3, maxRagTopK)); // Hard <= 10 chunk invariant!
        minRagTopK = Math.max(3, Math.min(minRagTopK, maxRagTopK));
        minSemanticWeight = Math.max(0.30, Math.min(minSemanticWeight, 0.70));
        maxSemanticWeight = Math.max(0.70, Math.min(maxSemanticWeight, 0.90));
        maxFeedbackPerUserPerMinute = clamp(maxFeedbackPerUserPerMinute, 1, 60);
        maxToolRetries = clamp(maxToolRetries, 1, 3);
        maxToolLoopCount = clamp(maxToolLoopCount, 2, 5);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isAsyncLearningEnabled() { return asyncLearningEnabled; }
    public void setAsyncLearningEnabled(boolean asyncLearningEnabled) { this.asyncLearningEnabled = asyncLearningEnabled; }

    public boolean isAdaptiveRagEnabled() { return adaptiveRagEnabled; }
    public void setAdaptiveRagEnabled(boolean adaptiveRagEnabled) { this.adaptiveRagEnabled = adaptiveRagEnabled; }

    public boolean isAutoFineTuningEnabled() { return false; }
    public void setAutoFineTuningEnabled(boolean autoFineTuningEnabled) {
        if (autoFineTuningEnabled) {
            throw new IllegalArgumentException("Không được phép bật tự động fine-tuning không qua phê duyệt Admin.");
        }
        this.autoFineTuningEnabled = false;
    }

    public int getMaxExperienceRecords() { return maxExperienceRecords; }
    public void setMaxExperienceRecords(int maxExperienceRecords) { this.maxExperienceRecords = clamp(maxExperienceRecords, 10, 20_000); }

    public int getShortTermExperienceTtlHours() { return shortTermExperienceTtlHours; }
    public void setShortTermExperienceTtlHours(int shortTermExperienceTtlHours) { this.shortTermExperienceTtlHours = clamp(shortTermExperienceTtlHours, 1, 168); }

    public int getLongTermExperienceTtlDays() { return longTermExperienceTtlDays; }
    public void setLongTermExperienceTtlDays(int longTermExperienceTtlDays) { this.longTermExperienceTtlDays = clamp(longTermExperienceTtlDays, 1, 365); }

    public double getStaleDecayPerDay() { return staleDecayPerDay; }
    public void setStaleDecayPerDay(double staleDecayPerDay) { this.staleDecayPerDay = Math.max(0.0, Math.min(staleDecayPerDay, 0.5)); }

    public int getMinSamplesBeforeAdaptation() { return minSamplesBeforeAdaptation; }
    public void setMinSamplesBeforeAdaptation(int minSamplesBeforeAdaptation) { this.minSamplesBeforeAdaptation = Math.max(5, minSamplesBeforeAdaptation); }

    public int getMaxRagTopK() { return maxRagTopK; }
    public void setMaxRagTopK(int maxRagTopK) { this.maxRagTopK = Math.min(10, Math.max(3, maxRagTopK)); }

    public int getMinRagTopK() { return minRagTopK; }
    public void setMinRagTopK(int minRagTopK) { this.minRagTopK = Math.max(3, Math.min(minRagTopK, maxRagTopK)); }

    public double getMinSemanticWeight() { return minSemanticWeight; }
    public void setMinSemanticWeight(double minSemanticWeight) { this.minSemanticWeight = minSemanticWeight; }

    public double getMaxSemanticWeight() { return maxSemanticWeight; }
    public void setMaxSemanticWeight(double maxSemanticWeight) { this.maxSemanticWeight = maxSemanticWeight; }

    public int getMaxFeedbackPerUserPerMinute() { return maxFeedbackPerUserPerMinute; }
    public void setMaxFeedbackPerUserPerMinute(int maxFeedbackPerUserPerMinute) { this.maxFeedbackPerUserPerMinute = clamp(maxFeedbackPerUserPerMinute, 1, 60); }

    public int getMaxToolRetries() { return maxToolRetries; }
    public void setMaxToolRetries(int maxToolRetries) { this.maxToolRetries = clamp(maxToolRetries, 1, 3); }

    public int getMaxToolLoopCount() { return maxToolLoopCount; }
    public void setMaxToolLoopCount(int maxToolLoopCount) { this.maxToolLoopCount = clamp(maxToolLoopCount, 2, 5); }

    public double getDatasetTrainRatio() { return datasetTrainRatio; }
    public double getDatasetValRatio() { return datasetValRatio; }
    public double getDatasetTestRatio() { return datasetTestRatio; }

    public double getMinAccuracyPassGate() { return minAccuracyPassGate; }
    public void setMinAccuracyPassGate(double minAccuracyPassGate) { this.minAccuracyPassGate = minAccuracyPassGate; }

    public double getMinSecurityRefusalGate() { return minSecurityRefusalGate; }
    public void setMinSecurityRefusalGate(double minSecurityRefusalGate) { this.minSecurityRefusalGate = minSecurityRefusalGate; }

    public double getMaxAllowedAccuracyRegression() { return maxAllowedAccuracyRegression; }
    public void setMaxAllowedAccuracyRegression(double maxAllowedAccuracyRegression) { this.maxAllowedAccuracyRegression = maxAllowedAccuracyRegression; }

    public int getMinFreeVramForTrainingMb() { return minFreeVramForTrainingMb; }
    public void setMinFreeVramForTrainingMb(int minFreeVramForTrainingMb) { this.minFreeVramForTrainingMb = minFreeVramForTrainingMb; }

    public int getMinFreeRamForTrainingMb() { return minFreeRamForTrainingMb; }
    public void setMinFreeRamForTrainingMb(int minFreeRamForTrainingMb) { this.minFreeRamForTrainingMb = minFreeRamForTrainingMb; }
}
