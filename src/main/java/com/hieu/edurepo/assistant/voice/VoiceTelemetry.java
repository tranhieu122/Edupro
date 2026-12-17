package com.hieu.edurepo.assistant.voice;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** In-memory daily aggregate; no user identifiers, audio or transcripts. */
@Component
public class VoiceTelemetry {
    private final MeterRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private LocalDate date;
    private long completed;
    private long voskStarts;
    private long whisperStarts;
    private long autoEndpointed;
    private long failovers;
    private long failed;
    private long fallback;
    private long rejected;
    private long disconnected;
    private double audioSeconds;
    private final long[] hourly = new long[24];
    private final List<Long> latencies = new ArrayList<>();
    private final Map<String, Long> errors = new java.util.LinkedHashMap<>();

    public VoiceTelemetry(MeterRegistry registry, Clock clock,
            @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String zone) {
        this.registry = registry;
        this.clock = clock;
        this.zone = ZoneId.of(zone);
        this.date = LocalDate.now(clock.withZone(this.zone));
    }

    private void rollover() {
        LocalDate now = LocalDate.now(clock.withZone(zone));
        if (date.equals(now)) return;
        date = now;
        completed = voskStarts = whisperStarts = autoEndpointed = failovers = failed = fallback = rejected = disconnected = 0;
        audioSeconds = 0;
        java.util.Arrays.fill(hourly, 0);
        latencies.clear();
        errors.clear();
    }

    public synchronized void start() {
        start("VOSK_LOCAL");
    }

    public synchronized void start(String provider) {
        rollover();
        String tag;
        if ("WHISPER_LOCAL".equalsIgnoreCase(provider)) {
            whisperStarts++;
            tag = "whisper_local";
        } else {
            voskStarts++;
            tag = "vosk_local";
        }
        registry.counter("edurepo.voice.started", "provider", tag).increment();
    }

    public synchronized void autoEndpoint() {
        rollover();
        autoEndpointed++;
        registry.counter("edurepo.voice.auto_endpoint").increment();
    }

    public synchronized void failover() {
        rollover();
        failovers++;
        registry.counter("edurepo.voice.failover").increment();
    }

    public synchronized void complete(long millis, double seconds) {
        rollover();
        completed++;
        audioSeconds += seconds;
        hourly[java.time.ZonedDateTime.now(clock.withZone(zone)).getHour()]++;
        if (latencies.size() < 10000) latencies.add(millis);
        registry.counter("edurepo.voice.completed").increment();
        registry.timer("edurepo.voice.recognition.latency").record(
                java.time.Duration.ofMillis(Math.max(0, millis)));
    }

    public synchronized void fail(String reason) {
        rollover();
        failed++;
        errors.merge(reason, 1L, Long::sum);
        hourly[java.time.ZonedDateTime.now(clock.withZone(zone)).getHour()]++;
        registry.counter("edurepo.voice.failed", "reason", reason).increment();
    }

    public synchronized void fallback() {
        rollover();
        fallback++;
        registry.counter("edurepo.voice.fallback").increment();
    }

    public synchronized void reject() { rollover(); rejected++; }
    public synchronized void disconnect() { rollover(); disconnected++; }

    public synchronized Map<String, Object> snapshot() {
        rollover();
        long total = completed + failed;
        List<Long> sorted = new ArrayList<>(latencies);
        Collections.sort(sorted);
        long sum = sorted.stream().mapToLong(Long::longValue).sum();
        Long average = sorted.isEmpty() ? null : Math.round((double) sum / sorted.size());
        Long p95 = sorted.isEmpty() ? null : sorted.get((int) Math.ceil(sorted.size() * .95) - 1);
        List<Long> trend = java.util.Arrays.stream(hourly).boxed().toList();
        Map<String, Long> latencyBuckets = new java.util.LinkedHashMap<>();
        latencyBuckets.put("Dưới 1 giây", sorted.stream().filter(value -> value < 1000).count());
        latencyBuckets.put("1–3 giây", sorted.stream().filter(value -> value >= 1000 && value < 3000).count());
        latencyBuckets.put("3–10 giây", sorted.stream().filter(value -> value >= 3000 && value < 10000).count());
        latencyBuckets.put("Trên 10 giây", sorted.stream().filter(value -> value >= 10000).count());
        return Map.ofEntries(
                Map.entry("date", date.toString()),
                Map.entry("completed", completed),
                Map.entry("voskStarts", voskStarts),
                Map.entry("whisperStarts", whisperStarts),
                Map.entry("autoEndpointed", autoEndpointed),
                Map.entry("failovers", failovers),
                Map.entry("failed", failed),
                Map.entry("fallback", fallback),
                Map.entry("rejected", rejected),
                Map.entry("disconnected", disconnected),
                Map.entry("audioSeconds", Math.round(audioSeconds)),
                Map.entry("completionRate", total == 0 ? 0 : Math.round(completed * 100.0 / total)),
                Map.entry("errorRate", total == 0 ? 0 : Math.round(failed * 100.0 / total)),
                Map.entry("fallbackRate", (voskStarts + whisperStarts + fallback) == 0 ? 0
                        : Math.round(fallback * 100.0 / (voskStarts + whisperStarts + fallback))),
                Map.entry("trend", trend),
                Map.entry("latencyBuckets", latencyBuckets),
                Map.entry("errorGroups", new java.util.LinkedHashMap<>(errors)),
                Map.entry("averageLatencyMillis", average == null ? "" : average),
                Map.entry("p95LatencyMillis", p95 == null ? "" : p95));
    }
}
