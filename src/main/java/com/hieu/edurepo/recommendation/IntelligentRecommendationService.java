package com.hieu.edurepo.recommendation;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.mentor.repository.UserLearningProfileRepository;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentDownloadHistory;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CareerTrack;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.DocumentDownloadHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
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
    private UserRepository userRepository;
    @Autowired(required = false)
    private DocumentDownloadHistoryRepository downloadHistoryRepository;
    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;
    @Autowired(required = false)
    private MemoryConsolidationService memoryConsolidationService;
    @Autowired(required = false)
    private LocalEmbeddingService localEmbeddingService;

    private static final int MAX_DOC_CACHE_ENTRIES = 2000;
    private final Map<String, Set<String>> docTokenCache = new ConcurrentHashMap<>();
    private final Map<String, float[]> docEmbeddingCache = new ConcurrentHashMap<>();

    private Set<String> cachedTokens(Long docId, String docText) {
        if (docText == null || docText.isBlank()) return Set.of();
        String key = (docId != null ? docId : 0L) + ":" + docText.length() + ":" + docText.hashCode();
        if (docTokenCache.size() > MAX_DOC_CACHE_ENTRIES) {
            docTokenCache.clear();
        }
        return docTokenCache.computeIfAbsent(key, k -> tokenize(docText));
    }

    private float[] cachedEmbedding(Long docId, String docText) {
        if (localEmbeddingService == null || docText == null || docText.isBlank()) return null;
        String key = (docId != null ? docId : 0L) + ":" + docText.length() + ":" + docText.hashCode();
        if (docEmbeddingCache.size() > MAX_DOC_CACHE_ENTRIES) {
            docEmbeddingCache.clear();
        }
        return docEmbeddingCache.computeIfAbsent(key, k -> localEmbeddingService.embed(docText));
    }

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

        User user = userRepository != null ? userRepository.findById(userId).orElse(null) : null;
        String careerTrackCode = user != null ? safe(user.getCareerTrack()).trim() : "";
        String careerTrackLabel = CareerTrack.labelOf(careerTrackCode);
        if ("OTHER".equalsIgnoreCase(careerTrackCode)) {
            careerTrackCode = "";
            careerTrackLabel = "";
        }

        UserLearningProfileEntity profile = learningProfileRepository != null
                ? learningProfileRepository.findById(userId).orElse(null)
                : null;
        List<Bookmark> bookmarks = bookmarkRepository.findDetailedByUserId(userId);
        List<DocumentViewHistory> views = viewHistoryRepository.findTop5ByUserIdOrderByViewedAtDesc(userId);
        List<DocumentDownloadHistory> downloads = downloadHistoryRepository != null
                ? downloadHistoryRepository.findTop5ByUserIdOrderByDownloadedAtDesc(userId)
                : List.of();
        List<String> recentChatQuestions = loadRecentChatQuestions(userId);

        Set<Long> seenDocIds = new HashSet<>();
        Map<Long, Integer> preferredCategoryWeights = new HashMap<>();
        Set<String> careerTrackTokens = !careerTrackCode.isBlank()
                ? tokenize(careerTrackLabel + " " + careerTrackKeywords(careerTrackCode))
                : Set.of();
        Set<String> chatTokens = new LinkedHashSet<>();
        for (String q : recentChatQuestions) {
            chatTokens.addAll(tokenize(q));
        }
        Set<String> historyTokens = new LinkedHashSet<>();

        for (Bookmark b : bookmarks) {
            if (b.getDocument() == null) continue;
            seenDocIds.add(b.getDocument().getId());
            if (b.getDocument().getCategory() != null) {
                preferredCategoryWeights.merge(b.getDocument().getCategory().getId(), 3, Integer::sum);
            }
            historyTokens.addAll(tokenize(b.getDocument().getTitle() + " " + safe(b.getDocument().getKeywords())));
        }
        for (DocumentViewHistory v : views) {
            if (v.getDocument() == null) continue;
            if (v.getDocument().getCategory() != null) {
                preferredCategoryWeights.merge(v.getDocument().getCategory().getId(), 2, Integer::sum);
            }
            historyTokens.addAll(tokenize(v.getDocument().getTitle() + " " + safe(v.getDocument().getKeywords())));
        }
        for (DocumentDownloadHistory d : downloads) {
            if (d.getDocument() == null) continue;
            if (d.getDocument().getCategory() != null) {
                preferredCategoryWeights.merge(d.getDocument().getCategory().getId(), 3, Integer::sum);
            }
            historyTokens.addAll(tokenize(d.getDocument().getTitle() + " " + safe(d.getDocument().getKeywords())));
        }

        String profileMajor = profile != null ? safe(profile.getMajor()) : "";
        String profileGoal = profile != null ? safe(profile.getCareerGoal()) : "";
        String profileFocus = profile != null ? safe(profile.getCurrentFocusTopic()) : "";
        // If user explicitly chose a careerTrack in Profile, do NOT let a stale learning-profile focus override it
        Set<String> focusTokens = (careerTrackCode.isBlank() && !profileFocus.isBlank())
                ? tokenize(profileFocus)
                : Set.of();
        Set<String> goalTokens = (careerTrackCode.isBlank() && !profileGoal.isBlank())
                ? tokenize(profileGoal)
                : Set.of();

        Set<String> combinedSemanticTokens = new LinkedHashSet<>();
        combinedSemanticTokens.addAll(careerTrackTokens);
        combinedSemanticTokens.addAll(chatTokens);
        combinedSemanticTokens.addAll(historyTokens);
        if (careerTrackCode.isBlank()) {
            combinedSemanticTokens.addAll(focusTokens);
            combinedSemanticTokens.addAll(goalTokens);
            combinedSemanticTokens.addAll(tokenize(profileMajor));
        }

        boolean hasPersonalSignals = !careerTrackTokens.isEmpty()
                || !chatTokens.isEmpty()
                || !historyTokens.isEmpty()
                || !preferredCategoryWeights.isEmpty()
                || !focusTokens.isEmpty()
                || !goalTokens.isEmpty();
        if (!hasPersonalSignals) {
            return new RecommendationResponse(
                    false, false, "COLD_START_DIVERSE",
                    coldStartDiverse(published, safeLimit,
                            "Chưa đủ lịch sử học tập — gợi ý học liệu đa lĩnh vực để bạn bắt đầu khám phá.")
            );
        }

        LocalDateTime now = LocalDateTime.now();
        String semanticProfileText = String.join(" ", combinedSemanticTokens);
        float[] profileVec = (localEmbeddingService != null && !semanticProfileText.isBlank())
                ? localEmbeddingService.embed(semanticProfileText)
                : null;
        List<DocumentRecommendation> scored = new ArrayList<>();
        for (Document doc : published) {
            if (seenDocIds.contains(doc.getId())) continue; // do not re-recommend already bookmarked docs

            String docText = doc.getTitle() + " " + safe(doc.getKeywords())
                    + " " + safe(doc.getSummary()) + " " + (doc.getCategory() != null ? safe(doc.getCategory().getName()) : "");
            Set<String> docTokens = cachedTokens(doc.getId(), docText);

            // Compute each signal independently so explanations are 100% truthful
            double careerTrackScore = careerTrackTokens.isEmpty() ? 0.0
                    : Math.min(0.46, tokenMatchScore(careerTrackTokens, docTokens) * 1.15);
            double chatScore = chatTokens.isEmpty() ? 0.0
                    : Math.min(0.38, tokenMatchScore(chatTokens, docTokens) * (careerTrackTokens.isEmpty() ? 1.15 : 0.75));
            double historyScore = historyTokens.isEmpty() ? 0.0
                    : Math.min(0.32, tokenMatchScore(historyTokens, docTokens) * (careerTrackTokens.isEmpty() ? 1.0 : 0.65));
            double focusScore = focusTokens.isEmpty() ? 0.0
                    : Math.min(0.24, tokenMatchScore(focusTokens, docTokens) * 0.9);
            double goalScore = goalTokens.isEmpty() ? 0.0
                    : Math.min(0.24, tokenMatchScore(goalTokens, docTokens) * 0.9);

            float[] docVec = (profileVec != null && localEmbeddingService != null)
                    ? cachedEmbedding(doc.getId(), docText)
                    : null;
            double localSemantic = (profileVec != null && docVec != null && localEmbeddingService != null)
                    ? Math.max(0.0, localEmbeddingService.cosineSimilarity(profileVec, docVec)) * 0.14
                    : 0.0;

            double categoryScore = 0.0;
            if (doc.getCategory() != null && preferredCategoryWeights.containsKey(doc.getCategory().getId())) {
                int w = preferredCategoryWeights.get(doc.getCategory().getId());
                categoryScore = Math.min(0.18, 0.08 + (w * 0.03));
            }

            // Anti-manipulation: logarithmic cap ensures raw view/download spikes never dominate content fit
            double validatedPopularity = Math.min(0.12, Math.log1p(Math.max(0, doc.getViewCount()) + Math.max(0, doc.getDownloadCount()) * 2.0) / 20.0);
            double freshness = freshnessScore(doc.getPublishedAt() != null ? doc.getPublishedAt() : doc.getUpdatedAt(), now);

            double bestContentSignal = Math.max(Math.max(careerTrackScore, chatScore), Math.max(historyScore, Math.max(focusScore, goalScore)));
            double total = Math.round((careerTrackScore + chatScore + historyScore + focusScore + goalScore + localSemantic + categoryScore + validatedPopularity + freshness) * 1000.0) / 1000.0;
            String strategy = careerTrackScore >= 0.08 ? "CAREER_TRACK"
                    : (chatScore >= 0.08 ? "CHATBOT_INTEREST"
                    : (bestContentSignal >= 0.08 ? "LEARNING_PATH"
                    : (categoryScore > 0 ? "PERSONALIZED" : "TRENDING_DIVERSE")));
            String reason = buildReason(doc, careerTrackLabel, careerTrackScore, chatScore, historyScore,
                    focusScore, goalScore, categoryScore, profileMajor, profileGoal, profileFocus);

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

    private String buildReason(Document doc,
                               String careerTrackLabel,
                               double careerTrackScore,
                               double chatScore,
                               double historyScore,
                               double focusScore,
                               double goalScore,
                               double categoryScore,
                               String major,
                               String goal,
                               String focus) {
        if (!careerTrackLabel.isBlank() && careerTrackScore >= 0.08) {
            return "Phù hợp với định hướng \"" + careerTrackLabel + "\" bạn đã chọn trong hồ sơ.";
        }
        if (chatScore >= 0.08 && chatScore >= historyScore) {
            return "Liên quan trực tiếp đến các câu hỏi gần đây của bạn với Trợ lý AI.";
        }
        if (historyScore >= 0.08) {
            return "Tương đồng với các học liệu bạn tìm kiếm, xem và tải nhiều gần đây.";
        }
        if (goalScore >= 0.08 && !goal.isBlank()) {
            return "Phù hợp với mục tiêu \"" + goal + "\" và các chủ đề bạn đang quan tâm.";
        }
        if (focusScore >= 0.08 && !focus.isBlank()) {
            return "Liên quan trực tiếp đến chủ đề \"" + focus + "\" bạn đang học.";
        }
        if (categoryScore > 0 && doc.getCategory() != null) {
            return "Cùng lĩnh vực \"" + doc.getCategory().getName() + "\" với học liệu bạn đã xem gần đây.";
        }
        if (!careerTrackLabel.isBlank()) {
            return "Học liệu nền tảng bổ trợ cho định hướng " + careerTrackLabel + ".";
        }
        if (!major.isBlank()) {
            return "Đề xuất mở rộng kiến thức cho ngành " + major + ".";
        }
        return "Học liệu được đánh giá tích cực và cập nhật trong kho EduRepo.";
    }

    private List<String> loadRecentChatQuestions(Long userId) {
        if (jdbcTemplate == null || userId == null) return List.of();
        try {
            return jdbcTemplate.query(
                    "SELECT m.content FROM assistant_messages m "
                            + "JOIN assistant_sessions s ON s.id = m.session_id "
                            + "WHERE s.owner_id = ? AND m.role = 'USER' AND m.content IS NOT NULL "
                            + "ORDER BY s.updated_at DESC, m.sequence_number DESC LIMIT 12",
                    (rs, rowNum) -> rs.getString(1),
                    userId
            );
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private String careerTrackKeywords(String careerTrackCode) {
        if (careerTrackCode == null) return "";
        return switch (careerTrackCode.trim().toUpperCase(Locale.ROOT)) {
            case "BACKEND_DEVELOPER" -> "backend java spring boot sql mysql postgresql database rest api server microservices architecture php laravel nodejs docker web";
            case "FRONTEND_DEVELOPER" -> "frontend html css javascript typescript react vue angular web interface responsive";
            case "FULLSTACK_DEVELOPER" -> "fullstack web java spring javascript html css sql database api backend frontend laravel php";
            case "AI_ENGINEER" -> "ai artificial intelligence machine learning deep learning neural network python llm nlp rag tri tue nhan tao hoc may";
            case "JAVA_ENGINEER" -> "java spring boot jvm oop hibernate jpa data structures algorithms backend";
            case "QA_TESTER" -> "testing qa software quality automation selenium junit bug verification kiem thu phan mem";
            case "PROMPT_ENGINEER" -> "prompt llm ai generative language model nlp rag";
            case "DATA_ENGINEER" -> "data engineering sql database etl python spark pipeline warehouse du lieu";
            case "DATA_SCIENTIST" -> "data science python statistics numpy pandas scipy machine learning analytics khoa hoc du lieu";
            case "DEVOPS_ENGINEER" -> "devops linux docker kubernetes cloud ci cd server network system he dieu hanh mang";
            case "MOBILE_DEVELOPER" -> "mobile android ios flutter kotlin swift react native di dong";
            case "CYBERSECURITY_ENGINEER" -> "security cybersecurity network an toan mang bao mat cryptography firewall";
            case "CLOUD_ENGINEER" -> "cloud aws azure gcp docker kubernetes distributed system microservices dien toan dam may";
            case "UI_UX_DESIGNER" -> "ui ux design interface prototype wireframe usability web thiet ke giao dien";
            default -> "";
        };
    }

    private double tokenMatchScore(Set<String> signalTokens, Set<String> docTokens) {
        if (signalTokens.isEmpty() || docTokens.isEmpty()) return 0.0;
        long hits = signalTokens.stream().filter(docTokens::contains).count();
        if (hits == 0) return 0.0;
        return Math.min(1.0, (double) hits / Math.min(5, Math.max(1, docTokens.size())));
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
