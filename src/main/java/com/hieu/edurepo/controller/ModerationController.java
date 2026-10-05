package com.hieu.edurepo.controller;

import com.hieu.edurepo.enums.DocumentReportStatus;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DocumentReportService;
import com.hieu.edurepo.service.DocumentReviewService;
import com.hieu.edurepo.service.UserService;
import org.springframework.security.access.prepost.PreAuthorize;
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
 * Bộ điều hướng kiểm duyệt báo cáo vi phạm nội dung học liệu (Moderation Controller).
 * <p>
 * Dành riêng cho Quản trị viên (ADMIN) và Ban kiểm duyệt (REVIEWER):
 * <ul>
 *   <li>Xem danh sách các báo cáo vi phạm tài liệu và danh sách nhận xét bị người dùng phản ánh.</li>
 *   <li>Cập nhật trạng thái xử lý báo cáo (Đang xem xét, Đã xử lý, Bỏ qua).</li>
 *   <li>Ẩn hoặc hiển thị lại các nhận xét vi phạm chuẩn mực cộng đồng.</li>
 * </ul>
 * </p>
 */
@Controller
@RequestMapping("/moderation")
@PreAuthorize("hasAnyRole('ADMIN','REVIEWER')")
public class ModerationController {
    private final DocumentReportService reportService;
    private final DocumentReviewService reviewService;
    private final UserService userService;

    /**
     * Khởi tạo ModerationController với các dịch vụ báo cáo, đánh giá và người dùng.
     *
     * @param reportService Dịch vụ quản lý các báo cáo vi phạm học liệu
     * @param reviewService Dịch vụ kiểm duyệt nhận xét đánh giá
     * @param userService Dịch vụ người dùng
     */
    public ModerationController(DocumentReportService reportService, DocumentReviewService reviewService,
                                UserService userService) {
        this.reportService = reportService;
        this.reviewService = reviewService;
        this.userService = userService;
    }

    /**
     * Hiển thị bảng điều khiển kiểm duyệt học liệu và nhận xét.
     *
     * @param model Đối tượng chứa danh sách báo cáo và nhận xét chờ duyệt
     * @return Tên view kiểm duyệt (moderation/reports)
     */
    @GetMapping("/reports")
    public String reports(Model model) {
        model.addAttribute("reports", reportService.findAllForModeration());
        model.addAttribute("reviews", reviewService.findAllForModeration());
        model.addAttribute("reportStatuses", DocumentReportStatus.values());
        model.addAttribute("seriousDocumentIds", reportService.seriouslyReportedDocumentIds());
        return "moderation/reports";
    }

    /**
     * Cập nhật trạng thái giải quyết của một báo cáo vi phạm.
     *
     * @param reportId ID bản ghi báo cáo
     * @param status Trạng thái xử lý mới (RESOLVED, DISMISSED, INVESTIGATING)
     * @param principal Thông tin kiểm duyệt viên thực hiện
     * @param redirectAttributes Flash attribute thông báo
     * @return Đường dẫn chuyển hướng về trang danh sách báo cáo
     */
    @PostMapping("/reports/{reportId}/status")
    public String updateReport(@PathVariable Long reportId, @RequestParam DocumentReportStatus status,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               RedirectAttributes redirectAttributes) {
        reportService.updateStatus(reportId, status,
                userService.findById(Objects.requireNonNull(principal, "Bạn cần đăng nhập").getId()));
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật trạng thái báo cáo.");
        return "redirect:/moderation/reports";
    }

    /**
     * Thiết lập ẩn hoặc hiện một nhận xét của tài liệu do vi phạm quy chuẩn.
     *
     * @param reviewId ID của nhận xét
     * @param hidden Cờ ẩn (true: ẩn, false: hiện lại)
     * @param redirectAttributes Flash attribute thông báo
     * @return Chuyển hướng về tab kiểm duyệt nhận xét
     */
    @PostMapping("/reviews/{reviewId}/visibility")
    public String reviewVisibility(@PathVariable Long reviewId, @RequestParam boolean hidden,
                                   RedirectAttributes redirectAttributes) {
        reviewService.setHidden(reviewId, hidden);
        redirectAttributes.addFlashAttribute("success", hidden
                ? "Đã ẩn nhận xét khỏi trang tài liệu." : "Đã hiển thị lại nhận xét.");
        return "redirect:/moderation/reports#review-moderation";
    }
}
