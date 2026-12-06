package com.hieu.edurepo.enums;

import java.util.Locale;

/**
 * Loại bảng xếp hạng học liệu trên hệ thống thống kê.
 */
public enum DocumentRankingType {
    VIEWS("Tài liệu được xem nhiều nhất"),
    DOWNLOADS("Tài liệu được tải nhiều nhất"),
    RATINGS("Tài liệu được đánh giá cao nhất");

    private final String label;

    DocumentRankingType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static DocumentRankingType parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Loại xếp hạng không được để trống.");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "VIEWS", "VIEW", "MOST_VIEWED", "MOST-VIEWED" -> VIEWS;
            case "DOWNLOADS", "DOWNLOAD", "MOST_DOWNLOADED", "MOST-DOWNLOADED" -> DOWNLOADS;
            case "RATINGS", "RATING", "HIGHEST_RATED", "TOP_RATED", "TOP-RATED" -> RATINGS;
            default -> throw new IllegalArgumentException("Loại xếp hạng không hợp lệ: " + raw);
        };
    }
}
