package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.FileStorageException;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRange;
import org.springframework.http.MediaType;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Controller;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
/**
 * Bộ điều khiển tải về và xem trước tài liệu học liệu (Download & View Controller).
 * <p>
 * Đảm nhiệm các chức năng phân phối tệp tin vật lý:
 * <ul>
 *   <li>Tải tài liệu công khai (/download/{id}) kèm tăng lượt tải và ghi nhận lịch sử học tập.</li>
 *   <li>Xem trực tuyến tài liệu PDF (/view/{id}) trong iframe.</li>
 *   <li>Tải tệp tin trong hàng đợi kiểm duyệt dành cho Giám khảo / Quản trị viên (/reviews/**).</li>
 *   <li>Tải các phiên bản sửa đổi lịch sử của tác giả (bảo vệ chống IDOR).</li>
 * </ul>
 * </p>
 */
@Controller
public class DownloadController {

    private final DocumentService documentService;
    private final FileStorageService fileStorageService;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;
    private final com.hieu.edurepo.service.UserActivityService userActivityService;
    private final com.hieu.edurepo.service.DocumentInteractionService interactionService;
    private final org.springframework.beans.factory.ObjectProvider<jakarta.servlet.http.HttpServletRequest> requestProvider;

    /**
     * Khởi tạo DownloadController với các dịch vụ cơ bản (phục vụ unit test).
     *
     * @param documentService Dịch vụ tài liệu
     * @param fileStorageService Dịch vụ lưu trữ tệp tin
     */
    public DownloadController(DocumentService documentService, FileStorageService fileStorageService) {
        this(documentService, fileStorageService, null, null, null, null);
    }

    public DownloadController(DocumentService documentService, FileStorageService fileStorageService,
                              com.hieu.edurepo.service.AuditLogService auditLogs,
                              com.hieu.edurepo.service.UserActivityService userActivityService) {
        this(documentService, fileStorageService, auditLogs, userActivityService, null, null);
    }

    /**
     * Khởi tạo DownloadController đầy đủ các thành phần phụ thuộc.
     */
    @org.springframework.beans.factory.annotation.Autowired
    public DownloadController(DocumentService documentService, FileStorageService fileStorageService,
                              com.hieu.edurepo.service.AuditLogService auditLogs,
                              com.hieu.edurepo.service.UserActivityService userActivityService,
                              com.hieu.edurepo.service.DocumentInteractionService interactionService,
                              org.springframework.beans.factory.ObjectProvider<jakarta.servlet.http.HttpServletRequest> requestProvider) {
        this.documentService = documentService;
        this.fileStorageService = fileStorageService;
        this.auditLogs = auditLogs;
        this.userActivityService = userActivityService;
        this.interactionService = interactionService;
        this.requestProvider = requestProvider;
    }

    /**
     * Tải về tệp tin tài liệu công khai (HTTP attachment), hỗ trợ HTTP Range Requests (206 Partial Content).
     *
     * @param id ID của tài liệu cần tải
     * @param principal Thông tin tài khoản người dùng đăng nhập (nếu có)
     * @param headers HTTP request headers (Range, If-Range, If-None-Match)
     * @return {@link ResponseEntity} chứa luồng dữ liệu file Resource hoặc ResourceRegion đính kèm
     */
    @GetMapping("/download/{id}")
    public ResponseEntity<?> download(@PathVariable Long id,
                                      @AuthenticationPrincipal CustomUserPrincipal principal,
                                      @RequestHeader(required = false) HttpHeaders headers) {
        Document document = documentService.findById(id);
        // Endpoint công khai chỉ cho tải tài liệu đã xuất bản.
        // Tài liệu nháp/chờ duyệt trả 404 để không làm lộ sự tồn tại ra ngoài.
        if (document.getStatus() != DocumentStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Tài liệu chưa được công bố");
        }
        // Tạo response trước rồi mới tăng downloadCount để file thiếu/không đọc được không bị tính là tải thành công.
        ResponseEntity<?> response = createRangeAwareResponse(document, true, headers, null);
        if (response.getStatusCode().is2xxSuccessful()) {
            Long userId = principal == null ? null : principal.getId();
            boolean recorded;
            if (interactionService != null) {
                recorded = interactionService.recordDownloadIfEligible(
                        id, userId, requestProvider != null ? requestProvider.getIfAvailable() : null);
            } else {
                documentService.recordDownload(id);
                recorded = true;
            }
            if (recorded && userActivityService != null) {
                userActivityService.recordDownload(userId, id);
            }
            if (recorded) {
                auditDownload(document, "Tải tài liệu công khai");
            }
        }
        return response;
    }

