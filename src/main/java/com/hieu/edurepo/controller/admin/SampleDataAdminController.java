package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.service.SampleDataService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bộ điều hướng quản trị nạp dữ liệu mẫu ban đầu (Sample Data Admin Controller).
 * <p>
 * Cung cấp tính năng khởi tạo và làm mới nhanh dữ liệu demo tương tác (lượt tải, lượt xem,
 * đánh giá và nhận xét mẫu phân bổ theo Ngày, Tuần, Tháng, Năm, Tất cả) phục vụ kiểm thử và trình diễn hệ thống.
 * </p>
 */
@Controller
@RequestMapping("/admin/sample-data")
@PreAuthorize("hasRole('ADMIN')")
public class SampleDataAdminController {

    private final SampleDataService sampleDataService;
    @Autowired(required = false)
    private Environment environment;

    public SampleDataAdminController(SampleDataService sampleDataService) {
        this.sampleDataService = sampleDataService;
    }

    @PostMapping("/seed")
    public String seedSampleData(@RequestParam(required = false) String returnTo,
                                 RedirectAttributes redirectAttributes) {
        if (isProductionProfile()) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Chức năng nạp dữ liệu mẫu bị khóa trên môi trường Production.");
            return "redirect:" + resolveSafeRedirectTarget(returnTo);
        }
        try {
            int count = sampleDataService.seedSampleDocuments(true);
            if (count > 0) {
                redirectAttributes.addFlashAttribute("successMessage",
                        "Đã cập nhật dữ liệu xếp hạng mẫu (Ngày, Tuần, Tháng, Năm, Tất cả) cho " + count + " tài liệu!");
            } else {
                redirectAttributes.addFlashAttribute("infoMessage",
                        "Kho học liệu chưa có tài liệu công khai để tạo dữ liệu xếp hạng mẫu.");
            }
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Lỗi khi nạp tài liệu mẫu: " + e.getMessage());
        }
        return "redirect:" + resolveSafeRedirectTarget(returnTo);
    }

    @PostMapping(value = "/seed-json", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<Map<String, Object>> seedSampleDataJson() {
        Map<String, Object> body = new LinkedHashMap<>();
        if (isProductionProfile()) {
            body.put("status", HttpStatus.FORBIDDEN.value());
            body.put("message", "Chức năng nạp dữ liệu mẫu bị khóa trên môi trường Production.");
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .cacheControl(CacheControl.noStore())
                    .body(body);
        }
        try {
            int count = sampleDataService.seedSampleDocuments(true);
            body.put("seededCount", count);
            body.put("message", count > 0
                    ? "Đã cập nhật dữ liệu mẫu cho Ngày, Tuần, Tháng, Năm và Tất cả (" + count + " tài liệu)."
                    : "Chưa có tài liệu công khai để tạo dữ liệu mẫu.");
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(body);
        } catch (Exception e) {
            body.put("status", HttpStatus.INTERNAL_SERVER_ERROR.value());
            body.put("message", "Không thể tạo dữ liệu mẫu lúc này: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .cacheControl(CacheControl.noStore())
                    .body(body);
        }
    }

    private boolean isProductionProfile() {
        return environment != null && environment.acceptsProfiles(Profiles.of("prod", "production"));
    }

    private String resolveSafeRedirectTarget(String returnTo) {
        if (returnTo != null) {
            String trimmed = returnTo.trim();
            if (trimmed.startsWith("/") && !trimmed.startsWith("//") && !trimmed.contains("\\")) {
                return trimmed;
            }
        }
        return "/repository";
    }
}
