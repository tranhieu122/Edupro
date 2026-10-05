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
import com.hieu.edurepo.dto.DocumentReviewForm;
import com.hieu.edurepo.dto.DocumentReportForm;
import com.hieu.edurepo.enums.DocumentReportReason;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private final com.hieu.edurepo.service.AuditLogService auditLogs;
    private final com.hieu.edurepo.service.UserActivityService userActivityService;
    private final com.hieu.edurepo.repository.UserRepository userRepository;
    private final com.hieu.edurepo.repository.CourseRepository courseRepository;
    private final com.hieu.edurepo.service.FeaturedContentService featuredContentService;

    /**
     * Khởi tạo HomeController với đầy đủ các dịch vụ tài liệu, danh mục, thư viện, đánh giá, kiểm toán và nội dung nổi bật.
     *
     * @param documentService Dịch vụ quản lý tài liệu
     * @param categoryService Dịch vụ quản lý danh mục
     * @param documentRepository Repository thao tác bảng tài liệu
     * @param libraryService Dịch vụ bộ sưu tập và đánh dấu tài liệu cá nhân
     * @param documentReviewService Dịch vụ đánh giá nhận xét học liệu
     * @param auditLogs Dịch vụ ghi nhận lịch sử kiểm toán
     * @param userActivityService Dịch vụ ghi nhận lịch sử xem và tương tác của người dùng
     * @param userRepository Repository người dùng
     * @param courseRepository Repository khóa học
     * @param featuredContentService Dịch vụ nội dung trình chiếu nổi bật
     */
    public HomeController(DocumentService documentService, CategoryService categoryService,
                          DocumentRepository documentRepository, LibraryService libraryService,
                          DocumentReviewService documentReviewService,
                          com.hieu.edurepo.service.AuditLogService auditLogs,
                          com.hieu.edurepo.service.UserActivityService userActivityService,
                          com.hieu.edurepo.repository.UserRepository userRepository,
                          com.hieu.edurepo.repository.CourseRepository courseRepository,
                          com.hieu.edurepo.service.FeaturedContentService featuredContentService) {
        this.documentService = documentService;
        this.categoryService = categoryService;
        this.documentRepository = documentRepository;
        this.libraryService = libraryService;
        this.documentReviewService = documentReviewService;
        this.auditLogs = auditLogs;
        this.userActivityService = userActivityService;
        this.userRepository = userRepository;
        this.courseRepository = courseRepository;
        this.featuredContentService = featuredContentService;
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

        // 1. Học liệu mới nhất (Newest / Fresh releases)
        List<Document> newestDocuments = documentService.searchPublished("",
                PageRequest.of(0, 8, Sort.by(Sort.Direction.DESC, "publishedAt"))).getContent();

        // 2. Học liệu nổi bật / Xem nhiều & tải nhiều (Most popular)
        List<Document> popularDocuments = documentRepository.findTop8ByStatusOrderByDownloadCountDescViewCountDescPublishedAtDesc(DocumentStatus.PUBLISHED);
        if (popularDocuments.isEmpty()) {
            popularDocuments = newestDocuments;
        }

        // 3. Học liệu theo chủ đề công nghệ / AI (Trending tech & topics)
        List<Document> techDocuments = documentService.searchPublished("Công nghệ",
                PageRequest.of(0, 4, Sort.by(Sort.Direction.DESC, "viewCount"))).getContent();
        if (techDocuments.isEmpty() && popularDocuments.size() > 3) {
            techDocuments = popularDocuments.stream().skip(3).limit(4).toList();
        }

        // 4. Đề xuất cá nhân hóa (Dành cho bạn)
        List<Document> recommendedDocuments = null;
        if (authentication != null && authentication.getPrincipal() instanceof CustomUserPrincipal principal) {
            var recentViews = userActivityService.recentlyViewed(principal.getId());
            if (recentViews != null && !recentViews.isEmpty()) {
                List<Long> catIds = recentViews.stream()
                        .map(v -> v.getDocument() != null ? v.getDocument().getCategory() : null)
                        .filter(java.util.Objects::nonNull)
                        .map(Category::getId)
                        .distinct()
                        .toList();
                if (!catIds.isEmpty()) {
                    recommendedDocuments = documentRepository.findRecommendedByCategories(catIds, null, PageRequest.of(0, 4));
                }
            }
        }
        if (recommendedDocuments == null || recommendedDocuments.isEmpty()) {
            recommendedDocuments = popularDocuments.stream().limit(4).toList();
        }

        // 5. Tổng hợp đánh giá sao (Ratings) thực tế cho các tài liệu hiển thị
        Map<Long, com.hieu.edurepo.dto.DocumentReviewSummary> ratingSummaries = new java.util.HashMap<>();
        java.util.Set<Document> allDocs = new java.util.HashSet<>();
        allDocs.addAll(popularDocuments);
        allDocs.addAll(newestDocuments);
        allDocs.addAll(techDocuments);
        allDocs.addAll(recommendedDocuments);
        for (Document d : allDocs) {
            try {
                ratingSummaries.put(d.getId(), documentReviewService.summary(d.getId()));
            } catch (Exception ignored) {}
        }

        long totalUsers = userRepository.count();
        long totalViews = documentRepository.sumViewCount();
        long totalDownloads = documentRepository.sumDownloadCount();
        long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);

        // Khóa học Coursera-Style:
        // Track 1: Chuyên đề Lập trình / Kỹ sư phần mềm Java (Tối đa 4 khóa)
        List<com.hieu.edurepo.entity.Course> javaCourses = courseRepository.findTopPublishedByKeyword("Java", PageRequest.of(0, 4));
        if (javaCourses.isEmpty()) {
            javaCourses = courseRepository.findTopPublished(PageRequest.of(0, 4));
        }

        // Track 2: Khóa học trực tuyến nổi bật dành cho bạn (Tối đa 4 khóa)
        List<com.hieu.edurepo.entity.Course> allPublished = courseRepository.findTopPublished(PageRequest.of(0, 8));
        List<com.hieu.edurepo.entity.Course> recommendedCourses = new java.util.ArrayList<>();
        for (com.hieu.edurepo.entity.Course c : allPublished) {
            boolean alreadyInJava = false;
            for (com.hieu.edurepo.entity.Course jc : javaCourses) {
                if (jc.getId().equals(c.getId())) {
                    alreadyInJava = true;
                    break;
                }
            }
            if (!alreadyInJava) {
                recommendedCourses.add(c);
            }
            if (recommendedCourses.size() == 4) break;
        }
        if (recommendedCourses.isEmpty()) {
            recommendedCourses = allPublished.stream().limit(4).toList();
        }

        List<com.hieu.edurepo.dto.FeaturedSlideDto> featuredSlides = featuredContentService.getFeaturedSlides();
        model.addAttribute("featuredSlides", featuredSlides);
        model.addAttribute("javaCourses", javaCourses);
        model.addAttribute("recommendedCourses", recommendedCourses);
        model.addAttribute("featuredDocuments", newestDocuments.stream().limit(3).toList());
        model.addAttribute("newestDocuments", newestDocuments);
        model.addAttribute("popularDocuments", popularDocuments.stream().limit(6).toList());
        model.addAttribute("techDocuments", techDocuments.stream().limit(4).toList());
        model.addAttribute("recommendedDocuments", recommendedDocuments);
        model.addAttribute("ratingSummaries", ratingSummaries);
        model.addAttribute("exploreCategories", activeCategories);
        model.addAttribute("categoryCounts", categoryCounts);
        model.addAttribute("publishedDocumentCount", publishedCount);
        model.addAttribute("activeCategoryCount", activeCategories.size());
        model.addAttribute("totalViews", totalViews);
        model.addAttribute("totalDownloads", totalDownloads);
        model.addAttribute("totalUsers", totalUsers);

        auditLogs.record(com.hieu.edurepo.enums.AuditAction.HOME_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Trang chủ",
                "Xem trang chủ EduRepo", com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "public/home";
    }

    /**
     * Endpoint API hỗ trợ tìm kiếm nhanh (Autocomplete Suggestions) trên Hero Search Bar.
     * Trả về danh sách tài liệu và danh mục phù hợp theo thời gian thực.
     */
    @GetMapping(value = "/api/search/suggestions", produces = "application/json")
    @org.springframework.web.bind.annotation.ResponseBody
    public java.util.Map<String, Object> searchSuggestions(@RequestParam(defaultValue = "") String keyword) {
        java.util.Map<String, Object> result = new java.util.HashMap<>();
        if (keyword == null || keyword.trim().isEmpty()) {
            result.put("documents", java.util.Collections.emptyList());
            result.put("categories", java.util.Collections.emptyList());
            return result;
        }
        String cleanKeyword = keyword.trim().toLowerCase();

        // 1. Tìm tài liệu đã công bố khớp từ khóa
        var docsPage = documentService.searchPublished(cleanKeyword, PageRequest.of(0, 4, Sort.by(Sort.Direction.DESC, "viewCount")));
        var docList = docsPage.getContent().stream().map(d -> {
            java.util.Map<String, Object> m = new java.util.HashMap<>();
            m.put("id", d.getId());
            m.put("title", d.getTitle());
            m.put("category", d.getCategory() != null ? d.getCategory().getName() : "Học liệu");
            m.put("author", d.getAuthorName() != null ? d.getAuthorName() : "");
            m.put("fileType", d.getFileType() != null && d.getFileType().toLowerCase().contains("pdf") ? "PDF" : "DOC");
            return m;
        }).toList();
        result.put("documents", docList);

        // 2. Tìm danh mục khớp từ khóa
        var catList = categoryService.findActive().stream()
                .filter(c -> c.getName() != null && c.getName().toLowerCase().contains(cleanKeyword))
                .limit(4)
                .map(c -> {
                    java.util.Map<String, Object> m = new java.util.HashMap<>();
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
     *   <li>Còn lại → trang chủ {@code /}</li>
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
        return "redirect:/";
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
                             @RequestParam(required = false) LearningResourceType resourceType,
                             @RequestParam(required = false) EducationLevel educationLevel,
                             @RequestParam(defaultValue = "") String languageCode,
                             @RequestParam(defaultValue = "0") int page,
                             Model model) {
        int safePage = Math.max(page, 0);
        Page<Document> documents = documentService.searchPublished(keyword, categoryId, resourceType,
                educationLevel, null, languageCode,
                PageRequest.of(safePage, 12, Sort.by(Sort.Direction.DESC, "publishedAt")));
        model.addAttribute("documents", documents);
        model.addAttribute("categories", categoryService.findActive());
        model.addAttribute("keyword", keyword);
        model.addAttribute("selectedCategoryId", categoryId);
        model.addAttribute("selectedResourceType", resourceType);
        model.addAttribute("selectedEducationLevel", educationLevel);
        model.addAttribute("selectedLanguageCode", languageCode);
        model.addAttribute("resourceTypes", LearningResourceType.values());
        model.addAttribute("educationLevels", EducationLevel.values());
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.REPOSITORY_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Kho tài liệu",
                keyword == null || keyword.isBlank() ? "Xem kho tài liệu"
                        : "Tìm trong kho tài liệu với từ khóa: " + keyword.trim(),
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "public/repository";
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
        documentService.recordView(id);
        document = documentService.findById(id);
        Long userId = principal == null ? null : principal.getId();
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
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.DOCUMENT_DETAIL_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.DOCUMENT, document.getId(), document.getTitle(),
                "Xem chi tiết tài liệu: " + document.getTitle(),
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "public/document-detail";
    }

    private boolean hasRole(Authentication authentication, String role) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals(role));
    }
}
