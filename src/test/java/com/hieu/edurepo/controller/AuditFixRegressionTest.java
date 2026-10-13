package com.hieu.edurepo.controller;

import com.hieu.edurepo.config.DataInitializer;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.Objects;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Bộ kiểm thử hồi quy các bản vá an ninh và tính toàn vẹn hệ thống (Audit Fix & Security Regression Test Suite).
 * <p>
 * Kiểm tra xác nhận các lỗ hổng đã được vá kiên cố:
 * <ul>
 *   <li>Thu hồi phiên làm việc tức thì (Instant Session Invalidation): Khi tài khoản bị vô hiệu hóa, hạ quyền Admin, đổi mật khẩu hoặc xóa tài khoản.</li>
 *   <li>Tái sử dụng Email an toàn sau khi đổi email mới.</li>
 *   <li>Kiểm soát độ dài mật khẩu nghiêm ngặt chống tấn công DoS thuật toán băm (BCrypt 72 bytes limit).</li>
 *   <li>Chống ghi đè dữ liệu tổ chức (Khoa / Bộ môn) khi chạy lại DataInitializer.</li>
 *   <li>Bảo toàn loại bản quyền (License Type) khi cập nhật bản nháp tài liệu.</li>
 *   <li>Chống tăng số đếm lượt tải giả mạo khi tệp vật lý bị thiếu (404 Not Found).</li>
 *   <li>Phân định thẩm quyền xuất bản (Chỉ Admin mới có quyền phát hành bài đã duyệt).</li>
 *   <li>Chống tranh chấp đồng thời (Concurrency / Race Condition): Ngăn chặn 2 kiểm duyệt viên cùng commit quyết định duyệt bài trên cùng 1 hồ sơ.</li>
 *   <li>Kiểm soát quyền sở hữu tuyệt đối trên Bộ sưu tập học liệu (Collection IDOR Protection).</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:audit_fixes;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "app.upload.dir=target/fix-test-uploads"
})
@AutoConfigureMockMvc
class AuditFixRegressionTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired UserService userService;
    @Autowired PasswordEncoder encoder;
    @Autowired FacultyRepository faculties;
    @Autowired DepartmentRepository departments;
    @Autowired CategoryRepository categories;
    @Autowired DocumentRepository documents;
    @Autowired DocumentService documentService;
    @Autowired ReviewService reviewService;
    @Autowired DataInitializer initializer;
    @Autowired LibraryService library;
    @Autowired PlatformTransactionManager transactionManager;

    /**
     * Kiểm thử: Tài khoản bị vô hiệu hóa (disabled) không thể tiếp tục sử dụng phiên làm việc hiện tại.
     * <ul>
     *   <li><b>Given:</b> Tài khoản đang đăng nhập với MockHttpSession hợp lệ.</li>
     *   <li><b>When:</b> Quản trị viên vô hiệu hóa tài khoản (enabled = false) trong cơ sở dữ liệu.</li>
     *   <li><b>Then:</b> Yêu cầu kế tiếp chuyển hướng về "/login?expired" và session bị hủy bỏ hoàn toàn.</li>
     * </ul>
     */
    // Test Case: IT213
    @Test
    @DisplayName("Tài khoản bị vô hiệu hóa lập tức bị hủy phiên làm việc đang hoạt động")
    void disabledAccountCannotReuseItsLoggedInSession() throws Exception {
        User account = account(RoleName.REVIEWER);
        MockHttpSession session = login(account);
        account.setEnabled(false);
        userService.save(account, false);
        mvc.perform(get("/reviews/pending").session(session)).andExpect(redirectedUrl("/login?expired"));
        assertTrue(session.isInvalid());
    }

    /**
     * Kiểm thử: Tài khoản bị tước quyền quản trị ADMIN lập tức bị đẩy ra khỏi các trang quản trị.
     * <ul>
     *   <li><b>Given:</b> Tài khoản đang đăng nhập với vai trò ADMIN.</li>
     *   <li><b>When:</b> Quyền ADMIN bị gỡ bỏ, hạ xuống chỉ còn vai trò USER thông thường.</li>
     *   <li><b>Then:</b> Truy cập trang quản lý người dùng lập tức bị chuyển hướng về "/login?expired".</li>
     * </ul>
     */
    // Test Case: ST19
    @Test
    @DisplayName("Tài khoản bị tước vai trò quản trị bị vô hiệu hóa phiên truy cập trang admin")
    void removedAdminRoleCannotReuseItsLoggedInSession() throws Exception {
        User account = account(RoleName.ADMIN);
        MockHttpSession session = login(account);
        account.setRoles(Set.of(roles.findByName(RoleName.USER).orElseThrow()));
        userService.save(account, false);
        mvc.perform(get("/admin/users").session(session)).andExpect(redirectedUrl("/login?expired"));
    }

    /**
     * Kiểm thử: Đổi mật khẩu hoặc xóa tài khoản lập tức vô hiệu hóa toàn bộ phiên làm việc cũ.
     * <ul>
     *   <li><b>Given:</b> Người dùng đang có phiên làm việc hợp lệ.</li>
     *   <li><b>When:</b> Mật khẩu bị thay đổi hoặc tài khoản bị xóa khỏi hệ thống.</li>
     *   <li><b>Then:</b> Mọi yêu cầu tiếp theo từ phiên cũ đều bị chuyển hướng về "/login?expired".</li>
     * </ul>
     */
    // Test Case: UT40
    @Test
    @DisplayName("Đổi mật khẩu hoặc xóa tài khoản lập tức làm mất hiệu lực các phiên làm việc")
    void changedPasswordAndDeletedAccountInvalidateSessions() throws Exception {
        User account = account(RoleName.USER);
        MockHttpSession oldSession = login(account);
        account.setPassword("NewPassword123");
        userService.save(account, true);
        mvc.perform(get("/library").session(oldSession)).andExpect(redirectedUrl("/login?expired"));

        User deleted = account(RoleName.USER);
        MockHttpSession deletedSession = login(deleted);
        userService.deleteById(deleted.getId());
        mvc.perform(get("/library").session(deletedSession)).andExpect(redirectedUrl("/login?expired"));
    }

    /**
     * Kiểm thử: Địa chỉ email cũ có thể được đăng ký lại cho người dùng mới sau khi tài khoản cũ đã đổi email.
     * <ul>
     *   <li><b>Given:</b> Tài khoản thứ nhất đổi từ email cũ sang một email mới.</li>
     *   <li><b>When:</b> Người dùng thứ hai thực hiện đăng ký với chính địa chỉ email cũ đó.</li>
     *   <li><b>Then:</b> Đăng ký thành công và hai tài khoản có ID định danh hoàn toàn riêng biệt.</li>
     * </ul>
     */
    // Test Case: IT06
    @Test
    @DisplayName("Địa chỉ email cũ có thể được đăng ký lại sau khi tài khoản trước đã đổi email")
    void oldEmailCanBeRegisteredAfterAnEmailChange() {
        String previous = email();
        User account = userService.register("First user", previous, "Password123");
        account.setEmail(email());
        userService.save(account, false);
        User replacement = userService.register("Second user", previous, "Password123");
        assertEquals(previous, replacement.getEmail());
        assertNotEquals(account.getId(), replacement.getId());
    }

    /**
     * Kiểm thử: Mật khẩu vượt quá giới hạn độ dài an toàn bị từ chối với lỗi trường nhập liệu.
     * <ul>
     *   <li><b>Given:</b> Mật khẩu vượt quá 72 ký tự ASCII (ngưỡng an toàn của BCrypt) hoặc 24 ký tự Unicode đa byte.</li>
     *   <li><b>When:</b> Gửi yêu cầu đăng ký tài khoản hoặc quản trị viên tạo người dùng mới.</li>
     *   <li><b>Then:</b> Form trả về lỗi xác thực trên trường password nhằm bảo vệ hệ thống khỏi lỗi băm mật khẩu.</li>
     * </ul>
     */
    // Test Case: IT51
    @Test
    @DisplayName("Từ chối mật khẩu vượt giới hạn độ dài an toàn để bảo vệ thuật toán băm")
    void oversizedAsciiAndUnicodePasswordsReturnFieldErrors() throws Exception {
        for (String password : new String[]{"a".repeat(73), "ắ".repeat(25)}) {
            mvc.perform(post("/register").with(csrf()).param("fullName", "Long Password")
                            .param("email", email()).param("password", password).param("confirmPassword", password))
                    .andExpect(status().isOk()).andExpect(view().name("auth/register"))
                    .andExpect(model().attributeHasFieldErrors("registerForm", "password"));
            mvc.perform(post("/admin/users/save").with(user("admin").roles("ADMIN")).with(csrf())
                            .param("fullName", "Long Password").param("email", email()).param("password", password)
                            .param("roles", "USER").param("enabled", "true"))
                    .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("userForm", "password"));
        }
        assertTrue(com.hieu.edurepo.util.PasswordPolicy.isValid("ắ".repeat(24)));
    }

    /**
     * Kiểm thử: Yêu cầu khôi phục mật khẩu tạo mã OTP và tự động đóng cờ khôi phục sau khi đổi mật khẩu mới.
     * <ul>
     *   <li><b>Given:</b> Tài khoản gửi yêu cầu quên mật khẩu thiết lập thời gian passwordResetRequestedAt.</li>
     *   <li><b>When:</b> Yêu cầu lặp lại giữ nguyên thời gian ban đầu; Quản trị viên hỗ trợ đặt lại mật khẩu mới.</li>
     *   <li><b>Then:</b> Cờ passwordResetRequestedAt được xóa về null và mật khẩu mới được băm an toàn.</li>
     * </ul>
     */
    // Test Case: ST83
    @Test
    @DisplayName("Yêu cầu khôi phục mật khẩu sinh mã OTP và xóa cờ yêu cầu sau khi đặt mật khẩu mới")
    void recoveryRequestsCreateOtpAndCloseAdminQueueAfterPasswordChange() throws Exception {
        User account = account(RoleName.USER);
        mvc.perform(post("/forgot-password").param("email", account.getEmail()).with(csrf()))
                .andExpect(redirectedUrl("/forgot-password/verify")).andExpect(flash().attribute("resetRequested", true));
        var requestedAt = users.findById(account.getId()).orElseThrow().getPasswordResetRequestedAt();
        assertNotNull(requestedAt);
        userService.requestPasswordReset(account.getEmail());
        assertEquals(requestedAt, users.findById(account.getId()).orElseThrow().getPasswordResetRequestedAt());
        mvc.perform(post("/forgot-password").param("email", email()).with(csrf()))
                .andExpect(redirectedUrl("/forgot-password/verify")).andExpect(flash().attribute("resetRequested", true));
        mvc.perform(get("/admin/users").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Đặt mật khẩu mới")));
        mvc.perform(post("/admin/users/save").with(user("admin").roles("ADMIN")).with(csrf())
                        .param("id", account.getId().toString()).param("fullName", account.getFullName())
                        .param("email", account.getEmail()).param("password", "RecoveredPassword123")
                        .param("roles", "USER").param("enabled", "true"))
                .andExpect(redirectedUrl("/admin/users"));
        User recovered = users.findById(account.getId()).orElseThrow();
        assertNull(recovered.getPasswordResetRequestedAt());
        assertTrue(encoder.matches("RecoveredPassword123", recovered.getPassword()));
    }

    /**
     * Kiểm thử: Dữ liệu cơ cấu tổ chức (Khoa / Bộ môn) được tùy biến không bị xóa khi chạy lại DataInitializer.
     * <ul>
     *   <li><b>Given:</b> Bộ môn được chuyển sang Khoa mới và Khoa ban đầu được đổi tên.</li>
     *   <li><b>When:</b> Phương thức DataInitializer.run() được gọi lại.</li>
     *   <li><b>Then:</b> Số lượng Khoa, Bộ môn và mối quan hệ phân cấp mới tùy chỉnh được bảo tồn nguyên vẹn.</li>
     * </ul>
     */
    // Test Case: IT51
    @Test
    @DisplayName("Dữ liệu cơ cấu tổ chức tùy biến không bị ghi đè khi DataInitializer khởi chạy lại")
    void organizationEditsSurviveInitializerReplay() {
        Department department = departments.findAll().get(0);
        Faculty original = department.getFaculty();
        Faculty destination = new Faculty();
        destination.setName("Audit faculty " + UUID.randomUUID());
        destination = faculties.saveAndFlush(destination);
        department.setFaculty(destination);
        departments.saveAndFlush(department);
        original.setName("Renamed " + UUID.randomUUID());
        faculties.saveAndFlush(original);
        long facultyCount = faculties.count();
        long departmentCount = departments.count();
        assertDoesNotThrow(() -> initializer.run());
        assertEquals(facultyCount, faculties.count());
        assertEquals(departmentCount, departments.count());
        assertEquals(destination.getId(), departments.findById(department.getId()).orElseThrow().getFaculty().getId());
    }

    /**
     * Kiểm thử: Bản nháp lưu trên máy chủ cho phép chỉnh sửa không làm mất giấy phép và sau đó nộp phê duyệt thành công.
     * <ul>
     *   <li><b>Given:</b> Bản nháp DRAFT được tạo kèm loại giấy phép bản quyền CC_BY.</li>
     *   <li><b>When:</b> Tác giả cập nhật tiêu đề, mô tả và sau đó gọi lệnh nộp bài /submit.</li>
     *   <li><b>Then:</b> Giấy phép CC_BY không bị mất và trạng thái chuyển thành SUBMITTED thành công.</li>
     * </ul>
     */
    // Test Case: IT99
    @Test
    @DisplayName("Bản nháp cho phép cập nhật không làm mất giấy phép bản quyền và nộp duyệt thành công")
    void serverDraftCanBeEditedWithoutLosingLicenseAndThenSubmitted() throws Exception {
        User owner = account(RoleName.SUBMITTER);
        Category category = category();
        Department department = departments.findAll().get(0);
        mvc.perform(multipart("/documents").file(pdf()).with(user(CustomUserPrincipal.from(owner))).with(csrf())
                        .param("intent", "draft").param("title", "Server draft").param("description", "Draft description")
                        .param("categoryId", category.getId().toString()).param("facultyId", department.getFaculty().getId().toString())
                        .param("departmentId", department.getId().toString()).param("licenseType", "CC_BY"))
                .andExpect(redirectedUrl("/documents")).andExpect(flash().attribute("clearSubmissionDraft", true));
        Document draft = documents.findByCreatedByIdOrderByCreatedAtDesc(owner.getId()).get(0);
        assertEquals(DocumentStatus.DRAFT, draft.getStatus());
        assertEquals(1, documentService.findVersions(draft.getId()).size());
        mvc.perform(get("/repository/" + draft.getId())).andExpect(status().isNotFound());
        mvc.perform(post("/documents/" + draft.getId()).with(user(CustomUserPrincipal.from(owner))).with(csrf())
                        .param("title", "Updated title").param("description", "Updated description")
                        .param("categoryId", category.getId().toString()).param("facultyId", department.getFaculty().getId().toString())
                        .param("departmentId", department.getId().toString()))
                .andExpect(redirectedUrl("/documents/" + draft.getId()));
        assertEquals(LicenseType.CC_BY, documents.findById(draft.getId()).orElseThrow().getLicenseType());
        mvc.perform(post("/documents/" + draft.getId() + "/submit").with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                .andExpect(redirectedUrl("/documents"));
        assertEquals(DocumentStatus.SUBMITTED, documents.findById(draft.getId()).orElseThrow().getStatus());
    }

    /**
     * Kiểm thử: Tải tệp không tồn tại trả về 404 và không tăng số đếm lượt tải về (Download Count Spoofing Defense).
     * <ul>
     *   <li><b>Given:</b> Tài liệu PUBLISHED nhưng đường dẫn tệp filePath bị sai hoặc tệp vật lý bị mất.</li>
     *   <li><b>When:</b> Người dùng gửi yêu cầu tải tệp qua "/download/{id}".</li>
     *   <li><b>Then:</b> Trả về HTTP 404 Not Found và downloadCount vẫn duy trì bằng 0.</li>
     * </ul>
     */
    // Test Case: IT61
    @Test
    @DisplayName("Tải tệp không tồn tại trả về lỗi 404 và không tăng lượt tải về")
    void missingDownloadDoesNotIncreaseUsageCount() throws Exception {
        Document document = document(account(RoleName.SUBMITTER), DocumentStatus.PUBLISHED);
        document.setFilePath("missing-" + UUID.randomUUID() + ".pdf");
        documents.saveAndFlush(document);
        mvc.perform(get("/download/" + document.getId())).andExpect(status().isNotFound());
        assertEquals(0, documents.findById(document.getId()).orElseThrow().getDownloadCount());
    }

    /**
     * Kiểm thử: Trang chi tiết tài liệu đã phê duyệt (APPROVED) chỉ cung cấp chức năng phát hành cho Quản trị viên (ADMIN).
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái APPROVED.</li>
     *   <li><b>When:</b> REVIEWER và ADMIN lần lượt truy cập giao diện xem chi tiết hồ sơ kiểm duyệt.</li>
     *   <li><b>Then:</b> Reviewer không thấy nút phát hành "/publish"; chỉ Quản trị viên mới có nút phát hành công khai.</li>
     * </ul>
     */
    // Test Case: ST70
    @Test
    @DisplayName("Chỉ quản trị viên mới có quyền công bố phát hành tài liệu đã được duyệt")
    void approvedReviewPageOffersPublishingOnlyToAdmin() throws Exception {
        Document document = document(account(RoleName.SUBMITTER), DocumentStatus.APPROVED);
        mvc.perform(get("/reviews/" + document.getId()).with(user("reviewer").roles("REVIEWER")))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("/publish"))))
                .andExpect(content().string(not(containsString("value=\"REJECTED\""))))
                .andExpect(content().string(not(containsString("value=\"APPROVED\""))));
        mvc.perform(get("/reviews/" + document.getId()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("/publish")));
    }

    /**
     * Kiểm thử: Ngăn chặn hai quyết định kiểm duyệt cạnh tranh đồng thời cùng commit (Chống Race Condition / Double Review).
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái UNDER_REVIEW và hai kiểm duyệt viên gửi quyết định phê duyệt và từ chối đồng thời.</li>
     *   <li><b>When:</b> Hai luồng xử lý giao dịch song song được điều phối bởi CountDownLatch.</li>
     *   <li><b>Then:</b> Quyết định đầu tiên được commit thành công; quyết định cạnh tranh thứ hai bị ném InvalidStatusException và rollback.</li>
     * </ul>
     */
    // Test Case: IT149
    @Test
    @DisplayName("Ngăn chặn hai quyết định kiểm duyệt đồng thời cùng commit trên cùng một tài liệu")
    void competingReviewDecisionsCannotBothCommit() throws Exception {
        Document document = document(account(RoleName.SUBMITTER), DocumentStatus.UNDER_REVIEW);
        User firstReviewer = account(RoleName.REVIEWER);
        User secondReviewer = account(RoleName.REVIEWER);
        CountDownLatch decisionSaved = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                reviewService.review(document.getId(), ReviewAction.APPROVED, "Approve", firstReviewer);
                decisionSaved.countDown();
                try { if (!allowCommit.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for test"); }
                catch (InterruptedException exception) { throw new RuntimeException(exception); }
            }));
            assertTrue(decisionSaved.await(10, TimeUnit.SECONDS));
            var second = executor.submit(() -> {
                secondStarted.countDown();
                return reviewService.review(document.getId(), ReviewAction.REJECTED, "Reject", secondReviewer);
            });
            try {
                assertTrue(secondStarted.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> second.get(300, TimeUnit.MILLISECONDS));
            } finally { allowCommit.countDown(); }
            first.get(10, TimeUnit.SECONDS);
            ExecutionException conflict = assertThrows(ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
            assertInstanceOf(InvalidStatusException.class, conflict.getCause());
            assertEquals(DocumentStatus.APPROVED, documents.findById(document.getId()).orElseThrow().getStatus());
            assertEquals(1, reviewService.history(document.getId()).size());
        } finally {
            allowCommit.countDown();
            executor.shutdownNow();
        }
    }

    /**
     * Kiểm thử: Danh mục đã ngừng hoạt động có thể được chỉnh sửa nội dung và kích hoạt lại (Reactivate).
     * <ul>
     *   <li><b>Given:</b> Danh mục học liệu đang ở trạng thái active = false.</li>
     *   <li><b>When:</b> Quản trị viên cập nhật tên và gửi yêu cầu kích hoạt lại qua endpoint "/activate".</li>
     *   <li><b>Then:</b> Thuộc tính active chuyển thành true thành công.</li>
     * </ul>
     */
    // Test Case: ST19
    @Test
    @DisplayName("Cho phép chỉnh sửa thông tin và kích hoạt lại danh mục đã ngừng hoạt động")
    void categoriesCanBeEditedAndReactivated() throws Exception {
        Category category = category();
        category.setActive(false);
        categories.saveAndFlush(category);
        mvc.perform(get("/admin/categories/" + category.getId() + "/edit").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Lưu thay đổi")));
        mvc.perform(post("/admin/categories/" + category.getId()).with(user("admin").roles("ADMIN")).with(csrf())
                        .param("name", "Changed " + UUID.randomUUID()).param("description", "Updated"))
                .andExpect(redirectedUrl("/admin/categories"));
        assertFalse(categories.findById(category.getId()).orElseThrow().isActive());
        mvc.perform(post("/admin/categories/" + category.getId() + "/activate").with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(redirectedUrl("/admin/categories"));
        assertTrue(categories.findById(category.getId()).orElseThrow().isActive());
    }

    /**
     * Kiểm thử: Bộ sưu tập cá nhân chỉ có thể được chỉnh sửa bởi chính người sở hữu (Collection IDOR Defense).
     * <ul>
     *   <li><b>Given:</b> Bộ sưu tập được tạo bởi người dùng sở hữu (owner).</li>
     *   <li><b>When:</b> Người dùng khác (other) cố tình gửi POST chỉnh sửa tên (bị từ chối 404); sau đó owner cập nhật hợp lệ.</li>
     *   <li><b>Then:</b> Tên bộ sưu tập được cập nhật an toàn cho chủ sở hữu; chặn đặt trùng tên với bộ sưu tập khác của cùng người dùng.</li>
     * </ul>
     */
    // Test Case: UT18
    @Test
    @DisplayName("Bộ sưu tập cá nhân chỉ có thể được chỉnh sửa bởi chính chủ sở hữu")
    void collectionsCanBeEditedOnlyByTheirOwner() throws Exception {
        User owner = account(RoleName.USER);
        User other = account(RoleName.USER);
        var collection = library.createCollection(owner, "First collection", "Description");
        mvc.perform(get("/library/collections/" + collection.getId()).with(user(CustomUserPrincipal.from(owner))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Sửa tên và mô tả")));
        mvc.perform(post("/library/collections/" + collection.getId()).with(user(CustomUserPrincipal.from(other))).with(csrf())
                        .param("name", "Stolen"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/library/collections/" + collection.getId()).with(user(CustomUserPrincipal.from(owner))).with(csrf())
                        .param("name", "Renamed collection").param("description", "New description"))
                .andExpect(redirectedUrl("/library/collections/" + collection.getId()));
        assertEquals("Renamed collection", library.findOwnedCollection(collection.getId(), owner.getId()).getName());
        library.createCollection(owner, "Duplicate name", "");
        mvc.perform(post("/library/collections/" + collection.getId()).with(user(CustomUserPrincipal.from(owner))).with(csrf())
                        .param("name", "Duplicate name"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("collectionForm", "name"));
    }

    private User account(RoleName role) {
        User account = new User();
        account.setEmail(email()); account.setUsername(account.getEmail()); account.setFullName("Regression User");
        account.setPassword(encoder.encode("Password123"));
        account.setRoles(Set.of(roles.findByName(role).orElseThrow()));
        return users.saveAndFlush(account);
    }

    private MockHttpSession login(User account) throws Exception {
        return (MockHttpSession) Objects.requireNonNull(
                mvc.perform(post("/login").param("email", account.getEmail())
                                .param("password", "Password123").with(csrf()))
                        .andExpect(redirectedUrl("/dashboard"))
                        .andReturn().getRequest().getSession(false),
                "Expected login to create a session");
    }

    private Category category() {
        Category category = new Category(); category.setName("Category " + UUID.randomUUID());
        return categories.saveAndFlush(category);
    }

    private Document document(User owner, DocumentStatus status) {
        Document document = new Document(); document.setTitle("Regression document");
        document.setCreatedBy(owner); document.setStatus(status); document.setFileName("document.pdf");
        document.setFilePath("document.pdf"); document.setFileType("application/pdf");
        return documents.saveAndFlush(document);
    }

    private MockMultipartFile pdf() {
        return new MockMultipartFile("file", "document.pdf", "application/pdf", "%PDF-1.7 test".getBytes());
    }

    private String email() { return "regression-" + UUID.randomUUID() + "@example.test"; }
}
