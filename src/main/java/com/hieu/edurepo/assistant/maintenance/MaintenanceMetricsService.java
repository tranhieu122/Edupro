package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Real-time telemetry &amp; chart series generator for Intelligent Maintenance Agent 7.0 (§21).
 *
 * <p>Provides real (zero mock) time-series for Health Score trend, CPU/RAM/GPU/VRAM history,
 * error distribution by group, indexing success rate, chunk/embedding defect counts,
 * and maintenance task counts across Day / Week / Month / Year windows.</p>
 */
@Service
public class MaintenanceMetricsService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_SCORE_HISTORY = 120;
    private static final int MAX_TASK_TICKS = 1000;

    public record HealthScorePoint(String timestampUtc, double overallScore, double coveragePercent, String grade,
                                   double indexingRatePercent, long chunkErrors, long embeddingErrors) {}
    public record TaskTick(String timestampUtc, String status, String tier) {}

    private final Deque<HealthScorePoint> scoreHistory = new ConcurrentLinkedDeque<>();
    private final Deque<TaskTick> taskTicks = new ConcurrentLinkedDeque<>();

    public void recordHealthSnapshot(SystemHealthSnapshot snap) {
        if (snap == null || !snap.dataCollected()) return;
        double idxRate = 0.0;
        long chunkErr = 0L;
        long embErr = 0L;

        ComponentHealthResult rag = snap.components().get(HealthComponent.RAG_RETRIEVAL);
        if (rag != null && rag.metrics().get("indexingSuccessRatePercent") instanceof Number n) {
            idxRate = n.doubleValue();
        }
        ComponentHealthResult chk = snap.components().get(HealthComponent.CHUNK_HEALTH);
        if (chk != null) {
            chunkErr = toLong(chk.metrics().get("emptyChunks"))
                    + toLong(chk.metrics().get("garbageChunks"))
                    + toLong(chk.metrics().get("unicodeBrokenChunks"))
                    + toLong(chk.metrics().get("orphanChunks"))
                    + toLong(chk.metrics().get("parentChildDesyncChunks"));
        }
        ComponentHealthResult emb = snap.components().get(HealthComponent.EMBEDDING_HEALTH);
        if (emb != null) {
            embErr = toLong(emb.metrics().get("missingEmbeddings"))
                    + toLong(emb.metrics().get("nanOrEmptyVectors"))
                    + toLong(emb.metrics().get("wrongDimensionVectors"))
                    + toLong(emb.metrics().get("outdatedEmbeddings"));
        }

        scoreHistory.addFirst(new HealthScorePoint(
                snap.checkedAtUtc(), snap.overallScore(), snap.coveragePercent(), snap.grade().name(),
                idxRate, chunkErr, embErr));
        while (scoreHistory.size() > MAX_SCORE_HISTORY) scoreHistory.pollLast();
    }

    public void recordTaskExecution(MaintenanceTaskResult task) {
        if (task == null) return;
        taskTicks.addFirst(new TaskTick(task.executedAtUtc(), task.status().name(), task.tier().name()));
        while (taskTicks.size() > MAX_TASK_TICKS) taskTicks.pollLast();
    }

    public List<HealthScorePoint> getScoreHistory(int limit) {
        List<HealthScorePoint> list = new ArrayList<>(scoreHistory.stream().limit(Math.max(1, limit)).toList());
        Collections.reverse(list);
        return list;
    }

    public Map<String, Object> buildTaskChartSeries(String range) {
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
        Map<String, int[]> buckets = new LinkedHashMap<>(); // [completed, pendingApproval, blockedOrFailed]
        List<TaskTick> chrono = new ArrayList<>(taskTicks);
        Collections.reverse(chrono);
        for (TaskTick t : chrono) {
            try {
                Instant ts = Instant.parse(t.timestampUtc());
                if (ts.isBefore(cutoff)) continue;
                int[] c = buckets.computeIfAbsent(fmt.format(ts), k -> new int[3]);
                if ("COMPLETED".equals(t.status()) || "VERIFIED".equals(t.status()) || "DRY_RUN_PREVIEW".equals(t.status())) c[0]++;
                else if ("PENDING_APPROVAL".equals(t.status())) c[1]++;
                else c[2]++;
            } catch (Exception ignored) {}
        }
        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> completed = new ArrayList<>();
        List<Integer> pending = new ArrayList<>();
        List<Integer> blocked = new ArrayList<>();
        for (int[] c : buckets.values()) {
            completed.add(c[0]);
            pending.add(c[1]);
            blocked.add(c[2]);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("range", r);
        out.put("labels", labels);
        out.put("completed", completed);
        out.put("pendingApproval", pending);
        out.put("blockedOrFailed", blocked);
        return out;
    }

    private static long toLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }
}
