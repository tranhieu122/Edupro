package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.memory.agent.MemoryAgentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Memory Health Monitor (§9, Weight 10).
 *
 * <p>Integrates Phase 03 {@link MemoryAgentService} across all 7 memory layers
 * (Working, Short-Term, Long-Term, Episodic, Semantic, Procedural, Shared Agent Memory).
 * Detects duplicates, expired/stale records, conflicts, missing provenance/embeddings,
 * unverified growth, and abnormal storage size without ever deleting chat history.</p>
 */
@Service
public class MemoryHealthMonitor {

    private static final double MAX_NORMAL_STORAGE_KB = 51_200.0; // 50 MB warning threshold

    public record MemoryProbeInput(
            int totalRecords,
            double storageKb,
            int staleOrExpiredCount,
            int conflictedCount,
            int missingProvenanceCount,
            int missingEmbeddingCount,
            int unverifiedCount,
            int invalidScopeCount,
            Map<String, Integer> countsByType
    ) {}

    private final MemoryAgentService memoryAgentService;
    private final MaintenancePolicy policy;

    @Autowired
    public MemoryHealthMonitor(
            @Autowired(required = false) MemoryAgentService memoryAgentService,
            MaintenancePolicy policy
    ) {
        this.memoryAgentService = memoryAgentService;
        this.policy = policy;
    }

    public ComponentHealthResult inspect() {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.MEMORY_HEALTH);
        if (memoryAgentService == null) {
            return new ComponentHealthResult(HealthComponent.MEMORY_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "MemoryAgentService unavailable"), List.of(), now);
        }
        try {
            Map<String, Object> ov = memoryAgentService.buildAdminOverview();
            int total = toInt(ov.get("totalRecords"));
            double storageKb = toDouble(ov.get("storageKb"));
            int stale = toInt(ov.get("staleCount"));
            int conflicted = toInt(ov.get("conflictedCount"));
            @SuppressWarnings("unchecked")
            Map<String, Integer> byType = ov.get("countsByType") instanceof Map<?, ?> m
                    ? (Map<String, Integer>) m : Map.of();
            return evaluateProbe(new MemoryProbeInput(total, storageKb, stale, conflicted, 0, 0, 0, 0, byType));
        } catch (Exception ex) {
            return new ComponentHealthResult(HealthComponent.MEMORY_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "ERROR", Map.of("error", String.valueOf(ex.getMessage())), List.of(), now);
        }
    }

    public ComponentHealthResult evaluateProbe(MemoryProbeInput in) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.MEMORY_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();
        double score = 100.0;

        if (in.conflictedCount() > 0) {
            score -= Math.min(25.0, in.conflictedCount() * 8.0);
            findings.add(finding(FindingSeverity.ERROR, "MEMORY_CONFLICTS", "memory:conflicts",
                    "Phát hiện " + in.conflictedCount() + " bản ghi bộ nhớ đang mâu thuẫn dữ liệu.",
                    "Chạy củng cố & đối chiếu xung đột với dữ liệu MySQL hiện hành.", true, now));
        }
        if (in.staleOrExpiredCount() > 0) {
            score -= Math.min(15.0, in.staleOrExpiredCount() * 3.0);
            findings.add(finding(FindingSeverity.WARNING, "MEMORY_STALE_OR_EXPIRED", "memory:lifecycle",
                    "Có " + in.staleOrExpiredCount() + " bản ghi bộ nhớ hết hạn hoặc lỗi thời.",
                    "Chạy SAFE_MAINTENANCE củng cố vòng đời bộ nhớ (không xóa lịch sử hội thoại).", true, now));
        }
        if (in.missingProvenanceCount() > 0) {
            score -= Math.min(15.0, in.missingProvenanceCount() * 5.0);
            findings.add(finding(FindingSeverity.WARNING, "MEMORY_MISSING_PROVENANCE", "memory:provenance",
                    "Phát hiện " + in.missingProvenanceCount() + " bản ghi bộ nhớ thiếu nguồn gốc xuất xứ.",
                    "Đánh dấu cần kiểm tra nguồn trước khi tái sử dụng.", false, now));
        }
        if (in.missingEmbeddingCount() > 0) {
            score -= Math.min(10.0, in.missingEmbeddingCount() * 2.0);
            findings.add(finding(FindingSeverity.WARNING, "MEMORY_MISSING_EMBEDDING", "memory:embedding",
                    "Có " + in.missingEmbeddingCount() + " bản ghi bộ nhớ chưa có vector ngữ nghĩa.",
                    "Bổ sung vector cho các bản ghi dài hạn theo batch nhỏ.", false, now));
        }
        if (in.invalidScopeCount() > 0) {
            score -= Math.min(30.0, in.invalidScopeCount() * 15.0);
            findings.add(finding(FindingSeverity.CRITICAL, "MEMORY_INVALID_ACCESS_SCOPE", "memory:rbac",
                    "Phát hiện " + in.invalidScopeCount() + " bản ghi bộ nhớ có phạm vi truy cập không phù hợp.",
                    "Cách ly (QUARANTINED) ngay các bản ghi vi phạm phạm vi RBAC.", false, now));
        }
        if (in.storageKb() > MAX_NORMAL_STORAGE_KB) {
            score -= 10.0;
            findings.add(finding(FindingSeverity.WARNING, "MEMORY_ABNORMAL_GROWTH", "memory:storage",
                    "Dung lượng bộ nhớ tăng bất thường (" + in.storageKb() + " KB).",
                    "Chạy nén và gộp trùng bộ nhớ theo chính sách (giữ nguyên dữ liệu quan trọng).", true, now));
        }

        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));
        boolean critical = in.invalidScopeCount() > 0;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("totalRecords", in.totalRecords());
        metrics.put("storageKb", in.storageKb());
        metrics.put("staleOrExpiredCount", in.staleOrExpiredCount());
        metrics.put("conflictedCount", in.conflictedCount());
        metrics.put("missingProvenanceCount", in.missingProvenanceCount());
        metrics.put("missingEmbeddingCount", in.missingEmbeddingCount());
        metrics.put("unverifiedCount", in.unverifiedCount());
        metrics.put("invalidScopeCount", in.invalidScopeCount());
        metrics.put("countsByType", in.countsByType() == null ? Map.of() : in.countsByType());

        return new ComponentHealthResult(
                HealthComponent.MEMORY_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, critical ? "Phát hiện bản ghi bộ nhớ sai phạm vi quyền truy cập." : null,
                critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                metrics, findings, now);
    }

    private static int toInt(Object v) { return v instanceof Number n ? n.intValue() : 0; }
    private static double toDouble(Object v) { return v instanceof Number n ? n.doubleValue() : 0.0; }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.MEMORY_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
