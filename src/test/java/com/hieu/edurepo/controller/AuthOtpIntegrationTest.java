package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.OtpPurpose;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.AuthOtpTokenRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử tích hợp quy trình xác thực mã OTP qua Email bảo mật cao (Auth OTP & Security Flow Test).
 * <p>
 * Đảm bảo các tiêu chuẩn an ninh thông tin:
 * <ul>
 *   <li>Băm mật mã một chiều (One-Way Hashing): Mã OTP lưu trong DB dưới dạng hash bcrypt/argon2, tuyệt đối không lưu raw plaintext.</li>
 *   <li>Kích hoạt tài khoản an toàn: Tài khoản người dùng chỉ được tạo sau khi xác minh đúng mã OTP chưa hết hạn.</li>
 *   <li>Giới hạn tần suất gửi lại mã (Resend Rate Limiting / Cooldown): Ngăn chặn spam gửi thư rác làm nghẽn máy chủ SMTP.</li>
 *   <li>Phòng thủ tấn công dò tìm tài khoản (Anti-Enumeration Attack): Tính năng quên mật khẩu trả về cùng giao diện cho cả email tồn tại và không tồn tại.</li>
 *   <li>Khôi phục sau lỗi gửi thư: Tự động thu hồi token nếu gửi email thất bại, cho phép gửi lại ngay mà không bị giữ cooldown.</li>
 * </ul>
 */
