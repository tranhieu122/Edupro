package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.UserForm;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.UserService;
import com.hieu.edurepo.service.ProfileService;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Collections;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bộ điều hướng quản trị Danh sách thành viên người dùng (User Management Controller).
 * Tìm kiếm thành viên, phân bổ vai trò (Admin/Reviewer/User) và khóa/mở khóa tài khoản vi phạm.
 */
@Controller
@RequestMapping("/admin/users")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class UserManagementController {

    private final UserService userService;
    private final ProfileService profileService;
    private final RoleRepository roleRepository;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối quản trị người dùng với các dịch vụ người dùng, phân quyền và kiểm toán.
     *
     * @param userService    dịch vụ xử lý nghiệp vụ tài khoản người dùng
     * @param roleRepository kho dữ liệu vai trò phân quyền
     * @param auditLogs      dịch vụ ghi nhận nhật ký kiểm toán hệ thống
     */
    public UserManagementController(UserService userService, ProfileService profileService, RoleRepository roleRepository,
                                    com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.userService = userService;
        this.profileService = profileService;
        this.roleRepository = roleRepository;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị danh sách tất cả người dùng trong hệ thống kèm danh sách yêu cầu đặt lại mật khẩu.
     *
     * @param model đối tượng truyền dữ liệu người dùng sang giao diện
     * @return tên mẫu giao diện danh sách người dùng ("admin/users")
     */
    @GetMapping
    public String list(Model model) {
        var users = userService.findAll().stream()
                .sorted(Comparator.comparingInt(UserManagementController::highestRoleRank)
                        .thenComparing(user -> user.getFullName() == null ? "" : user.getFullName(),
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(user -> user.getEmail() == null ? "" : user.getEmail(),
                                String.CASE_INSENSITIVE_ORDER))
                .toList();
        model.addAttribute("users", users);
        model.addAttribute("resetRequests", users.stream().filter(user -> user.getPasswordResetRequestedAt() != null).toList());
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.USER_MANAGEMENT_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Quản lý người dùng",
                "Xem danh sách quản lý người dùng", com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "admin/users";
    }

    private static int highestRoleRank(User user) {
        return user.getRoles() == null ? 4 : user.getRoles().stream()
                .map(Role::getName)
                .filter(java.util.Objects::nonNull)
                .mapToInt(role -> switch (role) {
                    case ADMIN -> 0;
                    case REVIEWER -> 1;
                    case SUBMITTER -> 2;
                    case USER -> 3;
                })
                .min().orElse(4);
    }

    /**
     * Mở biểu mẫu tạo mới tài khoản người dùng.
     *
     * @param model đối tượng nạp biểu mẫu và danh sách các vai trò hệ thống
     * @return tên mẫu giao diện biểu mẫu người dùng ("admin/user-form")
     */
    @GetMapping("/new")
    public String createForm(Model model) {
        model.addAttribute("userForm", new UserForm());
        model.addAttribute("roleNames", RoleName.values());
        return "admin/user-form";
    }

    /**
     * Mở biểu mẫu chỉnh sửa thông tin tài khoản và vai trò của một người dùng.
     *
     * @param id    mã định danh người dùng cần sửa
     * @param model đối tượng nạp thông tin người dùng và danh sách vai trò
     * @return tên mẫu giao diện biểu mẫu người dùng ("admin/user-form")
     */
    @GetMapping("/{id}/edit")
    public String editForm(@PathVariable Long id, Model model) {
        User user = userService.findById(id);
        UserForm form = new UserForm();
        form.setId(user.getId());
        form.setFullName(user.getFullName());
        form.setEmail(user.getEmail());
        form.setEnabled(user.isEnabled());
        form.setRoles((user.getRoles() == null ? Collections.<Role>emptySet() : user.getRoles())
                .stream()
                .map(Role::getName)
                .collect(Collectors.toSet()));
        model.addAttribute("userForm", form);
        model.addAttribute("roleNames", RoleName.values());
        return "admin/user-form";
    }

    /**
     * Lưu thông tin người dùng mới hoặc cập nhật người dùng đã có (thay đổi họ tên, email, vai trò, mật khẩu, trạng thái).
     * <p>
     * Bảo vệ an ninh: Ngăn chặn quản trị viên tự khóa tài khoản hoặc tự tước quyền ADMIN của chính mình.
     * </p>
     *
     * @param form               dữ liệu người dùng từ biểu mẫu
     * @param bindingResult      kết quả xác thực dữ liệu
     * @param authentication     thông tin xác thực phiên đăng nhập hiện tại
     * @param model              đối tượng nạp lại dữ liệu khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về trang danh sách người dùng hoặc render lại biểu mẫu
     */
    @PostMapping("/save")
    public String save(@Valid @ModelAttribute("userForm") UserForm form, BindingResult bindingResult,
            Authentication authentication, Model model, RedirectAttributes redirectAttributes) {
        boolean creating = form.getId() == null;
        if (creating && (form.getPassword() == null || form.getPassword().isBlank())) {
            bindingResult.rejectValue("password", "required", "Mật khẩu không được để trống");
        }
        if (form.getPassword() != null && !form.getPassword().isBlank()
                && !com.hieu.edurepo.util.PasswordPolicy.isValid(form.getPassword())) {
            bindingResult.rejectValue("password", "size", com.hieu.edurepo.util.PasswordPolicy.MESSAGE);
        }
        if (bindingResult.hasErrors()) {
            return renderForm(model);
        }

        User user = creating ? new User() : userService.findById(form.getId());
        boolean previousEnabled = user.isEnabled();
        Set<RoleName> previousRoles = user.getRoles() == null ? Set.of() : user.getRoles().stream()
                .map(Role::getName).collect(Collectors.toSet());
        Set<RoleName> roleNames = resolveRoleNames(form);
        if (!creating && isCurrentUser(user, authentication)
                && (!form.isEnabled() || !roleNames.contains(RoleName.ADMIN))) {
            bindingResult.reject("self.lockout", "Bạn không thể tự khóa tài khoản hoặc tự bỏ quyền ADMIN");
            return renderForm(model);
        }

        user.setFullName(form.getFullName());
        user.setEmail(form.getEmail());
        user.setEnabled(form.isEnabled());
        Set<Role> roles = roleNames.stream()
                .map(name -> roleRepository.findByName(name)
                        .orElseThrow(() -> new IllegalStateException("Thiếu vai trò: " + name)))
                .collect(Collectors.toSet());
        user.setRoles(roles);

        boolean changePassword = form.getPassword() != null && !form.getPassword().isBlank();
        if (changePassword) {
            user.setPassword(form.getPassword());
        }
        try {
            user = userService.save(user, changePassword);
        } catch (IllegalStateException exception) {
            if ("EMAIL_EXISTS".equals(exception.getMessage())) {
                bindingResult.rejectValue("email", "email.exists", "Email này đã được sử dụng");
                return renderForm(model);
            }
            throw exception;
        }
        audit(creating ? com.hieu.edurepo.enums.AuditAction.USER_CREATED
                        : com.hieu.edurepo.enums.AuditAction.USER_UPDATED,
                user.getId(), (creating ? "Tạo người dùng: " : "Cập nhật người dùng: ") + user.getEmail(),
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
        if (!creating && !previousRoles.equals(roleNames)) {
            audit(com.hieu.edurepo.enums.AuditAction.USER_ROLE_CHANGED, user.getId(),
                    "Thay đổi vai trò tài khoản " + user.getEmail() + " từ " + previousRoles + " thành " + roleNames,
                    com.hieu.edurepo.enums.AuditResult.SUCCESS);
        }
        if (!creating && previousEnabled != user.isEnabled()) {
            audit(user.isEnabled() ? com.hieu.edurepo.enums.AuditAction.USER_UNLOCKED
                            : com.hieu.edurepo.enums.AuditAction.USER_LOCKED, user.getId(),
                    "Thay đổi trạng thái tài khoản " + user.getEmail() + " thành "
                            + (user.isEnabled() ? "đang hoạt động" : "đã khóa"),
                    com.hieu.edurepo.enums.AuditResult.SUCCESS);
        }
        redirectAttributes.addFlashAttribute("success", "Đã lưu người dùng");
        return "redirect:/admin/users";
    }

    /**
     * Ẩn danh và vô hiệu hóa tài khoản người dùng khỏi hệ thống.
     * <p>
     * Ràng buộc an toàn: Không cho phép tự xóa tài khoản đang đăng nhập; giữ nguyên
     * liên kết tài liệu và lịch sử kiểm duyệt trong hệ thống.
     * </p>
     *
     * @param id                 mã định danh người dùng cần xóa
     * @param authentication     thông tin phiên đăng nhập
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách người dùng
     */
    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id, Authentication authentication,
            RedirectAttributes redirectAttributes) {
        User user = userService.findById(id);
        if (isCurrentUser(user, authentication)) {
            audit(com.hieu.edurepo.enums.AuditAction.USER_DELETED, id,
                    "Từ chối tự xóa tài khoản đang đăng nhập", com.hieu.edurepo.enums.AuditResult.FAILURE);
            redirectAttributes.addFlashAttribute("error", "Bạn không thể tự xóa tài khoản đang đăng nhập");
            return "redirect:/admin/users";
        }
        try {
            profileService.deleteAccountAsAdmin(id);
            audit(com.hieu.edurepo.enums.AuditAction.USER_DELETED, id,
                    "Xóa người dùng ID " + id, com.hieu.edurepo.enums.AuditResult.SUCCESS);
            redirectAttributes.addFlashAttribute("success", "Đã xóa người dùng");
        } catch (IllegalArgumentException | DataIntegrityViolationException exception) {
            redirectAttributes.addFlashAttribute("error",
                    exception instanceof IllegalArgumentException ? exception.getMessage() : "Không thể xóa người dùng lúc này");
            audit(com.hieu.edurepo.enums.AuditAction.USER_DELETED, id,
                    "Không thể xóa người dùng ID " + id,
                    com.hieu.edurepo.enums.AuditResult.FAILURE);
        }
        return "redirect:/admin/users";
    }

    /**
     * Trích xuất tập hợp tên vai trò từ biểu mẫu người dùng.
     *
     * @param form biểu mẫu người dùng
     * @return tập hợp các RoleName
     */
    private Set<RoleName> resolveRoleNames(UserForm form) {
        return form.getRoles() == null ? Collections.emptySet() : form.getRoles();
    }

    /**
     * Kiểm tra xem người dùng được chỉ định có trùng với tài khoản hiện đang đăng nhập hay không.
     *
     * @param user           thực thể người dùng kiểm tra
     * @param authentication thông tin xác thực phiên hiện tại
     * @return true nếu cùng là một người dùng, ngược lại false
     */
    private boolean isCurrentUser(User user, Authentication authentication) {
        if (authentication == null) {
            return false;
        }
        if (authentication.getPrincipal() instanceof CustomUserPrincipal principal) {
            return user.getId() != null && user.getId().equals(principal.getId());
        }
        return user.getEmail() != null && user.getEmail().equalsIgnoreCase(authentication.getName());
    }

    /**
     * Nạp lại danh mục vai trò vào Model khi biểu mẫu có lỗi nhập liệu.
     *
     * @param model đối tượng nạp thuộc tính
     * @return tên mẫu giao diện "admin/user-form"
     */
    private String renderForm(Model model) {
        model.addAttribute("roleNames", RoleName.values());
        return "admin/user-form";
    }

    /**
     * Ghi nhận sự kiện quản trị tài khoản người dùng vào nhật ký kiểm toán an ninh.
     *
     * @param action      hành động kiểm toán
     * @param targetId    mã người dùng bị tác động
     * @param description mô tả hành động
     * @param result      kết quả hành động (thành công hoặc thất bại)
     */
    private void audit(com.hieu.edurepo.enums.AuditAction action, Long targetId, String description,
                       com.hieu.edurepo.enums.AuditResult result) {
        String targetName = description == null || !description.contains(": ")
                ? null : description.substring(description.indexOf(": ") + 2);
        auditLogs.record(action, com.hieu.edurepo.enums.AuditTargetType.USER, targetId, targetName, description, result);
    }
}
