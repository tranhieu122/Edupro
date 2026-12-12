package com.hieu.edurepo.assistant.maintenance;

import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.*;
import com.hieu.edurepo.assistant.retrieval.EmbeddingBackfillService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;

/**
 * Embedding Health Monitor (§7, Weight 15).
 *
 * <p>Audits local vector embeddings in small batches without ever altering configured dimensions
 * (e.g. 384 or 768) or switching models. Detects missing embeddings, empty vectors, NaN/Infinity values,
 * dimension mismatches, abnormal L2 norms, incompatible model/embedding versions, outdated content hashes,
 * orphan embeddings, and abnormal duplicates.</p>
 */
@Service
public class EmbeddingHealthMonitor {

    public record EmbeddingSample(
            String chunkId,
            boolean chunkExists,
            float[] vector,
            String embeddingModelVersion,
            String chunkContentHash,
            String embeddedContentHash
    ) {}

    private final EmbeddingBackfillService backfillService;
    private final EmbeddingService embeddingService;
    private final MaintenancePolicy policy;

    @Autowired
    public EmbeddingHealthMonitor(
            @Autowired(required = false) EmbeddingBackfillService backfillService,
            @Autowired(required = false) EmbeddingService embeddingService,
            MaintenancePolicy policy
    ) {
        this.backfillService = backfillService;
        this.embeddingService = embeddingService;
        this.policy = policy;
    }

    public ComponentHealthResult inspect() {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.EMBEDDING_HEALTH);
        if (backfillService == null && embeddingService == null) {
            return new ComponentHealthResult(HealthComponent.EMBEDDING_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "UNAVAILABLE", Map.of("reason", "Embedding services unavailable"), List.of(), now);
        }
        try {
            int expectedDims = embeddingService != null ? embeddingService.activeDimensions() : 384;
            String expectedModel = embeddingService != null ? embeddingService.activeModel() : "local-embedding";
            if (backfillService != null) {
                var audit = backfillService.verifyIntegrity();
                if (audit != null) {
                    return evaluateAggregateAudit(audit.activeModel(), audit.activeDimensions(),
                            audit.totalReadyChunks(), audit.validLocalEmbeddings(),
                            audit.missingEmbeddings(), audit.orphanEmbeddings(),
                            audit.mismatchedGenerationEmbeddings(), audit.duplicateEmbeddingChunkIds(),
                            0L, 0L, 0L);
                }
            }
            return evaluateAggregateAudit(expectedModel, expectedDims, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        } catch (Exception ex) {
            return new ComponentHealthResult(HealthComponent.EMBEDDING_HEALTH, false, -1.0, weight, 0.0,
                    false, null, "ERROR", Map.of("error", String.valueOf(ex.getMessage())), List.of(), now);
        }
    }

    /** Inspects an explicit batch of embedding vectors against expected dimensions, model version, and content hash. */
    public ComponentHealthResult evaluateVectors(
            List<EmbeddingSample> samples,
            int expectedDimensions,
            String expectedModelVersion
    ) {
        long total = samples == null ? 0 : samples.size();
        long valid = 0;
        long missing = 0;
        long emptyOrNan = 0;
        long wrongDims = 0;
        long abnormalNorm = 0;
        long outdatedVersionOrHash = 0;
        long orphan = 0;
        long duplicate = 0;

        Set<String> seenVectorFingerprints = new HashSet<>();
        if (samples != null) {
            for (EmbeddingSample s : samples) {
                if (!s.chunkExists()) {
                    orphan++;
                    continue;
                }
                if (s.vector() == null) {
                    missing++;
                    continue;
                }
                if (s.vector().length == 0) {
                    emptyOrNan++;
                    continue;
                }
                if (expectedDimensions > 0 && s.vector().length != expectedDimensions) {
                    wrongDims++;
                    continue;
                }
                boolean hasBadFloat = false;
                double sumSq = 0.0;
                for (float v : s.vector()) {
                    if (Float.isNaN(v) || Float.isInfinite(v)) {
                        hasBadFloat = true;
                        break;
                    }
                    sumSq += (double) v * v;
                }
                if (hasBadFloat) {
                    emptyOrNan++;
                    continue;
                }
                double norm = Math.sqrt(sumSq);
                if (norm < 1e-6 || norm > 1e4) {
                    abnormalNorm++;
                    continue;
                }
                boolean versionMismatch = expectedModelVersion != null && !expectedModelVersion.isBlank()
                        && s.embeddingModelVersion() != null && !expectedModelVersion.equalsIgnoreCase(s.embeddingModelVersion());
                boolean hashMismatch = s.chunkContentHash() != null && s.embeddedContentHash() != null
                        && !s.chunkContentHash().equals(s.embeddedContentHash());
                if (versionMismatch || hashMismatch) {
                    outdatedVersionOrHash++;
                    continue;
                }
                String fp = Arrays.hashCode(s.vector()) + ":" + s.vector().length;
                if (!seenVectorFingerprints.add(fp)) {
                    duplicate++;
                }
                valid++;
            }
        }
        return evaluateAggregateAudit(expectedModelVersion, expectedDimensions, total, valid,
                missing, orphan, outdatedVersionOrHash, duplicate, emptyOrNan, wrongDims, abnormalNorm);
    }

