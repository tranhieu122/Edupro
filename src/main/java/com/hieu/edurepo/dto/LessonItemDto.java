package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.LessonType;

/**
 * DTO đại diện cho một bài học trong thanh sidebar học tập.
 */
public class LessonItemDto {

    private Long id;
    private Long moduleId;
    private String title;
    private LessonType lessonType;
    private int durationMinutes;
    private boolean completed;
    private boolean current;
    private boolean previewAllowed;
    private int displayOrder;

    public LessonItemDto() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getModuleId() { return moduleId; }
    public void setModuleId(Long moduleId) { this.moduleId = moduleId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public LessonType getLessonType() { return lessonType; }
    public void setLessonType(LessonType lessonType) { this.lessonType = lessonType; }

    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }

    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }

    public boolean isCurrent() { return current; }
    public void setCurrent(boolean current) { this.current = current; }

    public boolean isPreviewAllowed() { return previewAllowed; }
    public void setPreviewAllowed(boolean previewAllowed) { this.previewAllowed = previewAllowed; }

    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
