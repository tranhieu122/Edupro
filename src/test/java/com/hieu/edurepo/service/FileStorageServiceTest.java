package com.hieu.edurepo.service;

import com.hieu.edurepo.exception.FileStorageException;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.service.impl.FileStorageServiceImpl;
import com.hieu.edurepo.observability.OperationalMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử dịch vụ lưu trữ tệp tin vật lý trên ổ đĩa (File Storage Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác thực an toàn cấu hình thư mục lưu trữ (không chấp nhận đường dẫn trống hoặc sai định dạng).</li>
 *   <li>Đảm bảo đóng toàn bộ luồng đọc I/O (InputStream) và dọn sạch các tệp tạm khi gặp sự cố ghi đĩa hoặc tệp giả mạo.</li>
 *   <li>Phòng chống tấn công thoát thư mục lưu trữ (Path Traversal) khi tải tệp hoặc xóa tệp.</li>
 *   <li>Thu thập chỉ số vận hành chuẩn mực (Operational Metrics) không để lộ tên tệp riêng tư trong các thẻ tag.</li>
 *   <li>Dọn dẹp tự động các tệp tạm dở dang (.tmp) khi khởi động lại hệ thống.</li>
 * </ul>
 */
class FileStorageServiceTest {

    Path tempDirectory;

    @Test
    void missingFileCannotFallBackToAnotherStorageRoot() throws Exception {
        var service = new FileStorageServiceImpl(tempDirectory.resolve("QA_VERIFY_root").toString());
        service.initialize();
        Path other = Files.createDirectory(tempDirectory.resolve("QA_VERIFY_other"));
        Files.writeString(other.resolve("QA_VERIFY_doc.pdf"), "other");
        try (var paths = org.mockito.Mockito.mockStatic(java.nio.file.Paths.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            paths.when(() -> java.nio.file.Paths.get("uploads")).thenReturn(other);
            assertThrows(ResourceNotFoundException.class, () -> service.load("QA_VERIFY_doc.pdf"));
        }
    }

    @Test
    void deleteCannotRemoveDirectory() throws Exception {
        var service = new FileStorageServiceImpl(tempDirectory.toString());
        Path directory = Files.createDirectory(tempDirectory.resolve("QA_VERIFY_empty"));
        assertThrows(FileStorageException.class, () -> service.delete("QA_VERIFY_empty"));
        assertTrue(Files.isDirectory(directory));
    }

    @Test
    void stagingFilesCannotBeServed() throws Exception {
        var service = new FileStorageServiceImpl(tempDirectory.toString());
        String name = ".upload-QA_VERIFY_partial.tmp";
        Files.writeString(tempDirectory.resolve(name), "partial");
        assertThrows(ResourceNotFoundException.class, () -> service.load(name));
    }

    @BeforeEach
    void createWorkspaceLocalTestDirectory() throws Exception {
        tempDirectory = Path.of("target", "test-work", "file-storage-" + UUID.randomUUID())
                .toAbsolutePath();
        Files.createDirectories(tempDirectory);
    }

    /**
     * Kiểm thử từ chối đường dẫn thư mục tải lên rỗng hoặc toàn khoảng trắng:
     * <ul>
     *   <li><b>Given:</b> Tham số đường dẫn thư mục là chuỗi khoảng trắng "  ".</li>
     *   <li><b>When:</b> Khởi tạo dịch vụ {@link FileStorageServiceImpl}.</li>
     *   <li><b>Then:</b> Ném ngoại lệ {@link IllegalStateException} trước khi chuyển đổi sang thư mục làm việc.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Từ chối khởi tạo dịch vụ lưu trữ với đường dẫn thư mục trống")
    void rejectsBlankUploadDirectoryBeforeResolvingItToTheWorkingDirectory() {
        assertThrows(IllegalStateException.class, () -> new FileStorageServiceImpl("  "));
    }

    /**
     * Kiểm thử đảm bảo đóng tất cả các luồng I/O được mở và từ chối nội dung tệp giả mạo:
     * <ul>
     *   <li><b>Given:</b> Tệp tải lên theo dõi trạng thái đóng luồng và tệp giả mạo chữ ký PDF.</li>
     *   <li><b>When:</b> Thực hiện lưu trữ tệp tin với {@code store(file)}.</li>
     *   <li><b>Then:</b> Mọi luồng dữ liệu mở đều được đóng an toàn (close=true); tệp giả mạo bị ném {@link FileStorageException}.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Đóng toàn bộ InputStream và từ chối lưu trữ tệp tin có nội dung giả mạo")
    void closesEveryOpenedStreamAndRejectsFakeContent() throws Exception {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString());
        service.initialize();
        java.util.List<Boolean> closed = new java.util.ArrayList<>();
        var file = new MockMultipartFile("file", "tracked.pdf", "application/pdf", "%PDF-1.7 test".getBytes()) {
            @Override public java.io.InputStream getInputStream() throws java.io.IOException {
                int index = closed.size(); closed.add(false);
                return new java.io.FilterInputStream(super.getInputStream()) {
                    @Override public void close() throws java.io.IOException { closed.set(index, true); super.close(); }
                };
            }
        };
        service.store(file);
        assertFalse(closed.isEmpty());
        assertTrue(closed.stream().allMatch(Boolean::booleanValue));
        var fake = new MockMultipartFile("file", "fake.pdf", "application/pdf", "not a PDF".getBytes());
        assertThrows(FileStorageException.class, () -> service.store(fake));
    }

    /**
     * Kiểm thử lỗi khi ghi dữ liệu phải tự động dọn sạch tệp dở dang và đóng luồng:
     * <ul>
     *   <li><b>Given:</b> Tệp tải lên giả lập lỗi hỏng đĩa (IOException) giữa quá trình sao chép stream.</li>
     *   <li><b>When:</b> Dịch vụ thực hiện ghi dữ liệu.</li>
     *   <li><b>Then:</b> Ném {@link FileStorageException}, đảm bảo đóng luồng và thư mục không còn sót lại tệp rác.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Tự động xóa tệp dở dang và đóng luồng khi xảy ra sự cố đọc ghi đĩa")
    void failedCopyRemovesPartialFileAndClosesInput() throws Exception {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString());
        service.initialize();
        var opened = new java.util.concurrent.atomic.AtomicInteger();
        var closed = new java.util.concurrent.atomic.AtomicBoolean();
        var file = new MockMultipartFile("file", "broken.pdf", "application/pdf", "%PDF-1.7".getBytes()) {
            @Override public java.io.InputStream getInputStream() throws java.io.IOException {
                if (opened.incrementAndGet() == 1) return super.getInputStream();
                return new java.io.InputStream() {
                    @Override public int read() throws java.io.IOException { throw new java.io.IOException("simulated disk read failure"); }
                    @Override public void close() { closed.set(true); }
                };
            }
        };
        assertThrows(FileStorageException.class, () -> service.store(file));
        assertTrue(closed.get());
        try (var files = Files.list(tempDirectory)) { assertEquals(0, files.count()); }
    }

    /**
     * Kiểm thử chu trình lưu trữ, nạp tài nguyên và xóa tệp tin trong thư mục cấu hình:
     * <ul>
     *   <li><b>Given:</b> Tệp PDF hợp lệ có nội dung chuẩn.</li>
     *   <li><b>When:</b> Tuần tự gọi lưu trữ {@code store}, nạp {@code load} và xóa {@code delete}.</li>
     *   <li><b>Then:</b> Tệp được tạo trên đĩa, đọc được nội dung chính xác, sau khi xóa tệp biến mất và không thể nạp lại.</li>
     * </ul>
     */
    // Test Case: UT59
    @Test
    @DisplayName("Vòng đời tệp tin: Lưu trữ thành công, đọc nạp tài nguyên và xóa an toàn khỏi ổ đĩa")
    void storesLoadsAndDeletesFileInsideConfiguredDirectory() throws Exception {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString());
        service.initialize();
        byte[] content = "%PDF-1.7 document content".getBytes();
        MockMultipartFile file = new MockMultipartFile(
                "file", "document.pdf", "application/pdf", content);

        String storedName = service.store(file);
        Path storedPath = tempDirectory.resolve(storedName);
        Resource resource = service.load(storedName);

        assertTrue(Files.exists(storedPath));
        assertTrue(resource.isReadable());
        assertArrayEquals(content, resource.getContentAsByteArray());

        service.delete(storedName);
        assertFalse(Files.exists(storedPath));
        assertThrows(ResourceNotFoundException.class, () -> service.load(storedName));
    }

    /**
     * Kiểm thử từ chối các đường dẫn Path Traversal bên ngoài thư mục lưu trữ:
     * <ul>
     *   <li><b>Given:</b> Tên tệp tin chứa cú pháp điều hướng ra ngoài "../outside.pdf".</li>
     *   <li><b>When:</b> Cố gắng nạp hoặc xóa tệp với đường dẫn tương đối này.</li>
     *   <li><b>Then:</b> Ném {@link FileStorageException} nhằm ngăn chặn việc đọc trộm hoặc xóa nhầm tệp hệ thống.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Ngăn chặn tấn công Path Traversal bên ngoài thư mục chỉ định khi load hoặc delete")
    void rejectsPathTraversalOutsideUploadDirectory() {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString());
        service.initialize();

        assertThrows(FileStorageException.class, () -> service.load("../outside.pdf"));
        assertThrows(FileStorageException.class, () -> service.delete("../outside.pdf"));
    }

    /**
     * Kiểm thử bộ quét mã độc (Malware Scanner) từ chối tệp tải lên mà không để lại dấu vết:
     * <ul>
     *   <li><b>Given:</b> Cấu hình bộ quét trả về false (phát hiện tệp không an toàn).</li>
     *   <li><b>When:</b> Người dùng cố gắng tải tệp tin lên.</li>
     *   <li><b>Then:</b> Bị từ chối với {@link FileStorageException} và thư mục tạm thời được xóa sạch không để lại tệp rác.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Bộ quét mã độc từ chối tệp không an toàn và dọn sạch hoàn toàn dấu vết trên đĩa")
    void scannerCanRejectStagedFileWithoutLeavingArtifacts() throws Exception {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString(),
                10L * 1024 * 1024, (file, originalName) -> false);
        service.initialize();
        var file = new MockMultipartFile("file", "unsafe.pdf", "application/pdf", "%PDF-1.7 payload".getBytes());

        assertThrows(FileStorageException.class, () -> service.store(file));
        try (var files = Files.list(tempDirectory)) { assertEquals(0, files.count()); }
    }

    /**
     * Kiểm thử chỉ số đo lường tải tệp chỉ sử dụng các thẻ lý do có kiểm soát, bảo vệ quyền riêng tư:
     * <ul>
     *   <li><b>Given:</b> Tệp tải lên có tên "private-name.exe" bị từ chối do định dạng không hỗ trợ.</li>
     *   <li><b>When:</b> Dịch vụ ghi nhận chỉ số Metric vào MeterRegistry.</li>
     *   <li><b>Then:</b> Chỉ số đếm tăng với lý do chuẩn UNSUPPORTED_EXTENSION và tuyệt đối không rò rỉ tên tệp cá nhân vào tags.</li>
     * </ul>
     */
    // Test Case: UT57
    @Test
    @DisplayName("Chỉ số đo lường tải tệp chuẩn hóa thẻ tag lý do và bảo mật tên tệp riêng tư của người dùng")
    void uploadMetricsUseOnlyBoundedReasonTags() {
        var registry = new SimpleMeterRegistry();
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString(),
                10L * 1024 * 1024, (file, originalName) -> true, new OperationalMetrics(registry));
        service.initialize();
        var file = new MockMultipartFile("file", "private-name.exe", "application/octet-stream", "payload".getBytes());

        assertThrows(FileStorageException.class, () -> service.store(file));

        assertEquals(1.0, registry.get("edurepo.upload.completed")
                .tag("result", "REJECTED").tag("reason", "UNSUPPORTED_EXTENSION").counter().count());
        assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
                .noneMatch(tag -> tag.getValue().contains("private-name") || tag.getKey().contains("filename")));
    }

    /**
     * Kiểm thử khi khởi động dịch vụ chỉ dọn sạch các tệp tạm dở dang (.upload-*.tmp) và giữ nguyên tệp tài liệu:
     * <ul>
     *   <li><b>Given:</b> Thư mục chứa một tệp upload dở dang (.upload-uuid.tmp) và một tệp tài liệu đã lưu (existing.pdf).</li>
     *   <li><b>When:</b> Khởi tạo dịch vụ qua {@code service.initialize()}.</li>
     *   <li><b>Then:</b> Tệp tạm bị xóa hoàn toàn; tệp tài liệu chính thức vẫn được bảo toàn nguyên vẹn.</li>
     * </ul>
     */
    // Test Case: IT03
    @Test
    @DisplayName("Khởi tạo dịch vụ chỉ dọn sạch các tệp tạm bị gián đoạn (.tmp) và bảo toàn tệp tài liệu chính thức")
    void startupRemovesOnlyInterruptedUploadStagingFiles() throws Exception {
        Path interrupted = tempDirectory.resolve(".upload-" + UUID.randomUUID() + ".tmp");
        Path document = tempDirectory.resolve("existing.pdf");
        Files.writeString(interrupted, "partial");
        Files.writeString(document, "%PDF-1.7 existing");

        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDirectory.toString());
        service.initialize();

        assertFalse(Files.exists(interrupted));
        assertTrue(Files.exists(document));
    }
}
