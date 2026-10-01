package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.AuthOtpToken;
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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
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
     * Kiểm thử: Quy trình đăng ký tài khoản bắt buộc xác minh mã OTP chính xác trước khi tạo người dùng trong DB.
     * <ul>
     *   <li><b>Given:</b> Form đăng ký với thông tin người dùng hợp lệ và mật khẩu đạt chuẩn an toàn.</li>
     *   <li><b>When:</b>
     *     <ol>
     *       <li>Gửi POST /register -> chuyển hướng đến trang xác thực /register/verify.</li>
     *       <li>Kiểm tra DB: mã OTP đã được băm một chiều và tài khoản chưa được tạo.</li>
     *       <li>Nhập mã OTP sai "000000".</li>
     *       <li>Nhập đúng mã OTP được trích xuất từ mock EmailService.</li>
     *     </ol>
     *   </li>
     *   <li><b>Then:</b> Mã sai bị từ chối; mã đúng kích hoạt tạo tài khoản thành công và chuyển hướng đến trang đăng nhập.</li>
     * </ul>
     */
    @Test
    @DisplayName("Quy trình đăng ký chờ mã OTP chính xác mới tạo tài khoản người dùng")
    void registrationWaitsForCorrectOtpBeforeCreatingAccount() throws Exception {
        String email = email();
        MvcResult start = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "OTP Register")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andReturn();

        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());
        String otp = capturedOtp(email);
        AuthOtpToken token = otpTokens.findTopByEmailIgnoreCaseAndPurposeAndConsumedAtIsNullOrderByCreatedAtDesc(
                email, OtpPurpose.REGISTER).orElseThrow();
        assertNotEquals(otp, token.getCodeHash());

        MockHttpSession session = sessionFrom(start);
        mvc.perform(post("/register/verify").session(session).with(csrf()).param("code", "000000"))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/verify-register"))
                .andExpect(model().attributeHasFieldErrors("otpForm", "code"));
        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());

        mvc.perform(post("/register/verify").session(session).with(csrf()).param("code", otp))
                .andExpect(redirectedUrl("/login"))
                .andExpect(flash().attribute("registered", true));
        assertTrue(users.findByEmailIgnoreCase(email).isPresent());
    }

    /**
     * Kiểm thử: Mã OTP đăng ký đã hết hạn (expired) không được phép kích hoạt tạo tài khoản.
     * <ul>
     *   <li><b>Given:</b> Mã OTP đăng ký được tạo nhưng thời gian expiresAt bị lùi về quá khứ (đã hết hạn).</li>
     *   <li><b>When:</b> Người dùng gửi mã này lên endpoint /register/verify.</li>
     *   <li><b>Then:</b> Hệ thống báo lỗi mã hết hạn, hiển thị lỗi trường "code" và tài khoản không được tạo.</li>
     * </ul>
     */
    @Test
    @DisplayName("Mã OTP đăng ký đã hết hạn bị từ chối và không kích hoạt tài khoản")
    void expiredRegistrationOtpDoesNotCreateAccount() throws Exception {
        String email = email();
        MvcResult start = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Expired OTP")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andReturn();

        String otp = capturedOtp(email);
        AuthOtpToken token = otpTokens.findTopByEmailIgnoreCaseAndPurposeAndConsumedAtIsNullOrderByCreatedAtDesc(
                email, OtpPurpose.REGISTER).orElseThrow();
        token.setExpiresAt(token.getCreatedAt().minusMinutes(1));
        otpTokens.saveAndFlush(token);

        MockHttpSession session = sessionFrom(start);
        mvc.perform(post("/register/verify").session(session).with(csrf()).param("code", otp))
                .andExpect(status().isOk())
                .andExpect(view().name("auth/verify-register"))
                .andExpect(model().attributeHasFieldErrors("otpForm", "code"));
        assertTrue(users.findByEmailIgnoreCase(email).isEmpty());
    }

    /**
     * Kiểm thử: Giới hạn tần suất gửi lại mã OTP (Cooldown Rate Limiting) để chống thư rác.
     * <ul>
     *   <li><b>Given:</b> Người dùng vừa gửi yêu cầu đăng ký tài khoản.</li>
     *   <li><b>When:</b> Ngay lập tức gửi yêu cầu gửi lại OTP qua endpoint /register/verify/resend.</li>
     *   <li><b>Then:</b> Hệ thống trả về flash attribute "otpCooldownSeconds", EmailService không bị gọi lần 2.</li>
     * </ul>
     */
    @Test
    @DisplayName("Giới hạn thời gian chờ giữa hai lần gửi lại mã OTP đăng ký")
    void registrationResendIsRateLimited() throws Exception {
        String email = email();
        MvcResult start = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Cooldown OTP")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andReturn();

        MockHttpSession session = sessionFrom(start);
        mvc.perform(post("/register/verify/resend").session(session).with(csrf()))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attributeExists("otpCooldownSeconds"));
        verify(emailService, times(1)).sendOtpStatus(eq(email), anyString(), purpose(OtpPurpose.REGISTER));
    }

    /**
     * Kiểm thử: Gửi email thất bại lập tức thu hồi token OTP và không giữ thời gian chờ cooldown.
     * <ul>
     *   <li><b>Given:</b> Máy chủ email ném lỗi cấu hình CONFIGURATION_ERROR trong lần gửi đầu tiên.</li>
     *   <li><b>When:</b> Người dùng thực hiện đăng ký và sau đó bấm gửi lại khi sự cố được khắc phục.</li>
     *   <li><b>Then:</b> Token lỗi bị xóa dọn dẹp, cho phép gửi lại thành công ngay lập tức ở lần tiếp theo.</li>
     * </ul>
     */
    @Test
    @DisplayName("Thu hồi token OTP khi gửi email lỗi và cho phép gửi lại ngay không bị cooldown")
    void failedEmailDeliveryRevokesOtpAndDoesNotKeepCooldown() throws Exception {
        String email = email();
        when(emailService.sendOtpStatus(eq(email), anyString(), purpose(OtpPurpose.REGISTER)))
                .thenReturn(EmailService.OtpDeliveryStatus.CONFIGURATION_ERROR,
                        EmailService.OtpDeliveryStatus.SUCCESS);

        MvcResult start = mvc.perform(post("/register").with(csrf())
                        .param("fullName", "Mail Failure")
                        .param("email", email)
                        .param("password", "Password123")
                        .param("confirmPassword", "Password123"))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attribute("otpMailSkipped", true))
                .andReturn();

        assertTrue(otpTokens.findTopByEmailIgnoreCaseAndPurposeAndConsumedAtIsNullOrderByCreatedAtDesc(
                email, OtpPurpose.REGISTER).isEmpty());

        MockHttpSession session = sessionFrom(start);
        mvc.perform(post("/register/verify/resend").session(session).with(csrf()))
                .andExpect(redirectedUrl("/register/verify"))
                .andExpect(flash().attribute("otpSent", true));
        verify(emailService, times(2)).sendOtpStatus(eq(email), anyString(), purpose(OtpPurpose.REGISTER));
    }

    /**
     * Kiểm thử: Chức năng quên mật khẩu không tiết lộ sự tồn tại của tài khoản và cho phép đặt lại mật khẩu qua OTP.
     * <ul>
     *   <li><b>Given:</b> Hai yêu cầu quên mật khẩu: một cho tài khoản có thật và một cho email hoàn toàn ngẫu nhiên.</li>
     *   <li><b>When:</b> Cả hai đều gửi POST tới "/forgot-password", sau đó tài khoản có thật nhập đúng OTP và cập nhật mật khẩu mới.</li>
     *   <li><b>Then:</b> Phản hồi hoàn toàn đồng nhất "resetRequested=true" (chống rò rỉ dữ liệu tài khoản); tài khoản đặt lại mật khẩu thành công và đăng nhập được bằng mật khẩu mới.</li>
     * </ul>
     */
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
