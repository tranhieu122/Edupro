package com.hieu.edurepo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * DTO tổng quan tiến độ của khóa học (Course Progress & Module breakdown & Weekly Goal).
 */
public class CourseProgressDto {

    private Long courseId;
    private String courseTitle;
    private String courseSlug;
    private int totalLessons;
    private int completedLessons;
    private int coursePercent; // 0 to 100
    private boolean completed;
    private List<ModuleProgressDto> moduleProgressList = new ArrayList<>();
    private WeeklyGoalDto weeklyGoal = new WeeklyGoalDto();
    private Long nextLessonId;

    public CourseProgressDto() {}

    public Long getCourseId() { return courseId; }
    public void setCourseId(Long courseId) { this.courseId = courseId; }

    public String getCourseTitle() { return courseTitle; }
    public void setCourseTitle(String courseTitle) { this.courseTitle = courseTitle; }

    public String getCourseSlug() { return courseSlug; }
    public void setCourseSlug(String courseSlug) { this.courseSlug = courseSlug; }

    public int getTotalLessons() { return totalLessons; }
    public void setTotalLessons(int totalLessons) { this.totalLessons = totalLessons; }

    public int getCompletedLessons() { return completedLessons; }
    public void setCompletedLessons(int completedLessons) { this.completedLessons = completedLessons; }

    public int getCoursePercent() { return coursePercent; }
    public void setCoursePercent(int coursePercent) { this.coursePercent = coursePercent; }

    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }

    public List<ModuleProgressDto> getModuleProgressList() { return moduleProgressList; }
    public void setModuleProgressList(List<ModuleProgressDto> moduleProgressList) { this.moduleProgressList = moduleProgressList; }

    public WeeklyGoalDto getWeeklyGoal() { return weeklyGoal; }
    public void setWeeklyGoal(WeeklyGoalDto weeklyGoal) { this.weeklyGoal = weeklyGoal; }

    public Long getNextLessonId() { return nextLessonId; }
    public void setNextLessonId(Long nextLessonId) { this.nextLessonId = nextLessonId; }
}
