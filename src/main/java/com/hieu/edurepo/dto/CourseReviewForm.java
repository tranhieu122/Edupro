package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO gửi đánh giá và nhận xét khóa học từ phía học viên.
 * <p>
 * Yêu cầu học viên chọn số sao từ 1 đến 5 và cho phép để lại nhận xét chi tiết (tối đa 2000 ký tự).
 * </p>
 */
public class CourseReviewForm {

    /** Số sao đánh giá từ học viên (tối thiểu 1 sao, tối đa 5 sao, mặc định 5 sao) */
    @NotNull(message = "Vui lòng chọn số sao đánh giá")
    @Min(value = 1, message = "Đánh giá tối thiểu 1 sao")
    @Max(value = 5, message = "Đánh giá tối đa 5 sao")
    private Integer rating = 5;

    /** Nội dung nhận xét, góp ý chi tiết từ học viên (tùy chọn, tối đa 2000 ký tự) */
    @Size(max = 2000, message = "Nội dung nhận xét tối đa 2000 ký tự")
    private String comment;

    public CourseReviewForm() {}

    /**
     * Khởi tạo biểu mẫu đánh giá với số sao và nhận xét cụ thể.
     * @param rating số sao đánh giá (1-5)
     * @param comment nội dung bình luận
     */
    public CourseReviewForm(Integer rating, String comment) {
        this.rating = rating;
        this.comment = comment;
    }

    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }

    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
}
