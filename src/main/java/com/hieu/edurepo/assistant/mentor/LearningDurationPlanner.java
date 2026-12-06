package com.hieu.edurepo.assistant.mentor;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Flexible Duration Planner for Dynamic Learning Roadmaps (Phase 10.2).
 * Supports 7, 14, 30, 60, 90, 180 (6 months), 365 (12 months), and custom day horizons.
 * Explicitly avoids guaranteeing employment outcomes.
 */
@Service
public class LearningDurationPlanner {

    public static final List<Integer> PRESET_DAYS = List.of(7, 14, 30, 60, 90, 180, 365);

    public static final String EMPLOYMENT_DISCLAIMER_VI =
            "Lưu ý: Lộ trình học tập mang tính định hướng và ước tính theo quỹ thời gian của bạn. "
            + "Việc hoàn thành lộ trình giúp củng cố nền tảng và dự án thực hành, không cam kết chắc chắn có việc làm.";

    public record DurationPlan(
            int durationDays,
            int estimatedWeeks,
            double hoursPerDay,
            int hoursPerWeek,
            int totalEstimatedHours,
            int recommendedPhases,
            String horizonLabel,
            String disclaimer
    ) {}

    public DurationPlan plan(Integer requestedDays, Integer requestedHoursPerDay, Integer fallbackHoursPerWeek) {
        int days = requestedDays == null ? 30 : Math.max(3, Math.min(730, requestedDays));
        double hoursPerDay;
        if (requestedHoursPerDay != null && requestedHoursPerDay > 0) {
            hoursPerDay = Math.min(10.0, requestedHoursPerDay);
        } else {
            int hpw = (fallbackHoursPerWeek != null && fallbackHoursPerWeek > 0) ? fallbackHoursPerWeek : 7;
            hoursPerDay = Math.max(0.5, Math.min(8.0, Math.round((hpw / 7.0) * 10.0) / 10.0));
        }
        int hoursPerWeek = Math.max(2, (int) Math.round(hoursPerDay * 7.0));
        int weeks = Math.max(1, (int) Math.ceil(days / 7.0));
        int totalHours = Math.max(4, (int) Math.round(days * hoursPerDay));
        int phases = days <= 14 ? 2 : (days <= 60 ? 3 : (days <= 180 ? 4 : 5));

        String label = switch (days) {
            case 7 -> "7 ngày (Tăng tốc nền tảng)";
            case 14 -> "14 ngày (Củng cố trọng tâm)";
            case 30 -> "30 ngày (1 tháng tiêu chuẩn)";
            case 60 -> "60 ngày (2 tháng chuyên sâu)";
            case 90 -> "90 ngày (3 tháng + dự án thực hành)";
            case 180 -> "6 tháng (Lộ trình nghề nghiệp có hệ thống)";
            case 365 -> "12 tháng (Lộ trình toàn diện & dự án lớn)";
            default -> days + " ngày (Tùy chỉnh)";
        };

        return new DurationPlan(days, weeks, hoursPerDay, hoursPerWeek, totalHours, phases, label, EMPLOYMENT_DISCLAIMER_VI);
    }

    public Map<String, Object> toMap(DurationPlan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("durationDays", p.durationDays());
        m.put("estimatedWeeks", p.estimatedWeeks());
        m.put("hoursPerDay", p.hoursPerDay());
        m.put("hoursPerWeek", p.hoursPerWeek());
        m.put("totalEstimatedHours", p.totalEstimatedHours());
        m.put("recommendedPhases", p.recommendedPhases());
        m.put("horizonLabel", p.horizonLabel());
        m.put("presetDays", PRESET_DAYS);
        m.put("disclaimer", p.disclaimer());
        return m;
    }
}
