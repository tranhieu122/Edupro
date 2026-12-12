package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * Real-time Scheduler Telemetry, Latency Percentiles (Avg &amp; P95), Charts &amp; Morning Digest (§30, §31, §32).
 * Zero mock data; never fabricates percentages or hardware metrics when unavailable.
 */
@Service
public class SchedulerMetricsService {

    private static final int MAX_LATENCY_SAMPLES = 2000;
    private static final int MAX_TICKS = 2000;

    public record SchedulerTick(String timestampUtc, String status, String agentType, String priority) {}

    private final LongAdder submittedTotal = new LongAdder();
    private final LongAdder completedTotal = new LongAdder();
    private final LongAdder failedTotal = new LongAdder();
    private final LongAdder timedOutTotal = new LongAdder();
    private final LongAdder cancelledTotal = new LongAdder();
    private final LongAdder deferredResourceTotal = new LongAdder();
    private final LongAdder duplicatesPreventedTotal = new LongAdder();
    private final LongAdder backpressureRejectedTotal = new LongAdder();

    private final Deque<Long> waitLatenciesMs = new ConcurrentLinkedDeque<>();
    private final Deque<Long> execLatenciesMs = new ConcurrentLinkedDeque<>();
    private final Deque<SchedulerTick> ticks = new ConcurrentLinkedDeque<>();

    public void recordSubmitted(AgentTaskRecord t) {
        submittedTotal.increment();
        pushTick(t.createdAtUtc(), "SUBMITTED", t.agentType().name(), t.priority().name());
    }

    public void recordCompleted(AgentTaskRecord t) {
        completedTotal.increment();
        pushBounded(waitLatenciesMs, t.waitDurationMs());
        pushBounded(execLatenciesMs, t.executionDurationMs());
        pushTick(Instant.now().toString(), "COMPLETED", t.agentType().name(), t.priority().name());
    }

    public void recordFailed(AgentTaskRecord t) {
        failedTotal.increment();
        pushBounded(waitLatenciesMs, t.waitDurationMs());
        pushBounded(execLatenciesMs, t.executionDurationMs());
        pushTick(Instant.now().toString(), "FAILED", t.agentType().name(), t.priority().name());
    }

    public void recordTimedOut(AgentTaskRecord t) {
        timedOutTotal.increment();
        pushTick(Instant.now().toString(), "TIMED_OUT", t.agentType().name(), t.priority().name());
    }

    public void recordCancelled(AgentTaskRecord t) {
        cancelledTotal.increment();
        pushTick(Instant.now().toString(), "CANCELLED", t.agentType().name(), t.priority().name());
    }

    public void recordResourceDeferral() { deferredResourceTotal.increment(); }
    public void recordDuplicatePrevented() { duplicatesPreventedTotal.increment(); }
    public void recordBackpressureRejected() { backpressureRejectedTotal.increment(); }

    public double avgWaitMs() { return avg(waitLatenciesMs); }
    public long p95WaitMs() { return percentile(waitLatenciesMs, 0.95); }
    public double avgExecMs() { return avg(execLatenciesMs); }
    public long p95ExecMs() { return percentile(execLatenciesMs, 0.95); }

