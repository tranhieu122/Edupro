package com.hieu.edurepo.assistant.selfhealing;

import com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Self-Healing Metrics &amp; Real-Data Chart Aggregation Service (§28, §29).
 *
 * <p>All metrics are computed strictly from real incident records.
 * Strictly distinguishes {@code AUTO_RECOVERED} vs {@code MANUAL_ADMIN_RESOLVED},
 * and NEVER counts {@code DISMISSED} incidents as successful recoveries.</p>
 */
@Service
public class SelfHealingMetricsService {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public Map<String, Object> computeSummaryMetrics(
            Collection<IncidentRecord> incidents,
            Collection<RecoveryPlaybook> playbooks,
            RecoveryCircuitBreaker circuitBreaker,
            SelfHealingPolicy policy
    ) {
        int total = incidents.size();
        int active = 0;
        int recovering = 0;
        int autoRecovered = 0;
        int manualResolved = 0;
        int partial = 0;
        int waitingApproval = 0;
        int manualIntervention = 0;
        int recurred = 0;
        int dismissed = 0;
        int rollbackCount = 0;

        long totalMttdMs = 0;
        int mttdCount = 0;
        long totalMttrMs = 0;
        int mttrCount = 0;

        Map<String, Integer> byComponent = new LinkedHashMap<>();
        Map<String, Integer> bySeverity = new LinkedHashMap<>();
        Map<String, int[]> playbookStats = new LinkedHashMap<>(); // [attempts, successes]

        for (IncidentSeverity sev : IncidentSeverity.values()) {
            bySeverity.put(sev.name(), 0);
        }

        for (IncidentRecord inc : incidents) {
            byComponent.merge(inc.sourceComponent(), 1, Integer::sum);
            bySeverity.merge(inc.severity().name(), 1, Integer::sum);

            if (inc.recurrenceCount() > 0 || inc.status() == IncidentStatus.REOPENED) recurred++;
            rollbackCount += inc.rollbacks() == null ? 0 : inc.rollbacks().size();

            if (inc.detectionLatencyMs() >= 0) {
                totalMttdMs += inc.detectionLatencyMs();
                mttdCount++;
            }

            switch (inc.status()) {
                case RESOLVED -> {
                    if (inc.resolutionMode() == ResolutionMode.AUTO_RECOVERED) autoRecovered++;
                    else if (inc.resolutionMode() == ResolutionMode.MANUAL_ADMIN_RESOLVED) manualResolved++;
                    if (inc.recoveryDurationMs() > 0) {
                        totalMttrMs += inc.recoveryDurationMs();
                        mttrCount++;
                    }
                }
                case PARTIALLY_RESOLVED -> partial++;
                case WAITING_FOR_APPROVAL -> { waitingApproval++; active++; }
                case ESCALATED, FAILED, ROLLED_BACK, ROLLBACK_REQUIRED -> { manualIntervention++; active++; }
                case RECOVERING, VERIFYING -> { recovering++; active++; }
                case DISMISSED -> dismissed++;
                default -> active++;
            }

            if (inc.attempts() != null) {
                for (RecoveryAttempt att : inc.attempts()) {
                    if (att.dryRun()) continue;
                    int[] st = playbookStats.computeIfAbsent(att.playbookId(), k -> new int[2]);
                    st[0]++;
                    if ("VERIFIED_RESOLVED".equals(att.outcome()) || "SUCCEEDED".equals(att.outcome())) {
                        st[1]++;
                    }
                }
            }
        }

        // Denominator for recovery success rate strictly EXCLUDES DISMISSED incidents (§29)!
        int eligibleForRecoveryRate = Math.max(0, total - dismissed);
        int totalRecovered = autoRecovered + manualResolved;
        double recoverySuccessRate = eligibleForRecoveryRate == 0 ? 0.0
                : round2((totalRecovered * 100.0) / eligibleForRecoveryRate);
        double autoRecoveryRate = eligibleForRecoveryRate == 0 ? 0.0
                : round2((autoRecovered * 100.0) / eligibleForRecoveryRate);

        int totalRealAttempts = playbookStats.values().stream().mapToInt(a -> a[0]).sum();
        double rollbackRate = totalRealAttempts == 0 ? 0.0 : round2((rollbackCount * 100.0) / totalRealAttempts);

        List<Map<String, Object>> playbookEffectiveness = new ArrayList<>();
        for (var e : playbookStats.entrySet()) {
            int att = e.getValue()[0];
            int ok = e.getValue()[1];
            playbookEffectiveness.add(Map.of(
                    "playbookId", e.getKey(),
                    "attempts", att,
                    "successes", ok,
                    "successRatePercent", att == 0 ? 0.0 : round2((ok * 100.0) / att)
            ));
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", policy.isEnabled());
        m.put("healingLevel", policy.getMode().name());
        m.put("safeModeActive", circuitBreaker.isSafeModeActive());
        m.put("totalIncidents", total);
        m.put("activeIncidents", active);
        m.put("recoveringIncidents", recovering);
        m.put("resolvedIncidents", totalRecovered);
        m.put("autoRecoveredIncidents", autoRecovered);
        m.put("manualResolvedIncidents", manualResolved);
        m.put("partiallyResolvedIncidents", partial);
        m.put("waitingApprovalIncidents", waitingApproval);
        m.put("manualInterventionIncidents", manualIntervention);
        m.put("recurredIncidents", recurred);
        m.put("dismissedIncidents", dismissed);
        m.put("totalPlaybooks", playbooks.size());
        m.put("executablePlaybooks", playbooks.stream().filter(RecoveryPlaybook::executableHandlerImplemented).count());
        m.put("recoverySuccessRatePercent", recoverySuccessRate);
        m.put("autoRecoveryRatePercent", autoRecoveryRate);
        m.put("mttdMs", mttdCount == 0 ? 0.0 : round2((double) totalMttdMs / mttdCount));
        m.put("mttrMs", mttrCount == 0 ? 0.0 : round2((double) totalMttrMs / mttrCount));
        m.put("rollbackCount", rollbackCount);
        m.put("rollbackRatePercent", rollbackRate);
        m.put("circuitBreakerTrips", circuitBreaker.getTotalTripCount());
        m.put("byComponent", byComponent);
        m.put("bySeverity", bySeverity);
        m.put("playbookEffectiveness", playbookEffectiveness);
        return m;
    }

    /** Time-series chart data across day / week / month / year (§29). */
    public Map<String, Object> buildTrendChart(Collection<IncidentRecord> incidents, String range) {
        String r = range == null ? "day" : range.strip().toLowerCase(Locale.ROOT);
        DateTimeFormatter fmt = switch (r) {
            case "year" -> DateTimeFormatter.ofPattern("yyyy").withZone(VN_ZONE);
            case "month" -> DateTimeFormatter.ofPattern("yyyy-MM").withZone(VN_ZONE);
            case "week" -> DateTimeFormatter.ofPattern("yyyy-'W'ww").withZone(VN_ZONE);
            default -> DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(VN_ZONE);
        };

        Map<String, int[]> buckets = new TreeMap<>(); // [detected, autoRecovered, escalated, recurred]
        String todayKey = fmt.format(Instant.now());
        buckets.putIfAbsent(todayKey, new int[4]);

        for (IncidentRecord inc : incidents) {
            String key;
            try {
                key = fmt.format(Instant.parse(inc.firstDetectedAtUtc()));
            } catch (Exception ex) {
                key = LocalDate.now(VN_ZONE).toString();
            }
            int[] arr = buckets.computeIfAbsent(key, k -> new int[4]);
            arr[0]++;
            if (inc.status() == IncidentStatus.RESOLVED && inc.resolutionMode() == ResolutionMode.AUTO_RECOVERED) arr[1]++;
            if (inc.status() == IncidentStatus.ESCALATED || inc.status() == IncidentStatus.FAILED) arr[2]++;
            if (inc.recurrenceCount() > 0) arr[3]++;
        }

        List<String> labels = new ArrayList<>(buckets.keySet());
        List<Integer> detected = new ArrayList<>();
        List<Integer> autoRec = new ArrayList<>();
        List<Integer> escalated = new ArrayList<>();
        List<Integer> recurred = new ArrayList<>();
        for (int[] v : buckets.values()) {
            detected.add(v[0]);
            autoRec.add(v[1]);
            escalated.add(v[2]);
            recurred.add(v[3]);
        }

        Map<String, Object> chart = new LinkedHashMap<>();
        chart.put("range", r);
        chart.put("labels", labels);
        chart.put("detected", detected);
        chart.put("autoRecovered", autoRec);
        chart.put("escalated", escalated);
        chart.put("recurred", recurred);
        return chart;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
