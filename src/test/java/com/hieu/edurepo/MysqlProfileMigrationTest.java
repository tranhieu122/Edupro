package com.hieu.edurepo;

import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.file.Path;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử di chuyển cơ sở dữ liệu với Flyway và tính bền vững trên phiên bản MySQL thực tế (MySQL & Flyway Migration Test).
 * <p>
 * Sử dụng Testcontainers để chạy kiểm thử với container MySQL 8.4 cô lập hoàn toàn:
 * <ul>
 *   <li>Di chuyển tuần tự các phiên bản schema (Flyway Migration từ V1 đến V8).</li>
 *   <li>Bảo toàn dữ liệu cũ (V3 Data Retention): Chuyển đổi an toàn cột {@code action} trong bảng {@code approval_history} từ kiểu enum cũ sang kiểu varchar linh hoạt mà không làm mất mát dữ liệu hiện có.</li>
 *   <li>Kiểm tra chu kỳ sống của ứng dụng thực tế: Cập nhật hồ sơ, lưu ảnh đại diện, khởi động lại Spring context, và thực hiện xóa tài khoản an toàn trên MySQL.</li>
 * </ul>
 */
@Testcontainers(disabledWithoutDocker = true)
class MysqlProfileMigrationTest {

    @Container
    @SuppressWarnings("resource") // Testcontainers owns and closes this JUnit-managed container.
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4")
            .withDatabaseName("edurepo_profile_test")
            .withUsername("edurepo_test")
            .withPassword("edurepo_test");

    /**
     * Kiểm thử: Di chuyển dữ liệu V3 không mất mát và duy trì hồ sơ, ảnh đại diện, xóa tài khoản qua các lần khởi động lại trên MySQL.
     * <ul>
     *   <li><b>Given:</b> Container MySQL 8.4 thực tế. Chạy Flyway migrate đến target V3, chèn dữ liệu cũ (tài khoản V3, tài liệu V3 và bảng approval_history kiểu enum cũ).</li>
     *   <li><b>When:</b>
     *     <ol>
     *       <li>Chạy Flyway migrate toàn bộ các migration còn lại (V4 - V8).</li>
     *       <li>Khởi chạy Spring context lần 1: cập nhật thông tin hồ sơ và upload ảnh đại diện.</li>
     *       <li>Khởi chạy Spring context lần 2: xác minh avatar tồn tại và thực hiện xóa tài khoản.</li>
     *       <li>Khởi chạy Spring context lần 3: xác minh tài khoản đã được làm sạch và tài liệu cũ vẫn được bảo tồn.</li>
     *     </ol>
     *   </li>
     *   <li><b>Then:</b> Cột action được nâng cấp thành kiểu varchar thành công; dữ liệu cũ được giữ nguyên; avatar và hồ sơ được lưu trữ kiên cố; quy trình xóa tài khoản an toàn trên MySQL.</li>
     * </ul>
     */
    // Test Case: IT02, IT176
    @Test
    @DisplayName("Di chuyển dữ liệu Flyway an toàn không mất mát và duy trì tính toàn vẹn trên MySQL thực tế")
    void migratesV3DataWithoutLossAndPersistsProfileAndDeletionAcrossRestart() throws Exception {
        String baseUrl = MYSQL.getJdbcUrl();
        String url = baseUrl + (baseUrl.contains("?") ? "&" : "?") + "serverTimezone=Asia/Ho_Chi_Minh";
        Flyway.configure().dataSource(url, MYSQL.getUsername(), MYSQL.getPassword()).target("3").load().migrate();
        String hash = new BCryptPasswordEncoder().encode("Password123");
        try (var connection = DriverManager.getConnection(url, MYSQL.getUsername(), MYSQL.getPassword())) {
            try (var statement = connection.prepareStatement("insert into users(id, username, email, full_name, password, enabled) values(1, 'migration@example.test', 'migration@example.test', 'Existing V3 account', ?, true)")) {
                statement.setString(1, hash); statement.executeUpdate();
            }
            connection.createStatement().executeUpdate("insert into documents(id,title,status,created_by,created_at,updated_at) values(1,'Existing V3 document','PUBLISHED',1,NOW(),NOW())");
            // Mô phỏng database cũ do Hibernate tạo: action là ENUM và chưa biết START_REVIEW.
            connection.createStatement().executeUpdate("alter table approval_history modify column action enum('SUBMITTED','RESUBMITTED','APPROVED','REJECTED','REVISION_REQUESTED','PUBLISHED','ARCHIVED') not null");
        }
        Flyway.configure().dataSource(url, MYSQL.getUsername(), MYSQL.getPassword()).load().migrate();
        try (var connection = DriverManager.getConnection(url, MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.prepareStatement("select data_type from information_schema.columns where table_schema = database() and table_name = 'approval_history' and column_name = 'action'");
             var result = statement.executeQuery()) {
            assertTrue(result.next());
            assertEquals("varchar", result.getString(1));
        }
        String uploads = Path.of("target/mysql-profile-uploads").toAbsolutePath().toString();
        String[] args = {"--spring.datasource.url=" + url, "--spring.datasource.username=" + MYSQL.getUsername(),
                "--spring.datasource.password=" + MYSQL.getPassword(),
                "--spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver", "--spring.jpa.hibernate.ddl-auto=validate",
                "--spring.flyway.enabled=true", "--server.port=0", "--app.upload.dir=" + uploads,
                "--app.admin.email=", "--app.admin.password=", "--app.user.email=", "--app.user.password=", "--debug=false"};
        String avatar;
        try (var first = new SpringApplicationBuilder(EduRepoApplication.class).run(args)) {
            var profiles = first.getBean(ProfileService.class);
            assertEquals("Existing V3 account", profiles.get(1L).fullName());
            assertEquals("Existing V3 document", first.getBean(DocumentRepository.class).findById(1L).orElseThrow().getTitle());
            var form = profiles.get(1L).form(); form.setFullName("MySQL profile"); form.setBio("Persistent profile"); profiles.update(1L, form);
            var png = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(10,10,java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
            profiles.uploadAvatar(1L, new MockMultipartFile("avatar", "face.png", "image/png", png.toByteArray()));
            avatar = profiles.get(1L).avatarRevision();
        }
        try (var second = new SpringApplicationBuilder(EduRepoApplication.class).run(args)) {
            var profiles = second.getBean(ProfileService.class);
            assertEquals("MySQL profile", profiles.get(1L).fullName()); assertEquals(avatar, profiles.get(1L).avatarRevision());
            try (var image = second.getBean(AvatarStorageService.class).load(1L, avatar).getInputStream()) {
                assertNotNull(javax.imageio.ImageIO.read(image));
            }
            profiles.deleteAccount(1L, "Password123", "XÓA TÀI KHOẢN", true);
            assertEquals("Tài khoản đã xóa", second.getBean(DocumentRepository.class).findById(1L).orElseThrow().getCreatedBy().getFullName());
        }
        try (var third = new SpringApplicationBuilder(EduRepoApplication.class).run(args)) {
            assertTrue(third.getBean(UserRepository.class).findByEmailIgnoreCase("migration@example.test").isEmpty());
            assertNotNull(third.getBean(UserRepository.class).findById(1L).orElseThrow().getDeletedAt());
            assertTrue(third.getBean(DocumentRepository.class).existsById(1L));
        }
    }
}