    @SuppressWarnings("unchecked")
    ResponseEntity<Resource> download(Long id) {
        return (ResponseEntity<Resource>) download(id, null, null);
    }

    /**
     * Xem trực tuyến nội dung tài liệu (HTTP inline) hỗ trợ HTTP Range Requests (206 Partial Content),
     * ETag/Last-Modified và không đệm toàn bộ PDF vào RAM.
     *
     * @param id ID tài liệu
     * @param headers HTTP request headers (Range, If-Range, If-None-Match)
     * @return Luồng tài liệu PDF hiển thị trực tiếp trong trình duyệt
     */
    @GetMapping("/view/{id}")
    public ResponseEntity<?> view(@PathVariable Long id,
                                  @RequestHeader(required = false) HttpHeaders headers) {
        Document document = documentService.findById(id);
        if (document.getStatus() != DocumentStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Tài liệu chưa được công bố");
        }
        // Override Spring Security's default "no-store" Cache-Control so Edge/Chrome PDF
        // viewer can render the file inside an <iframe> and issue partial byte range fetches.
        return createRangeAwareResponse(document, false, headers, CacheControl.noCache().mustRevalidate());
    }

    ResponseEntity<?> view(Long id) {
        return view(id, null);
    }

    /**
     * Tải tệp tài liệu phục vụ quy trình kiểm duyệt (dành riêng cho Giám khảo / Reviewer).
     *
     * @param id ID tài liệu đang chờ duyệt
     * @return Luồng tệp tin đính kèm
     */
    @GetMapping("/reviews/{id}/download")
    public ResponseEntity<Resource> downloadForReview(@PathVariable Long id) {
        Document document = documentService.findById(id);
        // Reviewer chỉ tải bản đang chờ duyệt hoặc đã duyệt nhưng chưa công bố.
        if (document.getStatus() != DocumentStatus.SUBMITTED
                && document.getStatus() != DocumentStatus.RESUBMITTED
                && document.getStatus() != DocumentStatus.UNDER_REVIEW
                && document.getStatus() != DocumentStatus.APPROVED) {
            throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
        }
        ResponseEntity<Resource> response = createDownloadResponse(document);
        auditDownload(document, "Tải tài liệu để kiểm duyệt");
        return response;
    }

    /**
     * Tải phiên bản cụ thể của tài liệu trong quá trình kiểm duyệt.
     *
     * @param id ID tài liệu
     * @param versionId ID phiên bản
     * @return Luồng tệp tin phiên bản đính kèm
     */
    @GetMapping("/reviews/{id}/versions/{versionId}/download")
    public ResponseEntity<Resource> downloadVersionForReview(@PathVariable Long id, @PathVariable Long versionId) {
        Document document = documentService.findById(id);
        if (document.getStatus() != DocumentStatus.SUBMITTED
                && document.getStatus() != DocumentStatus.RESUBMITTED
                && document.getStatus() != DocumentStatus.UNDER_REVIEW
                && document.getStatus() != DocumentStatus.APPROVED) {
            throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
        }
        ResponseEntity<Resource> response = createVersionDownloadResponse(documentService.findVersion(id, versionId));
        auditDownload(document, "Tải phiên bản tài liệu để kiểm duyệt");
        return response;
    }

