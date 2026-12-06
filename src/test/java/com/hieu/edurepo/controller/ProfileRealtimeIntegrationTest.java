package com.hieu.edurepo.controller;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp đồng bộ thông tin hồ sơ và phát sóng thời gian thực qua SSE (Profile Realtime & Security Integration Test).
 * <p>
 * Kiểm tra các cơ chế bảo mật và nghiệp vụ chuyên sâu:
 * <ul>
 *   <li>Phân quyền chỉnh sửa hồ sơ (Mass Assignment Defense): Ngăn chặn can thiệp vai trò, email, trạng thái kích hoạt qua form hồ sơ.</li>
 *   <li>Quản lý ảnh đại diện (Avatar Lifecycle): Kiểm tra Magic Bytes, giới hạn kích thước, ngăn chặn Path Traversal và rò rỉ tệp chéo người dùng.</li>
 *   <li>Đổi mật khẩu an toàn: Xác thực mật khẩu cũ, chính sách độ phức tạp, và lập tức hủy toàn bộ phiên làm việc đồng thời (Session Revocation).</li>
 *   <li>Xóa tài khoản tuân thủ quyền riêng tư (Account Deletion & Data Scrubbing): Làm sạch thông tin nhạy cảm nhưng bảo toàn lịch sử duyệt bài học thuật.</li>
 *   <li>Chặn xóa quản trị viên cuối cùng (Last Active Admin Protection).</li>
 *   <li>Đồng bộ sự kiện thời gian thực (SSE Realtime Channel): Cô lập dữ liệu giữa 3 phiên kết nối đồng thời và đồng bộ lại sau khi tái kết nối.</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:profile_realtime;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "app.upload.dir=target/profile-test-uploads", "app.realtime.interval-ms=100"
})
@AutoConfigureMockMvc
class ProfileRealtimeIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;
    @Autowired ApprovalHistoryRepository histories;
    @Autowired BookmarkRepository bookmarks;
    @Autowired DocumentCollectionRepository collections;
    @Autowired CollectionItemRepository items;
    @Autowired PasswordEncoder encoder;
    @Autowired ProfileService profiles;
    @Autowired AvatarStorageService avatars;
    @Autowired UserService userService;
    @Autowired LibraryService library;
    @Autowired ReviewService reviews;
    @Autowired ObjectMapper mapper;
    @Autowired FacultyRepository faculties;
    @Autowired DepartmentRepository departments;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @LocalServerPort int port;

    /**
     * Kiểm thử: Mọi vai trò chỉ có thể chỉnh sửa các trường hồ sơ được phép và bị chặn can thiệp trường nhạy cảm.
     * <ul>
     *   <li><b>Given:</b> Người dùng thuộc tất cả các vai trò (USER, SUBMITTER, REVIEWER, ADMIN) đăng nhập phiên của mình.</li>
     *   <li><b>When:</b> Gửi form cập nhật kèm theo các tham số chèn lén nguy hiểm (đổi role sang ADMIN, enabled=false, đổi email, path traversal avatar).</li>
     *   <li><b>Then:</b> Chỉ fullName, phoneNumber, affiliation, bio được ghi nhận; các trường hệ thống bị bỏ qua hoàn toàn.</li>
     * </ul>
     */
    // Test Case: IT53
    @Test
    @DisplayName("Chỉ cho phép cập nhật các trường hồ sơ hợp lệ và ngăn chặn leo quyền trái phép")
    void everyRoleCanEditOnlyAllowedFieldsOfItsOwnProfile() throws Exception {
        User other = account(RoleName.USER);
        for (RoleName role : RoleName.values()) {
            User owner = account(role); var session = login(owner);
            mvc.perform(get("/profile").session(session)).andExpect(status().isOk())
                    .andExpect(content().string(containsString(owner.getEmail()))).andExpect(content().string(containsString("Hồ sơ cá nhân")));
            mvc.perform(post("/profile").session(session).with(csrf()).param("fullName", "Tên mới")
                    .param("phoneNumber", "+84 123").param("affiliation", "Trường thử").param("bio", "Giới thiệu")
                    .param("id", other.getId().toString()).param("userId", other.getId().toString())
                    .param("email", other.getEmail()).param("roles", "ADMIN").param("enabled", "false")
                    .param("avatarKey", "../other.png").param("password", "InjectedPassword"))
                    .andExpect(redirectedUrl("/profile"));
            var saved = users.findById(owner.getId()).orElseThrow();
            assertEquals("Tên mới", saved.getFullName()); assertEquals("Trường thử", saved.getAffiliation());
            assertEquals(owner.getEmail(), saved.getEmail()); assertTrue(saved.isEnabled());
            assertEquals(Set.of(role), saved.getRoles().stream().map(Role::getName).collect(java.util.stream.Collectors.toSet()));
            assertEquals(owner.getPassword(), saved.getPassword()); assertNull(saved.getAvatarKey());
            mvc.perform(get("/profile").session(login(owner))).andExpect(status().isOk()).andExpect(content().string(anyOf(containsString("Tên mới"), containsString("T&ecirc;n mới"))));
        }
        assertEquals("Profile Test", users.findById(other.getId()).orElseThrow().getFullName());
    }

    /**
     * Kiểm thử: Chặn truy cập nặc danh, thiếu CSRF token, dữ liệu không hợp lệ và URL của người khác.
     * <ul>
     *   <li><b>Given:</b> Các yêu cầu nặc danh, thiếu token bảo vệ CSRF, hoặc chứa mã kịch bản độc hại XSS.</li>
     *   <li><b>When:</b> Gửi request tới các endpoint /profile, /events/stream, /events/snapshot hoặc can thiệp ID người dùng khác.</li>
     *   <li><b>Then:</b> Bị từ chối với HTTP 3xx, HTTP 401 Unauthorized, HTTP 403 Forbidden, hoặc HTTP 400 Bad Request.</li>
     * </ul>
     */
    // Test Case: IT53
    @Test
    @DisplayName("Từ chối các yêu cầu nặc danh, thiếu CSRF, dữ liệu sai định dạng và URL người khác")
    void anonymousCsrfInvalidFieldsAndForeignUrlsAreRejected() throws Exception {
        mvc.perform(get("/profile")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/profile/avatar")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/events/stream")).andExpect(status().isUnauthorized());
        mvc.perform(get("/events/snapshot")).andExpect(status().isUnauthorized());
        User owner = account(RoleName.USER), other = account(RoleName.USER); var session = login(owner);
        mvc.perform(post("/profile").session(session).param("fullName", "No CSRF")).andExpect(status().isForbidden());
        mvc.perform(post("/profile").session(session).with(csrf()).param("fullName", " ").param("phoneNumber", "<script>"))
                .andExpect(status().isBadRequest()).andExpect(model().attributeHasFieldErrors("profileForm", "fullName", "phoneNumber"));
        mvc.perform(post("/profile").session(session).with(csrf()).param("fullName", "Valid").param("bio", "a".repeat(1001)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/profile/" + other.getId()).session(session)).andExpect(status().isNotFound());
        mvc.perform(post("/profile/" + other.getId()).session(session).with(csrf()).param("fullName", "Stolen"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin/users/" + other.getId() + "/edit").session(session)).andExpect(status().isForbidden());
        assertEquals("Profile Test", profiles.get(owner.getId()).fullName());
    }

    /**
     * Kiểm thử: Xác thực định dạng tệp ảnh đại diện, thay thế tệp an toàn và ngăn chặn can thiệp tệp người khác.
     * <ul>
     *   <li><b>Given:</b> Tệp ảnh PNG hợp lệ và các tệp giả mạo (SVG có script, file dung lượng > 2MB, ảnh quá rộng, rỗng).</li>
     *   <li><b>When:</b> Tải ảnh lên endpoint /profile/avatar, sau đó tải ảnh JPG mới và gọi xóa avatar.</li>
     *   <li><b>Then:</b> File không hợp lệ bị từ chối; file hợp lệ được lưu trữ; khi thay mới hoặc xóa thì tệp cũ bị dọn dẹp và trả về SVG mặc định.</li>
     * </ul>
     */
    // Test Case: IT53
    @Test
    @DisplayName("Xác thực nghiêm ngặt ảnh đại diện, thay thế an toàn và bảo vệ quyền sở hữu tệp")
    void avatarValidationReplacementPersistenceAndOwnership() throws Exception {
        User owner = account(RoleName.USER), other = account(RoleName.USER); var session = login(owner);
        byte[] png = png();
        mvc.perform(multipart("/profile/avatar").file(new MockMultipartFile("avatar", "face.png", "image/png", png))
                .session(session).with(csrf())).andExpect(redirectedUrl("/profile"));
        String first = profiles.get(owner.getId()).avatarRevision();
        assertTrue(Files.exists(Path.of("target/profile-test-uploads/avatars", first)));
        mvc.perform(get("/profile/avatar").session(login(owner))).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/profile/avatar").session(login(other)).param("userId", owner.getId().toString()).param("v", first))
                .andExpect(content().contentType("image/svg+xml"));
        for (var invalid : List.of(
                new MockMultipartFile("avatar", "face.svg", "image/svg+xml", "<svg/>".getBytes()),
                new MockMultipartFile("avatar", "fake.png", "image/png", "<script>alert(1)</script>".getBytes()),
                new MockMultipartFile("avatar", "large.png", "image/png", new byte[2 * 1024 * 1024 + 1]),
                new MockMultipartFile("avatar", "wide.png", "image/png", imageBytes("png", 4097, 1)),
                new MockMultipartFile("avatar", "face.png", "application/pdf", png),
                new MockMultipartFile("avatar", "empty.png", "image/png", new byte[0]))) {
            mvc.perform(multipart("/profile/avatar").file(invalid).session(session).with(csrf()))
                    .andExpect(redirectedUrl("/profile")).andExpect(flash().attributeExists("error"));
            assertEquals(first, profiles.get(owner.getId()).avatarRevision());
        }
        // Thử xóa trái phép tệp của người khác bằng key giả mạo
        avatars.delete(other.getId(), first); avatars.delete(owner.getId(), "../default-avatar.svg");
        assertTrue(Files.exists(Path.of("target/profile-test-uploads/avatars", first)));
        mvc.perform(multipart("/profile/avatar").file(new MockMultipartFile("avatar", "next.jpg", "image/jpeg", imageBytes("jpeg", 16, 16)))
                .session(session).with(csrf())).andExpect(redirectedUrl("/profile"));
        String next = profiles.get(owner.getId()).avatarRevision(); assertNotEquals(first, next);
        assertFalse(Files.exists(Path.of("target/profile-test-uploads/avatars", first)));
        mvc.perform(post("/profile/avatar/delete").session(session).with(csrf()).param("id", other.getId().toString()))
                .andExpect(redirectedUrl("/profile"));
        assertFalse(Files.exists(Path.of("target/profile-test-uploads/avatars", next)));
        mvc.perform(get("/profile/avatar").session(login(owner))).andExpect(content().contentType("image/svg+xml"));
    }

    /**
     * Kiểm thử: Quy trình đổi mật khẩu yêu cầu xác thực mật khẩu cũ và lập tức thu hồi mọi phiên làm việc hiện tại.
     * <ul>
     *   <li><b>Given:</b> Người dùng đang có hai phiên đăng nhập đồng thời trên hai thiết bị khác nhau.</li>
     *   <li><b>When:</b> Thử đổi mật khẩu sai mật khẩu cũ hoặc không khớp chính sách (bị từ chối); sau đó đổi thành công sang mật khẩu mới.</li>
     *   <li><b>Then:</b> Cả hai phiên làm việc cũ đều bị hủy (invalidated), không thể dùng mật khẩu cũ để đăng nhập lại.</li>
     * </ul>
     */
    // Test Case: UT40
    @Test
    @DisplayName("Đổi mật khẩu thành công lập tức thu hồi toàn bộ các phiên làm việc hiện hữu")
    void passwordChangeRequiresCurrentConfirmationAndPolicyAndRevokesBothSessions() throws Exception {
        User owner = account(RoleName.USER); var first = login(owner); var second = login(owner);
        for (String[] input : List.of(new String[]{"wrong", "NewPassword123", "NewPassword123"},
                new String[]{"Password123", "NewPassword123", "mismatch"},
                new String[]{"Password123", "short", "short"},
                new String[]{"Password123", "ắ".repeat(25), "ắ".repeat(25)},
                new String[]{"Password123", "Password123", "Password123"})) {
            mvc.perform(post("/profile/password").session(first).with(csrf()).param("currentPassword", input[0])
                    .param("newPassword", input[1]).param("confirmPassword", input[2]))
                    .andExpect(redirectedUrl("/profile")).andExpect(flash().attributeExists("error"));
            assertEquals(owner.getPassword(), users.findById(owner.getId()).orElseThrow().getPassword());
        }
        mvc.perform(post("/profile/password").session(first).with(csrf()).param("currentPassword", "Password123")
                .param("newPassword", "NewPassword123").param("confirmPassword", "NewPassword123"))
                .andExpect(redirectedUrl("/login"));
        assertTrue(first.isInvalid());
        mvc.perform(get("/profile").session(second)).andExpect(redirectedUrl("/login?expired"));
        assertTrue(second.isInvalid());
        mvc.perform(post("/login").with(csrf()).param("email", owner.getEmail()).param("password", "Password123"))
                .andExpect(redirectedUrl("/login?error"));
        mvc.perform(post("/login").with(csrf()).param("email", owner.getEmail()).param("password", "NewPassword123"))
                .andExpect(redirectedUrl("/dashboard"));
    }

    /**
     * Kiểm thử: Xóa tài khoản làm sạch dữ liệu cá nhân nhưng bảo toàn tính toàn vẹn của các tài liệu học thuật.
     * <ul>
     *   <li><b>Given:</b> Tài khoản REVIEWER có tài liệu xuất bản, lịch sử phê duyệt, bookmark và bộ sưu tập cá nhân.</li>
     *   <li><b>When:</b> Nhập đúng mật khẩu và từ khóa xác nhận "XÓA TÀI KHOẢN" để thực hiện xóa.</li>
     *   <li><b>Then:</b> Tên đổi thành 'Tài khoản đã xóa', xóa email/avatar/bookmark/collection cá nhân, nhưng giữ nguyên các tài liệu và lịch sử duyệt bài.</li>
     * </ul>
     */
    // Test Case: IT40
    @Test
    @DisplayName("Xóa tài khoản làm sạch thông tin nhạy cảm nhưng bảo tồn dữ liệu học thuật")
    void deletingTestAccountReauthenticatesScrubsPrivateDataAndRetainsBusinessReferences() throws Exception {
        User owner = account(RoleName.REVIEWER), other = account(RoleName.USER);
        Document document = document(owner, DocumentStatus.PUBLISHED);
        var version = new DocumentVersion(); version.setDocument(document); version.setCreatedBy(owner);
        version.setFileName("retained.pdf"); version.setFilePath("retained.pdf"); version.setVersionNumber(1); versions.saveAndFlush(version);
        var history = new ApprovalHistory(); history.setDocument(document); history.setReviewer(owner); history.setAction(ReviewAction.PUBLISHED); histories.saveAndFlush(history);
        library.toggleBookmark(owner, document.getId()); library.toggleBookmark(other, document.getId());
        var collection = library.createCollection(owner, "Private collection", "Private description");
        library.addToCollection(collection.getId(), document.getId(), owner.getId());
        profiles.uploadAvatar(owner.getId(), new MockMultipartFile("avatar", "face.png", "image/png", png()));
        String key = profiles.get(owner.getId()).avatarRevision();
        var session = login(owner); var second = login(owner);
        for (String[] input : List.of(new String[]{"wrong", "XÓA TÀI KHOẢN", "true"},
                new String[]{"Password123", "wrong", "true"}, new String[]{"Password123", "XÓA TÀI KHOẢN", "false"})) {
            mvc.perform(post("/profile/delete").session(session).with(csrf()).param("currentPassword", input[0])
                    .param("confirmation", input[1]).param("acknowledged", input[2]))
                    .andExpect(redirectedUrl("/profile")).andExpect(flash().attributeExists("error"));
            assertNull(users.findById(owner.getId()).orElseThrow().getDeletedAt());
        }
        mvc.perform(post("/profile/delete").session(session).with(csrf()).param("currentPassword", "Password123")
                .param("confirmation", "XÓA TÀI KHOẢN").param("acknowledged", "true").param("id", other.getId().toString()))
                .andExpect(redirectedUrl("/login"));
        var deleted = users.findById(owner.getId()).orElseThrow();
        assertFalse(deleted.isEnabled()); assertNotNull(deleted.getDeletedAt()); assertTrue(deleted.getRoles().isEmpty());
        assertEquals("Tài khoản đã xóa", deleted.getFullName()); assertNotEquals(owner.getEmail(), deleted.getEmail());
        assertNull(deleted.getAvatarKey()); assertFalse(Files.exists(Path.of("target/profile-test-uploads/avatars", key)));
        assertTrue(bookmarks.findDetailedByUserId(owner.getId()).isEmpty()); assertFalse(collections.existsById(collection.getId()));
        assertEquals(0, items.countByCollectionId(collection.getId()));
        assertEquals(1, bookmarks.findDetailedByUserId(other.getId()).size()); assertTrue(users.findById(other.getId()).orElseThrow().isEnabled());
        assertEquals("Tài khoản đã xóa", documents.findById(document.getId()).orElseThrow().getCreatedBy().getFullName());
        assertTrue(versions.existsById(version.getId())); assertTrue(histories.existsById(history.getId()));
        assertFalse(userService.findAll().stream().anyMatch(user -> user.getId().equals(owner.getId())));
        assertThrows(com.hieu.edurepo.exception.ResourceNotFoundException.class, () -> userService.save(owner, false));
        mvc.perform(get("/profile").session(second)).andExpect(redirectedUrl("/login?expired"));
        mvc.perform(post("/login").with(csrf()).param("email", owner.getEmail()).param("password", "Password123"))
                .andExpect(redirectedUrl("/login?error"));
    }

    /**
     * Kiểm thử: Quản trị viên hoạt động duy nhất cuối cùng không thể tự xóa tài khoản của mình.
     * <ul>
     *   <li><b>Given:</b> Hệ thống chỉ còn đúng 1 tài khoản có vai trò ADMIN đang kích hoạt.</li>
     *   <li><b>When:</b> Quản trị viên này gửi yêu cầu tự xóa tài khoản.</li>
     *   <li><b>Then:</b> Ném ngoại lệ IllegalArgumentException ngăn chặn thao tác để tránh hệ thống mất quyền điều hành.</li>
     * </ul>
     */
    // Test Case: IT08
    @Test
    @DisplayName("Ngăn chặn tài khoản quản trị viên duy nhất cuối cùng tự xóa chính mình")
    void lastActiveAdminCannotDeleteItself() {
        var existing = users.findAll().stream().filter(user -> user.isEnabled() && user.getRoles().stream().anyMatch(role -> role.getName() == RoleName.ADMIN)).toList();
        existing.forEach(user -> { user.setEnabled(false); users.saveAndFlush(user); });
        User admin = account(RoleName.ADMIN);
        try {
            assertThrows(IllegalArgumentException.class, () -> profiles.deleteAccount(admin.getId(), "Password123", "XÓA TÀI KHOẢN", true));
            assertTrue(users.findById(admin.getId()).orElseThrow().isEnabled());
        } finally { existing.forEach(user -> { user.setEnabled(true); users.saveAndFlush(user); }); }
    }

    /**
     * Kiểm thử: Tài khoản khởi tạo bootstrap đã xóa không bị tái tạo lại khi ứng dụng khởi chạy lại.
     * <ul>
     *   <li><b>Given:</b> Tài khoản người dùng đã được đánh dấu xóa hoàn toàn.</li>
     *   <li><b>When:</b> DataInitializer thực thi lại khi khởi động ứng dụng.</li>
     *   <li><b>Then:</b> Không tìm thấy email của tài khoản đã xóa, tài khoản không bị hồi sinh ngoài ý muốn.</li>
     * </ul>
     */
    // Test Case: IT81
    @Test
    @DisplayName("Tài khoản khởi tạo hệ thống đã xóa không bị tái tạo lại khi ứng dụng khởi động lại")
    void deletedBootstrapLoginIsNotRecreatedAndStaleAdminEditPreservesProfile() throws Exception {
        User owner = account(RoleName.USER);
        var initializer = new com.hieu.edurepo.config.DataInitializer(roles, users, faculties, departments, encoder, transactions,
                "", "", owner.getEmail(), "Password123");
        initializer.run();
        var staleAdminCopy = users.findById(owner.getId()).orElseThrow();
        var form = profiles.get(owner.getId()).form(); form.setAffiliation("Updated concurrently");
        profiles.update(owner.getId(), form);
        profiles.uploadAvatar(owner.getId(), new MockMultipartFile("avatar", "face.png", "image/png", png()));
        String avatar = profiles.get(owner.getId()).avatarRevision();
        staleAdminCopy.setFullName("Admin renamed"); userService.save(staleAdminCopy, false);
        assertEquals("Updated concurrently", profiles.get(owner.getId()).affiliation());
        assertEquals(avatar, profiles.get(owner.getId()).avatarRevision());
        profiles.deleteAccount(owner.getId(), "Password123", "XÓA TÀI KHOẢN", true);
        initializer.run();
        assertTrue(users.findByEmailIgnoreCase(owner.getEmail()).isEmpty());
    }

    /**
     * Kiểm thử: Kênh SSE thời gian thực cô lập tuyệt đối dữ liệu giữa 3 phiên và tái đồng bộ sau khi kết nối lại.
     * <ul>
     *   <li><b>Given:</b> Ba kết nối SSE HTTP thực tế từ 3 người dùng: Tác giả A, Tác giả B và Kiểm duyệt viên C.</li>
     *   <li><b>When:</b> A đổi tên hồ sơ, C duyệt tài liệu của A, A ngắt kết nối rồi kết nối lại, A đổi mật khẩu, B đăng xuất, C bị giáng quyền.</li>
     *   <li><b>Then:</b> Dữ liệu nhận được qua SSE không rò rỉ chéo; cập nhật hiển thị ngay lập tức; phiên bị ngắt hợp lệ gửi sự kiện session-expired.</li>
     * </ul>
     */
    // Test Case: IT53
    @Test
    @DisplayName("Kênh SSE cô lập tuyệt đối dữ liệu giữa các phiên và tái đồng bộ chính xác khi kết nối lại")
    void realHttpSseIsIsolatedAcrossThreeSessionsAndResynchronizesAfterReconnect() throws Exception {
        User owner = account(RoleName.SUBMITTER), other = account(RoleName.SUBMITTER), reviewer = account(RoleName.REVIEWER);
        Document ownDoc = document(owner, DocumentStatus.UNDER_REVIEW), otherDoc = document(other, DocumentStatus.DRAFT);
        try (var first = new Browser(owner); var second = new Browser(other); var review = new Browser(reviewer);
             var ownerStream = first.stream(); var otherStream = second.stream(); var reviewStream = review.stream()) {
            JsonNode initial = ownerStream.snapshot(), otherInitial = otherStream.snapshot(), queue = reviewStream.snapshot();
            assertEquals(owner.getEmail(), initial.at("/profile/email").asString());
            assertFalse(initial.toString().contains(other.getEmail())); assertFalse(initial.toString().contains(otherDoc.getTitle()));
            assertFalse(otherInitial.toString().contains(ownDoc.getTitle())); assertTrue(otherInitial.get("reviewQueue").isEmpty());
            assertTrue(queue.get("reviewQueue").toString().contains(ownDoc.getTitle()));
            assertFalse(queue.toString().contains(otherDoc.getTitle())); assertFalse(queue.toString().contains(owner.getEmail()));
            assertEquals(302, first.post("/profile", Map.of("fullName", "Updated over HTTP", "userId", other.getId().toString())).statusCode());
            assertEquals("Updated over HTTP", ownerStream.snapshot().at("/profile/fullName").asString());
            assertNull(otherStream.events.poll(400, TimeUnit.MILLISECONDS));
            assertEquals(302, review.post("/reviews/" + ownDoc.getId(), Map.of("action", "APPROVED", "comment", "Good test material", "contentQualityScore", "4", "teachingEffectivenessScore", "4", "easeOfUseScore", "4")).statusCode());
            assertEquals("APPROVED", ownerStream.snapshot().at("/documents/0/status").asString());
            assertTrue(reviewStream.snapshot().get("reviewQueue").toString().contains("APPROVED"));
            ownerStream.close();
            assertEquals(302, first.post("/profile", Map.of("fullName", "Changed while disconnected")).statusCode());
            try (var reconnected = first.stream()) {
                assertEquals("Changed while disconnected", reconnected.snapshot().at("/profile/fullName").asString());
                assertEquals(302, first.post("/profile/password", Map.of("currentPassword", "Password123", "newPassword", "NewPassword123", "confirmPassword", "NewPassword123")).statusCode());
                assertEquals("session-expired", reconnected.next().name());
                assertEquals(401, first.get("/events/snapshot").statusCode());
            }
            assertEquals(other.getEmail(), mapper.readTree(second.get("/events/snapshot?userId=" + owner.getId()).body()).at("/profile/email").asString());
            assertEquals(302, second.post("/logout", Map.of()).statusCode());
            assertEquals("session-expired", otherStream.next().name());
            assertEquals(401, second.get("/events/stream").statusCode());
            reviewer.setRoles(Set.of(roles.findByName(RoleName.USER).orElseThrow()));
            userService.save(reviewer, false);
            assertEquals("session-expired", reviewStream.next().name());
            assertEquals(401, review.get("/events/snapshot").statusCode());
        }
    }

    private User account(RoleName role) {
        var user = new User(); user.setEmail("profile-" + UUID.randomUUID() + "@example.test"); user.setUsername(user.getEmail());
        user.setFullName("Profile Test"); user.setPassword(encoder.encode("Password123"));
        user.setRoles(Set.of(roles.findByName(role).orElseThrow())); return users.saveAndFlush(user);
    }
    private Document document(User owner, DocumentStatus state) {
        var doc = new Document(); doc.setTitle("Private document " + UUID.randomUUID()); doc.setCreatedBy(owner); doc.setStatus(state);
        doc.setFileName("test.pdf"); doc.setFilePath("test.pdf"); return documents.saveAndFlush(doc);
    }
    private MockHttpSession login(User user) throws Exception {
        return (MockHttpSession) Objects.requireNonNull(
                mvc.perform(post("/login").with(csrf()).param("email", user.getEmail()).param("password", "Password123"))
                        .andExpect(redirectedUrl("/dashboard")).andReturn().getRequest().getSession(false),
                "Expected login to create a session");
    }
    private byte[] png() throws IOException {
        return imageBytes("png", 16, 16);
    }
    private byte[] imageBytes(String format, int width, int height) throws IOException {
        var output = new ByteArrayOutputStream(); ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, output); return output.toByteArray();
    }
    private final class Browser implements AutoCloseable {
        final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).connectTimeout(Duration.ofSeconds(5)).build();
        Browser(User user) throws Exception { assertEquals(302, post("/login", Map.of("email", user.getEmail(), "password", "Password123")).statusCode()); }
        URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }
        HttpResponse<String> get(String path) throws Exception { return client.send(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString()); }
        HttpResponse<String> post(String path, Map<String, String> fields) throws Exception {
            var token = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(get(path.equals("/login") ? "/login" : "/profile").body());
            assertTrue(token.find(), "CSRF input missing"); var values = new HashMap<>(fields); values.put("_csrf", token.group(1));
            String body = values.entrySet().stream().map(entry -> URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
            return client.send(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10)).header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }
        Stream stream() throws Exception {
            var response = client.send(HttpRequest.newBuilder(uri("/events/stream")).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, response.statusCode()); assertTrue(response.headers().firstValue("content-type").orElse("").contains("text/event-stream"));
            return new Stream(response.body());
        }
        public void close() { }
    }
    private record Event(String name, String data) { }
    private final class Stream implements AutoCloseable {
        final InputStream input;
        final BlockingQueue<Event> events = new LinkedBlockingQueue<>();
        final Thread reader;
        Stream(InputStream input) {
            this.input = input;
            reader = new Thread(() -> {
                try (var lines = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                    String line, name = "", data = "";
                    while ((line = lines.readLine()) != null) {
                        if (line.startsWith("event:")) name = line.substring(6).strip();
                        if (line.startsWith("data:")) data += line.substring(5).strip();
                        if (line.isEmpty()) { if (!name.isEmpty()) events.add(new Event(name, data)); name = ""; data = ""; }
                    }
                } catch (IOException ignored) { }
            });
            reader.start();
        }
        Event next() throws Exception { var event = events.poll(10, TimeUnit.SECONDS); assertNotNull(event, "Timed out waiting for SSE event"); return event; }
        JsonNode snapshot() throws Exception { var event = next(); assertEquals("snapshot", event.name()); return mapper.readTree(event.data()); }
        public void close() throws IOException { input.close(); reader.interrupt(); }
    }
}
