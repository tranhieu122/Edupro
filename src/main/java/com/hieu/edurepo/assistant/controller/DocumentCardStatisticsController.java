package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Read-only statistics for published document cards in saved assistant answers. */
@RestController
public class DocumentCardStatisticsController {
    public record Statistics(long viewCount, long downloadCount, Double averageRating, long ratingCount) {}

    private final DocumentRepository documents;
    private final DocumentReviewRepository reviews;

    public DocumentCardStatisticsController(DocumentRepository documents, DocumentReviewRepository reviews) {
        this.documents = documents;
        this.reviews = reviews;
    }

    @GetMapping("/api/assistant/document-card-stats")
    public ResponseEntity<Map<Long, Statistics>> statistics(@RequestParam List<Long> ids) {
        List<Long> selected = ids.stream().filter(Objects::nonNull).filter(id -> id > 0).distinct().toList();
        if (ids.isEmpty() || ids.size() > 20 || selected.size() != ids.size()) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).body(Map.of());
        }
        List<Document> published = documents.findAllById(selected).stream()
                .filter(document -> document.getStatus() == DocumentStatus.PUBLISHED).toList();
        if (published.isEmpty()) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of());
        Map<Long, DocumentRatingSummary> ratings = reviews.findVisibleRatingSummaries(
                        published.stream().map(Document::getId).toList()).stream()
                .collect(Collectors.toMap(DocumentRatingSummary::documentId, summary -> summary));
        Map<Long, Statistics> result = published.stream().collect(Collectors.toMap(Document::getId, document -> {
            DocumentRatingSummary rating = ratings.get(document.getId());
            return new Statistics(document.getViewCount(), document.getDownloadCount(),
                    rating == null ? null : rating.averageRating(), rating == null ? 0 : rating.reviewCount());
        }));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
