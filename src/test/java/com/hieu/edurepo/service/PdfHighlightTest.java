package com.hieu.edurepo.service;

import com.hieu.edurepo.service.impl.PdfHighlightServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử dịch vụ bôi vàng đoạn trích trên tệp PDF (PDF Highlight Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra khả năng tìm kiếm cụm từ khóa (Phrase Search) trên tài liệu PDF vật lý.</li>
 *   <li>Xác minh khi cụm từ không tồn tại thì dịch vụ trả về null an toàn, không ném ngoại lệ làm sập luồng xử lý.</li>
 *   <li>Kiểm tra thuật toán sinh danh sách cụm từ ứng viên (Candidate Phrases Builder) để tăng tỷ lệ tìm thấy trích đoạn.</li>
 * </ul>
 */
class PdfHighlightTest {

    /**
     * Kiểm thử dịch vụ tô sáng đoạn trích trên tệp PDF mẫu:
     * <ul>
     *   <li><b>Given:</b> Thư mục uploads chứa tệp tài liệu PDF mẫu và đối tượng {@link PdfHighlightServiceImpl}.</li>
     *   <li><b>When:</b> Gọi highlight với một cụm từ hoàn toàn không tồn tại "NonExistentPhrase12345".</li>
     *   <li><b>Then:</b> Trả về null an toàn không gây lỗi luồng.</li>
     *   <li><b>And When:</b> Gọi {@code buildCandidatePhrases} với câu dài có tiền tố mô tả.</li>
     *   <li><b>And Then:</b> Tạo ra các cụm từ con ứng viên giúp tăng khả năng tìm thấy văn bản trên các trang PDF.</li>
     * </ul>
     */
    // Test Case: UT59
    @Test
    @DisplayName("Kiểm tra bôi vàng PDF: từ khóa không tồn tại trả về null an toàn, tách cụm từ ứng viên chính xác")
    void testHighlightPdfServiceOnSample() {
        PdfHighlightServiceImpl service = new PdfHighlightServiceImpl();
        File uploadsDir = new File("uploads");
        File[] pdfs = uploadsDir.listFiles((dir, name) -> name.endsWith(".pdf"));
        
        // Nếu môi trường test chưa có tệp PDF tải lên thì bỏ qua kiểm tra tệp thực
        if (pdfs == null || pdfs.length == 0) return;

        File samplePdf = pdfs[0];
        FileSystemResource resource = new FileSystemResource(samplePdf);

        // 1. Kiểm tra với cụm từ không tồn tại -> trả về null an toàn không gây lỗi
        byte[] resultNull = service.highlight(resource, "NonExistentPhrase12345", 1);
        assertNull(resultNull, "Cụm từ không có trong PDF phải trả về null");

        // 2. Kiểm tra bộ tách cụm từ ứng viên (Candidate Phrases Builder)
        var candidates = service.buildCandidatePhrases("Description: Embedded servlet container failed to start. Port 8080 was already in use.");
        assertFalse(candidates.isEmpty(), "Danh sách cụm từ ứng viên không được rỗng");
        assertTrue(candidates.stream().anyMatch(c -> c.contains("Embedded servlet container")),
                "Phải chứa cụm từ cốt lõi 'Embedded servlet container'");
    }
}
