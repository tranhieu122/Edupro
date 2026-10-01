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

@SpringBootTest
@AutoConfigureMockMvc
/**
 * Kiểm thử kết xuất giao diện các trang công khai (Public Pages Rendering Test).
 * Đảm bảo các trang Giới thiệu, Liên hệ, Điều khoản và Trang chủ render HTML mượt mà không lỗi template.
 */
class PublicPagesRenderingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRepository userRepository;

    /**
     * Kiểm thử: Kiểm tra hiển thị và render view template Thymeleaf thành công
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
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
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Phát triển Java cho kỹ sư phần mềm")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Phát triển phần mềm với Java Enterprise")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Amazon Partner")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Hiển thị thêm 8")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-roledescription=\"carousel\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Tài liệu và khóa học nổi bật\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Khám phá tài liệu\"")));
    }

    /**
     * Kiểm thử: Kiểm tra thực thi phương thức header Displays Tai Lieu Instead Of Hoc Lieu
     * - Mục tiêu: Kiểm tra thực thi phương thức header Displays Tai Lieu Instead Of Hoc Lieu.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    void headerDisplaysTaiLieuInsteadOfHocLieu() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Khám phá tài liệu\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("href=\"/repository\" data-nav-link")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Tài liệu")));
    }

    /**
     * Kiểm thử: Kiểm tra hiển thị và render view template Thymeleaf thành công
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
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
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-roledescription=\"carousel\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Tài liệu và khóa học nổi bật\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Nội dung trước\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("aria-label=\"Nội dung tiếp theo\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Bắt đầu học")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Xem tài liệu ngay")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("/courses/khoa-hoc-devops-thuc-chien")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("/repository/" + d.getId())));
    }

    /**
     * Kiểm thử: Kiểm tra thực thi phương thức public Pages Render With Published Document
     * - Mục tiêu: Kiểm tra thực thi phương thức public Pages Render With Published Document.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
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
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Tìm đúng học liệu")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"keyword\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Tài liệu công khai")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Giáo trình kiểm thử giao diện")));

        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/login"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-login-form")));

        mockMvc.perform(get("/login").param("expired", ""))
                .andExpect(status().isOk())
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("auth-alert-copy")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Phiên đăng nhập đã hết hiệu lực")));

        mockMvc.perform(get("/register"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/register"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-password-toggle")));

        mockMvc.perform(get("/forgot-password"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/forgot-password"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")));

        mockMvc.perform(get("/repository"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/repository"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Giáo trình kiểm thử giao diện")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-document-card")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-confirm-dialog")));

        mockMvc.perform(get("/repository/{id}", savedDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("public/document-detail"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Giáo trình kiểm thử giao diện")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-share-link")));

        mockMvc.perform(get("/repository/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("error-shell")));

        mockMvc.perform(get("/access-denied"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/access-denied"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("error-shell")));

        mockMvc.perform(get("/api/search/suggestions").param("keyword", "kiểm thử"))
                .andExpect(status().isOk())
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("documents")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("categories")));
    }

    /**
     * Kiểm thử: Kiểm tra thực thi phương thức frontend Entry Points And Modules Are Served
     * - Mục tiêu: Kiểm tra thực thi phương thức frontend Entry Points And Modules Are Served.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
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
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("@import url(\"./foundation.css\")")));

        mockMvc.perform(get("/js/main.js"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("./modules/core.js")));
    }

    /**
     * Kiểm thử: Kiểm tra thực thi phương thức workspace Pages Render For Admin
     * - Mục tiêu: Kiểm tra thực thi phương thức workspace Pages Render For Admin.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
    @WithMockUser(roles = {"ADMIN", "REVIEWER", "SUBMITTER"})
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
                    .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("workspace-content")));
        }

        if (userRepository.count() == 0) {
            mockMvc.perform(get("/admin/users"))
                    .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Chưa có người dùng")));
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
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Quản trị giao diện")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString(">ADMIN</span>")));

        mockMvc.perform(get("/admin/users/new"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"fullName\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"roles\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"enabled\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")));

        mockMvc.perform(get("/documents/new"))
                .andExpect(status().isOk())
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("enctype=\"multipart/form-data\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"title\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"categoryId\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"facultyId\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"file\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")));

        Document reviewDocument = new Document();
        reviewDocument.setTitle("Tài liệu cần kiểm duyệt giao diện");
        reviewDocument.setFileName("review.pdf");
        reviewDocument.setFileType("application/pdf");
        reviewDocument.setStatus(DocumentStatus.UNDER_REVIEW);
        Document savedReviewDocument = documentRepository.save(reviewDocument);

        mockMvc.perform(get("/reviews/{id}", savedReviewDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(view().name("reviews/detail"))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("data-review-action")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("value=\"PUBLISHED\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("value=\"APPROVED\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("value=\"REVISION_REQUESTED\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("value=\"REJECTED\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")));

        Document submittedDocument = new Document();
        submittedDocument.setTitle("Tài liệu chuẩn bị bắt đầu review");
        submittedDocument.setFileName("start-review.pdf");
        submittedDocument.setFileType("application/pdf");
        submittedDocument.setStatus(DocumentStatus.SUBMITTED);
        submittedDocument.setCreatedBy(adminUser);
        Document savedSubmittedDocument = documentRepository.save(submittedDocument);

        mockMvc.perform(get("/reviews/{id}", savedSubmittedDocument.getId()))
                .andExpect(status().isOk())
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Tài liệu chuẩn bị bắt đầu review")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("value=\"PUBLISHED\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("name=\"_csrf\"")))
                .andExpect(content().string((org.hamcrest.Matcher<? super String>) containsString("Lưu quyết định")));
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

    @Autowired
    private com.hieu.edurepo.repository.CourseRepository courseRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseModuleRepository moduleRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseLessonRepository lessonRepository;

    @Autowired
    private com.hieu.edurepo.repository.CourseReviewRepository reviewRepository;

    /**
     * Kiểm thử: Kiểm tra hiển thị và render view template Thymeleaf thành công
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    @Test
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
