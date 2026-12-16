package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.RegisterForm;
import com.hieu.edurepo.dto.OtpForm;
import com.hieu.edurepo.dto.ResetPasswordForm;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.Gender;
import com.hieu.edurepo.enums.OtpPurpose;
import com.hieu.edurepo.observability.OperationalMetrics;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.EmailService;
import com.hieu.edurepo.service.OtpService;
import com.hieu.edurepo.service.UserService;
import com.hieu.edurepo.util.PasswordPolicy;
import com.hieu.edurepo.util.ProfileFieldValidator;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.Serializable;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Controller xử lý toàn bộ luồng xác thực người dùng: đăng nhập, đăng ký,
 * quên mật khẩu và đặt lại mật khẩu qua OTP.
 *
 * <h3>Luồng đăng ký:</h3>
 * <ol>
 *   <li>Người dùng điền form đăng ký → validate (chính sách mật khẩu, email trùng).</li>
 *   <li>Gửi OTP tới email, sau đó tạo tài khoản khi mã được xác thực.</li>
 * </ol>
 *
 * <h3>Luồng quên mật khẩu:</h3>
 * <ol>
 *   <li>Nhập email → gửi OTP (không tiết lộ email có tồn tại hay không).</li>
 *   <li>Nhập OTP → lưu trạng thái "đã xác thực" vào session.</li>
 *   <li>Đặt mật khẩu mới → xóa session → chuyển đến trang đăng nhập.</li>
 * </ol>
 *
 * <p>Mọi hành động thành công đều được ghi vào audit log thông qua {@code AuditLogService}.</p>
 */
@Controller
public class AuthController {
    // Các khóa session này lưu trạng thái tạm của luồng OTP.
    // Dữ liệu chỉ nằm trong phiên trình duyệt, không tạo user/reset password trước khi xác thực mã.
    private static final String PENDING_RESET_EMAIL = "PENDING_RESET_EMAIL";
    private static final String VERIFIED_RESET_EMAIL = "VERIFIED_RESET_EMAIL";
    private static final String PENDING_REGISTER = "PENDING_REGISTER";

    private record PendingRegistration(String fullName, String email, String password,
                                       String phoneNumber, LocalDate dateOfBirth, String gender)
            implements Serializable { }

    private final UserService userService;
    private final OtpService otpService;
    private final EmailService emailService;
    private final AuditLogService auditLogs;
    private final OperationalMetrics metrics;

    /**
     * Khởi tạo AuthController với đầy đủ các dịch vụ người dùng, OTP, email và kiểm toán.
     *
     * @param userService Dịch vụ quản lý tài khoản người dùng
     * @param otpService Dịch vụ phát hành và xác minh mã OTP bảo mật
     * @param emailService Dịch vụ gửi thư điện tử chứa mã xác thực
     * @param auditLogs Dịch vụ ghi nhận lịch sử nhật ký kiểm toán hệ thống
     * @param metrics Bộ thu thập số liệu vận hành và quan sát hệ thống
     */
    public AuthController(UserService userService, OtpService otpService, EmailService emailService,
                          AuditLogService auditLogs, OperationalMetrics metrics) {
        this.userService = userService;
        this.otpService = otpService;
        this.emailService = emailService;
        this.auditLogs = auditLogs;
        this.metrics = metrics;
    }

    /**
     * Hiển thị trang đăng nhập hệ thống.
     *
     * @return Tên view giao diện đăng nhập (auth/login)
     */
    @GetMapping("/login")
    public String login() { return "auth/login"; }

    /**
     * Hiển thị trang thông báo từ chối quyền truy cập (HTTP 403 Forbidden).
     *
     * @return Tên view thông báo lỗi truy cập (auth/access-denied)
     */
    @GetMapping("/access-denied")
    public String accessDenied() { return "auth/access-denied"; }

    /**
     * Hiển thị biểu mẫu đăng ký tài khoản thành viên mới.
     *
     * @param model Đối tượng chứa thuộc tính truyền sang view
     * @return Tên view giao diện đăng ký (auth/register)
     */
    @GetMapping("/register")
    public String register(Model model) {
        if (!model.containsAttribute("registerForm")) model.addAttribute("registerForm", new RegisterForm());
        model.addAttribute("genderOptions", Gender.options());
        return "auth/register";
    }

