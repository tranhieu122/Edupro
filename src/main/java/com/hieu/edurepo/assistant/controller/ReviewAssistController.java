package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.rubric.ReviewAssistService;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.AnalyzeReviewRequest;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistHistoryItem;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistPreflightResponse;
import com.hieu.edurepo.assistant.dto.ReviewAssistDtos.ReviewAssistReport;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/**
 * API & Trình xem trích dẫn cho "Trợ lý AI hỗ trợ kiểm duyệt tài liệu" (REVIEWER và ADMIN).
 * KHÔNG cung cấp bất kỳ endpoint nào tự phê duyệt, từ chối, yêu cầu chỉnh sửa hay xuất bản tài liệu.
 */
@Controller
@PreAuthorize("hasAnyRole('REVIEWER','ADMIN')")
public class ReviewAssistController {

    private final ReviewAssistService reviewAssistService;
    private final AssistantStore store;
    private final FileStorageService storage;
    private final ObjectMapper json;
    private final SourceTranslationService translations;

    public ReviewAssistController(ReviewAssistService reviewAssistService,
                                  AssistantStore store,
                                  FileStorageService storage,
                                  ObjectMapper json,
                                  SourceTranslationService translations) {
        this.reviewAssistService = reviewAssistService;
        this.store = store;
        this.storage = storage;
        this.json = json;
        this.translations = translations;
    }

    @GetMapping("/api/reviews/ai/{documentId}/preflight")
    @ResponseBody
    public ReviewAssistPreflightResponse preflight(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                   @PathVariable long documentId) {
        return reviewAssistService.preflight(AssistantSourceViewerController.requireAuthenticatedUserId(principal), documentId);
    }

    @PostMapping("/api/reviews/ai/{documentId}/analyze")
    @ResponseBody
    public ReviewAssistReport analyze(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      @PathVariable long documentId,
                                      @RequestBody(required = false) AnalyzeReviewRequest request) {
        boolean forceRefresh = request != null && request.forceRefresh();
        return reviewAssistService.analyze(AssistantSourceViewerController.requireAuthenticatedUserId(principal), documentId, forceRefresh);
    }

    @GetMapping("/api/reviews/ai/{documentId}/history")
    @ResponseBody
    public List<ReviewAssistHistoryItem> history(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                 @PathVariable long documentId) {
        return reviewAssistService.history(AssistantSourceViewerController.requireAuthenticatedUserId(principal), documentId);
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}")
    @ResponseBody
    public ReviewAssistReport draft(@AuthenticationPrincipal CustomUserPrincipal principal,
                                    @PathVariable String draftId) {
        return reviewAssistService.getDraft(AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId);
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}/evidence/{chunkId}/file")
    @ResponseBody
    public ResponseEntity<Resource> evidenceFile(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                 @PathVariable String draftId,
                                                 @PathVariable String chunkId) {
        var verified = reviewAssistService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        return AssistantSourceViewerController.serveIndexFile(verified.index(), storage);
    }

    @GetMapping("/api/reviews/ai/drafts/{draftId}/evidence/{chunkId}/viewer")
    public String evidenceViewer(@AuthenticationPrincipal CustomUserPrincipal principal,
                                 @PathVariable String draftId,
                                 @PathVariable String chunkId,
                                 Model model,
                                 HttpServletResponse response) {
        var verified = reviewAssistService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        String fileUrl = "/api/reviews/ai/drafts/" + draftId + "/evidence/" + chunkId + "/file";
        return AssistantSourceViewerController.renderDraftEvidenceViewer(
                verified.documentId(), verified.versionId(), verified.versionNumber(), verified.documentTitle(),
                verified.index(), verified.chunk(), fileUrl, store, json, model, response);
    }

    @PostMapping("/api/reviews/ai/drafts/{draftId}/evidence/{chunkId}/translation")
    @ResponseBody
    public Map<String, String> translateEvidence(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                  @PathVariable String draftId,
                                                  @PathVariable String chunkId) {
        var verified = reviewAssistService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        return RubricEvidenceTranslation.translate(verified.chunk(), translations);
    }
}
