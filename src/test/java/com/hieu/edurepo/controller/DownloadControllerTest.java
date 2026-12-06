package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.FileStorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử bộ điều hướng tải tài liệu an toàn (Download Controller Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Phân quyền tải tài liệu thẩm định: Giảng viên (REVIEWER) có thể tải tài liệu đang ở trạng thái SUBMITTED qua endpoint bảo vệ.</li>
 *   <li>Bảo mật tài liệu công khai: Endpoint tải công khai kiên quyết từ chối các tài liệu chưa xuất bản (SUBMITTED / DRAFT).</li>
 *   <li>Tải học liệu công khai: Cho phép tải tài liệu PUBLISHED kèm header Content-Disposition chính xác tên tệp.</li>
 *   <li>Từ chối tài liệu bản nháp (DRAFT) trên cả endpoint của ban thẩm định.</li>
 * </ul>
 */
class DownloadControllerTest {

    /**
     * Kiểm thử Giảng viên thẩm định có thể tải tài liệu SUBMITTED qua endpoint nội bộ bảo vệ:
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang chờ duyệt {@code SUBMITTED} có tệp vật lý "stored.pdf".</li>
     *   <li><b>When:</b> Gọi phương thức {@code controller.downloadForReview(10L)}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200, truyền phát đúng tài nguyên nhị phân và header Content-Disposition chứa tên tệp gốc "document.pdf".</li>
     * </ul>
     */
    // Test Case: IT12
    @Test
    @DisplayName("Giảng viên thẩm định có thể tải tài liệu đang chờ duyệt (SUBMITTED) qua endpoint bảo vệ")
    void reviewerCanDownloadSubmittedDocumentThroughProtectedEndpoint() {
        DocumentService documentService = mock(DocumentService.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DownloadController controller = new DownloadController(documentService, fileStorageService);
        Document document = document(DocumentStatus.SUBMITTED);
        Resource resource = new ByteArrayResource("content".getBytes());
        when(documentService.findById(10L)).thenReturn(document);
        when(fileStorageService.load("stored.pdf")).thenReturn(resource);

        ResponseEntity<Resource> response = controller.downloadForReview(10L);

        assertSame(resource, response.getBody());
        assertEquals(200, response.getStatusCode().value());
        String contentDisposition = Objects.requireNonNull(
                response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION));
        assertEquals("document.pdf", ContentDisposition.parse(contentDisposition).getFilename());
    }

    /**
     * Kiểm thử endpoint tải công khai từ chối tài liệu chưa được xuất bản:
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái {@code SUBMITTED} (chưa công khai).</li>
     *   <li><b>When:</b> Người dùng thông thường cố gắng tải qua endpoint công khai {@code controller.download(10L)}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link ResourceNotFoundException} bảo vệ tài liệu khỏi rò rỉ.</li>
     * </ul>
     */
    // Test Case: IT60
    @Test
    @DisplayName("Endpoint công khai từ chối tải tài liệu chưa xuất bản (SUBMITTED)")
    void publicEndpointStillRejectsUnpublishedDocument() {
        DocumentService documentService = mock(DocumentService.class);
        DownloadController controller = new DownloadController(documentService, mock(FileStorageService.class));
        when(documentService.findById(10L)).thenReturn(document(DocumentStatus.SUBMITTED));

        assertThrows(ResourceNotFoundException.class, () -> controller.download(10L));
    }

    /**
     * Kiểm thử endpoint công khai cho phép tải tài liệu đã được xuất bản (PUBLISHED):
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái công khai {@code PUBLISHED}.</li>
     *   <li><b>When:</b> Người dùng gửi yêu cầu tải tài liệu qua {@code controller.download(10L)}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 kèm tài nguyên nhị phân hoàn chỉnh.</li>
     * </ul>
     */
    // Test Case: IT60
    @Test
    @DisplayName("Endpoint công khai cho phép tải xuống tài liệu đã được xuất bản (PUBLISHED)")
    void publicEndpointDownloadsPublishedDocument() {
        DocumentService documentService = mock(DocumentService.class);
        FileStorageService fileStorageService = mock(FileStorageService.class);
        DownloadController controller = new DownloadController(documentService, fileStorageService);
        Document document = document(DocumentStatus.PUBLISHED);
        Resource resource = new ByteArrayResource("public content".getBytes());
        when(documentService.findById(10L)).thenReturn(document);
        when(fileStorageService.load("stored.pdf")).thenReturn(resource);

        ResponseEntity<Resource> response = controller.download(10L);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(MediaType.APPLICATION_PDF, response.getHeaders().getContentType());
        assertSame(resource, response.getBody());
    }

    /**
     * Kiểm thử endpoint của ban thẩm định từ chối tài liệu đang ở trạng thái bản nháp (DRAFT):
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái bản nháp {@code DRAFT}.</li>
     *   <li><b>When:</b> Cố gắng gọi endpoint tải thẩm định {@code downloadForReview(10L)}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link ResourceNotFoundException} vì tài liệu nháp chưa được nộp.</li>
     * </ul>
     */
    // Test Case: IT99
    @Test
    @DisplayName("Endpoint thẩm định từ chối tải tài liệu đang ở trạng thái bản nháp (DRAFT)")
    void reviewerEndpointRejectsDraftDocument() {
        DocumentService documentService = mock(DocumentService.class);
        DownloadController controller = new DownloadController(documentService, mock(FileStorageService.class));
        when(documentService.findById(10L)).thenReturn(document(DocumentStatus.DRAFT));

        assertThrows(ResourceNotFoundException.class, () -> controller.downloadForReview(10L));
    }

    private Document document(DocumentStatus status) {
        Document document = new Document();
        document.setStatus(status);
        document.setFileName("document.pdf");
        document.setFilePath("stored.pdf");
        return document;
    }
}