    /**
     * Tải phiên bản tài liệu cá nhân của chính tác giả hoặc của Admin (bảo vệ chống IDOR).
     *
     * @param id ID tài liệu
     * @param versionId ID phiên bản
     * @param principal Thông tin tài khoản người dùng đang đăng nhập
     * @return Luồng tệp tin phiên bản đính kèm
     */
    @GetMapping("/documents/{id}/versions/{versionId}/download")
    public ResponseEntity<Resource> downloadOwnVersion(@PathVariable Long id, @PathVariable Long versionId,
                                                        @AuthenticationPrincipal CustomUserPrincipal principal) {
        Document document = documentService.findById(id);
        // Chủ tài liệu được tải phiên bản của mình; admin được tải để hỗ trợ quản trị/kiểm tra.
        boolean admin = principal != null && principal.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
        if (!admin && (principal == null || document.getCreatedBy() == null
                || !document.getCreatedBy().getId().equals(principal.getId()))) {
            throw new AccessDeniedException("Bạn không có quyền tải phiên bản này");
        }
        ResponseEntity<Resource> response = createVersionDownloadResponse(documentService.findVersion(id, versionId));
        auditDownload(document, "Tải phiên bản tài liệu cá nhân");
        return response;
    }

    /**
     * Phản hồi kiểm tra tiền điều kiện tải tài liệu (read-only, không tăng lượt tải hay ghi audit).
     */
    public record DownloadCheckResponse(boolean ok, String title, String fileName, String message) {}

