package com.hieu.edurepo.enums;

/**
 * Định dạng nội dung của một bài học trong khóa học.
 */
public enum LessonType {
    DOCUMENT("Tài liệu học thuật / PDF"),
    VIDEO("Video bài giảng"),
    READING("Bài đọc / Lý thuyết"),
    QUIZ("Bài kiểm tra trắc nghiệm");

    private final String displayName;

    LessonType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
