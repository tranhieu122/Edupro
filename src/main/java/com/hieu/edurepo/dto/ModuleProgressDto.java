package com.hieu.edurepo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * DTO theo dõi tiến độ học tập chi tiết của một Học phần (Module) trong khóa học.
 * <p>
 * Lưu trữ tỷ lệ phần trăm hoàn thành của học phần, trạng thái kích hoạt và danh sách bài học con.
 * </p>
 */
public class ModuleProgressDto {

    /** ID định danh của học phần */
    private Long moduleId;

    /** Tiêu đề học phần */
    private String title;

    /** Mô tả tóm tắt học phần */
    private String description;

    /** Tổng số bài học thuộc học phần */
    private int totalLessons;

    /** Số bài học học viên đã hoàn thành */
    private int completedLessons;

    /** Tỷ lệ phần trăm hoàn thành học phần (0-100%) */
    private int modulePercent;

    /** Đánh dấu đã hoàn thành toàn bộ học phần */
    private boolean completed;

    /** Đánh dấu học phần này đang được chọn học hiện tại */
    private boolean activeModule;

    /** Danh sách thông tin chi tiết các bài học trong học phần */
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
