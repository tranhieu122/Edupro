package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.SubmitterRequestForm;
import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.SubmitterRequestService;
import jakarta.validation.Valid;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Objects;

/**
 * Bộ điều hướng đăng ký quyền tác giả nộp bài (Submitter Request Controller).
 * Cho phép người học gửi đơn xin cấp quyền tải tài liệu kèm minh chứng.
 */
@Controller
public class SubmitterRequestController {
    private final SubmitterRequestService service;
    private final UserRepository users;

    /**
     * Khởi tạo controller với dịch vụ xử lý yêu cầu quyền nộp bài và kho người dùng.
     *
     * @param service Dịch vụ quản lý yêu cầu cấp quyền Submitter
     * @param users   Kho lưu trữ thông tin người dùng
     */
    public SubmitterRequestController(SubmitterRequestService service, UserRepository users) {
        this.service = service;
        this.users = users;
    }

    /**
     * Hiển thị trang đăng ký quyền nộp tài liệu (Submitter Request).
     *
     * @param principal Thông tin tài khoản người dùng hiện tại từ Spring Security
     * @param model Đối tượng chứa dữ liệu truyền sang giao diện
     * @return Tên view hiển thị trang gửi yêu cầu (submitter-request/index)
     */
    @GetMapping("/submitter-request")
    public String page(@AuthenticationPrincipal CustomUserPrincipal principal, Model model) {
        Long userId = requirePrincipal(principal).getId();
        if (!model.containsAttribute("submitterRequestForm")) {
            model.addAttribute("submitterRequestForm", new SubmitterRequestForm());
        }
        model.addAttribute("requests", service.findForUser(userId));
        model.addAttribute("hasPendingRequest", service.hasPending(userId));

        boolean alreadySubmitter = principal.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_SUBMITTER"));
        if (!alreadySubmitter && users != null) {
            var freshUser = users.findById(userId).orElse(null);
            alreadySubmitter = freshUser != null && freshUser.getRoles().stream()
                    .anyMatch(role -> role.getName() == RoleName.SUBMITTER);
            if (alreadySubmitter) {
                CustomUserPrincipal updated = CustomUserPrincipal.from(freshUser);
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null) {
                    Authentication newAuth = new UsernamePasswordAuthenticationToken(
                            updated, auth.getCredentials(), updated.getAuthorities());
                    SecurityContextHolder.getContext().setAuthentication(newAuth);
                }
            }
        }
        model.addAttribute("alreadySubmitter", alreadySubmitter);
        return "submitter-request/index";
    }

    /**
     * Tiếp nhận và xử lý biểu mẫu đăng ký quyền nộp bài của người dùng.
     *
     * @param submitterRequestForm Biểu mẫu chứa lý do xin cấp quyền nộp tài liệu
     * @param result Kết quả kiểm tra tính hợp lệ của dữ liệu đầu vào
     * @param principal Thông tin tài khoản người dùng hiện tại
     * @param model Đối tượng truyền dữ liệu sang view nếu có lỗi
     * @param redirectAttributes Chứa thông báo flash sau khi chuyển trang
     * @return Đường dẫn chuyển hướng hoặc tên view nạp lại khi có lỗi
     */
    @PostMapping("/submitter-request")
    public String create(@Valid @ModelAttribute SubmitterRequestForm submitterRequestForm,
                         BindingResult result,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         Model model, RedirectAttributes redirectAttributes) {
        if (result.hasErrors()) return page(principal, model);
        try {
            service.create(requirePrincipal(principal).getId(), submitterRequestForm.getReason());
            redirectAttributes.addFlashAttribute("success", "Yêu cầu quyền nộp tài liệu đã được gửi.");
        } catch (InvalidStatusException | IllegalArgumentException exception) {
            result.reject("submitter.request", exception.getMessage());
            return page(principal, model);
        }
        return "redirect:/submitter-request";
    }

    private CustomUserPrincipal requirePrincipal(CustomUserPrincipal principal) {
        return Objects.requireNonNull(principal, "Bạn cần đăng nhập");
    }
}
