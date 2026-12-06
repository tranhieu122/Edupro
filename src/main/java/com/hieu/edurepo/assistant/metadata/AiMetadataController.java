package com.hieu.edurepo.assistant.metadata;

import com.hieu.edurepo.assistant.metadata.AiMetadataDtos.JobStatusResponse;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST API bất đồng bộ cho tính năng AI tự động phân tích và đề xuất metadata PDF trên trang nộp tài liệu.
 * Chỉ người dùng có quyền nộp tài liệu (ROLE_SUBMITTER, ROLE_ADMIN) mới được phép gọi.
 */
@RestController
@RequestMapping("/api/documents/ai-metadata")
@PreAuthorize("hasAnyRole('SUBMITTER', 'ADMIN')")
public class AiMetadataController {

    private final AiMetadataGenerationService generationService;

    public AiMetadataController(AiMetadataGenerationService generationService) {
        this.generationService = generationService;
    }

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobStatusResponse> analyze(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestPart("file") MultipartFile file,
            @RequestParam(defaultValue = "false") boolean forceRefresh) {
        long ownerId = requireOwner(principal);
        JobStatusResponse job = generationService.startAnalysis(ownerId, file, forceRefresh);
        HttpStatus status = "COMPLETED".equals(job.status()) ? HttpStatus.OK : HttpStatus.ACCEPTED;
        return ResponseEntity.status(status).body(job);
    }

    @GetMapping("/jobs/{jobId}")
    public JobStatusResponse status(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String jobId) {
        return generationService.getJobStatus(requireOwner(principal), jobId);
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public JobStatusResponse cancel(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String jobId) {
        return generationService.cancelJob(requireOwner(principal), jobId);
    }

    private static long requireOwner(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để sử dụng tính năng này.");
        }
        return principal.getId();
    }
}
