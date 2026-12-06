package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.service.CategoryService;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bộ điều hướng quản trị Danh mục phân loại học liệu (Category Management Controller).
 * Hỗ trợ thêm mới, chỉnh sửa tên và ẩn/hiện danh mục tài liệu đào tạo.
 */
@Controller
@RequestMapping("/admin/categories")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('ADMIN')")
public class CategoryManagementController {

    private final CategoryService categoryService;
    private final com.hieu.edurepo.service.AuditLogService auditLogs;

    /**
     * Khởi tạo bộ điều phối quản trị danh mục học liệu với các dịch vụ danh mục và nhật ký kiểm toán.
     *
     * @param categoryService dịch vụ xử lý nghiệp vụ quản lý danh mục tài liệu
     * @param auditLogs       dịch vụ ghi nhận nhật ký an ninh hệ thống
     */
    public CategoryManagementController(CategoryService categoryService,
                                        com.hieu.edurepo.service.AuditLogService auditLogs) {
        this.categoryService = categoryService;
        this.auditLogs = auditLogs;
    }

    /**
     * Hiển thị danh sách tất cả danh mục học liệu kèm biểu mẫu thêm mới.
     *
     * @param model đối tượng truyền dữ liệu danh mục và biểu mẫu sang giao diện
     * @return tên mẫu giao diện danh sách danh mục ("admin/categories")
     */
    @GetMapping
    public String list(Model model) {
        model.addAttribute("categories", categoryService.findAll());
        model.addAttribute("category", new Category());
        audit(com.hieu.edurepo.enums.AuditAction.CATEGORY_MANAGEMENT_VIEWED, null,
                "Quản lý danh mục", "Xem trang quản lý danh mục");
        return "admin/categories";
    }

    /**
     * Tiếp nhận và lưu thông tin một danh mục tài liệu mới.
     *
     * @param category           dữ liệu danh mục từ biểu mẫu
     * @param bindingResult      kết quả kiểm tra tính hợp lệ dữ liệu
     * @param model              đối tượng nạp lại dữ liệu khi phát sinh lỗi
     * @param redirectAttributes truyền thông báo thành công sau chuyển hướng
     * @return chuyển hướng về trang danh sách danh mục hoặc render lại giao diện nếu có lỗi
     */
    @PostMapping
    public String save(@Valid @ModelAttribute("category") Category category, BindingResult bindingResult,
            Model model, RedirectAttributes redirectAttributes) {
        category.setId(null);
        if (bindingResult.hasErrors()) {
            return renderList(model);
        }
        try {
            category = categoryService.save(category);
        } catch (IllegalStateException exception) {
            if ("CATEGORY_EXISTS".equals(exception.getMessage())) {
                bindingResult.rejectValue("name", "name.exists", "Tên danh mục đã tồn tại");
                return renderList(model);
            }
            throw exception;
        }
        audit(com.hieu.edurepo.enums.AuditAction.CATEGORY_CREATED, category.getId(), category.getName(),
                "Thêm danh mục: " + category.getName());
        redirectAttributes.addFlashAttribute("success", "Đã lưu danh mục");
        return "redirect:/admin/categories";
    }

    /**
     * Ngừng kích hoạt (vô hiệu hóa tạm thời) một danh mục học liệu theo mã định danh.
     *
     * @param id                 mã định danh danh mục
     * @param redirectAttributes truyền thông báo kết quả chuyển hướng
     * @return chuyển hướng về trang quản lý danh mục
     */
    @PostMapping("/{id}/delete")
    public String delete(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Category category = categoryService.findById(id);
        categoryService.deleteById(id);
        audit(com.hieu.edurepo.enums.AuditAction.CATEGORY_STATUS_CHANGED, id, category.getName(),
                "Ngừng sử dụng danh mục: " + category.getName());
        redirectAttributes.addFlashAttribute("success", "Đã ngừng sử dụng danh mục");
        return "redirect:/admin/categories";
    }

    /**
     * Mở giao diện chỉnh sửa thông tin của một danh mục cụ thể.
     *
     * @param id    mã định danh danh mục cần chỉnh sửa
     * @param model đối tượng nạp danh mục cần sửa và danh sách hiện có
     * @return tên mẫu giao diện danh mục
     */
    @GetMapping("/{id}/edit")
    public String edit(@PathVariable Long id, Model model) {
        model.addAttribute("category", categoryService.findById(id));
        return renderList(model);
    }

    /**
     * Cập nhật thông tin sửa đổi (tên, mô tả) của danh mục.
     *
     * @param id                 mã định danh danh mục
     * @param changes            thông tin thay đổi từ biểu mẫu
     * @param result             kết quả ràng buộc tính hợp lệ
     * @param model              đối tượng truyền dữ liệu khi có lỗi
     * @param redirectAttributes truyền thông báo thành công
     * @return chuyển hướng về danh sách danh mục hoặc hiển thị lại nếu trùng tên
     */
    @PostMapping("/{id}")
    public String update(@PathVariable Long id, @Valid @ModelAttribute("category") Category changes,
                         BindingResult result, Model model, RedirectAttributes redirectAttributes) {
        Category current = categoryService.findById(id);
        changes.setId(id);
        if (result.hasErrors()) return renderList(model);
        current.setName(changes.getName());
        current.setDescription(changes.getDescription());
        try { categoryService.save(current); }
        catch (IllegalStateException exception) {
            if (!"CATEGORY_EXISTS".equals(exception.getMessage())) throw exception;
            result.rejectValue("name", "exists", "Tên danh mục đã tồn tại");
            return renderList(model);
        }
        audit(com.hieu.edurepo.enums.AuditAction.CATEGORY_UPDATED, id, current.getName(),
                "Cập nhật danh mục: " + current.getName());
        redirectAttributes.addFlashAttribute("success", "Đã cập nhật danh mục");
        return "redirect:/admin/categories";
    }

    /**
     * Kích hoạt lại một danh mục đã từng bị vô hiệu hóa.
     *
     * @param id                 mã định danh danh mục cần kích hoạt
     * @param redirectAttributes truyền thông báo kết quả
     * @return chuyển hướng về trang danh sách danh mục
     */
    @PostMapping("/{id}/activate")
    public String activate(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Category category = categoryService.findById(id);
        category.setActive(true);
        categoryService.save(category);
        audit(com.hieu.edurepo.enums.AuditAction.CATEGORY_STATUS_CHANGED, id, category.getName(),
                "Kích hoạt danh mục: " + category.getName());
        redirectAttributes.addFlashAttribute("success", "Đã kích hoạt danh mục");
        return "redirect:/admin/categories";
    }

    /**
     * Nạp lại danh sách danh mục đầy đủ vào Model khi xảy ra lỗi biểu mẫu.
     *
     * @param model đối tượng truyền dữ liệu
     * @return tên mẫu giao diện "admin/categories"
     */
    private String renderList(Model model) {
        model.addAttribute("categories", categoryService.findAll());
        return "admin/categories";
    }

    /**
     * Ghi nhận sự kiện thao tác danh mục vào hệ thống nhật ký kiểm toán an ninh.
     *
     * @param action      hành động kiểm toán (tạo, cập nhật, đổi trạng thái)
     * @param id          mã đối tượng danh mục tác động
     * @param name        tên danh mục
     * @param description mô tả chi tiết hành động
     */
    private void audit(com.hieu.edurepo.enums.AuditAction action, Long id, String name, String description) {
        auditLogs.record(action, com.hieu.edurepo.enums.AuditTargetType.CATEGORY, id, name, description,
                com.hieu.edurepo.enums.AuditResult.SUCCESS);
    }
}
