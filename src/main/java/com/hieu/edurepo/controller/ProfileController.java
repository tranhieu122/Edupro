package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.ProfileForm;
import com.hieu.edurepo.enums.CareerTrack;
import com.hieu.edurepo.enums.Gender;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.ProfileService;
import com.hieu.edurepo.service.AvatarStorageService;
import com.hieu.edurepo.util.ProfileFieldValidator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bộ điều hướng quản trị thông tin cá nhân người học (Profile Controller).
 * Cho phép xem hồ sơ, chỉnh sửa thông tin sinh viên, đổi ảnh đại diện và đổi mật khẩu an toàn.
 */
@Controller
@RequestMapping("/profile")
public class ProfileController {

    private final ProfileService profiles;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.mentor.repository.UserLearningProfileRepository learningProfiles;
    private final AvatarStorageService avatars;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.security.AccountSessionCacheService accountSessionCache;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo ProfileController với các dịch vụ hồ sơ và lưu trữ ảnh đại diện.
     *
     * @param profiles Dịch vụ quản lý thông tin hồ sơ tài khoản
     * @param avatars Dịch vụ lưu trữ và sinh ảnh đại diện avatar
     */
    public ProfileController(ProfileService profiles, AvatarStorageService avatars) {
        this.profiles = profiles;
        this.avatars = avatars;
    }

    /**
     * Giới hạn các trường được phép liên kết từ form gửi lên để ngăn chặn lỗ hổng Mass Assignment.
     *
     * @param binder Bộ liên kết dữ liệu WebDataBinder của Spring MVC
     */
    @InitBinder("profileForm")
    void allowedFields(WebDataBinder binder) {
        binder.setAllowedFields("fullName", "phoneNumber", "dateOfBirth", "gender", "careerTrack",
                "affiliation", "organization", "bio");
    }

    private void populateProfileViewModel(CustomUserPrincipal principal, Model model) {
        if (learningProfiles != null) {
            learningProfiles.findById(principal.getId()).ifPresent(plan -> model.addAttribute("learningPlan", plan));
        }
        model.addAttribute("genderOptions", Gender.options());
        model.addAttribute("careerTrackOptions", CareerTrack.options());
        int activeSessions = accountSessionCache != null
                ? Math.max(1, accountSessionCache.countActiveSessions(principal.getId()))
                : 1;
        model.addAttribute("activeSessionCount", activeSessions);
    }

    /**
     * Hiển thị trang hồ sơ cá nhân của người dùng.
     *
     * @param principal Thông tin tài khoản người dùng đăng nhập hiện tại
     * @param model Đối tượng chứa dữ liệu truyền sang giao diện
     * @return Tên view hiển thị trang hồ sơ (profile/index)
     */
    @GetMapping
    public String profile(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        var account = profiles.get(principal.getId());
        model.addAttribute("account", account);
        model.addAttribute("profileForm", account.form());
        populateProfileViewModel(principal, model);
        return "profile/index";
    }

    @PostMapping("/sessions/logout-others")
    public String logoutOtherSessions(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      HttpServletRequest request,
                                      RedirectAttributes flash) {
        var currentSession = request.getSession(false);
        String keepId = currentSession != null ? currentSession.getId() : null;
        if (accountSessionCache != null) {
            accountSessionCache.invalidateAndExpireSessions(principal.getId(), keepId);
        }
        if (auditLogs != null) {
            auditLogs.record(com.hieu.edurepo.enums.AuditAction.LOGOUT,
                    com.hieu.edurepo.enums.AuditTargetType.USER,
                    principal.getId(),
                    principal.getUsername(),
                    "Đăng xuất tất cả các thiết bị / phiên đăng nhập khác",
                    com.hieu.edurepo.enums.AuditResult.SUCCESS);
        }
        ToastFlash.add(flash, "success", "Đã thu hồi phiên khác",
                "Tất cả các phiên đăng nhập khác của tài khoản đã được kết thúc.");
        return "redirect:/profile";
    }

