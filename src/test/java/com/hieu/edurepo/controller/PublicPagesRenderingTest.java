package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Kiểm thử tích hợp kết xuất giao diện các trang công khai và khu vực quản trị (Public & Workspace Pages Rendering Test).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Toàn bộ các trang công khai (Trang chủ, Kho học liệu, Đăng nhập, Đăng ký, Quên mật khẩu, Chi tiết tài liệu, Khóa học) render mã HTML và template Thymeleaf trơn tru.</li>
 *   <li>Khả năng tiếp cận (Accessibility / ARIA): Carousel nổi bật có đầy đủ thẻ vai trò aria-roledescription và aria-label.</li>
 *   <li>Tài nguyên tĩnh (CSS, JS ES Modules) được phân phát chính xác qua máy chủ web với HTTP 200.</li>
 *   <li>Các trang chức năng phân quyền quản trị (Admin Dashboard, User Management, Category, Review Workflow) hiển thị đầy đủ form và CSRF token.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicPagesRenderingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseRepository courseRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseModuleRepository moduleRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseLessonRepository lessonRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseReviewRepository reviewRepository;

    /**
     * Kiểm thử: Trang chủ kết xuất thành công danh sách khóa học và carousel hiển thị nổi bật.
     * <ul>
     *   <li><b>Given:</b> Khóa học đã công bố (PUBLISHED) mang tên "Phát triển phần mềm với Java Enterprise" của đối tác đào tạo.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tới trang chủ "/".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK, view template "public/home", model chứa featuredSlides và HTML có các thuộc tính hỗ trợ tiếp cận (ARIA).</li>
     * </ul>
     */
    // Test Case: IT74
    @Test
    @DisplayName("Trang chủ kết xuất thành công danh sách khóa học nổi bật và carousel ARIA")
    void homePageRendersCourseraCoursesTracks() throws Exception {
        com.hieu.edurepo.entity.Course c = new com.hieu.edurepo.entity.Course();
        c.setTitle("Phát triển phần mềm với Java Enterprise");
        c.setSlug("phat-trien-phan-mem-voi-java-enterprise");
        c.setAuthorName("Amazon Partner");
        c.setShortDescription("Khóa học thực chiến về Java và Cloud.");
        c.setStatus(com.hieu.edurepo.enums.CourseStatus.PUBLISHED);
        courseRepository.save(c);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/home"))
                .andExpect(model().attributeExists("featuredSlides"))
                .andExpect(content().string(containsString("Phát triển Java cho kỹ sư phần mềm")))
                .andExpect(content().string(containsString("Phát triển phần mềm với Java Enterprise")))
                .andExpect(content().string(containsString("Amazon Partner")))
                .andExpect(content().string(containsString("Hiển thị thêm 8")))
                .andExpect(content().string(containsString("aria-roledescription=\"carousel\"")))
                .andExpect(content().string(containsString("aria-label=\"Tài liệu và khóa học nổi bật\"")))
                .andExpect(content().string(containsString("aria-label=\"Khám phá tài liệu\"")));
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

    /**
     * Kiểm thử: Khối Carousel trình chiếu nổi bật tích hợp cả hai loại nội dung Khóa học và Tài liệu.
     * <ul>
     *   <li><b>Given:</b> Khóa học "Khóa học DevOps Thực chiến" và tài liệu "Tài liệu Kiến trúc Microservices" ở trạng thái PUBLISHED với tương tác cao.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tải trang chủ "/".</li>
     *   <li><b>Then:</b> Carousel render các nút bấm chuyển slide, đường dẫn trực tiếp tới khóa học (/courses/...) và tài liệu (/repository/...).</li>
     * </ul>
     */
    // Test Case: ST10
    @Test
    @DisplayName("Carousel nổi bật trình chiếu kết hợp cả Khóa học và Tài liệu học tập")
    void featuredShowcaseCarouselRendersWithBothCourseAndDocument() throws Exception {
        com.hieu.edurepo.entity.Course c = new com.hieu.edurepo.entity.Course();
        c.setTitle("Khóa học DevOps Thực chiến");
        c.setSlug("khoa-hoc-devops-thuc-chien");
        c.setAuthorName("DevOps Lead");
        c.setStatus(com.hieu.edurepo.enums.CourseStatus.PUBLISHED);
        courseRepository.save(c);

        Document d = new Document();
        d.setTitle("Tài liệu Kiến trúc Microservices");
        d.setAuthorName("Kiến trúc sư");
        d.setFileName("microservices.pdf");
        d.setFileType("application/pdf");
        d.setStatus(DocumentStatus.PUBLISHED);
        d.setViewCount(5000L);
        d.setDownloadCount(1200L);
        documentRepository.save(d);

        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/home"))
                .andExpect(model().attributeExists("featuredSlides"))
                .andExpect(content().string(containsString("aria-roledescription=\"carousel\"")))
                .andExpect(content().string(containsString("aria-label=\"Tài liệu và khóa học nổi bật\"")))
                .andExpect(content().string(containsString("aria-label=\"Nội dung trước\"")))
                .andExpect(content().string(containsString("aria-label=\"Nội dung tiếp theo\"")))
                .andExpect(content().string(containsString("Bắt đầu học")))
                .andExpect(content().string(containsString("Xem tài liệu ngay")))
                .andExpect(content().string(containsString("/courses/khoa-hoc-devops-thuc-chien")))
                .andExpect(content().string(containsString("/repository/" + d.getId())));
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
                .andExpect(content().string(containsString("Tìm đúng học liệu")))
                .andExpect(content().string(containsString("name=\"keyword\"")))
                .andExpect(content().string(containsString("Tài liệu công khai")))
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
                .andExpect(content().string(containsString("@import url(\"./foundation.css\")")));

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

        mockMvc.perform(get("/courses"))
                .andExpect(status().isOk())
                .andExpect(view().name("courses/index"));
    }

    /**
     * Kiểm thử: Trang chi tiết khóa học và màn hình học tập tương tác render thành công.
     * <ul>
     *   <li><b>Given:</b> Khóa học hoàn chỉnh với các chương (Module), bài đọc (Lesson cho phép đọc thử) và bài đánh giá 5 sao.</li>
     *   <li><b>When:</b> Người dùng truy cập trang tổng quan khóa học "/courses/{slug}" và trang học trực tuyến "/courses/{id}/learn/{lessonId}".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK với các template Thymeleaf "courses/detail" và "courses/learn".</li>
     * </ul>
     */
    // Test Case: IT74
    @Test
    @DisplayName("Trang chi tiết khóa học và màn hình học tập tương tác render thành công")
    void courseDetailPageRendersSuccessfully() throws Exception {
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(RoleName.USER);
            return roleRepository.save(r);
        });

        User user = new User();
        user.setUsername("course-test-student");
        user.setFullName("Học Viên Kiểm Thử");
        user.setEmail("student-test@example.com");
        user.setPassword("encoded-pass");
        user.setRoles(Set.of(userRole));
        user = userRepository.save(user);

        com.hieu.edurepo.entity.Course course = new com.hieu.edurepo.entity.Course();
        course.setTitle("Khóa học kiểm thử giao diện");
        course.setSlug("khoa-hoc-kiem-thu-giao-dien");
        course.setShortDescription("Mô tả ngắn kiểm thử");
        course.setDescription("Mô tả chi tiết kiểm thử giao diện");
        course.setStatus(com.hieu.edurepo.enums.CourseStatus.PUBLISHED);
        course.setLevel(com.hieu.edurepo.enums.CourseLevel.BEGINNER);
        course.setDurationHours(10);
        course.setCreatedBy(user);
        course = courseRepository.save(course);

        com.hieu.edurepo.entity.CourseModule module = new com.hieu.edurepo.entity.CourseModule();
        module.setCourse(course);
        module.setTitle("Chương 1 kiểm thử");
        module = moduleRepository.save(module);

        com.hieu.edurepo.entity.CourseLesson lesson = new com.hieu.edurepo.entity.CourseLesson();
        lesson.setModule(module);
        lesson.setTitle("Bài 1 kiểm thử");
        lesson.setLessonType(com.hieu.edurepo.enums.LessonType.READING);
        lesson.setPreviewAllowed(true);
        lessonRepository.save(lesson);

        com.hieu.edurepo.entity.CourseReview review = new com.hieu.edurepo.entity.CourseReview(course, user, 5, "Khóa học rất tốt");
        reviewRepository.save(review);

        mockMvc.perform(get("/courses/" + course.getSlug()))
                .andExpect(status().isOk())
                .andExpect(view().name("courses/detail"));

        mockMvc.perform(get("/courses/" + course.getId() + "/learn/" + lesson.getId())
                        .with(user(CustomUserPrincipal.from(user))))
                .andExpect(status().isOk())
                .andExpect(view().name("courses/learn"));
    }
}
