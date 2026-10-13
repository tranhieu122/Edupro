package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CitationDetailDto;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentChunk;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentAssistantRepository;
import com.hieu.edurepo.repository.DocumentChunkRepository;
import com.hieu.edurepo.service.impl.DocumentAssistantServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Kiểm thử cơ chế ánh xạ và phân giải nguồn trích dẫn học liệu (Citation Resolution Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đảm bảo hệ thống phân giải chính xác số trang (pageNumber) của đoạn trích từ nhiều nguồn ưu tiên khác nhau:
 *       1. Trường {@code pageNumber} trực tiếp.
 *       2. Trường {@code startPage} khi pageNumber bị null.
 *       3. Phân tích cú pháp tiêu đề trang trong nội dung văn bản (In-text header fallback {@code "--- Page N ---"}).
 *   </li>
 *   <li>Kiểm tra endpoint lấy chi tiết trích dẫn {@code getCitationDetail} trả về đầy đủ DTO phục vụ tính năng Hover Preview.</li>
 *   <li>Đảm bảo các tài liệu chưa xuất bản (Unpublished) hoặc chunk không tồn tại sẽ trả về {@link Optional#empty()} an toàn.</li>
 * </ul>
 */
class CitationResolutionTest {

    /**
     * Kiểm thử phân giải số trang trực tiếp từ trường pageNumber:
     * <ul>
     *   <li><b>Given:</b> Chunk có thuộc tính {@code pageNumber = 42}.</li>
     *   <li><b>When:</b> Gọi phương thức tĩnh {@code resolveChunkPageNumber}.</li>
     *   <li><b>Then:</b> Trả về chính xác số trang 42.</li>
     * </ul>
     */
    // Test Case: UT169
    @Test
    @DisplayName("Ưu tiên phân giải số trang trực tiếp từ trường pageNumber của chunk")
    void testResolveChunkPageNumberDirect() {
        Document doc = new Document();
        doc.setId(15L);
        DocumentChunk chunk = new DocumentChunk(doc, 1, "Some content", null, 42);
        chunk.setPageNumber(42);

        Integer page = DocumentAssistantServiceImpl.resolveChunkPageNumber(chunk);
        assertEquals(42, page, "Phải lấy đúng số trang từ trường pageNumber");
    }

    /**
     * Kiểm thử phân giải số trang từ startPage khi pageNumber bị null:
     * <ul>
     *   <li><b>Given:</b> Chunk có {@code pageNumber = null} nhưng có {@code startPage = 42}.</li>
     *   <li><b>When:</b> Gọi phân giải số trang.</li>
     *   <li><b>Then:</b> Hệ thống sử dụng giá trị {@code startPage} thay thế thành công.</li>
     * </ul>
     */
    // Test Case: UT169
    @Test
    @DisplayName("Phân giải số trang dự phòng từ trường startPage khi pageNumber là null")
    void testResolveChunkPageNumberStartPage() {
        Document doc = new Document();
        doc.setId(15L);
        DocumentChunk chunk = new DocumentChunk(doc, 1, "Some content", null, 42);
        chunk.setPageNumber(null);
        chunk.setStartPage(42);

        Integer page = DocumentAssistantServiceImpl.resolveChunkPageNumber(chunk);
        assertEquals(42, page, "Phải lấy số trang từ startPage khi pageNumber vắng mặt");
    }

    /**
     * Kiểm thử phân giải số trang từ tiêu đề phân trang in-text khi cả 2 trường đều null:
     * <ul>
     *   <li><b>Given:</b> Cả {@code pageNumber} và {@code startPage} đều null, nội dung văn bản chứa chuỗi định dạng "--- Page 517 ---".</li>
     *   <li><b>When:</b> Gọi phân giải số trang.</li>
     *   <li><b>Then:</b> Hệ thống regex bóc tách thành công số trang 517 từ nội dung văn bản.</li>
     * </ul>
     */
    // Test Case: UT170
    @Test
    @DisplayName("Phân giải số trang bằng Regex từ nội dung văn bản khi cả pageNumber và startPage đều null")
    void testResolveChunkPageNumberFromText() {
        Document doc = new Document();
        doc.setId(7L);
        String textWithPage = "--- Page 517 ---\nChapter 15. GraalVM Native Image Support\nSpring Boot includes support for GraalVM.";
        DocumentChunk chunk = new DocumentChunk(doc, 50, textWithPage, null, 100);
        chunk.setPageNumber(null);
        chunk.setStartPage(null);

        Integer page = DocumentAssistantServiceImpl.resolveChunkPageNumber(chunk);
        assertEquals(517, page, "Phải bóc tách được số trang 517 từ chuỗi '--- Page 517 ---'");
    }

    /**
     * Kiểm thử lấy thông tin chi tiết trích dẫn thành công trả về CitationDetailDto:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đã xuất bản (PUBLISHED) và chunk tồn tại với đầy đủ metadata (chương mục, số trang).</li>
     *   <li><b>When:</b> Gọi {@code getCitationDetail(chunkId=428, citationIndex=4, documentId=15)}.</li>
     *   <li><b>Then:</b> Trả về {@link CitationDetailDto} đầy đủ thông tin: tiêu đề tài liệu, tên chương, đoạn trích, URL dẫn thẳng tới số trang.</li>
     * </ul>
     */
    // Test Case: UT193
    @Test
    @DisplayName("Lấy chi tiết nguồn trích dẫn thành công: trả về đầy đủ DTO, số trang và URL liên kết")
    void testGetCitationDetailSuccess() {
        DocumentAssistantRepository repo = mock(DocumentAssistantRepository.class);
        DocumentChunkRepository chunkRepo = mock(DocumentChunkRepository.class);

        Document doc = new Document();
        doc.setId(15L);
        doc.setTitle("Spring Boot Reference Documentation");
        doc.setStatus(DocumentStatus.PUBLISHED);

        DocumentChunk chunk = new DocumentChunk(doc, 428, "Spring Boot supports GraalVM Native Images via AOT compilation.", null, 20);
        chunk.setId(428L);
        chunk.setPageNumber(42);
        chunk.setSectionTitle("GraalVM Native Images");

        when(chunkRepo.findById(428L)).thenReturn(Optional.of(chunk));

        DocumentAssistantServiceImpl service = new DocumentAssistantServiceImpl(
                repo, chunkRepo, null, null, null, null, null, null);

        Optional<CitationDetailDto> result = service.getCitationDetail(428L, 4, 15L);

        assertTrue(result.isPresent(), "Kết quả trích dẫn phải tồn tại");
        CitationDetailDto dto = result.get();
        assertEquals(4, dto.citationIndex());
        assertEquals(15L, dto.documentId());
        assertEquals(428L, dto.chunkId());
        assertEquals(42, dto.pageNumber());
        assertEquals("Spring Boot supports GraalVM Native Images via AOT compilation.", dto.content());
        assertEquals("Spring Boot Reference Documentation", dto.title());
        assertEquals("GraalVM Native Images", dto.sectionTitle());
        assertTrue(dto.detailUrl().contains("page=42"), "URL phải chứa tham số số trang page=42");
        assertTrue(dto.detailUrl().contains("chunkId=428"), "URL phải chứa tham số chunkId=428");
    }

    /**
     * Kiểm thử trường hợp chunk không tồn tại trong cơ sở dữ liệu:
     * <ul>
     *   <li><b>Given:</b> Mã định danh chunk không tồn tại (ID = 999).</li>
     *   <li><b>When:</b> Gọi lấy chi tiết nguồn trích dẫn.</li>
     *   <li><b>Then:</b> Trả về {@link Optional#empty()} an toàn, không ném ngoại lệ NullPointerException.</li>
     * </ul>
     */
    // Test Case: UT166
    @Test
    @DisplayName("Chunk không tồn tại: Trả về Optional.empty() an toàn")
    void testGetCitationDetailNotFound() {
        DocumentAssistantRepository repo = mock(DocumentAssistantRepository.class);
        DocumentChunkRepository chunkRepo = mock(DocumentChunkRepository.class);

        when(chunkRepo.findById(999L)).thenReturn(Optional.empty());

        DocumentAssistantServiceImpl service = new DocumentAssistantServiceImpl(
                repo, chunkRepo, null, null, null, null, null, null);

        Optional<CitationDetailDto> result = service.getCitationDetail(999L, 4, 15L);
        assertTrue(result.isEmpty(), "Phải trả về rỗng khi không tìm thấy chunk");
    }
}
