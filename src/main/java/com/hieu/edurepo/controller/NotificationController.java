package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.NotificationPage;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/**
 * Bộ điều hướng Trung tâm thông báo người dùng (Notification Controller).
 * <p>
 * Cung cấp cả giao diện HTML và các REST API phục vụ cập nhật thời gian thực:
 * <ul>
 *   <li>Trang danh sách thông báo phân trang (/notifications).</li>
 *   <li>Trang chi tiết thông báo (/notifications/{id}).</li>
 *   <li>Đánh dấu đã đọc một thông báo hoặc tất cả thông báo.</li>
 *   <li>REST API lấy số lượng thông báo chưa đọc (/notifications/api/unread-count).</li>
 *   <li>REST API phục vụ tải thông báo bất đồng bộ (/notifications/api).</li>
 * </ul>
 * </p>
 */
@Controller
@RequestMapping("/notifications")
@PreAuthorize("isAuthenticated()")
public class NotificationController {

    private final NotificationService notifications;

    /**
     * Khởi tạo NotificationController với NotificationService.
     *
     * @param notifications Dịch vụ quản lý thông báo hệ thống
     */
    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    /**
     * Hiển thị trang danh sách thông báo cá nhân có phân trang.
     *
     * @param principal Thông tin tài khoản người dùng đăng nhập hiện tại
     * @param model Đối tượng chứa dữ liệu truyền sang giao diện
     * @param page Số trang hiển thị (mặc định: 0)
     * @param size Số lượng thông báo mỗi trang (mặc định: 20)
     * @return Tên view hiển thị danh sách thông báo (notifications/index)
     */
    @GetMapping
    public String index(@AuthenticationPrincipal CustomUserPrincipal principal, Model model,
                        @RequestParam(defaultValue = "0") int page,
                        @RequestParam(defaultValue = "20") int size) {
        model.addAttribute("notificationPage", notifications.list(principal.getId(), page, size));
        model.addAttribute("unreadCount", notifications.unreadCount(principal.getId()));
        return "notifications/index";
    }

    /**
     * Hiển thị trang chi tiết một thông báo cụ thể.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param id ID của thông báo
     * @param model Đối tượng chứa dữ liệu thông báo
     * @return Tên view chi tiết thông báo (notifications/detail)
     */
    @GetMapping("/{id}")
    public String detail(@AuthenticationPrincipal CustomUserPrincipal principal,
                         @PathVariable Long id, Model model) {
        model.addAttribute("notification", notifications.findForRecipient(principal.getId(), id));
        model.addAttribute("unreadCount", notifications.unreadCount(principal.getId()));
        return "notifications/detail";
    }

    /**
     * Đánh dấu một thông báo là đã đọc và chuyển hướng về trang chi tiết.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param id ID của thông báo
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang chi tiết thông báo
     */
    @PostMapping("/{id}/read")
    public String markRead(@AuthenticationPrincipal CustomUserPrincipal principal,
                           @PathVariable Long id, RedirectAttributes redirectAttributes) {
        notifications.markRead(principal.getId(), id);
        redirectAttributes.addFlashAttribute("success", "Đã đánh dấu thông báo là đã đọc");
        return "redirect:/notifications/" + id;
    }

    /**
     * Đánh dấu tất cả thông báo của người dùng là đã đọc.
     *
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về trang danh sách thông báo
     */
    @PostMapping("/read-all")
    public String markAllReadPage(@AuthenticationPrincipal CustomUserPrincipal principal,
                                  RedirectAttributes redirectAttributes) {
        notifications.markAllRead(principal.getId());
        redirectAttributes.addFlashAttribute("success", "Đã đánh dấu tất cả thông báo là đã đọc");
        return "redirect:/notifications";
    }

    /**
     * API REST lấy danh sách thông báo phân trang dưới định dạng JSON (dùng cho Notification Popover).
     *
     * @param principal Thông tin tài khoản người dùng
     * @param page Số trang
     * @param size Kích thước trang
     * @return Đối tượng {@link NotificationPage} chứa danh sách thông báo
     */
    @GetMapping("/api")
    @ResponseBody
    public NotificationPage list(@AuthenticationPrincipal CustomUserPrincipal principal,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return notifications.list(principal.getId(), page, size);
    }

    /**
     * API REST lấy số lượng thông báo chưa đọc để hiển thị Badge trên thanh điều hướng Header.
     *
     * @param principal Thông tin tài khoản người dùng
     * @return Bản đồ JSON chứa số lượng chưa đọc (count)
     */
    @GetMapping("/api/unread-count")
    @ResponseBody
    public Map<String, Long> unreadCount(@AuthenticationPrincipal CustomUserPrincipal principal) {
        return Map.of("count", notifications.unreadCount(principal.getId()));
    }

    /**
     * API REST đánh dấu một thông báo là đã đọc (không chuyển trang).
     *
     * @param principal Thông tin tài khoản người dùng
     * @param id ID thông báo
     * @return {@link ResponseEntity} mã 204 No Content
     */
    @PostMapping("/api/{id}/read")
    @ResponseBody
    public ResponseEntity<Void> markReadApi(@AuthenticationPrincipal CustomUserPrincipal principal,
                                            @PathVariable Long id) {
        notifications.markRead(principal.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /**
     * API REST đánh dấu tất cả thông báo là đã đọc (không chuyển trang).
     *
     * @param principal Thông tin tài khoản người dùng
     * @return {@link ResponseEntity} mã 204 No Content
     */
    @PostMapping("/api/read-all")
    @ResponseBody
    public ResponseEntity<Void> markAllReadApi(@AuthenticationPrincipal CustomUserPrincipal principal) {
        notifications.markAllRead(principal.getId());
        return ResponseEntity.noContent().build();
    }
}