    /**
     * Cập nhật thống nhất thông tin hồ sơ cá nhân (họ tên, số điện thoại, ngày sinh, giới tính,
     * định hướng nghề nghiệp, đơn vị công tác, tiểu sử) và ảnh đại diện tùy chọn trong cùng một yêu cầu.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param profileForm Biểu mẫu hồ sơ cá nhân đã được validate
     * @param binding Kết quả kiểm tra tính hợp lệ dữ liệu
     * @param avatar Tệp ảnh đại diện tùy chọn (multipart/form-data)
     * @param model Đối tượng truyền dữ liệu sang view nếu có lỗi
     * @param flash Flash attribute thông báo kết quả cập nhật
     * @param response Đối tượng HTTP response để thiết lập status code khi lỗi
     * @return Chuyển hướng về /profile hoặc trả lại view khi có lỗi form
     */
    @PostMapping
    public String save(@AuthenticationPrincipal CustomUserPrincipal principal,
                       @Valid @ModelAttribute("profileForm") ProfileForm profileForm,
                       BindingResult binding,
                       @RequestParam(value = "avatar", required = false) MultipartFile avatar,
                       Model model, RedirectAttributes flash, HttpServletResponse response) {
        if (!binding.hasFieldErrors("dateOfBirth")
                && !ProfileFieldValidator.isValidDateOfBirth(profileForm.getDateOfBirth())) {
            binding.rejectValue("dateOfBirth", "dateOfBirth.invalid",
                    "Ngày sinh phải là ngày trong quá khứ và từ năm 1900 trở đi.");
        }
        if (!Gender.isValid(profileForm.getGender())) {
            binding.rejectValue("gender", "gender.invalid", "Giới tính không hợp lệ.");
        }
        if (!CareerTrack.isValid(profileForm.getCareerTrack())) {
            binding.rejectValue("careerTrack", "careerTrack.invalid", "Định hướng nghề nghiệp không hợp lệ.");
        }
        if (binding.hasErrors()) {
            model.addAttribute("account", profiles.get(principal.getId()));
            populateProfileViewModel(principal, model);
            response.setStatus(400);
            return "profile/index";
        }
        profiles.updateProfile(principal.getId(), profileForm, avatar);
        flash.addFlashAttribute("success",
                avatar != null && !avatar.isEmpty()
                        ? "Đã lưu thông tin cá nhân và cập nhật ảnh đại diện."
                        : "Đã lưu thông tin cá nhân.");
        return "redirect:/profile";
    }

