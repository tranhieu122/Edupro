package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.LessonType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO dùng để tạo mới hoặc cập nhật nội dung bài học cụ thể trong học phần của khóa học.
 * <p>
 * Hỗ trợ các định dạng bài học đa dạng như VIDEO, READING (văn bản/tài liệu đính kèm),
 * liên kết tài liệu từ hệ thống thư viện, cùng tính năng cho phép học thử miễn phí (previewAllowed).
 * </p>
 */
public class CourseLessonForm {

    /** ID của bài học (null nếu tạo mới, có giá trị nếu chỉnh sửa) */
    private Long id;

    /** ID của học phần (module) chứa bài học này */
    private Long moduleId;

    /** Tiêu đề của bài học (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Tên bài học không được để trống")
    @Size(max = 255, message = "Tên bài học tối đa 255 ký tự")
    private String title;

    /** Tóm tắt nội dung bài học */
    private String description;

    /** Phân loại hình thức bài giảng (VIDEO, READING, QUIZ,...) */
    @NotNull(message = "Vui lòng chọn loại bài học")
    private LessonType lessonType = LessonType.READING;

    /** ID của tài liệu số trong thư viện EduRepo được đính kèm vào bài học này (nếu có) */
    private Long documentId;

    /** Đường dẫn URL video bài giảng (YouTube, Vimeo, Cloud Storage) */
    private String videoUrl;

    /** Nội dung văn bản chi tiết hoặc hướng dẫn thực hành của bài học */
    private String content;

    /** Thời lượng ước tính để hoàn thành bài học tính theo phút */
    private int durationMinutes = 0;

    /** Thứ tự hiển thị của bài học trong học phần (tăng dần) */
    private int displayOrder = 0;

    /** Cờ cho phép người học xem thử nội dung bài học này mà không cần đăng ký khóa học */
    private boolean previewAllowed = false;

    public CourseLessonForm() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getModuleId() { return moduleId; }
    public void setModuleId(Long moduleId) { this.moduleId = moduleId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public LessonType getLessonType() { return lessonType; }
    public void setLessonType(LessonType lessonType) { this.lessonType = lessonType; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public String getVideoUrl() { return videoUrl; }
    public void setVideoUrl(String videoUrl) { this.videoUrl = videoUrl; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }

    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    public boolean isPreviewAllowed() { return previewAllowed; }
    public void setPreviewAllowed(boolean previewAllowed) { this.previewAllowed = previewAllowed; }
}
