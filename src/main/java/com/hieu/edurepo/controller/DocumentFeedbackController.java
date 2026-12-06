package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.DocumentReportForm;
import com.hieu.edurepo.dto.DocumentReviewForm;
import com.hieu.edurepo.exception.InvalidStatusException;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DocumentReportService;
import com.hieu.edurepo.service.DocumentReviewService;
import com.hieu.edurepo.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Objects;

/**
 * Bộ điều hướng xử lý phản hồi và đánh giá tài liệu học liệu (Document Feedback Controller).
 * <p>
 * Tiếp nhận các tương tác của cộng đồng người dùng đối với học liệu trong kho:
 * <ul>
 *   <li>Đánh giá chất lượng tài liệu (số sao từ 1-5 sao và nhận xét chi tiết).</li>
 *   <li>Chỉnh sửa và xóa đánh giá tài liệu cá nhân của người học.</li>
 *   <li>Báo cáo vi phạm học liệu (nội dung sai lệch, vi phạm bản quyền, spam) để đội ngũ kiểm duyệt xem xét.</li>
 * </ul>
 * </p>
 */
@Controller
public class DocumentFeedbackController {
    private final DocumentReviewService reviewService;
    private final DocumentReportService reportService;
    private final UserService userService;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo DocumentFeedbackController với các dịch vụ đánh giá, báo cáo, người dùng và kiểm toán.
     *
     * @param reviewService Dịch vụ đánh giá nhận xét tài liệu
     * @param reportService Dịch vụ báo cáo vi phạm tài liệu
     * @param userService Dịch vụ truy vấn thông tin người dùng
     * @param auditLogs Dịch vụ ghi nhận lịch sử kiểm toán
     */
    public DocumentFeedbackController(DocumentReviewService reviewService, DocumentReportService reportService,
                                      UserService userService, com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.reviewService = reviewService;
        this.reportService = reportService;
        this.userService = userService;
        this.auditLogs = auditLogs;
    }

