package com.hieu.edurepo.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * DTO biểu diễn một mẩu thông tin học liệu trích dẫn trong câu trả lời gợi ý của Trợ lý AI.
 *
 * @param id ID của tài liệu
 * @param title Tiêu đề của tài liệu
 * @param description Mô tả tóm tắt nội dung
 * @param category Tên danh mục phân loại
 * @param author Tên tác giả tài liệu
 * @param publishedAt Ngày phát hành tài liệu
 * @param detailUrl Đường dẫn URL điều hướng xem chi tiết tài liệu
 * @param actions Danh sách các nút hành động nhanh gợi ý (ví dụ: "Xem tóm tắt", "Tải xuống")
 * @param averageRating Điểm đánh giá sao trung bình (1.0 - 5.0)
 * @param reviewCount Tổng số lượt đánh giá
 * @param viewCount Tổng số lượt xem
 * @param downloadCount Tổng số lượt tải xuống
 */
public record DocumentAssistantItem(Long id, String title, String description, String category,
                                    String author, LocalDateTime publishedAt, String detailUrl,
                                    List<DocumentAssistantAction> actions,
                                    Double averageRating, Long reviewCount,
                                    Long viewCount, Long downloadCount) {

    public DocumentAssistantItem {
        actions = actions == null ? List.of() : List.copyOf(actions);
    }
}
