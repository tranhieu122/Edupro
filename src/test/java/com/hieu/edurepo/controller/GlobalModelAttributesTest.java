package com.hieu.edurepo.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ConcurrentModel;

/**
 * Kiểm thử bộ nạp thuộc tính mô hình toàn cục cho tầng hiển thị View (Global Model Attributes Test).
 * <p>
 * Đảm bảo mọi Controller Model và View template Thymeleaf đều tự động nhận được:
 * <ul>
 *   <li>Múi giờ chuẩn của ứng dụng theo quy định hệ thống (Việt Nam: {@code Asia/Ho_Chi_Minh}).</li>
 *   <li>Thời gian hệ thống được định dạng chính xác theo cấu hình người dùng.</li>
 *   <li>Đối tượng thời gian ZonedDateTime đầy đủ phục vụ logic tính toán thời gian thực trên giao diện.</li>
 * </ul>
 */
class GlobalModelAttributesTest {

    /**
     * Kiểm thử: Tự động bổ sung thời gian chuẩn múi giờ Việt Nam và chuỗi văn bản định dạng vào Model.
     * <ul>
     *   <li><b>Given:</b> Đồng hồ cố định thời gian tại 2026-09-12T03:45:00Z (UTC), múi giờ "Asia/Ho_Chi_Minh" (+07:00) và mẫu định dạng "dd/MM/yyyy HH:mm".</li>
     *   <li><b>When:</b> Gọi phương thức {@code addGlobalAttributes} nạp dữ liệu vào mô hình ConcurrentModel.</li>
     *   <li><b>Then:</b> Thuộc tính appZoneId là "Asia/Ho_Chi_Minh", chuỗi ngày giờ hiển thị là "12/09/2026 10:45" và currentDateTime phản ánh đúng múi giờ địa phương.</li>
     * </ul>
     */
    // Test Case: UT222
    @Test
    @DisplayName("Nạp thuộc tính múi giờ Việt Nam và thời gian định dạng vào Controller Model")
    void addsVietnamTimeAndConfiguredTextToEveryControllerModel() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-09-12T03:45:00Z"), ZoneOffset.UTC);
        GlobalModelAttributes attributes = new GlobalModelAttributes(
                fixedClock, "Asia/Ho_Chi_Minh", "dd/MM/yyyy HH:mm");
        ConcurrentModel model = new ConcurrentModel();

        attributes.addGlobalAttributes(model);

        assertThat(model.getAttribute("appZoneId")).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(model.getAttribute("currentDateTimeText")).isEqualTo("12/09/2026 10:45");
        assertThat(Objects.requireNonNull(model.getAttribute("currentDateTime"),
                        "Global model must expose currentDateTime").toString())
                .contains("2026-09-12T10:45+07:00[Asia/Ho_Chi_Minh]");
    }
}
