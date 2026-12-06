package com.hieu.edurepo.assistant.memory;

import java.util.Locale;

/**
 * 8-Layer Memory Taxonomy for EduRepo HRAM Memory 4.0 (Phase 9.1).
 * Reuses the existing unified relational + vector storage model rather than fragmenting into 8 separate stores.
 */
public enum MemoryLayer {
    WORKING("Bộ nhớ làm việc", 1),
    SHORT_TERM("Bộ nhớ ngắn hạn", 7),
    EPISODIC("Bộ nhớ sự kiện học tập", 90),
    SEMANTIC("Bộ nhớ ngữ nghĩa dài hạn", 365),
    PREFERENCE("Sở thích & phong cách học", 365),
    LEARNING("Tiến độ học tập", 365),
    GOAL("Mục tiêu ngắn & dài hạn", 365),
    PROJECT("Dự án đang thực hiện", 180);

    private final String labelVi;
    private final int defaultTtlDays;

    MemoryLayer(String labelVi, int defaultTtlDays) {
        this.labelVi = labelVi;
        this.defaultTtlDays = defaultTtlDays;
    }

    public String labelVi() {
        return labelVi;
    }

    public int defaultTtlDays() {
        return defaultTtlDays;
    }

    public static MemoryLayer fromCategory(String category) {
        if (category == null || category.isBlank()) return SEMANTIC;
        return switch (category.trim().toUpperCase(Locale.ROOT)) {
            case UserMemoryItemEntity.CAT_LEARNING_GOAL -> GOAL;
            case UserMemoryItemEntity.CAT_PREFERENCE -> PREFERENCE;
            case UserMemoryItemEntity.CAT_ROADMAP_PROGRESS, UserMemoryItemEntity.CAT_SKILL_LEVEL -> LEARNING;
            case "PROJECT", "CURRENT_PROJECT" -> PROJECT;
            case "EPISODIC", "STUDY_EVENT" -> EPISODIC;
            case "SHORT_TERM" -> SHORT_TERM;
            case "WORKING" -> WORKING;
            default -> SEMANTIC;
        };
    }

    public static MemoryLayer parseOrDefault(String raw, String fallbackCategory) {
        if (raw == null || raw.isBlank()) {
            return fromCategory(fallbackCategory);
        }
        try {
            return MemoryLayer.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fromCategory(fallbackCategory);
        }
    }
}
