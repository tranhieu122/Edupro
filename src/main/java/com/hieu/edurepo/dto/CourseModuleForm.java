package com.hieu.edurepo.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO dùng để tạo mới hoặc cập nhật chương / học phần (Module) của khóa học.
 * <p>
 * Cho phép thiết lập tiêu đề học phần, mô tả tóm tắt, thời lượng ước tính và thứ tự hiển thị.
 * </p>
 */
public class CourseModuleForm {

    /** ID của học phần (null nếu tạo mới, có giá trị nếu cập nhật) */
    private Long id;

    /** ID khóa học trực thuộc */
    private Long courseId;

    /** Tên tiêu đề của học phần (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Tên module không được để trống")
    @Size(max = 255, message = "Tên module tối đa 255 ký tự")
    private String title;

    /** Mô tả tóm tắt nội dung và mục tiêu của học phần */
    private String description;

    /** Thời lượng ước tính hoàn thành toàn bộ học phần tính theo phút */
    private int estimatedDurationMinutes = 0;

    /** Thứ tự hiển thị của học phần trong khóa học */
    private int displayOrder = 0;

    public CourseModuleForm() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCourseId() { return courseId; }
    public void setCourseId(Long courseId) { this.courseId = courseId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public int getEstimatedDurationMinutes() { return estimatedDurationMinutes; }
    public void setEstimatedDurationMinutes(int estimatedDurationMinutes) { this.estimatedDurationMinutes = estimatedDurationMinutes; }

    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }
}
