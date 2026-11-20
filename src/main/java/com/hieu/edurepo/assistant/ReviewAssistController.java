package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.AnalyzeReviewRequest;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistHistoryItem;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistPreflightResponse;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistReport;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * API & Trình xem trích dẫn cho "Trợ lý AI hỗ trợ kiểm duyệt tài liệu" (REVIEWER và ADMIN).
 * KHÔNG cung cấp bất kỳ endpoint nào tự phê duyệt, từ chối, yêu cầu chỉnh sửa hay xuất bản tài liệu.
 */
@Controller
@PreAuthorize("hasAnyRole('REVIEWER','ADMIN')")
public class ReviewAssistController {

    private static final String PDFJS_VERSION = "4.10.38";

    private final ReviewAssistService reviewAssistService;
    private final AssistantStore store;
    private final FileStorageService storage;
    private final ObjectMapper json;

    public ReviewAssistController(ReviewAssistService reviewAssistService,
                                  AssistantStore store,
                                  FileStorageService storage,
                                  ObjectMapper json) {
        this.reviewAssistService = reviewAssistService;
        this.store = store;
        this.storage = storage;
        this.json = json;
    }

    @GetMapping("/api/reviews/ai/{documentId}/preflight")
    @ResponseBody
    public ReviewAssistPreflightResponse preflight(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                   @PathVariable long documentId) {
        return reviewAssistService.preflight(requireOwner(principal), documentId);
    }

    @PostMapping("/api/reviews/ai/{documentId}/analyze")
    @ResponseBody
    public ReviewAssistReport analyze(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      @PathVariable long documentId,
                                      @RequestBody(required = false) AnalyzeReviewRequest request) {
        boolean forceRefresh = request != null && request.forceRefresh();
        return reviewAssistService.analyze(requireOwner(principal), documentId, forceRefresh);
    }

    @GetMapping("/api/reviews/ai/{documentId}/history")
    @ResponseBody
    public List<ReviewAssistHistoryItem> history(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                 @PathVariable long documentId) {
        return reviewAssistService.history(requireOwner(principal), documentId);
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}")
    @ResponseBody
    public ReviewAssistReport draft(@AuthenticationPrincipal CustomUserPrincipal principal,
                                    @PathVariable String draftId) {
        return reviewAssistService.getDraft(requireOwner(principal), draftId);
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}/evidence/{chunkId}/file")
    @ResponseBody
    public ResponseEntity<Resource> evidenceFile(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                 @PathVariable String draftId,
                                                 @PathVariable String chunkId) {
        var verified = reviewAssistService.verifyEvidenceAccess(requireOwner(principal), draftId, chunkId);
        var index = verified.index();
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        (pdf ? ContentDisposition.inline() : ContentDisposition.attachment())
                                .filename(index.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(storage.load(index.filePath()));
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}/evidence/{chunkId}/viewer")
    public String evidenceViewer(@AuthenticationPrincipal CustomUserPrincipal principal,
                                 @PathVariable String draftId,
                                 @PathVariable String chunkId,
                                 Model model,
                                 HttpServletResponse response) {
        var verified = reviewAssistService.verifyEvidenceAccess(requireOwner(principal), draftId, chunkId);
        var index = verified.index();
        var chunk = verified.chunk();
        boolean pdf = index.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
        String fileUrl = "/api/reviews/ai/drafts/" + draftId + "/evidence/" + chunkId + "/file";

        List<AssistantData.HighlightBox> boxes = parseHighlightBoxes(chunk.highlightBoxesJson());
        String highlightStatus = !boxes.isEmpty() ? "AVAILABLE" : "HIGHLIGHT_UNAVAILABLE";
        String quote = chunk.content() == null ? "" : chunk.content().replaceAll("\\s+", " ").trim();
        if (quote.length() > 360) quote = quote.substring(0, 360).trim() + "…";

        AssistantData.Source sourceView = new AssistantData.Source(
                chunk.ordinal() + 1,
                verified.documentTitle(),
                verified.versionNumber(),
                chunk.pageNumber(),
                chunk.section(),
                quote,
                fileUrl,
                verified.documentId(),
                chunk.id(),
                index.id(),
                "vi",
                "vi",
                chunk.startOffset(),
                chunk.endOffset(),
                chunk.paragraphNumber(),
                chunk.tableIndex(),
                chunk.startLine(),
                chunk.endLine(),
                chunk.locationType(),
                chunk.textHash(),
                highlightStatus,
                verified.versionId(),
                chunk.pageWidth(),
                chunk.pageHeight(),
                boxes
        );

        model.addAttribute("source", sourceView);
        model.addAttribute("location", chunk.pageNumber() != null ? "Trang " + chunk.pageNumber()
                : (chunk.section() != null && !chunk.section().isBlank() ? chunk.section() : "Đoạn #" + (chunk.ordinal() + 1)));
        model.addAttribute("pdf", pdf);
        model.addAttribute("partial", index.partialContent());
        model.addAttribute("pdfjsVersion", PDFJS_VERSION);

        if (pdf) {
            Map<String, Object> viewerPayload = new LinkedHashMap<>();
            viewerPayload.put("documentId", verified.documentId());
            viewerPayload.put("versionId", verified.versionId());
            viewerPayload.put("version", verified.versionNumber());
            viewerPayload.put("indexId", index.id());
            viewerPayload.put("chunkId", chunk.id());
            viewerPayload.put("page", chunk.pageNumber());
            viewerPayload.put("section", chunk.section());
            viewerPayload.put("locationType", chunk.locationType());
            viewerPayload.put("quote", quote);
            viewerPayload.put("fileUrl", fileUrl);
            viewerPayload.put("highlightStatus", highlightStatus);
            viewerPayload.put("pageWidth", chunk.pageWidth());
            viewerPayload.put("pageHeight", chunk.pageHeight());
            viewerPayload.put("highlightBoxes", boxes);
            model.addAttribute("pdfViewerPayloadJson", json.writeValueAsString(viewerPayload).replace("</", "<\\/"));
        }

        model.addAttribute("chunks", pdf ? List.of() : store.query(
                "select * from assistant_chunks where index_id = ? order by ordinal",
                AssistantStore.CHUNK, index.id()));
        response.setHeader("Cache-Control", "no-store");
        return "assistant/source";
    }

    private List<AssistantData.HighlightBox> parseHighlightBoxes(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return List.of();
        try {
            var type = json.getTypeFactory().constructCollectionType(List.class, AssistantData.HighlightBox.class);
            List<AssistantData.HighlightBox> parsed = json.readValue(rawJson, type);
            return parsed == null ? List.of() : parsed;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private static long requireOwner(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập.");
        }
        return principal.getId();
    }
}
