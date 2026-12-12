package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * Real-time telemetry &amp; Day/Week/Month/Year activity analytics for Intelligent Memory Agent 7.0 (§14).
 */
@Service
public class MemoryMetricsService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_ACTIVITY_EVENTS = 1000;
    private static final int MAX_MAINTENANCE_HISTORY = 30;

    public record ActivityTick(String timestampUtc, String kind, boolean success, long durationMs) {}

    private final AiCacheMetrics aiCacheMetrics;

    private final LongAdder totalRetrievals = new LongAdder();
    private final LongAdder successfulRetrievals = new LongAdder();
    private final LongAdder totalRetrievalDurationMs = new LongAdder();
    private final LongAdder experienceReuseCount = new LongAdder();
    private final LongAdder consolidatedRecordsTotal = new LongAdder();
    private final LongAdder memorySecurityEvents = new LongAdder();
    private final Deque<ActivityTick> activityLog = new ConcurrentLinkedDeque<>();
    private final Deque<MaintenanceSummary> maintenanceHistory = new ConcurrentLinkedDeque<>();

    @Autowired
    public MemoryMetricsService(@Autowired(required = false) AiCacheMetrics aiCacheMetrics) {
        this.aiCacheMetrics = aiCacheMetrics;
    }

    public void recordRetrieval(boolean hit, long durationMs, int reusedExperiences) {
        totalRetrievals.increment();
        if (hit) successfulRetrievals.increment();
        totalRetrievalDurationMs.add(Math.max(0L, durationMs));
        if (reusedExperiences > 0) experienceReuseCount.add(reusedExperiences);
        addTick("RETRIEVAL", hit, durationMs);
    }

    public void recordWrite(boolean allowed) {
        if (!allowed) memorySecurityEvents.increment();
        addTick(allowed ? "WRITE" : "SECURITY_BLOCK", allowed, 0L);
    }

    public void recordSecurityEvent() {
        memorySecurityEvents.increment();
        addTick("SECURITY_BLOCK", false, 0L);
    }

    public void recordMaintenance(MaintenanceSummary summary) {
        if (summary == null) return;
        consolidatedRecordsTotal.add(summary.duplicatesMerged() + summary.experiencesConsolidated());
        maintenanceHistory.addFirst(summary);
        while (maintenanceHistory.size() > MAX_MAINTENANCE_HISTORY) {
            maintenanceHistory.pollLast();
        }
        addTick("MAINTENANCE", true, 0L);
    }

    public Map<String, Object> buildOverviewMetrics(
            Collection<MemoryRecord> allRecords,
            int episodicCount,
            int proceduralCount,
            int activeWorkingTasks,
            int activeShortTermSessions,
            int conflictCount,
            long storageBytes
    ) {
        Map<String, Integer> byType = new LinkedHashMap<>();
        for (MemoryType t : MemoryType.values()) byType.put(t.name(), 0);
        int staleCount = 0;
        int conflictedCount = conflictCount;
        for (MemoryRecord r : allRecords) {
            byType.merge(r.memoryType().name(), 1, Integer::sum);
            if (r.lifecycleStatus() == LifecycleStatus.STALE || r.lifecycleStatus() == LifecycleStatus.EXPIRED) staleCount++;
            if (r.lifecycleStatus() == LifecycleStatus.CONFLICTED) conflictedCount++;
        }
        byType.put(MemoryType.WORKING.name(), activeWorkingTasks);
        byType.put(MemoryType.SHORT_TERM.name(), activeShortTermSessions);
        byType.put(MemoryType.EPISODIC.name(), byType.getOrDefault(MemoryType.EPISODIC.name(), 0) + episodicCount);
        byType.put(MemoryType.PROCEDURAL.name(), proceduralCount);

        long ret = totalRetrievals.sum();
        double retRate = ret == 0 ? 100.0 : Math.round((successfulRetrievals.sum() * 1000.0) / ret) / 10.0;
        double avgLat = ret == 0 ? 0.0 : Math.round((totalRetrievalDurationMs.sum() * 10.0) / ret) / 10.0;

        double exactHitRate = 0.0;
        double semanticHitRate = 0.0;
        if (aiCacheMetrics != null) {
            Map<String, Object> snap = aiCacheMetrics.snapshot();
            if (snap.get("exactHitRatePercent") instanceof Number n) exactHitRate = n.doubleValue();
            if (snap.get("semanticHitRatePercent") instanceof Number n) semanticHitRate = n.doubleValue();
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", "ACTIVE");
        out.put("totalRecords", allRecords.size() + episodicCount + proceduralCount);
        out.put("storageBytes", storageBytes);
        out.put("storageKb", Math.round((storageBytes / 1024.0) * 10.0) / 10.0);
        out.put("countsByType", byType);
        out.put("exactCacheHitRatePercent", exactHitRate);
        out.put("semanticCacheHitRatePercent", semanticHitRate);
        out.put("retrievalSuccessRatePercent", retRate);
        out.put("averageRetrievalLatencyMs", avgLat);
        out.put("experienceReuseCount", experienceReuseCount.sum());
        out.put("staleCount", staleCount);
        out.put("conflictedCount", conflictedCount);
        out.put("consolidatedCount", consolidatedRecordsTotal.sum());
        out.put("securityEventsCount", memorySecurityEvents.sum());
        out.put("maintenanceHistory", List.copyOf(maintenanceHistory));
        out.put("chartDay", buildChartSeries("day"));
        return out;
    }

    public Map<String, Object> buildChartSeries(String range) {
        String r = range == null ? "day" : range.strip().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        Instant cutoff;
        DateTimeFormatter fmt;
        switch (r) {
            case "week" -> { cutoff = now.minus(7, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE); }
            case "month" -> { cutoff = now.minus(30, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(VN_ZONE); }
            case "year" -> { cutoff = now.minus(365, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("MM/yyyy").withZone(VN_ZONE); }
            default -> { r = "day"; cutoff = now.minus(24, ChronoUnit.HOURS); fmt = DateTimeFormatter.ofPattern("HH:00").withZone(VN_ZONE); }
        }
        Map<String, int[]> buckets = new LinkedHashMap<>(); // [retrievals, writes, securityBlocks]
        List<ActivityTick> chrono = new ArrayList<>(activityLog);
        Collections.reverse(chrono);
        for (ActivityTick t : chrono) {
            try {
                Instant ts = Instant.parse(t.timestampUtc());
                if (ts.isBefore(cutoff)) continue;
                int[] c = buckets.computeIfAbsent(fmt.format(ts), k -> new int[3]);
                if ("RETRIEVAL".equals(t.kind())) c[0]++;
                else if ("WRITE".equals(t.kind()) || "MAINTENANCE".equals(t.kind())) c[1]++;
                else if ("SECURITY_BLOCK".equals(t.kind())) c[2]++;
            } catch (Exception ignored) {}
        }
        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> retrievals = new ArrayList<>();
        List<Integer> writes = new ArrayList<>();
        List<Integer> blocks = new ArrayList<>();
        for (int[] c : buckets.values()) {
            retrievals.add(c[0]);
            writes.add(c[1]);
            blocks.add(c[2]);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("range", r);
        out.put("labels", labels);
        out.put("retrievals", retrievals);
        out.put("writes", writes);
        out.put("securityBlocks", blocks);
        return out;
    }

    private void addTick(String kind, boolean success, long durationMs) {
        activityLog.addFirst(new ActivityTick(Instant.now().toString(), kind, success, durationMs));
        while (activityLog.size() > MAX_ACTIVITY_EVENTS) activityLog.pollLast();
    }
}
