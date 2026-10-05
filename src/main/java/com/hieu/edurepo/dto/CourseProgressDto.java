package com.hieu.edurepo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * DTO tổng quan tiến độ của khóa học (Course Progress & Module breakdown & Weekly Goal).
 * <p>
 * Lưu trữ tỷ lệ phần trăm hoàn thành, danh sách tiến độ chi tiết từng học phần (module),
 * mục tiêu học tập hàng tuần và gợi ý bài học kế tiếp cần học.
 * </p>
 */
public class CourseProgressDto {

    /** ID của khóa học */
    private Long courseId;

    /** Tiêu đề của khóa học */
    private String courseTitle;

    /** Đường dẫn định danh tĩnh slug của khóa học */
    private String courseSlug;

    /** Tổng số lượng bài học trong toàn bộ khóa học */
    private int totalLessons;

    /** Số lượng bài học học viên đã hoàn thành */
    private int completedLessons;

    /** Tỷ lệ phần trăm tiến độ tổng thể (từ 0 đến 100%) */
    private int coursePercent;

    /** Trạng thái đã hoàn thành toàn bộ khóa học hay chưa */
    private boolean completed;

    /** Danh sách tiến độ học tập chi tiết theo từng học phần */
    private List<ModuleProgressDto> moduleProgressList = new ArrayList<>();

    /** Thông tin thống kê mục tiêu học tập hàng tuần của học viên */
    private WeeklyGoalDto weeklyGoal = new WeeklyGoalDto();

    /** ID của bài học tiếp theo cần học trong lộ trình */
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
