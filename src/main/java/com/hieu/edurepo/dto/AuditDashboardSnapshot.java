package com.hieu.edurepo.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;

public record AuditDashboardSnapshot(long total, long success, long failure, long activeActors,
        long loginFailures, long securityEvents, LocalDate from, LocalDate to,
        List<AuditActionMetric> actions, List<AuditGroupMetric> groups,
        List<AuditTimelinePoint> timeline, List<AuditHeatmapCell> heatmap) {
    public double successPercentage() { return total == 0 ? 0 : success * 100.0 / total; }
    public double failurePercentage() { return total == 0 ? 0 : failure * 100.0 / total; }

    /** Legacy top-eight display, derived from the same full distribution without a second query. */
    public List<AuditActionCount> topActionCounts() {
        List<AuditActionCount> values = new ArrayList<>();
        long other = 0;
        for (int index = 0; index < actions.size(); index++) {
            var item = actions.get(index);
            if (index < 8) values.add(new AuditActionCount(item.label(), item.count(), 0));
            else other += item.count();
        }
        if (other > 0) values.add(new AuditActionCount("Các hành động khác", other, 0, true));
        long max = Math.max(1, values.stream().mapToLong(AuditActionCount::count).max().orElse(1));
        return values.stream().map(item -> new AuditActionCount(item.label(), item.count(),
                item.count() * 100.0 / max, item.aggregate()))
                .sorted(Comparator.comparingLong(AuditActionCount::count).thenComparing(AuditActionCount::label)).toList();
    }
}
