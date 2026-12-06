package com.hieu.edurepo.upload;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.upload.SmartUploadDtos.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

/**
 * REST + SSE API thống nhất cho BIG UPDATE V3 — EduRepo AI Smart Document Upload.
 * Tái sử dụng cho cả Trang đăng tải tài liệu (Manual / AI-Assisted / Autonomous / Batch),
 * Chatbot Upload Card và AI Review Assistant trên trang kiểm duyệt.
 */
@RestController
@RequestMapping("/api/smart-upload")
public class SmartDocumentUploadController {

    private final SmartDocumentUploadService uploadService;

    public SmartDocumentUploadController(SmartDocumentUploadService uploadService) {
        this.uploadService = uploadService;
    }

    @PostMapping(value = "/batches", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public ResponseEntity<SmartUploadBatchView> startBatch(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            Authentication auth,
            @RequestPart("files") List<MultipartFile> files,
            @RequestParam(defaultValue = "AI_ASSISTED") String uploadMode,
            @RequestParam(defaultValue = "STANDARD") String analysisMode,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        long ownerId = requireOwner(principal);
        SmartUploadBatchView batch = uploadService.startBatch(
                ownerId, isAdmin(auth), files,
                UploadMode.parse(uploadMode),
                AnalysisMode.parse(analysisMode),
                idempotencyKey
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(batch);
    }

    @GetMapping("/batches/{batchId}")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SmartUploadBatchView getBatch(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String batchId) {
        return uploadService.getBatch(requireOwner(principal), batchId);
    }

    @GetMapping("/jobs")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public List<SmartUploadJobView> listJobs(@AuthenticationPrincipal CustomUserPrincipal principal) {
        return uploadService.listRecentJobs(requireOwner(principal));
    }

    @GetMapping("/jobs/{jobId}")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SmartUploadJobView getJob(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String jobId) {
        return uploadService.getJob(requireOwner(principal), jobId);
    }

    @GetMapping(value = "/jobs/{jobId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SseEmitter streamJob(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String jobId) {
        return uploadService.subscribeJob(requireOwner(principal), jobId);
    }

    @PostMapping("/jobs/{jobId}/retry")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SmartUploadJobView retryJob(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            Authentication auth,
            @PathVariable String jobId,
            @RequestParam(defaultValue = "false") boolean forceRefresh) {
        return uploadService.retryJob(requireOwner(principal), isAdmin(auth), jobId, forceRefresh);
    }

    @PostMapping("/jobs/{jobId}/cancel")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SmartUploadJobView cancelJob(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String jobId) {
        return uploadService.cancelJob(requireOwner(principal), jobId);
    }

    @PostMapping("/jobs/{jobId}/confirm")
    @PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
    public SmartUploadJobView confirmJob(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            Authentication auth,
            @PathVariable String jobId,
            @RequestBody(required = false) ConfirmUploadRequest req) {
        return uploadService.confirmAndSave(requireOwner(principal), isAdmin(auth), jobId, req);
    }

    @GetMapping("/documents/{documentId}/report")
    @PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
    public ResponseEntity<Map<String, Object>> getReviewIngestionReport(@PathVariable long documentId) {
        return uploadService.getDocumentIngestionReportForReview(documentId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private static long requireOwner(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để sử dụng tính năng tải lên thông minh.");
        }
        return principal.getId();
    }

    private static boolean isAdmin(Authentication auth) {
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
