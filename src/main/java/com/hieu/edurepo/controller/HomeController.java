package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.service.CategoryService;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.LibraryService;
import com.hieu.edurepo.service.DocumentReviewService;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.dto.DocumentReviewForm;
import com.hieu.edurepo.dto.DocumentReviewSummary;
import com.hieu.edurepo.dto.DocumentReportForm;
import com.hieu.edurepo.dto.FeaturedSlideDto;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentReportReason;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.recommendation.IntelligentRecommendationService;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.util.SearchTextNormalizer;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.DocumentInteractionService;
import com.hieu.edurepo.service.FeaturedContentService;
import com.hieu.edurepo.service.UserActivityService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Controller xử lý các trang công khai và trang tra cứu tài liệu của người dùng.
 *
 * <p>Các trang được phục vụ bởi controller này:</p>
 * <ul>
 *   <li>{@code /} – Trang chủ: hiển thị tài liệu nổi bật, danh mục, thống kê.</li>
 *   <li>{@code /dashboard} – Chuyển hướng người dùng đến trang phù hợp theo vai trò.</li>
 *   <li>{@code /repository} – Kho tài liệu công khai: tìm kiếm, lọc theo danh mục/loại/cấp học.</li>
 *   <li>{@code /repository/{id}} – Trang chi tiết tài liệu: thông tin, đánh giá, đề xuất liên quan.</li>
 * </ul>
 *
 * <p>Tất cả lượt xem đều được ghi nhận vào audit log và thống kê hoạt động người dùng.</p>
 */
@Controller
public class HomeController {

    private final DocumentService documentService;
    private final CategoryService categoryService;
    private final DocumentRepository documentRepository;
    private final LibraryService libraryService;
    private final DocumentReviewService documentReviewService;
    private final DocumentReviewRepository documentReviewRepository;
    private final AuditLogService auditLogs;
    private final UserActivityService userActivityService;
    private final UserRepository userRepository;
    private final FeaturedContentService featuredContentService;
    private final DocumentInteractionService interactionService;
    private final ObjectProvider<HttpServletRequest> requestProvider;
    @Autowired(required = false)
    private IntelligentRecommendationService intelligentRecommendationService;
    private FacultyRepository facultyRepository;
    private DepartmentRepository departmentRepository;

    @Autowired(required = false)
    public void setFacultyRepository(FacultyRepository facultyRepository) {
        this.facultyRepository = facultyRepository;
    }

    @Autowired(required = false)
    public void setDepartmentRepository(DepartmentRepository departmentRepository) {
        this.departmentRepository = departmentRepository;
    }

    public HomeController(DocumentService documentService, CategoryService categoryService,
                          DocumentRepository documentRepository, LibraryService libraryService,
                          DocumentReviewService documentReviewService,
                          AuditLogService auditLogs,
                          UserActivityService userActivityService,
                          UserRepository userRepository,
                          FeaturedContentService featuredContentService,
                          DocumentReviewRepository documentReviewRepository) {
        this(documentService, categoryService, documentRepository, libraryService,
                documentReviewService, auditLogs, userActivityService, userRepository,
                featuredContentService, documentReviewRepository, null, null);
    }

    @Autowired
    public HomeController(DocumentService documentService, CategoryService categoryService,
                          DocumentRepository documentRepository, LibraryService libraryService,
                          DocumentReviewService documentReviewService,
                          AuditLogService auditLogs,
                          UserActivityService userActivityService,
                          UserRepository userRepository,
                          FeaturedContentService featuredContentService,
                          DocumentReviewRepository documentReviewRepository,
                          DocumentInteractionService interactionService,
                          ObjectProvider<HttpServletRequest> requestProvider) {
        this.documentService = documentService;
        this.categoryService = categoryService;
        this.documentRepository = documentRepository;
        this.libraryService = libraryService;
        this.documentReviewService = documentReviewService;
        this.documentReviewRepository = documentReviewRepository;
        this.auditLogs = auditLogs;
        this.userActivityService = userActivityService;
        this.userRepository = userRepository;
        this.featuredContentService = featuredContentService;
        this.interactionService = interactionService;
        this.requestProvider = requestProvider;
    }

