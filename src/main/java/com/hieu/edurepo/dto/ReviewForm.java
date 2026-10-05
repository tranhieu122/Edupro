package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.ReviewAction;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO chấm điểm Rubric thẩm định học liệu của Giảng viên kiểm duyệt (Moderator / Reviewer).
 * <p>
 * Lưu trữ quyết định phê duyệt/từ chối/yêu cầu sửa đổi ({@link ReviewAction}), nhận xét góp ý,
 * cùng 3 điểm số Rubric thành phần theo thang điểm 1-5:
 * Chất lượng nội dung (contentQualityScore), Hiệu quả giảng dạy (teachingEffectivenessScore) và Mức độ dễ sử dụng (easeOfUseScore).
 * </p>
 */
public class ReviewForm {

    /** Quyết định thẩm định của kiểm duyệt viên (APPROVE, REJECT, REQUEST_CHANGES) */
    @NotNull(message = "Vui lòng chọn quyết định")
    private ReviewAction action;

    /** Nội dung nhận xét, phản biện hoặc lý do từ chối (tối đa 5000 ký tự) */
    @Size(max = 5000, message = "Góp ý không được vượt quá 5000 ký tự")
    private String comment;

    /** Điểm chất lượng học thuật và nội dung tài liệu (thang điểm 1-5) */
    @Min(value = 1, message = "Điểm chất lượng nội dung phải từ 1 đến 5")
    @Max(value = 5, message = "Điểm chất lượng nội dung phải từ 1 đến 5")
    private Integer contentQualityScore;

    /** Điểm hiệu quả sư phạm và tính ứng dụng trong giảng dạy/học tập (thang điểm 1-5) */
    @Min(value = 1, message = "Điểm hiệu quả giảng dạy phải từ 1 đến 5")
    @Max(value = 5, message = "Điểm hiệu quả giảng dạy phải từ 1 đến 5")
    private Integer teachingEffectivenessScore;

    /** Điểm độ thân thiện, cấu trúc rõ ràng, tính dễ tiếp cận và sử dụng (thang điểm 1-5) */
    @Min(value = 1, message = "Điểm dễ sử dụng phải từ 1 đến 5")
    @Max(value = 5, message = "Điểm dễ sử dụng phải từ 1 đến 5")
    private Integer easeOfUseScore;

    public ReviewAction getAction() { return action; }
    public void setAction(ReviewAction action) { this.action = action; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    public Integer getContentQualityScore() { return contentQualityScore; }
    public void setContentQualityScore(Integer contentQualityScore) { this.contentQualityScore = contentQualityScore; }
    public Integer getTeachingEffectivenessScore() { return teachingEffectivenessScore; }
    public void setTeachingEffectivenessScore(Integer teachingEffectivenessScore) { this.teachingEffectivenessScore = teachingEffectivenessScore; }
    public Integer getEaseOfUseScore() { return easeOfUseScore; }
    public void setEaseOfUseScore(Integer easeOfUseScore) { this.easeOfUseScore = easeOfUseScore; }
}