    public ComponentHealthResult evaluateAggregateAudit(
            String activeModel,
            int activeDimensions,
            long totalChunks,
            long validEmbeddings,
            long missingEmbeddings,
            long orphanEmbeddings,
            long outdatedEmbeddings,
            long duplicateEmbeddings,
            long nanOrEmptyVectors,
            long wrongDimensionVectors,
            long abnormalNormVectors
    ) {
        String now = Instant.now().toString();
        double weight = policy.weightOf(HealthComponent.EMBEDDING_HEALTH);
        List<MaintenanceFinding> findings = new ArrayList<>();

        if (missingEmbeddings > 0) {
            findings.add(finding(FindingSeverity.ERROR, "MISSING_EMBEDDINGS", "embedding:missing",
                    "Có " + missingEmbeddings + " chunk chưa có vector embedding.",
                    "Bổ sung embedding theo batch nhỏ chỉ cho các chunk bị thiếu (không tạo lại toàn kho).", false, now));
        }
        if (nanOrEmptyVectors > 0) {
            findings.add(finding(FindingSeverity.CRITICAL, "CORRUPT_NAN_EMBEDDING", "embedding:nan",
                    "Phát hiện " + nanOrEmptyVectors + " vector rỗng hoặc chứa NaN/Infinity.",
                    "Cần đánh dấu và tái tạo riêng các vector hỏng sau khi xác minh dịch vụ embedding.", false, now));
        }
        if (wrongDimensionVectors > 0) {
            findings.add(finding(FindingSeverity.CRITICAL, "EMBEDDING_DIMENSION_MISMATCH", "embedding:dims",
                    "Phát hiện " + wrongDimensionVectors + " vector sai số chiều so với chuẩn cấu hình (" + activeDimensions + " chiều).",
                    "Giữ nguyên mô hình chuẩn " + activeModel + " (" + activeDimensions + "d) và chỉ cập nhật bản ghi lệch chiều.", false, now));
        }
        if (abnormalNormVectors > 0) {
            findings.add(finding(FindingSeverity.WARNING, "EMBEDDING_ABNORMAL_NORM", "embedding:norm",
                    "Phát hiện " + abnormalNormVectors + " vector có chuẩn L2 (norm) bất thường.",
                    "Kiểm tra lại chất lượng sinh vector cục bộ.", false, now));
        }
        if (outdatedEmbeddings > 0) {
            findings.add(finding(FindingSeverity.WARNING, "OUTDATED_EMBEDDINGS", "embedding:version",
                    "Phát hiện " + outdatedEmbeddings + " embedding lỗi thời theo phiên bản mô hình hoặc Content Hash.",
                    "Cập nhật tăng dần theo Content Hash và Embedding Version.", false, now));
        }
        if (orphanEmbeddings > 0) {
            findings.add(finding(FindingSeverity.WARNING, "ORPHAN_EMBEDDINGS", "embedding:orphan",
                    "Phát hiện " + orphanEmbeddings + " embedding không còn liên kết với chunk hợp lệ.",
                    "Đề xuất dọn embedding mồ côi sau khi Admin xác nhận.", false, now));
        }
        if (duplicateEmbeddings > 0) {
            findings.add(finding(FindingSeverity.INFO, "DUPLICATE_EMBEDDINGS", "embedding:dup",
                    "Phát hiện " + duplicateEmbeddings + " embedding trùng lặp bất thường.",
                    "Kiểm tra trùng lặp chunk tương ứng.", false, now));
        }

        double score = 100.0;
        score -= Math.min(35.0, (nanOrEmptyVectors + wrongDimensionVectors) * 15.0);
        score -= Math.min(25.0, missingEmbeddings * 5.0);
        score -= Math.min(15.0, outdatedEmbeddings * 4.0);
        score -= Math.min(10.0, abnormalNormVectors * 4.0);
        score -= Math.min(10.0, orphanEmbeddings * 3.0);
        score -= Math.min(5.0, duplicateEmbeddings * 1.5);
        score = Math.max(0.0, Math.min(100.0, Math.round(score * 10.0) / 10.0));

        boolean critical = nanOrEmptyVectors > 0 || wrongDimensionVectors > 0;
        String criticalReason = critical
                ? "Phát hiện vector embedding hỏng (NaN/Infinity hoặc sai số chiều " + activeDimensions + "d)."
                : null;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("activeModel", activeModel == null ? "UNAVAILABLE" : activeModel);
        metrics.put("activeDimensions", activeDimensions);
        metrics.put("embeddingsChecked", totalChunks);
        metrics.put("validEmbeddings", validEmbeddings);
        metrics.put("missingEmbeddings", missingEmbeddings);
        metrics.put("nanOrEmptyVectors", nanOrEmptyVectors);
        metrics.put("wrongDimensionVectors", wrongDimensionVectors);
        metrics.put("abnormalNormVectors", abnormalNormVectors);
        metrics.put("outdatedEmbeddings", outdatedEmbeddings);
        metrics.put("orphanEmbeddings", orphanEmbeddings);
        metrics.put("duplicateEmbeddings", duplicateEmbeddings);

        return new ComponentHealthResult(
                HealthComponent.EMBEDDING_HEALTH, true, score, weight,
                Math.round((score * weight / 100.0) * 100.0) / 100.0,
                critical, criticalReason, critical ? "CRITICAL" : (score >= 85 ? "HEALTHY" : "WARNING"),
                metrics, findings, now);
    }

    private static MaintenanceFinding finding(FindingSeverity sev, String cat, String ref, String sum, String rec, boolean safeFix, String now) {
        return new MaintenanceFinding("f_emb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                HealthComponent.EMBEDDING_HEALTH, sev, cat, ref, sum, rec, safeFix, now);
    }
}
