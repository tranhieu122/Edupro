package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Resource Health Monitor (§12, Weight 5).
 *
 * <p>Collects real CPU, System RAM, JVM Heap, GPU, VRAM, Disk Usage/Free, GPU Temp, thread count,
 * active tasks, and queue depth. Reports {@code UNAVAILABLE} (null numeric value) whenever a hardware
 * counter cannot be read — NEVER fabricates numbers. Requires consecutive sustained samples before
 * raising a CRITICAL resource alert, and provides {@link #isHeavyMaintenanceAllowed()} so non-critical
 * background maintenance automatically defers when user-facing resources are under pressure.</p>
 */
@Service
public class ResourceHealthMonitor {

    private final MaintenancePolicy policy;
    private final Deque<ResourceSample> recentSamples = new ConcurrentLinkedDeque<>();
    private final AtomicInteger activeMaintenanceTasks = new AtomicInteger(0);
    private final AtomicInteger queuedMaintenanceTasks = new AtomicInteger(0);

    @Autowired
    public ResourceHealthMonitor(MaintenancePolicy policy) {
        this.policy = policy;
    }

    public void setTaskCounters(int active, int queued) {
        activeMaintenanceTasks.set(Math.max(0, active));
        queuedMaintenanceTasks.set(Math.max(0, queued));
    }

    /** Captures a real live hardware sample using JVM MXBeans + File disk stats + nvidia-smi (if available). */
    public ResourceSample sampleNow() {
        Double cpuPct = null;
        Double ramPct = null;
        try {
            OperatingSystemMXBean base = ManagementFactory.getOperatingSystemMXBean();
            if (base instanceof com.sun.management.OperatingSystemMXBean sunOs) {
                double load = sunOs.getCpuLoad();
                if (load >= 0.0 && load <= 1.0) cpuPct = round1(load * 100.0);
                long totalMem = sunOs.getTotalMemorySize();
                long freeMem = sunOs.getFreeMemorySize();
                if (totalMem > 0) ramPct = round1(((double) (totalMem - freeMem) * 100.0) / totalMem);
            }
        } catch (Throwable ignored) {}

        Runtime rt = Runtime.getRuntime();
        long maxHeap = rt.maxMemory();
        long usedHeap = rt.totalMemory() - rt.freeMemory();
        Double jvmHeapPct = maxHeap > 0 ? round1((usedHeap * 100.0) / maxHeap) : null;

        Double diskPct = null;
        Double diskFreeGb = null;
        try {
            File root = new File(".").getAbsoluteFile();
            long totalDisk = root.getTotalSpace();
            long usableDisk = root.getUsableSpace();
            if (totalDisk > 0) {
                diskPct = round1(((double) (totalDisk - usableDisk) * 100.0) / totalDisk);
                diskFreeGb = round1(usableDisk / (1024.0 * 1024.0 * 1024.0));
            }
        } catch (Throwable ignored) {}

        Double[] gpuStats = probeNvidiaSmiSafely(); // [gpuUtil%, vramPct%, tempC]
        int threads = ManagementFactory.getThreadMXBean().getThreadCount();

        ResourceSample sample = new ResourceSample(
                cpuPct, ramPct, jvmHeapPct, gpuStats[0], gpuStats[1],
                diskPct, diskFreeGb, gpuStats[2], threads,
                activeMaintenanceTasks.get(), queuedMaintenanceTasks.get(),
                Instant.now().toString());
        recordSample(sample);
        return sample;
    }

    public void recordSample(ResourceSample sample) {
        if (sample == null) return;
        recentSamples.addFirst(sample);
        while (recentSamples.size() > policy.getMaxRetainedResourceSamples()) {
            recentSamples.pollLast();
        }
    }

    public List<ResourceSample> getRecentSamples(int limit) {
        return recentSamples.stream().limit(Math.max(1, limit)).toList();
    }

    public Optional<ResourceSample> getLatestSample() {
        return Optional.ofNullable(recentSamples.peekFirst());
    }

    /** Returns false when sustained resource usage exceeds Warning/Critical thresholds (§12, §25). */
    public boolean isHeavyMaintenanceAllowed() {
        ResourceSample latest = recentSamples.peekFirst();
        if (latest == null) latest = sampleNow();
        if (latest.cpuPercent() != null && latest.cpuPercent() >= policy.getCpuWarningPercent()) return false;
        if (latest.ramPercent() != null && latest.ramPercent() >= policy.getRamWarningPercent()) return false;
        if (latest.jvmHeapPercent() != null && latest.jvmHeapPercent() >= policy.getJvmHeapWarningPercent()) return false;
        if (latest.vramPercent() != null && latest.vramPercent() >= policy.getVramWarningPercent()) return false;
        if (latest.diskUsagePercent() != null && latest.diskUsagePercent() >= policy.getDiskCriticalPercent()) return false;
        return true;
    }

    public ComponentHealthResult inspect() {
        sampleNow();
        return evaluateHistory(List.copyOf(recentSamples));
    }

    /**
     * Evaluates resource health using multi-sample debounce (§12):
     * a single transient spike triggers WARNING at most; CRITICAL requires {@code consecutiveSamplesForCritical}
     * consecutive samples exceeding the Critical threshold (except near-full disk which is persistent).
     */
    public ComponentHealthResult evaluateHistory(List<ResourceSample> samplesNewestFirst) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.RESOURCE_HEALTH);
        if (samplesNewestFirst == null || samplesNewestFirst.isEmpty()) {
            return new ComponentHealthResult(HealthComponent.RESOURCE_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "Chưa có mẫu đo tài nguyên."), List.of(), now);
        }
        ResourceSample latest = samplesNewestFirst.get(0);
        int window = policy.getConsecutiveSamplesForCritical();
        List<MaintenanceFinding> findings = new ArrayList<>();
        double score = 100.0;
        boolean critical = false;
        List<String> criticalReasons = new ArrayList<>();

        score -= evaluateMetric("CPU", ResourceSample::cpuPercent, samplesNewestFirst, window,
                policy.getCpuWarningPercent(), policy.getCpuCriticalPercent(), findings, criticalReasons, now);
        score -= evaluateMetric("RAM", ResourceSample::ramPercent, samplesNewestFirst, window,
                policy.getRamWarningPercent(), policy.getRamCriticalPercent(), findings, criticalReasons, now);
        score -= evaluateMetric("JVM Heap", ResourceSample::jvmHeapPercent, samplesNewestFirst, window,
                policy.getJvmHeapWarningPercent(), policy.getJvmHeapCriticalPercent(), findings, criticalReasons, now);
        score -= evaluateMetric("VRAM", ResourceSample::vramPercent, samplesNewestFirst, window,
                policy.getVramWarningPercent(), policy.getVramCriticalPercent(), findings, criticalReasons, now);
        // Disk fullness is inherently persistent — evaluate with min(window, 1) if >= critical
        score -= evaluateMetric("Disk Usage", ResourceSample::diskUsagePercent, samplesNewestFirst, 1,
                policy.getDiskWarningPercent(), policy.getDiskCriticalPercent(), findings, criticalReasons, now);

        if (!criticalReasons.isEmpty()) critical = true;
        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));

        Map<String, Object> metrics = new LinkedHashMap<>(latest.toDisplayMap());
        metrics.put("heavyMaintenanceAllowed", isHeavyMaintenanceAllowedFrom(latest));
        metrics.put("samplesWindowCount", samplesNewestFirst.size());

        return new ComponentHealthResult(
                HealthComponent.RESOURCE_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, critical ? String.join("; ", criticalReasons) : null,
                critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                metrics, findings, now);
    }

    private double evaluateMetric(
            String label,
            Function<ResourceSample, Double> extractor,
            List<ResourceSample> samplesNewestFirst,
            int consecutiveNeeded,
            double warnThreshold,
            double critThreshold,
            List<MaintenanceFinding> findings,
            List<String> criticalReasons,
            String now
    ) {
        Double latestVal = extractor.apply(samplesNewestFirst.get(0));
        if (latestVal == null) return 0.0; // UNAVAILABLE — never fabricate or penalize blindly

        int consecutiveCrit = 0;
        for (int i = 0; i < Math.min(consecutiveNeeded, samplesNewestFirst.size()); i++) {
            Double v = extractor.apply(samplesNewestFirst.get(i));
            if (v != null && v >= critThreshold) consecutiveCrit++;
            else break;
        }
        if (consecutiveCrit >= consecutiveNeeded) {
            String msg = label + " vượt ngưỡng CRITICAL (" + latestVal + "% >= " + critThreshold + "% liên tiếp " + consecutiveCrit + " mẫu).";
            criticalReasons.add(msg);
            findings.add(new MaintenanceFinding("f_res_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                    HealthComponent.RESOURCE_HEALTH, FindingSeverity.CRITICAL, "RESOURCE_" + label.toUpperCase(Locale.ROOT).replace(" ", "_"),
                    "host:" + label.toLowerCase(Locale.ROOT), msg,
                    "Tự động tạm hoãn tác vụ bảo trì không quan trọng để ưu tiên chatbot người dùng.", false, now));
            return 30.0;
        }
        if (latestVal >= warnThreshold) {
            String msg = label + " vượt ngưỡng WARNING (" + latestVal + "% >= " + warnThreshold + "%).";
            findings.add(new MaintenanceFinding("f_res_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                    HealthComponent.RESOURCE_HEALTH, FindingSeverity.WARNING, "RESOURCE_" + label.toUpperCase(Locale.ROOT).replace(" ", "_"),
                    "host:" + label.toLowerCase(Locale.ROOT), msg,
                    "Tạm hoãn bảo trì nặng cho đến khi mức tải hạ dưới ngưỡng cảnh báo.", false, now));
            return 12.0;
        }
        return 0.0;
    }

    private boolean isHeavyMaintenanceAllowedFrom(ResourceSample latest) {
        if (latest.cpuPercent() != null && latest.cpuPercent() >= policy.getCpuWarningPercent()) return false;
        if (latest.ramPercent() != null && latest.ramPercent() >= policy.getRamWarningPercent()) return false;
        if (latest.jvmHeapPercent() != null && latest.jvmHeapPercent() >= policy.getJvmHeapWarningPercent()) return false;
        if (latest.vramPercent() != null && latest.vramPercent() >= policy.getVramWarningPercent()) return false;
        if (latest.diskUsagePercent() != null && latest.diskUsagePercent() >= policy.getDiskCriticalPercent()) return false;
        return true;
    }

    private static Double[] probeNvidiaSmiSafely() {
        Double[] unavailable = new Double[]{null, null, null};
        try {
            Process p = new ProcessBuilder(
                    "nvidia-smi",
                    "--query-gpu=utilization.gpu,memory.used,memory.total,temperature.gpu",
                    "--format=csv,noheader,nounits"
            ).redirectErrorStream(true).start();
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return unavailable;
            }
            if (p.exitValue() != 0) return unavailable;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line = br.readLine();
                if (line == null || line.isBlank()) return unavailable;
                String[] parts = line.split(",");
                if (parts.length < 4) return unavailable;
                Double gpuUtil = parseNullableDouble(parts[0]);
                Double memUsed = parseNullableDouble(parts[1]);
                Double memTotal = parseNullableDouble(parts[2]);
                Double temp = parseNullableDouble(parts[3]);
                Double vramPct = (memUsed != null && memTotal != null && memTotal > 0)
                        ? round1((memUsed * 100.0) / memTotal) : null;
                return new Double[]{gpuUtil, vramPct, temp};
            }
        } catch (Throwable ignored) {
            return unavailable;
        }
    }

    private static Double parseNullableDouble(String raw) {
        if (raw == null) return null;
        try { return round1(Double.parseDouble(raw.trim())); } catch (Exception e) { return null; }
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
}
