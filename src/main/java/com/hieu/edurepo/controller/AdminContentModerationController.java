package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.moderation.*;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Admin Content Moderation & Anti-Spam Dashboard (/admin/moderation) + Pre-Check API.
 */
@Controller
public class AdminContentModerationController {

    private final AdminModerationAnalyticsService analyticsService;
    private final ContentModerationService moderationService;
    private final ModerationPolicyService policyService;
    private final ModerationKeywordRepository keywordRepository;
    private final ModerationWhitelistRepository whitelistRepository;
    private final ModerationEventRepository eventRepository;
    private final UserRestrictionRepository restrictionRepository;
    private final UserViolationRepository violationRepository;
    private final UserViolationService violationService;
    private final DocumentReviewRepository reviewRepository;
    private final AuditLogService auditLogService;

    public AdminContentModerationController(
            AdminModerationAnalyticsService analyticsService,
            ContentModerationService moderationService,
            ModerationPolicyService policyService,
            ModerationKeywordRepository keywordRepository,
            ModerationWhitelistRepository whitelistRepository,
            ModerationEventRepository eventRepository,
            UserRestrictionRepository restrictionRepository,
            UserViolationRepository violationRepository,
            UserViolationService violationService,
            DocumentReviewRepository reviewRepository,
            AuditLogService auditLogService
    ) {
        this.analyticsService = analyticsService;
        this.moderationService = moderationService;
        this.policyService = policyService;
        this.keywordRepository = keywordRepository;
        this.whitelistRepository = whitelistRepository;
        this.eventRepository = eventRepository;
        this.restrictionRepository = restrictionRepository;
        this.violationRepository = violationRepository;
        this.violationService = violationService;
        this.reviewRepository = reviewRepository;
        this.auditLogService = auditLogService;
    }

    /** Client-side live UX pre-check (authenticated users, never exposes blacklist). */
    @PostMapping("/api/moderation/precheck")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> precheck(@RequestBody Map<String, String> body) {
        String rawText = body != null ? body.get("text") : null;
        String text = rawText != null ? rawText : "";
        String rawContentType = body != null ? body.get("contentType") : null;
        String contentType = (rawContentType == null || rawContentType.isBlank()) ? "REVIEW_COMMENT" : rawContentType;
        var res = moderationService.previewCheck(text, contentType);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decision", res.decision());
        out.put("allowed", res.isAllowed());
        out.put("message", res.userMessage() != null ? res.userMessage() : "");
        return ResponseEntity.ok(out);
    }

    @GetMapping("/admin/moderation")
    @PreAuthorize("hasRole('ADMIN')")
    public String page(Model model) {
        auditLogService.record(AuditAction.MODERATION_VIEWED, AuditTargetType.MODERATION,
                null, "Kiểm duyệt nội dung", "Mở bảng quản trị Kiểm duyệt nội dung & Chống spam", AuditResult.SUCCESS);
        model.addAttribute("pageTitle", "Kiểm duyệt nội dung");
        model.addAttribute("activeNav", "admin-moderation");
        return "admin/moderation";
    }

    @GetMapping("/api/admin/moderation/analytics")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> analytics(@RequestParam(defaultValue = "WEEK") String period) {
        return ResponseEntity.ok(analyticsService.buildAnalytics(period));
    }

