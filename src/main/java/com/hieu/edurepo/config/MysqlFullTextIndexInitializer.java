package com.hieu.edurepo.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.Locale;

/**
 * Đảm bảo chỉ mục MySQL FULLTEXT {@code ft_documents_search} tồn tại trên bảng {@code documents}
 * khi chạy trên MySQL 8 (tự động bỏ qua trên H2 trong môi trường unit/integration test).
 */
@Component
public class MysqlFullTextIndexInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MysqlFullTextIndexInitializer.class);
    public static final String FULLTEXT_INDEX_NAME = "ft_documents_search";

    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private volatile boolean fullTextAvailable = false;

    public MysqlFullTextIndexInitializer(DataSource dataSource, JdbcTemplate jdbcTemplate) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean isFullTextAvailable() {
        return fullTextAvailable;
    }

    @Override
    public void run(ApplicationArguments args) {
        try (Connection conn = dataSource.getConnection()) {
            String product = conn.getMetaData().getDatabaseProductName();
            if (product == null || !product.toLowerCase(Locale.ROOT).contains("mysql")) {
                return;
            }
            Integer existing = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.statistics "
                            + "WHERE table_schema = DATABASE() AND table_name = 'documents' AND index_name = ?",
                    Integer.class,
                    FULLTEXT_INDEX_NAME
            );
            if (existing == null || existing == 0) {
                log.info("Creating MySQL FULLTEXT index {} on documents(title, description, summary, keywords, author_name)...",
                        FULLTEXT_INDEX_NAME);
                jdbcTemplate.execute(
                        "ALTER TABLE documents ADD FULLTEXT INDEX " + FULLTEXT_INDEX_NAME
                                + " (title, description, summary, keywords, author_name)");
                log.info("Created MySQL FULLTEXT index {}.", FULLTEXT_INDEX_NAME);
            }
            fullTextAvailable = true;
        } catch (Exception ex) {
            fullTextAvailable = false;
            log.warn("Could not initialize MySQL FULLTEXT index (falling back to JPQL search): {}", ex.getMessage());
        }
    }
}
