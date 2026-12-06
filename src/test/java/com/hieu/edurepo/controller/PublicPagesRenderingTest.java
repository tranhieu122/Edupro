package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.data.domain.Page;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Kiểm thử tích hợp kết xuất giao diện các trang công khai và khu vực quản trị (Public & Workspace Pages Rendering Test).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Toàn bộ các trang công khai (Trang chủ, Kho học liệu, Đăng nhập, Đăng ký, Quên mật khẩu, Chi tiết tài liệu) render mã HTML và template Thymeleaf trơn tru.</li>
 *   <li>Khả năng tiếp cận (Accessibility / ARIA): Carousel nổi bật có đầy đủ thẻ vai trò aria-roledescription và aria-label.</li>
 *   <li>Tài nguyên tĩnh (CSS, JS ES Modules) được phân phát chính xác qua máy chủ web với HTTP 200.</li>
 *   <li>Các trang chức năng phân quyền quản trị (Admin Dashboard, User Management, Category, Review Workflow) hiển thị đầy đủ form và CSRF token.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicPagesRenderingTest {

    @Test
    @WithMockUser
    void removedCoursePagesAreNotAvailable() throws Exception {
        mockMvc.perform(get("/courses")).andExpect(status().isNotFound());
        mockMvc.perform(get("/my-courses")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/courses")).andExpect(status().isNotFound());
    }

    @Test
    void repositoryAcceptsLegacyLinksAndKeepsFiltersOnOutOfRangePages() throws Exception {
        String[][] types = {
                {"EXAM_QUESTION", "EXERCISE"},
                {"THESIS", "RESEARCH_PAPER"},
                {"REFERENCE_BOOK", "GUIDE"}
        };
        for (String[] type : types) {
            mockMvc.perform(get("/repository")
                            .param("resourceType", type[0])
                            .param("languageCode", "vi")
                            .param("page", "9999"))
                    .andExpect(status().isOk())
                    .andExpect(model().attribute("selectedResourceType", LearningResourceType.valueOf(type[1])))
                    .andExpect(model().attribute("selectedLanguageCode", "vi"))
                    .andExpect(result -> {
                        Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                        assertEquals(Math.max(0, page.getTotalPages() - 1), page.getNumber());
                    });
        }

        mockMvc.perform(get("/repository").param("resourceType", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("error/400"));
        mockMvc.perform(get("/repository").param("sort", "unknown"))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("error/400"));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentReviewRepository documentReviewRepository;

    @Test
    @Transactional
    void coverRouteDoesNotExposeUnpublishedDocument() throws Exception {
        Document draft = new Document();
        draft.setTitle("Private cover fixture");
        draft.setStatus(DocumentStatus.DRAFT);
        draft = documentRepository.saveAndFlush(draft);
        mockMvc.perform(get("/repository/{id}/cover", draft.getId()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/documents/{id}/cover", draft.getId()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/reviews/{id}/cover", draft.getId()))
                .andExpect(status().is3xxRedirection());

        draft.setStatus(DocumentStatus.PUBLISHED);
        documentRepository.saveAndFlush(draft);
        mockMvc.perform(get("/repository/{id}/cover", draft.getId()))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Document-Cover-State", "unavailable"))
                .andExpect(content().contentTypeCompatibleWith("image/svg+xml"))
                .andExpect(content().string(containsString("TỆP")));
        draft.setFileName("legacy.docx");
        documentRepository.saveAndFlush(draft);
        mockMvc.perform(get("/repository/{id}/cover", draft.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("DOCX")));
        draft.setFileName("legacy.txt");
        documentRepository.saveAndFlush(draft);
        mockMvc.perform(get("/repository/{id}/cover", draft.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("TXT")));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void coverBackfillKeepsCsrfProtection() throws Exception {
        mockMvc.perform(post("/admin/document-covers/backfill").param("page", "0"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/document-covers/backfill").param("page", "0").with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/document-covers"));
    }

    @Test
    @Transactional
    void repositoryNameSortIgnoresLetterCaseInBothDirections() throws Exception {
        String marker = "name-sort-" + System.nanoTime();
        for (String title : new String[]{"alpha " + marker, "Beta " + marker, "charlie " + marker}) {
            Document document = new Document();
            document.setTitle(title);
            document.setStatus(DocumentStatus.PUBLISHED);
            documentRepository.saveAndFlush(document);
        }

        mockMvc.perform(get("/repository").param("keyword", marker).param("sort", "title-asc"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                    assertEquals("alpha " + marker, ((Document) page.getContent().get(0)).getTitle());
                    assertEquals("Beta " + marker, ((Document) page.getContent().get(1)).getTitle());
                });
        mockMvc.perform(get("/repository").param("keyword", marker).param("sort", "title-desc"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                    assertEquals("charlie " + marker, ((Document) page.getContent().get(0)).getTitle());
                    assertEquals("Beta " + marker, ((Document) page.getContent().get(1)).getTitle());
                });
    }

    @Test
    @Transactional
    void repositorySortsAllFilteredDocumentsByViewsAndVisibleRating() throws Exception {
        String marker = "sort-fixture-" + System.nanoTime();
        User reviewer = new User();
        reviewer.setUsername(marker);
        reviewer.setEmail(marker + "@example.test");
        reviewer.setPassword("encoded-pass");
        reviewer.setFullName("Người đánh giá");
        reviewer = userRepository.saveAndFlush(reviewer);

        Document popular = new Document();
        popular.setTitle(marker + " xem nhiều");
        popular.setStatus(DocumentStatus.PUBLISHED);
        popular.setViewCount(90);
        popular.setDownloadCount(2);
        popular = documentRepository.saveAndFlush(popular);

        Document highlyRated = new Document();
        highlyRated.setTitle(marker + " điểm cao");
        highlyRated.setStatus(DocumentStatus.PUBLISHED);
        highlyRated.setViewCount(3);
        highlyRated.setDownloadCount(50);
        highlyRated = documentRepository.saveAndFlush(highlyRated);

        DocumentReview lowRating = new DocumentReview();
        lowRating.setDocument(popular);
        lowRating.setUser(reviewer);
        lowRating.setRating(2);
        documentReviewRepository.saveAndFlush(lowRating);
        DocumentReview highRating = new DocumentReview();
        highRating.setDocument(highlyRated);
        highRating.setUser(reviewer);
        highRating.setRating(5);
        documentReviewRepository.saveAndFlush(highRating);

        Long popularId = popular.getId();
        Long highlyRatedId = highlyRated.getId();
        mockMvc.perform(get("/repository").param("keyword", marker).param("sort", "most-viewed"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("selectedSort", "most-viewed"))
                .andExpect(content().string(containsString("Tìm học liệu cho điều bạn muốn học")))
                .andExpect(content().string(containsString("name=\"sort\" data-document-sort")))
                .andExpect(content().string(containsString("<option value=\"most-viewed\" selected")))
                .andExpect(result -> {
                    Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                    assertEquals(popularId, ((Document) page.getContent().get(0)).getId());
                });
        mockMvc.perform(get("/repository").param("keyword", marker).param("sort", "top-rated").param("page", "9999"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("selectedSort", "top-rated"))
                .andExpect(content().string(containsString("<option value=\"top-rated\" selected")))
                .andExpect(result -> {
                    Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                    assertEquals(0, page.getNumber());
                    assertEquals(highlyRatedId, ((Document) page.getContent().get(0)).getId());
                });
        mockMvc.perform(get("/repository").param("keyword", marker).param("sort", "most-downloaded"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<option value=\"most-downloaded\" selected")))
                .andExpect(result -> {
                    Page<?> page = (Page<?>) result.getModelAndView().getModel().get("documents");
                    assertEquals(highlyRatedId, ((Document) page.getContent().get(0)).getId());
                });
    }

    @Autowired
    private DocumentViewHistoryRepository viewHistoryRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    void recentActivityHidesExtractedPdfNoise() throws Exception {
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role role = new Role();
            role.setName(RoleName.USER);
            return roleRepository.save(role);
        });
        String suffix = Long.toString(System.nanoTime());
        User reader = new User();
        reader.setUsername("activity-reader-" + suffix);
        reader.setEmail("activity-reader-" + suffix + "@example.com");
        reader.setPassword("encoded-pass");
        reader.setFullName("Người đọc");
        reader.setRoles(Set.of(userRole));
        reader = userRepository.save(reader);

        Document document = new Document();
        document.setTitle("Bài giảng Lập trình hướng đối tượng");
        document.setDescription("Tài liệu học thuật. Nội dung trích dẫn: X X X ---");
        document.setFileName("lap-trinh-huong-doi-tuong.pdf");
        document.setFileType("application/pdf");
        document.setStatus(DocumentStatus.PUBLISHED);
        document = documentRepository.save(document);

        DocumentViewHistory history = new DocumentViewHistory();
        history.setUser(reader);
        history.setDocument(document);
        viewHistoryRepository.save(history);

        mockMvc.perform(get("/library/recently-viewed").with(user(CustomUserPrincipal.from(reader))))
                .andExpect(status().isOk())
                .andExpect(view().name("library/activity"))
                .andExpect(content().string(containsString("Bài giảng Lập trình hướng đối tượng")))
                .andExpect(content().string(containsString("Mở tài liệu")))
                .andExpect(content().string(not(containsString("Nội dung trích dẫn:"))));
    }

    /**
     * Kiểm thử: Thanh điều hướng (Header) hiển thị nhãn chuẩn hóa "Tài liệu" liên kết tới kho lưu trữ.
     * <ul>
     *   <li><b>Given:</b> Giao diện trang chủ công khai của hệ thống.</li>
     *   <li><b>When:</b> Truy cập trang chủ "/".</li>
     *   <li><b>Then:</b> Header chứa liên kết điều hướng tới "/repository" với nhãn văn bản "Tài liệu" và aria-label khám phá tài liệu.</li>
     * </ul>
     */
    // Test Case: IT74
    @Test
    @DisplayName("Thanh điều hướng Header hiển thị nhãn chuẩn hóa Tài liệu")
    void headerDisplaysTaiLieuInsteadOfHocLieu() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("aria-label=\"Khám phá tài liệu\"")))
                .andExpect(content().string(containsString("href=\"/repository\" data-nav-link")))
                .andExpect(content().string(containsString("Tài liệu")));
    }

    @Test
    @DisplayName("Banner đóng góp chỉ hiển thị cho Submitter và Admin")
    void contributionBannerIsRestrictedToSubmitterAndAdmin() throws Exception {
        String bannerTitle = "Đóng góp học liệu cho cộng đồng sinh viên";

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(bannerTitle))));

        mockMvc.perform(get("/").with(user("reader").roles("USER")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(bannerTitle))))
                .andExpect(content().string(not(containsString("Đăng tải học liệu ngay"))));

        mockMvc.perform(get("/").with(user("submitter").roles("SUBMITTER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(bannerTitle)))
                .andExpect(content().string(containsString("Đăng tải học liệu ngay")));

        mockMvc.perform(get("/").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(bannerTitle)))
                .andExpect(content().string(containsString("Đăng tải học liệu ngay")));
    }

    /**
     * Kiểm thử: Toàn bộ tập hợp các trang công khai và trang thông báo lỗi render đúng template.
     * <ul>
     *   <li><b>Given:</b> Tài liệu kiểm thử giao diện đã công bố trong kho lưu trữ.</li>
     *   <li><b>When:</b> Lần lượt truy cập các URL: "/", "/login", "/login?expired", "/register", "/forgot-password", "/repository", "/repository/{id}", 404, "/access-denied", suggestions API.</li>
     *   <li><b>Then:</b> Tất cả các endpoint đều trả về mã HTTP và template tương ứng, không có lỗi phân tích cú pháp Thymeleaf.</li>
     * </ul>
     */
    // Test Case: IT74
    @Test
    @DisplayName("Toàn bộ các trang công khai và thông báo lỗi render thành công")
    void publicPagesRenderWithPublishedDocument() throws Exception {
        Document document = new Document();
        document.setTitle("Giáo trình kiểm thử giao diện");
        document.setDescription("Tài liệu mẫu dùng để xác nhận các template Thymeleaf được render thành công.");
        document.setAuthorName("EduRepo QA");
        document.setFileName("giao-trinh-kiem-thu.pdf");
        document.setFileType("application/pdf");
        document.setFileSize(1_572_864L);
        document.setStatus(DocumentStatus.PUBLISHED);
        document.setPublishedAt(LocalDateTime.now());
        Document savedDocument = documentRepository.save(document);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/home"))
                .andExpect(content().string(containsString("Học liệu đáng tin cậy")))
                .andExpect(content().string(containsString("name=\"keyword\"")))
                .andExpect(content().string(containsString("Tài liệu công khai")))
                .andExpect(content().string(not(containsString("data-document-rankings"))))
                .andExpect(content().string(containsString("/repository/" + savedDocument.getId() + "/cover")))
                .andExpect(content().string(containsString("Giáo trình kiểm thử giao diện")));

        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/login"))
                .andExpect(content().string(containsString("data-login-form")));

        mockMvc.perform(get("/login").param("expired", ""))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("auth-alert-copy")))
                .andExpect(content().string(containsString("Phiên đăng nhập đã hết hiệu lực")));

        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/register"))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("data-password-toggle")));

        mockMvc.perform(get("/forgot-password"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/forgot-password"))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        mockMvc.perform(get("/repository"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/repository"))
                .andExpect(content().string(containsString("Giáo trình kiểm thử giao diện")))
                .andExpect(content().string(containsString("data-document-card")))
                .andExpect(content().string(containsString("data-confirm-dialog")));

        mockMvc.perform(get("/repository/{id}", savedDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("public/document-detail"))
                .andExpect(content().string(containsString("Giáo trình kiểm thử giao diện")))
                .andExpect(content().string(containsString("data-share-link")));

        mockMvc.perform(get("/repository/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"))
                .andExpect(content().string(containsString("error-shell")));

        mockMvc.perform(get("/access-denied"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/access-denied"))
                .andExpect(content().string(containsString("error-shell")));

        mockMvc.perform(get("/api/search/suggestions").param("keyword", "kiểm thử"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("documents")))
                .andExpect(content().string(containsString("categories")));
    }

    /**
     * Kiểm thử: Phân phối đầy đủ và chính xác các tài nguyên tĩnh CSS và Javascript ES Modules.
     * <ul>
     *   <li><b>Given:</b> Danh sách 19 tệp CSS giao diện và module JS điều hướng, xử lý form, hành động tài liệu.</li>
     *   <li><b>When:</b> Trình duyệt gửi yêu cầu tải từng tệp tài nguyên tĩnh.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK và chứa mã nguồn import module phù hợp.</li>
     * </ul>
     */
    // Test Case: IT92
    @Test
    @DisplayName("Máy chủ phân phối chính xác toàn bộ tài nguyên CSS và Javascript Modules")
    void frontendEntryPointsAndModulesAreServed() throws Exception {
        String[] assets = {
                "/css/style.css",
                "/css/foundation.css",
                "/css/app-shell.css",
                "/css/workspace.css",
                "/css/responsive.css",
                "/css/components/header.css",
                "/css/components/footer.css",
                "/css/components/feedback.css",
                "/css/pages/repository.css",
                "/css/pages/document-detail.css",
                "/css/pages/login.css",
                "/css/pages/error-pages.css",
                "/js/main.js",
                "/js/modules/core.js",
                "/js/modules/navigation.js",
                "/js/modules/catalog.js",
                "/js/modules/auth.js",
                "/js/modules/document-actions.js",
                "/js/modules/forms.js"
        };

        for (String asset : assets) {
            mockMvc.perform(get(asset))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/css/style.css"))
                .andExpect(content().string(containsString("/* ./foundation.css */")))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        containsString("@import url(\"./foundation.css\")"))));

        mockMvc.perform(get("/js/main.js"))
                .andExpect(content().string(containsString("./modules/core.js")));

    }

    /**
     * Kiểm thử: Khu vực làm việc nội bộ (Workspace) render đúng cho quản trị viên và xử lý duyệt tài liệu.
     * <ul>
     *   <li><b>Given:</b> Tài khoản xác thực đầy đủ vai trò ADMIN, REVIEWER, SUBMITTER.</li>
     *   <li><b>When:</b> Truy cập các trang /admin/dashboard, /admin/users, /admin/categories, /documents/new, /reviews/pending, /reviews/{id} và thực hiện phê duyệt phát hành PUBLISHED.</li>
     *   <li><b>Then:</b> Render thành công các form nhập liệu, bảo vệ CSRF và cập nhật trạng thái tài liệu sang PUBLISHED.</li>
     * </ul>
     */
    // Test Case: ST66
    @Test
    @WithMockUser(roles = {"ADMIN", "REVIEWER", "SUBMITTER"})
    @DisplayName("Khu vực làm việc nội bộ render thành công cho quản trị viên và quy trình phê duyệt")
    void workspacePagesRenderForAdmin() throws Exception {
        String[][] pages = {
                {"/admin/dashboard", "admin/dashboard"},
                {"/admin/users", "admin/users"},
                {"/admin/users/new", "admin/user-form"},
                {"/admin/categories", "admin/categories"},
                {"/admin/document-covers", "admin/document-covers"},
                {"/admin/organization", "admin/organization"},
                {"/documents/new", "documents/form"},
                {"/reviews/pending", "reviews/pending"}
        };

        for (String[] page : pages) {
            mockMvc.perform(get(page[0]))
                    .andExpect(status().isOk())
                    .andExpect(view().name(page[1]))
                    .andExpect(content().string(containsString("workspace-content")));
        }

        if (userRepository.count() == 0) {
            mockMvc.perform(get("/admin/users"))
                    .andExpect(content().string(containsString("Chưa có người dùng")));
        } else {
            mockMvc.perform(get("/admin/users"))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/admin/categories"))
                .andExpect(status().isOk());

        Role adminRole = roleRepository.findByName(RoleName.ADMIN).orElseThrow();
        User adminUser = new User();
        adminUser.setUsername("ui-admin");
        adminUser.setFullName("Quản trị giao diện");
        adminUser.setEmail("ui-admin@example.test");
        adminUser.setPassword("encoded-test-password");
        adminUser.setRoles(Set.of(adminRole));
        userRepository.save(adminUser);

        mockMvc.perform(get("/admin/users"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Quản trị giao diện")))
                .andExpect(content().string(containsString(">ADMIN</span>")));

        mockMvc.perform(get("/admin/users/new"))
                .andExpect(content().string(containsString("name=\"fullName\"")))
                .andExpect(content().string(containsString("name=\"roles\"")))
                .andExpect(content().string(containsString("name=\"enabled\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        mockMvc.perform(get("/documents/new"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("enctype=\"multipart/form-data\"")))
                .andExpect(content().string(containsString("name=\"title\"")))
                .andExpect(content().string(containsString("name=\"categoryId\"")))
                .andExpect(content().string(containsString("name=\"facultyId\"")))
                .andExpect(content().string(containsString("name=\"file\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        Document reviewDocument = new Document();
        reviewDocument.setTitle("Tài liệu cần kiểm duyệt giao diện");
        reviewDocument.setFileName("review.pdf");
        reviewDocument.setFileType("application/pdf");
        reviewDocument.setStatus(DocumentStatus.UNDER_REVIEW);
        Document savedReviewDocument = documentRepository.save(reviewDocument);

        mockMvc.perform(get("/reviews/{id}", savedReviewDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("reviews/detail"))
                .andExpect(content().string(containsString("data-review-action")))
                .andExpect(content().string(containsString("value=\"PUBLISHED\"")))
                .andExpect(content().string(containsString("value=\"APPROVED\"")))
                .andExpect(content().string(containsString("value=\"REVISION_REQUESTED\"")))
                .andExpect(content().string(containsString("value=\"REJECTED\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        Document submittedDocument = new Document();
        submittedDocument.setTitle("Tài liệu chuẩn bị bắt đầu review");
        submittedDocument.setFileName("start-review.pdf");
        submittedDocument.setFileType("application/pdf");
        submittedDocument.setStatus(DocumentStatus.SUBMITTED);
        submittedDocument.setCreatedBy(adminUser);
        Document savedSubmittedDocument = documentRepository.save(submittedDocument);

        mockMvc.perform(get("/reviews/{id}", savedSubmittedDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu chuẩn bị bắt đầu review")))
                .andExpect(content().string(containsString("value=\"PUBLISHED\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")))
                .andExpect(content().string(containsString("Lưu quyết định")));
        assertEquals(DocumentStatus.SUBMITTED,
                documentRepository.findById(savedSubmittedDocument.getId()).orElseThrow().getStatus(),
                "Mở trang chi tiết không được tự động đổi trạng thái hồ sơ");

        mockMvc.perform(post("/reviews/{id}", savedSubmittedDocument.getId())
                        .param("action", "PUBLISHED")
                        .with(user(CustomUserPrincipal.from(adminUser))).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/repository/" + savedSubmittedDocument.getId()));
        assertEquals(DocumentStatus.PUBLISHED,
                documentRepository.findById(savedSubmittedDocument.getId()).orElseThrow().getStatus());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminCanHidePublishedDocumentAndReturnItToReviewQueue() throws Exception {
        Role adminRole = roleRepository.findByName(RoleName.ADMIN).orElseThrow();
        String suffix = Long.toString(System.nanoTime());
        User admin = new User();
        admin.setUsername("hide-admin-" + suffix);
        admin.setEmail("hide-admin-" + suffix + "@example.test");
        admin.setPassword("encoded-test-password");
        admin.setFullName("Quản trị kiểm duyệt");
        admin.setRoles(Set.of(adminRole));
        admin = userRepository.save(admin);

        Document document = new Document();
        document.setTitle("Tài liệu cần tạm ẩn " + suffix);
        document.setFileName("review-again.pdf");
        document.setFileType("application/pdf");
        document.setStatus(DocumentStatus.PUBLISHED);
        document.setCreatedBy(admin);
        document = documentRepository.save(document);

        mockMvc.perform(post("/documents/{id}/hide-for-review", document.getId())
                        .with(user("reviewer").roles("REVIEWER")).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/repository/{id}", document.getId())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/hide-for-review")));
        mockMvc.perform(get("/documents/{id}", document.getId())
                        .with(user(CustomUserPrincipal.from(admin))))
                .andExpect(content().string(containsString("Ẩn để xem xét")));
        mockMvc.perform(post("/documents/{id}/hide-for-review", document.getId())
                        .with(user(CustomUserPrincipal.from(admin))).with(csrf()))
                .andExpect(redirectedUrl("/reviews/" + document.getId()));

        assertEquals(DocumentStatus.UNDER_REVIEW,
                documentRepository.findById(document.getId()).orElseThrow().getStatus());
        mockMvc.perform(get("/repository/{id}", document.getId()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/reviews/{id}", document.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Ẩn để xem xét lại")));
    }

}