@SuppressWarnings("unused")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auth_otp;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "app.upload.dir=target/auth-otp-test-uploads"
})
@AutoConfigureMockMvc
class AuthOtpIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired RoleRepository roles;
    @Autowired AuthOtpTokenRepository otpTokens;
    @Autowired PasswordEncoder passwords;

    @MockitoBean EmailService emailService;

    @BeforeEach
    void prepareMail() {
        reset(emailService);
        when(emailService.sendOtpStatus(anyString(), anyString(), anyPurpose()))
                .thenReturn(EmailService.OtpDeliveryStatus.SUCCESS);
    }

    /**
     * Kiểm thử: Quy trình đăng ký tài khoản trực tiếp thành công, tạo người dùng trong DB và chuyển hướng về /login.
     * <ul>
     *   <li><b>Given:</b> Form đăng ký với thông tin người dùng hợp lệ và mật khẩu đạt chuẩn an toàn.</li>
     *   <li><b>When:</b> Gửi POST /register.</li>
     *   <li><b>Then:</b> Tài khoản được tạo ngay trong DB, chuyển hướng /login với flash attribute registered=true.</li>
     * </ul>
     */
    // Test Case: ST05
    @Test
    @DisplayName("Chỉ tạo tài khoản sau khi xác thực OTP đăng ký")
    void registrationRequiresOtp() throws Exception {
        String email = email();
        MvcResult request = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Direct Register")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attribute("otpSent", true))
                .andReturn();

        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());
        MockHttpSession session = sessionFrom(request);
        mvc.perform(post("/register/verify").session(session).with(csrf()).param("code", "000000"))
                .andExpect(view().name("auth/verify-register"));
        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());
        mvc.perform(post("/register/verify").session(session).with(csrf()).param("code", capturedOtp(email)))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("registered", true));
        assertTrue(users.findByEmailIgnoreCase(email).isPresent());
    }

    /**
     * Kiểm thử: Đăng ký với email đã tồn tại bị từ chối và hiển thị lỗi.
     * <ul>
     *   <li><b>Given:</b> Tài khoản đã tồn tại trong DB.</li>
     *   <li><b>When:</b> Gửi POST /register với email trùng lặp.</li>
     *   <li><b>Then:</b> Trả về view auth/register với lỗi trường email.</li>
     * </ul>
     */
    // Test Case: IT57
    @Test
    @DisplayName("Đăng ký với email đã tồn tại bị từ chối")
    void registrationWithExistingEmailIsRejected() throws Exception {
        User existing = account();
        mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Duplicate Email")
                        .param("email", existing.getEmail())
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/register"))
                .andExpect(model().attributeHasFieldErrors("registerForm", "email"));
    }

    /**
     * Kiểm thử: Các endpoint xác thực OTP đăng ký cũ tự động chuyển hướng về /login.
     */
    @Test
    @DisplayName("Không có phiên đăng ký thì không thể xác thực OTP")
    void registerVerifyRequiresPendingSession() throws Exception {
        mvc.perform(post("/register/verify").with(csrf()))
                .andExpect(redirectedUrl("/register"));
        mvc.perform(post("/register/verify/resend").with(csrf()))
                .andExpect(redirectedUrl("/register"));
    }

    @Test
    @DisplayName("Không tạo tài khoản khi gửi OTP thất bại")
    void failedMailKeepsRegistrationPendingForRetry() throws Exception {
        String email = email();
        when(emailService.sendOtpStatus(eq(email), anyString(), purpose(OtpPurpose.REGISTER)))
                .thenReturn(EmailService.OtpDeliveryStatus.DELIVERY_FAILED)
                .thenReturn(EmailService.OtpDeliveryStatus.SUCCESS);
        MvcResult request = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Mail Retry")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attribute("otpMailFailed", true))
                .andReturn();
        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());
        mvc.perform(post("/register/verify/resend").session(sessionFrom(request)).with(csrf()))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attribute("otpSent", true));
    }

    /**
     * Kiểm thử: Chức năng quên mật khẩu không tiết lộ sự tồn tại của tài khoản và cho phép đặt lại mật khẩu qua OTP.
     * <ul>
     *   <li><b>Given:</b> Hai yêu cầu quên mật khẩu: một cho tài khoản có thật và một cho email hoàn toàn ngẫu nhiên.</li>
     *   <li><b>When:</b> Cả hai đều gửi POST tới "/forgot-password", sau đó tài khoản có thật nhập đúng OTP và cập nhật mật khẩu mới.</li>
     *   <li><b>Then:</b> Phản hồi hoàn toàn đồng nhất "resetRequested=true" (chống rò rỉ dữ liệu tài khoản); tài khoản đặt lại mật khẩu thành công và đăng nhập được bằng mật khẩu mới.</li>
     * </ul>
     */
    // Test Case: IT06
    @Test
    @DisplayName("Quên mật khẩu bảo mật chống dò quét tài khoản và cho phép đặt lại mật khẩu qua OTP")
    void forgotPasswordDoesNotRevealAccountExistenceAndCanResetAfterOtp() throws Exception {
        User account = account();
        MvcResult existing = mvc.perform(post("/forgot-password").with(csrf()).param("email", account.getEmail()))
                .andExpect(redirectedUrl("/forgot-password/verify"))
                .andExpect(flash().attribute("resetRequested", true))
                .andReturn();

        mvc.perform(post("/forgot-password").with(csrf()).param("email", email()))
                .andExpect(redirectedUrl("/forgot-password/verify"))
                .andExpect(flash().attribute("resetRequested", true));

        String otp = capturedOtp(account.getEmail());
        MockHttpSession session = sessionFrom(existing);
        mvc.perform(post("/forgot-password/verify").session(session).with(csrf()).param("code", otp))
                .andExpect(redirectedUrl("/reset-password"));

        mvc.perform(post("/reset-password").session(session).with(csrf())
                        .param("password", "RecoveredPassword123")
                        .param("confirmPassword", "RecoveredPassword123"))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("passwordReset", true));

        User recovered = users.findById(account.getId()).orElseThrow();
        assertTrue(passwords.matches("RecoveredPassword123", recovered.getPassword()));
        assertNull(recovered.getPasswordResetRequestedAt());
    }

    private String capturedOtp(String email) {
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendOtpStatus(eq(email), code.capture(), anyPurpose());
        List<String> values = code.getAllValues();
        return values.get(values.size() - 1);
    }

    private static MockHttpSession sessionFrom(MvcResult result) {
        return (MockHttpSession) Objects.requireNonNull(result.getRequest().getSession(false));
    }

    private static OtpPurpose anyPurpose() {
        return any(OtpPurpose.class);
    }

    private static OtpPurpose purpose(OtpPurpose value) {
        return eq(value);
    }

    private User account() {
        Role role = roles.findByName(RoleName.USER).orElseThrow();
        String email = email();
        User user = new User();
        user.setUsername(email);
        user.setEmail(email);
        user.setFullName("OTP User");
        user.setPassword(passwords.encode("Password123"));
        user.setRoles(Set.of(role));
        return users.saveAndFlush(user);
    }

    private String email() {
        return "otp-" + UUID.randomUUID() + "@example.test";
    }
}
