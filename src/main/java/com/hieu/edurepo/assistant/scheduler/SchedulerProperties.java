package com.hieu.edurepo.assistant.scheduler;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.ZoneId;

/**
 * Validated configuration for EduRepo Agent 7.0 – Phase 06: Intelligent Task Scheduler (§29).
 *
 * <p>Tuned by default for RTX 2050 4 GB VRAM, Intel Core i5-11400H, and 16 GB RAM,
 * and easily scalable to 24 GB+ RAM via {@code application.properties}.
 * Rejects negative, zero-invalid, or unbounded settings at startup.</p>
 */
@Component
@ConfigurationProperties(prefix = "app.agent.scheduler")
public class SchedulerProperties {

    private boolean enabled = true;
    private int maxQueueSize = 500;
    private int maxTasksPerUser = 25;
    private int maxTasksPerAgent = 200;
    private int maxLlmConcurrency = 1;
    private int maxCpuLightConcurrency = 4;
    private int maxCpuHeavyConcurrency = 1;
    private int maxEmbeddingConcurrency = 1;
    private int maxOcrConcurrency = 1;
    private int maxDiskHeavyConcurrency = 1;
    private int maxRetries = 3;
    private long baseRetryDelayMs = 5_000L;
    private boolean userFirst = true;
    private boolean priorityAgingEnabled = true;
    private long priorityAgingStepSeconds = 120L;
    private boolean resourceAwareEnabled = true;
    private String timezone = "Asia/Ho_Chi_Minh";
    private int maxMissedCatchUpRuns = 1;
    private boolean embeddingUsesGpu = false; // LocalEmbeddingProvider is CPU-native by default (§8)

    @PostConstruct
    public void validate() {
        if (maxQueueSize < 1 || maxQueueSize > 10_000) {
            throw new IllegalArgumentException("app.agent.scheduler.max-queue-size must be between 1 and 10000");
        }
        if (maxTasksPerUser < 1 || maxTasksPerAgent < 1) {
            throw new IllegalArgumentException("Per-user and per-agent task caps must be >= 1");
        }
        if (maxLlmConcurrency < 1 || maxLlmConcurrency > 4) {
            throw new IllegalArgumentException("app.agent.scheduler.max-llm-concurrency must be between 1 and 4");
        }
        if (maxCpuLightConcurrency < 1 || maxCpuLightConcurrency > 32
                || maxCpuHeavyConcurrency < 1 || maxCpuHeavyConcurrency > 8
                || maxEmbeddingConcurrency < 1 || maxEmbeddingConcurrency > 4
                || maxOcrConcurrency < 1 || maxOcrConcurrency > 4
                || maxDiskHeavyConcurrency < 1 || maxDiskHeavyConcurrency > 4) {
            throw new IllegalArgumentException("Invalid scheduler concurrency bounds");
        }
        if (maxRetries < 0 || maxRetries > 10 || baseRetryDelayMs < 10L) {
            throw new IllegalArgumentException("Invalid retry configuration");
        }
        if (priorityAgingStepSeconds < 1L || maxMissedCatchUpRuns < 0 || maxMissedCatchUpRuns > 5) {
            throw new IllegalArgumentException("Invalid aging or catch-up configuration");
        }
        ZoneId.of(timezone); // Validates timezone string at startup
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getMaxQueueSize() { return maxQueueSize; }
    public void setMaxQueueSize(int maxQueueSize) { this.maxQueueSize = maxQueueSize; }
    public int getMaxTasksPerUser() { return maxTasksPerUser; }
    public void setMaxTasksPerUser(int maxTasksPerUser) { this.maxTasksPerUser = maxTasksPerUser; }
    public int getMaxTasksPerAgent() { return maxTasksPerAgent; }
    public void setMaxTasksPerAgent(int maxTasksPerAgent) { this.maxTasksPerAgent = maxTasksPerAgent; }
    public int getMaxLlmConcurrency() { return maxLlmConcurrency; }
    public void setMaxLlmConcurrency(int maxLlmConcurrency) { this.maxLlmConcurrency = maxLlmConcurrency; }
    public int getMaxCpuLightConcurrency() { return maxCpuLightConcurrency; }
    public void setMaxCpuLightConcurrency(int maxCpuLightConcurrency) { this.maxCpuLightConcurrency = maxCpuLightConcurrency; }
    public int getMaxCpuHeavyConcurrency() { return maxCpuHeavyConcurrency; }
    public void setMaxCpuHeavyConcurrency(int maxCpuHeavyConcurrency) { this.maxCpuHeavyConcurrency = maxCpuHeavyConcurrency; }
    public int getMaxEmbeddingConcurrency() { return maxEmbeddingConcurrency; }
    public void setMaxEmbeddingConcurrency(int maxEmbeddingConcurrency) { this.maxEmbeddingConcurrency = maxEmbeddingConcurrency; }
    public int getMaxOcrConcurrency() { return maxOcrConcurrency; }
    public void setMaxOcrConcurrency(int maxOcrConcurrency) { this.maxOcrConcurrency = maxOcrConcurrency; }
    public int getMaxDiskHeavyConcurrency() { return maxDiskHeavyConcurrency; }
    public void setMaxDiskHeavyConcurrency(int maxDiskHeavyConcurrency) { this.maxDiskHeavyConcurrency = maxDiskHeavyConcurrency; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
    public long getBaseRetryDelayMs() { return baseRetryDelayMs; }
    public void setBaseRetryDelayMs(long baseRetryDelayMs) { this.baseRetryDelayMs = baseRetryDelayMs; }
    public boolean isUserFirst() { return userFirst; }
    public void setUserFirst(boolean userFirst) { this.userFirst = userFirst; }
    public boolean isPriorityAgingEnabled() { return priorityAgingEnabled; }
    public void setPriorityAgingEnabled(boolean priorityAgingEnabled) { this.priorityAgingEnabled = priorityAgingEnabled; }
    public long getPriorityAgingStepSeconds() { return priorityAgingStepSeconds; }
    public void setPriorityAgingStepSeconds(long priorityAgingStepSeconds) { this.priorityAgingStepSeconds = priorityAgingStepSeconds; }
    public boolean isResourceAwareEnabled() { return resourceAwareEnabled; }
    public void setResourceAwareEnabled(boolean resourceAwareEnabled) { this.resourceAwareEnabled = resourceAwareEnabled; }
    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }
    public int getMaxMissedCatchUpRuns() { return maxMissedCatchUpRuns; }
    public void setMaxMissedCatchUpRuns(int maxMissedCatchUpRuns) { this.maxMissedCatchUpRuns = maxMissedCatchUpRuns; }
    public boolean isEmbeddingUsesGpu() { return embeddingUsesGpu; }
    public void setEmbeddingUsesGpu(boolean embeddingUsesGpu) { this.embeddingUsesGpu = embeddingUsesGpu; }
}
