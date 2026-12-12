package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.retrieval.DocumentIndexingAdminService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.retrieval.LiveCorpusRagEvaluator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Controller Quản trị Lập chỉ mục Tài liệu AI (Document Indexing Management) — chỉ dành cho ADMIN.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminIndexingController {

    private final DocumentIndexingAdminService adminIndexingService;
    @Autowired(required = false)
    private EmbeddingBackfillService embeddingBackfillService;
    @Autowired(required = false)
    private LiveCorpusRagEvaluator liveCorpusRagEvaluator;

    public AdminIndexingController(DocumentIndexingAdminService adminIndexingService) {
        this.adminIndexingService = adminIndexingService;
    }

    @GetMapping("/admin/ai-indexing")
    public String indexingDashboardPage() {
        return "admin/ai-indexing";
    }

    @GetMapping("/api/admin/indexing/summary")
    @ResponseBody
    public Map<String, Object> summary() {
        return adminIndexingService.getSummary();
    }

    @GetMapping("/api/admin/indexing/documents")
    @ResponseBody
    public Map<String, Object> documents(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "ALL") String error,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return adminIndexingService.listDocuments(status, error, q, page, size);
    }

    @GetMapping(value = "/api/admin/indexing/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @ResponseBody
    public SseEmitter stream() {
        return adminIndexingService.subscribe();
    }

    @PostMapping("/api/admin/indexing/reindex/{docId}")
    @ResponseBody
    public Map<String, Object> reindexSingle(
            @PathVariable long docId,
            @RequestParam(defaultValue = "false") boolean forceOcr
    ) {
        return adminIndexingService.reindexSingle(docId, forceOcr);
    }

    public record BatchReindexRequest(List<Long> documentIds, boolean forceOcr) {}

    @PostMapping("/api/admin/indexing/reindex-batch")
    @ResponseBody
    public Map<String, Object> reindexBatch(@RequestBody BatchReindexRequest request) {
        List<Long> ids = request == null || request.documentIds() == null ? List.of() : request.documentIds();
        boolean forceOcr = request != null && request.forceOcr();
        return adminIndexingService.reindexBatch(ids, forceOcr);
    }

    @PostMapping("/api/admin/indexing/reindex-failed")
    @ResponseBody
    public Map<String, Object> reindexAllFailed(@RequestParam(defaultValue = "false") boolean forceOcr) {
        return adminIndexingService.reindexAllFailed(forceOcr);
    }

    @PostMapping("/api/admin/indexing/pause")
    @ResponseBody
    public Map<String, Object> pause() {
        return adminIndexingService.pause();
    }

    @PostMapping("/api/admin/indexing/resume")
    @ResponseBody
    public Map<String, Object> resume() {
        return adminIndexingService.resume();
    }

    @GetMapping("/api/admin/indexing/quality/{docId}")
    @ResponseBody
    public Map<String, Object> inspectQuality(@PathVariable long docId) {
        return adminIndexingService.inspectDocumentQuality(docId);
    }

    @GetMapping("/api/admin/indexing/backfill/status")
    @ResponseBody
    public Object backfillStatus() {
        if (embeddingBackfillService == null) {
            return Map.of("available", false);
        }
        return embeddingBackfillService.getStatus();
    }

    @GetMapping("/api/admin/indexing/backfill/integrity")
    @ResponseBody
    public Object backfillIntegrity() {
        if (embeddingBackfillService == null) {
            return Map.of("available", false);
        }
        return embeddingBackfillService.verifyIntegrity();
    }

    @PostMapping("/api/admin/indexing/backfill/run")
    @ResponseBody
    public Object runBackfill(@RequestParam(defaultValue = "0") int maxIndexes) {
        if (embeddingBackfillService == null) {
            return Map.of("available", false);
        }
        return embeddingBackfillService.backfillAllMissingOrMismatched(maxIndexes);
    }

    @PostMapping("/api/admin/indexing/backfill/pause")
    @ResponseBody
    public Object pauseBackfill() {
        if (embeddingBackfillService == null) return Map.of("available", false);
        embeddingBackfillService.pauseBackfill();
        return Map.of("paused", true);
    }

    @PostMapping("/api/admin/indexing/backfill/resume")
    @ResponseBody
    public Object resumeBackfill() {
        if (embeddingBackfillService == null) return Map.of("available", false);
        embeddingBackfillService.resumeBackfill();
        return Map.of("paused", false);
    }

    @GetMapping("/api/admin/indexing/multimodal/{docId}")
    @ResponseBody
    public Map<String, Object> inspectMultimodal(@PathVariable long docId) {
        return adminIndexingService.inspectMultimodalDocument(docId);
    }

    @GetMapping("/api/admin/indexing/rag-eval")
    @ResponseBody
    public Object runLiveRagEval() {
        if (liveCorpusRagEvaluator == null) {
            return Map.of("available", false);
        }
        return liveCorpusRagEvaluator.runEvaluation();
    }

    @GetMapping("/api/admin/indexing/export")
    public ResponseEntity<?> exportReport(@RequestParam(defaultValue = "json") String format) {
        if ("csv".equalsIgnoreCase(format)) {
            byte[] csvBytes = adminIndexingService.exportCsvReport().getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"edurepo-indexing-report.csv\"")
                    .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                    .body(csvBytes);
        }
        Map<String, Object> payload = Map.of(
                "summary", adminIndexingService.getSummary(),
                "documents", adminIndexingService.listDocuments("ALL", "ALL", "", 0, 2000).get("items")
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"edurepo-indexing-report.json\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload);
    }
}
