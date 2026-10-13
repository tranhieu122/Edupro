package com.hieu.edurepo.security;

import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.repository.AuditLogRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử tự động ghi nhật ký kiểm toán khi người dùng đăng nhập hệ thống (Audit Login Integration Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Xác nhận các sự kiện đăng nhập thất bại (LOGIN_FAILURE) được ghi vết tự động vào bảng {@code system_audit_logs}.</li>
 *   <li><b>Bảo vệ bí mật mật khẩu (Password Sanitization):</b> Tuyệt đối không bao giờ lưu trữ mật khẩu người dùng vừa nhập
 *       vào cột mô tả (description) hay User-Agent trong nhật ký kiểm toán.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class AuditLoginIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired AuditLogRepository auditLogs;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwords;
    private Long userId;

    @AfterEach
    void cleanUp() {
        auditLogs.deleteAll();
        if (userId != null && users.existsById(userId)) users.deleteById(userId);
    }

    /**
     * Kiểm thử đăng nhập thất bại được ghi log kiểm toán mà không làm lộ mật khẩu vừa nhập:
     * <ul>
     *   <li><b>Given:</b> Người dùng tồn tại trong hệ thống với mật khẩu 'CorrectPassword123'.</li>
     *   <li><b>When:</b> Kẻ tấn công gửi request POST /login với mật khẩu sai 'NeverStoreThisSecret987'.</li>
     *   <li><b>Then:</b> Hệ thống ghi 1 bản ghi audit log với hành động LOGIN_FAILURE, kết quả FAILURE, 
     *       chứa email người dùng nhưng tuyệt đối không chứa chuỗi mật khẩu sai 'NeverStoreThisSecret987'.</li>
     * </ul>
     */
    // Test Case: IT75
    @Test
    @DisplayName("Đăng nhập thất bại được ghi nhật ký kiểm toán (Audit Log) an toàn, không chứa mật khẩu người dùng")
    void failedLoginIsAuditedWithoutPassword() throws Exception {
        User user = new User();
        user.setUsername("audit-login@example.test");
        user.setEmail("audit-login@example.test");
        user.setFullName("Audit login");
        user.setPassword(passwords.encode("CorrectPassword123"));
        user = users.saveAndFlush(user);
        userId = user.getId();

        String submittedPassword = "NeverStoreThisSecret987";
        mockMvc.perform(post("/login").with(csrf()).header("User-Agent", "Audit test browser")
                        .param("email", user.getEmail()).param("password", submittedPassword))
                .andExpect(status().is3xxRedirection());

        var log = auditLogs.findTopByActionOrderByOccurredAtDescIdDesc(AuditAction.LOGIN_FAILURE).orElseThrow();
        assertEquals(AuditResult.FAILURE, log.getResult(), "Kết quả kiểm toán phải là FAILURE");
        assertTrue(log.getDescription().contains(user.getEmail()), "Mô tả phải chứa email người dùng");
        assertFalse(log.getDescription().contains(submittedPassword), "Mô tả nhật ký kiểm toán tuyệt đối không được chứa mật khẩu");
        assertFalse(log.getUserAgent().contains(submittedPassword), "User-Agent không được chứa mật khẩu");
    }
}
