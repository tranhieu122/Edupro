package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.memory.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Per-user Personal Memory Management API (Section 15 of HRAM / EduRepo AI Memory 2.0).
 * User identity is ALWAYS resolved from @AuthenticationPrincipal CustomUserPrincipal —
 * never from request body or query params.
 */
@RestController
@RequestMapping("/api/assistant/memory")
public class UserMemoryController {

    private final MemoryConsolidationService consolidationService;
    private final AiMemoryIndexRepository memoryIndexRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.mentor.LearningProfileService learningProfileService;

    public UserMemoryController(
            MemoryConsolidationService consolidationService,
            AiMemoryIndexRepository memoryIndexRepository
    ) {
        this.consolidationService = consolidationService;
        this.memoryIndexRepository = memoryIndexRepository;
    }

    private long requireOwner(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để quản lý bộ nhớ cá nhân.");
        }
        return principal.getId();
    }

    @GetMapping("/profile")
    public ResponseEntity<Map<String, Object>> profile(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        UserMemorySettingsEntity settings = consolidationService.getSettings(userId);
        List<UserMemoryItemEntity> items = consolidationService.listActiveUserMemories(userId);
        List<MemorySummaryEntity> summaries = consolidationService.listUserSummaries(userId);
        long indexedCount = memoryIndexRepository.countByUserIdAndIndexingStatus(userId, AiMemoryIndexEntity.STATUS_INDEXED);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settings", Map.of(
                "longTermMemoryEnabled", settings.isLongTermMemoryEnabled(),
                "personalizationEnabled", settings.isPersonalizationEnabled(),
                "proactiveSuggestionsEnabled", settings.isProactiveSuggestionsEnabled(),
                "conversationHistoryEnabled", settings.isConversationHistoryEnabled()
        ));
        body.put("indexedConversationsCount", indexedCount);
        body.put("items", items.stream().map(this::toItemDto).toList());
        body.put("summaries", summaries.stream().map(this::toSummaryDto).toList());
        return ResponseEntity.ok(body);
    }

    @PatchMapping("/settings")
    public ResponseEntity<Map<String, Object>> updateSettings(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody Map<String, Object> body
    ) {
        long userId = requireOwner(principal);
        Map<String, Object> safeBody = body != null ? body : Map.of();
        Boolean longTerm = safeBody.get("longTermMemoryEnabled") instanceof Boolean b ? b : null;
        Boolean personalization = safeBody.get("personalizationEnabled") instanceof Boolean b ? b : null;
        Boolean conversationHistory = safeBody.get("conversationHistoryEnabled") instanceof Boolean b ? b : null;
        UserMemorySettingsEntity updated = consolidationService.updateSettings(userId, longTerm, personalization, conversationHistory);
        return ResponseEntity.ok(Map.of(
                "ok", true,
                "longTermMemoryEnabled", updated.isLongTermMemoryEnabled(),
                "personalizationEnabled", updated.isPersonalizationEnabled(),
                "conversationHistoryEnabled", updated.isConversationHistoryEnabled()
        ));
    }

    @PostMapping("/items")
    public ResponseEntity<Map<String, Object>> addItem(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody Map<String, String> body
    ) {
        long userId = requireOwner(principal);
        Map<String, String> safeBody = body != null ? body : Map.of();
        String content = safeBody.get("content");
        String category = safeBody.getOrDefault("category", UserMemoryItemEntity.CAT_LEARNING_GOAL);
        String key = safeBody.getOrDefault("memoryKey", "");
        MemoryLayer layer = MemoryLayer.parseOrDefault(safeBody.get("memoryLayer"), category);
        Integer expiresDays = null;
        if (safeBody.get("expiresInDays") != null && !safeBody.get("expiresInDays").isBlank()) {
            try {
                expiresDays = Integer.parseInt(safeBody.get("expiresInDays").trim());
            } catch (NumberFormatException ignored) {}
        }
        try {
            UserMemoryItemEntity created = consolidationService.upsertUserMemoryV4(
                    userId, key, category, layer, content, null, 1.0d, UserMemoryItemEntity.SRC_USER_CONFIRMED, expiresDays);
            return ResponseEntity.ok(Map.of("ok", true, "item", toItemDto(created)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }

    @PutMapping("/items/{id}")
    public ResponseEntity<Map<String, Object>> editItem(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id,
            @RequestBody Map<String, String> body
    ) {
        long userId = requireOwner(principal);
        Map<String, String> safeBody = body != null ? body : Map.of();
        try {
            Optional<UserMemoryItemEntity> updated = consolidationService.editUserMemory(
                    userId, id, safeBody.get("content"), safeBody.get("category"));
            if (updated.isEmpty()) return ResponseEntity.notFound().build();
            return ResponseEntity.ok(Map.of("ok", true, "item", toItemDto(updated.get())));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }

    @DeleteMapping("/items/{id}")
    public ResponseEntity<Map<String, Object>> deleteItem(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id
    ) {
        long userId = requireOwner(principal);
        boolean deleted = consolidationService.deleteUserMemoryItem(userId, id);
        if (!deleted) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("ok", true, "id", id));
    }

    @DeleteMapping("/all")
    public ResponseEntity<Map<String, Object>> deleteAll(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        if (learningProfileService != null) {
            learningProfileService.wipeConversationalMemoryPreservingRoadmaps(userId);
        } else {
            consolidationService.deleteAllUserMemory(userId);
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @DeleteMapping("/topics/{topic}")
    public ResponseEntity<Map<String, Object>> deleteByTopic(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable String topic
    ) {
        long userId = requireOwner(principal);
        try {
            Map<String, Integer> counts = consolidationService.deleteUserMemoryByTopic(userId, topic);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("ok", true);
            response.put("topic", topic);
            response.putAll(counts);
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "message", ex.getMessage()));
        }
    }

    @GetMapping("/relevant")
    public ResponseEntity<Map<String, Object>> relevantContext(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "5") int limit
    ) {
        long userId = requireOwner(principal);
        List<UserMemoryItemEntity> matches = consolidationService.selectRelevantCrossConversationMemories(
                userId, q, Math.min(10, Math.max(1, limit)));
        return ResponseEntity.ok(Map.of(
                "query", q,
                "count", matches.size(),
                "items", matches.stream().map(this::toItemDto).toList()
        ));
    }

    @PostMapping("/consolidate")
    public ResponseEntity<Map<String, Object>> consolidate(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        int count = consolidationService.consolidateUserMemories(userId);
        return ResponseEntity.ok(Map.of("ok", true, "summariesUpdated", count));
    }

    private Map<String, Object> toItemDto(UserMemoryItemEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("memoryKey", e.getMemoryKey());
        m.put("category", e.getCategory());
        m.put("memoryLayer", e.getMemoryLayer());
        m.put("content", e.getContent());
        m.put("sourceType", e.getSourceType());
        m.put("confidence", e.getConfidence());
        m.put("importanceScore", e.getImportanceScore());
        m.put("version", e.getVersion());
        m.put("conflictFlag", e.isConflictFlag());
        m.put("lastAccessedAt", e.getLastAccessedAt() != null ? e.getLastAccessedAt().toString() : null);
        m.put("expiresAt", e.getExpiresAt() != null ? e.getExpiresAt().toString() : null);
        m.put("updatedAt", e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> toSummaryDto(MemorySummaryEntity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("topic", e.getTopic());
        m.put("memoryKind", e.getMemoryKind());
        m.put("summaryText", e.getSummaryText());
        m.put("entities", e.getEntitiesJson());
        m.put("sourceMemoryCount", e.getSourceMemoryCount());
        m.put("version", e.getVersion());
        m.put("updatedAt", e.getUpdatedAt() != null ? e.getUpdatedAt().toString() : null);
        return m;
    }
}
