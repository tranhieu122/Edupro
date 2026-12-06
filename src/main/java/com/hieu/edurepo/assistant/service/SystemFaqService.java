package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.RoutingResult.FaqTopic;
import org.springframework.stereotype.Service;

/**
 * Service giải đáp các câu hỏi thường gặp về tính năng và cách sử dụng hệ thống EduRepo.
 * Trả lời ngay tức thì bằng nội dung chuẩn hoá, không gọi API LLM.
 */
@Service
public class SystemFaqService {

    public String handle(FaqTopic topic) {
        if (topic == null) {
            return getSystemOverview();
        }

        return switch (topic) {
            case UPLOAD_DOC -> getUploadGuide();
            case SUBMITTER_REQUEST -> getSubmitterGuide();
            case SEARCH_DOC -> getSearchGuide();
            case REVIEW_DOC -> getReviewGuide();
            case CHAT_HISTORY -> getChatHistoryGuide();
            case SYSTEM_OVERVIEW -> getSystemOverview();
        };
    }

    public String getUploadGuide() {
        return """
                ### Hướng dẫn tải tài liệu lên EduRepo:
                1. Đăng nhập vào tài khoản của bạn và đảm bảo bạn có quyền **Người đăng (Submitter)** hoặc **Quản trị viên (Admin)**.
                2. Bấm vào nút **"Nộp tài liệu"** trên thanh menu điều hướng ở đầu trang (hoặc truy cập `/documents/upload`).
                3. Điền các thông tin học thuật:
                   - Tiêu đề tài liệu, mô tả và tóm tắt.
                   - Chọn danh mục, khoa/bộ môn tương ứng.
                   - Chọn tệp tài liệu từ máy tính (hỗ trợ PDF, DOCX, PPTX, XLSX).
                4. Bấm **"Gửi duyệt"**. Tài liệu sẽ được chuyển sang hàng đợi kiểm duyệt và sẽ xuất bản sau khi được phê duyệt.
                """;
    }

    public String getSubmitterGuide() {
        return """
                ### Hướng dẫn đăng ký quyền Người đăng tài liệu (Submitter):
                1. Sau khi đăng ký tài khoản thành viên thông thường, truy cập trang cá nhân hoặc đường dẫn `/submitter-requests`.
                2. Nhập lý do, chuyên ngành và cam kết bản quyền học thuật.
                3. Bấm **"Gửi yêu cầu"**. Ban quản trị EduRepo sẽ xem xét và kích hoạt quyền cho bạn trong vòng 24 giờ.
                """;
    }

    public String getSearchGuide() {
        return """
                ### Hướng dẫn tìm kiếm tài liệu trên EduRepo:
                1. Sử dụng thanh tìm kiếm nhanh ở header (gõ từ khóa và nhấn Enter).
                2. Hoặc truy cập trang **"Khám phá / Kho tài liệu"** (`/repository`) để dùng bộ lọc nâng cao:
                   - Lọc theo **Danh mục** chủ đề.
                   - Lọc theo **Khoa / Viện / Bộ môn**.
                   - Lọc theo **Cấp học** và **Ngôn ngữ**.
                   - Sắp xếp theo: Xem nhiều nhất, Mới nhất, Đánh giá cao nhất.
                3. Bạn cũng có thể hỏi trực tiếp Chatbot: *"Tìm tài liệu về Java"* hoặc *"Tài liệu nào được tải nhiều nhất?"*.
                """;
    }

    public String getReviewGuide() {
        return """
                ### Hướng dẫn đánh giá và nhận xét tài liệu:
                1. Mở trang chi tiết của tài liệu bạn muốn đánh giá.
                2. Cuộn xuống phần **"Đánh giá & Nhận xét"**.
                3. Chọn số sao từ 1 đến 5 sao và viết nội dung cảm nghĩ/góp ý của bạn.
                4. Nhấn **"Gửi đánh giá"**. Điểm đánh giá sẽ tự động được cập nhật vào thống kê chung của tài liệu.
                """;
    }

    public String getChatHistoryGuide() {
        return """
                ### Hướng dẫn xem lịch sử hỏi đáp:
                - Khi bạn ở trong trang **Workspace Chatbot** (`/assistant`), thanh sidebar bên trái sẽ hiển thị danh sách các cuộc trò chuyện gần đây của bạn.
                - Mỗi cuộc trò chuyện gắn liền với tài liệu tương ứng. Bạn có thể bấm vào từng mục để xem lại các câu hỏi và câu trả lời trước đó, đổi tên hoặc xóa hội thoại.
                """;
    }

    public String getSystemOverview() {
        return """
                ### Giới thiệu hệ thống EduRepo:
                **EduRepo** là kho lưu trữ và chia sẻ học liệu số thông minh dành cho trường đại học và cơ sở giáo dục.
                
                **Các chức năng nổi bật:**
                - 📚 **Kho học liệu số:** Quản lý tài liệu theo khoa, bộ môn, danh mục, cấp độ giáo dục.
                - 🤖 **Trợ lý AI học liệu:** Tra cứu thống kê, tìm kiếm tài liệu và hỏi đáp RAG trực tiếp vào nội dung tệp tin PDF/Word.
                - 🛡 **Quy trình kiểm duyệt:** Phê duyệt tài liệu minh bạch theo tiêu chuẩn học thuật.
                - ⭐ **Cộng đồng học thuật:** Đánh giá, chấm điểm sao, lưu dấu trang (bookmarks) và chia sẻ tri thức.
                """;
    }
}

