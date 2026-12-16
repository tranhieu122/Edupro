package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Faculty;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.FacultyRepository;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bộ điều hướng quản trị Cơ cấu tổ chức Khoa viện và Bộ môn (Organization Management Controller).
 * Quản lý danh mục các Khoa đào tạo và các Bộ môn trực thuộc trong trường.
 */
@Controller
@RequestMapping("/admin/organization")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class OrganizationManagementController {

    private final FacultyRepository facultyRepository;
    private final DepartmentRepository departmentRepository;
    private final DocumentRepository documentRepository;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối quản trị cơ cấu tổ chức với các kho dữ liệu khoa, bộ môn, tài liệu và kiểm toán.
     *
     * @param facultyRepository    kho dữ liệu khoa viện đào tạo
     * @param departmentRepository kho dữ liệu bộ môn chuyên môn
     * @param documentRepository   kho dữ liệu tài liệu học liệu liên kết
     * @param auditLogs            dịch vụ ghi nhận nhật ký kiểm toán hệ thống
     */
    public OrganizationManagementController(FacultyRepository facultyRepository,
                                            DepartmentRepository departmentRepository,
                                            DocumentRepository documentRepository,
                                            com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.facultyRepository = facultyRepository;
        this.departmentRepository = departmentRepository;
        this.documentRepository = documentRepository;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị danh sách tổng hợp các Khoa và Bộ môn trực thuộc kèm tính năng tìm kiếm, lọc trạng thái.
     *
     * @param keyword từ khóa tìm kiếm tên khoa hoặc tên bộ môn
     * @param active  bộ lọc trạng thái hoạt động (true: đang dùng, false: đã ngưng, null: tất cả)
     * @param model   đối tượng truyền dữ liệu danh sách sang giao diện
     * @return tên mẫu giao diện quản lý cơ cấu tổ chức ("admin/organization")
     */
    @GetMapping
    public String list(@RequestParam(defaultValue = "") String keyword,
                       @RequestParam(required = false) Boolean active, Model model) {
        model.addAttribute("activeFaculties", facultyRepository.findByActiveTrueOrderByNameAsc());
        model.addAttribute("keyword", keyword);
        model.addAttribute("selectedActive", active);
        String query = keyword.trim().toLowerCase(java.util.Locale.ROOT);
        model.addAttribute("faculties", facultyRepository.findAll().stream()
                .filter(item -> active == null || item.isActive() == active)
                .filter(item -> item.getName().toLowerCase(java.util.Locale.ROOT).contains(query)).toList());
        model.addAttribute("departments", departmentRepository.findAll().stream()
                .filter(item -> active == null || item.isActive() == active)
                .filter(item -> item.getName().toLowerCase(java.util.Locale.ROOT).contains(query)
                        || item.getFaculty() != null && item.getFaculty().getName().toLowerCase(java.util.Locale.ROOT).contains(query)).toList());
        model.addAttribute("faculty", new Faculty());
        model.addAttribute("department", new Department());
        audit(com.hieu.edurepo.enums.AuditAction.ORGANIZATION_MANAGEMENT_VIEWED,
                com.hieu.edurepo.enums.AuditTargetType.PAGE, null, "Quản lý khoa/bộ môn",
                "Xem trang quản lý khoa và bộ môn");
        return "admin/organization";
    }

    /**
     * Tiếp nhận và tạo mới một Khoa viện đào tạo.
     *
     * @param faculty            dữ liệu khoa viện từ biểu mẫu
     * @param result             kết quả kiểm tra dữ liệu hợp lệ
     * @param model              đối tượng nạp lại dữ liệu khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về trang danh sách hoặc render lại nếu có lỗi (ví dụ trùng tên)
     */
    @PostMapping("/faculties")
    public String createFaculty(@Valid @ModelAttribute("faculty") Faculty faculty, BindingResult result,
                                Model model, RedirectAttributes redirectAttributes) {
        normalizeFaculty(faculty);
        if (faculty.getName() != null && facultyRepository.existsByNameIgnoreCase(faculty.getName())) {
            result.rejectValue("name", "exists", "Tên khoa đã tồn tại");
        }
        if (result.hasErrors()) {
            addData(model);
            model.addAttribute("department", new Department());
            return "admin/organization";
        }
        faculty = facultyRepository.save(faculty);
        audit(com.hieu.edurepo.enums.AuditAction.FACULTY_CREATED,
                com.hieu.edurepo.enums.AuditTargetType.FACULTY, faculty.getId(), faculty.getName(),
                "Thêm khoa: " + faculty.getName());
        redirectAttributes.addFlashAttribute("success", "Đã thêm khoa");
        return "redirect:/admin/organization";
    }

    /**
     * Tiếp nhận và tạo mới một Bộ môn chuyên môn thuộc một Khoa đã chọn.
     *
     * @param department         dữ liệu bộ môn từ biểu mẫu
     * @param result             kết quả kiểm tra dữ liệu
     * @param model              đối tượng nạp lại dữ liệu khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về trang danh sách hoặc render lại nếu có lỗi
     */
    @PostMapping("/departments")
    public String createDepartment(@Valid @ModelAttribute("department") Department department, BindingResult result,
                                   Model model, RedirectAttributes redirectAttributes) {
        if (department.getFaculty() == null || department.getFaculty().getId() == null) {
            result.rejectValue("faculty", "required", "Vui lòng chọn khoa");
        } else {
            Faculty faculty = facultyRepository.findById(department.getFaculty().getId()).orElse(null);
            if (faculty == null || !faculty.isActive()) {
                result.rejectValue("faculty", "invalid", "Khoa không hợp lệ hoặc đã ngừng sử dụng");
            } else {
                department.setFaculty(faculty);
            }
        }
        normalizeDepartment(department);
        if (department.getFaculty() != null && department.getFaculty().getId() != null
                && department.getName() != null
                && departmentRepository.existsByNameIgnoreCase(department.getName())) {
            result.rejectValue("name", "exists", "Tên bộ môn đã tồn tại trong hệ thống");
        }
        if (result.hasErrors()) {
            addData(model);
            model.addAttribute("faculty", new Faculty());
            return "admin/organization";
        }
        department = departmentRepository.save(department);
        audit(com.hieu.edurepo.enums.AuditAction.DEPARTMENT_CREATED,
                com.hieu.edurepo.enums.AuditTargetType.DEPARTMENT, department.getId(), department.getName(),
                "Thêm bộ môn: " + department.getName());
        redirectAttributes.addFlashAttribute("success", "Đã thêm bộ môn");
        return "redirect:/admin/organization";
    }

    /**
     * Đảo trạng thái hoạt động của Khoa (Kích hoạt hoặc Ngừng sử dụng).
     *
     * @param id                 mã định danh khoa
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang quản lý cơ cấu tổ chức
     */
    @PostMapping("/faculties/{id}/disable")
    public String disableFaculty(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Faculty faculty = facultyRepository.findById(id).orElseThrow();
        faculty.setActive(!faculty.isActive());
        facultyRepository.save(faculty);
        audit(com.hieu.edurepo.enums.AuditAction.FACULTY_STATUS_CHANGED,
                com.hieu.edurepo.enums.AuditTargetType.FACULTY, faculty.getId(), faculty.getName(),
                (faculty.isActive() ? "Kích hoạt khoa: " : "Ngừng sử dụng khoa: ") + faculty.getName());
        redirectAttributes.addFlashAttribute("success", faculty.isActive() ? "Đã kích hoạt khoa" : "Đã ngừng sử dụng khoa");
        return "redirect:/admin/organization";
    }

    /**
     * Đảo trạng thái hoạt động của Bộ môn (Kích hoạt hoặc Ngừng sử dụng).
     *
     * @param id                 mã định danh bộ môn
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang quản lý cơ cấu tổ chức
     */
    @PostMapping("/departments/{id}/disable")
    public String disableDepartment(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Department department = departmentRepository.findById(id).orElseThrow();
        department.setActive(!department.isActive());
        departmentRepository.save(department);
        audit(com.hieu.edurepo.enums.AuditAction.DEPARTMENT_STATUS_CHANGED,
                com.hieu.edurepo.enums.AuditTargetType.DEPARTMENT, department.getId(), department.getName(),
                (department.isActive() ? "Kích hoạt bộ môn: " : "Ngừng sử dụng bộ môn: ") + department.getName());
        redirectAttributes.addFlashAttribute("success", department.isActive() ? "Đã kích hoạt bộ môn" : "Đã ngừng sử dụng bộ môn");
        return "redirect:/admin/organization";
    }

    /**
     * Mở giao diện chỉnh sửa thông tin chi tiết một Khoa viện.
     *
     * @param id    mã định danh khoa
     * @param model đối tượng nạp khoa cần sửa và thống kê số bộ môn, tài liệu liên quan
     * @return tên mẫu giao diện biểu mẫu cơ cấu tổ chức ("admin/organization-form")
     */
    @GetMapping("/faculties/{id}/edit")
    public String editFaculty(@PathVariable Long id, Model model) {
        model.addAttribute("faculty", facultyRepository.findById(id).orElseThrow());
        model.addAttribute("departmentCount", departmentRepository.countByFacultyId(id));
        model.addAttribute("documentCount", documentRepository.countByDepartmentFacultyId(id));
        model.addAttribute("editingFaculty", true);
        return "admin/organization-form";
    }

    /**
     * Cập nhật thông tin sửa đổi của Khoa (tên khoa, mô tả).
     *
     * @param id                 mã định danh khoa
     * @param changes            dữ liệu khoa chỉnh sửa
     * @param result             kết quả ràng buộc dữ liệu
     * @param model              đối tượng nạp lại khi có lỗi
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách hoặc render lại nếu lỗi trùng tên
     */
    @PostMapping("/faculties/{id}")
    public String updateFaculty(@PathVariable Long id, @Valid @ModelAttribute("faculty") Faculty changes,
                                BindingResult result, Model model, RedirectAttributes redirectAttributes) {
        Faculty faculty = facultyRepository.findById(id).orElseThrow();
        normalizeFaculty(changes);
        if (changes.getName() != null && facultyRepository.existsByNameIgnoreCaseAndIdNot(changes.getName(), id)) {
            result.rejectValue("name", "exists", "Tên khoa đã tồn tại");
        }
        if (result.hasErrors()) {
            model.addAttribute("departmentCount", departmentRepository.countByFacultyId(id));
            model.addAttribute("documentCount", documentRepository.countByDepartmentFacultyId(id));
            model.addAttribute("editingFaculty", true);
            return "admin/organization-form";
        }
        faculty.setName(changes.getName());
        faculty.setDescription(changes.getDescription());
        facultyRepository.save(faculty);
        audit(com.hieu.edurepo.enums.AuditAction.FACULTY_UPDATED,
                com.hieu.edurepo.enums.AuditTargetType.FACULTY, faculty.getId(), faculty.getName(),
                "Cập nhật khoa: " + faculty.getName());
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật khoa");
        return "redirect:/admin/organization";
    }

    /**
     * Mở giao diện chỉnh sửa thông tin chi tiết một Bộ môn.
     *
     * @param id    mã định danh bộ môn
     * @param model đối tượng nạp bộ môn cần sửa, danh sách khoa hoạt động và thống kê tài liệu
     * @return tên mẫu giao diện biểu mẫu cơ cấu tổ chức ("admin/organization-form")
     */
    @GetMapping("/departments/{id}/edit")
    public String editDepartment(@PathVariable Long id, Model model) {
        Department department = departmentRepository.findById(id).orElseThrow();
        model.addAttribute("department", department);
        model.addAttribute("activeFaculties", facultyRepository.findByActiveTrueOrderByNameAsc());
        model.addAttribute("documentCount", documentRepository.countByDepartmentId(id));
        model.addAttribute("editingDepartment", true);
        return "admin/organization-form";
    }

    /**
     * Cập nhật thông tin sửa đổi của Bộ môn (tên bộ môn, mô tả, khoa trực thuộc).
     *
     * @param id                 mã định danh bộ môn
     * @param changes            dữ liệu bộ môn cập nhật
     * @param result             kết quả kiểm tra dữ liệu
     * @param model              đối tượng nạp lại khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về trang danh sách hoặc render lại nếu lỗi
     */
    @PostMapping("/departments/{id}")
    public String updateDepartment(@PathVariable Long id, @Valid @ModelAttribute("department") Department changes,
                                   BindingResult result, Model model, RedirectAttributes redirectAttributes) {
        Department department = departmentRepository.findById(id).orElseThrow();
        Faculty faculty = resolveFaculty(changes, result);
        normalizeDepartment(changes);
        if (faculty != null && changes.getName() != null
                && departmentRepository.existsByNameIgnoreCaseAndIdNot(changes.getName(), id)) {
            result.rejectValue("name", "exists", "Tên bộ môn đã tồn tại trong hệ thống");
        }
        if (result.hasErrors()) {
            model.addAttribute("activeFaculties", facultyRepository.findByActiveTrueOrderByNameAsc());
            model.addAttribute("documentCount", documentRepository.countByDepartmentId(id));
            model.addAttribute("editingDepartment", true);
            return "admin/organization-form";
        }
        department.setName(changes.getName());
        department.setDescription(changes.getDescription());
        department.setFaculty(faculty);
        departmentRepository.save(department);
        audit(com.hieu.edurepo.enums.AuditAction.DEPARTMENT_UPDATED,
                com.hieu.edurepo.enums.AuditTargetType.DEPARTMENT, department.getId(), department.getName(),
                "Cập nhật bộ môn: " + department.getName());
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật bộ môn");
        return "redirect:/admin/organization";
    }

    /**
     * REST API trả về danh sách các Bộ môn đang hoạt động thuộc về một Khoa cụ thể (phục vụ AJAX cascade dropdown).
     *
     * @param id mã định danh của Khoa
     * @return danh sách các đối tượng lựa chọn bộ môn (ID và Tên)
     */
    @GetMapping("/api/faculties/{id}/departments")
    @ResponseBody
    public java.util.List<DepartmentOption> departmentsByFaculty(@PathVariable Long id) {
        return departmentRepository.findByFacultyIdAndActiveTrueOrderByNameAsc(id).stream()
                .map(item -> new DepartmentOption(item.getId(), item.getName()))
                .toList();
    }

    /**
     * Xác thực và gán thực thể Khoa hợp lệ cho Bộ môn.
     *
     * @param department thực thể bộ môn
     * @param result     kết quả lưu trữ lỗi ràng buộc
     * @return thực thể Khoa hợp lệ hoặc null nếu không hợp lệ
     */
    private Faculty resolveFaculty(Department department, BindingResult result) {
        if (department.getFaculty() == null || department.getFaculty().getId() == null) {
            result.rejectValue("faculty", "required", "Vui lòng chọn khoa");
            return null;
        }
        Faculty faculty = facultyRepository.findById(department.getFaculty().getId()).orElse(null);
        if (faculty == null || !faculty.isActive()) {
            result.rejectValue("faculty", "invalid", "Khoa không hợp lệ hoặc đã ngừng sử dụng");
        }
        return faculty;
    }

    /**
     * Chuẩn hóa cắt tỉa khoảng trắng thừa cho dữ liệu Khoa.
     *
     * @param faculty thực thể khoa
     */
    private void normalizeFaculty(Faculty faculty) {
        if (faculty.getName() != null) faculty.setName(faculty.getName().trim());
        if (faculty.getDescription() != null) faculty.setDescription(faculty.getDescription().trim());
    }

    /**
     * Chuẩn hóa cắt tỉa khoảng trắng thừa cho dữ liệu Bộ môn.
     *
     * @param department thực thể bộ môn
     */
    private void normalizeDepartment(Department department) {
        if (department.getName() != null) department.setName(department.getName().trim());
        if (department.getDescription() != null) department.setDescription(department.getDescription().trim());
    }

    /**
     * Nạp toàn bộ danh sách Khoa và Bộ môn vào Model để hiển thị giao diện.
     *
     * @param model đối tượng nạp thuộc tính
     */
    private void addData(Model model) {
        model.addAttribute("faculties", facultyRepository.findAll());
        model.addAttribute("activeFaculties", facultyRepository.findByActiveTrueOrderByNameAsc());
        model.addAttribute("departments", departmentRepository.findAll());
    }

    /**
     * Ghi nhận sự kiện thao tác cơ cấu tổ chức vào hệ thống kiểm toán an ninh.
     *
     * @param action      hành động kiểm toán
     * @param targetType  loại đối tượng tác động (Khoa hoặc Bộ môn)
     * @param id          mã định danh đối tượng
     * @param name        tên đối tượng
     * @param description mô tả hành động
     */
    private void audit(com.hieu.edurepo.enums.AuditAction action,
                       com.hieu.edurepo.enums.AuditTargetType targetType,
                       Long id, String name, String description) {
        auditLogs.record(action, targetType, id, name, description, com.hieu.edurepo.enums.AuditResult.SUCCESS);
    }

    /**
     * Bản ghi DTO nhẹ đại diện cho một tùy chọn Bộ môn trong danh sách lựa chọn dạng dropdown.
     *
     * @param id   mã định danh bộ môn
     * @param name tên hiển thị của bộ môn
     */
    public record DepartmentOption(Long id, String name) { }
}