    /**
     * Tiếp nhận và xử lý đăng ký tài khoản mới trực tiếp (xác thực dữ liệu và tạo tài khoản).
     *
     * @param form Biểu mẫu đăng ký chứa họ tên, email, mật khẩu và xác nhận mật khẩu
     * @param bindingResult Kết quả kiểm tra tính hợp lệ dữ liệu
     * @param model Đối tượng truyền dữ liệu sang view nếu có lỗi
     * @param redirectAttributes Chuyển hướng kèm flash attribute thông báo thành công
     * @return Chuyển hướng về /login khi thành công hoặc trả lại view khi có lỗi
     */
    @PostMapping("/register")
    public String register(@Valid @ModelAttribute("registerForm") RegisterForm form,
                           BindingResult bindingResult, Model model,
                           RedirectAttributes redirectAttributes, HttpSession session) {
        model.addAttribute("genderOptions", Gender.options());
        if (!PasswordPolicy.isValid(form.getPassword())) {
            bindingResult.rejectValue("password", "password.policy", PasswordPolicy.MESSAGE);
        }
        if (!Objects.equals(form.getPassword(), form.getConfirmPassword())) {
            bindingResult.rejectValue("confirmPassword", "password.mismatch", "Mật khẩu xác nhận không khớp");
        }
        if (!ProfileFieldValidator.isValidRegisterPhone(form.getPhoneNumber())) {
            bindingResult.rejectValue("phoneNumber", "phone.invalid",
                    "Số điện thoại chỉ gồm chữ số, khoảng trắng, dấu + và có từ 9 đến 15 chữ số");
        }
        if (!bindingResult.hasFieldErrors("dateOfBirth")
                && !ProfileFieldValidator.isValidDateOfBirth(form.getDateOfBirth())) {
            bindingResult.rejectValue("dateOfBirth", "dateOfBirth.invalid",
                    "Ngày sinh phải là ngày trong quá khứ và từ năm 1900 trở đi");
        }
        if (!Gender.isValid(form.getGender())) {
            bindingResult.rejectValue("gender", "gender.invalid", "Giới tính không hợp lệ");
        }
        if (bindingResult.hasErrors()) return "auth/register";
        try {
            if (userService.emailExists(form.getEmail())) {
                bindingResult.rejectValue("email", "email.exists", "Email này đã được đăng ký");
                return "auth/register";
            }
            String email = form.getEmail().trim();
            String phone = form.getPhoneNumber() == null || form.getPhoneNumber().isBlank()
                    ? null : form.getPhoneNumber().trim();
            String gender = Gender.normalize(form.getGender());
            session.setAttribute(PENDING_REGISTER,
                    new PendingRegistration(form.getFullName(), email, form.getPassword(),
                            phone, form.getDateOfBirth(), gender));
            try {
                sendOtp(email, OtpPurpose.REGISTER, redirectAttributes);
            } catch (OtpService.OtpCooldownException exception) {
                redirectAttributes.addFlashAttribute("otpCooldownSeconds", exception.getSecondsRemaining());
            }
            return "redirect:/register/verify";
        } catch (IllegalStateException exception) {
            if ("EMAIL_EXISTS".equals(exception.getMessage())) {
                bindingResult.rejectValue("email", "email.exists", "Email này đã được đăng ký");
                return "auth/register";
            }
            model.addAttribute("errorMessage", exception.getMessage());
            return "auth/register";
        }
    }

    @GetMapping("/register/verify")
    public String verifyRegister(Model model, HttpSession session) {
        PendingRegistration pending = (PendingRegistration) session.getAttribute(PENDING_REGISTER);
        if (pending == null) return "redirect:/register";
        if (!model.containsAttribute("otpForm")) model.addAttribute("otpForm", new OtpForm());
        model.addAttribute("email", pending.email());
        return "auth/verify-register";
    }

