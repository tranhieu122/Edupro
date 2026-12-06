package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;

import java.util.List;
import java.util.Locale;

/**
 * Trình xây dựng phản hồi chuẩn hóa cho EduRepo Chatbot và Catalog API.
 */
public final class AssistantResponseBuilder {

    private AssistantResponseBuilder() {}

    public static String buildMarkdownAnswer(String heading, List<DocumentCardDto> docs) {
        if (docs == null || docs.isEmpty()) {
            return "Không tìm thấy tài liệu phù hợp trong kho học liệu EduRepo.";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("### ").append(heading).append(" (").append(docs.size()).append(" kết quả):\n\n");

        int index = 1;
        for (DocumentCardDto d : docs) {
            String author = d.authorName() != null && !d.authorName().isBlank() ? d.authorName() : "Chưa rõ";
            String category = d.categoryName() != null ? d.categoryName() : "Chưa phân loại";
            String department = d.departmentName() != null && !d.departmentName().isBlank() ? d.departmentName() : "Chưa gán khoa/bộ môn";
            String ratingStr = (d.averageRating() != null && d.averageRating() > 0 && d.ratingCount() != null && d.ratingCount() > 0)
                    ? String.format(Locale.US, "%.1f ⭐ (%d đánh giá)", d.averageRating(), d.ratingCount())
                    : "Chưa có đánh giá";

            sb.append(index++).append(". **[").append(d.title()).append("](").append(d.viewUrl()).append(")**\n");
            sb.append("   - **Tác giả/người đăng:** ").append(author).append(" | **Danh mục:** ").append(category)
                    .append(" | **Khoa/bộ môn:** ").append(department).append("\n");
            sb.append("   - 👁 **Lượt xem:** ").append(d.viewCount() != null ? d.viewCount() : 0)
                    .append(" | ⬇ **Lượt tải:** ").append(d.downloadCount() != null ? d.downloadCount() : 0)
                    .append(" | ⭐ **Đánh giá:** ").append(ratingStr).append("\n");
            if (d.publishedAt() != null && !d.publishedAt().isBlank()) {
                sb.append("   - 📅 **Ngày đăng:** ").append(d.publishedAt()).append("\n");
            }
            sb.append("   - 🔗 [Xem tài liệu](").append(d.viewUrl()).append(") · [Tải xuống](").append(d.downloadUrl()).append(")\n\n");
        }

        return sb.toString().trim();
    }
}
