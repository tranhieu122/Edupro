package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DiscoveryDtos;
import com.hieu.edurepo.dto.DiscoveryDtos.CategoryCard;
import com.hieu.edurepo.dto.DiscoveryDtos.DepartmentCard;
import com.hieu.edurepo.dto.DiscoveryDtos.DocumentCard;
import com.hieu.edurepo.dto.DiscoveryDtos.ExplorePageData;
import com.hieu.edurepo.dto.DiscoveryDtos.FacultyCard;
import com.hieu.edurepo.dto.DiscoveryDtos.FacultyDetailData;
import com.hieu.edurepo.dto.DiscoveryDtos.TopicItem;
import com.hieu.edurepo.dto.DiscoveryDtos.TrendingPeriod;
import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CareerTrack;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Service powering EduRepo Discovery Experience 12.0 ({@code /explore} and {@code /explore/faculty/{id}}).
 *
 * <p><strong>RBAC &amp; Data Integrity Invariants:</strong></p>
 * <ul>
 *   <li>Strictly counts and returns ONLY {@link DocumentStatus#PUBLISHED} documents.</li>
 *   <li>Never fabricates faculties, departments, categories, topics, or counts.</li>
 *   <li>Strictly distinguishes {@link Faculty} (Khoa) from {@link Department} (Bộ môn).</li>
 *   <li>Zero LLM calls on page load; all personalization is deterministic and local.</li>
 *   <li>Zero N+1 queries: uses aggregate {@code GROUP BY} counts and bounded {@link PageRequest} queries.</li>
 * </ul>
 *
 * <p><strong>Trending Ranking Formula ({@code DAY} / {@code WEEK} / {@code MONTH}):</strong></p>
 * <pre>
 *   periodScore     = periodViews * 3.0 + periodDownloads * 6.0
 *   cumulativeScore = ln(1 + viewCount) * 2.0 + ln(1 + downloadCount) * 3.5
 *   recencyBoost    = windowWeight / (1.0 + ageDays / halfLifeDays)
 *   totalScore      = periodScore + cumulativeScore + recencyBoost
 * </pre>
 * <p>Where {@code (windowWeight, halfLifeDays)} is {@code (6.0, 2.0)} for {@code DAY},
 * {@code (4.5, 7.0)} for {@code WEEK}, and {@code (3.0, 21.0)} for {@code MONTH}.</p>
 */
@Service
@Transactional(readOnly = true)
public class DiscoveryService {

    public static final String COVER_FACULTY_IT = "/images/discovery/faculty-it.svg";
    public static final String COVER_FACULTY_CS = "/images/discovery/faculty-cs.svg";
    public static final String COVER_FACULTY_AI = "/images/discovery/faculty-ai.svg";
    public static final String COVER_FACULTY_ENGLISH = "/images/discovery/faculty-english.svg";
    public static final String COVER_FACULTY_DEFAULT = "/images/discovery/faculty-default.svg";
    public static final String COVER_DOC_FALLBACK = "/images/discovery/doc-cover-fallback.svg";

    private static final int SECTION_DOC_LIMIT = 8;
    private static final int FACULTY_DETAIL_DOC_LIMIT = 8;
    private static final int TOPIC_LIMIT = 16;
    private static final int HERO_SUGGESTION_LIMIT = 6;
    private static final int KEYWORD_SCAN_LIMIT = 300;
    private static final int TRENDING_CANDIDATE_LIMIT = 48;
    private static final int PERSONALIZED_CANDIDATE_LIMIT = 60;

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern TOPIC_SPLIT = Pattern.compile("[,;|/\\r\\n#]+");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern EDGE_PUNCT = Pattern.compile("^[\\p{Punct}\\s]+|[\\p{Punct}\\s]+$");
    private static final Pattern PURE_NUMBER = Pattern.compile("^\\d+$");

    private static final Set<String> TOPIC_STOPWORDS = Set.of(
            "va", "cua", "cho", "voi", "cac", "mot", "nhung", "trong", "tren", "duoi",
            "tai lieu", "hoc lieu", "bai", "chuong", "phan", "muc", "file", "pdf", "docx",
            "pptx", "txt", "doc", "test", "sample", "demo", "other", "khac", "none", "null",
            "n/a", "na", "the", "and", "for", "with", "from", "this", "that", "into", "about"
    );

    private static final Map<String, List<String>> CAREER_TRACK_KEYWORDS = Map.ofEntries(
            Map.entry("BACKEND_DEVELOPER", List.of("backend", "java", "spring", "api", "sql", "database", "microservice", "rest", "nodejs")),
            Map.entry("FRONTEND_DEVELOPER", List.of("frontend", "html", "css", "javascript", "react", "typescript", "ui", "web")),
            Map.entry("FULLSTACK_DEVELOPER", List.of("fullstack", "web", "javascript", "java", "spring", "react", "sql", "api")),
            Map.entry("AI_ENGINEER", List.of("ai", "tri tue nhan tao", "machine learning", "deep learning", "nlp", "python", "llm", "neural")),
            Map.entry("QA_TESTER", List.of("testing", "qa", "kiem thu", "selenium", "junit", "automation")),
            Map.entry("JAVA_ENGINEER", List.of("java", "spring", "spring boot", "oop", "jvm", "hibernate", "jpa", "maven")),
            Map.entry("PROMPT_ENGINEER", List.of("prompt", "llm", "ai", "rag", "nlp", "generative")),
            Map.entry("DATA_ENGINEER", List.of("data", "du lieu", "sql", "etl", "spark", "pipeline", "warehouse", "python")),
            Map.entry("DATA_SCIENTIST", List.of("data science", "khoa hoc du lieu", "machine learning", "python", "thong ke", "statistics")),
            Map.entry("DEVOPS_ENGINEER", List.of("devops", "docker", "kubernetes", "linux", "ci/cd", "cloud", "mang")),
            Map.entry("MOBILE_DEVELOPER", List.of("mobile", "android", "ios", "flutter", "kotlin", "swift")),
            Map.entry("CYBERSECURITY_ENGINEER", List.of("an toan thong tin", "bao mat", "security", "cybersecurity", "network", "mang")),
            Map.entry("CLOUD_ENGINEER", List.of("cloud", "aws", "azure", "gcp", "docker", "kubernetes", "he thong")),
            Map.entry("UI_UX_DESIGNER", List.of("ui", "ux", "design", "thiet ke", "figma", "giao dien"))
    );

    private final FacultyRepository facultyRepository;
    private final DepartmentRepository departmentRepository;
    private final CategoryRepository categoryRepository;
    private final DocumentRepository documentRepository;
    private final DocumentViewEventRepository viewEventRepository;
    private final DocumentDownloadEventRepository downloadEventRepository;
    private final BookmarkRepository bookmarkRepository;
    private final DocumentViewHistoryRepository viewHistoryRepository;
    private final UserRepository userRepository;
    private final Clock clock;

    public DiscoveryService(
            FacultyRepository facultyRepository,
            DepartmentRepository departmentRepository,
            CategoryRepository categoryRepository,
            DocumentRepository documentRepository,
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            BookmarkRepository bookmarkRepository,
            DocumentViewHistoryRepository viewHistoryRepository,
            UserRepository userRepository,
            Clock clock
    ) {
        this.facultyRepository = facultyRepository;
        this.departmentRepository = departmentRepository;
        this.categoryRepository = categoryRepository;
        this.documentRepository = documentRepository;
        this.viewEventRepository = viewEventRepository;
        this.downloadEventRepository = downloadEventRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.viewHistoryRepository = viewHistoryRepository;
        this.userRepository = userRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    /**
     * Builds the complete view model for {@code GET /explore}.
     *
     * @param periodParam optional period string ({@code DAY}, {@code WEEK}, {@code MONTH}); defaults to {@code WEEK}.
     * @param userId      authenticated user ID, or {@code null} for guest visitors.
     * @return immutable {@link ExplorePageData} containing only {@code PUBLISHED} document data.
     */
    public ExplorePageData loadExplorePage(String periodParam, Long userId) {
        TrendingPeriod period = TrendingPeriod.fromParam(periodParam);

        long totalPublished = documentRepository.countByStatus(DocumentStatus.PUBLISHED);

        // 1. Aggregate counts in batch (zero N+1)
        Map<Long, Long> facultyDocCounts = toIdCountMap(documentRepository.countPublishedByFacultyId());
        Map<Long, Long> facultyDeptCounts = toIdCountMap(departmentRepository.countActiveByFacultyId());
        Map<Long, Long> departmentDocCounts = toIdCountMap(documentRepository.countPublishedByDepartmentId());
        Map<Long, Long> categoryDocCounts = toIdCountMap(documentRepository.countPublishedByCategoryId());

        // 2. Active Faculties (sorted by doc count desc, then name asc)
        List<Faculty> activeFaculties = facultyRepository.findByActiveTrueOrderByNameAsc();
        List<FacultyCard> facultyCards = activeFaculties.stream()
                .map(f -> toFacultyCard(
                        f,
                        facultyDocCounts.getOrDefault(f.getId(), 0L),
                        facultyDeptCounts.getOrDefault(f.getId(), 0L)))
                .sorted(Comparator.comparingLong(FacultyCard::publishedDocCount).reversed()
                        .thenComparing(FacultyCard::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        // 3. Active Departments (only under active faculties or standalone active departments)
        List<Department> activeDepartments = departmentRepository.findByActiveTrueOrderByNameAsc();
        List<DepartmentCard> departmentCards = activeDepartments.stream()
                .filter(dep -> dep.getFaculty() == null || dep.getFaculty().isActive())
                .map(dep -> toDepartmentCard(dep, departmentDocCounts.getOrDefault(dep.getId(), 0L)))
                .sorted(Comparator.comparingLong(DepartmentCard::publishedDocCount).reversed()
                        .thenComparing(DepartmentCard::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        // 4. Active Categories
        List<Category> activeCategories = categoryRepository.findByActiveTrueOrderByNameAsc();
        List<CategoryCard> categoryCards = activeCategories.stream()
                .map(cat -> toCategoryCard(cat, categoryDocCounts.getOrDefault(cat.getId(), 0L)))
                .sorted(Comparator.comparingLong(CategoryCard::publishedDocCount).reversed()
                        .thenComparing(CategoryCard::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        // 5. Intelligent Topic Discovery (bounded scan of PUBLISHED keywords)
        List<String> rawKeywords = documentRepository.findPublishedKeywords(PageRequest.of(0, KEYWORD_SCAN_LIMIT));
        List<TopicItem> topics = extractTopics(rawKeywords, TOPIC_LIMIT);
        List<TopicItem> heroSuggestions = topics.stream().limit(HERO_SUGGESTION_LIMIT).toList();

        // 6. Trending & Recently Published (deduplicated across sections when possible)
        List<Document> trendingDocs = resolveTrendingDocuments(period, SECTION_DOC_LIMIT);
        Set<Long> trendingIds = new HashSet<>();
        trendingDocs.forEach(d -> trendingIds.add(d.getId()));

        List<Document> recentPool = documentRepository.findPublishedRecentWithGraph(PageRequest.of(0, SECTION_DOC_LIMIT * 2));
        List<Document> recentDocs = deduplicateWithFallback(recentPool, trendingIds, SECTION_DOC_LIMIT);

        List<DocumentCard> trendingCards = trendingDocs.stream().map(d -> toDocumentCard(d, null)).toList();
        List<DocumentCard> recentCards = recentDocs.stream().map(d -> toDocumentCard(d, null)).toList();

        // 7. Personalized Discovery (deterministic, zero LLM calls)
        PersonalizedResult personalizedResult = resolvePersonalizedDocuments(userId, trendingDocs, recentDocs, SECTION_DOC_LIMIT);

        return new ExplorePageData(
                totalPublished,
                activeFaculties.size(),
                departmentCards.size(),
                activeCategories.size(),
                period,
                facultyCards,
                departmentCards,
                categoryCards,
                topics,
                heroSuggestions,
                trendingCards,
                recentCards,
                personalizedResult.documents(),
                personalizedResult.personalized(),
                personalizedResult.hint()
        );
    }

    /**
     * Builds the view model for {@code GET /explore/faculty/{id}}.
     *
     * @param facultyId target faculty ID.
     * @return immutable {@link FacultyDetailData}.
     * @throws ResourceNotFoundException if the faculty does not exist or is inactive.
     */
    public FacultyDetailData loadFacultyDetail(Long facultyId) {
        if (facultyId == null) {
            throw new ResourceNotFoundException("Không tìm thấy khoa được yêu cầu.");
        }
        Faculty faculty = facultyRepository.findById(facultyId)
                .filter(Faculty::isActive)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khoa với mã #" + facultyId));

        long totalFacultyDocs = documentRepository.countPublishedInFaculty(facultyId);

        List<Department> activeDepartments = departmentRepository.findByFacultyIdAndActiveTrueOrderByNameAsc(facultyId);
        Map<Long, Long> deptDocCounts = toIdCountMap(documentRepository.countPublishedByDepartmentIdInFaculty(facultyId));
        List<DepartmentCard> departmentCards = activeDepartments.stream()
                .map(dep -> toDepartmentCard(dep, deptDocCounts.getOrDefault(dep.getId(), 0L)))
                .sorted(Comparator.comparingLong(DepartmentCard::publishedDocCount).reversed()
                        .thenComparing(DepartmentCard::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        Map<Long, Long> facultyCategoryCounts = toIdCountMap(documentRepository.countPublishedByCategoryIdInFaculty(facultyId));
        List<CategoryCard> categoryCards = categoryRepository.findByActiveTrueOrderByNameAsc().stream()
                .filter(cat -> facultyCategoryCounts.getOrDefault(cat.getId(), 0L) > 0L)
                .map(cat -> toCategoryCard(cat, facultyCategoryCounts.getOrDefault(cat.getId(), 0L)))
                .sorted(Comparator.comparingLong(CategoryCard::publishedDocCount).reversed()
                        .thenComparing(CategoryCard::name, String.CASE_INSENSITIVE_ORDER))
                .toList();

        List<String> facultyKeywords = documentRepository.findPublishedKeywordsInFaculty(
                facultyId, PageRequest.of(0, KEYWORD_SCAN_LIMIT));
        List<TopicItem> topics = extractTopics(facultyKeywords, TOPIC_LIMIT);

        List<Document> popularDocs = documentRepository.findPublishedPopularInFaculty(
                facultyId, PageRequest.of(0, FACULTY_DETAIL_DOC_LIMIT));
        Set<Long> popularIds = new HashSet<>();
        popularDocs.forEach(d -> popularIds.add(d.getId()));

        List<Document> recentPool = documentRepository.findPublishedRecentInFaculty(
                facultyId, PageRequest.of(0, FACULTY_DETAIL_DOC_LIMIT * 2));
        List<Document> recentDocs = deduplicateWithFallback(recentPool, popularIds, FACULTY_DETAIL_DOC_LIMIT);

        FacultyCard facultyCard = toFacultyCard(faculty, totalFacultyDocs, activeDepartments.size());

        return new FacultyDetailData(
                facultyCard,
                departmentCards,
                categoryCards,
                topics,
                popularDocs.stream().map(d -> toDocumentCard(d, null)).toList(),
                recentDocs.stream().map(d -> toDocumentCard(d, null)).toList(),
                "/repository?facultyId=" + faculty.getId()
        );
    }

    /**
     * Resolves a local SVG cover illustration path for a faculty based on its normalized name.
     */
    public String resolveFacultyCoverImage(String facultyName) {
        String normalized = normalizeAscii(facultyName);
        if (normalized.isEmpty()) {
            return COVER_FACULTY_DEFAULT;
        }
        if (containsAny(normalized, "tri tue nhan tao", "artificial intelligence", "khoa hoc du lieu", "data science", "machine learning")
                || hasWord(normalized, "ai")) {
            return COVER_FACULTY_AI;
        }
        if (containsAny(normalized, "khoa hoc may tinh", "computer science", "khmt")
                || hasWord(normalized, "cs")) {
            return COVER_FACULTY_CS;
        }
        if (containsAny(normalized, "cong nghe thong tin", "ky thuat phan mem", "phan mem", "he thong thong tin",
                "an toan thong tin", "mang may tinh", "cntt", "software", "information technology")
                || hasWord(normalized, "it")) {
            return COVER_FACULTY_IT;
        }
        if (containsAny(normalized, "ngon ngu anh", "tieng anh", "ngoai ngu", "english")) {
            return COVER_FACULTY_ENGLISH;
        }
        return COVER_FACULTY_DEFAULT;
    }

    /**
     * Resolves a semantic icon key for a category based on its normalized name.
     */
    public String resolveCategoryIconKey(String categoryName) {
        String normalized = normalizeAscii(categoryName);
        if (normalized.isEmpty()) {
            return "folder";
        }
        if (containsAny(normalized, "slide", "bai giang", "presentation")) {
            return "slides";
        }
        if (containsAny(normalized, "giao trinh", "sach", "textbook", "book", "chuyen khao")) {
            return "book";
        }
        if (containsAny(normalized, "do an", "du an", "project", "capstone")) {
            return "project";
        }
        if (containsAny(normalized, "luan van", "khoa luan", "luan an", "thesis", "dissertation")) {
            return "thesis";
        }
        if (containsAny(normalized, "nghien cuu", "bai bao", "research", "paper", "khoa hoc")) {
            return "research";
        }
        if (containsAny(normalized, "tham khao", "huong dan", "reference", "guide", "manual")) {
            return "reference";
        }
        if (containsAny(normalized, "bai tap", "de thi", "on thi", "thuc hanh", "exercise", "exam", "lab")) {
            return "exercise";
        }
        return "folder";
    }

    /**
     * Extracts, normalizes, deduplicates, filters stopwords/junk, and ranks real topics
     * from published document keyword strings.
     */
    public List<TopicItem> extractTopics(List<String> keywordStrings, int limit) {
        if (keywordStrings == null || keywordStrings.isEmpty() || limit <= 0) {
            return List.of();
        }
        Map<String, Long> docFrequency = new HashMap<>();
        Map<String, String> displayLabels = new HashMap<>();

        for (String raw : keywordStrings) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            Set<String> seenInDoc = new HashSet<>();
            for (String token : TOPIC_SPLIT.split(raw)) {
                String cleaned = cleanTopicToken(token);
                if (cleaned == null) {
                    continue;
                }
                String canonicalKey = cleaned.toLowerCase(Locale.ROOT);
                String asciiKey = normalizeAscii(cleaned);
                if (TOPIC_STOPWORDS.contains(asciiKey) || TOPIC_STOPWORDS.contains(canonicalKey)) {
                    continue;
                }
                if (!seenInDoc.add(canonicalKey)) {
                    continue;
                }
                docFrequency.merge(canonicalKey, 1L, Long::sum);
                displayLabels.compute(canonicalKey, (k, existing) -> chooseBetterDisplayLabel(existing, cleaned));
            }
        }

        return docFrequency.entrySet().stream()
                .sorted(Comparator.<Map.Entry<String, Long>>comparingLong(Map.Entry::getValue).reversed()
                        .thenComparing(e -> displayLabels.getOrDefault(e.getKey(), e.getKey()), String.CASE_INSENSITIVE_ORDER))
                .limit(limit)
                .map(e -> {
                    String label = displayLabels.getOrDefault(e.getKey(), e.getKey());
                    return new TopicItem(label, label, e.getValue());
                })
                .toList();
    }

    private List<Document> resolveTrendingDocuments(TrendingPeriod period, int limit) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime start = now.minusDays(period.getDays());

        Map<Long, Long> periodViews = new HashMap<>();
        for (DocumentEventRankingProjection row : viewEventRepository.findTopViewedInRange(
                DocumentStatus.PUBLISHED, start, now, PageRequest.of(0, 24))) {
            periodViews.put(row.documentId(), row.eventCount());
        }

        Map<Long, Long> periodDownloads = new HashMap<>();
        for (DocumentEventRankingProjection row : downloadEventRepository.findTopDownloadedInRange(
                DocumentStatus.PUBLISHED, start, now, PageRequest.of(0, 24))) {
            periodDownloads.put(row.documentId(), row.eventCount());
        }

        Map<Long, Document> candidatesById = new LinkedHashMap<>();
        for (Document doc : documentRepository.findPublishedTrendingCandidates(PageRequest.of(0, TRENDING_CANDIDATE_LIMIT))) {
            if (doc.getStatus() == DocumentStatus.PUBLISHED) {
                candidatesById.put(doc.getId(), doc);
            }
        }

        Set<Long> missingEventDocIds = new HashSet<>();
        periodViews.keySet().forEach(id -> {
            if (!candidatesById.containsKey(id)) missingEventDocIds.add(id);
        });
        periodDownloads.keySet().forEach(id -> {
            if (!candidatesById.containsKey(id)) missingEventDocIds.add(id);
        });
        if (!missingEventDocIds.isEmpty()) {
            for (Document doc : documentRepository.findPublishedByIdInWithGraph(missingEventDocIds)) {
                if (doc.getStatus() == DocumentStatus.PUBLISHED) {
                    candidatesById.put(doc.getId(), doc);
                }
            }
        }

        if (candidatesById.isEmpty()) {
            return List.of();
        }

        double windowWeight = switch (period) {
            case DAY -> 6.0;
            case WEEK -> 4.5;
            case MONTH -> 3.0;
        };
        double halfLifeDays = switch (period) {
            case DAY -> 2.0;
            case WEEK -> 7.0;
            case MONTH -> 21.0;
        };

        record ScoredDoc(Document doc, double score) {}
        return candidatesById.values().stream()
                .map(doc -> {
                    long pv = periodViews.getOrDefault(doc.getId(), 0L);
                    long pd = periodDownloads.getOrDefault(doc.getId(), 0L);
                    double periodScore = pv * 3.0 + pd * 6.0;
                    double cumulativeScore = Math.log1p(Math.max(0L, doc.getViewCount())) * 2.0
                            + Math.log1p(Math.max(0L, doc.getDownloadCount())) * 3.5;
                    LocalDateTime refTime = doc.getPublishedAt() != null ? doc.getPublishedAt() : doc.getUpdatedAt();
                    double ageDays = refTime != null
                            ? Math.max(0.0, Duration.between(refTime, now).toHours() / 24.0)
                            : 365.0;
                    double recencyBoost = windowWeight / (1.0 + ageDays / halfLifeDays);
                    return new ScoredDoc(doc, periodScore + cumulativeScore + recencyBoost);
                })
                .sorted(Comparator.comparingDouble(ScoredDoc::score).reversed()
                        .thenComparing(s -> s.doc().getViewCount(), Comparator.reverseOrder())
                        .thenComparing(s -> s.doc().getDownloadCount(), Comparator.reverseOrder())
                        .thenComparing(s -> s.doc().getPublishedAt(), Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(s -> s.doc().getId(), Comparator.reverseOrder()))
                .limit(limit)
                .map(ScoredDoc::doc)
                .toList();
    }

    private record PersonalizedResult(List<DocumentCard> documents, boolean personalized, String hint) {}

    private PersonalizedResult resolvePersonalizedDocuments(
            Long userId,
            List<Document> trendingDocs,
            List<Document> recentDocs,
            int limit
    ) {
        List<Document> candidates = documentRepository.findPublishedTrendingCandidates(
                PageRequest.of(0, PERSONALIZED_CANDIDATE_LIMIT));
        if (candidates.isEmpty()) {
            return new PersonalizedResult(List.of(), false,
                    "Tài liệu tiêu biểu được đề xuất từ kho học liệu EduRepo.");
        }

        if (userId == null) {
            return buildFallbackRecommendations(candidates, trendingDocs, recentDocs, limit,
                    "Tài liệu tiêu biểu được đề xuất từ kho học liệu EduRepo.");
        }

        User user = userRepository.findById(userId).orElse(null);
        String careerTrackCode = user != null && user.getCareerTrack() != null
                ? user.getCareerTrack().trim().toUpperCase(Locale.ROOT)
                : "";
        String careerTrackLabel = CareerTrack.labelOf(careerTrackCode);

        List<Bookmark> bookmarks = bookmarkRepository.findDetailedByUserId(userId);
        List<DocumentViewHistory> recentViews = viewHistoryRepository.findTop5ByUserIdOrderByViewedAtDesc(userId);

        Set<Long> bookmarkedIds = new HashSet<>();
        Map<Long, Integer> preferredCategories = new HashMap<>();
        Set<String> signalTokens = new LinkedHashSet<>();

        if (!careerTrackCode.isEmpty() && !"OTHER".equals(careerTrackCode)) {
            signalTokens.addAll(CAREER_TRACK_KEYWORDS.getOrDefault(careerTrackCode, List.of()));
            addNormalizedTokens(signalTokens, careerTrackLabel);
        }

        for (Bookmark b : bookmarks) {
            Document d = b.getDocument();
            if (d == null) continue;
            bookmarkedIds.add(d.getId());
            if (d.getCategory() != null && d.getCategory().getId() != null) {
                preferredCategories.merge(d.getCategory().getId(), 3, Integer::sum);
            }
            addNormalizedTokens(signalTokens, d.getTitle());
            addNormalizedTokens(signalTokens, d.getKeywords());
        }

        for (DocumentViewHistory v : recentViews) {
            Document d = v.getDocument();
            if (d == null) continue;
            if (d.getCategory() != null && d.getCategory().getId() != null) {
                preferredCategories.merge(d.getCategory().getId(), 2, Integer::sum);
            }
            addNormalizedTokens(signalTokens, d.getTitle());
            addNormalizedTokens(signalTokens, d.getKeywords());
        }

        boolean hasSignals = !preferredCategories.isEmpty() || !signalTokens.isEmpty();
        if (!hasSignals) {
            return buildFallbackRecommendations(candidates, trendingDocs, recentDocs, limit,
                    "Khám phá học liệu nổi bật — cập nhật định hướng nghề nghiệp hoặc xem tài liệu để nhận gợi ý cá nhân hóa.");
        }

        record ScoredPersonal(Document doc, double score, boolean matchedSignal, String reason) {}
        List<ScoredPersonal> scored = new ArrayList<>();
        for (Document doc : candidates) {
            if (doc.getStatus() != DocumentStatus.PUBLISHED) continue;
            if (bookmarkedIds.contains(doc.getId()) && candidates.size() > bookmarkedIds.size()) {
                continue;
            }
            double score = 0.0;
            boolean matched = false;
            String reason = null;

            Long catId = doc.getCategory() != null ? doc.getCategory().getId() : null;
            int catWeight = catId != null ? preferredCategories.getOrDefault(catId, 0) : 0;
            if (catWeight > 0) {
                score += catWeight * 4.0;
                matched = true;
                reason = "Cùng danh mục " + doc.getCategory().getName() + " bạn quan tâm";
            }

            String searchable = normalizeAscii(
                    safe(doc.getTitle()) + " " + safe(doc.getKeywords()) + " "
                            + (doc.getCategory() != null ? safe(doc.getCategory().getName()) : "") + " "
                            + (doc.getDepartment() != null ? safe(doc.getDepartment().getName()) : ""));
            int tokenHits = 0;
            for (String token : signalTokens) {
                if (token.length() >= 2 && searchable.contains(token)) {
                    tokenHits++;
                }
            }
            if (tokenHits > 0) {
                score += Math.min(tokenHits, 5) * 3.5;
                matched = true;
                if (reason == null) {
                    reason = !careerTrackLabel.isEmpty()
                            ? "Phù hợp định hướng " + careerTrackLabel
                            : "Liên quan chủ đề bạn đã xem gần đây";
                }
            }

            score += Math.log1p(Math.max(0L, doc.getViewCount())) * 1.2
                    + Math.log1p(Math.max(0L, doc.getDownloadCount())) * 2.0;

            scored.add(new ScoredPersonal(doc, score, matched, reason));
        }

        boolean anyMatched = scored.stream().anyMatch(ScoredPersonal::matchedSignal);
        if (!anyMatched) {
            return buildFallbackRecommendations(candidates, trendingDocs, recentDocs, limit,
                    "Tài liệu tiêu biểu được đề xuất từ kho học liệu EduRepo.");
        }

        List<DocumentCard> topCards = scored.stream()
                .sorted(Comparator.comparing(ScoredPersonal::matchedSignal).reversed()
                        .thenComparingDouble(ScoredPersonal::score).reversed()
                        .thenComparing(s -> s.doc().getId(), Comparator.reverseOrder()))
                .limit(limit)
                .map(s -> toDocumentCard(s.doc(), s.reason()))
                .toList();

        String hint;
        if (!careerTrackLabel.isEmpty() && (!bookmarks.isEmpty() || !recentViews.isEmpty())) {
            hint = "Dựa trên định hướng " + careerTrackLabel + " và hoạt động học tập gần đây của bạn.";
        } else if (!careerTrackLabel.isEmpty()) {
            hint = "Dựa trên định hướng nghề nghiệp " + careerTrackLabel + " trong hồ sơ của bạn.";
        } else {
            hint = "Dựa trên các tài liệu bạn đã xem và lưu trong thư viện cá nhân.";
        }

        return new PersonalizedResult(topCards, true, hint);
    }

    private PersonalizedResult buildFallbackRecommendations(
            List<Document> candidates,
            List<Document> trendingDocs,
            List<Document> recentDocs,
            int limit,
            String hint
    ) {
        Set<Long> excludeIds = new HashSet<>();
        trendingDocs.forEach(d -> excludeIds.add(d.getId()));

        List<Document> combined = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Document d : candidates) {
            if (seen.add(d.getId())) combined.add(d);
        }
        for (Document d : recentDocs) {
            if (seen.add(d.getId())) combined.add(d);
        }

        List<Document> picked = deduplicateWithFallback(combined, excludeIds, limit);
        List<DocumentCard> cards = picked.stream().map(d -> toDocumentCard(d, null)).toList();
        return new PersonalizedResult(cards, false, hint);
    }

    private List<Document> deduplicateWithFallback(List<Document> pool, Set<Long> excludedIds, int limit) {
        if (pool == null || pool.isEmpty() || limit <= 0) {
            return List.of();
        }
        List<Document> fresh = new ArrayList<>();
        List<Document> overflow = new ArrayList<>();
        for (Document doc : pool) {
            if (doc == null || doc.getStatus() != DocumentStatus.PUBLISHED) {
                continue;
            }
            if (!excludedIds.contains(doc.getId())) {
                fresh.add(doc);
            } else {
                overflow.add(doc);
            }
        }
        if (fresh.size() >= limit) {
            return fresh.subList(0, limit);
        }
        List<Document> result = new ArrayList<>(fresh);
        for (Document doc : overflow) {
            if (result.size() >= limit) break;
            result.add(doc);
        }
        return result;
    }

    private FacultyCard toFacultyCard(Faculty faculty, long publishedDocCount, long departmentCount) {
        String description = (faculty.getDescription() != null && !faculty.getDescription().isBlank())
                ? faculty.getDescription().trim()
                : "Khám phá học liệu và các bộ môn trực thuộc " + faculty.getName();
        return new FacultyCard(
                faculty.getId(),
                faculty.getName(),
                description,
                publishedDocCount,
                departmentCount,
                resolveFacultyCoverImage(faculty.getName()),
                "/explore/faculty/" + faculty.getId()
        );
    }

    private DepartmentCard toDepartmentCard(Department dep, long publishedDocCount) {
        Long facultyId = dep.getFaculty() != null ? dep.getFaculty().getId() : null;
        String facultyName = dep.getFaculty() != null ? dep.getFaculty().getName() : "";
        String url = facultyId != null
                ? "/repository?facultyId=" + facultyId + "&departmentId=" + dep.getId()
                : "/repository?departmentId=" + dep.getId();
        return new DepartmentCard(
                dep.getId(),
                dep.getName(),
                dep.getDescription() != null ? dep.getDescription().trim() : "",
                facultyId,
                facultyName,
                publishedDocCount,
                url
        );
    }

    private CategoryCard toCategoryCard(Category cat, long publishedDocCount) {
        return new CategoryCard(
                cat.getId(),
                cat.getName(),
                cat.getDescription() != null ? cat.getDescription().trim() : "",
                publishedDocCount,
                resolveCategoryIconKey(cat.getName()),
                "/repository?categoryId=" + cat.getId()
        );
    }

    private DocumentCard toDocumentCard(Document doc, String reason) {
        String author = (doc.getAuthorName() != null && !doc.getAuthorName().isBlank())
                ? doc.getAuthorName().trim()
                : (doc.getCreatedBy() != null && doc.getCreatedBy().getFullName() != null
                        ? doc.getCreatedBy().getFullName().trim()
                        : "EduRepo");
        String categoryName = doc.getCategory() != null ? doc.getCategory().getName() : "Học liệu";
        Long categoryId = doc.getCategory() != null ? doc.getCategory().getId() : null;
        String departmentName = doc.getDepartment() != null ? doc.getDepartment().getName() : "";
        String facultyName = (doc.getDepartment() != null && doc.getDepartment().getFaculty() != null)
                ? doc.getDepartment().getFaculty().getName()
                : "";
        Long facultyId = (doc.getDepartment() != null && doc.getDepartment().getFaculty() != null)
                ? doc.getDepartment().getFaculty().getId()
                : null;
        return new DocumentCard(
                doc.getId(),
                doc.getTitle(),
                author,
                categoryName,
                categoryId,
                facultyName,
                facultyId,
                departmentName,
                resolveFormatBadge(doc.getFileType(), doc.getFileName()),
                "/repository/" + doc.getId() + "/cover",
                COVER_DOC_FALLBACK,
                "/repository/" + doc.getId(),
                doc.getViewCount(),
                doc.getDownloadCount(),
                doc.getPublishedAt(),
                reason
        );
    }

    private static String resolveFormatBadge(String fileType, String fileName) {
        String raw = ((fileType != null ? fileType : "") + " " + (fileName != null ? fileName : ""))
                .toLowerCase(Locale.ROOT);
        if (raw.contains("pdf")) return "PDF";
        if (raw.contains("pptx") || raw.contains("presentation") || raw.contains("powerpoint")) return "PPTX";
        if (raw.contains("docx") || raw.contains("wordprocessingml") || raw.contains("msword")) return "DOCX";
        if (raw.contains("xlsx") || raw.contains("spreadsheet")) return "XLSX";
        if (raw.contains("text/plain") || raw.endsWith(".txt")) return "TXT";
        return "DOC";
    }

    private static Map<Long, Long> toIdCountMap(List<Object[]> rows) {
        Map<Long, Long> map = new HashMap<>();
        if (rows == null) {
            return map;
        }
        for (Object[] row : rows) {
            if (row == null || row.length < 2 || row[0] == null || row[1] == null) {
                continue;
            }
            Long id = ((Number) row[0]).longValue();
            Long count = ((Number) row[1]).longValue();
            map.put(id, count);
        }
        return map;
    }

    private static String cleanTopicToken(String raw) {
        if (raw == null) return null;
        String trimmed = EDGE_PUNCT.matcher(MULTI_SPACE.matcher(raw.trim()).replaceAll(" ")).replaceAll("");
        if (trimmed.length() < 2 || trimmed.length() > 48) {
            return null;
        }
        if (PURE_NUMBER.matcher(trimmed).matches()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.contains("www.")) {
            return null;
        }
        return trimmed;
    }

    private static String chooseBetterDisplayLabel(String existing, String candidate) {
        if (existing == null) {
            return formatTopicLabel(candidate);
        }
        boolean existingHasUpper = !existing.equals(existing.toLowerCase(Locale.ROOT));
        boolean candidateHasUpper = !candidate.equals(candidate.toLowerCase(Locale.ROOT));
        if (!existingHasUpper && candidateHasUpper) {
            return candidate;
        }
        return existing;
    }

    private static String formatTopicLabel(String value) {
        if (value == null || value.isEmpty()) return "";
        if (!value.equals(value.toLowerCase(Locale.ROOT))) {
            return value;
        }
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private static void addNormalizedTokens(Set<String> target, String text) {
        String normalized = normalizeAscii(text);
        if (normalized.isEmpty()) return;
        for (String part : normalized.split("[^a-z0-9]+")) {
            if (part.length() >= 3 && !TOPIC_STOPWORDS.contains(part)) {
                target.add(part);
            }
        }
    }

    private static String normalizeAscii(String input) {
        if (input == null || input.isBlank()) {
            return "";
        }
        String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        String stripped = COMBINING_MARKS.matcher(decomposed).replaceAll("")
                .replace('đ', 'd')
                .replace('Đ', 'D');
        return MULTI_SPACE.matcher(stripped.toLowerCase(Locale.ROOT).trim()).replaceAll(" ");
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWord(String haystack, String word) {
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + "(?![a-z0-9])")
                .matcher(haystack)
                .find();
    }

    private static String safe(String value) {
        return Objects.requireNonNullElse(value, "");
    }
}
