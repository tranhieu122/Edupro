package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.model.RoutingResult.MetadataField;
import com.hieu.edurepo.assistant.model.RoutingResult.QueryParameters;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Service xử lý các câu hỏi về thông tin metadata trong database của một tài liệu cụ thể.
 * Truy vấn trực tiếp từ MySQL, đảm bảo chính xác 100%, không bịa thông tin và không gọi LLM.
 */
@Service
@Transactional(readOnly = true)
public class DocumentMetadataService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DATE_ONLY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final DocumentVersionRepository versionRepository;
    private final AssistantStore assistantStore;

    public DocumentMetadataService(DocumentRepository documentRepository,
                                   DocumentReviewRepository reviewRepository,
                                   DocumentVersionRepository versionRepository,
                                   AssistantStore assistantStore) {
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
        this.versionRepository = versionRepository;
        this.assistantStore = assistantStore;
    }

    public String handle(QueryParameters params) {
        if (params.documentId() == null) {
            return "Vui lòng chọn hoặc mở một tài liệu để tra cứu thông tin chi tiết.";
        }

        Document document = documentRepository.findById(params.documentId()).orElse(null);
        if (document == null || document.getStatus() != com.hieu.edurepo.enums.DocumentStatus.PUBLISHED) {
            return "Không tìm thấy tài liệu này trong hệ thống hoặc tài liệu đã bị xóa.";
        }

        MetadataField field = params.metadataField() != null ? params.metadataField() : MetadataField.ALL;

        switch (field) {
            case VIEWS:
                return "Tài liệu **\"" + document.getTitle() + "\"** hiện có **" + document.getViewCount() + "** lượt xem.";

            case DOWNLOADS:
                return "Tài liệu **\"" + document.getTitle() + "\"** đã có **" + document.getDownloadCount() + "** lượt tải xuống.";

            case RATING:
                double avg = reviewRepository.averageVisibleRating(document.getId());
                long count = reviewRepository.countByDocumentIdAndHiddenFalse(document.getId());
                if (count == 0) {
                    return "Tài liệu **\"" + document.getTitle() + "\"** hiện **chưa có đánh giá nào** từ người dùng.";
                }
                return String.format(Locale.US, "Tài liệu **\"%s\"** có điểm đánh giá trung bình là **%.1f / 5.0 ⭐** (dựa trên **%d** lượt đánh giá).",
                        document.getTitle(), avg, count);

            case PUBLISHED_DATE:
                if (document.getPublishedAt() != null) {
                    return "Tài liệu **\"" + document.getTitle() + "\"** được xuất bản vào ngày **" + document.getPublishedAt().format(DATE_FMT) + "**.";
                } else if (document.getCreatedAt() != null) {
                    return "Tài liệu **\"" + document.getTitle() + "\"** được tải lên vào ngày **" + document.getCreatedAt().format(DATE_FMT) + "** (chưa có ngày xuất bản chính thức).";
                }
                return "Tài liệu **\"" + document.getTitle() + "\"** chưa có thông tin ngày đăng trong hệ thống.";

            case UPDATED_DATE:
                if (document.getUpdatedAt() != null) {
                    return "Tài liệu **\"" + document.getTitle() + "\"** được cập nhật gần nhất vào ngày **" + document.getUpdatedAt().format(DATE_FMT) + "**.";
                }
                return "Tài liệu **\"" + document.getTitle() + "\"** chưa có thông tin ngày cập nhật.";

            case AUTHOR:
            case UPLOADER:
                String author = document.getAuthorName() != null && !document.getAuthorName().isBlank() ? document.getAuthorName() : "Chưa rõ tác giả gốc";
                String uploader = document.getCreatedBy() != null && document.getCreatedBy().getFullName() != null && !document.getCreatedBy().getFullName().isBlank()
                        ? document.getCreatedBy().getFullName() : "Chưa rõ người đăng";
                return "Tài liệu **\"" + document.getTitle() + "\"**:\n- ✍️ **Tác giả:** " + author + "\n- 👤 **Người tải lên:** " + uploader;

            case CATEGORY:
                String catName = document.getCategory() != null ? document.getCategory().getName() : "Chưa phân loại";
                return "Tài liệu **\"" + document.getTitle() + "\"** thuộc danh mục **" + catName + "**.";

            case DEPARTMENT:
                String dept = document.getDepartment() != null ? document.getDepartment().getName() : "Chưa gán bộ môn";
                String faculty = (document.getDepartment() != null && document.getDepartment().getFaculty() != null)
                        ? document.getDepartment().getFaculty().getName() : "Chưa gán khoa";
                return "Tài liệu **\"" + document.getTitle() + "\"** thuộc:\n- 🏛 **Khoa:** " + faculty + "\n- 🏢 **Bộ môn:** " + dept;

            case VERSIONS:
                List<DocumentVersion> versions = versionRepository.findByDocumentIdOrderByVersionNumberDesc(document.getId());
                if (versions.isEmpty()) {
                    return "Tài liệu **\"" + document.getTitle() + "\"** hiện có **1 phiên bản** gốc.";
                }
                StringBuilder vb = new StringBuilder();
                vb.append("Tài liệu **\"").append(document.getTitle()).append("\"** hiện có **").append(versions.size()).append(" phiên bản**:\n");
                for (DocumentVersion v : versions) {
                    vb.append("- Phiên bản ").append(v.getVersionNumber());
                    if (v.isCurrentVersion()) vb.append(" **(hiện hành)**");
                    if (v.getCreatedAt() != null) vb.append(" - Ngày tạo: ").append(v.getCreatedAt().format(DATE_ONLY_FMT));
                    vb.append("\n");
                }
                return vb.toString().trim();

            case FILE_INFO:
                String sizeStr = formatFileSize(document.getFileSize());
                String typeStr = document.getFileType() != null ? document.getFileType().toUpperCase(Locale.ROOT) : "Tệp tin";
                return "Thông tin tệp tin của tài liệu **\"" + document.getTitle() + "\"**:\n"
                        + "- 📄 **Tên tệp:** " + (document.getFileName() != null ? document.getFileName() : "Chưa có tên tệp") + "\n"
                        + "- 🏷 **Định dạng:** " + typeStr + "\n"
                        + "- 💾 **Dung lượng:** " + sizeStr;

            case INDEX_STATUS:
                return explainIndexStatus(document.getId(), document.getTitle());

            case SUMMARY:
                if (document.getSummary() != null && !document.getSummary().isBlank()) {
                    return "### Tóm tắt tài liệu: \"" + document.getTitle() + "\"\n\n" + document.getSummary();
                } else if (document.getDescription() != null && !document.getDescription().isBlank()) {
                    return "### Mô tả tài liệu: \"" + document.getTitle() + "\"\n\n" + document.getDescription();
                }
                return "Tài liệu **\"" + document.getTitle() + "\"** chưa có phần tóm tắt sẵn có trong hệ thống. Bạn có thể đặt câu hỏi về nội dung chi tiết để hệ thống trích xuất và phân tích.";

            case ALL:
            default:
                return formatFullMetadata(document);
        }
    }

    private String explainIndexStatus(Long documentId, String title) {
        var rows = assistantStore.query("select status, error_code, chunk_count, partial_content from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1",
                (r, n) -> new IndexStatusRow(r.getString("status"), r.getString("error_code"), r.getInt("chunk_count"), r.getBoolean("partial_content")),
                documentId);

        if (rows.isEmpty()) {
            return "Tài liệu **\"" + title + "\"** hiện chưa được đưa vào hàng đợi lập chỉ mục tìm kiếm (NOT_INDEXED). Quản trị viên có thể bấm \"Lập lại chỉ mục\" để xử lý.";
        }

        IndexStatusRow row = rows.getFirst();
        switch (row.status()) {
            case "READY":
                return "Tài liệu **\"" + title + "\"** đã được lập chỉ mục thành công (" + row.chunkCount() + " đoạn văn bản). Bạn có thể hỏi đáp chi tiết mọi nội dung trong tài liệu này.";
            case "PROCESSING":
            case "QUEUED":
                return "Tài liệu **\"" + title + "\"** đang trong quá trình trích xuất và lập chỉ mục nội dung. Quá trình này thường mất từ 10-30 giây tùy theo kích thước tệp.";
            case "FAILED":
            case "INDEX_FAILED":
                String reason = row.errorCode() != null ? row.errorCode() : "Lỗi đọc tệp tin";
                return "Tài liệu **\"" + title + "\"** chưa thể lập chỉ mục (Trạng thái: " + row.status() + ", Mã lỗi: " + reason + "). Nguyên nhân có thể do tệp tin PDF quét ảnh (không có văn bản số), file bị đặt mật khẩu bảo vệ hoặc định dạng không hỗ trợ. Bạn vẫn có thể tra cứu thông tin metadata của tài liệu hoặc tải tệp về để xem.";
            case "SUPERSEDED":
                return "Tài liệu **\"" + title + "\"** vừa có phiên bản hoặc chỉ mục mới thay thế và đang chờ cập nhật lại chỉ mục tìm kiếm.";
            default:
                return "Trạng thái chỉ mục hiện tại của tài liệu: " + row.status();
        }
    }

    private String formatFullMetadata(Document doc) {
        double avg = reviewRepository.averageVisibleRating(doc.getId());
        long reviews = reviewRepository.countByDocumentIdAndHiddenFalse(doc.getId());
        String author = doc.getAuthorName() != null && !doc.getAuthorName().isBlank() ? doc.getAuthorName() : "Chưa rõ";
        String uploader = doc.getCreatedBy() != null ? doc.getCreatedBy().getFullName() : "Chưa rõ";
        String cat = doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại";
        String published = doc.getPublishedAt() != null ? doc.getPublishedAt().format(DATE_FMT) : "Chưa xuất bản";

        StringBuilder sb = new StringBuilder();
        sb.append("### Thông tin tài liệu: [").append(doc.getTitle()).append("](/view/").append(doc.getId()).append(")\n\n");
        sb.append("- ✍️ **Tác giả:** ").append(author).append("\n");
        sb.append("- 👤 **Người đăng:** ").append(uploader).append("\n");
        sb.append("- 📂 **Danh mục:** ").append(cat).append("\n");
        sb.append("- 👁 **Lượt xem:** ").append(doc.getViewCount()).append(" | ⬇ **Lượt tải:** ").append(doc.getDownloadCount()).append("\n");
        sb.append("- ⭐ **Đánh giá:** ").append(reviews > 0 ? String.format(Locale.US, "%.1f/5.0 (%d đánh giá)", avg, reviews) : "Chưa có đánh giá").append("\n");
        sb.append("- 📅 **Ngày xuất bản:** ").append(published).append("\n");
        sb.append("- 💾 **Dung lượng:** ").append(formatFileSize(doc.getFileSize())).append(" (").append(doc.getFileType() != null ? doc.getFileType().toUpperCase(Locale.ROOT) : "Tệp tin").append(")\n\n");
        sb.append("🔗 [Xem tài liệu trực tiếp](/view/").append(doc.getId()).append(") · [Tải xuống](/download/").append(doc.getId()).append(")");
        return sb.toString();
    }

    private static String formatFileSize(Long bytes) {
        if (bytes == null || bytes <= 0) return "Chưa xác định";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private record IndexStatusRow(String status, String errorCode, int chunkCount, boolean partialContent) {}
}
