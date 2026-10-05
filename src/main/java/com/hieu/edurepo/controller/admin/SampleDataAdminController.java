package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.service.SampleDataService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Bộ điều hướng quản trị nạp dữ liệu mẫu ban đầu (Sample Data Admin Controller).
 * <p>
 * Cung cấp tính năng khởi tạo nhanh dữ liệu demo tương tác (tài liệu học liệu, danh mục,
 * lượt tải, lượt xem, đánh giá và nhận xét mẫu) phục vụ công tác kiểm thử và nghiệm thu hệ thống.
 * </p>
 */
@Controller
@RequestMapping("/admin/sample-data")
@PreAuthorize("hasRole('ADMIN')")
public class SampleDataAdminController {

    private final SampleDataService sampleDataService;

    /**
     * Khởi tạo bộ điều phối nạp dữ liệu mẫu với dịch vụ dữ liệu mẫu.
     *
     * @param sampleDataService dịch vụ khởi tạo dữ liệu học thuật mẫu
     */
    public SampleDataAdminController(SampleDataService sampleDataService) {
        this.sampleDataService = sampleDataService;
    }

    /**
     * Thực thi tiến trình nạp tài liệu mẫu vào kho học liệu EduRepo.
     *
     * @param redirectAttributes truyền thông báo kết quả (thành công, thông tin hoặc lỗi)
     * @return chuyển hướng về trang kho tài liệu ("/repository")
     */
    @PostMapping("/seed")
    public String seedSampleData(RedirectAttributes redirectAttributes) {
        try {
            int count = sampleDataService.seedSampleDocuments(true);
            if (count > 0) {
                redirectAttributes.addFlashAttribute("successMessage",
                        "Đã nạp thành công " + count + " tài liệu học thuật mẫu vào kho học liệu EduRepo!");
            } else {
                redirectAttributes.addFlashAttribute("infoMessage",
                        "Các tài liệu mẫu đã có sẵn trong kho học liệu.");
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Lỗi khi nạp tài liệu mẫu: " + e.getMessage());
        }
        return "redirect:/repository";
    }
}
