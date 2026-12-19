package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.ReviewForm;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.ReviewService;
import com.hieu.edurepo.service.UserService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Bộ điều hướng quy trình Thẩm định học liệu của Giảng viên (Review Controller).
 * Cung cấp giao diện chấm điểm Rubric, yêu cầu chỉnh sửa và phê duyệt xuất bản tài liệu.
 */
@Controller
@RequestMapping("/reviews")
public class ReviewController {

    private static final Set<DocumentStatus> QUEUE_STATUSES = EnumSet.of(
            DocumentStatus.SUBMITTED,
            DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW,
            DocumentStatus.APPROVED);

    private final DocumentService documentService;
    private final ReviewService reviewService;
    private final UserService userService;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo ReviewController với các dịch vụ tài liệu, kiểm duyệt, tài khoản và kiểm toán.
     *
     * @param documentService Dịch vụ quản lý tài liệu
     * @param reviewService Dịch vụ quy trình thẩm định học liệu
     * @param userService Dịch vụ người dùng
     * @param auditLogs Dịch vụ ghi nhận lịch sử kiểm toán
     */
    public ReviewController(DocumentService documentService, ReviewService reviewService,
                            UserService userService, com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.documentService = documentService;
        this.reviewService = reviewService;
        this.userService = userService;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị hàng đợi thẩm định tài liệu dành cho Giảng viên / Ban biên tập.
     *
     * @param keyword Từ khóa tìm kiếm tài liệu cần duyệt
     * @param status Trạng thái lọc (SUBMITTED, RESUBMITTED, UNDER_REVIEW, APPROVED)
     * @param page Số trang hiển thị
     * @param model Đối tượng chứa dữ liệu truyền sang giao diện
     * @return Tên view hiển thị hàng chờ duyệt (reviews/pending)
     */
    @GetMapping("/pending")
    public String pending(@RequestParam(defaultValue = "") String keyword,
                          @RequestParam(defaultValue = "") String status,
                          @RequestParam(defaultValue = "0") int page,
                          Model model) {
        String trimmedStatus = status == null ? "" : status.trim();
        boolean waitingGroupSelected = "WAITING".equalsIgnoreCase(trimmedStatus);
        DocumentStatus selectedStatus = null;
        if (!waitingGroupSelected && !trimmedStatus.isEmpty()) {
            try {
                DocumentStatus parsed = DocumentStatus.valueOf(trimmedStatus.toUpperCase(java.util.Locale.ROOT));
                if (QUEUE_STATUSES.contains(parsed)) {
                    selectedStatus = parsed;
                }
            } catch (IllegalArgumentException ignored) {
                selectedStatus = null;
            }
        }
        String selectedStatusParam = waitingGroupSelected ? "WAITING" : (selectedStatus != null ? selectedStatus.name() : "");
        PageRequest pageRequest = PageRequest.of(Math.max(0, page), 10);
        var documentPage = waitingGroupSelected
                ? documentService.searchPendingReview(keyword,
                        java.util.List.of(DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED), pageRequest)
                : documentService.searchPendingReview(keyword, selectedStatus, pageRequest);
        int lastPage = Math.max(0, documentPage.getTotalPages() - 1);
        if (pageRequest.getPageNumber() > lastPage) {
            PageRequest clamped = pageRequest.withPage(lastPage);
            documentPage = waitingGroupSelected
                    ? documentService.searchPendingReview(keyword,
                            java.util.List.of(DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED), clamped)
                    : documentService.searchPendingReview(keyword, selectedStatus, clamped);
        }
        long submittedOnlyCount = documentService.countPendingReview(DocumentStatus.SUBMITTED);
        long resubmittedCount = documentService.countPendingReview(DocumentStatus.RESUBMITTED);
        long submittedCount = submittedOnlyCount + resubmittedCount;
        long underReviewCount = documentService.countPendingReview(DocumentStatus.UNDER_REVIEW);
        long approvedCount = documentService.countPendingReview(DocumentStatus.APPROVED);
        model.addAttribute("documents", documentPage.getContent());
        model.addAttribute("documentPage", documentPage);
        model.addAttribute("queueTotal", submittedCount + underReviewCount + approvedCount);
        model.addAttribute("submittedOnlyCount", submittedOnlyCount);
        model.addAttribute("resubmittedCount", resubmittedCount);
        model.addAttribute("submittedCount", submittedCount);
        model.addAttribute("underReviewCount", underReviewCount);
        model.addAttribute("approvedCount", approvedCount);
        model.addAttribute("keyword", keyword == null ? "" : keyword.trim());
        model.addAttribute("selectedStatus", selectedStatus);
        model.addAttribute("selectedStatusParam", selectedStatusParam);
        model.addAttribute("waitingGroupSelected", waitingGroupSelected);
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.REVIEW_QUEUE_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Hàng chờ duyệt",
                "Xem hàng chờ duyệt tài liệu", com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "reviews/pending";
    }

    /**
     * Hiển thị màn hình thẩm định chi tiết một tài liệu kèm biểu mẫu Rubric và lịch sử các phiên bản.
     *
     * @param id ID tài liệu cần duyệt
     * @param historyPage Trang lịch sử các lần thẩm định trước
     * @param versionPage Trang danh sách các phiên bản tệp tin đính kèm
     * @param model Đối tượng chứa dữ liệu truyền sang view
     * @return Tên view chi tiết thẩm định (reviews/detail)
     */
    @GetMapping("/{id}")
    public String detail(@PathVariable Long id,
                         @RequestParam(defaultValue = "0") int historyPage,
                         @RequestParam(defaultValue = "0") int versionPage,
                         Model model) {
        populateReviewModel(id, historyPage, versionPage, model);
        Document document = (Document) model.getAttribute("document");
        model.addAttribute("reviewForm", new ReviewForm());
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.REVIEW_DOCUMENT_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.REVIEW, id, document == null ? null : document.getTitle(),
                "Xem chi tiết tài liệu cần duyệt" + (document == null ? "" : ": " + document.getTitle()),
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "reviews/detail";
    }

    /**
     * Tiếp nhận và thực thi quyết định thẩm định học liệu (Duyệt, Yêu cầu sửa đổi, Từ chối, Xuất bản).
     *
     * @param id ID tài liệu thẩm định
     * @param form Biểu mẫu thẩm định chứa điểm Rubric, nhận xét và hành động duyệt
     * @param bindingResult Kết quả kiểm tra tính hợp lệ dữ liệu
     * @param principal Thông tin kiểm duyệt viên thực hiện
     * @param model Đối tượng view nạp lại khi lỗi
     * @param redirectAttributes Flash attribute thông báo kết quả
     * @return Chuyển hướng về trang chi tiết kho hoặc danh sách hàng chờ duyệt
     */
    @PostMapping("/{id}")
    public String review(@PathVariable Long id, @Valid @ModelAttribute("reviewForm") ReviewForm form,
                         BindingResult bindingResult,
                         @AuthenticationPrincipal CustomUserPrincipal principal,
                         Model model, RedirectAttributes redirectAttributes) {
        findReviewableDocument(id);
        if (bindingResult.hasErrors()) {
            populateReviewModel(id, 0, 0, model);
            return "reviews/detail";
        }
        reviewService.review(id, form.getAction(), form.getComment(),
                userService.findById(requirePrincipal(principal).getId()), form.getContentQualityScore(),
                null, form.getEaseOfUseScore());
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật kết quả duyệt");
        if (form.getAction() == com.hieu.edurepo.enums.ReviewAction.PUBLISHED) {
            return "redirect:/repository/" + id;
        }
        return "redirect:/reviews/pending";
    }

    private CustomUserPrincipal requirePrincipal(CustomUserPrincipal principal) {
        return Objects.requireNonNull(principal, "Bạn cần đăng nhập để thực hiện thao tác này");
    }

    private Document findReviewableDocument(Long id) {
        Document document = documentService.findById(id);
        if (document.getStatus() != DocumentStatus.SUBMITTED
                && document.getStatus() != DocumentStatus.RESUBMITTED
                && document.getStatus() != DocumentStatus.UNDER_REVIEW
                && document.getStatus() != DocumentStatus.APPROVED) {
            throw new ResourceNotFoundException("Tài liệu không nằm trong hàng chờ kiểm duyệt");
        }
        return document;
    }

    private void populateReviewModel(Long id, int historyPage, int versionPage, Model model) {
        model.addAttribute("document", findReviewableDocument(id));
        var history = reviewService.history(id, PageRequest.of(Math.max(0, historyPage), 10));
        var versions = documentService.findVersions(id, PageRequest.of(Math.max(0, versionPage), 10));
        model.addAttribute("history", history.getContent());
        model.addAttribute("historyPage", history);
        model.addAttribute("versions", versions.getContent());
        model.addAttribute("versionPage", versions);
    }

}
