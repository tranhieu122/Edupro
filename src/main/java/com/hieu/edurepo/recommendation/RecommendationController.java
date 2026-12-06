package com.hieu.edurepo.recommendation;

import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * REST API for EduRepo V2.0 Intelligent Recommendation Engine (Phase 13).
 * Respects user personalization opt-out and handles cold-start gracefully.
 */
@RestController
@RequestMapping("/api/recommendations")
public class RecommendationController {

    private final IntelligentRecommendationService recommendationService;

    public RecommendationController(IntelligentRecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    @GetMapping("/documents")
    public ResponseEntity<IntelligentRecommendationService.RecommendationResponse> recommendDocuments(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestParam(defaultValue = "6") int limit
    ) {
        Long userId = principal != null ? principal.getId() : null;
        return ResponseEntity.ok(recommendationService.recommendForUser(userId, limit));
    }

    @GetMapping("/similar/{documentId}")
    public ResponseEntity<Map<String, Object>> similarDocuments(
            @PathVariable long documentId,
            @RequestParam(defaultValue = "4") int limit
    ) {
        var items = recommendationService.similarDocuments(documentId, limit);
        return ResponseEntity.ok(Map.of(
                "documentId", documentId,
                "count", items.size(),
                "items", items
        ));
    }
}