    /**
     * Tiếp nhận và lưu trữ đánh giá nhận xét mới cho tài liệu từ người dùng.
     *
     * @param documentId ID của tài liệu được đánh giá
     * @param documentReviewForm Biểu mẫu đánh giá gồm số sao và bình luận
     * @param bindingResult Kết quả kiểm tra tính hợp lệ dữ liệu
     * @param principal Thông tin tài khoản người dùng đăng nhập hiện tại
     * @param redirectAttributes Chuyển hướng kèm flash attribute thông báo
     * @return Đường dẫn chuyển hướng về mục đánh giá trên trang chi tiết tài liệu
     */
    @PostMapping("/document-reviews/{documentId}")
    public String createReview(@PathVariable Long documentId,
                               @Valid @ModelAttribute DocumentReviewForm documentReviewForm,
                               BindingResult bindingResult,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) return validationError(documentId, bindingResult, redirectAttributes);
        try {
            var created = reviewService.create(documentId, currentUser(principal), documentReviewForm);
            if ("PENDING_REVIEW".equals(created.getModerationStatus())) {
                redirectAttributes.addFlashAttribute("warning", "Bình luận của bạn đang được kiểm duyệt.");
                addToast(redirectAttributes, "warning", "Đang kiểm duyệt",
                        "Bình luận của bạn đang được kiểm duyệt trước khi hiển thị công khai.", "info");
            } else {
                redirectAttributes.addFlashAttribute("success", "Cảm ơn bạn đã đánh giá chất lượng tài liệu.");
                boolean hasComment = documentReviewForm.getComment() != null && !documentReviewForm.getComment().isBlank();
                boolean hasRating = documentReviewForm.getRating() != null;
                if (hasRating) {
                    addToast(redirectAttributes, "success", "Đánh giá thành công!",
                            "Cảm ơn bạn đã đánh giá tài liệu. Đóng góp của bạn giúp kho học liệu ngày càng chất lượng hơn.",
                            "check");
                } else if (hasComment) {
                    addToast(redirectAttributes, "success", "Gửi nhận xét thành công!",
                            "Cảm ơn bạn đã chia sẻ nhận xét về tài liệu.", "check");
                }
            }
        } catch (com.hieu.edurepo.moderation.ModerationRejectedException modEx) {
            redirectAttributes.addFlashAttribute("error", modEx.getMessage());
            addToast(redirectAttributes, "error", "Nội dung chưa phù hợp", modEx.getMessage(), "error");
        } catch (InvalidStatusException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            addToast(redirectAttributes, "error", "Không thể gửi đánh giá", exception.getMessage(), "error");
        }
        return detail(documentId);
    }

    /**
     * Cập nhật nội dung đánh giá nhận xét đã gửi trước đó cho tài liệu.
     *
     * @param documentId ID tài liệu
     * @param reviewId ID bản ghi đánh giá cần chỉnh sửa
     * @param documentReviewForm Biểu mẫu đánh giá với nội dung cập nhật
     * @param bindingResult Kết quả kiểm tra tính hợp lệ
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo cập nhật
     * @return Chuyển hướng về trang chi tiết tài liệu
     */
    @PostMapping("/document-reviews/{documentId}/{reviewId}")
    public String updateReview(@PathVariable Long documentId, @PathVariable Long reviewId,
                               @Valid @ModelAttribute DocumentReviewForm documentReviewForm,
                               BindingResult bindingResult,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) return validationError(documentId, bindingResult, redirectAttributes);
        try {
            var updated = reviewService.update(documentId, reviewId, currentUser(principal), documentReviewForm);
            if ("PENDING_REVIEW".equals(updated.getModerationStatus())) {
                redirectAttributes.addFlashAttribute("warning", "Bình luận của bạn đang được kiểm duyệt.");
                addToast(redirectAttributes, "warning", "Đang kiểm duyệt",
                        "Bình luận của bạn đang được kiểm duyệt trước khi hiển thị công khai.", "info");
            } else {
                redirectAttributes.addFlashAttribute("success", "Đánh giá tài liệu của bạn đã được cập nhật.");
                addToast(redirectAttributes, "success", "Đánh giá thành công!",
                        "Đánh giá của bạn đã được cập nhật thành công.", "check");
            }
        } catch (com.hieu.edurepo.moderation.ModerationRejectedException modEx) {
            redirectAttributes.addFlashAttribute("error", modEx.getMessage());
            addToast(redirectAttributes, "error", "Nội dung chưa phù hợp", modEx.getMessage(), "error");
        }
        return detail(documentId);
    }

    /**
     * Xóa đánh giá nhận xét của người dùng đối với tài liệu.
     *
     * @param documentId ID tài liệu
     * @param reviewId ID đánh giá cần xóa
     * @param principal Thông tin tài khoản người dùng
     * @param redirectAttributes Flash attribute thông báo xóa thành công
     * @return Chuyển hướng về trang chi tiết tài liệu
     */
    @PostMapping("/document-reviews/{documentId}/{reviewId}/delete")
    public String deleteReview(@PathVariable Long documentId, @PathVariable Long reviewId,
                               @AuthenticationPrincipal CustomUserPrincipal principal,
                               RedirectAttributes redirectAttributes) {
        reviewService.delete(documentId, reviewId, currentUser(principal));
        redirectAttributes.addFlashAttribute("success", "Đã xóa đánh giá tài liệu của bạn.");
        addToast(redirectAttributes, "info", "Đã xóa đánh giá",
                "Đánh giá tài liệu của bạn đã được gỡ bỏ.", "info");
        return detail(documentId);
    }

    /**
     * Tiếp nhận báo cáo vi phạm nội dung tài liệu từ người dùng gửi tới ban kiểm duyệt.
     *
     * @param documentId ID của tài liệu bị báo cáo
     * @param documentReportForm Biểu mẫu báo cáo chứa lý do và mô tả vi phạm
     * @param bindingResult Kết quả kiểm tra dữ liệu
     * @param principal Thông tin tài khoản người dùng báo cáo
     * @param redirectAttributes Flash attribute thông báo kết quả gửi báo cáo
     * @return Chuyển hướng về trang chi tiết tài liệu
     */
    @PostMapping("/document-reports/{documentId}")
    public String report(@PathVariable Long documentId,
                         @Valid @ModelAttribute DocumentReportForm documentReportForm,
                         BindingResult bindingResult,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         RedirectAttributes redirectAttributes) {
        if (bindingResult.hasErrors()) return validationError(documentId, bindingResult, redirectAttributes);
        try {
            var report = reportService.create(documentId, currentUser(principal), documentReportForm);
            auditLogs.record(com.hieu.edurepo.enums.AuditAction.DOCUMENT_REPORTED,
                    com.hieu.edurepo.enums.AuditTargetType.DOCUMENT, documentId,
                    "Báo cáo tài liệu với lý do: " + report.getReason().getLabel(),
                    com.hieu.edurepo.enums.AuditResult.SUCCESS);
            redirectAttributes.addFlashAttribute("success",
                    "Đã gửi báo cáo để đội ngũ kiểm duyệt xem xét. Tài liệu chưa bị xóa.");
            addToast(redirectAttributes, "success", "Đã gửi báo cáo",
                    "Báo cáo của bạn đã được chuyển tới đội ngũ kiểm duyệt xem xét.", "check");
        } catch (InvalidStatusException exception) {
            redirectAttributes.addFlashAttribute("error", exception.getMessage());
            addToast(redirectAttributes, "error", "Không thể gửi báo cáo", exception.getMessage(), "error");
        }
        return detail(documentId);
    }

    private String validationError(Long documentId, BindingResult result, RedirectAttributes attributes) {
        var fieldError = result.getFieldError();
        String message = fieldError == null || fieldError.getDefaultMessage() == null
                ? "Dữ liệu chưa hợp lệ"
                : fieldError.getDefaultMessage();
        attributes.addFlashAttribute("error", message);
        addToast(attributes, "error", "Thông tin chưa hợp lệ", message, "error");
        return detail(documentId);
    }

    private void addToast(RedirectAttributes attributes, String type, String title, String message, String icon) {
        attributes.addFlashAttribute("toastType", type);
        attributes.addFlashAttribute("toastTitle", title);
        attributes.addFlashAttribute("toastMessage", message);
        if (icon != null && !icon.isBlank()) {
            attributes.addFlashAttribute("toastIcon", icon);
        }
    }

    private com.hieu.edurepo.entity.User currentUser(CustomUserPrincipal principal) {
        return userService.findById(Objects.requireNonNull(principal, "Bạn cần đăng nhập").getId());
    }

    private String detail(Long documentId) { return "redirect:/repository/" + documentId + "#document-reviews"; }
}