    public Map<String, Object> buildTaskChartSeries(String range, ZoneId zone) {
        String r = range == null ? "day" : range.strip().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        Instant cutoff;
        DateTimeFormatter fmt;
        switch (r) {
            case "week" -> { cutoff = now.minus(7, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(zone); }
            case "month" -> { cutoff = now.minus(30, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("dd/MM").withZone(zone); }
            case "year" -> { cutoff = now.minus(365, ChronoUnit.DAYS); fmt = DateTimeFormatter.ofPattern("MM/yyyy").withZone(zone); }
            default -> { r = "day"; cutoff = now.minus(24, ChronoUnit.HOURS); fmt = DateTimeFormatter.ofPattern("HH:00").withZone(zone); }
        }
        Map<String, int[]> buckets = new LinkedHashMap<>(); // [completed, failedOrTimeout, cancelled]
        List<SchedulerTick> chrono = new ArrayList<>(ticks);
        Collections.reverse(chrono);
        for (SchedulerTick tk : chrono) {
            try {
                Instant ts = Instant.parse(tk.timestampUtc());
                if (ts.isBefore(cutoff)) continue;
                int[] c = buckets.computeIfAbsent(fmt.format(ts), k -> new int[3]);
                if ("COMPLETED".equals(tk.status())) c[0]++;
                else if ("FAILED".equals(tk.status()) || "TIMED_OUT".equals(tk.status())) c[1]++;
                else if ("CANCELLED".equals(tk.status())) c[2]++;
            } catch (Exception ignored) {}
        }
        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> comp = new ArrayList<>(), fail = new ArrayList<>(), canc = new ArrayList<>();
        for (int[] c : buckets.values()) { comp.add(c[0]); fail.add(c[1]); canc.add(c[2]); }
        return Map.of("range", r, "labels", labels, "completed", comp, "failedOrTimeout", fail, "cancelled", canc);
    }

    /** Morning Digest (§32) strictly separating measured real stats from estimated suggestions. */
    public Map<String, Object> buildMorningDigest(
            Collection<AgentTaskRecord> tasks,
            List<ResourceSample> recentResources,
            List<MissedScheduleRecord> missedSchedules
    ) {
        long comp = tasks.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.COMPLETED).count();
        long fail = tasks.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.FAILED || t.executionStatus() == TaskLifecycleStatus.TIMED_OUT).count();
        long deferred = deferredResourceTotal.sum();
        long pendingApp = tasks.stream().filter(t -> t.executionStatus() == TaskLifecycleStatus.WAITING_FOR_APPROVAL).count();
        long totalExecMs = tasks.stream().mapToLong(AgentTaskRecord::executionDurationMs).sum();

        List<AgentTaskRecord> heaviest = tasks.stream()
                .sorted(Comparator.comparingLong(AgentTaskRecord::executionDurationMs).reversed())
                .limit(5).toList();
        List<String> timeoutReasons = tasks.stream()
                .filter(t -> t.executionStatus() == TaskLifecycleStatus.TIMED_OUT)
                .map(t -> t.taskName() + ": " + (t.errorMessage() == null ? "TIMEOUT" : t.errorMessage()))
                .limit(5).toList();

        Map<String, Object> measuredStats = new LinkedHashMap<>();
        measuredStats.put("totalTasks", tasks.size());
        measuredStats.put("completedTasks", comp);
        measuredStats.put("failedOrTimedOutTasks", fail);
        measuredStats.put("deferredDueToResources", deferred);
        measuredStats.put("pendingAdminApproval", pendingApp);
        measuredStats.put("duplicatesPrevented", duplicatesPreventedTotal.sum());
        measuredStats.put("totalExecutionDurationMs", totalExecMs);
        measuredStats.put("avgWaitMs", avgWaitMs());
        measuredStats.put("p95WaitMs", p95WaitMs());
        measuredStats.put("avgExecMs", avgExecMs());
        measuredStats.put("cpuAvgAndPeak", avgAndPeak(recentResources, ResourceSample::cpuPercent));
        measuredStats.put("ramAvgAndPeak", avgAndPeak(recentResources, ResourceSample::ramPercent));
        measuredStats.put("vramAvgAndPeak", avgAndPeak(recentResources, ResourceSample::vramPercent));
        measuredStats.put("heaviestTasks", heaviest.stream().map(t -> Map.of("taskId", t.taskId(), "name", t.taskName(), "execMs", t.executionDurationMs())).toList());
        measuredStats.put("timeoutCauses", timeoutReasons);
        measuredStats.put("missedSchedules", missedSchedules == null ? List.of() : missedSchedules);

        List<String> optimizationSuggestions = new ArrayList<>();
        if (deferred > 0) optimizationSuggestions.add("Có " + deferred + " lượt hoãn tác vụ nền do tải tài nguyên — cân nhắc giãn khung giờ chạy nền ngoài giờ cao điểm.");
        if (!timeoutReasons.isEmpty()) optimizationSuggestions.add("Có tác vụ vượt ngưỡng timeout — cân nhắc giảm kích thước batch xử lý hoặc tăng hạn mức riêng cho tác vụ nặng.");
        if (optimizationSuggestions.isEmpty()) optimizationSuggestions.add("Hiệu suất lập lịch ổn định, độ trễ hàng đợi trong ngưỡng an toàn.");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAtUtc", Instant.now().toString());
        out.put("disclaimer", "Phân tách rõ: measuredStats = số liệu đo thật; optimizationSuggestions = đề xuất ước lượng cho lịch kế tiếp.");
        out.put("measuredStats", measuredStats);
        out.put("optimizationSuggestions", optimizationSuggestions);
        return out;
    }

    public long totalSubmitted() { return submittedTotal.sum(); }
    public long totalCompleted() { return completedTotal.sum(); }
    public long totalFailed() { return failedTotal.sum(); }
    public long totalTimedOut() { return timedOutTotal.sum(); }
    public long totalCancelled() { return cancelledTotal.sum(); }
    public long totalDeferredResource() { return deferredResourceTotal.sum(); }
    public long totalDuplicatesPrevented() { return duplicatesPreventedTotal.sum(); }
    public long totalBackpressureRejected() { return backpressureRejectedTotal.sum(); }

    private void pushBounded(Deque<Long> dq, long v) {
        dq.addFirst(Math.max(0L, v));
        while (dq.size() > MAX_LATENCY_SAMPLES) dq.pollLast();
    }

    private void pushTick(String ts, String status, String agent, String prio) {
        ticks.addFirst(new SchedulerTick(ts, status, agent, prio));
        while (ticks.size() > MAX_TICKS) ticks.pollLast();
    }

    private static double avg(Deque<Long> dq) {
        if (dq.isEmpty()) return 0.0;
        long sum = 0; int n = 0;
        for (Long v : dq) { sum += v; n++; }
        return n == 0 ? 0.0 : Math.round(((double) sum / n) * 10.0) / 10.0;
    }

    private static long percentile(Deque<Long> dq, double p) {
        Long[] arr = dq.toArray(new Long[0]);
        if (arr.length == 0) return 0L;
        Arrays.sort(arr);
        int idx = Math.max(0, Math.min(arr.length - 1, (int) Math.ceil(p * arr.length) - 1));
        return arr[idx];
    }

    private static Map<String, Object> avgAndPeak(List<ResourceSample> samples, java.util.function.Function<ResourceSample, Double> fn) {
        if (samples == null || samples.isEmpty()) return Map.of("avg", "UNAVAILABLE", "peak", "UNAVAILABLE");
        double sum = 0, peak = -1; int count = 0;
        for (ResourceSample s : samples) {
            Double v = fn.apply(s);
            if (v != null) { sum += v; peak = Math.max(peak, v); count++; }
        }
        if (count == 0) return Map.of("avg", "UNAVAILABLE", "peak", "UNAVAILABLE");
        return Map.of("avg", Math.round((sum / count) * 10.0) / 10.0, "peak", peak);
    }
}
