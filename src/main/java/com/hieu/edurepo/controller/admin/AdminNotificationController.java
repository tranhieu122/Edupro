package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.AdminNotificationForm;
import com.hieu.edurepo.enums.NotificationLevel;
import com.hieu.edurepo.enums.NotificationTargetType;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.NotificationService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bộ điều hướng phát hành thông báo hệ thống của Quản trị viên (Admin Notification Controller).
 * <p>
 * Cung cấp chức năng gửi thông báo toàn hệ thống (Broadcast), gửi theo nhóm vai trò
 * (ROLE_USER, ROLE_SUBMITTER, ROLE_REVIEWER) hoặc gửi đích danh cho một tài khoản cụ thể.
 * Hỗ trợ các mức độ thông báo khác nhau (INFO, WARNING, URGENT) và ghi nhật ký an ninh.
 * </p>
 */
@Controller
@RequestMapping("/admin/notifications")
@PreAuthorize("hasRole('ADMIN')")
public class AdminNotificationController {
    private final NotificationService notifications;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối gửi thông báo quản trị với các dịch vụ thông báo và kiểm toán.
     *
     * @param notifications dịch vụ xử lý nghiệp vụ tạo và phân phối thông báo
     * @param auditLogs     dịch vụ ghi nhận nhật ký kiểm toán hệ thống
     */
    public AdminNotificationController(NotificationService notifications,
                                       com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.notifications = notifications;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị giao diện soạn thảo thông báo hệ thống mới.
     *
     * @param model đối tượng truyền tải biểu mẫu và dữ liệu tham chiếu
     * @return tên mẫu giao diện soạn thông báo ("admin/notifications")
     */
    @GetMapping
    public String createForm(Model model) {
        if (!model.containsAttribute("notificationForm")) {
            model.addAttribute("notificationForm", new AdminNotificationForm());
        }
        return render(model);
    }

    /**
     * Tiếp nhận và xử lý yêu cầu phát hành thông báo hệ thống từ Quản trị viên.
     * <p>
     * Thực hiện kiểm tra tính hợp lệ của đối tượng nhận (User/Role), gửi thông báo qua NotificationService,
     * đồng thời ghi nhận hành vi vào nhật ký kiểm toán hệ thống.
     * </p>
     *
     * @param principal          thông tin phiên người dùng quản trị hiện tại
     * @param form               dữ liệu thông báo từ biểu mẫu (tiêu đề, nội dung, mức độ, đối tượng)
     * @param bindingResult      kết quả kiểm tra hợp lệ dữ liệu biểu mẫu
     * @param model              đối tượng truyền tải dữ liệu khi có lỗi biểu mẫu
     * @param redirectAttributes truyền thông báo thành công sang trang chuyển hướng
     * @return đường dẫn chuyển hướng sau khi gửi hoặc render lại biểu mẫu nếu có lỗi
     */
    @PostMapping
    public String send(@AuthenticationPrincipal CustomUserPrincipal principal,
                       @Valid @ModelAttribute("notificationForm") AdminNotificationForm form,
                       BindingResult bindingResult,
                       Model model,
                       RedirectAttributes redirectAttributes) {
        validateTarget(form, bindingResult);
        if (bindingResult.hasErrors()) {
            return render(model);
        }

        try {
            int sent = notifications.sendFromAdmin(principal.getId(), form);
            auditLogs.record(com.hieu.edurepo.enums.AuditAction.SYSTEM_NOTIFICATION_SENT,
                    com.hieu.edurepo.enums.AuditTargetType.NOTIFICATION, null,
                    form.getTitle().trim(),
                    "Gửi thông báo hệ thống ‘" + form.getTitle().trim() + "’ tới " + sent + " người nhận",
                    com.hieu.edurepo.enums.AuditResult.SUCCESS);
            redirectAttributes.addFlashAttribute("success",
                    sent == 0 ? "Không có người dùng phù hợp để nhận thông báo" : "Gửi thông báo thành công");
            return "redirect:/admin/notifications";
        } catch (IllegalArgumentException exception) {
            auditLogs.record(com.hieu.edurepo.enums.AuditAction.SYSTEM_NOTIFICATION_SENT,
                    com.hieu.edurepo.enums.AuditTargetType.NOTIFICATION, null,
                    "Không thể gửi thông báo hệ thống vì chưa có người nhận phù hợp",
                    com.hieu.edurepo.enums.AuditResult.FAILURE);
            bindingResult.rejectValue("targetType", "receiver.required", "Vui lòng chọn đối tượng nhận");
            return render(model);
        }
    }

    /**
     * Kiểm tra tính toàn vẹn của mục tiêu nhận thông báo theo loại đích đến.
     *
     * @param form          biểu mẫu thông báo cần kiểm tra
     * @param bindingResult đối tượng lưu trữ thông báo lỗi ràng buộc
     */
    private void validateTarget(AdminNotificationForm form, BindingResult bindingResult) {
        if (form.getTargetType() == null) {
            return;
        }
        if (form.getTargetType() == NotificationTargetType.ROLE && form.getRole() == null) {
            bindingResult.rejectValue("role", "role.required", "Vui lòng chọn vai trò nhận thông báo");
        }
        if (form.getTargetType() == NotificationTargetType.USER && form.getReceiverId() == null) {
            bindingResult.rejectValue("receiverId", "receiver.required", "Vui lòng chọn người dùng nhận thông báo");
        }
    }

    /**
     * Nạp các danh mục tham chiếu cần thiết cho giao diện thông báo (đối tượng, cấp độ, vai trò, danh sách người dùng).
     *
     * @param model đối tượng truyền tải thuộc tính sang giao diện
     * @return tên mẫu giao diện "admin/notifications"
     */
    private String render(Model model) {
        model.addAttribute("targetTypes", NotificationTargetType.values());
        model.addAttribute("notificationLevels", NotificationLevel.values());
        model.addAttribute("roleNames", RoleName.values());
        model.addAttribute("users", notifications.activeUsers());
        return "admin/notifications";
    }
}