    @PostMapping("/register/verify")
    public String verifyRegisterPost(@Valid @ModelAttribute("otpForm") OtpForm form,
                                     BindingResult bindingResult, Model model, HttpSession session,
                                     RedirectAttributes redirectAttributes) {
        PendingRegistration pending = (PendingRegistration) session.getAttribute(PENDING_REGISTER);
        if (pending == null) return "redirect:/register";
        model.addAttribute("email", pending.email());
        if (bindingResult.hasErrors()) return "auth/verify-register";
        OtpService.OtpVerification verification = otpService.verify(pending.email(), OtpPurpose.REGISTER, form.getCode());
        if (verification != OtpService.OtpVerification.VALID) {
            bindingResult.rejectValue("code", "otp.invalid", otpMessage(verification));
            return "auth/verify-register";
        }
        try {
            User registeredUser = userService.register(
                    pending.fullName(), pending.email(), pending.password(),
                    pending.phoneNumber(), pending.dateOfBirth(), pending.gender());
            auditLogs.recordAsUser(registeredUser, AuditAction.USER_REGISTERED,
                    AuditTargetType.USER, registeredUser.getId(), "Đăng ký tài khoản mới", AuditResult.SUCCESS);
            session.removeAttribute(PENDING_REGISTER);
            redirectAttributes.addFlashAttribute("registered", true);
            return "redirect:/login";
        } catch (IllegalStateException exception) {
            session.removeAttribute(PENDING_REGISTER);
            if (!"EMAIL_EXISTS".equals(exception.getMessage())) throw exception;
            redirectAttributes.addFlashAttribute("errorMessage", "Email này đã được đăng ký. Vui lòng dùng email khác.");
            return "redirect:/register";
        }
    }

    @PostMapping("/register/verify/resend")
    public String resendRegisterOtp(HttpSession session, RedirectAttributes redirectAttributes) {
        PendingRegistration pending = (PendingRegistration) session.getAttribute(PENDING_REGISTER);
        if (pending == null) return "redirect:/register";
        if (userService.emailExists(pending.email())) {
            session.removeAttribute(PENDING_REGISTER);
            redirectAttributes.addFlashAttribute("errorMessage", "Email này đã được đăng ký. Vui lòng dùng email khác.");
            return "redirect:/register";
        }
        try {
            sendOtp(pending.email(), OtpPurpose.REGISTER, redirectAttributes);
        } catch (OtpService.OtpCooldownException exception) {
            redirectAttributes.addFlashAttribute("otpCooldownSeconds", exception.getSecondsRemaining());
        }
        return "redirect:/register/verify";
    }

    /**
     * Hiển thị giao diện yêu cầu quên mật khẩu.
     *
     * @return Tên view quên mật khẩu (auth/forgot-password)
     */
    @GetMapping("/forgot-password")
    public String forgotPassword() { return "auth/forgot-password"; }

    /**
     * Tiếp nhận yêu cầu quên mật khẩu và phát hành mã OTP gửi qua email.
     * Áp dụng kỹ thuật Timing / Response Blind để ngăn chặn việc dò tìm email tồn tại.
     *
     * @param email Địa chỉ email yêu cầu cấp lại mật khẩu
     * @param redirectAttributes Flash attribute thông báo đã gửi yêu cầu
     * @param session Phiên làm việc lưu email tạm thời
     * @return Chuyển hướng đến trang xác nhận OTP (/forgot-password/verify)
     */
    @PostMapping("/forgot-password")
    public String forgotPassword(@RequestParam String email, RedirectAttributes redirectAttributes,
                                 HttpSession session) {
        String normalizedEmail = email == null ? "" : email.trim();
        session.setAttribute(PENDING_RESET_EMAIL, normalizedEmail);
        // Không báo khác nhau giữa email tồn tại và không tồn tại.
        // Đây là kỹ thuật chống dò tài khoản qua màn hình quên mật khẩu.
        if (userService.activeAccountExists(normalizedEmail)) {
            userService.requestPasswordReset(normalizedEmail);
            try {
                sendOtp(normalizedEmail, OtpPurpose.PASSWORD_RESET, redirectAttributes);
            } catch (OtpService.OtpCooldownException exception) {
                redirectAttributes.addFlashAttribute("otpCooldownSeconds", exception.getSecondsRemaining());
            }
        }
        redirectAttributes.addFlashAttribute("resetRequested", true);
        return "redirect:/forgot-password/verify";
    }

