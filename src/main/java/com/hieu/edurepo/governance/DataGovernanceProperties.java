package com.hieu.edurepo.governance;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Data Lifecycle & Retention Policy Configuration (Phase 17).
 * autoPurgeEnabled defaults to FALSE so no scheduled job silently deletes user data without explicit opt-in.
 */
@Component
@ConfigurationProperties(prefix = "edurepo.governance.retention")
public class DataGovernanceProperties {

    private boolean autoPurgeEnabled = false;
    private int conversationDays = 365;
    private int aiMemoryDefaultDays = 365;
    private int aiCacheMaxDays = 90;
    private int moderationLogDays = 365;
    private int securityAuditLogDays = 730;
    private int analyticsEventDays = 365;
    private int backupRetentionDays = 30;
    private boolean trainExternalModelsOnPrivateData = false;

    public Map<String, Object> toPolicyView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("autoPurgeEnabled", autoPurgeEnabled);
        m.put("trainExternalModelsOnPrivateData", trainExternalModelsOnPrivateData);
        m.put("retentionDays", Map.of(
                "conversations", conversationDays,
                "aiMemoryDefault", aiMemoryDefaultDays,
                "aiCacheMax", aiCacheMaxDays,
                "moderationLogs", moderationLogDays,
                "securityAuditLogs", securityAuditLogDays,
                "analyticsEvents", analyticsEventDays,
                "backups", backupRetentionDays
        ));
        m.put("guarantees", java.util.List.of(
                "Không tự động xóa dữ liệu người dùng thực tế khi chưa bật chính sách rõ ràng.",
                "Không sử dụng dữ liệu riêng tư để huấn luyện mô hình bên ngoài.",
                "Mọi thao tác xóa bộ nhớ AI đều xóa đồng bộ mục ghi nhớ, tóm tắt và chỉ mục cá nhân."
        ));
        return m;
    }

    public boolean isAutoPurgeEnabled() { return autoPurgeEnabled; }
    public void setAutoPurgeEnabled(boolean autoPurgeEnabled) { this.autoPurgeEnabled = autoPurgeEnabled; }

    public int getConversationDays() { return conversationDays; }
    public void setConversationDays(int conversationDays) { this.conversationDays = conversationDays; }

    public int getAiMemoryDefaultDays() { return aiMemoryDefaultDays; }
    public void setAiMemoryDefaultDays(int aiMemoryDefaultDays) { this.aiMemoryDefaultDays = aiMemoryDefaultDays; }

    public int getAiCacheMaxDays() { return aiCacheMaxDays; }
    public void setAiCacheMaxDays(int aiCacheMaxDays) { this.aiCacheMaxDays = aiCacheMaxDays; }

    public int getModerationLogDays() { return moderationLogDays; }
    public void setModerationLogDays(int moderationLogDays) { this.moderationLogDays = moderationLogDays; }

    public int getSecurityAuditLogDays() { return securityAuditLogDays; }
    public void setSecurityAuditLogDays(int securityAuditLogDays) { this.securityAuditLogDays = securityAuditLogDays; }

    public int getAnalyticsEventDays() { return analyticsEventDays; }
    public void setAnalyticsEventDays(int analyticsEventDays) { this.analyticsEventDays = analyticsEventDays; }

    public int getBackupRetentionDays() { return backupRetentionDays; }
    public void setBackupRetentionDays(int backupRetentionDays) { this.backupRetentionDays = backupRetentionDays; }

    public boolean isTrainExternalModelsOnPrivateData() { return trainExternalModelsOnPrivateData; }
    public void setTrainExternalModelsOnPrivateData(boolean trainExternalModelsOnPrivateData) {
        this.trainExternalModelsOnPrivateData = trainExternalModelsOnPrivateData;
    }
}
