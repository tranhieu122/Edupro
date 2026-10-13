package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.SubmitterRequestStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * Bộ điều hướng Bảng điều khiển tổng quan quản trị (Admin Dashboard Controller).
 * Hiển thị các chỉ số KPI: Tổng tài liệu, lượt tải, số thành viên và biểu đồ hoạt động.
 */
@Controller
@RequestMapping("/admin")
public class AdminDashboardController {

    private final DocumentRepository documentRepository;
    private final UserRepository userRepository;
    private final SubmitterRequestRepository submitterRequestRepository;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối bảng điều khiển quản trị với các kho dữ liệu và dịch vụ kiểm toán.
     *
     * @param documentRepository        kho dữ liệu tài liệu học liệu
     * @param userRepository            kho dữ liệu người dùng hệ thống
     * @param submitterRequestRepository kho dữ liệu yêu cầu quyền Submitter
     * @param auditLogs                 dịch vụ ghi nhận nhật ký kiểm toán hành vi
     */
    public AdminDashboardController(DocumentRepository documentRepository,
                                    UserRepository userRepository,
                                    SubmitterRequestRepository submitterRequestRepository,
                                    com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.documentRepository = documentRepository;
        this.userRepository = userRepository;
        this.submitterRequestRepository = submitterRequestRepository;
        this.auditLogs = auditLogs;
    }

    /**
     * Tổng hợp và hiển thị toàn bộ số liệu thống kê quản trị (KPIs) của hệ thống EduRepo.
     * <p>
     * Bao gồm: số lượng tài liệu theo từng trạng thái (nháp, chờ duyệt, đã duyệt, đã xuất bản, từ chối),
     * tỷ lệ hoàn thành duyệt, số thành viên, phân bố theo khoa/danh mục, các tài liệu xem/tải nhiều nhất,
     * đồng thời ghi nhận hành vi truy cập trang dashboard vào nhật ký kiểm toán.
     * </p>
     *
     * @param model đối tượng truyền tải số liệu KPI sang giao diện dashboard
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
        model.addAttribute("recentDocuments", documentRepository.findTop8ByOrderByCreatedAtDesc());
        model.addAttribute("totalViews", documentRepository.sumViewCount());
        model.addAttribute("totalDownloads", documentRepository.sumDownloadCount());
        model.addAttribute("popularDocuments", documentRepository
                .findTop8ByStatusOrderByDownloadCountDescViewCountDescPublishedAtDesc(DocumentStatus.PUBLISHED));
        auditLogs.record(com.hieu.edurepo.enums.AuditAction.ADMIN_DASHBOARD_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Dashboard quản trị",
                "Xem dashboard quản trị", com.hieu.edurepo.enums.AuditResult.SUCCESS);
        return "admin/dashboard";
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
