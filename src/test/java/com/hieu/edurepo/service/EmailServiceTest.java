package com.hieu.edurepo.service;

import com.hieu.edurepo.enums.OtpPurpose;
import com.hieu.edurepo.observability.OperationalMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import java.net.SocketTimeoutException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Kiểm thử dịch vụ gửi email xác thực OTP (Email Service Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Đánh giá khả năng xử lý lỗi mất kết nối máy chủ gửi thư (SMTP SocketTimeoutException / MailSendException).</li>
 *   <li>Đảm bảo hệ thống ghi nhận chỉ số Metric đếm số lần Timeout phục vụ giám sát vận hành.</li>
 *   <li>Bảo mật dữ liệu nhạy cảm: Tuyệt đối không để lộ địa chỉ email, mã OTP hoặc mật khẩu SMTP trong các thẻ tag của Metric.</li>
 * </ul>
 */
class EmailServiceTest {

    /**
     * Kiểm thử ghi nhận lỗi Timeout gửi thư SMTP và bảo mật các trường thông tin nhạy cảm trong Metric:
     * <ul>
     *   <li><b>Given:</b> JavaMailSender giả lập ném ngoại lệ {@link SocketTimeoutException} khi gửi email chứa mã OTP.</li>
     *   <li><b>When:</b> Gọi phương thức {@code service.sendOtp("person@example.test", "123456", OtpPurpose.PASSWORD_RESET)}.</li>
     *   <li><b>Then:</b> Trả về {@code false}, tăng chỉ số đếm {@code edurepo.smtp.timeouts} và không chứa email, mã OTP hay mật khẩu trong các tag.</li>
     * </ul>
     */
    // Test Case: IT77
    @Test
    @DisplayName("SMTP Timeout: Ghi nhận chỉ số Metric lỗi kết nối và che giấu thông tin nhạy cảm (Email, OTP, Secret)")
    void smtpTimeoutIsMeasuredWithoutSensitiveMetricTags() {
        JavaMailSender sender = mock(JavaMailSender.class);
        @SuppressWarnings("unchecked") ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        doThrow(new MailSendException("provider unavailable", new SocketTimeoutException("timed out")))
                .when(sender).send(any(SimpleMailMessage.class));
        var registry = new SimpleMeterRegistry();
        var service = new EmailService(provider, "mailer@example.test", "secret", true,
                new OperationalMetrics(registry), 10);

        assertFalse(service.sendOtp("person@example.test", "123456", OtpPurpose.PASSWORD_RESET));

        assertTrue(registry.get("edurepo.smtp.timeouts").counter().count() > 0);
        assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
                .noneMatch(tag -> tag.getValue().contains("person@example.test")
                        || tag.getValue().contains("123456") || tag.getValue().contains("secret")));
    }
}
