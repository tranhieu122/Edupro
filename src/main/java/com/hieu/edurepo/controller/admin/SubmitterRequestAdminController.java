package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.SubmitterRequestService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Objects;

/**
 * Bộ điều hướng xét duyệt đơn xin quyền tác giả của Quản trị viên (Submitter Request Admin Controller).
 * Phê duyệt cấp quyền ROLE_SUBMITTER hoặc từ chối đơn kèm lý do giải thích cho sinh viên.
 */
@Controller
@RequestMapping("/admin/submitter-requests")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class SubmitterRequestAdminController {
    private final SubmitterRequestService service;

    /**
     * Khởi tạo bộ điều phối xét duyệt đơn cấp quyền đăng tài liệu.
     *
     * @param service dịch vụ nghiệp vụ xử lý yêu cầu xin quyền Submitter
     */
    public SubmitterRequestAdminController(SubmitterRequestService service) {
        this.service = service;
    }

    /**
     * Hiển thị danh sách tất cả các đơn xin cấp quyền Submitter từ học viên/giảng viên.
     *
     * @param model đối tượng truyền danh sách yêu cầu sang giao diện
     * @return tên mẫu giao diện danh sách đơn ("admin/submitter-requests")
     */
    @GetMapping
    public String list(Model model) {
        model.addAttribute("requests", service.findAll());
        return "admin/submitter-requests";
    }

    /**
     * Phê duyệt đơn xin cấp quyền: gán vai trò ROLE_SUBMITTER cho người dùng yêu cầu.
     *
     * @param id         mã định danh đơn yêu cầu
     * @param principal  thông tin quản trị viên thực hiện phê duyệt
     * @param attributes truyền thông báo kết quả chuyển hướng
     * @return chuyển hướng về trang danh sách đơn yêu cầu
     */
    @PostMapping("/{id}/approve")
    public String approve(@PathVariable Long id,
                          @AuthenticationPrincipal CustomUserPrincipal principal,
                          RedirectAttributes attributes) {
        try {
            service.approve(id, requirePrincipal(principal).getId());
            attributes.addFlashAttribute("success", "Đã cấp quyền SUBMITTER cho người dùng.");
        } catch (InvalidStatusException exception) {
            attributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/admin/submitter-requests";
    }

    /**
     * Từ chối đơn xin cấp quyền và lưu trữ lý do từ chối gửi tới người yêu cầu.
     *
     * @param id              mã định danh đơn yêu cầu
     * @param rejectionReason lý do từ chối đơn
     * @param principal       thông tin quản trị viên thực hiện
     * @param attributes      truyền thông báo kết quả chuyển hướng
     * @return chuyển hướng về trang danh sách đơn yêu cầu
     */
    @PostMapping("/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam String rejectionReason,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         RedirectAttributes attributes) {
        try {
            service.reject(id, requirePrincipal(principal).getId(), rejectionReason);
            attributes.addFlashAttribute("success", "Đã từ chối yêu cầu và lưu lý do.");
        } catch (InvalidStatusException | IllegalArgumentException exception) {
            attributes.addFlashAttribute("error", exception.getMessage());
        }
        return "redirect:/admin/submitter-requests";
    }

    /**
     * Kiểm tra và đảm bảo người dùng đã xác thực thông tin tài khoản hợp lệ.
     *
     * @param principal thông tin tài khoản phiên đăng nhập
     * @return CustomUserPrincipal hợp lệ
     * @throws NullPointerException nếu chưa đăng nhập
     */
    private CustomUserPrincipal requirePrincipal(CustomUserPrincipal principal) {
        return Objects.requireNonNull(principal, "Bạn cần đăng nhập");
    }
}
