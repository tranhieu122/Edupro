package com.hieu.edurepo.enums;

/**
 * Cấp độ khó của khóa học (Cơ bản, Trung cấp, Nâng cao).
 */
public enum CourseLevel {
    BEGINNER("Cơ bản"),
    INTERMEDIATE("Trung cấp"),
    ADVANCED("Nâng cao");

    private final String displayName;

    CourseLevel(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
