package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DocumentCoverService;
import com.hieu.edurepo.service.DocumentService;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/** Cover routes apply the same visibility boundary as the document routes. */
@RestController
public class DocumentCoverController {
    private final DocumentService documents;
    private final DocumentCoverService covers;

    public DocumentCoverController(DocumentService documents, DocumentCoverService covers) {
        this.documents = documents;
        this.covers = covers;
    }

    @GetMapping("/repository/{id}/cover")
    public ResponseEntity<?> publicCover(@PathVariable Long id) {
        Document document = documents.findById(id);
        if (document.getStatus() != DocumentStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Tài liệu chưa được công bố");
        }
        return response(document, true);
    }

    @GetMapping("/documents/{id}/cover")
    public ResponseEntity<?> ownerCover(@PathVariable Long id,
                                         @AuthenticationPrincipal CustomUserPrincipal principal) {
        Document document = documents.findById(id);
        boolean admin = principal != null && principal.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        boolean owner = principal != null && document.getCreatedBy() != null
                && principal.getId().equals(document.getCreatedBy().getId());
        if (!owner && !admin) throw new AccessDeniedException("Không có quyền xem ảnh bìa");
        return response(document, false);
    }

    @GetMapping("/reviews/{id}/cover")
    public ResponseEntity<?> reviewCover(@PathVariable Long id) {
        Document document = documents.findById(id);
        if (document.getStatus() != DocumentStatus.SUBMITTED
                && document.getStatus() != DocumentStatus.RESUBMITTED
                && document.getStatus() != DocumentStatus.UNDER_REVIEW
                && document.getStatus() != DocumentStatus.APPROVED) {
            throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
        }
        return response(document, false);
    }

    private ResponseEntity<?> response(Document document, boolean publicCacheable) {
        String key = covers.chosenKey(document.getManualCoverKey(), document.getFilePath(), document.getFileType());
        if (key != null) {
            Resource image = covers.load(key);
            CacheControl cacheControl = publicCacheable
                    ? CacheControl.maxAge(java.time.Duration.ofHours(24)).cachePublic()
                    : CacheControl.noStore();
            ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_JPEG)
                    .cacheControl(cacheControl)
                    .header("X-Content-Type-Options", "nosniff")
                    .header("X-Document-Cover-State", "ready");
            if (publicCacheable) {
                builder.eTag(key);
            }
            return builder.body(image);
        }
        covers.enqueue(document.getFilePath(), document.getFileType());
        String state = covers.isPending(document.getFilePath(), document.getFileType()) ? "pending" : "unavailable";
        String label = fallbackLabel(document.getFileType(), document.getFileName());
        String svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 400 600'>"
                + "<rect width='400' height='600' fill='#f1f5f9'/>"
                + "<rect x='65' y='64' width='270' height='472' rx='12' fill='#fff' stroke='#cbd5e1' stroke-width='3'/>"
                + "<path d='M260 64v74h75' fill='#e2e8f0' stroke='#cbd5e1' stroke-width='3'/>"
                + "<text x='200' y='330' text-anchor='middle' font-family='Arial,sans-serif' font-size='42'"
                + " font-weight='700' fill='#3356a8'>" + label + "</text></svg>";
        return ResponseEntity.ok().contentType(MediaType.valueOf("image/svg+xml;charset=UTF-8"))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Document-Cover-State", state)
                .body(svg.getBytes(StandardCharsets.UTF_8));
    }

    private String fallbackLabel(String fileType, String fileName) {
        String type = fileType == null ? "" : fileType.toLowerCase(java.util.Locale.ROOT);
        String name = fileName == null ? "" : fileName.toLowerCase(java.util.Locale.ROOT);
        if (type.equals("application/pdf") || type.equals("pdf") || name.endsWith(".pdf")) return "PDF";
        if (type.contains("wordprocessingml") || name.endsWith(".docx")) return "DOCX";
        if (type.equals("application/msword") || name.endsWith(".doc")) return "DOC";
        if (type.equals("text/plain") || name.endsWith(".txt")) return "TXT";
        return "TỆP";
    }
}