    /**
     * Kiểm tra quyền và sự tồn tại tệp trước khi tải tài liệu công khai (không tăng lượt tải).
     */
    @GetMapping(value = "/download/{id}/check", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<DownloadCheckResponse> checkDownload(@PathVariable Long id) {
        return runDownloadCheck(() -> {
            Document document = documentService.findById(id);
            if (document.getStatus() != DocumentStatus.PUBLISHED) {
                throw new ResourceNotFoundException("Tài liệu chưa được công bố");
            }
            verifyReadableFile(document.getFilePath(), document.getFileName());
            return new DownloadCheckResponse(true, document.getTitle(), document.getFileName(), null);
        });
    }

    /**
     * Kiểm tra quyền và sự tồn tại tệp trước khi tải tài liệu trong hàng chờ kiểm duyệt.
     */
    @GetMapping(value = "/reviews/{id}/download/check", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<DownloadCheckResponse> checkDownloadForReview(@PathVariable Long id) {
        return runDownloadCheck(() -> {
            Document document = documentService.findById(id);
            if (document.getStatus() != DocumentStatus.SUBMITTED
                    && document.getStatus() != DocumentStatus.RESUBMITTED
                    && document.getStatus() != DocumentStatus.UNDER_REVIEW
                    && document.getStatus() != DocumentStatus.APPROVED) {
                throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
            }
            verifyReadableFile(document.getFilePath(), document.getFileName());
            return new DownloadCheckResponse(true, document.getTitle(), document.getFileName(), null);
        });
    }

    /**
     * Kiểm tra quyền và sự tồn tại tệp trước khi tải phiên bản tài liệu kiểm duyệt.
     */
    @GetMapping(value = "/reviews/{id}/versions/{versionId}/download/check", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<DownloadCheckResponse> checkDownloadVersionForReview(@PathVariable Long id,
                                                                               @PathVariable Long versionId) {
        return runDownloadCheck(() -> {
            Document document = documentService.findById(id);
            if (document.getStatus() != DocumentStatus.SUBMITTED
                    && document.getStatus() != DocumentStatus.RESUBMITTED
                    && document.getStatus() != DocumentStatus.UNDER_REVIEW
                    && document.getStatus() != DocumentStatus.APPROVED) {
                throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
            }
            DocumentVersion version = documentService.findVersion(id, versionId);
            verifyReadableFile(version.getFilePath(), version.getFileName());
            return new DownloadCheckResponse(true, document.getTitle(), version.getFileName(), null);
        });
    }

    /**
     * Kiểm tra quyền và sự tồn tại tệp trước khi tải phiên bản cá nhân (chống IDOR).
     */
    @GetMapping(value = "/documents/{id}/versions/{versionId}/download/check", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<DownloadCheckResponse> checkDownloadOwnVersion(@PathVariable Long id,
                                                                         @PathVariable Long versionId,
                                                                         @AuthenticationPrincipal CustomUserPrincipal principal) {
        return runDownloadCheck(() -> {
            Document document = documentService.findById(id);
            boolean admin = principal != null && principal.getAuthorities().stream()
                    .anyMatch(authority -> authority.getAuthority().equals("ROLE_ADMIN"));
            if (!admin && (principal == null || document.getCreatedBy() == null
                    || !document.getCreatedBy().getId().equals(principal.getId()))) {
                throw new AccessDeniedException("Bạn không có quyền tải phiên bản này");
            }
            DocumentVersion version = documentService.findVersion(id, versionId);
            verifyReadableFile(version.getFilePath(), version.getFileName());
            return new DownloadCheckResponse(true, document.getTitle(), version.getFileName(), null);
        });
    }

    private ResponseEntity<DownloadCheckResponse> runDownloadCheck(java.util.function.Supplier<DownloadCheckResponse> action) {
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(action.get());
        } catch (AccessDeniedException exception) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .body(new DownloadCheckResponse(false, null, null, "Bạn không có quyền tải tài liệu này."));
        } catch (ResourceNotFoundException | FileStorageException exception) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .cacheControl(CacheControl.noStore())
                    .body(new DownloadCheckResponse(false, null, null, "Tài liệu không tồn tại hoặc không còn khả dụng."));
        }
    }

    private void verifyReadableFile(String filePath, String fileName) {
        requireDocumentValue(fileName, "Thiếu tên tệp");
        fileStorageService.load(requireDocumentValue(filePath, "Thiếu đường dẫn tệp"));
    }

    private ResponseEntity<?> createRangeAwareResponse(Document document, boolean attachment,
                                                       HttpHeaders requestHeaders, CacheControl cacheControl) {
        String fileName = requireDocumentValue(document.getFileName(), "Thiếu tên tệp");
        Resource resource = fileStorageService.load(requireDocumentValue(document.getFilePath(), "Thiếu đường dẫn tệp"));
        MediaType contentType = MediaTypeFactory.getMediaType(fileName).orElse(MediaType.APPLICATION_OCTET_STREAM);
        ContentDisposition disposition = (attachment ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(fileName, StandardCharsets.UTF_8)
                .build();

        long contentLength = -1L;
        long lastModified = -1L;
        try {
            contentLength = resource.contentLength();
        } catch (IOException ignored) {
            contentLength = -1L;
        }
        try {
            long lm = resource.lastModified();
            if (lm > 0) lastModified = lm;
        } catch (IOException ignored) {
            lastModified = -1L;
        }

        // UUID storage names change even when size and modification time coincide.
        var version = java.util.UUID.nameUUIDFromBytes(document.getFilePath().getBytes(StandardCharsets.UTF_8));
        String eTag = contentLength >= 0
                ? "\"doc-" + (document.getId() != null ? document.getId() : 0L) + "-" + version + "-" + contentLength + "-" + Math.max(0L, lastModified) + "\""
                : null;

        if (requestHeaders != null && eTag != null) {
            List<String> ifNoneMatch = requestHeaders.getIfNoneMatch();
            if (ifNoneMatch != null && (ifNoneMatch.contains(eTag) || ifNoneMatch.contains("*"))) {
                ResponseEntity.BodyBuilder notModified = ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                        .eTag(eTag)
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes");
                if (lastModified > 0) notModified.lastModified(lastModified);
                if (cacheControl != null) notModified.cacheControl(cacheControl);
                return notModified.build();
            }
        }

        String rawRange = requestHeaders != null ? requestHeaders.getFirst(HttpHeaders.RANGE) : null;
        boolean applyRange = rawRange != null && !rawRange.isBlank() && contentLength > 0;
        if (applyRange && requestHeaders != null) {
            String ifRange = requestHeaders.getFirst(HttpHeaders.IF_RANGE);
            if (ifRange != null && !ifRange.isBlank() && eTag != null && !ifRange.trim().equals(eTag)) {
                // If-Range mismatch -> serve full 200 representation per RFC 9110.
                applyRange = false;
            }
        }

        if (applyRange) {
            List<HttpRange> ranges;
            try {
                ranges = HttpRange.parseRanges(rawRange);
            } catch (IllegalArgumentException invalidRange) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + contentLength)
                        .build();
            }
            if (ranges.isEmpty()) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + contentLength)
                        .build();
            }
            HttpRange range = ranges.get(0);
            long start = range.getRangeStart(contentLength);
            long end = range.getRangeEnd(contentLength);
            if (start < 0 || start >= contentLength || end < start) {
                return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                        .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                        .header(HttpHeaders.CONTENT_RANGE, "bytes */" + contentLength)
                        .build();
            }
            long rangeLength = Math.min(end - start + 1, contentLength - start);
            ResourceRegion region = new ResourceRegion(resource, start, rangeLength);
            ResponseEntity.BodyBuilder partial = ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                    .contentType(contentType)
                    .contentLength(rangeLength)
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + (start + rangeLength - 1) + "/" + contentLength)
                    .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
            if (eTag != null) partial.eTag(eTag);
            if (lastModified > 0) partial.lastModified(lastModified);
            if (cacheControl != null) partial.cacheControl(cacheControl);
            return partial.body(region);
        }

        ResponseEntity.BodyBuilder ok = ResponseEntity.ok()
                .contentType(contentType)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        if (contentLength >= 0) ok.contentLength(contentLength);
        if (eTag != null) ok.eTag(eTag);
        if (lastModified > 0) ok.lastModified(lastModified);
        if (cacheControl != null) ok.cacheControl(cacheControl);
        return ok.body(resource);
    }

    private ResponseEntity<Resource> createDownloadResponse(Document document) {
        // Tên file gửi về dùng tên gốc, còn filePath là tên UUID nội bộ trên server.
        Resource resource = fileStorageService.load(requireDocumentValue(document.getFilePath(), "Thiếu đường dẫn tệp"));
        return createAttachmentResponse(resource, requireDocumentValue(document.getFileName(), "Thiếu tên tệp"));
    }

    private ResponseEntity<Resource> createVersionDownloadResponse(DocumentVersion version) {
        Resource resource = fileStorageService.load(requireDocumentValue(version.getFilePath(), "Thiếu đường dẫn tệp"));
        return createAttachmentResponse(resource, requireDocumentValue(version.getFileName(), "Thiếu tên tệp"));
    }

    private ResponseEntity<Resource> createAttachmentResponse(Resource resource, String fileName) {
        MediaType contentType = MediaTypeFactory.getMediaType(fileName).orElse(MediaType.APPLICATION_OCTET_STREAM);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(fileName, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(contentType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(resource);
    }

    private String requireDocumentValue(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new FileStorageException(message);
        }
        return value;
    }

    private void auditDownload(Document document, String prefix) {
        if (auditLogs != null) {
            auditLogs.record(com.hieu.edurepo.enums.AuditAction.DOCUMENT_DOWNLOADED,
                    com.hieu.edurepo.enums.AuditTargetType.DOCUMENT, document.getId(), document.getTitle(),
                    prefix + ": " + document.getTitle(), com.hieu.edurepo.enums.AuditResult.SUCCESS);
        }
    }
}
