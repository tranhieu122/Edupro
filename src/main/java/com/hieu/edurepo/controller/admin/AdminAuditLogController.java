package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.AuditLogFilter;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.service.UserService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Bộ điều hướng quản trị Nhật ký kiểm toán an ninh hệ thống (Admin Audit Log Controller).
 * <p>
 * Cung cấp giao diện tra cứu và giám sát toàn bộ hoạt động trong hệ thống EduRepo, bao gồm:
 * đăng nhập, tải tài liệu, tạo/sửa/xóa khóa học, thay đổi quyền người dùng, cảnh báo vi phạm.
 * Giúp đội ngũ quản trị viên rà soát các hành vi bất thường và phục vụ thanh tra an toàn thông tin.
 * </p>
 */
@Controller
@RequestMapping("/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAuditLogController {
    private static final int PAGE_SIZE = 25;

    private final AuditLogService auditLogs;
    private final UserService users;

    /**
     * Khởi tạo bộ điều phối nhật ký kiểm toán với các dịch vụ phụ thuộc.
     *
     * @param auditLogs dịch vụ tra cứu và ghi nhận nhật ký kiểm toán
     * @param users     dịch vụ quản lý thông tin người dùng
     */
    public AdminAuditLogController(AuditLogService auditLogs, UserService users) {
        this.auditLogs = auditLogs;
        this.users = users;
    }

    /**
     * Hiển thị danh sách nhật ký kiểm toán có phân trang và lọc theo tiêu chí.
     *
     * @param filter tiêu chí lọc tìm kiếm (loại hành động, kết quả, khoảng thời gian, v.v.)
     * @param page   chỉ số trang hiển thị (mặc định là trang đầu tiên 0)
     * @param model  đối tượng truyền tải dữ liệu hiển thị sang giao diện Thymeleaf
     * @return tên mẫu giao diện danh sách nhật ký ("admin/audit-logs")
     */
    @GetMapping
    public String list(@ModelAttribute("filter") AuditLogFilter filter,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        var logs = auditLogs.search(filter, PageRequest.of(Math.max(0, page), PAGE_SIZE,
                Sort.by(Sort.Direction.DESC, "occurredAt", "id")));
        model.addAttribute("logs", logs);
        model.addAttribute("actions", AuditAction.values());
        model.addAttribute("roles", java.util.List.of("GUEST", "USER", "SUBMITTER", "REVIEWER", "ADMIN"));
        model.addAttribute("targetTypes", AuditTargetType.values());
        model.addAttribute("results", AuditResult.values());
        model.addAttribute("users", users.findAll());
        return "admin/audit-logs";
    }

    /**
     * Xem chi tiết một bản ghi nhật ký kiểm toán cụ thể theo mã định danh.
     *
     * @param id    mã định danh bản ghi nhật ký
     * @param model đối tượng truyền tải thông tin chi tiết bản ghi sang giao diện
     * @return tên mẫu giao diện xem chi tiết nhật ký ("admin/audit-log-detail")
     */
    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, Model model) {
        model.addAttribute("log", auditLogs.findById(id));
        return "admin/audit-log-detail";
    }
}
