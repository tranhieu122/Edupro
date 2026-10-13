package com.hieu.edurepo.observability;

import com.hieu.edurepo.enums.OtpPurpose;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử thu thập chỉ số vận hành Micrometer & Prometheus (Operational Metrics Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Kiểm tra các thẻ đo lường (tags) có tập giá trị hữu hạn, an toàn và có kiểm soát.</li>
 *   <li><b>Bảo vệ dữ liệu nhạy cảm (PII Protection):</b> Tuyệt đối không để lộ email, mã OTP, session id hay tên người dùng vào các tag của metric.</li>
 *   <li>Đảm bảo các bộ đếm đo lường lỗi SMTP Timeout được ghi nhận chính xác vào MeterRegistry.</li>
 * </ul>
 */
class OperationalMetricsTest {

    /**
     * Kiểm thử chỉ số đo lường OTP và SMTP chỉ chứa các tag vận hành an toàn:
     * <ul>
     *   <li><b>Given:</b> Bộ đo {@link OperationalMetrics} gắn với {@link SimpleMeterRegistry}.</li>
     *   <li><b>When:</b> Phát sinh các sự kiện: cấp phát OTP, lỗi gửi mail timeout và hủy bỏ OTP.</li>
     *   <li><b>Then:</b> Đếm đúng 1 lỗi timeout SMTP, các thẻ tag chỉ thuộc tập cho phép ('purpose', 'result', 'failure_type', 'reason')
     *       và không chứa bất kỳ chuỗi nhạy cảm nào liên quan đến email hoặc mã OTP.</li>
     * </ul>
     */
    // Test Case: UT24
    @Test
    @DisplayName("Chỉ số vận hành OTP và SMTP chỉ chứa các thẻ tag hữu hạn, không lộ PII nhạy cảm")
    void otpMetricsContainOnlyFiniteOperationalTags() {
        var registry = new SimpleMeterRegistry();
        var metrics = new OperationalMetrics(registry);

        metrics.otpIssued(OtpPurpose.REGISTER);
        metrics.otpEmail(OtpPurpose.REGISTER, "FAILED",
                OperationalMetrics.MailFailureType.TIMEOUT, Duration.ofMillis(25));
        metrics.otpRevoked(OtpPurpose.REGISTER);

        // Kiểm tra bộ đếm timeout tăng lên 1.0
        assertEquals(1.0, registry.get("edurepo.smtp.timeouts").counter().count(),
                "Bộ đếm lỗi timeout SMTP phải bằng 1");

        // Kiểm tra tập thẻ tag hợp lệ
        Set<String> allowedKeys = Set.of("purpose", "result", "failure_type", "reason");
        assertTrue(registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().startsWith("edurepo.otp")
                        || meter.getId().getName().startsWith("edurepo.smtp"))
                .flatMap(meter -> meter.getId().getTags().stream())
                .allMatch(tag -> allowedKeys.contains(tag.getKey())),
                "Tất cả các tag phải thuộc danh sách cho phép");

        // Khẳng định không có thông tin email, otp hay username trong giá trị tag
        assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
                .noneMatch(tag -> tag.getValue().contains("@") || tag.getKey().matches(".*(email|otp|session|user).*")),
                "Không được chứa thông tin PII cá nhân trong tag metrics");
    }
}
