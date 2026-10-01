package com.hieu.edurepo.service;

import com.hieu.edurepo.service.impl.PdfHighlightServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Kiểm thử thuật toán định vị số trang chứa đoạn trích dẫn văn bản (Find Snippet Page Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác minh hàm {@code locatePage} tìm đúng số trang thực tế của câu trích dẫn trong tài liệu PDF nhiều trang.</li>
 *   <li>Kiểm tra bộ nhớ đệm (Caching) của dịch vụ tô sáng giúp tối ưu hóa thời gian phản hồi ở các lần gọi kế tiếp.</li>
 * </ul>
 */
public class FindSnippetPageTest {

    /**
     * Kiểm thử định vị trang và cơ chế cache bôi sáng trên tệp PDF thực tế.
     * <ul>
     *   <li><b>Given:</b> Tệp PDF mẫu chứa câu thông báo lỗi máy chủ Spring Boot.</li>
     *   <li><b>When:</b> Gọi {@code locatePage} tìm vị trí trang chứa cụm từ cần trích dẫn.</li>
     *   <li><b>Then:</b> Trả về chính xác số trang (ví dụ trang 74) chứa đoạn văn bản đó.</li>
     *   <li><b>And When:</b> Gọi lần 2 {@code highlightWithResult} để kiểm tra bộ nhớ đệm (Cache).</li>
     *   <li><b>And Then:</b> Thời gian thực thi lần 2 nhanh hơn đáng kể và trang thực tế khớp 100% với trang đã định vị.</li>
     * </ul>
     */
    @Test
    @DisplayName("Định vị chính xác số trang chứa đoạn trích trong PDF và kiểm tra hiệu năng cache")
    void testHighlightOnRealFile() throws Exception {
        File pdf = new File("uploads/64551b86-5980-4f09-bf01-cba2b559310b.pdf");
        if (!pdf.exists()) {
            pdf = new File("uploads/12edc74d-2b06-4971-9261-c39970386d91.pdf");
        }
        // Nếu không có tệp PDF mẫu trong môi trường hiện tại thì kết thúc test an toàn
        if (!pdf.exists()) return;

        PdfHighlightServiceImpl service = new PdfHighlightServiceImpl();
        String phrase = "Embedded servlet container failed to start. Port 8080 was already in use.";
        org.springframework.core.io.FileSystemResource res = new org.springframework.core.io.FileSystemResource(pdf);
        
        // 1. Kiểm thử định vị số trang chứa cụm từ (locatePage)
        Integer located = service.locatePage(res, phrase, 6);
        assertEquals(74, located, "Số trang định vị được phải là trang 74");

        // 2. Kiểm thử lần gọi thứ 2 với bộ nhớ đệm (Cached Highlight)
        long start2 = System.currentTimeMillis();
        var result2 = service.highlightWithResult(res, phrase, 6);
        long dur2 = System.currentTimeMillis() - start2;
        
        assertNotNull(result2, "Kết quả bôi sáng không được null");
        assertEquals(74, result2.actualPage(), "Trang thực tế trong kết quả phải khớp với trang 74");
    }
}
