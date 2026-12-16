package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.enums.RoleName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Unified Intelligent Maintenance Agent Service &amp; Non-Overlapping Scheduler (§3, §15, §20).
 *
 * <p>Coordinates all 9 health monitors, 4-tier Maintenance Task Engine, Intelligent Log Analyzer,
 * Reflection verification, Security Agent governance, Memory Agent experience storage, and Night Agent
 * integration without duplicating existing {@code @Scheduled} jobs or running overlapping heavy sweeps.</p>
 */
@Service
public class MaintenanceAgentService {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceAgentService.class);

    private final MaintenancePolicy policy;
    private final SystemHealthMonitor systemHealthMonitor;
    private final ResourceHealthMonitor resourceMonitor;
    private final DatabaseHealthMonitor databaseMonitor;
    private final ChatApiHealthMonitor chatApiMonitor;
    private final CacheHealthMonitor cacheMonitor;
    private final RagHealthMonitor ragMonitor;
    private final MaintenanceTaskService taskService;
    private final IntelligentLogAnalyzer logAnalyzer;
    private final MaintenanceMetricsService metricsService;
    private final MaintenanceReportService reportService;
    private final AssistantProperties assistantProperties;
    private final boolean schedulingEnabled;

    private final Deque<MaintenanceRunReport> runHistory = new ConcurrentLinkedDeque<>();
    private volatile String lastMaintenanceAtUtc = null;
    private volatile String nextScheduledSummary = "1m tài nguyên · 5m MySQL/ChatApi · 15m hàng đợi · 1h cache · 02:00 Night Agent";

    @Autowired
    public MaintenanceAgentService(
            MaintenancePolicy policy,
            SystemHealthMonitor systemHealthMonitor,
            ResourceHealthMonitor resourceMonitor,
            DatabaseHealthMonitor databaseMonitor,
            ChatApiHealthMonitor chatApiMonitor,
            CacheHealthMonitor cacheMonitor,
            RagHealthMonitor ragMonitor,
            MaintenanceTaskService taskService,
            IntelligentLogAnalyzer logAnalyzer,
            MaintenanceMetricsService metricsService,
            MaintenanceReportService reportService,
            @Autowired(required = false) AssistantProperties assistantProperties,
            @Value("${app.assistant.maintenance-scheduler-enabled:true}") boolean schedulingEnabled
    ) {
        this.policy = policy;
        this.systemHealthMonitor = systemHealthMonitor;
        this.resourceMonitor = resourceMonitor;
        this.databaseMonitor = databaseMonitor;
        this.chatApiMonitor = chatApiMonitor;
        this.cacheMonitor = cacheMonitor;
        this.ragMonitor = ragMonitor;
        this.taskService = taskService;
        this.logAnalyzer = logAnalyzer;
        this.metricsService = metricsService;
        this.reportService = reportService;
        this.assistantProperties = assistantProperties;
        this.schedulingEnabled = schedulingEnabled;
    }

    // -------------------------------------------------------------------------
    // §15: Configurable Non-Overlapping Scheduled Cadence
    // (02:00 daily runs inside AutonomousNightAgentService to avoid duplicate jobs)
    // -------------------------------------------------------------------------

    /** Every 1 minute: lightweight host &amp; JVM resource sampling (zero LLM / zero heavy DB). */
    @Scheduled(fixedDelayString = "${app.assistant.maintenance.resource-interval-ms:60000}", initialDelayString = "45000")
    public void scheduledLightweightResourceSample() {
        if (!schedulingEnabled) return;
        try {
            resourceMonitor.sampleNow();
        } catch (Exception ex) {
            log.debug("Lightweight resource sample skipped: {}", ex.getMessage());
        }
    }

    /** Every 5 minutes: fast MySQL + ChatApi connectivity probe. */
    @Scheduled(fixedDelayString = "${app.assistant.maintenance.core-probe-interval-ms:300000}", initialDelayString = "90000")
    public void scheduledCoreConnectivityProbe() {
        if (!schedulingEnabled) return;
        try {
            databaseMonitor.inspect();
            chatApiMonitor.inspect(false);
        } catch (Exception ex) {
            log.debug("Core DB/ChatApi probe skipped: {}", ex.getMessage());
        }
    }

    /** Every 15 minutes: stuck queue &amp; active tasks check. */
    @Scheduled(fixedDelayString = "${app.assistant.maintenance.queue-interval-ms:900000}", initialDelayString = "180000")
    public void scheduledQueueStuckCheck() {
        if (!schedulingEnabled || !resourceMonitor.isHeavyMaintenanceAllowed()) return;
        try {
            ragMonitor.inspect();
        } catch (Exception ex) {
            log.debug("Queue stuck check skipped: {}", ex.getMessage());
        }
    }

    /** Every 1 hour: cache &amp; recent anomaly inspection. */
    @Scheduled(fixedDelayString = "${app.assistant.maintenance.hourly-cache-interval-ms:3600000}", initialDelayString = "300000")
    public void scheduledHourlyCacheAndAnomalyCheck() {
        if (!schedulingEnabled || taskService.isPaused() || !resourceMonitor.isHeavyMaintenanceAllowed()) return;
        try {
            cacheMonitor.inspect();
        } catch (Exception ex) {
            log.debug("Hourly cache check skipped: {}", ex.getMessage());
        }
    }

    /** Weekly (Sunday 03:30): deep 9-component integrity check (never collides with 02:00 Night Agent). */
    @Scheduled(cron = "${app.assistant.maintenance.weekly-cron:0 30 3 * * SUN}")
    public void scheduledWeeklyDeepIntegrityCheck() {
        if (!schedulingEnabled || taskService.isPaused() || !resourceMonitor.isHeavyMaintenanceAllowed()) return;
        try {
            runMaintenanceCycle("WEEKLY_DEEP", "system-weekly", true, false, Set.of(RoleName.ADMIN), 0L);
        } catch (IllegalStateException busy) {
            log.info("Weekly maintenance skipped (busy): {}", busy.getMessage());
        }
    }

    /** Monthly (1st of month 04:00): growth &amp; trend analysis. */
    @Scheduled(cron = "${app.assistant.maintenance.monthly-cron:0 0 4 1 * *}")
    public void scheduledMonthlyGrowthAnalysis() {
        if (!schedulingEnabled || taskService.isPaused() || !resourceMonitor.isHeavyMaintenanceAllowed()) return;
        try {
            runQuickCheck("MONTHLY_TREND", "system-monthly");
        } catch (Exception ex) {
            log.debug("Monthly growth check skipped: {}", ex.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Core On-Demand & Night-Agent Operations
    // -------------------------------------------------------------------------

    public SystemHealthSnapshot runQuickCheck(String trigger, String actor) {
        SystemHealthSnapshot snap = systemHealthMonitor.runQuickCheck();
        metricsService.recordHealthSnapshot(snap);
        return snap;
    }

    public SystemHealthSnapshot runFullCheck(String trigger, String actor, boolean includeChatApiSmoke) {
        SystemHealthSnapshot snap = systemHealthMonitor.runFullCheck(resolveUploadsBaseDir(), includeChatApiSmoke);
        metricsService.recordHealthSnapshot(snap);
        return snap;
    }

    /**
     * Executes a full or safe maintenance cycle with single-flight locking, resource guard,
     * Dry Run support, Reflection verification, and Morning Digest generation.
     */
    public MaintenanceRunReport runMaintenanceCycle(
            String runMode,
            String actor,
            boolean dryRun,
            boolean includeChatApiSmoke,
            Set<RoleName> actorRoles,
            long actorId
    ) {
        if (!taskService.acquireHeavyLock()) {
            throw new IllegalStateException("Đang có một đợt bảo trì khác hoạt động — không cho phép chạy đồng thời.");
        }
        long t0 = System.nanoTime();
        String startedAt = Instant.now().toString();
        String runId = "mrun_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try {
            if (!dryRun && !resourceMonitor.isHeavyMaintenanceAllowed()) {
                SystemHealthSnapshot quick = systemHealthMonitor.runQuickCheck();
                metricsService.recordHealthSnapshot(quick);
                var digest = reportService.buildMorningDigest(quick, quick, List.of(), List.of(),
                        logAnalyzer.getTopAnomalies(10), null);
                MaintenanceRunReport deferred = new MaintenanceRunReport(
                        runId, runMode, runMode, actor, false, "DEFERRED_HIGH_RESOURCE",
                        quick.overallScore(), quick.overallScore(), quick.grade(), quick.coveragePercent(),
                        quick, quick, List.of(), List.of(), logAnalyzer.getTopAnomalies(10),
                        false, "Tạm hoãn bảo trì nặng do tài nguyên vượt ngưỡng an toàn — ưu tiên chatbot người dùng.",
                        digest, elapsedMs(t0), startedAt, Instant.now().toString());
                recordRun(deferred);
                return deferred;
            }

            SystemHealthSnapshot before = systemHealthMonitor.runFullCheck(resolveUploadsBaseDir(), includeChatApiSmoke);
            metricsService.recordHealthSnapshot(before);

            List<MaintenanceTaskResult> executed = new ArrayList<>();
            List<MaintenanceTaskResult> pendingApproval = new ArrayList<>();

            // Safe maintenance actions (respecting dryRun & pause)
            MaintenanceTaskResult cacheTask = taskService.executeTask(
                    new MaintenanceTaskRequest("invalidate_expired_cache", "Vô hiệu hóa cache AI đã hết hạn",
                            MaintenanceTaskTier.SAFE_MAINTENANCE, "cache:expired", dryRun, false, actor, 10_000L, Map.of()),
                    actorRoles, actorId, null, null);
            metricsService.recordTaskExecution(cacheTask);
            executed.add(cacheTask);

            MaintenanceTaskResult memTask = taskService.executeTask(
                    new MaintenanceTaskRequest("consolidate_memory", "Củng cố & đối chiếu xung đột bộ nhớ Agent",
                            MaintenanceTaskTier.SAFE_MAINTENANCE, "memory:agent", dryRun, false, actor, 10_000L, Map.of()),
                    actorRoles, actorId, null, null);
            metricsService.recordTaskExecution(memTask);
            executed.add(memTask);

            // Any high-impact finding proposes a REQUIRES_APPROVAL task (never executes silently!)
            for (MaintenanceFinding f : before.allFindings()) {
                if ("PUBLISHED_UNINDEXED".equals(f.category()) || "READY_ZERO_CHUNKS".equals(f.category())) {
                    MaintenanceTaskResult prop = taskService.executeTask(
                            new MaintenanceTaskRequest("reindex_documents_bulk",
                                    "Đề xuất lập chỉ mục lại nhóm tài liệu chưa sẵn sàng",
                                    MaintenanceTaskTier.REQUIRES_APPROVAL, f.targetRef(), dryRun, false, actor, 10_000L, Map.of()),
                            actorRoles, actorId, null, null);
                    metricsService.recordTaskExecution(prop);
                    if (prop.status() == MaintenanceTaskStatus.PENDING_APPROVAL) pendingApproval.add(prop);
                    else executed.add(prop);
                    break;
                }
            }

            SystemHealthSnapshot after = dryRun ? before : systemHealthMonitor.runFullCheck(resolveUploadsBaseDir(), false);
            if (!dryRun) metricsService.recordHealthSnapshot(after);

            var verification = reportService.verifyMaintenanceRun(before, after, executed, dryRun);
            List<GroupedLogAnomaly> anomalies = logAnalyzer.getTopAnomalies(15);
            Map<String, Object> digest = reportService.buildMorningDigest(
                    before, after, executed, pendingApproval, anomalies, verification);

            MaintenanceRunReport report = new MaintenanceRunReport(
                    runId, runMode, runMode, actor, dryRun,
                    dryRun ? "DRY_RUN_COMPLETED" : (verification.verified() ? "COMPLETED_VERIFIED" : "COMPLETED_UNVERIFIED"),
                    before.overallScore(), after.overallScore(), after.grade(), after.coveragePercent(),
                    before, after, executed, pendingApproval, anomalies,
                    verification.verified(), verification.summary(), digest,
                    elapsedMs(t0), startedAt, Instant.now().toString());
            if (!dryRun) lastMaintenanceAtUtc = report.completedAtUtc();
            recordRun(report);
            return report;
        } finally {
            taskService.releaseHeavyLock();
        }
    }

    public void pauseMaintenance() { taskService.pause(); }
    public void resumeMaintenance() { taskService.resume(); }

    public Optional<MaintenanceTaskResult> rollbackTask(String taskId) {
        return taskService.rollbackTask(taskId);
    }

    public String exportLatestMarkdownReport() {
        return reportService.exportMarkdownReport(runHistory.peekFirst());
    }

    public Map<String, Object> getAdminOverview() {
        SystemHealthSnapshot snap = systemHealthMonitor.getLatestOrNotCollected();
        ResourceSample latestRes = resourceMonitor.getLatestSample().orElse(null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dataCollected", snap.dataCollected());
        out.put("healthScore", snap.overallScore());
        out.put("healthGrade", snap.grade().name());
        out.put("coveragePercent", snap.coveragePercent());
        out.put("criticalOverride", snap.criticalOverride());
        out.put("criticalOverrideReason", snap.criticalOverrideReason());
        out.put("paused", taskService.isPaused());
        out.put("running", taskService.isHeavyLockHeld());
        out.put("lastMaintenanceAtUtc", lastMaintenanceAtUtc);
        out.put("nextScheduledSummary", nextScheduledSummary);
        // Deduplicate repeated identical findings by (component, category, targetRef) (Phase 06.5 BUG-08)
        Map<String, MaintenanceFinding> uniqueFindings = new LinkedHashMap<>();
        for (MaintenanceFinding f : snap.allFindings()) {
            String key = f.component() + "|" + f.category() + "|" + (f.targetRef() == null ? "" : f.targetRef());
            uniqueFindings.putIfAbsent(key, f);
        }
        List<MaintenanceFinding> dedupedFindings = List.copyOf(uniqueFindings.values());
        out.put("components", snap.components());
        out.put("findings", dedupedFindings);
        out.put("openErrorsCount", dedupedFindings.stream().filter(f -> f.severity() != FindingSeverity.INFO).count());
        out.put("resolvedErrorsCount", runHistory.stream().mapToInt(r -> r.executedTasks().size()).sum());
        out.put("pendingApprovalsCount", taskService.countPendingApprovals());
        out.put("activeTasksCount", taskService.isHeavyLockHeld() ? 1 : 0);
        out.put("latestResource", latestRes != null ? latestRes.toDisplayMap() : Map.of(
                "cpuPercent", "UNAVAILABLE", "ramPercent", "UNAVAILABLE", "jvmHeapPercent", "UNAVAILABLE",
                "gpuPercent", "UNAVAILABLE", "vramPercent", "UNAVAILABLE", "diskUsagePercent", "UNAVAILABLE",
                "diskFreeGb", "UNAVAILABLE"));
        out.put("resourceHistory", resourceMonitor.getRecentSamples(24).stream().map(ResourceSample::toDisplayMap).toList());
        out.put("scoreHistory", metricsService.getScoreHistory(24));
        out.put("logAnomalies", logAnalyzer.getTopAnomalies(15));
        out.put("errorsByCategory", logAnalyzer.countByCategory());
        out.put("taskChartDay", metricsService.buildTaskChartSeries("day"));
        out.put("recentTasks", taskService.listRecentTasks(20));
        out.put("recentRuns", List.copyOf(runHistory).stream().limit(10).toList());
        return out;
    }

    public Map<String, Object> getTaskChart(String range) {
        return metricsService.buildTaskChartSeries(range);
    }

    public IntelligentLogAnalyzer logAnalyzer() { return logAnalyzer; }
    public MaintenanceTaskService taskService() { return taskService; }
    public SystemHealthMonitor systemHealthMonitor() { return systemHealthMonitor; }

    private void recordRun(MaintenanceRunReport r) {
        runHistory.addFirst(r);
        while (runHistory.size() > policy.getMaxRetainedRuns()) runHistory.pollLast();
    }

    private Path resolveUploadsBaseDir() {
        return Path.of("uploads").toAbsolutePath().normalize();
    }

    private static long elapsedMs(long t0) {
        return Math.max(0L, (System.nanoTime() - t0) / 1_000_000L);
    }
}
