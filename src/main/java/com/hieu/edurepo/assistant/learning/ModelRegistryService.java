package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Module 10 – Model Registry &amp; Version Control (EduRepo Agent 8.0 – Phase 08, §12).
 *
 * <p>Manages Local LLM versions across all 9 lifecycle states ({@code CANDIDATE} through
 * {@code PRODUCTION} and {@code ARCHIVED}), stores artifact checksums, dataset/strategy links,
 * evaluation metrics, VRAM requirements, and supports zero-data-loss rollback without touching
 * chat history, RAG index, or user memory.</p>
 */
@Service
public class ModelRegistryService {

    public static final String BASELINE_MODEL_VERSION_ID = "mdl_edurepo_qwen35_2b_prod";

    private final ConcurrentHashMap<String, ModelVersionRecord> registry = new ConcurrentHashMap<>();
    private final AtomicReference<String> productionVersionId = new AtomicReference<>();
    private final Deque<Map<String, Object>> deploymentHistory = new ConcurrentLinkedDeque<>();

    public ModelRegistryService() {
        String now = Instant.now().toString();
        ModelVersionRecord prod = new ModelVersionRecord(
                BASELINE_MODEL_VERSION_ID,
                "edurepo-qwen35:2b",
                "Qwen/Qwen3.5-2B",
                "v3-rag-agent",
                "ds_baseline_v7",
                AdaptiveRagService.BASELINE_VERSION_ID,
                Map.of("quantization", "4-bit NF4", "loraR", 8, "maxSeqLength", 512),
                null,
                sha256("edurepo-qwen35:2b|af3a1c083335"),
                ModelDeploymentStatus.PRODUCTION,
                2_600, 8_192, null, "system", now, now);
        registry.put(prod.modelVersionId(), prod);
        productionVersionId.set(prod.modelVersionId());
    }

    /** Registers a new CANDIDATE model version (never directly in PRODUCTION!). */
    public ModelVersionRecord registerCandidate(
            String modelName,
            String baseModel,
            String adapterVersion,
            String datasetVersionId,
            String strategyVersionId,
            Map<String, Object> trainingParams,
            int vramRequiredMb,
            int ramRequiredMb,
            String actor
    ) {
        String now = Instant.now().toString();
        String id = "mdl_" + UUID.randomUUID().toString().substring(0, 10);
        String checksum = sha256(modelName + "|" + baseModel + "|" + adapterVersion + "|" + datasetVersionId);
        ModelVersionRecord rec = new ModelVersionRecord(
                id,
                modelName == null ? "edurepo-qwen35:2b-candidate" : modelName.strip(),
                baseModel == null ? "Qwen/Qwen3.5-2B" : baseModel.strip(),
                adapterVersion,
                datasetVersionId,
                strategyVersionId == null ? AdaptiveRagService.BASELINE_VERSION_ID : strategyVersionId,
                trainingParams == null ? Map.of() : Map.copyOf(trainingParams),
                null,
                checksum,
                ModelDeploymentStatus.CANDIDATE,
                Math.max(1_024, vramRequiredMb),
                Math.max(4_096, ramRequiredMb),
                productionVersionId.get(),
                actor == null ? "admin" : actor,
                now, now);
        registry.put(id, rec);
        return rec;
    }

    /** Attaches real ContinuousEvaluationService results and moves model to VALIDATED or REJECTED. */
    public Optional<ModelVersionRecord> applyEvaluationResult(String modelVersionId, EvaluationRunRecord evalRun) {
        if (modelVersionId == null || evalRun == null) return Optional.empty();
        return Optional.ofNullable(registry.computeIfPresent(modelVersionId, (k, cur) -> {
            ModelDeploymentStatus next = evalRun.passedGate()
                    ? ModelDeploymentStatus.VALIDATED
                    : ModelDeploymentStatus.REJECTED;
            return withStatusAndMetrics(cur, next, evalRun.candidateMetrics());
        }));
    }

    /** Admin approves a VALIDATED model version before Canary/Production deployment. */
    public Optional<ModelVersionRecord> approveModel(String modelVersionId, String adminActor) {
        ModelVersionRecord cur = registry.get(modelVersionId);
        if (cur == null) return Optional.empty();
        if (cur.deploymentStatus() != ModelDeploymentStatus.VALIDATED) {
            throw new IllegalStateException("Chỉ được phê duyệt mô hình đã vượt qua đánh giá (VALIDATED). Hiện tại: " + cur.deploymentStatus());
        }
        ModelVersionRecord updated = withStatusAndMetrics(cur, ModelDeploymentStatus.APPROVED, cur.evaluationMetrics());
        registry.put(modelVersionId, updated);
        logDeployEvent("APPROVE", modelVersionId, adminActor, "Admin phê duyệt mô hình đạt chuẩn.");
        return Optional.of(updated);
    }

