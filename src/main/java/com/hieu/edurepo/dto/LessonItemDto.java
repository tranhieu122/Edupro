package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.LessonType;

/**
 * DTO đại diện cho một bài học hiển thị trên thanh bên lộ trình (Learning Sidebar).
 * <p>
 * Lưu trữ trạng thái hoàn thành, bài học hiện tại đang xem và quyền xem thử miễn phí.
 * </p>
 */
public class LessonItemDto {

    /** ID định danh của bài học */
    private Long id;

    /** ID học phần chứa bài học này */
    private Long moduleId;

    /** Tiêu đề của bài học */
    private String title;

    /** Loại bài học (VIDEO, READING, QUIZ,...) */
    private LessonType lessonType;

    /** Thời lượng ước tính của bài học (phút) */
    private int durationMinutes;

    /** Đánh dấu học viên đã hoàn thành bài học này hay chưa */
    private boolean completed;

    /** Đánh dấu đây có phải bài học đang được mở trên màn hình hay không */
    private boolean current;

    /** Cờ cho phép xem thử mà không cần đăng ký khóa học */
    private boolean previewAllowed;

    /** Thứ tự hiển thị trong học phần */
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
