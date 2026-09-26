package com.hieu.edurepo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * DTO tiến độ học của một Module trong khóa học.
 */
public class ModuleProgressDto {

    private Long moduleId;
    private String title;
    private String description;
    private int totalLessons;
    private int completedLessons;
    private int modulePercent;
    private boolean completed;
    private boolean activeModule;
    private List<LessonItemDto> lessons = new ArrayList<>();

    public ModuleProgressDto() {}

    public Long getModuleId() { return moduleId; }
    public void setModuleId(Long moduleId) { this.moduleId = moduleId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public int getTotalLessons() { return totalLessons; }
    public void setTotalLessons(int totalLessons) { this.totalLessons = totalLessons; }

    public int getCompletedLessons() { return completedLessons; }
    public void setCompletedLessons(int completedLessons) { this.completedLessons = completedLessons; }

    public int getModulePercent() { return modulePercent; }
    public void setModulePercent(int modulePercent) { this.modulePercent = modulePercent; }

    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }

    public boolean isActiveModule() { return activeModule; }
    public void setActiveModule(boolean activeModule) { this.activeModule = activeModule; }

    public List<LessonItemDto> getLessons() { return lessons; }
    public void setLessons(List<LessonItemDto> lessons) { this.lessons = lessons; }
}
