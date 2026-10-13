package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.NotificationRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Kiểm thử tích hợp trung tâm gửi và điều phối thông báo quản trị (Admin Notification Integration Test).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Quản trị viên (ADMIN) gửi thông báo đích danh tới người dùng cụ thể với mức độ ưu tiên xác định.</li>
 *   <li>Xác thực tính toàn vẹn dữ liệu: Chặn gửi thông báo rỗng hoặc thiếu người nhận khi chọn hình thức gửi cá nhân.</li>
 *   <li>Bảo mật phân quyền RBAC: Người dùng thường không thể truy cập trang tạo thông báo quản trị (403 Forbidden).</li>
 *   <li>Tính riêng tư hộp thư người dùng: Người dùng chỉ thấy thông báo của chính mình và thao tác đánh dấu đã đọc cập nhật tức thì.</li>
 *   <li>Kết xuất giao diện Thymeleaf cho danh sách và chi tiết thông báo người nhận.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminNotificationIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private RoleRepository roles;
    @Autowired private NotificationRepository notifications;
    @Autowired private PasswordEncoder passwords;
    @Autowired private EntityManager entityManager;

    /**
     * Kiểm thử: Quản trị viên gửi thành công thông báo đích danh tới một người dùng cụ thể.
     * <ul>
     *   <li><b>Given:</b> Quản trị viên và người nhận tồn tại trong cơ sở dữ liệu.</li>
     *   <li><b>When:</b> Admin gửi thông báo qua POST "/admin/notifications" với targetType="USER", mức độ "IMPORTANT".</li>
     *   <li><b>Then:</b> Redirect về "/admin/notifications" kèm flash message thành công; người nhận có đúng 1 thông báo với đầy đủ nội dung.</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Quản trị viên gửi thành công thông báo đích danh tới người dùng cụ thể")
    void adminCanSendNotificationToSpecificUser() throws Exception {
        User admin = account(RoleName.ADMIN);
        User receiver = account(RoleName.USER);

        mvc.perform(post("/admin/notifications")
                        .param("title", "Lịch bảo trì")
                        .param("content", "EduRepo bảo trì lúc 21:00.")
                        .param("targetType", "USER")
                        .param("receiverId", receiver.getId().toString())
                        .param("level", "IMPORTANT")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/admin/notifications"))
                .andExpect(flash().attribute("success", "Gửi thông báo thành công"));

        var saved = notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(
                receiver.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent();
        assertEquals(1, saved.size());
        var notification = saved.get(0);
        assertEquals("Lịch bảo trì", notification.getTitle());
        assertEquals("EduRepo bảo trì lúc 21:00.", notification.getContent());
        assertEquals("IMPORTANT", notification.getLevel().name());
        assertEquals(admin.getId(), notification.getSender().getId());
        assertNotNull(notification.getCreatedAt());
    }

    /**
     * Kiểm thử: Từ chối lưu thông báo khi tiêu đề hoặc nội dung chỉ chứa khoảng trắng.
     * <ul>
     *   <li><b>Given:</b> Form gửi thông báo chứa tiêu đề và nội dung toàn ký tự trắng (" ").</li>
     *   <li><b>When:</b> Gửi yêu cầu tạo thông báo.</li>
     *   <li><b>Then:</b> Form trả về lỗi xác thực trên cả hai trường "title" và "content"; không có thông báo nào được lưu.</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Từ chối tạo thông báo khi tiêu đề hoặc nội dung chỉ chứa khoảng trắng")
    void blankTitleOrContentIsRejected() throws Exception {
        User admin = account(RoleName.ADMIN);
        User receiver = account(RoleName.USER);

        mvc.perform(post("/admin/notifications")
                        .param("title", " ")
                        .param("content", " ")
                        .param("targetType", "USER")
                        .param("receiverId", receiver.getId().toString())
                        .param("level", "NORMAL")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/notifications"))
                .andExpect(model().attributeHasFieldErrors("notificationForm", "title", "content"));

        assertTrue(notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(
                receiver.getId(), org.springframework.data.domain.Pageable.unpaged()).isEmpty());
    }

    /**
     * Kiểm thử: Báo lỗi khi chọn gửi cho người dùng cụ thể nhưng không chọn đối tượng nhận (receiverId).
     * <ul>
     *   <li><b>Given:</b> Hình thức gửi được chọn là targetType="USER" nhưng receiverId bị để trống.</li>
     *   <li><b>When:</b> Quản trị viên bấm gửi thông báo.</li>
     *   <li><b>Then:</b> Hệ thống trả về view kèm lỗi trường trên "receiverId".</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Báo lỗi khi gửi thông báo cá nhân mà thiếu thông tin người nhận")
    void missingReceiverTargetIsRejected() throws Exception {
        User admin = account(RoleName.ADMIN);

        mvc.perform(post("/admin/notifications")
                        .param("title", "Thông báo")
                        .param("content", "Nội dung")
                        .param("targetType", "USER")
                        .param("level", "NORMAL")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin/notifications"))
                .andExpect(model().attributeHasFieldErrors("notificationForm", "receiverId"));
    }

    /**
     * Kiểm thử: Người dùng thông thường bị chặn truy cập trang điều phối thông báo của Quản trị viên (403 Forbidden).
     * <ul>
     *   <li><b>Given:</b> Tài khoản chỉ có vai trò USER tiêu chuẩn.</li>
     *   <li><b>When:</b> Cố tình mở URL "/admin/notifications".</li>
     *   <li><b>Then:</b> Spring Security chặn quyền với HTTP 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT224
    @Test
    @DisplayName("Người dùng thông thường bị từ chối truy cập trang quản trị thông báo")
    void normalUserCannotOpenAdminNotificationPage() throws Exception {
        User account = account(RoleName.USER);

        mvc.perform(get("/admin/notifications").with(user(CustomUserPrincipal.from(account))))
                .andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử: Người dùng chỉ nhìn thấy thông báo của riêng mình và có thể đánh dấu đã đọc.
     * <ul>
     *   <li><b>Given:</b> Admin gửi thông báo riêng cho User 1 và thông báo khác cho User 2.</li>
     *   <li><b>When:</b> User 1 gọi API lấy danh sách thông báo, kiểm tra số chưa đọc, và thực hiện đánh dấu đã đọc.</li>
     *   <li><b>Then:</b> User 1 chỉ thấy 1 thông báo của mình; sau khi gọi API /read, unread-count giảm từ 1 về 0 và cờ isRead chuyển thành true.</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Người dùng chỉ thấy thông báo của mình và đánh dấu đã đọc thành công")
    void userOnlySeesOwnNotificationsAndCanMarkRead() throws Exception {
        User admin = account(RoleName.ADMIN);
        User first = account(RoleName.USER);
        User second = account(RoleName.USER);
        send(admin, first, "Thông báo riêng");
        send(admin, second, "Thông báo người khác");

        mvc.perform(get("/notifications/api").with(user(CustomUserPrincipal.from(first))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].title").value("Thông báo riêng"));

        Long notificationId = notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(
                first.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent().get(0).getId();

        mvc.perform(get("/notifications/api/unread-count").with(user(CustomUserPrincipal.from(first))))
                .andExpect(jsonPath("$.count").value(1));
        mvc.perform(post("/notifications/api/{id}/read", notificationId)
                        .with(user(CustomUserPrincipal.from(first)))
                        .with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/notifications/api/unread-count").with(user(CustomUserPrincipal.from(first))))
                .andExpect(jsonPath("$.count").value(0));

        entityManager.flush();
        entityManager.clear();
        assertTrue(notifications.findById(notificationId).orElseThrow().isRead());
        assertNotNull(notifications.findById(notificationId).orElseThrow().getReadAt());
    }

    /**
     * Kiểm thử: Giao diện web danh sách thông báo và chi tiết thông báo render chính xác cho người dùng.
     * <ul>
     *   <li><b>Given:</b> Người nhận có thông báo "Trang thông báo" trong hộp thư.</li>
     *   <li><b>When:</b> Người dùng truy cập "/notifications" và "/notifications/{id}".</li>
     *   <li><b>Then:</b> Cả hai trang đều render thành công HTTP 200 OK với các view "notifications/index" và "notifications/detail".</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Giao diện danh sách và chi tiết thông báo người dùng kết xuất thành công")
    void notificationPagesRenderForUser() throws Exception {
        User admin = account(RoleName.ADMIN);
        User receiver = account(RoleName.USER);
        send(admin, receiver, "Trang thông báo");

        Long notificationId = notifications.findByRecipientIdOrderByCreatedAtDescIdDesc(
                receiver.getId(), org.springframework.data.domain.Pageable.unpaged()).getContent().get(0).getId();

        mvc.perform(get("/notifications").with(user(CustomUserPrincipal.from(receiver))))
                .andExpect(status().isOk())
                .andExpect(view().name("notifications/index"))
                .andExpect(content().string(containsString("Trang thông báo")));
        mvc.perform(get("/notifications/{id}", notificationId).with(user(CustomUserPrincipal.from(receiver))))
                .andExpect(status().isOk())
                .andExpect(view().name("notifications/detail"))
                .andExpect(content().string(containsString("Trang thông báo")));
    }

    private void send(User admin, User receiver, String title) throws Exception {
        mvc.perform(post("/admin/notifications")
                        .param("title", title)
                        .param("content", "Nội dung " + title)
                        .param("targetType", "USER")
                        .param("receiverId", receiver.getId().toString())
                        .param("level", "NORMAL")
                        .with(user(CustomUserPrincipal.from(admin)))
                        .with(csrf()))
                .andExpect(status().is3xxRedirection());
    }

    private User account(RoleName roleName) {
        Role role = roles.findByName(roleName).orElseThrow();
        String email = "admin-notification-" + UUID.randomUUID() + "@example.test";
        User user = new User();
        user.setUsername(email);
        user.setEmail(email);
        user.setFullName("Người dùng " + roleName);
        user.setPassword(passwords.encode("Password123"));
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        return users.saveAndFlush(user);
    }
}
