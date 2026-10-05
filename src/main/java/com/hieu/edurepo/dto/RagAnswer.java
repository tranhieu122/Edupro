package com.hieu.edurepo.dto;

import java.util.List;

/**
 * DTO đóng gói câu trả lời hoàn chỉnh của Trợ lý AI kèm các nguồn trích dẫn giáo trình.
 *
 * @param answer Nội dung câu trả lời văn bản đã được AI tổng hợp từ các đoạn trích dẫn
 * @param sources Danh sách các nguồn trích dẫn học liệu được dùng làm căn cứ trả lời
 * @param foundInformation Cờ đánh dấu có tìm thấy tài liệu phù hợp trong kho tri thức hay không
 */
public record RagAnswer(String answer, List<RagSource> sources, boolean foundInformation) {

    /** Thông điệp trả lời mặc định khi không tìm thấy tài liệu liên quan trong hệ thống */
    public static final String NOT_FOUND_MESSAGE =
            "Mình chưa tìm thấy tài liệu phù hợp trong EduRepo.";

    /** Thông điệp phản hồi khi tìm thấy tài liệu nhưng chưa đủ thông tin chi tiết */
    public static final String INSUFFICIENT_MESSAGE =
            "Mình tìm thấy tài liệu liên quan nhưng chưa đủ thông tin để trả lời chính xác câu hỏi này. Bạn có thể mở tài liệu bên dưới để xem chi tiết.";

    /**
     * Tạo một đối tượng kết quả rỗng khi không tìm thấy thông tin phù hợp.
     * @return đối tượng RagAnswer thông báo không tìm thấy
     */
    public static RagAnswer notFound() {
        return new RagAnswer(NOT_FOUND_MESSAGE, List.of(), false);
    }
}
