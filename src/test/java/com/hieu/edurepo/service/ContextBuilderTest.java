package com.hieu.edurepo.service;

import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử bộ xây dựng ngữ cảnh RAG (Context Builder Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Định dạng System Prompt và User Prompt chuẩn xác cho mô hình ngôn ngữ lớn LLM.</li>
 *   <li>Tích hợp các đoạn trích dẫn (Document Chunks) kèm siêu dữ liệu số trang và độ tương đồng.</li>
 *   <li>Hỗ trợ chế độ hỏi đáp thu hẹp theo phạm vi tài liệu chỉ định (Scoped Document Q&A Context).</li>
 * </ul>
 */
class ContextBuilderTest {

    /**
     * Kiểm thử xây dựng ngữ cảnh khi danh sách kết quả tìm kiếm rỗng:
     * <ul>
     *   <li><b>Given:</b> Câu hỏi người dùng "Java là gì?" và danh sách kết quả rỗng {@code List.of()}.</li>
     *   <li><b>When:</b> Gọi {@code builder.buildContext("Java là gì?", List.of())}.</li>
     *   <li><b>Then:</b> System prompt không null, User prompt chứa câu hỏi và danh sách nguồn trích dẫn rỗng.</li>
     * </ul>
     */
    // Test Case: UT42
    @Test
    @DisplayName("Xây dựng ngữ cảnh khi không tìm thấy kết quả: Trả về prompt an toàn và sources rỗng")
    void testBuildContextWithEmptyResults() {
        RagProperties props = new RagProperties();
        ContextBuilder builder = new ContextBuilder(props);

        var result = builder.buildContext("Java là gì?", List.of());
        assertNotNull(result.systemPrompt());
        assertTrue(result.userPrompt().contains("Java là gì?"));
        assertTrue(result.sources().isEmpty());
    }

    /**
     * Kiểm thử xây dựng ngữ cảnh khi có kết quả tìm kiếm học liệu:
     * <ul>
     *   <li><b>Given:</b> Tài liệu "Lập trình Java căn bản" kèm một đoạn chunk nội dung có độ tương đồng 0.88.</li>
     *   <li><b>When:</b> Xây dựng ngữ cảnh prompt RAG qua {@code buildContext}.</li>
     *   <li><b>Then:</b> Prompt chứa nhãn "[Document 1]", tiêu đề tài liệu, trích dẫn nội dung và danh sách nguồn {@link com.hieu.edurepo.dto.RagSource} đầy đủ.</li>
     * </ul>
     */
    // Test Case: UT42
    @Test
    @DisplayName("Xây dựng ngữ cảnh hoàn chỉnh từ kết quả tìm kiếm kèm trích dẫn nguồn RagSource")
    void testBuildContextWithResults() {
        RagProperties props = new RagProperties();
        ContextBuilder builder = new ContextBuilder(props);

        Document doc = new Document();
        doc.setId(10L);
        doc.setTitle("Lập trình Java căn bản");

        DocumentChunk chunk = new DocumentChunk(doc, 0, "Java là ngôn ngữ lập trình hướng đối tượng mạnh mẽ.", null, 20);

        RagSearchResult searchResult = new RagSearchResult(doc, chunk, 0.88);
        var built = builder.buildContext("Java là gì?", List.of(searchResult));

        assertTrue(built.systemPrompt().contains("EduRepo"));
        assertTrue(built.userPrompt().contains("[Document 1]"));
        assertTrue(built.userPrompt().contains("Lập trình Java căn bản"));
        assertTrue(built.userPrompt().contains("Java là ngôn ngữ lập trình hướng đối tượng"));
        assertEquals(1, built.sources().size());
        assertEquals(10L, built.sources().get(0).documentId());
        assertEquals("Lập trình Java căn bản", built.sources().get(0).title());
        assertEquals(0, built.sources().get(0).chunkIndex());
        assertTrue(built.sources().get(0).excerpt().contains("Java là ngôn ngữ"));
        assertEquals(0.88, built.sources().get(0).relevance());
    }

    /**
     * Kiểm thử xây dựng ngữ cảnh hỏi đáp giới hạn trong phạm vi một tài liệu cụ thể (Scoped Q&A):
     * <ul>
     *   <li><b>Given:</b> Câu hỏi về bảo mật microservices trong phạm vi tài liệu ID=25L "Microservices Security Guidelines".</li>
     *   <li><b>When:</b> Gọi {@code builder.buildScopedContext(...)}.</li>
     *   <li><b>Then:</b> System prompt áp dụng chỉ dẫn SCOPED DOCUMENT Q&A nghiêm ngặt, chỉ trả lời dựa trên tài liệu chỉ định và gán nguồn ID=25L.</li>
     * </ul>
     */
    // Test Case: UT42
    @Test
    @DisplayName("Xây dựng ngữ cảnh hỏi đáp thu hẹp theo phạm vi tài liệu cụ thể (Scoped Document Q&A)")
    void testBuildScopedContext() {
        RagProperties props = new RagProperties();
        ContextBuilder builder = new ContextBuilder(props);

        Document doc = new Document();
        doc.setId(25L);
        doc.setTitle("Microservices Security Guidelines");

        DocumentChunk chunk = new DocumentChunk(doc, 0, "Authentication between microservices uses mTLS or JWT tokens.", null, 15);
        RagSearchResult searchResult = new RagSearchResult(doc, chunk, 0.92);

        var scopedBuilt = builder.buildScopedContext("Bảo mật microservices thế nào?", 25L, "Microservices Security Guidelines", List.of(searchResult));

        assertNotNull(scopedBuilt.systemPrompt());
        assertTrue(scopedBuilt.systemPrompt().contains("SCOPED DOCUMENT Q&A"));
        assertTrue(scopedBuilt.systemPrompt().contains("Microservices Security Guidelines"));
        assertTrue(scopedBuilt.systemPrompt().contains("ĐI THẲNG VÀO NỘI DUNG"));
        assertTrue(scopedBuilt.systemPrompt().contains("CẤU TRÚC MẠCH LẠC"));
        assertTrue(scopedBuilt.userPrompt().contains("Bảo mật microservices thế nào?"));
        assertEquals(1, scopedBuilt.sources().size());
        assertEquals(25L, scopedBuilt.sources().get(0).documentId());
    }
}