    /**
     * Trang chủ EduRepo.
     *
     * <p>Cung cấp trải nghiệm khám phá học liệu đa tầng (Coursera-style information architecture):
     * học liệu phổ biến nhất, học liệu mới công bố, học liệu theo chuyên đề, đề xuất cá nhân hóa,
     * danh mục lĩnh vực và thống kê thời gian thực từ CSDL.</p>
     *
     * @param model Model để truyền dữ liệu sang template Thymeleaf.
     * @param authentication Thông tin xác thực người dùng hiện tại (nếu có).
     * @return Tên view template {@code public/home}.
     */
    @GetMapping("/")
    public String home(Model model, Authentication authentication) {
        List<Category> activeCategories = categoryService.findActive();
        Map<String, Long> categoryCounts = new LinkedHashMap<>();
        documentRepository.countPublishedByCategory().forEach(item -> categoryCounts.put(item.name(), item.count()));

        // 1. Học liệu mới công bố (Newest / Fresh releases)
        List<Document> newestDocuments = documentRepository.findByStatusOrderByPublishedAtDesc(
                DocumentStatus.PUBLISHED, PageRequest.of(0, 8));

        // 2. Học liệu nổi bật & Được xem nhiều nhất (Most popular / Most viewed)
        List<Document> popularDocuments = documentRepository
                .findTop8ByStatusOrderByViewCountDescDownloadCountDescPublishedAtDesc(DocumentStatus.PUBLISHED);
        if (popularDocuments.isEmpty()) {
            popularDocuments = newestDocuments;
        }
        List<Document> mostViewedDocuments = documentRepository.findByStatusOrderByViewCountDesc(
                DocumentStatus.PUBLISHED, PageRequest.of(0, 8));
        if (mostViewedDocuments.isEmpty()) {
            mostViewedDocuments = popularDocuments;
        }

        // 3. Được tải nhiều nhất (Most downloaded)
        List<Document> mostDownloadedDocuments = documentRepository
                .findTop8ByStatusOrderByDownloadCountDescViewCountDescPublishedAtDesc(DocumentStatus.PUBLISHED);
        if (mostDownloadedDocuments.isEmpty()) {
            mostDownloadedDocuments = popularDocuments;
        }

        // 4. Được đánh giá cao (Top rated — hydrate via EntityGraph to prevent N+1)
        List<Long> topRatedIds = documentRepository.searchPublishedTopRated(
                        "", null, null, null, "", PageRequest.of(0, 8))
                .getContent().stream().map(Document::getId).toList();
        List<Document> topRatedDocuments = hydrateOrderedPublished(topRatedIds);
        if (topRatedDocuments.isEmpty()) {
            topRatedDocuments = popularDocuments;
        }

        // 5. Cá nhân hóa: Tiếp tục học tập + Bookmark + Đề xuất thông minh (không gọi OpenAI API)
        Long currentUserId = (authentication != null && authentication.getPrincipal() instanceof CustomUserPrincipal principal)
                ? principal.getId()
                : null;

        List<DocumentViewHistory> continueReadingItems = List.of();
        Set<Long> bookmarkedDocIds = Set.of();
        if (currentUserId != null) {
            var recentViews = userActivityService.recentlyViewedPreview(currentUserId);
            if (recentViews != null && !recentViews.isEmpty()) {
                continueReadingItems = recentViews.stream()
                        .filter(v -> v.getDocument() != null && v.getDocument().getStatus() == DocumentStatus.PUBLISHED)
                        .limit(4)
                        .toList();
            }
            var userBookmarks = libraryService.bookmarks(currentUserId);
            if (userBookmarks != null && !userBookmarks.isEmpty()) {
                bookmarkedDocIds = userBookmarks.stream()
                        .filter(b -> b.getDocument() != null)
                        .map(b -> b.getDocument().getId())
                        .collect(java.util.stream.Collectors.toSet());
            }
        }

        List<Document> recommendedDocuments = List.of();
        Map<Long, String> recommendationReasons = new LinkedHashMap<>();
        boolean recommendationPersonalized = false;
        if (intelligentRecommendationService != null) {
            var recResponse = intelligentRecommendationService.recommendForUser(currentUserId, 4);
            if (recResponse != null && recResponse.items() != null && !recResponse.items().isEmpty()) {
                recommendationPersonalized = recResponse.personalized();
                List<Long> recIds = recResponse.items().stream()
                        .map(IntelligentRecommendationService.DocumentRecommendation::documentId)
                        .toList();
                recResponse.items().forEach(item -> recommendationReasons.put(item.documentId(), item.reason()));
                recommendedDocuments = hydrateOrderedPublished(recIds);
            }
        }
        if (recommendedDocuments.isEmpty()) {
            recommendedDocuments = popularDocuments.stream().limit(4).toList();
        }

        // 6. Tổng hợp đánh giá sao (Ratings) thực tế trong 1 truy vấn batch duy nhất
        Map<Long, DocumentReviewSummary> ratingSummaries = new HashMap<>();
        Set<Long> allDocIds = new HashSet<>();
        popularDocuments.forEach(d -> allDocIds.add(d.getId()));
        mostViewedDocuments.forEach(d -> allDocIds.add(d.getId()));
        mostDownloadedDocuments.forEach(d -> allDocIds.add(d.getId()));
        topRatedDocuments.forEach(d -> allDocIds.add(d.getId()));
        newestDocuments.forEach(d -> allDocIds.add(d.getId()));
        recommendedDocuments.forEach(d -> allDocIds.add(d.getId()));
        continueReadingItems.forEach(v -> {
            if (v.getDocument() != null) allDocIds.add(v.getDocument().getId());
        });
        if (!allDocIds.isEmpty()) {
            documentReviewRepository.findVisibleRatingSummaries(List.copyOf(allDocIds))
                    .forEach(rating -> ratingSummaries.put(rating.documentId(),
                            new DocumentReviewSummary(
                                    rating.averageRating(), rating.reviewCount())));
        }

        long totalUsers = userRepository.count();
        long totalViews = documentRepository.sumViewCount();
        long totalDownloads = documentRepository.sumDownloadCount();
        long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);

