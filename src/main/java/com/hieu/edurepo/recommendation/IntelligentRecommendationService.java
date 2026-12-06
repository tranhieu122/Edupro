package com.hieu.edurepo.recommendation;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.mentor.repository.UserLearningProfileRepository;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Intelligent Document Recommendation Engine (Phase 13).
 * Combines learning profile (major, career goal, focus topic), saved bookmarks,
 * viewed history, content similarity, anti-manipulation log-capped popularity,
 * cold-start diversity, explainable Vietnamese reasons, and user personalization opt-out.
 */
@Service
@Transactional(readOnly = true)
public class IntelligentRecommendationService {

    public record DocumentRecommendation(
            Long documentId,
            String title,
            String categoryName,
            String authorName,
            String fileType,
            double score,
            String strategy,
            String reason
    ) {}

    public record RecommendationResponse(
            boolean personalized,
            boolean personalizationOptedOut,
            String strategy,
            List<DocumentRecommendation> items
    ) {}

    private final DocumentRepository documentRepository;
    private final BookmarkRepository bookmarkRepository;
    private final DocumentViewHistoryRepository viewHistoryRepository;
    @Autowired(required = false)
    private UserLearningProfileRepository learningProfileRepository;
    @Autowired(required = false)
    private MemoryConsolidationService memoryConsolidationService;
    @Autowired(required = false)
    private LocalEmbeddingService localEmbeddingService;

    public IntelligentRecommendationService(
            DocumentRepository documentRepository,
            BookmarkRepository bookmarkRepository,
            DocumentViewHistoryRepository viewHistoryRepository
    ) {
        this.documentRepository = documentRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.viewHistoryRepository = viewHistoryRepository;
    }

