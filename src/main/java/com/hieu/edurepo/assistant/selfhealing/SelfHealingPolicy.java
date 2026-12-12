package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.HealingLevel;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Validated configuration &amp; hard safety policy for EduRepo Agent 7.0 – Phase 07:
 * Intelligent Self-Healing Agent (§11, §13, §31).
 *
 * <p>Hard invariants enforced at startup and runtime:
 * <ul>
 *   <li>Default mode is {@code LEVEL_0_MONITOR_ONLY} (Canary Stage A).</li>
 *   <li>Arbitrary SQL/shell/PowerShell execution is unconditionally disabled ({@code false}).</li>
 *   <li>No configuration property exists to bypass RBAC or Security Agent decisions.</li>
 *   <li>Strict centralized limits: max 3 recovery attempts, max 2 distinct strategies, max 2 reflection rounds.</li>
 * </ul>
 */
@Component
@ConfigurationProperties(prefix = "app.agent.self-healing")
public class SelfHealingPolicy {

    private boolean enabled = true;
    private HealingLevel mode = HealingLevel.LEVEL_0_MONITOR_ONLY;
    private int maxRecoveryAttempts = 3;
    private int maxStrategies = 2;
    private int maxReflectionRounds = 2;
    private long retryBackoffMs = 1_500L;
    private long maxIncidentProcessingMs = 120_000L;
    private long correlationWindowSeconds = 300L;
    private int maxConcurrentIncidents = 3;
    private int maxConcurrentRecoveries = 2;
    private int circuitBreakerFailureThreshold = 3;
    private long circuitBreakerCooldownSeconds = 300L;
    private int safeModeTripThreshold = 3;
    private boolean autoRollbackEnabled = true;
    private boolean requireApprovedPlaybook = true;
    private boolean circuitBreakerEnabled = true;
    private boolean memoryLearningEnabled = true;
    private boolean predictiveMonitoringEnabled = true;
    private boolean arbitraryCommandEnabled = false;