    /** Deploys an APPROVED model into CANARY testing without overwriting PRODUCTION. */
    public Optional<ModelVersionRecord> deployCanary(String modelVersionId, String adminActor) {
        ModelVersionRecord cur = registry.get(modelVersionId);
        if (cur == null) return Optional.empty();
        if (cur.deploymentStatus() != ModelDeploymentStatus.APPROVED) {
            throw new IllegalStateException("Mô hình phải ở trạng thái APPROVED trước khi đưa vào CANARY.");
        }
        ModelVersionRecord updated = withStatusAndMetrics(cur, ModelDeploymentStatus.CANARY, cur.evaluationMetrics());
        registry.put(modelVersionId, updated);
        logDeployEvent("CANARY_START", modelVersionId, adminActor, "Bắt đầu thử nghiệm Canary.");
        return Optional.of(updated);
    }

    /**
     * Promotes an APPROVED or CANARY model to PRODUCTION, archiving the prior production version
     * as rollback target. Zero impact on chat history, RAG index, or user memory (§12).
     */
    public Optional<ModelVersionRecord> promoteToProduction(String modelVersionId, String adminActor) {
        ModelVersionRecord cur = registry.get(modelVersionId);
        if (cur == null) return Optional.empty();
        if (cur.deploymentStatus() != ModelDeploymentStatus.APPROVED
                && cur.deploymentStatus() != ModelDeploymentStatus.CANARY) {
            throw new IllegalStateException("Không thể triển khai PRODUCTION khi mô hình chưa APPROVED/CANARY (" + cur.deploymentStatus() + ").");
        }
        String prevProdId = productionVersionId.get();
        if (prevProdId != null && !prevProdId.equals(modelVersionId)) {
            registry.computeIfPresent(prevProdId, (k, prev) -> withStatusAndMetrics(prev, ModelDeploymentStatus.ARCHIVED, prev.evaluationMetrics()));
        }
        ModelVersionRecord promoted = new ModelVersionRecord(
                cur.modelVersionId(), cur.modelName(), cur.baseModel(), cur.adapterVersion(),
                cur.datasetVersionId(), cur.strategyVersionId(), cur.trainingParameters(),
                cur.evaluationMetrics(), cur.artifactChecksum(), ModelDeploymentStatus.PRODUCTION,
                cur.vramRequiredMb(), cur.ramRequiredMb(), prevProdId,
                cur.createdBy(), cur.createdAtUtc(), Instant.now().toString());
        registry.put(modelVersionId, promoted);
        productionVersionId.set(modelVersionId);
        logDeployEvent("PROMOTE_PRODUCTION", modelVersionId, adminActor, "Triển khai PRODUCTION (rollback target: " + prevProdId + ").");
        return Optional.of(promoted);
    }

    /** Rolls back PRODUCTION to the previous stable version cleanly (§12). */
    public Optional<ModelVersionRecord> rollbackProduction(String adminActor, String reason) {
        String currentId = productionVersionId.get();
        ModelVersionRecord current = currentId == null ? null : registry.get(currentId);
        if (current == null || current.rollbackTargetId() == null) {
            return Optional.empty();
        }
        String targetId = current.rollbackTargetId();
        ModelVersionRecord target = registry.get(targetId);
        if (target == null) return Optional.empty();

        registry.put(currentId, withStatusAndMetrics(current, ModelDeploymentStatus.ARCHIVED, current.evaluationMetrics()));
        ModelVersionRecord restored = withStatusAndMetrics(target, ModelDeploymentStatus.PRODUCTION, target.evaluationMetrics());
        registry.put(targetId, restored);
        productionVersionId.set(targetId);
        logDeployEvent("ROLLBACK", targetId, adminActor,
                "Rollback từ " + currentId + " về " + targetId + " (" + (reason == null ? "Admin yêu cầu" : reason) + ").");
        return Optional.of(restored);
    }

    public ModelVersionRecord getActiveProductionModel() {
        return registry.get(productionVersionId.get());
    }

    public Optional<ModelVersionRecord> getVersion(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(registry.get(id));
    }

    public List<ModelVersionRecord> listAllVersions() {
        return registry.values().stream()
                .sorted(Comparator.comparing(ModelVersionRecord::createdAtUtc).reversed())
                .toList();
    }

    public List<Map<String, Object>> listDeploymentHistory() {
        return List.copyOf(deploymentHistory);
    }

    private void logDeployEvent(String action, String modelId, String actor, String detail) {
        deploymentHistory.addFirst(Map.of(
                "action", action,
                "modelVersionId", modelId,
                "actor", actor == null ? "admin" : actor,
                "detail", detail,
                "timestampUtc", Instant.now().toString()));
        while (deploymentHistory.size() > 100) deploymentHistory.pollLast();
    }

    private static ModelVersionRecord withStatusAndMetrics(
            ModelVersionRecord c, ModelDeploymentStatus status, EvaluationMetricsSnapshot metrics) {
        return new ModelVersionRecord(
                c.modelVersionId(), c.modelName(), c.baseModel(), c.adapterVersion(),
                c.datasetVersionId(), c.strategyVersionId(), c.trainingParameters(),
                metrics, c.artifactChecksum(), status, c.vramRequiredMb(), c.ramRequiredMb(),
                c.rollbackTargetId(), c.createdBy(), c.createdAtUtc(), Instant.now().toString());
    }

    private static String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception ex) {
            return Integer.toHexString(raw.hashCode());
        }
    }
}
