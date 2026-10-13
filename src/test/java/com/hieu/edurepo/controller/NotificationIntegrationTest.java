package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.NotificationType;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.NotificationRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.NotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử tích hợp trung tâm thông báo người dùng và bảo mật API (Notification Integration Test).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Lịch sử thông báo mang tính riêng tư cao (Data Isolation): Chỉ người nhận mới xem được thông báo gửi cho mình.</li>
 *   <li>Bảo vệ chống tấn công CSRF: Các hành động thay đổi trạng thái (đánh dấu đã đọc) bắt buộc phải có CSRF token hợp lệ.</li>
 *   <li>Chặn can thiệp trái phép (Insecure Direct Object References - IDOR): Người dùng khác không thể đổi trạng thái thông báo không thuộc quyền sở hữu của mình.</li>
 *   <li>Đếm chính xác số lượng thông báo chưa đọc (Unread Count) đồng bộ với giao diện chuông thông báo.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class NotificationIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private UserRepository users;
    @Autowired private DocumentRepository documents;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationService notificationService;
    @Autowired private PasswordEncoder passwords;

    private Long authorId;
    private Long otherId;
    private Long documentId;

    @AfterEach
    void cleanUp() {
        if (authorId != null) {
            notificationRepository.deleteAll(notificationRepository
                    .findByRecipientIdOrderByCreatedAtDescIdDesc(authorId,
                            org.springframework.data.domain.Pageable.unpaged()).getContent());
        }
        if (documentId != null && documents.existsById(documentId)) documents.deleteById(documentId);
        if (authorId != null && users.existsById(authorId)) users.deleteById(authorId);
        if (otherId != null && users.existsById(otherId)) users.deleteById(otherId);
    }

    /**
     * Kiểm thử: Lịch sử thông báo được cô lập riêng tư và hành động đánh dấu đã đọc yêu cầu bảo vệ CSRF.
     * <ul>
     *   <li><b>Given:</b> Tài liệu của tác giả được phê duyệt sinh ra thông báo DOCUMENT_APPROVED trong hệ thống.</li>
     *   <li><b>When:</b>
     *     <ol>
     *       <li>Tác giả và người dùng khác lần lượt truy vấn API lấy danh sách thông báo.</li>
     *       <li>Thử gửi yêu cầu đánh dấu đã đọc khi thiếu token CSRF.</li>
     *       <li>Người dùng khác cố tình gửi yêu cầu đánh dấu đã đọc trên ID thông báo của tác giả.</li>
     *       <li>Tác giả gửi yêu cầu đánh dấu đã đọc hợp lệ kèm CSRF.</li>
     *     </ol>
     *   </li>
     *   <li><b>Then:</b> Tác giả thấy thông báo nhưng người khác thấy danh sách rỗng; thiếu CSRF bị chặn 403; người khác không thể can thiệp; tác giả đánh dấu thành công giúp unread-count giảm từ 1 về 0.</li>
     * </ul>
     */
    // Test Case: IT55
    @Test
    @DisplayName("Lịch sử thông báo được cô lập riêng tư và thao tác đánh dấu đã đọc yêu cầu CSRF")
    void notificationHistoryIsPrivateAndReadActionsRequireCsrf() throws Exception {
        User author = account();
        authorId = author.getId();
        User other = account();
        otherId = other.getId();
        Document document = new Document();
        document.setTitle("Giáo trình kiểm thử thông báo");
        document.setStatus(DocumentStatus.APPROVED);
        document.setCreatedBy(author);
        document = documents.saveAndFlush(document);
        documentId = document.getId();

        notificationService.reviewed(document, NotificationType.DOCUMENT_APPROVED,
                "notification-test:" + UUID.randomUUID());

        String notificationId = notificationRepository
                .findByRecipientIdOrderByCreatedAtDescIdDesc(author.getId(), org.springframework.data.domain.Pageable.unpaged())
                .getContent().get(0).getId().toString();

        mvc.perform(get("/notifications/api").with(user(CustomUserPrincipal.from(author))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].title").value("Tài liệu đã được phê duyệt"))
                .andExpect(jsonPath("$.items[0].read").value(false));
        mvc.perform(get("/notifications").with(user(CustomUserPrincipal.from(author))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tài liệu đã được phê duyệt")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
        mvc.perform(get("/notifications/api").with(user(CustomUserPrincipal.from(other))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));

        mvc.perform(post("/notifications/api/{id}/read", notificationId)
                        .with(user(CustomUserPrincipal.from(author))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/notifications/api/{id}/read", notificationId)
                        .with(user(CustomUserPrincipal.from(other))).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/notifications/api/unread-count").with(user(CustomUserPrincipal.from(author))))
                .andExpect(jsonPath("$.count").value(1));

        mvc.perform(post("/notifications/api/{id}/read", notificationId)
                        .with(user(CustomUserPrincipal.from(author))).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get("/notifications/api/unread-count").with(user(CustomUserPrincipal.from(author))))
                .andExpect(jsonPath("$.count").value(0));
    }

    private User account() {
        String email = "notification-" + UUID.randomUUID() + "@example.test";
        User user = new User();
        user.setUsername(email);
        user.setEmail(email);
        user.setFullName("Notification test");
        user.setPassword(passwords.encode("Password123"));
        user.setEnabled(true);
        return users.saveAndFlush(user);
    }
}