    /**
     * Trả về tệp tin ảnh đại diện của người dùng (PNG tùy chỉnh hoặc SVG mặc định).
     *
     * @param principal Thông tin tài khoản người dùng
     * @return {@link ResponseEntity} chứa luồng ảnh avatar kèm định dạng media type thích hợp
     */
    @GetMapping("/avatar")
    public ResponseEntity<Resource> avatar(@AuthenticationPrincipal CustomUserPrincipal principal) {
        var profile = profiles.get(principal.getId());
        Resource resource = avatars.load(principal.getId(), profile.avatarRevision());
        String filename = resource.getFilename();
        var type = filename != null && filename.endsWith(".svg")
                ? MediaType.valueOf("image/svg+xml")
                : MediaType.IMAGE_PNG;
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type).body(resource);
    }

    /**
     * Tải lên và cập nhật ảnh đại diện mới cho tài khoản (hỗ trợ JPG, PNG, WEBP).
     *
     * @param principal Thông tin tài khoản người dùng
     * @param file Tệp tin hình ảnh tải lên từ máy tính
     * @param flash Flash attribute thông báo
     * @return Chuyển hướng về trang hồ sơ cá nhân
     */
    @PostMapping("/avatar")
    public String upload(@AuthenticationPrincipal CustomUserPrincipal principal,
                         @RequestParam("avatar") MultipartFile file, RedirectAttributes flash) {
        profiles.uploadAvatar(principal.getId(), file);
        flash.addFlashAttribute("success", "Đã cập nhật ảnh đại diện.");
        return "redirect:/profile";
    }

    /**
     * Xóa ảnh đại diện tùy chỉnh và khôi phục ảnh đại diện SVG mặc định theo tên viết tắt.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param flash Flash attribute thông báo
     * @return Chuyển hướng về trang hồ sơ cá nhân
     */
    @PostMapping("/avatar/delete")
    public String remove(@AuthenticationPrincipal CustomUserPrincipal principal, RedirectAttributes flash) {
        profiles.removeAvatar(principal.getId());
        flash.addFlashAttribute("success", "Đã khôi phục ảnh mặc định.");
        return "redirect:/profile";
    }

    /**
     * Thực hiện thay đổi mật khẩu đăng nhập, hủy bỏ phiên làm việc cũ và chuyển hướng đến trang đăng nhập.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param currentPassword Mật khẩu hiện tại
     * @param newPassword Mật khẩu mới đạt chuẩn chính sách bảo mật
     * @param confirmPassword Xác nhận mật khẩu mới
     * @param authentication Phiên xác thực Spring Security
     * @param request Yêu cầu HTTP
     * @param response Phản hồi HTTP
     * @return Chuyển hướng về trang đăng nhập với thông báo đổi mật khẩu thành công
     */
    @PostMapping("/password")
    public String password(@AuthenticationPrincipal CustomUserPrincipal principal,
                           @RequestParam String currentPassword,
                           @RequestParam String newPassword,
                           @RequestParam String confirmPassword,
                           Authentication authentication, HttpServletRequest request, HttpServletResponse response,
                           RedirectAttributes flash) {
        profiles.changePassword(principal.getId(), currentPassword, newPassword, confirmPassword);
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        ToastFlash.add(flash, "success", "Đã đổi mật khẩu", "Mật khẩu đã được cập nhật. Vui lòng đăng nhập lại.");
        return "redirect:/login";
    }

    /**
     * Xóa vĩnh viễn tài khoản người dùng và đăng xuất khỏi hệ thống (yêu cầu xác nhận mật khẩu và cam kết).
     *
     * @param principal Thông tin tài khoản người dùng
     * @param currentPassword Mật khẩu hiện tại để xác minh danh tính
     * @param confirmation Từ khóa xác nhận (ví dụ: "DELETE")
     * @param acknowledged Cờ xác nhận đã hiểu hậu quả mất toàn bộ dữ liệu
     * @param authentication Phiên xác thực Spring Security
     * @param request Yêu cầu HTTP
     * @param response Phản hồi HTTP
     * @return Chuyển hướng về trang đăng nhập với thông báo tài khoản đã xóa
     */
    @PostMapping("/delete")
    public String delete(@AuthenticationPrincipal CustomUserPrincipal principal,
                         @RequestParam String currentPassword,
                         @RequestParam String confirmation,
                         @RequestParam(defaultValue = "false") boolean acknowledged,
                         Authentication authentication, HttpServletRequest request, HttpServletResponse response,
                         RedirectAttributes flash) {
        profiles.deleteAccount(principal.getId(), currentPassword, confirmation, acknowledged);
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        ToastFlash.add(flash, "success", "Đã xóa tài khoản", "Tài khoản đã được xóa và các phiên làm việc đã kết thúc.");
        return "redirect:/login";
    }

    /**
     * Xử lý các ngoại lệ dữ liệu không hợp lệ hoặc thiếu tham số trên trang hồ sơ cá nhân.
     *
     * @param exception Ngoại lệ xảy ra
     * @param flash Flash attribute thông báo lỗi thân thiện tiếng Việt
     * @return Chuyển hướng về trang hồ sơ cá nhân
     */
    @ExceptionHandler({IllegalArgumentException.class, org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    public String invalid(Exception exception, RedirectAttributes flash) {
        flash.addFlashAttribute("error", exception instanceof IllegalArgumentException ? exception.getMessage() : "Vui lòng nhập đầy đủ thông tin.");
        return "redirect:/profile";
    }
}
