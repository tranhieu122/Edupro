package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.assistant.AssistantResponseBuilder;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.mcp.McpModels.McpCallResult;
import com.hieu.edurepo.assistant.mcp.McpModels.McpException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Định dạng kết quả từ MCP Client thành phản hồi tiếng Việt rõ ràng, an toàn,
 * phân biệt minh bạch giữa: có kết quả, không có kết quả, thiếu thông tin,
 * không được phép và MCP không phản hồi. Tuyệt đối không suy đoán số liệu khi tool lỗi.
 */
public final class McpAnswerFormatter {

    public record SearchPresentation(String heading, String markdown, List<DocumentCardDto> cards, boolean empty) {}

    private McpAnswerFormatter() {}

    public static String formatMcpFailure(McpException ex) {
        if (ex == null) {
            return "Dịch vụ tra cứu MCP hiện không phản hồi. Hệ thống không suy đoán số liệu; bạn có thể thử lại sau hoặc đặt câu hỏi nội dung tài liệu (RAG).";
        }
        return switch (ex.code) {
            case "MCP_TIMEOUT" ->
                    "Dịch vụ tra cứu MCP phản hồi quá thời gian chờ. Hệ thống không suy đoán số liệu; vui lòng thử lại sau.";
            case "MCP_FORBIDDEN", "ACCESS_DENIED" ->
                    "Bạn không có quyền sử dụng công cụ tra cứu này.";
            case "MCP_UNAUTHORIZED" ->
                    "Phiên xác thực tra cứu MCP không hợp lệ. Vui lòng đăng nhập lại.";
            default ->
                    "Dịch vụ tra cứu MCP hiện không kết nối được. Hệ thống không suy đoán số liệu; bạn vẫn có thể hỏi nội dung học liệu (RAG) hoặc thử lại sau.";
        };
    }

    public static String formatToolError(McpCallResult res) {
        if (res.isAccessDenied()) {
            return res.message() != null && !res.message().isBlank()
                    ? res.message()
                    : "Bạn không có quyền xem thông tin này.";
        }
        if (res.isMissingInfo()) {
            return res.message() != null && !res.message().isBlank()
                    ? res.message()
                    : "Thiếu thông tin hoặc tham số tra cứu chưa hợp lệ. Vui lòng nêu rõ yêu cầu hơn.";
        }
        return res.message() != null && !res.message().isBlank()
                ? res.message()
                : "Công cụ tra cứu MCP hiện gặp lỗi. Hệ thống không suy đoán số liệu; vui lòng thử lại sau.";
    }

    public static SearchPresentation formatSearchPublishedDocuments(McpCallResult res, String fallbackKeyword) {
        JsonNode data = res.data();
        String keyword = data != null ? data.path("keyword").asString(fallbackKeyword == null ? "" : fallbackKeyword) : "";
        String department = data != null ? data.path("department").asString("") : "";
        JsonNode docsNode = data != null ? data.path("documents") : null;
        List<DocumentCardDto> cards = new ArrayList<>();
        if (docsNode != null && docsNode.isArray()) {
            for (JsonNode d : docsNode) {
                long id = d.path("id").asLong(0);
                if (id <= 0) continue;
                String title = d.path("title").asString("Tài liệu #" + id);
                String author = d.path("author").asString("Chưa rõ");
                String category = d.path("category").asString("Chưa phân loại");
                String dept = d.path("department").asString("");
                double avgRating = d.path("averageRating").asDouble(0.0);
                long ratingCount = d.path("ratingCount").asLong(0L);
                long viewCount = d.path("viewCount").asLong(0L);
                long downloadCount = d.path("downloadCount").asLong(0L);
                String publishedAt = d.path("publishedAt").asString("");
                String viewUrl = d.path("viewUrl").asString("/view/" + id);
                String downloadUrl = d.path("downloadUrl").asString("/download/" + id);
                cards.add(new DocumentCardDto(
                        id, title, "", "", category, dept.isBlank() ? null : dept, author,
                        "vi", "ALL_LEVELS", avgRating, ratingCount, viewCount, downloadCount,
                        publishedAt, "", null, null, viewUrl, downloadUrl
                ));
            }
        }
        if (cards.isEmpty()) {
            StringBuilder emptyMsg = new StringBuilder("Chưa tìm thấy tài liệu đã xuất bản nào phù hợp");
            if (!keyword.isBlank()) emptyMsg.append(" về “").append(keyword).append("”");
            if (!department.isBlank()) emptyMsg.append(" thuộc ").append(department);
            emptyMsg.append(" trong kho học liệu EduRepo.");
            return new SearchPresentation(emptyMsg.toString(), emptyMsg.toString(), List.of(), true);
        }
        StringBuilder heading = new StringBuilder("Tôi tìm thấy các tài liệu đã xuất bản phù hợp");
        if (!keyword.isBlank()) heading.append(" về “").append(keyword).append("”");
        if (!department.isBlank()) heading.append(" (").append(department).append(")");
        heading.append(":");
        String markdown = AssistantResponseBuilder.buildMarkdownAnswer(heading.toString(), cards);
        return new SearchPresentation(heading.toString(), markdown, List.copyOf(cards), false);
    }

