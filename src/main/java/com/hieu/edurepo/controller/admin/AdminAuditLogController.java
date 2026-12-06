package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.AuditLogFilter;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditActionGroup;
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
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Bộ điều hướng quản trị Nhật ký kiểm toán an ninh hệ thống (Admin Audit Log Controller).
 * <p>
 * Cung cấp giao diện tra cứu và giám sát toàn bộ hoạt động trong hệ thống EduRepo, bao gồm:
 * đăng nhập, tải tài liệu, thay đổi quyền người dùng, cảnh báo vi phạm.
 * Giúp đội ngũ quản trị viên rà soát các hành vi bất thường và phục vụ thanh tra an toàn thông tin.
 * </p>
 */
@Controller
@RequestMapping("/admin/audit-logs")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAuditLogController {
    private static final java.util.Set<Integer> PAGE_SIZES = java.util.Set.of(10, 25, 50, 100);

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
                       @RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "25") int size,
                       @RequestParam(defaultValue = "occurredAt") String sortBy,
                       @RequestParam(defaultValue = "desc") String sortDir, Model model) {
        validate(filter, page, size);
        if (!java.util.Set.of("occurredAt", "id", "action", "result", "actorName").contains(sortBy)
                || !java.util.Set.of("asc", "desc").contains(sortDir)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cách sắp xếp không hợp lệ");
        }
        var direction = "asc".equals(sortDir) ? Sort.Direction.ASC : Sort.Direction.DESC;
        var order = Sort.by(direction, sortBy);
        if (!"id".equals(sortBy)) order = order.and(Sort.by(Sort.Direction.DESC, "id"));
        var logs = auditLogs.search(filter, PageRequest.of(page, size, order));
        model.addAttribute("logs", logs);
        var dashboard = auditLogs.dashboardSnapshot(filter);
        model.addAttribute("dashboard", dashboard);
        var actionCounts = dashboard.topActionCounts();
        model.addAttribute("actionCounts", actionCounts);
        model.addAttribute("topAuditAction", actionCounts.stream()
                .filter(item -> !item.aggregate())
                .max(java.util.Comparator.comparingLong(com.hieu.edurepo.dto.AuditActionCount::count))
                .orElse(null));
        model.addAttribute("auditOutcome", new com.hieu.edurepo.dto.AuditOutcomeSummary(dashboard.success(), dashboard.failure()));
        model.addAttribute("auditChartTotal", logs.getTotalElements());
        model.addAttribute("pageSize", size);
        model.addAttribute("sortBy", sortBy);
        model.addAttribute("sortDir", sortDir);
        model.addAttribute("groups", AuditActionGroup.values());
        model.addAttribute("actions", AuditAction.values());
        model.addAttribute("roles", java.util.List.of("GUEST", "USER", "SUBMITTER", "REVIEWER", "ADMIN"));
        model.addAttribute("targetTypes", AuditTargetType.values());
        model.addAttribute("results", AuditResult.values());
        model.addAttribute("users", users.findAll());
        return "admin/audit-logs";
    }

    @GetMapping("/analytics")
    @ResponseBody
    public com.hieu.edurepo.dto.AuditDashboardSnapshot analytics(@ModelAttribute AuditLogFilter filter) {
        validate(filter, 0, 25);
        return auditLogs.dashboardSnapshot(filter);
    }

    public record LatestAuditLog(Long id, String action, String occurredAt) {}

    @GetMapping("/latest")
    @ResponseBody
    public LatestAuditLog latest(@ModelAttribute AuditLogFilter filter) {
        validate(filter, 0, 25);
        var page = auditLogs.search(filter, PageRequest.of(0, 1,
                Sort.by(Sort.Direction.DESC, "occurredAt", "id")));
        if (page.isEmpty()) return new LatestAuditLog(null, null, null);
        var log = page.getContent().getFirst();
        return new LatestAuditLog(log.getId(), log.getAction().getLabel(), log.getOccurredAt().toString());
    }

    @GetMapping("/export.csv")
    public void exportCsv(@ModelAttribute AuditLogFilter filter, HttpServletResponse response) throws IOException {
        validate(filter, 0, 25);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition", "attachment; filename=edurepo-audit.csv");
        response.setHeader("Cache-Control", "no-store");
        var writer = response.getWriter();
        writer.write('\uFEFF');
        writer.println("Event ID,Thời gian,Người thực hiện,Vai trò,Hành động,Loại đối tượng,ID đối tượng,Kết quả");
        int exported = 0;
        for (int page = 0; exported < 10_000; page++) {
            var batch = auditLogs.search(filter, PageRequest.of(page, 500,
                    Sort.by(Sort.Direction.DESC, "occurredAt", "id")));
            for (var log : batch.getContent()) {
                writer.println(String.join(",", csv(log.getId()), csv(log.getOccurredAt()),
                        csv(log.getActorName()), csv(log.getActorRoles()),
                        csv(log.getAction() == null ? null : log.getAction().getLabel()),
                        csv(log.getTargetType() == null ? null : log.getTargetType().getLabel()),
                        csv(log.getTargetId()), csv(log.getResult() == null ? null : log.getResult().getLabel())));
                exported++;
            }
            if (!batch.hasNext()) break;
        }
    }

    private static String csv(Object value) {
        String text = value == null ? "" : value.toString().replaceAll("[\\r\\n\\t]+", " ");
        String leading = text.stripLeading();
        if (!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0)) >= 0) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static void validate(AuditLogFilter filter, int page, int size) {
        if (page < 0 || page > 10_000 || !PAGE_SIZES.contains(size)
                || filter.getFromDate() != null && filter.getToDate() != null
                    && filter.getFromDate().isAfter(filter.getToDate())
                || filter.getKeyword() != null && filter.getKeyword().length() > 200
                || filter.getIpAddress() != null && filter.getIpAddress().length() > 64
                || filter.getWeekday() != null && (filter.getWeekday() < 1 || filter.getWeekday() > 7)
                || filter.getHour() != null && (filter.getHour() < 0 || filter.getHour() > 23)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bộ lọc nhật ký không hợp lệ");
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<String> invalidFilter(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).body("Bộ lọc nhật ký không hợp lệ");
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
