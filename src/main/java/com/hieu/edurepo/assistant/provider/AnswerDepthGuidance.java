package com.hieu.edurepo.assistant.provider;

/** Shared presentation guidance for user-facing answers, outside structured tool prompts. */
public final class AnswerDepthGuidance {
    private AnswerDepthGuidance() {}

    public static final String VIETNAMESE = """
            Mặc định giải thích đầy đủ khi câu hỏi yêu cầu kiến thức, hướng dẫn, phân tích hoặc lộ trình.
            Mở bằng câu trả lời chính, sau đó triển khai các ý cần thiết bằng tiêu đề rõ ràng và đoạn ngắn.
            Với kiến thức có đủ bằng chứng, giải thích bản chất, cách dùng, ví dụ cụ thể và lỗi thường gặp.
            Với hướng dẫn, nêu bước thực hiện, cách kiểm tra kết quả và việc nên làm tiếp theo.
            Với lộ trình, mỗi giai đoạn cần mục tiêu, nội dung học, thực hành, đầu ra và nguồn phù hợp đã xác minh.
            Không rút một câu hỏi nhiều yêu cầu thành vài câu chung chung hoặc chỉ liệt kê tên chủ đề.
            Độ dài phải đến từ nội dung hữu ích; không lặp ý, không kéo dài lời chào và không thêm dữ kiện thiếu bằng chứng.
            Nếu người dùng yêu cầu ngắn gọn, tóm tắt hoặc chỉ hỏi một dữ kiện đơn giản, hãy trả lời gọn.
            Giữ nguyên mọi giới hạn nguồn, trích dẫn, tính riêng tư và ngân sách đầu ra đang áp dụng.
            """;
}
