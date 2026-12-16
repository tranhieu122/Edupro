package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.PredictiveWarning;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight Statistical Predictive Failure Detector (§26).
 *
 * <p>Uses Moving Average, Linear Trend Slope, Threshold Detection, and Consecutive Exceed Count
 * over real historical samples (RAM, JVM Heap, VRAM, Disk, ChatApi timeout, RAG latency, Queue size,
 * DB pool saturation, Indexing failure rate, Stuck tasks). Zero extra AI models.</p>
 */
@Service
public class PredictiveFailureDetector {

    private static final int MAX_SAMPLES = 30;
    private static final int MIN_TREND_SAMPLES = 4;

    private final ConcurrentHashMap<String, Deque<Double>> series = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> consecutiveExceed = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PredictiveWarning> activeWarnings = new ConcurrentHashMap<>();

    /**
     * Records a new numeric telemetry sample and evaluates statistical degradation signals.
     * Returns a {@link PredictiveWarning} only when sufficient real samples confirm an upward trend
     * or repeated threshold breach (never claims exact failure timestamps without sufficient data).
     */
    public Optional<PredictiveWarning> recordSample(
            String metricName,
            String component,
            double value,
            double warningThreshold,
            boolean higherIsWorse,
            String preventiveActionVi
    ) {
        if (metricName == null || metricName.isBlank() || Double.isNaN(value) || Double.isInfinite(value)) {
            return Optional.empty();
        }
        Deque<Double> deque = series.computeIfAbsent(metricName, k -> new ArrayDeque<>());
        List<Double> snapshot;
        synchronized (deque) {
            deque.addLast(value);
            while (deque.size() > MAX_SAMPLES) deque.removeFirst();
            snapshot = new ArrayList<>(deque);
        }

        boolean exceeded = higherIsWorse ? (value >= warningThreshold) : (value <= warningThreshold);
        int streak = consecutiveExceed.compute(metricName, (k, prev) -> exceeded ? ((prev == null ? 0 : prev) + 1) : 0);

        if (snapshot.size() < MIN_TREND_SAMPLES && streak < 3) {
            return Optional.empty();
        }

        double avg = snapshot.stream().mapToDouble(Double::doubleValue).average().orElse(value);
        double slope = computeLinearSlope(snapshot);
        boolean worseningTrend = higherIsWorse ? (slope > 0.5) : (slope < -0.5);

        if (streak >= 3 || (exceeded && worseningTrend)) {
            String sev = streak >= 4 ? "HIGH" : "MEDIUM";
            PredictiveWarning warning = new PredictiveWarning(
                    "pred_" + UUID.randomUUID().toString().substring(0, 8),
                    metricName,
                    component == null ? "SYSTEM" : component,
                    round2(value),
                    round2(avg),
                    round2(slope),
                    streak,
                    sev,
                    String.format(Locale.ROOT,
                            "Dấu hiệu suy giảm %s (%s): hiện tại=%.2f, TB trượt=%.2f, xu hướng/mẫu=%.2f (%d lần liên tiếp vượt ngưỡng %.2f).",
                            metricName, component, value, avg, slope, streak, warningThreshold),
                    preventiveActionVi == null ? "Theo dõi và tạm hoãn tác vụ nền nặng." : preventiveActionVi,
                    Instant.now().toString()
            );
            activeWarnings.put(metricName, warning);
            return Optional.of(warning);
        }

        if (!exceeded) {
            activeWarnings.remove(metricName);
        }
        return Optional.empty();
    }

    public List<PredictiveWarning> getActiveWarnings() {
        return new ArrayList<>(activeWarnings.values());
    }

    public void clearWarnings() {
        series.clear();
        consecutiveExceed.clear();
        activeWarnings.clear();
    }

    private static double computeLinearSlope(List<Double> ys) {
        int n = ys.size();
        if (n < 2) return 0.0;
        double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;
        for (int i = 0; i < n; i++) {
            sumX += i;
            sumY += ys.get(i);
            sumXY += i * ys.get(i);
            sumX2 += (double) i * i;
        }
        double denom = n * sumX2 - sumX * sumX;
        if (Math.abs(denom) < 1e-9) return 0.0;
        return (n * sumXY - sumX * sumY) / denom;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
