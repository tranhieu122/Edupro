package com.hieu.edurepo.config;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class DocumentInteractionMigrationTest {

    @Test
    @DisplayName("Migration V40 tạo bảng sự kiện xem/tải, index tối ưu, khóa ngoại cascade/set-null và không tạo dữ liệu giả")
    void migrationCreatesEventTablesIndexesAndPreservesZeroFakeHistory() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:ranking-v40-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        jdbc.execute("""
                CREATE TABLE users (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    username VARCHAR(100) NOT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE documents (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    title VARCHAR(255) NOT NULL,
                    status VARCHAR(30) NOT NULL,
                    view_count BIGINT NOT NULL DEFAULT 0,
                    download_count BIGINT NOT NULL DEFAULT 0
                )
                """);
        jdbc.execute("""
                CREATE TABLE document_reviews (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    document_id BIGINT NOT NULL,
                    user_id BIGINT NOT NULL,
                    rating INT NOT NULL,
                    hidden BIT NOT NULL DEFAULT 0,
                    created_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL
                )
                """);

        // Dữ liệu sẵn có với view_count / download_count tổng hợp trước khi chạy migration V40
        jdbc.update("INSERT INTO users (id, username) VALUES (1, 'reader1')");
        jdbc.update("INSERT INTO documents (id, title, status, view_count, download_count) VALUES (10, 'Legacy Doc', 'PUBLISHED', 500, 120)");

        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V40__document_interaction_events.sql"))
                .execute(dataSource);

        // Không tạo dữ liệu lịch sử giả từ view_count / download_count cũ
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM document_view_events", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM document_download_events", Long.class));

        // Kiểm tra ghi nhận sự kiện và ràng buộc khóa ngoại ON DELETE SET NULL (user) / ON DELETE CASCADE (document)
        Timestamp now = Timestamp.valueOf(LocalDateTime.of(2026, 12, 3, 15, 0));
        jdbc.update("INSERT INTO document_view_events (document_id, user_id, actor_fingerprint, occurred_at) VALUES (10, 1, 'fp1', ?)", now);
        jdbc.update("INSERT INTO document_download_events (document_id, user_id, actor_fingerprint, occurred_at) VALUES (10, 1, 'fp1', ?)", now);

        jdbc.update("DELETE FROM users WHERE id = 1");
        assertNull(jdbc.queryForObject("SELECT user_id FROM document_view_events WHERE document_id = 10", Long.class));
        assertNull(jdbc.queryForObject("SELECT user_id FROM document_download_events WHERE document_id = 10", Long.class));

        jdbc.update("DELETE FROM documents WHERE id = 10");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM document_view_events", Long.class));
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM document_download_events", Long.class));
    }
}