    public RecommendationResponse recommendForUser(Long userId, int limit) {
        int safeLimit = Math.max(1, Math.min(20, limit));
        List<Document> published = documentRepository.findByStatus(DocumentStatus.PUBLISHED);
        if (published.isEmpty()) {
            return new RecommendationResponse(false, false, "EMPTY", List.of());
        }

        boolean optedOut = userId != null && memoryConsolidationService != null
                && !memoryConsolidationService.isPersonalizationEnabled(userId);
        if (userId == null || optedOut) {
            return new RecommendationResponse(
                    false, optedOut, "COLD_START_DIVERSE",
                    coldStartDiverse(published, safeLimit,
                            optedOut ? "Cá nhân hóa đang tắt — gợi ý đa dạng các lĩnh vực nổi bật trong kho học liệu."
                                    : "Gợi ý khởi đầu đa lĩnh vực dành cho người học mới trên EduRepo.")
            );
        }

        UserLearningProfileEntity profile = learningProfileRepository != null
                ? learningProfileRepository.findById(userId).orElse(null)
                : null;
        List<Bookmark> bookmarks = bookmarkRepository.findDetailedByUserId(userId);
        List<DocumentViewHistory> views = viewHistoryRepository.findTop5ByUserIdOrderByViewedAtDesc(userId);

        Set<Long> seenDocIds = new HashSet<>();
        Map<Long, Integer> preferredCategoryWeights = new HashMap<>();
        Set<String> profileTokens = new LinkedHashSet<>();

        for (Bookmark b : bookmarks) {
            if (b.getDocument() == null) continue;
            seenDocIds.add(b.getDocument().getId());
            if (b.getDocument().getCategory() != null) {
                preferredCategoryWeights.merge(b.getDocument().getCategory().getId(), 3, Integer::sum);
            }
            profileTokens.addAll(tokenize(b.getDocument().getTitle() + " " + safe(b.getDocument().getKeywords())));
        }
        for (DocumentViewHistory v : views) {
            if (v.getDocument() == null) continue;
            if (v.getDocument().getCategory() != null) {
                preferredCategoryWeights.merge(v.getDocument().getCategory().getId(), 2, Integer::sum);
            }
            profileTokens.addAll(tokenize(v.getDocument().getTitle() + " " + safe(v.getDocument().getKeywords())));
        }

        String profileMajor = profile != null ? safe(profile.getMajor()) : "";
        String profileGoal = profile != null ? safe(profile.getCareerGoal()) : "";
        String profileFocus = profile != null ? safe(profile.getCurrentFocusTopic()) : "";
        profileTokens.addAll(tokenize(profileMajor + " " + profileGoal + " " + profileFocus));

        boolean hasPersonalSignals = !preferredCategoryWeights.isEmpty() || !profileTokens.isEmpty();
        if (!hasPersonalSignals) {
            return new RecommendationResponse(
                    false, false, "COLD_START_DIVERSE",
                    coldStartDiverse(published, safeLimit,
                            "Chưa đủ lịch sử học tập — gợi ý học liệu đa lĩnh vực để bạn bắt đầu khám phá.")
            );
        }

        LocalDateTime now = LocalDateTime.now();
        String profileText = String.join(" ", profileTokens);
        float[] profileVec = (localEmbeddingService != null && !profileText.isBlank())
                ? localEmbeddingService.embed(profileText)
                : null;
        List<DocumentRecommendation> scored = new ArrayList<>();
        for (Document doc : published) {
            if (seenDocIds.contains(doc.getId())) continue; // do not re-recommend already bookmarked docs

            String docText = doc.getTitle() + " " + safe(doc.getKeywords())
                    + " " + safe(doc.getSummary()) + " " + (doc.getCategory() != null ? safe(doc.getCategory().getName()) : "");
            Set<String> docTokens = tokenize(docText);

            double contentOverlap = jaccardOverlap(profileTokens, docTokens);
            double localSemantic = (profileVec != null && localEmbeddingService != null)
                    ? Math.max(0.0, localEmbeddingService.cosineSimilarity(profileVec, localEmbeddingService.embed(docText)))
                    : 0.0;
            double contentScore = Math.min(0.50, (contentOverlap * 0.9) + (localSemantic * 0.35));

            double categoryScore = 0.0;
            if (doc.getCategory() != null && preferredCategoryWeights.containsKey(doc.getCategory().getId())) {
                int w = preferredCategoryWeights.get(doc.getCategory().getId());
                categoryScore = Math.min(0.25, 0.12 + (w * 0.04));
            }

            // Anti-manipulation: logarithmic cap ensures raw view/download spikes never dominate content fit
            double validatedPopularity = Math.min(0.15, Math.log1p(Math.max(0, doc.getViewCount()) + Math.max(0, doc.getDownloadCount()) * 2.0) / 18.0);
            double freshness = freshnessScore(doc.getPublishedAt() != null ? doc.getPublishedAt() : doc.getUpdatedAt(), now);

            double total = Math.round((contentScore + categoryScore + validatedPopularity + freshness) * 1000.0) / 1000.0;
            String strategy = contentScore >= 0.18 ? "LEARNING_PATH" : (categoryScore > 0 ? "PERSONALIZED" : "TRENDING_DIVERSE");
            String reason = buildReason(doc, contentScore, categoryScore, profileMajor, profileGoal, profileFocus);

            scored.add(new DocumentRecommendation(
                    doc.getId(),
                    doc.getTitle(),
                    doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại",
                    doc.getAuthorName(),
                    doc.getFileType(),
                    total,
                    strategy,
                    reason
            ));
        }

        scored.sort(Comparator.comparingDouble(DocumentRecommendation::score).reversed());
        return new RecommendationResponse(true, false, "PERSONALIZED_HYBRID",
                scored.stream().limit(safeLimit).toList());
    }

    public List<DocumentRecommendation> similarDocuments(long documentId, int limit) {
        int safeLimit = Math.max(1, Math.min(12, limit));
        Document anchor = documentRepository.findById(documentId)
                .filter(d -> d.getStatus() == DocumentStatus.PUBLISHED)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài liệu đã công bố."));

        Set<String> anchorTokens = tokenize(anchor.getTitle() + " " + safe(anchor.getKeywords()) + " " + safe(anchor.getSummary()));
        Long anchorCatId = anchor.getCategory() != null ? anchor.getCategory().getId() : null;

        List<Document> candidates = documentRepository.findByStatus(DocumentStatus.PUBLISHED);
        List<DocumentRecommendation> results = new ArrayList<>();
        for (Document doc : candidates) {
            if (Objects.equals(doc.getId(), anchor.getId())) continue;
            Set<String> docTokens = tokenize(doc.getTitle() + " " + safe(doc.getKeywords()) + " " + safe(doc.getSummary()));
            double overlap = jaccardOverlap(anchorTokens, docTokens);
            boolean sameCategory = anchorCatId != null && doc.getCategory() != null && anchorCatId.equals(doc.getCategory().getId());
            boolean sameLevel = anchor.getEducationLevel() != null && anchor.getEducationLevel() == doc.getEducationLevel();

            double score = (overlap * 0.65) + (sameCategory ? 0.25 : 0.0) + (sameLevel ? 0.10 : 0.0);
            if (score <= 0.05) continue;

            String reason = sameCategory && overlap >= 0.15
                    ? "Cùng chuyên ngành và có nhiều chủ đề tương đồng với tài liệu bạn đang xem."
                    : (sameCategory ? "Cùng danh mục chuyên ngành với tài liệu hiện tại."
                    : "Có từ khóa và nội dung liên quan trực tiếp đến tài liệu đang xem.");

            results.add(new DocumentRecommendation(
                    doc.getId(),
                    doc.getTitle(),
                    doc.getCategory() != null ? doc.getCategory().getName() : "Chưa phân loại",
                    doc.getAuthorName(),
                    doc.getFileType(),
                    Math.round(score * 1000.0) / 1000.0,
                    "SIMILAR_CONTENT",
                    reason
            ));
        }

        results.sort(Comparator.comparingDouble(DocumentRecommendation::score).reversed());
        return results.stream().limit(safeLimit).toList();
    }

