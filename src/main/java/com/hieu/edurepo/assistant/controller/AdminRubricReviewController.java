package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.rubric.AdminRubricReviewService;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.EvaluateRubricRequest;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.RubricDraftReport;
import com.hieu.edurepo.assistant.dto.RubricReviewDtos.RubricPreflightResponse;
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
import java.util.Map;

/**
 * Controller quản trị cho chức năng "AI nhận xét sơ bộ tài liệu theo rubric".
 * Bảo vệ kép bởi SecurityConfig (/api/admin/assistant/** -> ADMIN), @PreAuthorize và service RBAC.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminRubricReviewController {

    private final AdminRubricReviewService rubricService;
    private final AssistantStore store;
    private final FileStorageService storage;
    private final ObjectMapper json;
    private final SourceTranslationService translations;

    public AdminRubricReviewController(AdminRubricReviewService rubricService,
                                       AssistantStore store,
                                       FileStorageService storage,
                                       ObjectMapper json,
                                       SourceTranslationService translations) {
        this.rubricService = rubricService;
        this.store = store;
        this.storage = storage;
        this.json = json;
        this.translations = translations;
    }

    @GetMapping("/api/admin/assistant/rubric/{documentId}/preflight")
    @ResponseBody
    public RubricPreflightResponse preflight(@AuthenticationPrincipal CustomUserPrincipal principal,
                                             @PathVariable long documentId) {
        return rubricService.preflight(AssistantSourceViewerController.requireAuthenticatedUserId(principal), documentId);
    }

    @PostMapping("/api/admin/assistant/rubric/{documentId}/evaluate")
    @ResponseBody
    public RubricDraftReport evaluate(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      @PathVariable long documentId,
                                      @RequestBody(required = false) EvaluateRubricRequest request) {
        boolean forceRefresh = request != null && request.forceRefresh();
        return rubricService.evaluate(AssistantSourceViewerController.requireAuthenticatedUserId(principal), documentId, forceRefresh);
    }

    @GetMapping("/api/admin/assistant/rubric/drafts/{draftId}/evidence/{chunkId}/file")
    @ResponseBody
    public ResponseEntity<Resource> evidenceFile(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                 @PathVariable String draftId,
                                                 @PathVariable String chunkId) {
        var verified = rubricService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        return AssistantSourceViewerController.serveIndexFile(verified.index(), storage);
    }

    @GetMapping("/api/admin/assistant/rubric/drafts/{draftId}/evidence/{chunkId}/viewer")
    public String evidenceViewer(@AuthenticationPrincipal CustomUserPrincipal principal,
                                 @PathVariable String draftId,
                                 @PathVariable String chunkId,
                                 Model model,
                                 HttpServletResponse response) {
        var verified = rubricService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        String fileUrl = "/api/admin/assistant/rubric/drafts/" + draftId + "/evidence/" + chunkId + "/file";
        return AssistantSourceViewerController.renderDraftEvidenceViewer(
                verified.documentId(), verified.versionId(), verified.versionNumber(), verified.documentTitle(),
                verified.index(), verified.chunk(), fileUrl, store, json, model, response);
    }

    @PostMapping("/api/admin/assistant/rubric/drafts/{draftId}/evidence/{chunkId}/translation")
    @ResponseBody
    public Map<String, String> translateEvidence(@AuthenticationPrincipal CustomUserPrincipal principal,
                                                  @PathVariable String draftId,
                                                  @PathVariable String chunkId) {
        var verified = rubricService.verifyEvidenceAccess(
                AssistantSourceViewerController.requireAuthenticatedUserId(principal), draftId, chunkId);
        return RubricEvidenceTranslation.translate(verified.chunk(), translations);
    }
}
