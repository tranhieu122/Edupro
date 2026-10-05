package com.hieu.edurepo.dto;

/**
 * DTO đại diện cho các hành động đề xuất của Trợ lý AI (gợi ý câu hỏi, tra cứu nguồn liên quan).
 *
 * @param label Nhãn văn bản hiển thị trên nút bấm (ví dụ: "Tóm tắt chương 1", "Xem tài liệu liên quan")
 * @param message Nội dung câu hỏi / truy vấn sẽ tự động được gửi tới bot khi người dùng nhấn vào nhãn
 */
public record DocumentAssistantAction(String label, String message) {

    public DocumentAssistantAction {
        label = clean(label);
        message = clean(message);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ");
    }
}
