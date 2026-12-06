package com.hieu.edurepo.controller;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.memory.*;
import com.hieu.edurepo.assistant.model.AiProcessingMode;
import com.hieu.edurepo.assistant.provider.AiProcessingPolicyService;
import com.hieu.edurepo.assistant.provider.LocalEmbeddingProvider;
import com.hieu.edurepo.assistant.python.PythonAiHealthService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.enums.AuditAction;
import org.springframework.security.core.Authentication;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.service.AuditLogService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/**
 * Admin Dashboard & REST Management API for "Quản lý bộ nhớ AI" (/admin/ai-cache).
 * Strictly restricted to ROLE_ADMIN with full AuditLog recording.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminAiCacheController {

    private final AdminAiCacheAnalyticsService analyticsService;
    private final AiResponseCacheService cacheService;
    private final AiResponseCacheRepository cacheRepository;
    private final AiResponseCacheEventRepository eventRepository;
    private final AiCacheProperties properties;
    private final AuditLogService auditLogService;
    private final HistoricalConversationBackfillService backfillService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SemanticKnowledgeRepository semanticKnowledgeRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SemanticKnowledgeService semanticKnowledgeService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiMemoryInvalidationRepository invalidationRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiMemoryProperties memoryProperties;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AiProcessingPolicyService processingPolicyService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LocalEmbeddingProvider localEmbeddingProvider;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private EmbeddingService embeddingService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private PythonAiHealthService pythonAiHealthService;

    public AdminAiCacheController(
            AdminAiCacheAnalyticsService analyticsService,
            AiResponseCacheService cacheService,
            AiResponseCacheRepository cacheRepository,
            AiResponseCacheEventRepository eventRepository,
            AiCacheProperties properties,
            AuditLogService auditLogService,
            HistoricalConversationBackfillService backfillService
    ) {
        this.analyticsService = analyticsService;
        this.cacheService = cacheService;
        this.cacheRepository = cacheRepository;
        this.eventRepository = eventRepository;
        this.properties = properties;
        this.auditLogService = auditLogService;
        this.backfillService = backfillService;
    }

    @GetMapping("/admin/ai-cache")
    public String page(Model model) {
        auditLogService.record(AuditAction.AI_CACHE_VIEWED, AuditTargetType.AI_CACHE,
                null, "Quản lý bộ nhớ AI", "Mở bảng điều khiển Quản lý bộ nhớ AI", AuditResult.SUCCESS);
        model.addAttribute("pageTitle", "Quản lý bộ nhớ AI");
        model.addAttribute("activeNav", "admin-ai-cache");
        return "admin/ai-cache";
    }

    @GetMapping("/api/admin/ai-cache/analytics")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> analytics(
            @RequestParam(defaultValue = "WEEK") String period,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return ResponseEntity.ok(analyticsService.buildAnalytics(period, from, to));
    }

    @GetMapping("/api/admin/ai-cache/entries")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listEntries(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String accessScope,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "15") int size
    ) {
        int safeSize = Math.max(5, Math.min(100, size));
        Page<AiResponseCacheEntity> result = cacheRepository.searchAdminEntries(
                keyword, status, accessScope, PageRequest.of(Math.max(0, page), safeSize));

        List<Map<String, Object>> items = result.getContent().stream().map(this::toSummaryRow).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("page", result.getNumber());
        body.put("totalPages", result.getTotalPages());
        body.put("totalElements", result.getTotalElements());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/api/admin/ai-cache/entries/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> entryDetail(@PathVariable Long id) {
        Optional<AiResponseCacheEntity> opt = cacheRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        AiResponseCacheEntity e = opt.get();
        Map<String, Object> m = toSummaryRow(e);
        m.put("normalizedQuestion", e.getNormalizedQuestion());
        m.put("answerMarkdown", e.getAnswerMarkdown());
        m.put("sourcesJson", e.getSourcesJson());
        m.put("documentsJson", e.getDocumentsJson());
        m.put("constraintsJson", e.getConstraintsJson());
        m.put("knowledgeVersion", e.getKnowledgeVersion());
        m.put("promptVersion", e.getPromptVersion());
        m.put("modelVersion", e.getModelVersion());
        m.put("embeddingModel", e.getEmbeddingModel());
        m.put("schemaVersion", e.getSchemaVersion());
        m.put("responseCode", e.getResponseCode());
        m.put("invalidationReason", e.getInvalidationReason());
        Double avgSim = eventRepository.findAvgSimilarityByCacheId(e.getId());
        m.put("avgSimilarity", avgSim != null ? Math.round(avgSim * 10000.0) / 10000.0 : 1.0);
        return ResponseEntity.ok(m);
    }

    @PostMapping("/api/admin/ai-cache/entries/{id}/invalidate")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> invalidateEntry(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> payload
    ) {
        String reason = payload != null && payload.get("reason") != null && !payload.get("reason").isBlank()
                ? payload.get("reason").trim() : "ADMIN_MARKED_INACCURATE";
        boolean ok = cacheService.invalidateById(id, reason);
        if (!ok) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.AI_CACHE_INVALIDATED, AuditTargetType.AI_CACHE,
                id, "Cache#" + id, "Vô hiệu hóa mục cache #" + id + ": " + reason, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "id", id, "status", AiResponseCacheEntity.STATUS_INVALIDATED));
    }

    @DeleteMapping("/api/admin/ai-cache/entries/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deleteEntry(@PathVariable Long id) {
        boolean ok = cacheService.deleteById(id);
        if (!ok) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.AI_CACHE_DELETED, AuditTargetType.AI_CACHE,
                id, "Cache#" + id, "Xóa mục cache #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "id", id));
    }

    @PostMapping("/api/admin/ai-cache/entries/{id}/update")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateEntry(
            @PathVariable Long id,
            @RequestBody Map<String, Object> body
    ) {
        String answerMarkdown = body.get("answerMarkdown") instanceof String s ? s : null;
        boolean approve = Boolean.TRUE.equals(body.get("adminApproved"));
        Integer extendDays = body.get("extendDays") instanceof Number n ? n.intValue() : null;
        Optional<AiResponseCacheEntity> updated = cacheService.updateAndApprove(id, answerMarkdown, approve, extendDays);
        if (updated.isEmpty()) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                id, "Cache#" + id, "Chỉnh sửa & duyệt mục cache #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "entry", toSummaryRow(updated.get())));
    }

    @PostMapping("/api/admin/ai-cache/purge-expired")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> purgeExpired() {
        int deleted = cacheService.purgeExpiredAndInvalidated();
        auditLogService.record(AuditAction.AI_CACHE_PURGED, AuditTargetType.AI_CACHE,
                null, "Purge Expired", "Đã dọn dẹp " + deleted + " mục cache hết hạn/vô hiệu", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "deleted", deleted));
    }

    @PostMapping("/api/admin/ai-cache/config")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateConfig(@RequestBody Map<String, Object> body) {
        boolean rebuildL1 = false;
        if (body.get("enabled") instanceof Boolean b) properties.setEnabled(b);
        if (body.get("exactEnabled") instanceof Boolean b) properties.setExactEnabled(b);
        if (body.get("semanticEnabled") instanceof Boolean b) properties.setSemanticEnabled(b);
        if (body.get("similarityThreshold") instanceof Number n) properties.setSimilarityThreshold(n.doubleValue());
        if (body.get("maxL1Entries") instanceof Number n) {
            properties.setMaxL1Entries(n.intValue());
            rebuildL1 = true;
        }
        if (body.get("l1TtlMinutes") instanceof Number n) {
            properties.setL1TtlMinutes(n.intValue());
            rebuildL1 = true;
        }
        if (body.get("ttlBasicKnowledgeDays") instanceof Number n) properties.setTtlBasicKnowledgeDays(n.intValue());
        if (body.get("ttlLearningGuideDays") instanceof Number n) properties.setTtlLearningGuideDays(n.intValue());
        if (body.get("ttlRepoGroundedDays") instanceof Number n) properties.setTtlRepoGroundedDays(n.intValue());
        if (body.get("ttlWebSearchHours") instanceof Number n) properties.setTtlWebSearchHours(n.intValue());

        if (rebuildL1) {
            cacheService.rebuildL1Cache();
        }
        auditLogService.record(AuditAction.AI_CACHE_CONFIG_UPDATED, AuditTargetType.AI_CACHE,
                null, "AI Cache Config", "Cập nhật cấu hình bộ nhớ AI (threshold=" + properties.getSimilarityThreshold() + ")", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/admin/ai-cache/memory/backfill")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> startBackfill() {
        backfillService.startAsync();
        auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                null, "Historical Backfill", "Khởi chạy lập chỉ mục & backfill lịch sử hội thoại AI", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "status", "STARTED"));
    }

    @PostMapping("/api/admin/ai-cache/memory/backfill/pause")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> pauseBackfill() {
        backfillService.requestPause();
        auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                null, "Pause Backfill", "Tạm dừng tác vụ backfill lịch sử AI", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "status", "PAUSE_REQUESTED"));
    }

    @PostMapping("/api/admin/ai-cache/memory/backfill/resume")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> resumeBackfill() {
        backfillService.resumeAsync();
        auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                null, "Resume Backfill", "Tiếp tục tác vụ backfill lịch sử AI từ checkpoint", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "status", "RESUMED"));
    }

    @PostMapping("/api/admin/ai-cache/memory/backfill/retry-failed")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> retryFailedBackfill() {
        int fixed = backfillService.retryFailedRecords();
        auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                null, "Retry Failed Memory", "Retry " + fixed + " bản ghi bộ nhớ lỗi", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "retried", fixed));
    }

    // ---- AI Memory 3.0: Verified Semantic Knowledge Management (Shared Scope Only — Never Leaks Private Notes) ----

    @GetMapping("/api/admin/ai-cache/knowledge")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listSharedKnowledge(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size
    ) {
        if (semanticKnowledgeRepository == null) {
            return ResponseEntity.ok(Map.of("items", List.of(), "page", 0, "totalPages", 0, "totalElements", 0));
        }
        int safeSize = Math.max(5, Math.min(50, size));
        Page<SemanticKnowledgeEntity> result = semanticKnowledgeRepository.searchAdminSharedKnowledge(
                keyword, status, PageRequest.of(Math.max(0, page), safeSize));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", result.getContent().stream().map(this::toKnowledgeDto).toList());
        body.put("page", result.getNumber());
        body.put("totalPages", result.getTotalPages());
        body.put("totalElements", result.getTotalElements());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/admin/ai-cache/knowledge")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> createSharedKnowledge(@RequestBody Map<String, Object> body) {
        if (semanticKnowledgeService == null) {
            return ResponseEntity.status(503).body(Map.of("ok", false, "message", "Dịch vụ tri thức chưa sẵn sàng."));
        }
        try {
            String topic = body.get("topic") instanceof String s ? s : "Kiến thức chung";
            String title = body.get("title") instanceof String s ? s : "";
            String content = body.get("content") instanceof String s ? s : "";
            String keywords = body.get("keywords") instanceof String s ? s : "";
            String sources = body.get("sourceReferences") instanceof String s && !s.isBlank()
                    ? s : "[{\"source\":\"admin_curated\"}]";
            boolean verifyNow = Boolean.TRUE.equals(body.get("verified"));
            Integer expireDays = body.get("expireDays") instanceof Number n && n.intValue() > 0 ? n.intValue() : null;
            java.time.LocalDateTime expiresAt = expireDays != null ? java.time.LocalDateTime.now().plusDays(expireDays) : null;

            SemanticKnowledgeEntity created = semanticKnowledgeService.recordKnowledge(
                    null, topic, title, content, keywords, sources,
                    SemanticKnowledgeEntity.SCOPE_PUBLIC_SHARED, verifyNow, expiresAt);
            auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                    created.getId(), "Knowledge#" + created.getId(),
                    "Tạo mục tri thức ngữ nghĩa (" + created.getVerificationStatus() + "): " + created.getTitle(),
                    AuditResult.SUCCESS);
            return ResponseEntity.ok(Map.of("ok", true, "item", toKnowledgeDto(created)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-cache/knowledge/{id}/verify")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> verifySharedKnowledge(
            @PathVariable long id,
            @RequestBody(required = false) Map<String, Object> body
    ) {
        if (semanticKnowledgeService == null) return ResponseEntity.notFound().build();
        boolean promote = body == null || !Boolean.FALSE.equals(body.get("promoteToShared"));
        try {
            Optional<SemanticKnowledgeEntity> updated = semanticKnowledgeService.verifyKnowledge(id, promote);
            if (updated.isEmpty()) return ResponseEntity.notFound().build();
            auditLogService.record(AuditAction.AI_CACHE_UPDATED, AuditTargetType.AI_CACHE,
                    id, "Knowledge#" + id, "Xác minh tri thức ngữ nghĩa #" + id + " (shared=" + promote + ")", AuditResult.SUCCESS);
            return ResponseEntity.ok(Map.of("ok", true, "item", toKnowledgeDto(updated.get())));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-cache/knowledge/{id}/invalidate")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> invalidateSharedKnowledge(
            @PathVariable long id,
            @RequestBody(required = false) Map<String, String> body
    ) {
        if (semanticKnowledgeRepository == null) return ResponseEntity.notFound().build();
        Optional<SemanticKnowledgeEntity> opt = semanticKnowledgeRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        SemanticKnowledgeEntity k = opt.get();
        String reason = body != null && body.get("reason") != null && !body.get("reason").isBlank()
                ? body.get("reason").trim() : "ADMIN_INVALIDATED";
        k.setVerificationStatus(SemanticKnowledgeEntity.STATUS_INVALIDATED);
        k.setQualityScore(0.0d);
        semanticKnowledgeRepository.save(k);
        if (invalidationRepository != null) {
            AiMemoryInvalidationEntity inv = new AiMemoryInvalidationEntity();
            inv.setTargetType(AiMemoryInvalidationEntity.TARGET_SEMANTIC_KNOWLEDGE);
            inv.setTargetId(k.getId());
            inv.setReason(reason);
            inv.setTriggeredBy("ADMIN");
            invalidationRepository.save(inv);
        }
        auditLogService.record(AuditAction.AI_CACHE_INVALIDATED, AuditTargetType.AI_CACHE,
                id, "Knowledge#" + id, "Vô hiệu hóa tri thức ngữ nghĩa #" + id + ": " + reason, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "id", id, "status", SemanticKnowledgeEntity.STATUS_INVALIDATED));
    }

    @DeleteMapping("/api/admin/ai-cache/knowledge/{id}")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deleteSharedKnowledge(@PathVariable long id) {
        if (semanticKnowledgeRepository == null || !semanticKnowledgeRepository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        semanticKnowledgeRepository.deleteById(id);
        auditLogService.record(AuditAction.AI_CACHE_DELETED, AuditTargetType.AI_CACHE,
                id, "Knowledge#" + id, "Xóa mục tri thức ngữ nghĩa #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "id", id));
    }

    @GetMapping("/api/admin/ai-cache/invalidations")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listRecentInvalidations() {
        if (invalidationRepository == null) {
            return ResponseEntity.ok(Map.of("items", List.of()));
        }
        List<Map<String, Object>> items = invalidationRepository.findTop50ByOrderByCreatedAtDesc().stream()
                .map(inv -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", inv.getId());
                    m.put("targetType", inv.getTargetType());
                    m.put("targetId", inv.getTargetId());
                    m.put("documentId", inv.getDocumentId());
                    m.put("reason", inv.getReason());
                    m.put("triggeredBy", inv.getTriggeredBy());
                    m.put("createdAt", inv.getCreatedAt() != null ? inv.getCreatedAt().toString() : null);
                    return m;
                }).toList();
        return ResponseEntity.ok(Map.of("items", items));
    }

    @GetMapping("/api/admin/ai-cache/memory-config")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> getMemory3Config() {
        if (memoryProperties == null) return ResponseEntity.ok(Map.of());
        return ResponseEntity.ok(toMemoryConfigMap());
    }

    @PostMapping("/api/admin/ai-cache/memory-config")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateMemory3Config(@RequestBody Map<String, Object> body) {
        if (memoryProperties == null) {
            return ResponseEntity.status(503).body(Map.of("ok", false));
        }
        if (body.get("semanticWeight") instanceof Number n) memoryProperties.setSemanticWeight(n.doubleValue());
        if (body.get("keywordWeight") instanceof Number n) memoryProperties.setKeywordWeight(n.doubleValue());
        if (body.get("contextWeight") instanceof Number n) memoryProperties.setContextWeight(n.doubleValue());
        if (body.get("qualityWeight") instanceof Number n) memoryProperties.setQualityWeight(n.doubleValue());
        if (body.get("recencyWeight") instanceof Number n) memoryProperties.setRecencyWeight(n.doubleValue());
        if (body.get("retrievalCandidates") instanceof Number n) memoryProperties.setRetrievalCandidates(n.intValue());
        if (body.get("rerankingCandidates") instanceof Number n) memoryProperties.setRerankingCandidates(n.intValue());
        if (body.get("finalMemories") instanceof Number n) memoryProperties.setFinalMemories(n.intValue());
        if (body.get("memoryTokenBudget") instanceof Number n) memoryProperties.setMemoryTokenBudget(n.intValue());
        if (body.get("semanticDirectThreshold") instanceof Number n) memoryProperties.setSemanticDirectThreshold(n.doubleValue());
        if (body.get("semanticReferenceThreshold") instanceof Number n) memoryProperties.setSemanticReferenceThreshold(n.doubleValue());
        if (body.get("negativeFeedbackFlagThreshold") instanceof Number n) memoryProperties.setNegativeFeedbackFlagThreshold(n.intValue());
        if (body.get("negativeFeedbackInvalidateThreshold") instanceof Number n) memoryProperties.setNegativeFeedbackInvalidateThreshold(n.intValue());
        if (body.get("scheduledConsolidationEnabled") instanceof Boolean b) memoryProperties.setScheduledConsolidationEnabled(b);

        auditLogService.record(AuditAction.AI_CACHE_CONFIG_UPDATED, AuditTargetType.AI_CACHE,
                null, "AI Memory 3.0 Config",
                "Cập nhật tham số AI Memory 3.0 (budget=" + memoryProperties.getMemoryTokenBudget()
                        + ", finalMemories=" + memoryProperties.getFinalMemories() + ")",
                AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "config", toMemoryConfigMap()));
    }

    private Map<String, Object> toMemoryConfigMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("semanticWeight", memoryProperties.getSemanticWeight());
        m.put("keywordWeight", memoryProperties.getKeywordWeight());
        m.put("contextWeight", memoryProperties.getContextWeight());
        m.put("qualityWeight", memoryProperties.getQualityWeight());
        m.put("recencyWeight", memoryProperties.getRecencyWeight());
        m.put("retrievalCandidates", memoryProperties.getRetrievalCandidates());
        m.put("rerankingCandidates", memoryProperties.getRerankingCandidates());
        m.put("finalMemories", memoryProperties.getFinalMemories());
        m.put("memoryTokenBudget", memoryProperties.getMemoryTokenBudget());
        m.put("semanticDirectThreshold", memoryProperties.getSemanticDirectThreshold());
        m.put("semanticReferenceThreshold", memoryProperties.getSemanticReferenceThreshold());
        m.put("negativeFeedbackFlagThreshold", memoryProperties.getNegativeFeedbackFlagThreshold());
        m.put("negativeFeedbackInvalidateThreshold", memoryProperties.getNegativeFeedbackInvalidateThreshold());
        m.put("scheduledConsolidationEnabled", memoryProperties.isScheduledConsolidationEnabled());
        return m;
    }

    private Map<String, Object> toKnowledgeDto(SemanticKnowledgeEntity k) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", k.getId());
        m.put("topic", k.getTopic());
        m.put("title", k.getTitle());
        m.put("content", k.getContent());
        m.put("keywords", k.getKeywords());
        m.put("accessScope", k.getAccessScope());
        m.put("verificationStatus", k.getVerificationStatus());
        m.put("qualityScore", Math.round(k.getQualityScore() * 100.0) / 100.0);
        m.put("positiveFeedbackCount", k.getPositiveFeedbackCount());
        m.put("negativeFeedbackCount", k.getNegativeFeedbackCount());
        m.put("accessCount", k.getAccessCount());
        m.put("expiresAt", k.getExpiresAt() != null ? k.getExpiresAt().toString() : null);
        m.put("updatedAt", k.getUpdatedAt() != null ? k.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> toSummaryRow(AiResponseCacheEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("originalQuestion", e.getOriginalQuestion());
        m.put("intent", e.getIntent());
        m.put("topic", e.getTopic() != null ? e.getTopic() : "Chung");
        m.put("language", e.getLanguage());
        m.put("accessScope", e.getAccessScope());
        m.put("responseSource", e.getResponseSource());
        m.put("hitCount", e.getHitCount());
        m.put("status", e.getStatus());
        m.put("adminApproved", e.isAdminApproved());
        m.put("estimatedInputTokens", e.getEstimatedInputTokens());
        m.put("estimatedOutputTokens", e.getEstimatedOutputTokens());
        m.put("createdAt", e.getCreatedAt() != null ? e.getCreatedAt().toString() : null);
        m.put("lastHitAt", e.getLastHitAt() != null ? e.getLastHitAt().toString() : null);
        m.put("expiresAt", e.getExpiresAt() != null ? e.getExpiresAt().toString() : null);
        return m;
    }

    /**
     * Local-First AI & Resource Telemetry endpoint for Admin AI Cost & Resource Dashboard.
     */
    @GetMapping("/api/admin/ai-cache/system-intelligence")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> systemIntelligence() {
        Map<String, Object> body = new LinkedHashMap<>();
        if (processingPolicyService != null) {
            body.put("telemetry", processingPolicyService.snapshot());
        }
        if (localEmbeddingProvider != null) {
            body.put("localEmbeddingModel", localEmbeddingProvider.health());
        }
        if (embeddingService != null) {
            Map<String, Object> indexInfo = new LinkedHashMap<>();
            indexInfo.put("activeProvider", embeddingService.activeProviderType());
            indexInfo.put("activeModel", embeddingService.activeModel());
            indexInfo.put("activeDimensions", embeddingService.activeDimensions());
            indexInfo.put("runtimeMode", embeddingService.mode());
            indexInfo.put("queryCacheSize", embeddingService.queryCacheSize());
            body.put("embeddingIndex", indexInfo);
        }
        if (pythonAiHealthService != null) {
            body.put("pythonAiService", pythonAiHealthService.snapshot(false));
        }
        body.put("costEstimationMethodology",
                "Chi phí API tránh được là ước tính dựa trên số lượt cache hit/xử lý cục bộ nhân đơn giá token tham chiếu cấu hình trong hệ thống, không phải hóa đơn đã xác nhận.");
        return ResponseEntity.ok(body);
    }

    /**
     * Admin-only runtime switch for system-wide AI Processing Mode (LOCAL / HYBRID / ADVANCED).
     */
    @PostMapping("/api/admin/ai-cache/processing-mode")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateProcessingMode(
            @RequestBody Map<String, String> payload,
            Authentication authentication
    ) {
        if (processingPolicyService == null) {
            return ResponseEntity.status(503).body(Map.of("error", "AiProcessingPolicyService unavailable"));
        }
        String rawMode = payload != null ? payload.get("mode") : null;
        if (rawMode == null || rawMode.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "mode is required (LOCAL, HYBRID, ADVANCED)"));
        }
        AiProcessingMode parsed;
        try {
            parsed = AiProcessingMode.valueOf(rawMode.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", "Invalid mode. Allowed: LOCAL, HYBRID, ADVANCED"));
        }
        String actor = authentication != null ? authentication.getName() : "admin";
        AiProcessingMode updated = processingPolicyService.updateMode(parsed, actor);
        auditLogService.record(AuditAction.AI_CACHE_VIEWED, AuditTargetType.AI_CACHE,
                null, "Chế độ xử lý AI", "Admin chuyển AI Processing Mode sang " + updated.name(), AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of(
                "processingMode", updated.name(),
                "updatedBy", actor,
                "telemetry", processingPolicyService.snapshot()
        ));
    }
}
