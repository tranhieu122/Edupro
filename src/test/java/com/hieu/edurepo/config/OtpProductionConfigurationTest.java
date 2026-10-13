package com.hieu.edurepo.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Kiểm thử tính hợp lệ và cơ chế dừng sớm (Fail-Fast) của cấu hình băm mã OTP
 * trên môi trường Production (OTP Production Configuration Test).
 * <p>
 * Đảm bảo các nguyên tắc an ninh bảo mật cấp độ doanh nghiệp:
 * <ul>
 * <li>Cơ chế Fail-Fast: Ngăn chặn hoàn toàn việc khởi động ứng dụng nếu thiếu
 * khóa bí mật hạt tiêu (Pepper) trên môi trường Production.</li>
 * <li>Kiểm tra độ phức tạp của khóa: Khóa Pepper dùng để gia cố băm OTP bắt
 * buộc phải đạt độ dài tối thiểu từ 32 ký tự trở lên.</li>
 * <li>Chấp thuận khóa bí mật mạnh: Khóa có độ phức tạp cao được nạp thành công
 * vào hệ thống.</li>
 * </ul>
 */
class OtpProductionConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(OtpProductionConfiguration.class)
            .withPropertyValues("spring.profiles.active=prod");

    /**
     * Kiểm thử: Dừng khởi động ứng dụng ngay lập tức (Fail-Fast) khi thiếu khóa bí
     * mật Pepper trên Production.
     * <ul>
     * <li><b>Given:</b> Môi trường Production đang kích hoạt nhưng thuộc tính
     * {@code app.auth.otp.pepper} bị để trống.</li>
     * <li><b>When:</b> Spring Boot khởi động nạp cấu hình
     * {@code OtpProductionConfiguration}.</li>
     * <li><b>Then:</b> Khởi động thất bại với căn nguyên lỗi là
     * {@code IllegalStateException} chứa thông điệp "Production requires
     * OTP_HASH_PEPPER".</li>
     * </ul>
     */
    // Test Case: UT66
    @Test
    @DisplayName("Dừng khởi động ngay lập tức (Fail-Fast) khi thiếu khóa bí mật Pepper trên Production")
    void productionFailsFastWhenPepperIsMissing() {
        context.withPropertyValues("app.auth.otp.pepper=").run(result -> {
            assertThat(result).hasFailed();
            assertThat(result.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("Production requires OTP_HASH_PEPPER");
        });
    }

    /**
     * Kiểm thử: Chấp thuận và khởi động thành công khi khóa Pepper đạt chuẩn độ dài
     * bảo mật từ 32 ký tự trở lên.
     * <ul>
     * <li><b>Given:</b> Khóa Pepper có độ dài 32 ký tự hex hợp lệ.</li>
     * <li><b>When:</b> Khởi chạy nạp cấu hình bean.</li>
     * <li><b>Then:</b> Context nạp thành công mà không phát sinh bất kỳ ngoại lệ
     * nào.</li>
     * </ul>
     */
    // Test Case: UT66
    @Test
    @DisplayName("Chấp thuận và khởi động thành công khi khóa Pepper đạt chuẩn bảo mật từ 32 ký tự")
    void productionAcceptsStrongPepper() {
        context.withPropertyValues("app.auth.otp.pepper=0123456789abcdef0123456789abcdef")
                .run(result -> assertThat(result).hasNotFailed());
    }

    /**
     * Kiểm thử: Từ chối khởi động khi khóa bí mật Pepper quá ngắn (dưới 32 ký tự).
     * <ul>
     * <li><b>Given:</b> Cấu hình cung cấp chuỗi Pepper ngắn không an toàn (ví dụ:
     * "too-short").</li>
     * <li><b>When:</b> Khởi chạy nạp cấu hình bean trên môi trường Production.</li>
     * <li><b>Then:</b> Dừng khởi động và thông báo lỗi rõ ràng yêu cầu Pepper phải
     * đạt ít nhất 32 ký tự.</li>
     * </ul>
     */
    // Test Case: UT64
    @Test
    @DisplayName("Từ chối khởi động khi khóa Pepper không đạt độ dài tối thiểu 32 ký tự")
    void productionRejectsShortPepper() {
        context.withPropertyValues("app.auth.otp.pepper=too-short")
                .run(result -> assertThat(result).hasFailed()
                        .getFailure().hasStackTraceContaining("at least 32 characters"));
    }
}
