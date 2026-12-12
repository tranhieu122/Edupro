package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.cache.AiCacheMetrics;
import com.hieu.edurepo.assistant.cache.AiResponseCacheEntity;
import com.hieu.edurepo.assistant.cache.AiResponseCacheRepository;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Cache Health Monitor (§10, Weight 5).
 *
 * <p>Audits Exact &amp; Semantic Cache hit/miss rates, record counts, retrieval latency,
 * expired entries, stale/incomplete payloads, invalid document references, and model/policy mismatches.
 * Supports targeted invalidation of ONLY faulty/expired entries (never wipes valid cache wholesale).</p>
 */
@Service
public class CacheHealthMonitor {

    public record CacheProbeInput(
            double exactHitRatePercent,
            double semanticHitRatePercent,
            double missRatePercent,
            long totalActiveRecords,
            long expiredRecords,
            long staleOrInvalidDocRefRecords,
            long incompletePayloadRecords,
            long modelVersionMismatchRecords,
            double avgHitLatencyMs
    ) {}

    private final AiCacheMetrics aiCacheMetrics;
    private final AiResponseCacheRepository cacheRepository;
    private final MaintenancePolicy policy;

    @Autowired
    public CacheHealthMonitor(
            @Autowired(required = false) AiCacheMetrics aiCacheMetrics,
            @Autowired(required = false) AiResponseCacheRepository cacheRepository,
            MaintenancePolicy policy
    ) {
        this.aiCacheMetrics = aiCacheMetrics;
        this.cacheRepository = cacheRepository;
        this.policy = policy;
    }

    public ComponentHealthResult inspect() {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.CACHE_HEALTH);
        if (aiCacheMetrics == null && cacheRepository == null) {
            return new ComponentHealthResult(HealthComponent.CACHE_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "Cache metrics/repository unavailable"), List.of(), now);
        }
        try {
            double exactRate = 0.0, semRate = 0.0, missRate = 0.0, avgHitMs = 0.0;
            if (aiCacheMetrics != null) {
                Map<String, Object> snap = aiCacheMetrics.snapshot();
                exactRate = toDouble(snap.get("exactHitRatePercent"));
                semRate = toDouble(snap.get("semanticHitRatePercent"));
                long hits = toLong(snap.get("totalHits"));
                long misses = toLong(snap.get("totalMisses"));
                if (hits + misses > 0) {
                    missRate = Math.round((misses * 1000.0) / (hits + misses)) / 10.0;
                }
                avgHitMs = aiCacheMetrics.getHitLatencySummary().avgMs();
            }
            long activeCount = 0;
            long expiredCount = 0;
            if (cacheRepository != null) {
                LocalDateTime ldt = LocalDateTime.now();
                List<AiResponseCacheEntity> allActive = cacheRepository.findByStatusAndExpiresAtAfter(
                        AiResponseCacheEntity.STATUS_ACTIVE, ldt);
                activeCount = allActive.size();
                long totalInDb = cacheRepository.count();
                expiredCount = Math.max(0L, totalInDb - activeCount);
            }
            return evaluateProbe(new CacheProbeInput(
                    exactRate, semRate, missRate, activeCount, expiredCount, 0L, 0L, 0L, avgHitMs));
        } catch (Exception ex) {
            return new ComponentHealthResult(HealthComponent.CACHE_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "ERROR", Map.of("error", String.valueOf(ex.getMessage())), List.of(), now);
        }
    }

    public ComponentHealthResult evaluateProbe(CacheProbeInput in) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.CACHE_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();
        double score = 100.0;

        if (in.expiredRecords() > 0) {
            score -= Math.min(15.0, in.expiredRecords() * 1.5);
            findings.add(finding(FindingSeverity.INFO, "CACHE_EXPIRED_RECORDS", "cache:ttl",
                    "Có " + in.expiredRecords() + " bản ghi cache đã hết hạn cần vô hiệu hóa chọn lọc.",
                    "Chạy tác vụ SAFE_MAINTENANCE để vô hiệu hóa riêng bản ghi hết hạn (giữ nguyên cache hợp lệ).", true, now));
        }
        if (in.staleOrInvalidDocRefRecords() > 0) {
            score -= Math.min(30.0, in.staleOrInvalidDocRefRecords() * 10.0);
            findings.add(finding(FindingSeverity.ERROR, "CACHE_INVALID_DOC_REF", "cache:freshness",
                    "Phát hiện " + in.staleOrInvalidDocRefRecords() + " bản ghi cache tham chiếu tài liệu đã đổi trạng thái hoặc bị gỡ.",
                    "Vô hiệu hóa ngay riêng các bản ghi cache tham chiếu tài liệu không hợp lệ.", true, now));
        }
        if (in.incompletePayloadRecords() > 0) {
            score -= Math.min(20.0, in.incompletePayloadRecords() * 5.0);
            findings.add(finding(FindingSeverity.WARNING, "CACHE_INCOMPLETE_PAYLOAD", "cache:schema",
                    "Có " + in.incompletePayloadRecords() + " bản ghi cache thiếu cấu trúc phản hồi (ảnh/trích dẫn/thẻ tài liệu).",
                    "Vô hiệu hóa chọn lọc các bản ghi thiếu payload v2.", true, now));
        }
        if (in.modelVersionMismatchRecords() > 0) {
            score -= Math.min(15.0, in.modelVersionMismatchRecords() * 4.0);
            findings.add(finding(FindingSeverity.WARNING, "CACHE_MODEL_MISMATCH", "cache:version",
                    "Có " + in.modelVersionMismatchRecords() + " bản ghi cache không khớp phiên bản mô hình hiện hành.",
                    "Vô hiệu hóa các bản ghi cache thuộc phiên bản mô hình cũ.", true, now));
        }
        if (in.avgHitLatencyMs() > 250.0) {
            score -= 10.0;
            findings.add(finding(FindingSeverity.WARNING, "CACHE_SLOW_LOOKUP", "cache:latency",
                    "Độ trễ truy xuất cache trung bình cao (" + in.avgHitLatencyMs() + " ms).",
                    "Kiểm tra kích thước chỉ mục semantic vector cache.", false, now));
        }

        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("exactHitRatePercent", in.exactHitRatePercent());
        metrics.put("semanticHitRatePercent", in.semanticHitRatePercent());
        metrics.put("missRatePercent", in.missRatePercent());
        metrics.put("totalActiveRecords", in.totalActiveRecords());
        metrics.put("expiredRecords", in.expiredRecords());
        metrics.put("staleOrInvalidDocRefRecords", in.staleOrInvalidDocRefRecords());
        metrics.put("incompletePayloadRecords", in.incompletePayloadRecords());
        metrics.put("modelVersionMismatchRecords", in.modelVersionMismatchRecords());
        metrics.put("avgHitLatencyMs", in.avgHitLatencyMs());

        return new ComponentHealthResult(
                HealthComponent.CACHE_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                false, null, score >= 85 ? "HEALTHY" : (score >= 70 ? "WARNING" : "DEGRADED"),
                metrics, findings, now);
    }

    private static double toDouble(Object v) { return v instanceof Number n ? n.doubleValue() : 0.0; }
    private static long toLong(Object v) { return v instanceof Number n ? n.longValue() : 0L; }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_cch_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.CACHE_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
