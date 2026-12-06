package com.hieu.edurepo.enums;

import java.util.Locale;

/**
 * Khoảng thời gian lọc bảng xếp hạng học liệu (tính theo múi giờ ứng dụng Asia/Ho_Chi_Minh).
 */
public enum RankingPeriod {
    LAST_1_HOUR("1 giờ gần nhất"),
    LAST_3_HOURS("3 giờ gần nhất"),
    LAST_6_HOURS("6 giờ gần nhất"),
    TODAY_MORNING("Sáng nay (06:00–12:00)"),
    TODAY_AFTERNOON("Chiều nay (12:00–18:00)"),
    TODAY_EVENING("Tối nay (18:00–24:00)"),
    DAY("Hôm nay"),
    LAST_7_DAYS("7 ngày gần nhất"),
    LAST_30_DAYS("30 ngày gần nhất"),
    WEEK("Tuần hiện tại"),
    MONTH("Tháng hiện tại"),
    QUARTER("Quý hiện tại"),
    YEAR("Năm hiện tại"),
    ALL("Toàn bộ thời gian");

    private final String label;

    RankingPeriod(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static RankingPeriod parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return ALL;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "LAST_1_HOUR", "LAST_1H", "1H" -> LAST_1_HOUR;
            case "LAST_3_HOURS", "LAST_3H", "3H" -> LAST_3_HOURS;
            case "LAST_6_HOURS", "LAST_6H", "6H" -> LAST_6_HOURS;
            case "TODAY_MORNING", "MORNING" -> TODAY_MORNING;
            case "TODAY_AFTERNOON", "AFTERNOON" -> TODAY_AFTERNOON;
            case "TODAY_EVENING", "EVENING" -> TODAY_EVENING;
            case "DAY", "TODAY" -> DAY;
            case "LAST_7_DAYS", "LAST7", "7D" -> LAST_7_DAYS;
            case "LAST_30_DAYS", "LAST30", "30D" -> LAST_30_DAYS;
            case "WEEK", "THIS_WEEK" -> WEEK;
            case "MONTH", "THIS_MONTH" -> MONTH;
            case "QUARTER", "THIS_QUARTER" -> QUARTER;
            case "YEAR", "THIS_YEAR" -> YEAR;
            case "ALL", "ALL_TIME" -> ALL;
            default -> throw new IllegalArgumentException("Khoảng thời gian thống kê không hợp lệ: " + raw);
        };
    }
}
