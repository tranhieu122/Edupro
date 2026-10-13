package com.hieu.edurepo.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.test.context.support.TestPropertySourceUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kiểm thử ánh xạ cấu hình bảo mật và tối ưu hóa hệ thống trên môi trường Production (Production Properties Binding Test).
 * <p>
 * Đảm bảo:
 * <ul>
 *   <li>Chính sách Cookie an toàn trên Production: {@code Secure=true}, {@code HttpOnly=true}, {@code SameSite=Lax}.</li>
 *   <li>Giới hạn thời gian sống của phiên (Session Timeout) là 30 phút và cơ chế tắt máy chủ mềm (Graceful Shutdown).</li>
 *   <li>Cấu hình mạng chống treo I/O: Các ngưỡng timeout cho SMTP (kết nối, đọc, ghi) đều đặt 5 giây.</li>
 *   <li>Cấu hình tối ưu hồ kết nối CSDL HikariCP (Connection Pool) và xác thực schema nghiêm ngặt ({@code ddl-auto=validate}).</li>
 *   <li>Phân biệt môi trường Development: Cho phép chạy cookie HTTP (không bắt buộc cờ Secure) để lập trình viên kiểm thử thuận tiện.</li>
 * </ul>
 */
class ProductionPropertiesBindingTest {

    /**
     * Kiểm thử: Toàn bộ các cấu hình gia cố bảo mật và tài nguyên trên môi trường Production được nạp chính xác.
     * <ul>
     *   <li><b>Given:</b> File cấu hình cơ sở {@code application.properties} kết hợp file ghi đè {@code application-prod.properties}.</li>
     *   <li><b>When:</b> ApplicationContextRunner khởi tạo môi trường và ánh xạ thuộc tính qua Binder.</li>
     *   <li><b>Then:</b> Cookie an toàn (secure, http-only, same-site), timeouts mạng, Hikari pool size, Flyway và Hibernate validate đều đạt chuẩn bảo mật production.</li>
     * </ul>
     */
    // Test Case: IT73
    @Test
    @DisplayName("Toàn bộ các cấu hình gia cố bảo mật và hồ kết nối trên Production được nạp chính xác")
    void productionHardeningPropertiesAreBound() {
        new ApplicationContextRunner()
                .withInitializer(context -> TestPropertySourceUtils.addPropertiesFilesToEnvironment(context,
                        "file:src/main/resources/application.properties",
                        "file:src/main/resources/application-prod.properties"))
                .run(context -> {
                    Binder binder = Binder.get(context.getEnvironment());
                    assertThat(binder.bind("server.servlet.session.cookie.secure", Boolean.class).orElse(false)).isTrue();
                    assertThat(binder.bind("server.servlet.session.cookie.http-only", Boolean.class).orElse(false)).isTrue();
                    assertThat(binder.bind("server.servlet.session.cookie.same-site", String.class).orElse("")).isEqualTo("lax");
                    assertThat(binder.bind("server.servlet.session.timeout", Duration.class).orElseThrow(AssertionError::new))
                            .isEqualTo(Duration.ofMinutes(30));
                    assertThat(binder.bind("spring.mail.properties.mail.smtp.connectiontimeout", Integer.class).orElseThrow(AssertionError::new))
                            .isEqualTo(5000);
                    assertThat(binder.bind("spring.mail.properties.mail.smtp.timeout", Integer.class).orElseThrow(AssertionError::new))
                            .isEqualTo(5000);
                    assertThat(binder.bind("spring.mail.properties.mail.smtp.writetimeout", Integer.class).orElseThrow(AssertionError::new))
                            .isEqualTo(5000);
                    assertThat(binder.bind("server.shutdown", String.class).orElse("")).isEqualTo("graceful");
                    assertThat(binder.bind("server.forward-headers-strategy", String.class).orElse("")).isEqualTo("framework");
                    assertThat(binder.bind("spring.datasource.hikari.connection-timeout", Integer.class).orElse(0))
                            .isEqualTo(5000);
                    assertThat(binder.bind("spring.datasource.hikari.maximum-pool-size", Integer.class).orElse(0))
                            .isEqualTo(10);
                    assertThat(binder.bind("spring.datasource.hikari.minimum-idle", Integer.class).orElse(0))
                            .isEqualTo(2);
                    assertThat(binder.bind("spring.flyway.baseline-on-migrate", Boolean.class).orElse(true)).isFalse();
                    assertThat(binder.bind("spring.jpa.hibernate.ddl-auto", String.class).orElse("")).isEqualTo("validate");
                });
    }

    /**
     * Kiểm thử: Môi trường phát triển Development cho phép cookie không có cờ Secure để chạy qua giao thức HTTP.
     * <ul>
     *   <li><b>Given:</b> Chỉ sử dụng file cấu hình phát triển mặc định {@code application.properties}.</li>
     *   <li><b>When:</b> Đọc thuộc tính cookie secure trong môi trường.</li>
     *   <li><b>Then:</b> Thuộc tính trả về false để hỗ trợ lập trình viên kiểm thử trên localhost/HTTP.</li>
     * </ul>
     */
    // Test Case: IT73
    @Test
    @DisplayName("Môi trường phát triển cho phép chạy cookie không yêu cầu cờ Secure qua HTTP")
    void developmentDoesNotRequireSecureCookieOverHttp() {
        new ApplicationContextRunner()
                .withInitializer(context -> TestPropertySourceUtils.addPropertiesFilesToEnvironment(context,
                        "file:src/main/resources/application.properties"))
                .run(context -> assertThat(Binder.get(context.getEnvironment())
                        .bind("server.servlet.session.cookie.secure", Boolean.class).orElse(true)).isFalse());
    }
}
