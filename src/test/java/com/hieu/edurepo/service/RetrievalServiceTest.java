package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.service.impl.RetrievalServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ truy xuất tài liệu (Retrieval Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đánh giá tính chính xác của công thức tính độ đo tương đồng Cosine Similarity trên không gian vector.</li>
 *   <li>Kiểm tra bộ lọc ngưỡng tương đồng (Similarity Threshold) nhằm loại bỏ các đoạn văn bản có độ liên quan thấp.</li>
 *   <li>Kiểm tra cơ chế dự phòng tìm kiếm từ khóa tiếng Việt không dấu (Lexical Fallback) khi mô hình Embedding không phản hồi.</li>
 *   <li>Kiểm định chống nhiễm chéo chủ đề (Anti-Contamination) nhằm ngăn chặn từ dừng thông dụng gây sai lệch kết quả tìm kiếm.</li>
 * </ul>
 */
class RetrievalServiceTest {

    /**
     * Kiểm thử công thức tính độ tương đồng Cosine giữa hai vector đặc trưng:
     * <ul>
     *   <li><b>Given:</b> Các cặp vector: đồng hướng [1,0,0] và [1,0,0], trực giao [1,0,0] và [0,1,0], ngược hướng [1,0,0] và [-1,0,0].</li>
     *   <li><b>When:</b> Tính toán qua {@code RetrievalServiceImpl.cosineSimilarity(v1, v2)}.</li>
     *   <li><b>Then:</b> Trả về lần lượt 1.0 (trùng khớp tuyệt đối), 0.0 (không liên quan) và -1.0 (ngược hướng hoàn toàn).</li>
     * </ul>
     */
    // Test Case: UT177
    @Test
    @DisplayName("Độ tương đồng Cosine: Tính toán chính xác các trường hợp đồng hướng (1.0), trực giao (0.0) và đối hướng (-1.0)")
    void testCosineSimilarityCalculation() {
        List<Double> v1 = List.of(1.0, 0.0, 0.0);
        List<Double> v2 = List.of(1.0, 0.0, 0.0);
        assertEquals(1.0, RetrievalServiceImpl.cosineSimilarity(v1, v2), 0.0001);

        List<Double> v3 = List.of(0.0, 1.0, 0.0);
        assertEquals(0.0, RetrievalServiceImpl.cosineSimilarity(v1, v3), 0.0001);

        List<Double> v4 = List.of(-1.0, 0.0, 0.0);
        assertEquals(-1.0, RetrievalServiceImpl.cosineSimilarity(v1, v4), 0.0001);
    }

    /**
     * Kiểm thử cơ chế lọc kết quả tìm kiếm vector theo ngưỡng tương đồng tối thiểu:
     * <ul>
     *   <li><b>Given:</b> Ngưỡng tương đồng được đặt là 0.5. Kho dữ liệu có 2 chunk: chunk1 có độ tương đồng 1.0, chunk2 có độ tương đồng 0.0.</li>
     *   <li><b>When:</b> Thực hiện truy vấn tìm kiếm với từ khóa "Spring Boot".</li>
     *   <li><b>Then:</b> Chỉ trả về 1 kết quả duy nhất của chunk1 (vượt ngưỡng 0.5), loại bỏ hoàn toàn chunk2.</li>
     * </ul>
     */
    // Test Case: UT75
    @Test
    @DisplayName("Truy xuất vector: Lọc và loại bỏ các chunk có điểm tương đồng dưới ngưỡng quy định")
    void testRetrieveWithThreshold() throws Exception {
        DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
        EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
        RagProperties props = new RagProperties();
        props.setTopK(3);
        props.setSimilarityThreshold(0.5);
        ObjectMapper mapper = new ObjectMapper();

        Document doc = new Document();
        doc.setId(1L);
        doc.setTitle("Spring Boot Guide");

        DocumentChunk chunk1 = new DocumentChunk(doc, 0, "Spring Boot content", mapper.writeValueAsString(List.of(1.0, 0.0)), 10);
        DocumentChunk chunk2 = new DocumentChunk(doc, 1, "Other content", mapper.writeValueAsString(List.of(0.0, 1.0)), 10);

        when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(chunk1, chunk2));
        when(mockEmbedding.embedText("Spring Boot")).thenReturn(List.of(1.0, 0.0));

        RetrievalService retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
        var results = retrieval.retrieve("Spring Boot");

        assertEquals(1, results.size());
        assertEquals(1L, results.get(0).document().getId());
        assertEquals(1.0, results.get(0).similarity(), 0.001);
    }

    /**
     * Kiểm thử cơ chế tìm kiếm từ khóa dự phòng hỗ trợ tiếng Việt không dấu:
     * <ul>
     *   <li><b>Given:</b> Người dùng nhập câu truy vấn không dấu "co so du lieu" và mô hình embedding không khả dụng.</li>
     *   <li><b>When:</b> Kích hoạt thuật toán Lexical Fallback tìm kiếm trong kho học liệu tiếng Việt có dấu.</li>
     *   <li><b>Then:</b> Trùng khớp chính xác với tài liệu "Cơ sở dữ liệu quan hệ" dựa trên bộ chuẩn hóa tiếng Việt loại bỏ dấu thanh.</li>
     * </ul>
     */
    // Test Case: IT80
    @Test
    @DisplayName("Lexical Fallback: Tìm kiếm từ khóa chuẩn hóa tiếng Việt không dấu khớp với nội dung có dấu")
    void lexicalFallbackMatchesVietnameseWithoutDiacritics() {
        DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
        EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
        RagProperties props = new RagProperties();
        props.setSimilarityThreshold(0.9);
        ObjectMapper mapper = new ObjectMapper();

        Document doc = new Document();
        doc.setId(2L);
        doc.setTitle("Cơ sở dữ liệu");
        DocumentChunk chunk = new DocumentChunk(doc, 3,
                "Cơ sở dữ liệu quan hệ sử dụng bảng và khóa.", null, 12);

        when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(chunk));
        when(mockEmbedding.embedText("co so du lieu")).thenReturn(List.of());

        RetrievalService retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
        var results = retrieval.retrieve("co so du lieu");

        assertEquals(1, results.size());
        assertEquals(3, results.get(0).chunk().getChunkIndex());
    }

    /**
     * Kiểm thử chống ô nhiễm ngữ cảnh học liệu (Anti-Contamination Test):
     * <ul>
     *   <li><b>Given:</b> Câu hỏi tự nhiên chứa nhiều từ dừng tiếng Việt ("Tìm tài liệu về spring boot giúp ích gì"). Kho tài liệu gồm: sách AI chứa từ dừng và giáo trình Spring Boot.</li>
     *   <li><b>When:</b> Thực hiện truy vấn trong chế độ đối sánh từ khóa.</li>
     *   <li><b>Then:</b> Kết quả trả về chính xác giáo trình Spring Boot và tuyệt đối không để sách AI bị nhận diện sai lệch bởi các từ dừng.</li>
     * </ul>
     */
    // Test Case: IT48
    @Test
    @DisplayName("Anti-Contamination: Loại bỏ từ dừng tiếng Việt thông dụng, không để sách AI nhiễm chéo khi hỏi Spring Boot")
    void testAntiContaminationWhenQueryingSpringBootShouldNotMatchAiBook() {
        DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
        EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
        RagProperties props = new RagProperties();
        props.setTopK(3);
        props.setSimilarityThreshold(0.2);
        ObjectMapper mapper = new ObjectMapper();

        // Tài liệu 1: Sách AI "Nhập môn trí tuệ nhân tạo" (Chứa rất nhiều từ dừng thông dụng tiếng Việt)
        Document docAi = new Document();
        docAi.setId(1L);
        docAi.setTitle("Nhap_mon_Tri-tue-nhan-tao");
        DocumentChunk chunkAi = new DocumentChunk(docAi, 0,
                "Tìm kiếm trong không gian trạng thái giúp ích cho việc giải quyết các bài toán tối ưu về trí tuệ nhân tạo.",
                null, 20);

        // Tài liệu 2: Tài liệu chuẩn "Spring Boot Reference Documentation"
        Document docSpringBoot = new Document();
        docSpringBoot.setId(15L);
        docSpringBoot.setTitle("Tài liệu hướng dẫn và tham khảo chính thức Spring Boot");
        DocumentChunk chunkSpringBoot = new DocumentChunk(docSpringBoot, 0,
                "Spring Boot giúp đơn giản hóa việc khởi tạo và phát triển ứng dụng Spring độc lập.",
                null, 15);

        when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(chunkAi, chunkSpringBoot));
        // Giả lập embedding API trả về rỗng để kích hoạt luồng Lexical Keyword Matching
        when(mockEmbedding.embedText(Mockito.anyString())).thenReturn(List.of());

        RetrievalService retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);

        // Truy vấn câu hỏi tự nhiên dài nhiều từ dừng
        var results = retrieval.retrieve("Tìm tài liệu về spring boot giúp ích gì");

        // Kiểm chứng:
        // 1. Kết quả phải trả về tài liệu Spring Boot
        assertFalse(results.isEmpty(), "Phải tìm thấy tài liệu Spring Boot");
        assertEquals(15L, results.get(0).document().getId(), "Tài liệu đứng đầu phải là Spring Boot");

        // 2. Tài liệu AI "Nhập môn trí tuệ nhân tạo" tuyệt đối không được xuất hiện trong kết quả
        boolean containsAiDoc = results.stream().anyMatch(r -> r.document().getId() == 1L);
        assertFalse(containsAiDoc, "Tài liệu Nhập môn trí tuệ nhân tạo không được phép xuất hiện khi hỏi về Spring Boot");
    }
}
