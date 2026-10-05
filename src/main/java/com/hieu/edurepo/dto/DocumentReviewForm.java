package com.hieu.edurepo.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO gửi nhận xét và điểm số thẩm định học liệu theo thang tiêu chí Rubric đa chiều.
 * <p>
 * Bao gồm số sao đánh giá (1-5), nhận xét văn bản, và các tiêu chí đánh giá nhanh dạng checkbox:
 * mức độ hữu ích (helpful), dễ hiểu (easyToUnderstand), đúng chủ đề (onTopic) và chất lượng tệp tốt (goodFileQuality).
 * </p>
 */
public class DocumentReviewForm {

    /** Điểm xếp hạng sao (bắt buộc, từ 1 đến 5) */
    @NotNull(message = "Vui lòng chọn số sao")
    @Min(value = 1, message = "Số sao phải từ 1 đến 5")
    @Max(value = 5, message = "Số sao phải từ 1 đến 5")
    private Integer rating;

    /** Nội dung nhận xét chi tiết (tùy chọn, tối đa 500 ký tự) */
    @Size(max = 500, message = "Nhận xét không được vượt quá 500 ký tự")
    private String comment;

    /** Tiêu chí Rubric: Tài liệu có tính ứng dụng cao, bổ ích cho việc học */
    private boolean helpful;

    /** Tiêu chí Rubric: Trình bày mạch lạc, dễ hiểu */
    private boolean easyToUnderstand;

    /** Tiêu chí Rubric: Đúng trọng tâm chuyên môn, sát với đề cương môn học */
    private boolean onTopic;

    /** Tiêu chí Rubric: Định dạng rõ nét, không bị lỗi font, ảnh/chữ chất lượng tốt */
    private boolean goodFileQuality;

    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public boolean isHelpful() { return helpful; }
    public void setHelpful(boolean helpful) { this.helpful = helpful; }
    public boolean isEasyToUnderstand() { return easyToUnderstand; }
    public void setEasyToUnderstand(boolean easyToUnderstand) { this.easyToUnderstand = easyToUnderstand; }
    public boolean isOnTopic() { return onTopic; }
    public void setOnTopic(boolean onTopic) { this.onTopic = onTopic; }
    public boolean isGoodFileQuality() { return goodFileQuality; }
    public void setGoodFileQuality(boolean goodFileQuality) { this.goodFileQuality = goodFileQuality; }
}