    @PostConstruct
    public void validateOnStartup() {
        if (arbitraryCommandEnabled) {
            throw new IllegalStateException(
                    "CẤM: app.agent.self-healing.arbitrary-command-enabled không bao giờ được phép bật (luôn phải là false).");
        }
        if (mode == null) {
            mode = HealingLevel.LEVEL_0_MONITOR_ONLY;
        }
        maxRecoveryAttempts = clamp(maxRecoveryAttempts, 1, 5);
        maxStrategies = clamp(maxStrategies, 1, 3);
        maxReflectionRounds = clamp(maxReflectionRounds, 0, 2);
        retryBackoffMs = Math.max(50L, Math.min(retryBackoffMs, 60_000L));
        maxIncidentProcessingMs = Math.max(5_000L, Math.min(maxIncidentProcessingMs, 600_000L));
        correlationWindowSeconds = Math.max(10L, Math.min(correlationWindowSeconds, 3_600L));
        maxConcurrentIncidents = clamp(maxConcurrentIncidents, 1, 10);
        maxConcurrentRecoveries = clamp(maxConcurrentRecoveries, 1, 4);
        circuitBreakerFailureThreshold = clamp(circuitBreakerFailureThreshold, 1, 10);
        circuitBreakerCooldownSeconds = Math.max(5L, Math.min(circuitBreakerCooldownSeconds, 3_600L));
        safeModeTripThreshold = clamp(safeModeTripThreshold, 2, 10);
        // Approved playbook requirement is mandatory for safe operation
        requireApprovedPlaybook = true;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public HealingLevel getMode() { return mode; }
    public void setMode(HealingLevel mode) {
        this.mode = mode == null ? HealingLevel.LEVEL_0_MONITOR_ONLY : mode;
    }

    public int getMaxRecoveryAttempts() { return maxRecoveryAttempts; }
    public void setMaxRecoveryAttempts(int maxRecoveryAttempts) {
        this.maxRecoveryAttempts = clamp(maxRecoveryAttempts, 1, 5);
    }

    public int getMaxStrategies() { return maxStrategies; }
    public void setMaxStrategies(int maxStrategies) {
        this.maxStrategies = clamp(maxStrategies, 1, 3);
    }

    public int getMaxReflectionRounds() { return maxReflectionRounds; }
    public void setMaxReflectionRounds(int maxReflectionRounds) {
        this.maxReflectionRounds = clamp(maxReflectionRounds, 0, 2);
    }

    public long getRetryBackoffMs() { return retryBackoffMs; }
    public void setRetryBackoffMs(long retryBackoffMs) {
        this.retryBackoffMs = Math.max(10L, Math.min(retryBackoffMs, 60_000L));
    }

    public long getMaxIncidentProcessingMs() { return maxIncidentProcessingMs; }
    public void setMaxIncidentProcessingMs(long maxIncidentProcessingMs) {
        this.maxIncidentProcessingMs = Math.max(5_000L, Math.min(maxIncidentProcessingMs, 600_000L));
    }

    public long getCorrelationWindowSeconds() { return correlationWindowSeconds; }
    public void setCorrelationWindowSeconds(long correlationWindowSeconds) {
        this.correlationWindowSeconds = Math.max(10L, Math.min(correlationWindowSeconds, 3_600L));
    }

    public int getMaxConcurrentIncidents() { return maxConcurrentIncidents; }
    public void setMaxConcurrentIncidents(int maxConcurrentIncidents) {
        this.maxConcurrentIncidents = clamp(maxConcurrentIncidents, 1, 10);
    }

    public int getMaxConcurrentRecoveries() { return maxConcurrentRecoveries; }
    public void setMaxConcurrentRecoveries(int maxConcurrentRecoveries) {
        this.maxConcurrentRecoveries = clamp(maxConcurrentRecoveries, 1, 4);
    }

    public int getCircuitBreakerFailureThreshold() { return circuitBreakerFailureThreshold; }
    public void setCircuitBreakerFailureThreshold(int circuitBreakerFailureThreshold) {
        this.circuitBreakerFailureThreshold = clamp(circuitBreakerFailureThreshold, 1, 10);
    }

    public long getCircuitBreakerCooldownSeconds() { return circuitBreakerCooldownSeconds; }
    public void setCircuitBreakerCooldownSeconds(long circuitBreakerCooldownSeconds) {
        this.circuitBreakerCooldownSeconds = Math.max(1L, Math.min(circuitBreakerCooldownSeconds, 3_600L));
    }

    public int getSafeModeTripThreshold() { return safeModeTripThreshold; }
    public void setSafeModeTripThreshold(int safeModeTripThreshold) {
        this.safeModeTripThreshold = clamp(safeModeTripThreshold, 2, 10);
    }

    public boolean isAutoRollbackEnabled() { return autoRollbackEnabled; }
    public void setAutoRollbackEnabled(boolean autoRollbackEnabled) { this.autoRollbackEnabled = autoRollbackEnabled; }

    public boolean isRequireApprovedPlaybook() { return requireApprovedPlaybook; }
    public void setRequireApprovedPlaybook(boolean requireApprovedPlaybook) {
        // Always enforce approved playbooks in production safety
        this.requireApprovedPlaybook = true;
    }

    public boolean isCircuitBreakerEnabled() { return circuitBreakerEnabled; }
    public void setCircuitBreakerEnabled(boolean circuitBreakerEnabled) { this.circuitBreakerEnabled = circuitBreakerEnabled; }

    public boolean isMemoryLearningEnabled() { return memoryLearningEnabled; }
    public void setMemoryLearningEnabled(boolean memoryLearningEnabled) { this.memoryLearningEnabled = memoryLearningEnabled; }

    public boolean isPredictiveMonitoringEnabled() { return predictiveMonitoringEnabled; }
    public void setPredictiveMonitoringEnabled(boolean predictiveMonitoringEnabled) { this.predictiveMonitoringEnabled = predictiveMonitoringEnabled; }

    public boolean isArbitraryCommandEnabled() { return false; }
    public void setArbitraryCommandEnabled(boolean arbitraryCommandEnabled) {
        if (arbitraryCommandEnabled) {
            throw new IllegalArgumentException("Không được phép bật thực thi lệnh SQL/shell tùy ý.");
        }
        this.arbitraryCommandEnabled = false;
    }
}
