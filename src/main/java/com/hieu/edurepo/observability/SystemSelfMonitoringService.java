package com.hieu.edurepo.observability;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.memory.AiMemoryIndexingJobRepository;
import com.hieu.edurepo.upload.SmartUploadJobRepository;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.ThreadMXBean;
import java.time.Instant;
import java.util.*;

/**
 * Intelligent System Self-Monitoring & Threshold Anomaly Detector (Phase 15.4).
 * Strictly read-only observability — inspects JVM heap, CPU, threads, HikariCP pool,
 * disk usage, background queues, and AI provider readiness without mutating production code.
 */
@Service
public class SystemSelfMonitoringService {

    public record AnomalyAlert(String component, String severity, String message, double currentValue, double threshold) {}

    private final DataSource dataSource;
    private final String uploadDir;
    private final double heapWarningRatio;
    private final double diskMinFreeRatio;
    @Autowired(required = false)
    private AssistantProperties assistantProperties;
    @Autowired(required = false)
    private SmartUploadJobRepository smartUploadJobRepository;
    @Autowired(required = false)
    private AiMemoryIndexingJobRepository memoryIndexingJobRepository;

    @Autowired
    public SystemSelfMonitoringService(
            @Autowired(required = false) DataSource dataSource,
            @Value("${app.upload.dir:uploads}") String uploadDir,
            @Value("${edurepo.monitoring.heap-warning-ratio:0.85}") double heapWarningRatio,
            @Value("${edurepo.monitoring.disk-min-free-ratio:0.10}") double diskMinFreeRatio
    ) {
        this.dataSource = dataSource;
        this.uploadDir = uploadDir;
        this.heapWarningRatio = Math.max(0.50, Math.min(0.98, heapWarningRatio));
        this.diskMinFreeRatio = Math.max(0.02, Math.min(0.50, diskMinFreeRatio));
    }

    public Map<String, Object> collectSnapshot() {
        List<AnomalyAlert> alerts = new ArrayList<>();

        // 1. JVM Heap & Non-Heap
        MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = memBean.getHeapMemoryUsage();
        long heapUsed = heap.getUsed();
        long heapMax = heap.getMax() > 0 ? heap.getMax() : Math.max(1L, heap.getCommitted());
        double heapRatio = Math.round(((double) heapUsed / heapMax) * 10000.0) / 10000.0;
        if (heapRatio >= heapWarningRatio) {
            alerts.add(new AnomalyAlert("JVM_HEAP", heapRatio >= 0.93 ? "CRITICAL" : "WARNING",
                    "JVM Heap usage exceeds threshold", heapRatio, heapWarningRatio));
        }

        // 2. CPU & Threads
        OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
        ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
        double systemLoad = osBean.getSystemLoadAverage();
        int liveThreads = threadBean.getThreadCount();
        int peakThreads = threadBean.getPeakThreadCount();

        // 3. HikariCP Database Connection Pool
        Map<String, Object> dbPool = new LinkedHashMap<>();
        if (dataSource instanceof HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
            HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
            int active = pool.getActiveConnections();
            int idle = pool.getIdleConnections();
            int awaiting = pool.getThreadsAwaitingConnection();
            int maxPool = hikari.getMaximumPoolSize();
            dbPool.put("status", "UP");
            dbPool.put("active", active);
            dbPool.put("idle", idle);
            dbPool.put("threadsAwaitingConnection", awaiting);
            dbPool.put("maximumPoolSize", maxPool);
            if (awaiting > 0) {
                alerts.add(new AnomalyAlert("DB_POOL", "WARNING",
                        "Threads are waiting for a database connection", awaiting, 0));
            }
        } else {
            dbPool.put("status", dataSource != null ? "NON_HIKARI" : "UNAVAILABLE");
        }

        // 4. Storage Disk Space
        File diskTarget = new File(uploadDir == null || uploadDir.isBlank() ? "." : uploadDir);
        if (!diskTarget.exists()) {
            diskTarget = new File(".");
        }
        long totalDisk = Math.max(1L, diskTarget.getTotalSpace());
        long usableDisk = Math.max(0L, diskTarget.getUsableSpace());
        double freeRatio = Math.round(((double) usableDisk / totalDisk) * 10000.0) / 10000.0;
        if (freeRatio < diskMinFreeRatio) {
            alerts.add(new AnomalyAlert("DISK_STORAGE", freeRatio < 0.05 ? "CRITICAL" : "WARNING",
                    "Available storage space below safety ratio", freeRatio, diskMinFreeRatio));
        }

        // 5. Background Queues
        long uploadJobsTotal = smartUploadJobRepository != null ? smartUploadJobRepository.count() : 0L;
        long memoryJobsTotal = memoryIndexingJobRepository != null ? memoryIndexingJobRepository.count() : 0L;

        // 6. AI Provider Status
        boolean aiEnabled = assistantProperties != null && assistantProperties.isEnabled();
        boolean aiReady = assistantProperties != null && assistantProperties.ready();
        if (aiEnabled && !aiReady) {
            alerts.add(new AnomalyAlert("AI_PROVIDER", "WARNING",
                    "Assistant enabled but primary AI provider API key is not configured (running in safe fallback mode)", 0, 1));
        }

        String overallStatus = alerts.stream().anyMatch(a -> "CRITICAL".equals(a.severity()))
                ? "CRITICAL"
                : (!alerts.isEmpty() ? "DEGRADED" : "HEALTHY");

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("timestamp", Instant.now().toString());
        snapshot.put("overallStatus", overallStatus);
        snapshot.put("jvm", Map.of(
                "heapUsedMb", Math.round(heapUsed / (1024.0 * 1024.0) * 10.0) / 10.0,
                "heapMaxMb", Math.round(heapMax / (1024.0 * 1024.0) * 10.0) / 10.0,
                "heapUsageRatio", heapRatio,
                "liveThreads", liveThreads,
                "peakThreads", peakThreads,
                "availableProcessors", osBean.getAvailableProcessors(),
                "systemLoadAverage", systemLoad
        ));
        snapshot.put("databasePool", dbPool);
        snapshot.put("storage", Map.of(
                "pathConfigured", uploadDir != null && !uploadDir.isBlank(),
                "usableGb", Math.round(usableDisk / (1024.0 * 1024.0 * 1024.0) * 100.0) / 100.0,
                "totalGb", Math.round(totalDisk / (1024.0 * 1024.0 * 1024.0) * 100.0) / 100.0,
                "freeRatio", freeRatio
        ));
        snapshot.put("queues", Map.of(
                "smartUploadJobsTotal", uploadJobsTotal,
                "memoryIndexingJobsTotal", memoryJobsTotal
        ));
        snapshot.put("aiProvider", Map.of(
                "enabled", aiEnabled,
                "configured", aiReady,
                "model", assistantProperties != null ? assistantProperties.getOpenAiModel() : ""
        ));
        snapshot.put("anomalies", alerts);
        return snapshot;
    }
}
