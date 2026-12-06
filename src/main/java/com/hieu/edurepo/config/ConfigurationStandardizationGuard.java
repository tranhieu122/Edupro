package com.hieu.edurepo.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Kiểm tra chuẩn hóa biến môi trường khi khởi động:
 * cảnh báo rõ ràng nếu môi trường vẫn đang dùng biến cũ {@code OPENAI_WEB_SEARCH_MODEL}
 * thay vì biến chuẩn {@code WEB_SEARCH_MODEL} (vẫn giữ tương thích ngược).
 */
@Component
public class ConfigurationStandardizationGuard implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ConfigurationStandardizationGuard.class);

    private final Environment environment;

    public ConfigurationStandardizationGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        String canonical = environment.getProperty("WEB_SEARCH_MODEL");
        String legacy = environment.getProperty("OPENAI_WEB_SEARCH_MODEL");
        if ((canonical == null || canonical.isBlank()) && legacy != null && !legacy.isBlank()) {
            log.warn("Biến môi trường OPENAI_WEB_SEARCH_MODEL đã lỗi thời (deprecated). "
                    + "Vui lòng chuyển sang WEB_SEARCH_MODEL để đồng bộ giữa Web Search và AI Cache.");
        }
    }
}