    public static String formatDocumentMetadata(McpCallResult res) {
        if (res.isError()) return formatToolError(res);
        JsonNode d = res.data();
        if (d == null || !d.path("found").asBoolean(false)) {
            return d != null && !d.path("message").asString("").isBlank()
                    ? d.path("message").asString()
                    : "Không tìm thấy tài liệu phù hợp hoặc bạn không có quyền xem.";
        }
        String title = d.path("title").asString("Tài liệu");
        String viewUrl = d.path("viewUrl").asString("/view/" + d.path("id").asLong());
        String statusLabel = d.path("statusLabel").asString(d.path("status").asString(""));
        int versionNumber = d.path("versionNumber").asInt(1);
        int totalVersions = d.path("totalVersions").asInt(1);
        String indexStatus = d.path("indexStatus").asString("NOT_INDEXED");
        String indexMode = d.path("indexRetrievalMode").asString("KEYWORD_FALLBACK");
        int chunkCount = d.path("chunkCount").asInt(0);
        String indexCode = d.path("indexCode").asString("");

        StringBuilder sb = new StringBuilder();
        sb.append("### Thông tin tài liệu: [").append(title).append("](").append(viewUrl).append(")\n\n");
        sb.append("- **Trạng thái:** ").append(statusLabel).append(" (`").append(d.path("status").asString("")).append("`)\n");
        sb.append("- **Tác giả:** ").append(d.path("author").asString("Chưa rõ"))
                .append(" | **Người đăng:** ").append(d.path("uploader").asString("Chưa rõ")).append("\n");
        sb.append("- **Phiên bản hiện hành:** v").append(versionNumber)
                .append(" (tổng ").append(totalVersions).append(" phiên bản)\n");
        sb.append("- **Trạng thái chỉ mục RAG:** `").append(indexStatus).append("`");
        if (chunkCount > 0) sb.append(" (").append(chunkCount).append(" đoạn văn bản)");
        sb.append(" — Chế độ truy xuất: `").append(indexMode).append("`");
        if ("EMBEDDING_REINDEX_REQUIRED".equals(indexCode)) {
            sb.append(" *(vector cũ/chưa tương thích OpenAI, cần Admin reindex để bật semantic)*");
        }
        sb.append("\n");
        sb.append("- 🔗 [Mở tài liệu](").append(viewUrl).append(")");
        return sb.toString();
    }

    public static String formatMyDocuments(McpCallResult res) {
        if (res.isError()) return formatToolError(res);
        JsonNode d = res.data();
        JsonNode docs = d != null ? d.path("documents") : null;
        if (docs == null || !docs.isArray() || docs.isEmpty()) {
            String statusFilter = d != null ? d.path("statusFilter").asString("") : "";
            return statusFilter.isBlank()
                    ? "Bạn hiện chưa đăng tải tài liệu nào trong hệ thống EduRepo."
                    : "Bạn không có tài liệu nào ở trạng thái `" + statusFilter + "`.";
        }
        long total = d.path("total").asLong(docs.size());
        int page = d.path("page").asInt(1);
        StringBuilder sb = new StringBuilder();
        sb.append("### Tài liệu của bạn (trang ").append(page).append(", hiển thị ")
                .append(docs.size()).append("/").append(total).append(")\n\n");
        for (JsonNode doc : docs) {
            String url = doc.path("url").asString("/documents/" + doc.path("documentId").asLong());
            sb.append("- **[").append(doc.path("title").asString()).append("](").append(url).append(")** (#")
                    .append(doc.path("documentId").asLong()).append("): **")
                    .append(doc.path("statusLabel").asString(doc.path("status").asString())).append("** (`")
                    .append(doc.path("status").asString()).append("`)");
            String updated = doc.path("updatedAt").asString("");
            if (!updated.isBlank()) sb.append(" — Cập nhật: ").append(updated);
            sb.append("\n");
        }
        return sb.toString().trim();
    }