        // home.html không render carousel featuredSlides — tránh truy vấn DB thừa trên mỗi lượt mở trang chủ
        model.addAttribute("featuredSlides", List.of());
        model.addAttribute("featuredDocuments", popularDocuments.stream().limit(4).toList());
        model.addAttribute("newestDocuments", newestDocuments);
        model.addAttribute("popularDocuments", popularDocuments);
        model.addAttribute("mostViewedDocuments", mostViewedDocuments);
        model.addAttribute("mostDownloadedDocuments", mostDownloadedDocuments);
        model.addAttribute("topRatedDocuments", topRatedDocuments);
        model.addAttribute("techDocuments", popularDocuments);
        model.addAttribute("recommendedDocuments", recommendedDocuments);
        model.addAttribute("recommendationReasons", recommendationReasons);
        model.addAttribute("recommendationPersonalized", recommendationPersonalized);
        model.addAttribute("continueReadingItems", continueReadingItems);
        model.addAttribute("bookmarkedDocIds", bookmarkedDocIds);
        model.addAttribute("ratingSummaries", ratingSummaries);
        model.addAttribute("exploreCategories", activeCategories);
        model.addAttribute("categoryCounts", categoryCounts);
        model.addAttribute("publishedDocumentCount", publishedCount);
        model.addAttribute("activeCategoryCount", activeCategories.size());
        model.addAttribute("totalViews", totalViews);
        model.addAttribute("totalDownloads", totalDownloads);
        model.addAttribute("totalUsers", totalUsers);

