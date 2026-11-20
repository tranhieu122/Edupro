package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.AdminAttentionDocumentRow;
import com.hieu.edurepo.dto.DocumentHandlerProjection;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.SubmitterRequestStatus;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bộ điều hướng Bảng điều khiển tổng quan quản trị (Admin Dashboard Controller).
 * Hiển thị các chỉ số KPI: Tổng tài liệu, lượt tải, số thành viên, biểu đồ và các bảng điều hành.
 */
@Controller
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminDashboardController {

    private static final int DASHBOARD_TABLE_LIMIT = 10;
    private static final int RECENT_DOCUMENTS_LIMIT = 8;
    private static final List<DocumentStatus> PENDING_REVIEW_STATUSES = List.of(
            DocumentStatus.SUBMITTED,
            DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW
    );
    private static final List<DocumentStatus> ATTENTION_DOCUMENT_STATUSES = List.of(
            DocumentStatus.REVISION_REQUIRED,
            DocumentStatus.REJECTED
    );
    private static final List<ReviewAction> ATTENTION_REVIEW_ACTIONS = List.of(
            ReviewAction.REVISION_REQUESTED,
            ReviewAction.REJECTED
    );

    private final DocumentRepository documentRepository;
    private final ApprovalHistoryRepository approvalHistoryRepository;
    private final UserRepository userRepository;
    private final SubmitterRequestRepository submitterRequestRepository;
    private final AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối bảng điều khiển quản trị với các kho dữ liệu và dịch vụ kiểm toán.
     *
     * @param documentRepository        kho dữ liệu tài liệu học liệu
     * @param approvalHistoryRepository kho dữ liệu lịch sử kiểm duyệt tài liệu
     * @param userRepository            kho dữ liệu người dùng hệ thống
     * @param submitterRequestRepository kho dữ liệu yêu cầu quyền Submitter
     * @param auditLogs                 dịch vụ ghi nhận và tra cứu nhật ký kiểm toán hành vi
     */
    public AdminDashboardController(DocumentRepository documentRepository,
                                    ApprovalHistoryRepository approvalHistoryRepository,
                                    UserRepository userRepository,
                                    SubmitterRequestRepository submitterRequestRepository,
                                    AuditLogService auditLogs) {
        this.documentRepository = documentRepository;
        this.approvalHistoryRepository = approvalHistoryRepository;
        this.userRepository = userRepository;
        this.submitterRequestRepository = submitterRequestRepository;
        this.auditLogs = auditLogs;
    }

    /**
     * Tổng hợp và hiển thị toàn bộ số liệu thống kê quản trị (KPIs) và các bảng điều hành của hệ thống EduRepo.
     * <p>
     * Bao gồm: số lượng tài liệu theo từng trạng thái, tỷ lệ hoàn thành duyệt, số thành viên,
     * phân bố theo khoa/danh mục, bảng tài liệu đang chờ duyệt, bảng tài liệu có lượt tải cao nhất,
     * bảng tài liệu cần chỉnh sửa hoặc bị từ chối, bảng hoạt động quản trị gần đây và tài liệu vừa cập nhật,
     * đồng thời ghi nhận hành vi truy cập trang dashboard vào nhật ký kiểm toán.
     * </p>
     *
     * @param model đối tượng truyền tải số liệu KPI và các bảng điều hành sang giao diện dashboard
     * @return tên mẫu giao diện tổng quan quản trị ("admin/dashboard")
     */
    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        long totalDocuments = documentRepository.count();
        long draftCount = documentRepository.countByStatus(DocumentStatus.DRAFT);
        long submittedCount = documentRepository.countByStatus(DocumentStatus.SUBMITTED);
        long approvedCount = documentRepository.countByStatus(DocumentStatus.APPROVED);
        long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);
        long revisionCount = documentRepository.countByStatus(DocumentStatus.REVISION_REQUIRED);
        long rejectedCount = documentRepository.countByStatus(DocumentStatus.REJECTED);
        long pendingSubmitterCount = submitterRequestRepository.countByStatus(SubmitterRequestStatus.PENDING);

        PageRequest topTen = PageRequest.of(0, DASHBOARD_TABLE_LIMIT);
        var pendingReviewDocuments = documentRepository.findDashboardPendingDocuments(PENDING_REVIEW_STATUSES, topTen);
        var topDownloadedDocuments = documentRepository.findDashboardTopDownloadedDocuments(topTen);
        var attentionDocuments = loadAttentionDocuments(topTen);
        var recentAuditLogs = auditLogs.findRecentForDashboard(DASHBOARD_TABLE_LIMIT);
        var recentDocuments = documentRepository.findDashboardRecentDocuments(PageRequest.of(0, RECENT_DOCUMENTS_LIMIT));

        model.addAttribute("userCount", userRepository.count());
        model.addAttribute("documentCount", totalDocuments);
        model.addAttribute("pendingSubmitterCount", pendingSubmitterCount);
        model.addAttribute("draftCount", draftCount);
        model.addAttribute("pendingCount", submittedCount);
        model.addAttribute("publishedCount", publishedCount);
        model.addAttribute("approvedCount", approvedCount);
        model.addAttribute("revisionCount", revisionCount);
        model.addAttribute("rejectedCount", rejectedCount);
        model.addAttribute("publicationRate", percent(publishedCount, totalDocuments));
        model.addAttribute("reviewRate", percent(approvedCount + publishedCount + rejectedCount + revisionCount, totalDocuments));
        model.addAttribute("pendingRate", percent(submittedCount, totalDocuments));
        model.addAttribute("approvedRate", percent(approvedCount, totalDocuments));
        model.addAttribute("categoryCounts", documentRepository.countByCategory());
        model.addAttribute("facultyCounts", documentRepository.countByFaculty());
        model.addAttribute("totalViews", documentRepository.sumViewCount());
        model.addAttribute("totalDownloads", documentRepository.sumDownloadCount());
        model.addAttribute("pendingReviewDocuments", pendingReviewDocuments);
        model.addAttribute("topDownloadedDocuments", topDownloadedDocuments);
        model.addAttribute("attentionDocuments", attentionDocuments);
        model.addAttribute("recentAuditLogs", recentAuditLogs);
        model.addAttribute("recentDocuments", recentDocuments);

        auditLogs.record(AuditAction.ADMIN_DASHBOARD_VIEWED,
                AuditTargetType.PAGE, null, "Dashboard quản trị",
                "Xem dashboard quản trị", AuditResult.SUCCESS);
        return "admin/dashboard";
    }

    private List<AdminAttentionDocumentRow> loadAttentionDocuments(PageRequest topTen) {
        List<AdminAttentionDocumentRow> rows = documentRepository.findDashboardAttentionDocuments(
                ATTENTION_DOCUMENT_STATUSES, topTen);
        if (rows.isEmpty()) {
            return rows;
        }
        List<Long> documentIds = rows.stream().map(AdminAttentionDocumentRow::id).toList();
        Map<Long, String> handlersByDocumentId = new HashMap<>();
        for (DocumentHandlerProjection projection : approvalHistoryRepository.findLatestHandlersForDocuments(
                documentIds, ATTENTION_REVIEW_ACTIONS)) {
            handlersByDocumentId.putIfAbsent(projection.documentId(), projection.displayName());
        }
        return rows.stream()
                .map(row -> row.withHandlerName(handlersByDocumentId.get(row.id())))
                .toList();
    }

    /**
     * Tính toán phần trăm tỷ lệ giữa giá trị thành phần và tổng số lượng, làm tròn số nguyên.
     *
     * @param value giá trị thành phần
     * @param total tổng số lượng mẫu
     * @return phần trăm (0 đến 100)
     */
    private long percent(long value, long total) {
        return total == 0 ? 0 : Math.round(value * 100.0 / total);
    }
}