    /**
     * Hiển thị giao diện nhập mã OTP để xác nhận đặt lại mật khẩu.
     *
     * @param model Đối tượng chứa thuộc tính truyền sang view
     * @param session Phiên làm việc chứa email đang chờ đặt lại mật khẩu
     * @return Tên view nhập mã OTP (auth/verify-reset)
     */
    @GetMapping("/forgot-password/verify")
    public String verifyReset(Model model, HttpSession session) {
        String email = (String) session.getAttribute(PENDING_RESET_EMAIL);
        if (email == null || email.isBlank()) return "redirect:/forgot-password";
        if (!model.containsAttribute("otpForm")) model.addAttribute("otpForm", new OtpForm());
        model.addAttribute("email", email);
        return "auth/verify-reset";
    }

    /**
     * Xác thực mã OTP đặt lại mật khẩu và cấp quyền truy cập vào màn hình đặt mật khẩu mới.
     *
     * @param form Biểu mẫu chứa mã OTP 6 chữ số
     * @param bindingResult Kết quả kiểm tra tính hợp lệ dữ liệu
     * @param model Đối tượng truyền dữ liệu sang view
     * @param session Phiên làm việc nâng cấp trạng thái xác thực
     * @param redirectAttributes Chuyển hướng kèm flash attribute
     * @return Chuyển tiếp tới /reset-password nếu hợp lệ hoặc view lỗi nếu sai mã
     */
    @PostMapping("/forgot-password/verify")
    public String verifyReset(@Valid @ModelAttribute("otpForm") OtpForm form,
                              BindingResult bindingResult,
                              Model model,
                              HttpSession session,
                              RedirectAttributes redirectAttributes) {
        String email = (String) session.getAttribute(PENDING_RESET_EMAIL);
        if (email == null || email.isBlank()) return "redirect:/forgot-password";
        model.addAttribute("email", email);
        if (bindingResult.hasErrors()) return "auth/verify-reset";
        OtpService.OtpVerification verification = otpService.verify(email, OtpPurpose.PASSWORD_RESET, form.getCode());
        if (verification != OtpService.OtpVerification.VALID) {
            bindingResult.rejectValue("code", "otp.invalid", otpMessage(verification));
            return "auth/verify-reset";
        }
        // Sau khi OTP đúng, đổi trạng thái session từ "đang chờ OTP" sang "được phép đặt mật khẩu mới".
        // Người dùng truy cập thẳng /reset-password mà chưa qua bước này sẽ bị chuyển về quên mật khẩu.
        session.removeAttribute(PENDING_RESET_EMAIL);
        session.setAttribute(VERIFIED_RESET_EMAIL, email);
        return "redirect:/reset-password";
    }

    /**
     * Gửi lại mã OTP đặt lại mật khẩu.
     *
     * @param session Phiên làm việc chứa email
     * @param redirectAttributes Flash attribute thông báo thời gian đếm ngược
     * @return Chuyển hướng lại trang nhập OTP
     */
    @PostMapping("/forgot-password/verify/resend")
    public String resendResetOtp(HttpSession session, RedirectAttributes redirectAttributes) {
        String email = (String) session.getAttribute(PENDING_RESET_EMAIL);
        if (email == null || email.isBlank()) return "redirect:/forgot-password";
        if (userService.activeAccountExists(email)) {
            try {
                sendOtp(email, OtpPurpose.PASSWORD_RESET, redirectAttributes);
            } catch (OtpService.OtpCooldownException exception) {
                redirectAttributes.addFlashAttribute("otpCooldownSeconds", exception.getSecondsRemaining());
            }
        }
        redirectAttributes.addFlashAttribute("resetRequested", true);
        return "redirect:/forgot-password/verify";
    }