        auditLogs.record(AuditAction.HOME_VIEWED,
                AuditTargetType.PAGE, null, "Trang chủ",
                "Xem trang chủ EduRepo", AuditResult.SUCCESS);
        return "public/home";
    }

    private List<Document> hydrateOrderedPublished(List<Long> orderedIds) {
        if (orderedIds == null || orderedIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Document> byId = new HashMap<>();
        documentRepository.findByIdInAndStatus(orderedIds, DocumentStatus.PUBLISHED)
                .forEach(doc -> byId.put(doc.getId(), doc));
        return orderedIds.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    /**
     * Endpoint API hỗ trợ tìm kiếm nhanh (Autocomplete Suggestions) trên Hero Search Bar.
     * Trả về danh sách tài liệu và danh mục phù hợp theo thời gian thực.
     */
    @GetMapping(value = "/api/search/suggestions", produces = "application/json")
    @ResponseBody
    public Map<String, Object> searchSuggestions(@RequestParam(defaultValue = "") String keyword) {
        Map<String, Object> result = new HashMap<>();
        if (keyword == null || keyword.trim().isEmpty()) {
            result.put("documents", Collections.emptyList());
            result.put("categories", Collections.emptyList());
            return result;
        }
        String cleanKeyword = keyword.trim().replaceAll("\\s+", " ").toLowerCase();
        String foldedKeyword = SearchTextNormalizer.fold(cleanKeyword);
        List<String> tokens = SearchTextNormalizer.tokenizeVietnameseLike(cleanKeyword, 3);

        // 1. Tìm tài liệu đã công bố khớp từ khóa (hỗ trợ nhiều từ & đ/d)
        var rawSuggestions = tokens.size() >= 2
                ? documentRepository.findPublishedSuggestionsByTokens(
                        tokens.get(0),
                        tokens.size() > 1 ? tokens.get(1) : "",
                        tokens.size() > 2 ? tokens.get(2) : "",
                        PageRequest.of(0, 4))
                : documentRepository.findPublishedSuggestions(
                        SearchTextNormalizer.escapeLikeVietnamese(cleanKeyword), PageRequest.of(0, 4));
        var docList = rawSuggestions.stream().map(d -> {
            Map<String, Object> m = new HashMap<>();
            m.put("id", d.id());
            m.put("title", d.title());
            m.put("category", d.categoryName() != null ? d.categoryName() : "Học liệu");
            m.put("author", d.authorName() != null ? d.authorName() : "");
            String ft = d.fileType() != null ? d.fileType().toLowerCase() : "";
            String badge = ft.contains("pdf") ? "PDF" : (ft.contains("docx") || ft.contains("word") ? "DOCX" : (ft.contains("txt") || ft.contains("text/plain") ? "TXT" : "DOC"));
            m.put("fileType", badge);
            return m;
        }).toList();
        result.put("documents", docList);

        // 2. Tìm danh mục khớp từ khóa (không phân biệt dấu tiếng Việt & đ/d)
        var catList = categoryService.findActive().stream()
                .filter(c -> c.getName() != null && (c.getName().toLowerCase().contains(cleanKeyword)
                        || (!foldedKeyword.isEmpty() && SearchTextNormalizer.fold(c.getName()).contains(foldedKeyword))))
                .limit(4)
                .map(c -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", c.getId());
                    m.put("name", c.getName());
                    return m;
                }).toList();
        result.put("categories", catList);

        return result;
    }

    /**
     * Trang dashboard: chuyển hướng người dùng đến giao diện phù hợp theo vai trò.
     *
     * <ul>
     *   <li>ADMIN → {@code /admin/dashboard}</li>
     *   <li>REVIEWER → {@code /reviews/pending}</li>
     *   <li>SUBMITTER → {@code /documents}</li>
     *   <li>Còn lại → bảng điều khiển cá nhân {@code /user/dashboard}</li>
     * </ul>
     *
     * @param authentication Thông tin xác thực của người dùng hiện tại.
     * @return URL chuyển hướng.
     */
    @GetMapping("/dashboard")
    public String dashboard(Authentication authentication) {
        if (hasRole(authentication, "ROLE_ADMIN")) return "redirect:/admin/dashboard";
        if (hasRole(authentication, "ROLE_REVIEWER")) return "redirect:/reviews/pending";
        if (hasRole(authentication, "ROLE_SUBMITTER")) return "redirect:/documents";
        return "redirect:/user/dashboard";
    }

    /**
     * Kho tài liệu công khai – hỗ trợ tìm kiếm và lọc đa tiêu chí.
     *
     * @param keyword       Từ khóa tìm kiếm (tiêu đề, mô tả, từ khóa tài liệu).
     * @param categoryId    ID danh mục cần lọc (null = tất cả).
     * @param resourceType  Loại tài nguyên (giáo trình, bài giảng, luận văn, v.v.).
     * @param educationLevel Cấp học (đại học, cao học, v.v.).
     * @param languageCode  Mã ngôn ngữ ("vi", "en", hoặc rỗng = tất cả).
     * @param page          Số trang (bắt đầu từ 0).
     * @param model         Model Thymeleaf.
     * @return View template {@code public/repository}.
     */
    @GetMapping("/repository")
    public String repository(@RequestParam(defaultValue = "") String keyword,
                             @RequestParam(required = false) Long categoryId,
                             @RequestParam(required = false) Long facultyId,
                             @RequestParam(required = false) Long departmentId,
                             @RequestParam(defaultValue = "") String resourceType,
                             @RequestParam(defaultValue = "") String educationLevel,
                             @RequestParam(defaultValue = "") String languageCode,
                             @RequestParam(defaultValue = "newest") String sort,
                             @RequestParam(defaultValue = "0") int page,
                             Model model, HttpServletResponse response) {
        LearningResourceType selectedType;
        try {
            selectedType = switch (resourceType.trim()) {
                case "" -> null;
                case "EXAM_QUESTION" -> LearningResourceType.EXERCISE;
                case "THESIS" -> LearningResourceType.RESEARCH_PAPER;
                case "REFERENCE_BOOK" -> LearningResourceType.GUIDE;
                default -> LearningResourceType.valueOf(resourceType.trim());
            };
        } catch (IllegalArgumentException exception) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            model.addAttribute("message", "Loại tài liệu không hợp lệ.");
            return "error/400";
        }

        EducationLevel selectedLevel;
        try {
            String trimmedLevel = educationLevel == null ? "" : educationLevel.trim();
            selectedLevel = trimmedLevel.isEmpty() ? null : EducationLevel.valueOf(trimmedLevel);
        } catch (IllegalArgumentException exception) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            model.addAttribute("message", "Trình độ học liệu không hợp lệ.");
            return "error/400";
        }

        String selectedSort = sort == null ? "newest" : sort.trim();
        Sort order = switch (selectedSort) {
            case "newest" -> Sort.by(Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
            case "most-viewed" -> Sort.by(Sort.Order.desc("viewCount"), Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
            case "most-downloaded" -> Sort.by(Sort.Order.desc("downloadCount"), Sort.Order.desc("publishedAt"), Sort.Order.desc("id"));
            case "top-rated", "medium-rated", "low-rated" -> Sort.unsorted();
            case "title-asc" -> JpaSort.unsafe(Sort.Direction.ASC, "lower(trim(d.title))")
                    .and(Sort.by(Sort.Order.asc("id")));
            case "title-desc" -> JpaSort.unsafe(Sort.Direction.DESC, "lower(trim(d.title))")
                    .and(Sort.by(Sort.Order.desc("id")));
            default -> null;
        };
        if (order == null) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            model.addAttribute("message", "Cách sắp xếp không hợp lệ.");
            return "error/400";
        }
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), 12, order);
        Page<Document> documents = searchRepositoryPage(keyword, categoryId, facultyId, departmentId, selectedType,
                selectedLevel, languageCode, selectedSort, pageRequest);
        int lastPage = Math.max(0, documents.getTotalPages() - 1);
        if (pageRequest.getPageNumber() > lastPage) {
            documents = searchRepositoryPage(keyword, categoryId, facultyId, departmentId, selectedType,
                    selectedLevel, languageCode, selectedSort, pageRequest.withPage(lastPage));
        }
        boolean hasActiveFilters = (keyword != null && !keyword.isBlank()) || categoryId != null
                || facultyId != null || departmentId != null
                || selectedType != null || selectedLevel != null
                || (languageCode != null && !languageCode.isBlank()) || !"newest".equals(selectedSort);
        List<Document> featuredDocuments = hasActiveFilters ? List.of()
                : documentRepository.findByStatusOrderByViewCountDesc(DocumentStatus.PUBLISHED,
                        PageRequest.of(0, 3));
        Set<Long> featuredIds = featuredDocuments.stream().map(Document::getId).collect(java.util.stream.Collectors.toSet());
        List<Document> recentDocuments = hasActiveFilters ? List.of()
                : documentRepository.findByStatusOrderByUpdatedAtDesc(DocumentStatus.PUBLISHED,
                        PageRequest.of(0, 6)).stream().filter(document -> !featuredIds.contains(document.getId()))
                        .limit(3).toList();
        model.addAttribute("activeNav", "repository");
        model.addAttribute("documents", documents);
        model.addAttribute("featuredDocuments", featuredDocuments);
        model.addAttribute("recentDocuments", recentDocuments);
        model.addAttribute("publishedCount", documentRepository.countByStatus(DocumentStatus.PUBLISHED));
        model.addAttribute("hasActiveFilters", hasActiveFilters);
        Map<Long, DocumentRatingSummary> ratings = new LinkedHashMap<>();
        Set<Long> visibleIds = new HashSet<>();
        documents.getContent().forEach(document -> visibleIds.add(document.getId()));
        featuredDocuments.forEach(document -> visibleIds.add(document.getId()));
        recentDocuments.forEach(document -> visibleIds.add(document.getId()));
        if (!visibleIds.isEmpty()) {
            documentReviewRepository.findVisibleRatingSummaries(
                    List.copyOf(visibleIds))
                    .forEach(rating -> ratings.put(rating.documentId(), rating));
        }
        String selectedFacultyName = null;
        if (facultyId != null) {
            selectedFacultyName = facultyRepository != null
                    ? facultyRepository.findById(facultyId).map(f -> f.getName()).orElse("Khoa #" + facultyId)
                    : "Khoa #" + facultyId;
        }
        String selectedDepartmentName = null;
        if (departmentId != null) {
            selectedDepartmentName = departmentRepository != null
                    ? departmentRepository.findById(departmentId).map(d -> d.getName()).orElse("Bộ môn #" + departmentId)
                    : "Bộ môn #" + departmentId;
        }
        model.addAttribute("documentRatings", ratings);
        model.addAttribute("categories", categoryService.findActive());
        model.addAttribute("keyword", keyword);
        model.addAttribute("selectedCategoryId", categoryId);
        model.addAttribute("selectedFacultyId", facultyId);
        model.addAttribute("selectedFacultyName", selectedFacultyName);
        model.addAttribute("selectedDepartmentId", departmentId);
        model.addAttribute("selectedDepartmentName", selectedDepartmentName);
        model.addAttribute("selectedResourceType", selectedType);
        model.addAttribute("selectedEducationLevel", selectedLevel);
        model.addAttribute("selectedLanguageCode", languageCode);
        model.addAttribute("selectedSort", selectedSort);
        model.addAttribute("resourceTypes", LearningResourceType.values());
        model.addAttribute("educationLevels", EducationLevel.values());
        auditLogs.record(AuditAction.REPOSITORY_VIEWED,
                AuditTargetType.PAGE, null, "Kho tài liệu",
                keyword == null || keyword.isBlank() ? "Xem kho tài liệu"
                        : "Tìm trong kho tài liệu với từ khóa: " + keyword.trim(),
                AuditResult.SUCCESS);
        return "public/repository";
    }

    private Page<Document> searchRepositoryPage(String keyword, Long categoryId, Long facultyId, Long departmentId,
                                                LearningResourceType resourceType, EducationLevel educationLevel,
                                                String languageCode, String sort, PageRequest pageRequest) {
        if ("top-rated".equals(sort) || "medium-rated".equals(sort) || "low-rated".equals(sort)) {
            List<String> tokens = SearchTextNormalizer.tokenizeVietnameseLike(keyword, 4);
            String normalizedLang = languageCode == null ? "" : languageCode.trim();
            Page<Document> rawPage;
            if ("medium-rated".equals(sort)) {
                rawPage = documentRepository.searchPublishedMediumRated(
                        SearchTextNormalizer.escapeLikeVietnamese(keyword), categoryId, resourceType,
                        educationLevel, normalizedLang, pageRequest);
            } else if ("low-rated".equals(sort)) {
                rawPage = documentRepository.searchPublishedLowRated(
                        SearchTextNormalizer.escapeLikeVietnamese(keyword), categoryId, resourceType,
                        educationLevel, normalizedLang, pageRequest);
            } else if (facultyId == null && departmentId == null && tokens.size() <= 1) {
                rawPage = documentRepository.searchPublishedTopRated(
                        SearchTextNormalizer.escapeLikeVietnamese(keyword), categoryId, resourceType,
                        educationLevel, normalizedLang, pageRequest);
            } else {
                String t1 = tokens.isEmpty() ? "" : tokens.get(0);
                String t2 = tokens.size() > 1 ? tokens.get(1) : "";
                String t3 = tokens.size() > 2 ? tokens.get(2) : "";
                String t4 = tokens.size() > 3 ? tokens.get(3) : "";
                rawPage = documentRepository.searchPublishedTopRatedWithOrganization(
                        t1, t2, t3, t4, categoryId, facultyId, departmentId, resourceType,
                        educationLevel, normalizedLang, pageRequest);
            }
            if (rawPage.isEmpty()) {
                return rawPage;
            }
            List<Long> orderedIds = rawPage.getContent().stream().map(Document::getId).toList();
            List<Document> hydrated = hydrateOrderedPublished(orderedIds);
            return hydrated.isEmpty() ? rawPage : new PageImpl<>(hydrated, rawPage.getPageable(), rawPage.getTotalElements());
        }
        return documentService.searchPublished(keyword, categoryId, facultyId, departmentId, resourceType,
                educationLevel, null, languageCode, pageRequest);
    }

    /**
     * Trang chi tiết tài liệu công khai.
     *
     * <p>Chỉ hiển thị tài liệu ở trạng thái PUBLISHED. Tự động ghi nhận lượt xem
     * và hoạt động người dùng. Hiển thị form đánh giá nếu người dùng đã đăng nhập.</p>
     *
     * @param id        ID tài liệu.
     * @param principal Người dùng hiện tại (null nếu chưa đăng nhập).
     * @param model     Model Thymeleaf.
     * @return View template {@code public/document-detail}.
     * @throws ResourceNotFoundException Nếu tài liệu chưa được công bố.
     */
    @GetMapping("/repository/{id}")
    public String publicDetail(@PathVariable Long id,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               Model model) {
        Document document = documentService.findById(id);
        if (document.getStatus() != DocumentStatus.PUBLISHED) {
            throw new ResourceNotFoundException("Tài liệu chưa được công bố");
        }
        Long userId = principal == null ? null : principal.getId();
        if (interactionService != null) {
            interactionService.recordViewIfEligible(
                    id, userId, requestProvider != null ? requestProvider.getIfAvailable() : null);
        } else {
            documentService.recordView(id);
        }
        document = documentService.findById(id);
        userActivityService.recordView(userId, id);
        model.addAttribute("document", document);
        model.addAttribute("bookmarked", libraryService.isBookmarked(userId, id));
        model.addAttribute("userCollections", userId == null ? List.of() : libraryService.collections(userId));
        model.addAttribute("recommendations", libraryService.recommend(userId, document, 4));
        var ownReview = documentReviewService.findOwn(id, userId).orElse(null);
        DocumentReviewForm reviewForm = new DocumentReviewForm();
        if (ownReview != null) {
            reviewForm.setRating(ownReview.getRating());
            reviewForm.setComment(ownReview.getComment());
            reviewForm.setHelpful(ownReview.isHelpful());
            reviewForm.setEasyToUnderstand(ownReview.isEasyToUnderstand());
            reviewForm.setOnTopic(ownReview.isOnTopic());
            reviewForm.setGoodFileQuality(ownReview.isGoodFileQuality());
        }
        model.addAttribute("reviewSummary", documentReviewService.summary(id));
        model.addAttribute("documentReviews", documentReviewService.visibleComments(id));
        model.addAttribute("ownReview", ownReview);
        model.addAttribute("documentReviewForm", reviewForm);
        model.addAttribute("documentReportForm", new DocumentReportForm());
        model.addAttribute("reportReasons", DocumentReportReason.values());
        populateDocumentSeoAttributes(document, model);
        auditLogs.record(AuditAction.DOCUMENT_DETAIL_VIEWED,
                AuditTargetType.DOCUMENT, document.getId(), document.getTitle(),
                "Xem chi tiết tài liệu: " + document.getTitle(),
                AuditResult.SUCCESS);
        return "public/document-detail";
    }

    private void populateDocumentSeoAttributes(Document document, Model model) {
        HttpServletRequest req = requestProvider != null ? requestProvider.getIfAvailable() : null;
        String baseUrl = "";
        if (req != null) {
            try {
                baseUrl = org.springframework.web.servlet.support.ServletUriComponentsBuilder.fromRequestUri(req)
                        .replacePath(req.getContextPath())
                        .replaceQuery(null)
                        .build()
                        .toUriString();
                if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            } catch (Exception ignored) {
                baseUrl = "";
            }
        }
        String canonicalUrl = baseUrl + "/repository/" + document.getId();
        String ogImageUrl = baseUrl + "/repository/" + document.getId() + "/cover";
        String rawDesc = (document.getDescription() != null && !document.getDescription().isBlank())
                ? document.getDescription().trim()
                : (document.getSummary() != null && !document.getSummary().isBlank()
                        ? document.getSummary().trim()
                        : "Học liệu học thuật số đã kiểm duyệt trên EduRepo.");
        String ogDescription = rawDesc.length() > 160 ? rawDesc.substring(0, 157).trim() + "..." : rawDesc;

        Map<String, Object> ld = new LinkedHashMap<>();
        ld.put("@context", "https://schema.org");
        ld.put("@type", document.getLearningResourceType() == LearningResourceType.RESEARCH_PAPER
                ? "ScholarlyArticle" : "LearningResource");
        ld.put("name", document.getTitle());
        ld.put("description", ogDescription);
        ld.put("url", canonicalUrl);
        ld.put("image", ogImageUrl);
        if (document.getAuthorName() != null && !document.getAuthorName().isBlank()) {
            ld.put("author", Map.of("@type", "Person", "name", document.getAuthorName().trim()));
        }
        if (document.getPublishedAt() != null) {
            ld.put("datePublished", document.getPublishedAt().toLocalDate().toString());
        }
        if (document.getLanguageCode() != null && !document.getLanguageCode().isBlank()) {
            ld.put("inLanguage", document.getLanguageCode().trim());
        }
        if (document.getLearningResourceType() != null) {
            ld.put("learningResourceType", document.getLearningResourceType().getLabel());
        }
        if (document.getEducationLevel() != null) {
            ld.put("educationalLevel", document.getEducationLevel().getLabel());
        }
        if (document.getKeywords() != null && !document.getKeywords().isBlank()) {
            ld.put("keywords", document.getKeywords().trim());
        }
        if (document.getCategory() != null && document.getCategory().getName() != null) {
            ld.put("about", document.getCategory().getName());
        }
        ld.put("publisher", Map.of("@type", "Organization", "name", "EduRepo"));

        String jsonLd = "{}";
        try {
            jsonLd = new tools.jackson.databind.ObjectMapper()
                    .writeValueAsString(ld)
                    .replace("</", "<\\/");
        } catch (Exception ignored) {
            jsonLd = "{}";
        }
        model.addAttribute("canonicalUrl", canonicalUrl);
        model.addAttribute("ogDescription", ogDescription);
        model.addAttribute("ogImageUrl", ogImageUrl);
        model.addAttribute("documentJsonLd", jsonLd);
    }

    private boolean hasRole(Authentication authentication, String role) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals(role));
    }
}