    private List<DocumentRecommendation> coldStartDiverse(List<Document> published, int limit, String baseReason) {
        LocalDateTime now = LocalDateTime.now();
        // Sort by balanced quality/freshness + log-capped popularity, then pick across distinct categories first
        List<Document> sorted = published.stream()
                .sorted(Comparator.comparingDouble((Document d) -> {
                    double pop = Math.min(0.45, Math.log1p(Math.max(0, d.getViewCount()) + Math.max(0, d.getDownloadCount()) * 2.0) / 12.0);
                    double fresh = freshnessScore(d.getPublishedAt() != null ? d.getPublishedAt() : d.getUpdatedAt(), now);
                    return pop + fresh;
                }).reversed())
                .toList();

        List<DocumentRecommendation> diverse = new ArrayList<>();
        Set<Long> pickedIds = new HashSet<>();
        Set<String> seenCats = new HashSet<>();

        for (Document doc : sorted) {
            if (diverse.size() >= limit) break;
            String cat = doc.getCategory() != null ? doc.getCategory().getName() : "Khác";
            if (seenCats.add(cat)) {
                pickedIds.add(doc.getId());
                diverse.add(new DocumentRecommendation(
                        doc.getId(), doc.getTitle(), cat, doc.getAuthorName(), doc.getFileType(),
                        0.75, "COLD_START_DIVERSE", baseReason
                ));
            }
        }
        for (Document doc : sorted) {
            if (diverse.size() >= limit) break;
            if (pickedIds.add(doc.getId())) {
                String cat = doc.getCategory() != null ? doc.getCategory().getName() : "Khác";
                diverse.add(new DocumentRecommendation(
                        doc.getId(), doc.getTitle(), cat, doc.getAuthorName(), doc.getFileType(),
                        0.65, "COLD_START_DIVERSE", baseReason
                ));
            }
        }
        return diverse;
    }

    private String buildReason(Document doc, double contentScore, double categoryScore,
                               String major, String goal, String focus) {
        if (contentScore >= 0.18 && !goal.isBlank()) {
            return "Phù hợp với mục tiêu \"" + goal + "\" và các chủ đề bạn đang quan tâm.";
        }
        if (contentScore >= 0.18 && !focus.isBlank()) {
            return "Liên quan trực tiếp đến chủ đề \"" + focus + "\" bạn đang học.";
        }
        if (categoryScore > 0 && doc.getCategory() != null) {
            return "Cùng lĩnh vực \"" + doc.getCategory().getName() + "\" với học liệu bạn đã xem/lưu gần đây.";
        }
        if (!major.isBlank()) {
            return "Đề xuất mở rộng kiến thức cho ngành " + major + ".";
        }
        return "Học liệu được đánh giá tích cực và cập nhật trong kho EduRepo.";
    }

    private double freshnessScore(LocalDateTime ts, LocalDateTime now) {
        if (ts == null) return 0.04;
        long days = Math.max(0, Duration.between(ts, now).toDays());
        return 0.10 / (1.0 + (days / 120.0));
    }

    private double jaccardOverlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        long inter = a.stream().filter(b::contains).count();
        if (inter == 0) return 0.0;
        return (double) inter / Math.min(12, Math.max(1, b.size()));
    }

    private Set<String> tokenize(String raw) {
        if (raw == null || raw.isBlank()) return Set.of();
        String nfd = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        String folded = nfd.replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .replace('đ', 'd')
                .replaceAll("[^a-z0-9\\s]", " ");
        return Arrays.stream(folded.split("\\s+"))
                .filter(t -> t.length() >= 3)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private String safe(String s) {
        return s == null ? "" : s;
    }
}
