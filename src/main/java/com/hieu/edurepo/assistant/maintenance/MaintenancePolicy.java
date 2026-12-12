package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.*;

/**
 * Configurable governance policy for Intelligent Maintenance Agent 7.0 (§12, §13, §14, §15, §24).
 *
 * <p>Controls 9-component Health Score weights (default sum = 100), resource Warning/Critical thresholds,
 * multi-sample confirmation window (prevents false CRITICAL alerts from a single transient spike),
 * safe cleanup allowlists (protecting rollback adapters), and retention caps.</p>
 */
@Component
public class MaintenancePolicy {

    private final Map<HealthComponent, Double> componentWeights = new EnumMap<>(HealthComponent.class);

    private volatile double cpuWarningPercent = 80.0;
    private volatile double cpuCriticalPercent = 95.0;
    private volatile double ramWarningPercent = 80.0;
    private volatile double ramCriticalPercent = 90.0;
    private volatile double vramWarningPercent = 85.0;
    private volatile double vramCriticalPercent = 95.0;
    private volatile double diskWarningPercent = 80.0;
    private volatile double diskCriticalPercent = 90.0;
    private volatile double jvmHeapWarningPercent = 80.0;
    private volatile double jvmHeapCriticalPercent = 95.0;
    private volatile int consecutiveSamplesForCritical = 3;

    private volatile int maxBatchSize = 20;
    private volatile long defaultTaskTimeoutMs = 15_000L;
    private volatile int maxRetainedSnapshots = 200;
    private volatile int maxRetainedResourceSamples = 360;
    private volatile int maxRetainedRuns = 60;

    /** Explicitly allowed intermediate cleanup subdirs inside local-trainer — NEVER includes adapters or rollback backups (§24). */
    private static final Set<String> SAFE_CLEANUP_SUBDIRS = Set.of(
            "models/merged",
            "models/gguf",
            "checkpoints",
            "tmp"
    );

    /** Protected path segments that MUST NEVER be deleted by automated cleanup (§24). */
    private static final Set<String> PROTECTED_ROLLBACK_SEGMENTS = Set.of(
            "adapter", "adapters", "rollback", "backup", "dataset", "datasets", "reports", "uploads", "documents"
    );

    public MaintenancePolicy() {
        componentWeights.put(HealthComponent.RAG_RETRIEVAL, 20.0);
        componentWeights.put(HealthComponent.DOCUMENT_HEALTH, 15.0);
        componentWeights.put(HealthComponent.CHUNK_HEALTH, 10.0);
        componentWeights.put(HealthComponent.EMBEDDING_HEALTH, 15.0);
        componentWeights.put(HealthComponent.DATABASE_HEALTH, 10.0);
        componentWeights.put(HealthComponent.MEMORY_HEALTH, 10.0);
        componentWeights.put(HealthComponent.CACHE_HEALTH, 5.0);
        componentWeights.put(HealthComponent.OLLAMA_HEALTH, 10.0);
        componentWeights.put(HealthComponent.RESOURCE_HEALTH, 5.0);
    }

    public Map<HealthComponent, Double> getComponentWeights() {
        return Collections.unmodifiableMap(componentWeights);
    }

    public double weightOf(HealthComponent c) {
        return componentWeights.getOrDefault(c, 0.0);
    }

    public synchronized void updateWeight(HealthComponent c, double weight) {
        if (c != null && weight >= 0.0 && weight <= 100.0) {
            componentWeights.put(c, weight);
        }
    }

    public double totalConfiguredWeight() {
        return componentWeights.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    public HealthGrade classifyScore(double score, boolean dataCollected, boolean criticalOverride) {
        if (!dataCollected) return HealthGrade.NOT_COLLECTED;
        if (criticalOverride || score < 50.0) return HealthGrade.CRITICAL;
        if (score >= 95.0) return HealthGrade.EXCELLENT;
        if (score >= 85.0) return HealthGrade.HEALTHY;
        if (score >= 70.0) return HealthGrade.WARNING;
        return HealthGrade.DEGRADED;
    }

    /**
     * Validates whether a directory path is strictly permitted for intermediate artifact cleanup (§24).
     * Rejects paths outside project root, rejects adapters/rollback directories, and rejects undeclared paths.
     */
    public boolean isPathSafeForIntermediateCleanup(Path projectRoot, Path candidate) {
        if (projectRoot == null || candidate == null) return false;
        Path normRoot = projectRoot.toAbsolutePath().normalize();
        Path normCand = candidate.toAbsolutePath().normalize();
        if (!normCand.startsWith(normRoot)) {
            return false; // Never touch anything outside project scope!
        }
        String rel = normRoot.relativize(normCand).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        for (String prot : PROTECTED_ROLLBACK_SEGMENTS) {
            if (rel.contains(prot)) {
                return false; // Never delete rollback adapters, datasets, or documents!
            }
        }
        for (String allowed : SAFE_CLEANUP_SUBDIRS) {
            if (rel.equals(allowed) || rel.endsWith("/" + allowed) || rel.contains("/" + allowed + "/")) {
                return true;
            }
        }
        return false;
    }

    public double getCpuWarningPercent() { return cpuWarningPercent; }
    public void setCpuWarningPercent(double v) { this.cpuWarningPercent = v; }
    public double getCpuCriticalPercent() { return cpuCriticalPercent; }
    public void setCpuCriticalPercent(double v) { this.cpuCriticalPercent = v; }
    public double getRamWarningPercent() { return ramWarningPercent; }
    public void setRamWarningPercent(double v) { this.ramWarningPercent = v; }
    public double getRamCriticalPercent() { return ramCriticalPercent; }
    public void setRamCriticalPercent(double v) { this.ramCriticalPercent = v; }
    public double getVramWarningPercent() { return vramWarningPercent; }
    public void setVramWarningPercent(double v) { this.vramWarningPercent = v; }
    public double getVramCriticalPercent() { return vramCriticalPercent; }
    public void setVramCriticalPercent(double v) { this.vramCriticalPercent = v; }
    public double getDiskWarningPercent() { return diskWarningPercent; }
    public void setDiskWarningPercent(double v) { this.diskWarningPercent = v; }
    public double getDiskCriticalPercent() { return diskCriticalPercent; }
    public void setDiskCriticalPercent(double v) { this.diskCriticalPercent = v; }
    public double getJvmHeapWarningPercent() { return jvmHeapWarningPercent; }
    public void setJvmHeapWarningPercent(double v) { this.jvmHeapWarningPercent = v; }
    public double getJvmHeapCriticalPercent() { return jvmHeapCriticalPercent; }
    public void setJvmHeapCriticalPercent(double v) { this.jvmHeapCriticalPercent = v; }
    public int getConsecutiveSamplesForCritical() { return consecutiveSamplesForCritical; }
    public void setConsecutiveSamplesForCritical(int v) { this.consecutiveSamplesForCritical = Math.max(1, v); }
    public int getMaxBatchSize() { return maxBatchSize; }
    public void setMaxBatchSize(int v) { this.maxBatchSize = Math.max(1, Math.min(v, 100)); }
    public long getDefaultTaskTimeoutMs() { return defaultTaskTimeoutMs; }
    public void setDefaultTaskTimeoutMs(long v) { this.defaultTaskTimeoutMs = Math.max(500L, v); }
    public int getMaxRetainedSnapshots() { return maxRetainedSnapshots; }
    public int getMaxRetainedResourceSamples() { return maxRetainedResourceSamples; }
    public int getMaxRetainedRuns() { return maxRetainedRuns; }
}
