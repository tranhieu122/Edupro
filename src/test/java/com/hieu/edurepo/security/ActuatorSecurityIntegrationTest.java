package com.hieu.edurepo.security;

import com.hieu.edurepo.observability.RequestCorrelationFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Kiểm thử an ninh phân quyền các cổng giám sát Spring Boot Actuator & Prometheus (Actuator Security Integration Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li><b>Bảo vệ thông tin hạ tầng:</b> Endpoint {@code /actuator/health} công khai chỉ hiển thị trạng thái tối giản (UP),
 *       không để lộ thông tin chi tiết về cơ sở dữ liệu, dung lượng ổ đĩa hay chuỗi JDBC kết nối.</li>
 *   <li><b>Truy vết Request ID (Tracing):</b> Tự động tạo mã UUID cho Header {@code X-Request-Id} do server kiểm soát,
 *       loại bỏ header giả mạo từ phía client.</li>
 *   <li><b>Phân quyền truy cập Actuator:</b> Khách và người dùng thường (USER) bị chặn hoàn toàn khi truy cập {@code /actuator/prometheus},
 *       chỉ tài khoản quản trị viên (ROLE_ADMIN) mới có quyền thu thập metrics giám sát.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "management.endpoints.web.exposure.include=health,info,prometheus",
        "management.prometheus.metrics.export.enabled=true",
        "management.endpoint.health.show-details=when-authorized",
        "management.endpoint.health.show-components=when-authorized",
        "management.endpoint.health.roles=ADMIN",
        "management.endpoint.health.probes.enabled=true",
        "management.endpoint.health.group.liveness.include=livenessState",
        "management.endpoint.health.group.liveness.show-details=never",
        "management.endpoint.health.group.liveness.show-components=never",
        "management.endpoint.health.group.readiness.include=readinessState,db,diskSpace",
        "management.endpoint.health.group.readiness.show-details=never",
        "management.endpoint.health.group.readiness.show-components=never"
})
@AutoConfigureMockMvc
@AutoConfigureObservability
class ActuatorSecurityIntegrationTest {

    @Autowired MockMvc mvc;

    /**
     * Kiểm thử endpoint sức khỏe /actuator/health ở chế độ công khai:
     * <ul>
     *   <li><b>Given:</b> Request từ client ẩn danh đính kèm header X-Request-Id giả mạo "client-controlled".</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /actuator/health}, {@code /actuator/health/liveness}, {@code /actuator/health/readiness}.</li>
     *   <li><b>Then:</b> Trả về HTTP 200 với trạng thái UP, không để lộ chi tiết database,
     *       và header X-Request-Id được server ghi đè bằng một chuỗi UUID chuẩn.</li>
     * </ul>
     */
    // Test Case: IT62
    @Test
    @DisplayName("Endpoint /actuator/health công khai chỉ hiển thị trạng thái tối giản và gán UUID Request-Id an toàn")
    void publicHealthIsMinimalAndGetsServerGeneratedRequestId() throws Exception {
        mvc.perform(get("/actuator/health").header(RequestCorrelationFilter.HEADER, "client-controlled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").exists())
                .andExpect(jsonPath("$.components").doesNotExist())
                .andExpect(jsonPath("$.details").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("jdbc:"))))
                .andExpect(header().string(RequestCorrelationFilter.HEADER,
                        matchesPattern("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")))
                .andExpect(header().string(RequestCorrelationFilter.HEADER,
                        org.hamcrest.Matchers.not("client-controlled")));

        for (String probe : new String[]{"/actuator/health/liveness", "/actuator/health/readiness"}) {
            mvc.perform(get(probe))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").exists())
                    .andExpect(jsonPath("$.components").doesNotExist())
                    .andExpect(jsonPath("$.details").doesNotExist());
        }
    }

    /**
     * Kiểm thử khách vãng lai (chưa đăng nhập) bị chặn khi truy cập Prometheus và DB health:
     * <ul>
     *   <li><b>Given:</b> Khách chưa xác thực danh tính.</li>
     *   <li><b>When:</b> Truy cập {@code /actuator/prometheus} hoặc {@code /actuator/health/db}.</li>
     *   <li><b>Then:</b> Bị chuyển hướng Redirect 3xx về trang đăng nhập login.</li>
     * </ul>
     */
    // Test Case: IT62
    @Test
    @DisplayName("Người dùng chưa đăng nhập bị chuyển hướng khi truy cập các cổng giám sát Prometheus/DB Health")
    void anonymousCannotAccessManagementEndpoints() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/actuator/health/db"))
                .andExpect(status().is3xxRedirection());
    }

    /**
     * Kiểm thử người dùng thông thường (ROLE_USER) bị từ chối truy cập Prometheus metrics:
     * <ul>
     *   <li><b>Given:</b> Người dùng đăng nhập có vai trò {@code ROLE_USER}.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /actuator/prometheus}.</li>
     *   <li><b>Then:</b> Nhận phản hồi HTTP 403 Forbidden.</li>
     * </ul>
     */
    // Test Case: IT62
    @Test
    @DisplayName("Người dùng thường (ROLE_USER) bị từ chối 403 Forbidden khi truy cập /actuator/prometheus")
    @WithMockUser(roles = "USER")
    void regularUserCannotAccessManagementEndpoints() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isForbidden());
    }

    /**
     * Kiểm thử quản trị viên (ROLE_ADMIN) truy cập thành công Prometheus metrics:
     * <ul>
     *   <li><b>Given:</b> Quản trị viên đăng nhập có vai trò {@code ROLE_ADMIN}.</li>
     *   <li><b>When:</b> Gửi request GET tới {@code /actuator/prometheus}.</li>
     *   <li><b>Then:</b> Nhận phản hồi HTTP 200 OK cùng dữ liệu metrics định dạng Prometheus.</li>
     * </ul>
     */
    // Test Case: IT62
    @Test
    @DisplayName("Quản trị viên (ROLE_ADMIN) truy cập thành công endpoint /actuator/prometheus (200 OK)")
    @WithMockUser(roles = "ADMIN")
    void adminCanAccessExposedManagementEndpoints() throws Exception {
        mvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk());
    }
}
