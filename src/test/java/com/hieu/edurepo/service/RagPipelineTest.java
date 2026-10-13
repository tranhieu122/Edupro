package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.dto.RagSource;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.service.impl.RetrievalServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử các thành phần cốt lõi của đường ống RAG (RAG Pipeline Unit Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra thuật toán phân đoạn văn bản tiếng Việt (DocumentChunker) bảo toàn ranh giới câu.</li>
 *   <li>Xác thực bộ xây dựng ngữ cảnh (ContextBuilder) định dạng System Prompt và User Prompt kèm nguồn trích dẫn.</li>
 *   <li>Đánh giá độ chính xác của hàm tính toán tương đồng Cosine (Cosine Similarity) với các vector góc, vector 0 và vector đối nghịch.</li>
 *   <li>Kiểm tra đường ống tích hợp truy xuất (RetrievalService): Lọc ngưỡng Vector Search, dự phòng Lexical Search và xử lý biên an toàn.</li>
 * </ul>
 */
class RagPipelineTest {

    // =========================================================================
    // DocumentChunker Tests
    // =========================================================================

    @Nested
    @DisplayName("DocumentChunker: Kiểm thử thuật toán phân mảnh tài liệu")
    class ChunkerTests {

        private final DocumentChunker chunker = new DocumentChunker();

        /**
         * Kiểm thử phân mảnh văn bản tiếng Việt bảo toàn dấu phân cách câu:
         * <ul>
         *   <li><b>Given:</b> Văn bản tiếng Việt gồm nhiều câu hoàn chỉnh về cơ sở dữ liệu và SQL.</li>
         *   <li><b>When:</b> Chia nhỏ văn bản với kích thước chunk 80 ký tự và độ gối 20 ký tự.</li>
         *   <li><b>Then:</b> Sinh ra các chunk không rỗng, không làm đứt gãy từ ngữ, độ dài nằm trong phạm vi cho phép kèm buffer.</li>
         * </ul>
         */
        // Test Case: UT41
        @Test
        @DisplayName("Phân mảnh văn bản tiếng Việt bảo toàn ranh giới câu và cấu trúc ngữ nghĩa")
        void testChunkVietnameseText() {
            String text = "Cơ sở dữ liệu là tập hợp dữ liệu có tổ chức. " +
                    "Hệ quản trị cơ sở dữ liệu (DBMS) giúp quản lý dữ liệu hiệu quả. " +
                    "SQL là ngôn ngữ truy vấn chuẩn.";

            List<String> chunks = chunker.chunkText(text, 80, 20);
            assertFalse(chunks.isEmpty(), "Phải sinh ra ít nhất một đoạn chunk");
            for (String chunk : chunks) {
                assertFalse(chunk.isBlank(), "Không đoạn chunk nào được phép rỗng");
                assertTrue(chunk.length() <= 100,
                        "Độ dài chunk phải xấp xỉ trong phạm vi kích thước chunk kèm độ đệm hợp lý");
            }
        }

        /**
         * Kiểm thử văn bản ngắn hơn kích thước chunk:
         * <ul>
         *   <li><b>Given:</b> Chuỗi văn bản ngắn "Spring Boot là framework".</li>
         *   <li><b>When:</b> Gọi hàm phân mảnh với kích thước chunk lớn (600 ký tự).</li>
         *   <li><b>Then:</b> Trả về đúng 1 chunk duy nhất với nội dung nguyên vẹn.</li>
         * </ul>
         */
        // Test Case: UT170
        @Test
        @DisplayName("Văn bản ngắn hơn kích thước cấu hình trả về duy nhất 1 chunk nguyên vẹn")
        void testShortTextSingleChunk() {
            String text = "Spring Boot là framework";
            List<String> chunks = chunker.chunkText(text, 600, 100);
            assertEquals(1, chunks.size());
            assertEquals("Spring Boot là framework", chunks.get(0));
        }

        /**
         * Kiểm thử xử lý chuỗi rỗng và chuỗi null:
         * <ul>
         *   <li><b>Given:</b> Đầu vào là chuỗi null hoặc chỉ chứa khoảng trắng "   ".</li>
         *   <li><b>When:</b> Gọi phương thức {@code chunkText}.</li>
         *   <li><b>Then:</b> Trả về danh sách rỗng an toàn, không ném lỗi.</li>
         * </ul>
         */
        // Test Case: UT170
        @Test
        @DisplayName("Đầu vào null hoặc khoảng trắng trả về danh sách rỗng an toàn")
        void testNullBlankText() {
            assertEquals(List.of(), chunker.chunkText(null, 600, 100));
            assertEquals(List.of(), chunker.chunkText("   ", 600, 100));
        }
    }

    // =========================================================================
    // ContextBuilder Tests
    // =========================================================================

    @Nested
    @DisplayName("ContextBuilder: Kiểm thử bộ định dạng ngữ cảnh và nguồn dẫn")
    class ContextBuilderTests {

        /**
         * Kiểm thử định dạng Prompt ngữ cảnh từ danh sách kết quả tìm kiếm:
         * <ul>
         *   <li><b>Given:</b> Câu hỏi "CSDL là gì?" và danh sách kết quả tìm kiếm gồm chunk của tài liệu "Giáo trình Cơ sở dữ liệu".</li>
         *   <li><b>When:</b> Gọi {@code builder.buildContext("CSDL là gì?", results)}.</li>
         *   <li><b>Then:</b> Prompt hệ thống và prompt người dùng chứa câu hỏi, nội dung chunk và đối tượng nguồn RagSource có ID tương ứng.</li>
         * </ul>
         */
        // Test Case: UT42
        @Test
        @DisplayName("Xây dựng ngữ cảnh Prompt hoàn chỉnh kèm thông tin nguồn trích dẫn từ kết quả tìm kiếm")
        void testBuildContextWithResults() {
            RagProperties props = new RagProperties();
            props.setMaxContextTokens(3000);
            ContextBuilder builder = new ContextBuilder(props);

            Document doc = new Document();
            doc.setId(42L);
            doc.setTitle("Giáo trình Cơ sở dữ liệu");

            DocumentChunk chunk = new DocumentChunk(doc, 0,
                    "Cơ sở dữ liệu quan hệ sử dụng bảng để lưu trữ dữ liệu.", null, 20);

            List<RagSearchResult> results = List.of(new RagSearchResult(doc, chunk, 0.87));
            ContextBuilder.BuiltContext ctx = builder.buildContext("CSDL là gì?", results);

            assertNotNull(ctx);
            assertFalse(ctx.systemPrompt().isBlank());
            assertTrue(ctx.userPrompt().contains("CSDL là gì?"), "Prompt người dùng phải chứa câu hỏi");
            assertTrue(ctx.userPrompt().contains("Cơ sở dữ liệu quan hệ"), "Prompt người dùng phải chứa nội dung chunk");
            assertFalse(ctx.sources().isEmpty(), "Danh sách nguồn trích dẫn không được rỗng");

            RagSource source = ctx.sources().get(0);
            assertEquals(1, source.sourceId());
            assertEquals(42L, source.documentId());
            assertEquals("Giáo trình Cơ sở dữ liệu", source.title());
            assertTrue(source.snippet().contains("Cơ sở dữ liệu quan hệ"));
        }

        /**
         * Kiểm thử xây dựng ngữ cảnh khi không tìm thấy tài liệu phù hợp:
         * <ul>
         *   <li><b>Given:</b> Danh sách kết quả tìm kiếm rỗng {@code List.of()}.</li>
         *   <li><b>When:</b> Gọi {@code builder.buildContext("test question", List.of())}.</li>
         *   <li><b>Then:</b> Prompt chứa thông báo "Không tìm thấy" và danh sách nguồn trích dẫn rỗng.</li>
         * </ul>
         */
        // Test Case: UT185
        @Test
        @DisplayName("Xây dựng ngữ cảnh thông báo không tìm thấy khi danh sách kết quả tìm kiếm rỗng")
        void testBuildContextEmpty() {
            RagProperties props = new RagProperties();
            ContextBuilder builder = new ContextBuilder(props);
            ContextBuilder.BuiltContext ctx = builder.buildContext("test question", List.of());

            assertNotNull(ctx);
            assertTrue(ctx.userPrompt().contains("Không tìm thấy"));
            assertTrue(ctx.sources().isEmpty());
        }
    }

    // =========================================================================
    // RetrievalService Cosine Similarity Tests
    // =========================================================================

    @Nested
    @DisplayName("RetrievalService - Cosine Similarity: Đánh giá toán học độ đo góc tương đồng")
    class CosineTests {

        /**
         * Kiểm thử hai vector trùng khớp trả về điểm tương đồng 1.0:
         * <ul>
         *   <li><b>Given:</b> Hai vector đồng nhất [1.0, 0.0, 0.0].</li>
         *   <li><b>When:</b> Tính toán độ đo Cosine.</li>
         *   <li><b>Then:</b> Trả về giá trị 1.0 với sai số delta 0.0001.</li>
         * </ul>
         */
        // Test Case: UT176
        @Test
        @DisplayName("Hai vector đồng nhất có độ tương đồng Cosine tuyệt đối 1.0")
        void testIdenticalVectors() {
            assertEquals(1.0, RetrievalServiceImpl.cosineSimilarity(
                    List.of(1.0, 0.0, 0.0), List.of(1.0, 0.0, 0.0)), 0.0001);
        }

        /**
         * Kiểm thử hai vector vuông góc trả về điểm tương đồng 0.0:
         * <ul>
         *   <li><b>Given:</b> Hai vector trực giao [1.0, 0.0] và [0.0, 1.0].</li>
         *   <li><b>When:</b> Tính độ đo Cosine.</li>
         *   <li><b>Then:</b> Trả về giá trị 0.0 biểu thị không có sự tương quan ngữ nghĩa.</li>
         * </ul>
         */
        // Test Case: UT177
        @Test
        @DisplayName("Hai vector trực giao có độ tương đồng Cosine bằng 0.0")
        void testOrthogonalVectors() {
            assertEquals(0.0, RetrievalServiceImpl.cosineSimilarity(
                    List.of(1.0, 0.0), List.of(0.0, 1.0)), 0.0001);
        }

        /**
         * Kiểm thử hai vector ngược hướng trả về điểm tương đồng -1.0:
         * <ul>
         *   <li><b>Given:</b> Hai vector đối nghịch nhau [1.0, 0.0] và [-1.0, 0.0].</li>
         *   <li><b>When:</b> Tính toán độ đo Cosine.</li>
         *   <li><b>Then:</b> Trả về -1.0.</li>
         * </ul>
         */
        // Test Case: UT176
        @Test
        @DisplayName("Hai vector ngược hướng tuyệt đối có độ tương đồng Cosine bằng -1.0")
        void testOppositeVectors() {
            assertEquals(-1.0, RetrievalServiceImpl.cosineSimilarity(
                    List.of(1.0, 0.0), List.of(-1.0, 0.0)), 0.0001);
        }

        /**
         * Kiểm thử vector null hoặc rỗng trả về giá trị an toàn 0.0:
         * <ul>
         *   <li><b>Given:</b> Một trong hai vector là null hoặc danh sách rỗng.</li>
         *   <li><b>When:</b> Tính độ đo Cosine.</li>
         *   <li><b>Then:</b> Trả về 0.0, không xảy ra lỗi NullPointerException hay chia cho 0.</li>
         * </ul>
         */
        // Test Case: UT177
        @Test
        @DisplayName("Vector null hoặc rỗng được xử lý an toàn trả về 0.0")
        void testNullVectors() {
            assertEquals(0.0, RetrievalServiceImpl.cosineSimilarity((List<Double>) null, List.of(1.0)));
            assertEquals(0.0, RetrievalServiceImpl.cosineSimilarity(List.of(), List.of(1.0)));
        }

        /**
         * Kiểm thử phương thức nạp chồng (overload) nhận mảng kiểu nguyên thủy double[]:
         * <ul>
         *   <li><b>Given:</b> Mảng nguyên thủy {@code double[]{1.0, 0.0}}.</li>
         *   <li><b>When:</b> Gọi hàm tính Cosine với mảng đối số kép.</li>
         *   <li><b>Then:</b> Kết quả tính toán chuẩn xác tương đương danh sách List&lt;Double&gt;.</li>
         * </ul>
         */
        // Test Case: UT28
        @Test
        @DisplayName("Hàm nạp chồng hỗ trợ mảng nguyên thủy double[] tính toán chính xác")
        void testDoubleArrayOverload() {
            assertEquals(1.0, RetrievalServiceImpl.cosineSimilarity(
                    new double[]{1.0, 0.0}, new double[]{1.0, 0.0}), 0.0001);
            assertEquals(0.0, RetrievalServiceImpl.cosineSimilarity(
                    new double[]{1.0, 0.0}, new double[]{0.0, 1.0}), 0.0001);
        }
    }

    // =========================================================================
    // RetrievalService Integration (with mocks)
    // =========================================================================

    @Nested
    @DisplayName("RetrievalService - Retrieve: Kiểm thử logic truy xuất và cơ chế dự phòng")
    class RetrieveTests {

        /**
         * Kiểm thử truy xuất vector lọc kết quả vượt qua ngưỡng tương đồng tối thiểu:
         * <ul>
         *   <li><b>Given:</b> Cấu hình ngưỡng 0.5; chunk thứ nhất có điểm 1.0, chunk thứ hai có điểm 0.0.</li>
         *   <li><b>When:</b> Tìm kiếm với từ khóa "Spring Boot".</li>
         *   <li><b>Then:</b> Chỉ trả về 1 kết quả duy nhất của chunk thứ nhất có điểm tương đồng 1.0.</li>
         * </ul>
         */
        // Test Case: UT75
        @Test
        @DisplayName("Vector Search chỉ trả về các đoạn trích có điểm tương đồng vượt ngưỡng quy định")
        void testVectorSearchFiltering() throws Exception {
            DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
            EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
            RagProperties props = new RagProperties();
            props.setTopK(3);
            props.setSimilarityThreshold(0.5);
            ObjectMapper mapper = new ObjectMapper();

            Document doc = new Document();
            doc.setId(1L);
            doc.setTitle("Spring Boot Guide");

            DocumentChunk highSim = new DocumentChunk(doc, 0, "Spring Boot content",
                    mapper.writeValueAsString(List.of(1.0, 0.0)), 10);
            DocumentChunk lowSim = new DocumentChunk(doc, 1, "Other content",
                    mapper.writeValueAsString(List.of(0.0, 1.0)), 10);

            when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(highSim, lowSim));
            when(mockEmbedding.embedText("Spring Boot")).thenReturn(List.of(1.0, 0.0));

            RetrievalServiceImpl retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
            var results = retrieval.retrieve("Spring Boot");

            assertEquals(1, results.size());
            assertEquals(1L, results.get(0).document().getId());
            assertEquals(1.0, results.get(0).similarity(), 0.001);
        }

        /**
         * Kiểm thử kích hoạt cơ chế đối sánh từ khóa khi mô hình Embedding không khả dụng:
         * <ul>
         *   <li><b>Given:</b> Mô hình Embedding trả về danh sách rỗng (hết quota hoặc lỗi mạng).</li>
         *   <li><b>When:</b> Thực hiện tìm kiếm với từ khóa "dữ liệu".</li>
         *   <li><b>Then:</b> Tự động kích hoạt Lexical Matching và tìm thấy tài liệu phù hợp dựa trên nội dung text.</li>
         * </ul>
         */
        // Test Case: UT179
        @Test
        @DisplayName("Tự động chuyển sang đối sánh từ khóa (Keyword Fallback) khi Embedding API không trả về vector")
        void testKeywordFallback() {
            DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
            EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
            RagProperties props = new RagProperties();
            props.setTopK(5);
            props.setSimilarityThreshold(0.1);
            ObjectMapper mapper = new ObjectMapper();

            Document doc = new Document();
            doc.setId(2L);
            doc.setTitle("Giáo trình CSDL");
            doc.setKeywords("cơ sở dữ liệu, SQL");

            DocumentChunk chunk = new DocumentChunk(doc, 0,
                    "Cơ sở dữ liệu là hệ thống lưu trữ dữ liệu", null, 15);

            when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(chunk));
            when(mockEmbedding.embedText(anyString())).thenReturn(List.of()); // No embedding

            RetrievalServiceImpl retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
            var results = retrieval.retrieve("dữ liệu");

            assertFalse(results.isEmpty(), "Cơ chế dự phòng từ khóa phải tìm thấy đoạn trích phù hợp");
            assertEquals(2L, results.get(0).document().getId());
        }

        /**
         * Kiểm thử truy vấn chuỗi trắng trả về danh sách rỗng an toàn:
         * <ul>
         *   <li><b>Given:</b> Đầu vào là chuỗi rỗng "", null hoặc chuỗi chứa khoảng trắng "   ".</li>
         *   <li><b>When:</b> Thực hiện truy xuất với {@code retrieve}.</li>
         *   <li><b>Then:</b> Trả về danh sách rỗng lập tức, tiết kiệm tài nguyên tính toán.</li>
         * </ul>
         */
        // Test Case: UT94
        @Test
        @DisplayName("Truy vấn rỗng hoặc chứa khoảng trắng trả về danh sách kết quả rỗng an toàn")
        void testBlankQuery() {
            DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
            EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
            RagProperties props = new RagProperties();
            ObjectMapper mapper = new ObjectMapper();

            RetrievalServiceImpl retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
            assertTrue(retrieval.retrieve("").isEmpty());
            assertTrue(retrieval.retrieve(null).isEmpty());
            assertTrue(retrieval.retrieve("   ").isEmpty());
        }

        /**
         * Kiểm thử bỏ qua các chunk mồ côi (không gắn với tài liệu cha):
         * <ul>
         *   <li><b>Given:</b> Một chunk tồn tại trong database nhưng trường document bị null.</li>
         *   <li><b>When:</b> Thực hiện truy vấn tìm kiếm.</li>
         *   <li><b>Then:</b> Hệ thống bỏ qua chunk mồ côi này, không gây ra NullPointerException.</li>
         * </ul>
         */
        // Test Case: UT190
        @Test
        @DisplayName("Bỏ qua các đoạn chunk mồ côi không gắn với thực thể tài liệu cha")
        void testNullDocumentChunksSkipped() {
            DocumentChunkRepository mockRepo = Mockito.mock(DocumentChunkRepository.class);
            EmbeddingService mockEmbedding = Mockito.mock(EmbeddingService.class);
            RagProperties props = new RagProperties();
            props.setSimilarityThreshold(0.1);
            ObjectMapper mapper = new ObjectMapper();

            DocumentChunk orphan = new DocumentChunk(null, 0, "orphan content", null, 5);
            when(mockRepo.findAllPublishedChunks()).thenReturn(List.of(orphan));
            when(mockEmbedding.embedText(anyString())).thenReturn(List.of());

            RetrievalServiceImpl retrieval = new RetrievalServiceImpl(mockRepo, mockEmbedding, props, mapper);
            assertTrue(retrieval.retrieve("orphan").isEmpty(),
                    "Các đoạn chunk có document mang giá trị null phải bị bỏ qua an toàn");
        }
    }
}
