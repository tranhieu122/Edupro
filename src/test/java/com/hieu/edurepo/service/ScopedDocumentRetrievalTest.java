package com.hieu.edurepo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hieu.edurepo.config.RagProperties;
import com.hieu.edurepo.dto.RagSearchResult;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.service.impl.RetrievalServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử tính năng truy xuất tài liệu theo phạm vi định danh (Scoped Document
 * Retrieval Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 * <li>Đảm bảo tính cô lập dữ liệu tuyệt đối: Khi tra cứu theo documentId cụ
 * thể, chỉ trả về các đoạn trích của đúng tài liệu đó.</li>
 * <li>Ngăn ngừa rò rỉ ngữ cảnh: Tuyệt đối không lấy nhầm dữ liệu hoặc đoạn
 * trích từ các tài liệu khác trong kho học liệu.</li>
 * <li>Xử lý an toàn các trường hợp biên: Mã tài liệu không tồn tại, không có
 * chunk, hoặc chuỗi truy vấn rỗng/null.</li>
 * </ul>
 */
class ScopedDocumentRetrievalTest {

    private DocumentChunkRepository chunkRepository;
    private EmbeddingService embeddingService;
    private RagProperties ragProperties;
    private ObjectMapper objectMapper;
    private RetrievalServiceImpl retrievalService;

    private Document docA;
    private Document docB;

    @BeforeEach
    void setUp() {
        chunkRepository = mock(DocumentChunkRepository.class);
        embeddingService = mock(EmbeddingService.class);
        ragProperties = new RagProperties();
        objectMapper = new ObjectMapper();

        retrievalService = new RetrievalServiceImpl(chunkRepository, embeddingService, ragProperties, objectMapper);

        docA = new Document();
        docA.setId(100L);
        docA.setTitle("Giáo trình Cấu trúc dữ liệu và Giải thuật");

        docB = new Document();
        docB.setId(200L);
        docB.setTitle("Lập trình Web với Spring Boot");

        DocumentChunk chunkA1 = new DocumentChunk();
        chunkA1.setId(1L);
        chunkA1.setDocument(docA);
        chunkA1.setContent("Thuật toán QuickSort có độ phức tạp trung bình O(n log n).");
        chunkA1.setChunkIndex(0);

        DocumentChunk chunkB1 = new DocumentChunk();
        chunkB1.setId(2L);
        chunkB1.setDocument(docB);
        chunkB1.setContent("Spring Security cung cấp cơ chế xác thực và phân quyền mạnh mẽ.");
        chunkB1.setChunkIndex(0);

        when(chunkRepository.findAllPublishedChunks()).thenReturn(List.of(chunkA1, chunkB1));
    }

    /**
     * Kiểm thử chỉ trả về chunk thuộc về documentId được chỉ định, không rò rỉ tài
     * liệu khác:
     * <ul>
     * <li><b>Given:</b> Hai tài liệu riêng biệt: docA (id=100) và docB
     * (id=200).</li>
     * <li><b>When:</b> Tìm kiếm nội dung "QuickSort" trong phạm vi docA và "Spring
     * Security" trong docB.</li>
     * <li><b>Then:</b> Kết quả của docA chỉ chứa chunk có id=100L; kết quả của docB
     * chỉ chứa chunk có id=200L, bảo đảm tính cô lập.</li>
     * </ul>
     */
    // Test Case: ST05
    @Test
    @DisplayName("Chỉ trả về chunk của documentId chỉ định, tuyệt đối không rò rỉ dữ liệu của tài liệu khác")
    void retrievesOnlyChunksBelongingToRequestedDocument() {
        List<RagSearchResult> resultsA = retrievalService.retrieveForDocument(100L, "QuickSort");

        assertNotNull(resultsA);
        assertTrue(resultsA.stream().allMatch(r -> r.document().getId().equals(100L)));
        assertTrue(resultsA.stream().noneMatch(r -> r.document().getId().equals(200L)));

        List<RagSearchResult> resultsB = retrievalService.retrieveForDocument(200L, "Spring Security");

        assertNotNull(resultsB);
        assertTrue(resultsB.stream().allMatch(r -> r.document().getId().equals(200L)));
        assertTrue(resultsB.stream().noneMatch(r -> r.document().getId().equals(100L)));
    }

    /**
     * Kiểm thử trả về danh sách rỗng an toàn khi mã tài liệu không có bất kỳ chunk
     * nào trong kho:
     * <ul>
     * <li><b>Given:</b> Mã tài liệu 999L không tồn tại hoặc chưa được phân
     * mảnh.</li>
     * <li><b>When:</b> Gọi
     * {@code retrievalService.retrieveForDocument(999L, "QuickSort")}.</li>
     * <li><b>Then:</b> Trả về danh sách rỗng (empty list), không ném ngoại lệ hệ
     * thống.</li>
     * </ul>
     */
    // Test Case: ST05
    @Test
    @DisplayName("Trả về danh sách rỗng an toàn khi documentId không tồn tại trong kho chunk")
    void returnsEmptyWhenDocumentHasNoChunks() {
        List<RagSearchResult> results = retrievalService.retrieveForDocument(999L, "QuickSort");
        assertTrue(results.isEmpty());
    }

    /**
     * Kiểm thử xử lý an toàn khi chuỗi truy vấn null hoặc chỉ chứa khoảng trắng:
     * <ul>
     * <li><b>Given:</b> Tham số query là null hoặc chuỗi khoảng trắng " ".</li>
     * <li><b>When:</b> Gọi tìm kiếm tài liệu theo phạm vi với
     * {@code retrieveForDocument}.</li>
     * <li><b>Then:</b> Lập tức trả về danh sách rỗng mà không cần tốn tài nguyên
     * tìm kiếm.</li>
     * </ul>
     */
    // Test Case: UT01
    @Test
    @DisplayName("Trả về danh sách rỗng an toàn khi câu truy vấn là null hoặc chuỗi khoảng trắng")
    void returnsEmptyWhenQueryIsBlank() {
        assertTrue(retrievalService.retrieveForDocument(100L, null).isEmpty());
        assertTrue(retrievalService.retrieveForDocument(100L, "   ").isEmpty());
    }
}