    public static String formatMyDocumentReviewStatus(McpCallResult res) {
        if (res.isError()) return formatToolError(res);
        JsonNode d = res.data();
        if (d == null || !d.path("found").asBoolean(false)) {
            String msg = d != null ? d.path("message").asString("") : "";
            return !msg.isBlank() ? msg : "Bạn hiện chưa gửi tài liệu nào hoặc không tìm thấy tài liệu thuộc tài khoản của bạn.";
        }
        JsonNode docs = d.path("documents");
        if (!docs.isArray() || docs.isEmpty()) {
            return "Bạn hiện chưa gửi tài liệu nào trong hệ thống EduRepo.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("### Trạng thái xét duyệt tài liệu của bạn (").append(docs.size()).append(" tài liệu)\n\n");
        for (JsonNode doc : docs) {
            String url = doc.path("url").asString("/documents/" + doc.path("documentId").asLong());
            sb.append("- **[").append(doc.path("title").asString()).append("](").append(url).append(")** (#")
                    .append(doc.path("documentId").asLong()).append("): **")
                    .append(doc.path("statusLabel").asString(doc.path("status").asString())).append("** (`")
                    .append(doc.path("status").asString()).append("`)");
            String updated = doc.path("updatedAt").asString("");
            if (!updated.isBlank()) sb.append(" — Cập nhật: ").append(updated);
            sb.append("\n");
            JsonNode latestReview = doc.path("latestReview");
            if (latestReview.isObject()) {
                String comment = latestReview.path("comment").asString("");
                if (!comment.isBlank()) {
                    sb.append("  - *Nhận xét kiểm duyệt:* ").append(comment).append("\n");
                }
            }
        }
        return sb.toString().trim();
    }

    public static String formatAssignedReviewDocuments(McpCallResult res) {
        if (res.isError()) return formatToolError(res);
        JsonNode d = res.data();
        JsonNode docs = d != null ? d.path("documents") : null;
        long total = d != null ? d.path("total").asLong(0) : 0;
        if (docs == null || !docs.isArray() || docs.isEmpty()) {
            return "Hàng chờ kiểm duyệt hiện không có tài liệu nào cần xử lý.";
        }
        int page = d.path("page").asInt(1);
        StringBuilder sb = new StringBuilder();
        sb.append("### Hàng chờ kiểm duyệt (trang ").append(page).append(", hiển thị ")
                .append(docs.size()).append("/").append(total).append(" tài liệu)\n\n");
        for (JsonNode doc : docs) {
            sb.append("- **[").append(doc.path("title").asString()).append("](")
                    .append(doc.path("url").asString("/reviews/" + doc.path("documentId").asLong()))
                    .append(")** (#").append(doc.path("documentId").asLong()).append(") — **")
                    .append(doc.path("statusLabel").asString(doc.path("status").asString())).append("** (`")
                    .append(doc.path("status").asString()).append("`)\n");
        }
        return sb.toString().trim();
    }

    public static String formatAdminIndexSummary(McpCallResult res) {
        if (res.isError()) return formatToolError(res);
        JsonNode d = res.data();
        if (d == null) {
            return "Không có dữ liệu thống kê chỉ mục.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("### Thống kê trạng thái chỉ mục RAG (`").append(d.path("overallStatus").asString("UNKNOWN")).append("`)\n\n");
        sb.append("- **Tổng tài liệu đã xuất bản:** ").append(d.path("publishedDocuments").asLong(0)).append("\n");
        sb.append("- **Sẵn sàng (READY):** ").append(d.path("ready").asLong(0))
                .append(" (Hybrid tương thích OpenAI: ").append(d.path("hybridReady").asLong(0))
                .append(", Keyword fallback: ").append(d.path("keywordFallback").asLong(0)).append(")\n");
        sb.append("- **Đang chờ (QUEUED):** ").append(d.path("queued").asLong(0)).append("\n");
        sb.append("- **Đang xử lý (PROCESSING):** ").append(d.path("processing").asLong(0)).append("\n");
        sb.append("- **Lỗi (FAILED):** ").append(d.path("failed").asLong(0)).append("\n");
        sb.append("- **Cũ hoặc chưa lập chỉ mục (STALE/UNINDEXED):** ").append(d.path("staleOrUnindexed").asLong(0)).append("\n");
        sb.append("\nĐể lập lại chỉ mục bằng OpenAI, hãy thử reindex 1 tài liệu trước rồi kiểm tra trạng thái và log vector hợp lệ.");
        return sb.toString();
    }
}