    @GetMapping("/api/admin/moderation/reviews")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<List<Map<String, Object>>> listReviews(@RequestParam(required = false) String status) {
        List<DocumentReview> reviews = (status == null || status.isBlank())
                ? reviewRepository.findTop100ByOrderByCreatedAtDesc()
                : reviewRepository.findTop100ByModerationStatusIgnoreCaseOrderByCreatedAtDesc(status.trim());
        List<Map<String, Object>> rows = reviews.stream()
                .map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", r.getId());
                    m.put("documentId", r.getDocument() != null ? r.getDocument().getId() : null);
                    m.put("documentTitle", r.getDocument() != null ? r.getDocument().getTitle() : "");
                    m.put("userName", r.getUser() != null ? r.getUser().getFullName() : "");
                    m.put("rating", r.getRating());
                    m.put("comment", r.getComment() != null ? r.getComment() : "");
                    m.put("moderationStatus", r.getModerationStatus());
                    m.put("hidden", r.isHidden());
                    m.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
                    return m;
                }).toList();
        return ResponseEntity.ok(rows);
    }

    @PostMapping("/api/admin/moderation/reviews/{id}/action")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> moderateReviewAction(
            @PathVariable Long id,
            @RequestBody Map<String, String> body
    ) {
        Optional<DocumentReview> opt = reviewRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        DocumentReview r = opt.get();
        String rawAction = body != null ? body.get("action") : null;
        String action = (rawAction == null || rawAction.isBlank() ? "APPROVE" : rawAction.trim()).toUpperCase(Locale.ROOT);
        switch (action) {
            case "APPROVE", "RESTORE" -> {
                r.setModerationStatus("PUBLISHED");
                r.setHidden(false);
                r.setDeletedAt(null);
            }
            case "REJECT" -> {
                r.setModerationStatus("REJECTED");
                r.setHidden(true);
            }
            case "HIDE" -> {
                r.setModerationStatus("HIDDEN");
                r.setHidden(true);
            }
            case "DELETE" -> {
                r.setModerationStatus("DELETED");
                r.setHidden(true);
                r.setDeletedAt(LocalDateTime.now());
            }
            default -> { return ResponseEntity.badRequest().body(Map.of("ok", false)); }
        }
        reviewRepository.save(r);
        auditLogService.record(AuditAction.MODERATION_DECISION, AuditTargetType.MODERATION,
                id, "Review#" + id, "Admin thực hiện " + action + " cho đánh giá #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "id", id, "moderationStatus", r.getModerationStatus()));
    }

    @GetMapping("/api/admin/moderation/keywords")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listDictionaries() {
        return ResponseEntity.ok(Map.of(
                "keywords", keywordRepository.findAll(),
                "whitelist", whitelistRepository.findAll()
        ));
    }

    @PostMapping("/api/admin/moderation/keywords")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> addKeyword(@RequestBody Map<String, Object> body) {
        Object rawTerm = body != null ? body.get("term") : null;
        String term = rawTerm == null ? "" : rawTerm.toString().trim();
        if (term.isBlank()) return ResponseEntity.badRequest().body(Map.of("ok", false));
        Object rawCategory = body != null ? body.get("category") : null;
        String category = (rawCategory == null || rawCategory.toString().isBlank())
                ? "PROFANITY" : rawCategory.toString().trim();
        Object rawSeverity = body != null ? body.get("severity") : null;
        String severity = (rawSeverity == null || rawSeverity.toString().isBlank())
                ? "HIGH" : rawSeverity.toString().trim();
        boolean isRegex = body != null && Boolean.TRUE.equals(body.get("regex"));
        if (isRegex) {
            try {
                Pattern.compile(term);
            } catch (PatternSyntaxException ex) {
                return ResponseEntity.badRequest().body(Map.of(
                        "ok", false,
                        "error", "Biểu thức chính quy (regex) không hợp lệ: " + ex.getDescription()
                ));
            }
        }
        var saved = policyService.addKeyword(term, category, severity, isRegex);
        auditLogService.record(AuditAction.MODERATION_KEYWORD_UPDATED, AuditTargetType.MODERATION,
                saved.getId(), saved.getTerm(), "Thêm từ cấm: " + saved.getTerm(), AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "keyword", saved));
    }

    @DeleteMapping("/api/admin/moderation/keywords/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deleteKeyword(@PathVariable Long id) {
        boolean ok = policyService.deleteKeyword(id);
        if (!ok) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.MODERATION_KEYWORD_UPDATED, AuditTargetType.MODERATION,
                id, "Keyword#" + id, "Xóa từ cấm #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/admin/moderation/whitelist")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> addWhitelist(@RequestBody Map<String, String> body) {
        String rawTerm = body != null ? body.get("term") : null;
        String term = rawTerm == null ? "" : rawTerm.trim();
        if (term.isBlank()) return ResponseEntity.badRequest().body(Map.of("ok", false));
        String rawNote = body != null ? body.get("domainNote") : null;
        String domainNote = (rawNote == null || rawNote.isBlank()) ? "Học thuật" : rawNote.trim();
        var saved = policyService.addWhitelist(term, domainNote);
        auditLogService.record(AuditAction.MODERATION_KEYWORD_UPDATED, AuditTargetType.MODERATION,
                saved.getId(), saved.getTerm(), "Thêm từ ngoại lệ: " + saved.getTerm(), AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "item", saved));
    }

    @DeleteMapping("/api/admin/moderation/whitelist/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deleteWhitelist(@PathVariable Long id) {
        boolean ok = policyService.deleteWhitelist(id);
        if (!ok) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.MODERATION_KEYWORD_UPDATED, AuditTargetType.MODERATION,
                id, "Whitelist#" + id, "Xóa từ ngoại lệ #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @GetMapping("/api/admin/moderation/restrictions")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listRestrictions() {
        return ResponseEntity.ok(Map.of(
                "restrictions", restrictionRepository.findByActiveTrueAndRestrictedUntilAfterOrderByRestrictedUntilDesc(LocalDateTime.now()),
                "violations", violationRepository.findTop50ByOrderByViolationCountDescUpdatedAtDesc()
        ));
    }

    @PostMapping("/api/admin/moderation/restrictions/{id}/lift")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> liftRestriction(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserPrincipal admin
    ) {
        Long adminId = admin != null ? admin.getId() : null;
        boolean ok = violationService.liftRestriction(id, adminId);
        if (!ok) return ResponseEntity.notFound().build();
        auditLogService.record(AuditAction.MODERATION_RESTRICTION_UPDATED, AuditTargetType.MODERATION,
                id, "Restriction#" + id, "Admin mở khóa hạn chế #" + id, AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @PostMapping("/api/admin/moderation/policies")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updatePolicies(@RequestBody Map<String, String> updates) {
        policyService.updatePolicies(updates);
        auditLogService.record(AuditAction.MODERATION_POLICY_UPDATED, AuditTargetType.MODERATION,
                null, "Moderation Policies", "Cập nhật giới hạn tần suất và ngưỡng kiểm duyệt", AuditResult.SUCCESS);
        return ResponseEntity.ok(Map.of("ok", true, "policies", policyService.getAllPolicies()));
    }

    @GetMapping("/api/admin/moderation/events")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> listEvents(
            @RequestParam(required = false) String contentType,
            @RequestParam(required = false) String decision,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page
    ) {
        var res = eventRepository.searchEvents(contentType, decision, keyword, PageRequest.of(Math.max(0, page), 20));
        return ResponseEntity.ok(Map.of(
                "items", res.getContent(),
                "page", res.getNumber(),
                "totalPages", res.getTotalPages(),
                "totalElements", res.getTotalElements()
        ));
    }
}
