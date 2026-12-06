package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Bộ kiểm thử hồi quy Backend bảo đảm tính ổn định và an toàn hệ thống (Backend Regression Test Suite).
 * <p>
 * Kiểm tra các tình huống biên nguy hiểm và các quy tắc nghiệp vụ cốt lõi:
 * <ul>
 *   <li>Phòng thủ tham số phân trang: Tự động đưa số trang âm về trang đầu tiên (Defensive Fallback).</li>
 *   <li>Quy trình phê duyệt (Review Workflow): Tài liệu APPROVED vẫn hiển thị cho tới khi PUBLISHED; chặn kiểm duyệt viên xem bản nháp riêng tư (DRAFT).</li>
 *   <li>Kiểm tra LazyInitializationException ngoài phạm vi transaction của test.</li>
 *   <li>Kiểm soát quyền sở hữu và phòng vệ IDOR (HTTP 403 Forbidden thay vì 400 Bad Request).</li>
 *   <li>Bảo vệ tài khoản quản trị (Self-Harm Prevention): Chặn Admin tự xóa hoặc tự vô hiệu hóa tài khoản của chính mình.</li>
     *   <li>Xác thực toàn vẹn dữ liệu: Bắt lỗi trùng lặp email, trùng lặp danh mục và giữ liên kết tài liệu khi ẩn danh người dùng.</li>
 *   <li>Chuẩn hóa email khi đăng nhập (Case & Whitespace Normalization).</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BackendRegressionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private UserService userService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    /**
     * Kiểm thử: Tham số phân trang âm được tự động chuyển về trang đầu tiên mà không gây lỗi.
     * <ul>
     *   <li><b>Given:</b> Người dùng gửi tham số page âm (-1) khi truy vấn danh sách tài liệu.</li>
     *   <li><b>When:</b> Gửi yêu cầu GET tới "/repository?page=-1".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK với template "public/repository", dữ liệu trang đầu tiên được tải an toàn.</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @DisplayName("Tham số phân trang âm tự động chuyển hướng về trang đầu tiên an toàn")
    void negativeRepositoryPageFallsBackToFirstPage() throws Exception {
        mockMvc.perform(get("/repository").param("page", "-1"))
                .andExpect(status().isOk())
                .andExpect(view().name("public/repository"));
    }

    /**
     * Kiểm thử: Người dùng đã đăng nhập truy cập thành công vào thư viện tài liệu cá nhân.
     * <ul>
     *   <li><b>Given:</b> Người dùng đã xác thực vai trò USER.</li>
     *   <li><b>When:</b> Truy cập đường dẫn "/library".</li>
     *   <li><b>Then:</b> Trả về HTTP 200 OK, view template "library/index" chứa tiêu đề "Thư viện của tôi".</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @DisplayName("Người dùng đã xác thực mở giao diện thư viện cá nhân thành công")
    void authenticatedUserCanOpenPersonalLibrary() throws Exception {
        User user = saveUser("library-user@example.test", RoleName.USER);

        mockMvc.perform(get("/library").with(user(CustomUserPrincipal.from(user))))
                .andExpect(status().isOk())
                .andExpect(view().name("library/index"))
                .andExpect(content().string(containsString("Thư viện của tôi")));
    }

    /**
     * Kiểm thử: Tài liệu đã được duyệt (APPROVED) vẫn lưu lại trong hàng đợi để chờ bước công bố phát hành (PUBLISHED).
     * <ul>
     *   <li><b>Given:</b> Tài liệu ở trạng thái APPROVED.</li>
     *   <li><b>When:</b> Kiểm duyệt viên truy cập hàng đợi kiểm duyệt "/reviews/pending".</li>
     *   <li><b>Then:</b> Tiêu đề tài liệu xuất hiện trong danh sách sẵn sàng cho quyết định công bố.</li>
     * </ul>
     */
    // Test Case: ST13
    @Test
    @WithMockUser(roles = "REVIEWER")
    @DisplayName("Tài liệu đã phê duyệt vẫn nằm trong hàng đợi để chờ phát hành công bố")
    void approvedDocumentRemainsInReviewQueueForPublication() throws Exception {
        Document document = saveDocument("Tài liệu đã duyệt chờ công bố", DocumentStatus.APPROVED, null);

        mockMvc.perform(get("/reviews/pending"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(document.getTitle())));
    }

    /**
     * Kiểm thử: Hàng đợi duyệt bài kết xuất đầy đủ thông tin quan hệ sau khi transaction của service đã đóng (Chống LazyInitializationException).
     * <ul>
     *   <li><b>Given:</b> Hồ sơ SUBMITTED có quan hệ với Người nộp (User) và Danh mục (Category), chạy ở chế độ NOT_SUPPORTED transaction.</li>
     *   <li><b>When:</b> Kiểm duyệt viên mở trang danh sách chờ "/reviews/pending".</li>
     *   <li><b>Then:</b> Template kết xuất trơn tru tên tài liệu, tên tác giả và tên danh mục mà không gặp lỗi LazyInitializationException.</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("Hàng đợi duyệt bài kết xuất quan hệ thực thể an toàn sau khi đóng transaction")
    void reviewQueueRendersRealDocumentRelationsAfterServiceTransactionCloses() throws Exception {
        String token = UUID.randomUUID().toString();
        User owner = saveUser("queue-owner-" + token + "@example.test", RoleName.SUBMITTER);
        User reviewer = saveUser("queue-reviewer-" + token + "@example.test", RoleName.REVIEWER);
        Category category = new Category();
        category.setName("Danh mục kiểm duyệt " + token);
        category = categoryRepository.saveAndFlush(category);

        Document document = saveDocument("Hồ sơ kiểm duyệt " + token, DocumentStatus.SUBMITTED, owner);
        document.setDescription("Hồ sơ có đầy đủ mô tả giống dữ liệu sử dụng thực tế.");
        document.setCategory(category);
        document = documentRepository.saveAndFlush(document);

        mockMvc.perform(get("/reviews/pending").with(user(CustomUserPrincipal.from(reviewer))))
                .andExpect(status().isOk())
                .andExpect(view().name("reviews/pending"))
                .andExpect(content().string(containsString(document.getTitle())))
                .andExpect(content().string(containsString(owner.getFullName())))
                .andExpect(content().string(containsString(category.getName())));
    }

    /**
     * Kiểm thử: Kiểm duyệt viên không thể mở trực tiếp URL của tài liệu đang ở trạng thái bản nháp (DRAFT).
     * <ul>
     *   <li><b>Given:</b> Tài liệu đang ở trạng thái DRAFT của tác giả.</li>
     *   <li><b>When:</b> Kiểm duyệt viên cố tình truy cập trực tiếp "/reviews/{id}".</li>
     *   <li><b>Then:</b> Trả về HTTP 404 Not Found, ngăn chặn kiểm duyệt viên xem tài liệu chưa được nộp chính thức.</li>
     * </ul>
     */
    // Test Case: ST10
    @Test
    @WithMockUser(roles = "REVIEWER")
    @DisplayName("Kiểm duyệt viên không thể mở trực tiếp URL tài liệu đang là bản nháp")
    void reviewerCannotOpenDraftByDirectUrl() throws Exception {
        Document document = saveDocument("Bản nháp riêng tư", DocumentStatus.DRAFT, null);

        mockMvc.perform(get("/reviews/{id}", document.getId()))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
    }

    /**
     * Kiểm thử: Người nộp bài (SUBMITTER) bị cấm sử dụng endpoint tải tệp nội bộ của kiểm duyệt viên.
     * <ul>
     *   <li><b>Given:</b> Người dùng chỉ mang vai trò SUBMITTER.</li>
     *   <li><b>When:</b> Cố tình gọi URL "/reviews/{id}/download".</li>
     *   <li><b>Then:</b> Trả về mã lỗi HTTP 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @WithMockUser(roles = "SUBMITTER")
    @DisplayName("Người nộp bài bị chặn không thể dùng endpoint tải tệp của kiểm duyệt viên")
    void submitterCannotUseReviewerDownloadEndpoint() throws Exception {
        mockMvc.perform(get("/reviews/{id}/download", 1L))
                .andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử: Vi phạm quyền sở hữu tài liệu trả về HTTP 403 Forbidden thay vì 400 Bad Request (IDOR Defense).
     * <ul>
     *   <li><b>Given:</b> Tài liệu nháp thuộc sở hữu của tác giả A.</li>
     *   <li><b>When:</b> Tác giả B (intruder) cố tình mở URL chỉnh sửa "/documents/{id}".</li>
     *   <li><b>Then:</b> Hệ thống trả về HTTP 403 Forbidden với trang giao diện "error/403".</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @DisplayName("Vi phạm quyền sở hữu trả về mã lỗi 403 Forbidden thay vì lỗi 400")
    void ownerViolationReturnsForbiddenInsteadOfBadRequest() throws Exception {
        User owner = saveUser("owner@example.test", RoleName.SUBMITTER);
        User intruder = saveUser("intruder@example.test", RoleName.SUBMITTER);
        Document document = saveDocument("Tài liệu của người khác", DocumentStatus.DRAFT, owner);

        mockMvc.perform(get("/documents/{id}", document.getId())
                        .with(user(CustomUserPrincipal.from(intruder))))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/403"));
    }

    /**
     * Kiểm thử: Quản trị viên (ADMIN) không được phép tự xóa tài khoản của chính mình.
     * <ul>
     *   <li><b>Given:</b> Quản trị viên đang đăng nhập hệ thống.</li>
     *   <li><b>When:</b> Gửi yêu cầu POST xóa chính mình tại "/admin/users/{id}/delete".</li>
     *   <li><b>Then:</b> Thao tác bị chặn, chuyển hướng về danh sách và tài khoản admin vẫn tồn tại trong DB.</li>
     * </ul>
     */
    // Test Case: ST19
    @Test
    @DisplayName("Quản trị viên không thể tự xóa tài khoản của chính mình")
    void adminCannotDeleteOwnAccount() throws Exception {
        User admin = saveUser("self-admin@example.test", RoleName.ADMIN);

        mockMvc.perform(post("/admin/users/{id}/delete", admin.getId())
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"));

        assertTrue(userRepository.existsById(admin.getId()));
    }

    /**
     * Kiểm thử: Quản trị viên không thể tự vô hiệu hóa tài khoản của chính mình.
     * <ul>
     *   <li><b>Given:</b> Quản trị viên đang đăng nhập.</li>
     *   <li><b>When:</b> Gửi form lưu người dùng nhằm bỏ chọn kích hoạt (_enabled=on, enabled=false).</li>
     *   <li><b>Then:</b> Form trả về lỗi xác thực mô hình và trạng thái enabled của admin vẫn là true.</li>
     * </ul>
     */
    // Test Case: IT65
    @Test
    @DisplayName("Quản trị viên không thể tự vô hiệu hóa tài khoản của chính mình")
    void adminCannotDisableOwnAccount() throws Exception {
        User admin = saveUser("protected-admin@example.test", RoleName.ADMIN);

        mockMvc.perform(post("/admin/users/save")
                        .param("id", admin.getId().toString())
                        .param("fullName", admin.getFullName())
                        .param("email", admin.getEmail())
                        .param("roles", "ADMIN")
                        .param("_enabled", "on")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/user-form"))
                .andExpect(model().hasErrors());

        assertTrue(userRepository.findById(admin.getId()).orElseThrow().isEnabled());
    }

    /**
     * Kiểm thử: Admin xóa tài khoản đã có tài liệu bằng cách ẩn danh, vẫn giữ tài liệu.
     * <ul>
     *   <li><b>Given:</b> Tác giả đã có tài liệu lưu trữ trong hệ thống.</li>
     *   <li><b>When:</b> Admin thực hiện xóa tác giả này.</li>
     *   <li><b>Then:</b> Tài khoản bị vô hiệu hóa và ẩn danh, tài liệu vẫn liên kết với ID cũ.</li>
     * </ul>
     */
    // Test Case: ST12
    @Test
    @DisplayName("Admin xóa người dùng có tài liệu bằng cơ chế ẩn danh")
    void deletingReferencedUserAnonymizesAccount() throws Exception {
        User admin = saveUser("deletion-admin@example.test", RoleName.ADMIN);
        User submitter = saveUser("referenced-submit@example.test", RoleName.SUBMITTER);
        Document document = saveDocument("Tài liệu giữ liên kết người nộp", DocumentStatus.DRAFT, submitter);

        mockMvc.perform(get("/admin/users").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-confirm-native-submit=\"true\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));

        mockMvc.perform(post("/admin/users/{id}/delete", submitter.getId())
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/users"))
                .andExpect(flash().attribute("success", "Đã xóa người dùng"));

        User deleted = userRepository.findById(submitter.getId()).orElseThrow();
        assertFalse(deleted.isEnabled());
        assertNotNull(deleted.getDeletedAt());
        assertEquals("Tài khoản đã xóa", deleted.getFullName());
        assertTrue(deleted.getEmail().endsWith("@deleted.invalid"));
        assertEquals(submitter.getId(), documentRepository.findById(document.getId()).orElseThrow().getCreatedBy().getId());
    }

    /**
     * Kiểm thử: Danh mục có tên khoảng trắng bị từ chối bởi cơ chế xác thực phía máy chủ.
     * <ul>
     *   <li><b>Given:</b> Dữ liệu form danh mục với tên chỉ chứa các ký tự khoảng trắng ("   ").</li>
     *   <li><b>When:</b> Gửi yêu cầu POST tạo danh mục mới.</li>
     *   <li><b>Then:</b> Form hiển thị lỗi xác thực trường name và không có danh mục rỗng nào được lưu vào DB.</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Từ chối tạo danh mục có tên rỗng hoặc toàn khoảng trắng")
    void blankCategoryIsRejectedByServerValidation() throws Exception {
        mockMvc.perform(post("/admin/categories")
                        .param("name", "   ")
                        .param("description", "Không hợp lệ")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/categories"))
                .andExpect(model().attributeHasFieldErrors("category", "name"));

        assertTrue(categoryRepository.findAll().stream()
                .noneMatch(category -> category.getName() == null || category.getName().isBlank()));
    }

    /**
     * Kiểm thử: Tạo danh mục trùng lặp tên trả về lỗi trường giao diện thay vì ném lỗi máy chủ.
     * <ul>
     *   <li><b>Given:</b> Danh mục "Công nghệ thông tin" đã tồn tại.</li>
     *   <li><b>When:</b> Thử tạo mới danh mục với tên "  CÔNG NGHỆ THÔNG TIN  " (chữ in hoa và khoảng trắng thừa).</li>
     *   <li><b>Then:</b> Hệ thống nhận diện trùng lặp, trả về lỗi trường name trên giao diện người dùng.</li>
     * </ul>
     */
    // Test Case: IT50
    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Tạo danh mục trùng lặp tên trả về lỗi trường nhập liệu thay vì lỗi hệ thống")
    void duplicateCategoryReturnsFieldErrorInsteadOfDatabaseFailure() throws Exception {
        Category category = new Category();
        category.setName("Công nghệ thông tin");
        categoryRepository.saveAndFlush(category);

        mockMvc.perform(post("/admin/categories")
                        .param("name", "  CÔNG NGHỆ THÔNG TIN  ")
                        .param("description", "Tên bị trùng")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/categories"))
                .andExpect(model().attributeHasFieldErrors("category", "name"));
    }

    /**
     * Kiểm thử: Tạo tài khoản với email đã tồn tại trả về lỗi trường nhập liệu thay vì ném lỗi máy chủ 500.
     * <ul>
     *   <li><b>Given:</b> Email "duplicate@example.test" đã thuộc về một tài khoản trong hệ thống.</li>
     *   <li><b>When:</b> Quản trị viên cố tạo người dùng mới với cùng email này.</li>
     *   <li><b>Then:</b> Giao diện admin/user-form hiển thị lỗi xác thực trên trường email.</li>
     * </ul>
     */
    // Test Case: UT08
    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Tạo tài khoản với email trùng lặp hiển thị lỗi nhập liệu rõ ràng")
    void duplicateAdminEmailReturnsFieldErrorInsteadOfServerError() throws Exception {
        saveUser("duplicate@example.test", RoleName.USER);

        mockMvc.perform(post("/admin/users/save")
                        .param("fullName", "Người dùng trùng")
                        .param("email", "duplicate@example.test")
                        .param("password", "password123")
                        .param("enabled", "true")
                        .param("roles", "USER")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/user-form"))
                .andExpect(model().attributeHasFieldErrors("userForm", "email"));
    }

    /**
     * Kiểm thử: Quản trị viên tạo người dùng bắt buộc phải gán ít nhất một vai trò và mật khẩu đủ mạnh.
     * <ul>
     *   <li><b>Given:</b> Form tạo người dùng để trống vai trò (roles) và mật khẩu quá ngắn ("short").</li>
     *   <li><b>When:</b> Gửi yêu cầu lưu tài khoản.</li>
     *   <li><b>Then:</b> Form trả về lỗi xác thực trên cả hai trường "roles" và "password".</li>
     * </ul>
     */
    // Test Case: UT02
    @Test
    @WithMockUser(roles = "ADMIN")
    @DisplayName("Tạo người dùng yêu cầu chọn ít nhất một vai trò và mật khẩu đạt chuẩn")
    void adminCreateRequiresAtLeastOneRoleAndSafePassword() throws Exception {
        mockMvc.perform(post("/admin/users/save")
                        .param("fullName", "Người dùng thiếu quyền")
                        .param("email", "missing-role@example.test")
                        .param("password", "short")
                        .param("enabled", "true")
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/user-form"))
                .andExpect(model().attributeHasFieldErrors("userForm", "roles", "password"));
    }

    /**
     * Kiểm thử: Đăng nhập tự động chuẩn hóa chữ hoa/thường và khoảng trắng thừa trong email.
     * <ul>
     *   <li><b>Given:</b> Tài khoản được đăng ký với email "login@example.test".</li>
     *   <li><b>When:</b> Người dùng nhập email "  LOGIN@EXAMPLE.TEST  " kèm mật khẩu chính xác.</li>
     *   <li><b>Then:</b> Đăng nhập thành công và chuyển hướng về trang "/dashboard".</li>
     * </ul>
     */
    // Test Case: UT21
    @Test
    @DisplayName("Đăng nhập tự động chuẩn hóa chữ hoa thường và khoảng trắng trong email")
    void loginNormalizesEmailCaseAndWhitespace() throws Exception {
        Role role = roleRepository.findByName(RoleName.USER).orElseThrow();
        User user = new User();
        user.setUsername("login@example.test");
        user.setFullName("Người đăng nhập");
        user.setEmail("login@example.test");
        user.setPassword(passwordEncoder.encode("password123"));
        user.setRoles(Set.of(role));
        userRepository.saveAndFlush(user);

        mockMvc.perform(post("/login")
                        .param("email", "  LOGIN@EXAMPLE.TEST  ")
                        .param("password", "password123")
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"));
    }

    /**
     * Kiểm thử: Người dùng được tạo có thể chia sẻ cùng phần tên cục bộ (local-part) khác tên miền.
     * <ul>
     *   <li><b>Given:</b> Hai tài khoản "shared@first.example" và "shared@second.example" có username ban đầu là null.</li>
     *   <li><b>When:</b> UserService thực hiện lưu cả hai người dùng vào cơ sở dữ liệu.</li>
     *   <li><b>Then:</b> Không phát sinh ngoại lệ trùng lặp username nhờ cơ chế tự sinh định danh từ email.</li>
     * </ul>
     */
    // Test Case: UT17
    @Test
    @DisplayName("Cho phép người dùng có cùng phần đầu email ở hai tên miền khác nhau")
    void adminCreatedUsersCanShareEmailLocalPart() {
        Role role = roleRepository.findByName(RoleName.USER).orElseThrow();
        User first = newUser("shared@first.example", role);
        User second = newUser("shared@second.example", role);
        first.setUsername(null);
        second.setUsername(null);

        userService.save(first, true);
        userRepository.flush();

        assertDoesNotThrow(() -> {
            userService.save(second, true);
            userRepository.flush();
        });
    }

    private Document saveDocument(String title, DocumentStatus status, User owner) {
        Document document = new Document();
        document.setTitle(title);
        document.setStatus(status);
        document.setCreatedBy(owner);
        document.setFileName("document.pdf");
        document.setFilePath("document.pdf");
        document.setFileType("application/pdf");
        return documentRepository.saveAndFlush(document);
    }

    private User saveUser(String email, RoleName roleName) {
        Role role = roleRepository.findByName(roleName).orElseThrow();
        User user = newUser(email, role);
        user.setPassword(passwordEncoder.encode("password123"));
        return userRepository.saveAndFlush(user);
    }

    private User newUser(String email, Role role) {
        User user = new User();
        user.setUsername(email);
        user.setFullName("Người dùng " + email);
        user.setEmail(email);
        user.setPassword("password123");
        user.setRoles(Set.of(role));
        return user;
    }
}
