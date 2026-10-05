package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.DocumentReportReason;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO tiếp nhận lý do và mô tả báo cáo vi phạm học liệu từ sinh viên hoặc độc giả.
 * <p>
 * Giúp người kiểm duyệt (Moderator/Admin) nắm bắt nguyên nhân phản ánh (ví dụ: vi phạm bản quyền, nội dung độc hại, tệp hỏng).
 * </p>
 */
public class DocumentReportForm {

    /** Lý do báo cáo vi phạm được chọn từ danh mục chuẩn ({@link DocumentReportReason}) */
    @NotNull(message = "Vui lòng chọn lý do báo cáo")
    private DocumentReportReason reason;

    /** Mô tả chi tiết vấn đề hoặc chứng cứ vi phạm từ người báo cáo (tối đa 1000 ký tự) */
    @Size(max = 1000, message = "Mô tả không được vượt quá 1000 ký tự")
    private String description;

    public DocumentReportReason getReason() { return reason; }
    public void setReason(DocumentReportReason reason) { this.reason = reason; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
}