    /**
     * Hiển thị giao diện thiết lập mật khẩu mới sau khi xác thực OTP thành công.
     *
     * @param model Đối tượng chứa form đổi mật khẩu
     * @param session Phiên làm việc chứa email đã qua xác thực OTP
     * @return Tên view nhập mật khẩu mới (auth/reset-password)
     */
    @GetMapping("/reset-password")
    public String resetPassword(Model model, HttpSession session) {
        if (session.getAttribute(VERIFIED_RESET_EMAIL) == null) return "redirect:/forgot-password";
        if (!model.containsAttribute("resetPasswordForm")) model.addAttribute("resetPasswordForm", new ResetPasswordForm());
        return "auth/reset-password";
    }

    /**
     * Tiếp nhận và thực hiện cập nhật mật khẩu mới của tài khoản vào cơ sở dữ liệu.
     *
     * @param form Biểu mẫu chứa mật khẩu mới và xác nhận mật khẩu
     * @param bindingResult Kết quả kiểm tra độ mạnh và tính khớp của mật khẩu
     * @param session Phiên làm việc
     * @param redirectAttributes Flash attribute thông báo đổi mật khẩu thành công
     * @return Chuyển hướng về trang đăng nhập (/login) hoặc trả lại view khi có lỗi
     */
    @PostMapping("/reset-password")
    public String resetPassword(@Valid @ModelAttribute("resetPasswordForm") ResetPasswordForm form,
                                BindingResult bindingResult,
                                HttpSession session,
                                RedirectAttributes redirectAttributes) {
        String email = (String) session.getAttribute(VERIFIED_RESET_EMAIL);
        if (email == null) return "redirect:/forgot-password";
        if (!PasswordPolicy.isValid(form.getPassword())) {
            bindingResult.rejectValue("password", "password.policy", PasswordPolicy.MESSAGE);
        }
        if (!Objects.equals(form.getPassword(), form.getConfirmPassword())) {
            bindingResult.rejectValue("confirmPassword", "password.mismatch", "Mật khẩu xác nhận không khớp");
        }
        if (bindingResult.hasErrors()) return "auth/reset-password";
        userService.resetPassword(email, form.getPassword());
        User resetUser = userService.findByEmail(email);
        auditLogs.recordAsUser(resetUser, AuditAction.PASSWORD_RESET,
                AuditTargetType.USER, resetUser == null ? null : resetUser.getId(),
                "Đặt lại mật khẩu qua luồng OTP", AuditResult.SUCCESS);
        session.removeAttribute(VERIFIED_RESET_EMAIL);
        redirectAttributes.addFlashAttribute("passwordReset", true);
        return "redirect:/login";
    }

    private void sendOtp(String email, OtpPurpose purpose, RedirectAttributes redirectAttributes) {
        // OtpService chỉ tạo và lưu hash OTP; EmailService mới chịu trách nhiệm gửi mã gốc cho người dùng.
        OtpService.OtpIssue issue = otpService.issue(email, purpose);
        EmailService.OtpDeliveryStatus deliveryStatus;
        try {
            deliveryStatus = emailService.sendOtpStatus(email, issue.code(), purpose);
        } catch (RuntimeException deliveryFailure) {
            otpService.revoke(issue);
            metrics.otpRevoked(purpose);
            throw deliveryFailure;
        }
        if (deliveryStatus != EmailService.OtpDeliveryStatus.SUCCESS) {
            // The user cannot use a code they never received. Revoking this exact issue also
            // removes its resend cooldown without affecting a newer concurrent OTP.
            otpService.revoke(issue);
            metrics.otpRevoked(purpose);
        }
        switch (deliveryStatus) {
            case SUCCESS -> redirectAttributes.addFlashAttribute("otpSent", true);
            case CONFIGURATION_ERROR -> redirectAttributes.addFlashAttribute("otpMailSkipped", true);
            case DELIVERY_FAILED -> redirectAttributes.addFlashAttribute("otpMailFailed", true);
        }
    }

    private String otpMessage(OtpService.OtpVerification verification) {
        return switch (verification) {
            case EXPIRED, MISSING -> "Mã OTP không đúng hoặc đã hết hạn. Hãy gửi lại mã mới.";
            case LOCKED -> "Bạn đã nhập sai quá nhiều lần. Hãy gửi lại mã mới.";
            default -> "Mã OTP không đúng";
        };
    }
}
