package com.hieu.edurepo.assistant.learning;

import com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.*;
import com.hieu.edurepo.assistant.maintenance.MaintenanceModels.ResourceSample;
import com.hieu.edurepo.assistant.maintenance.ResourceHealthMonitor;
import com.hieu.edurepo.assistant.scheduler.GpuExecutionManager;
import com.hieu.edurepo.assistant.training.LocalTrainingCenterService;
import com.hieu.edurepo.assistant.training.LocalTrainingCenterService.TrainingJobRequest;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Module 08 – Controlled Local Fine-Tuning Gate (EduRepo Agent 8.0 – Phase 08, §10).
 *
 * <p>Reuses {@link LocalTrainingCenterService} (QLoRA 4-bit NF4, gradient checkpointing,
 * single-GPU lock) and enforces the full approval &amp; hardware readiness workflow:
 * {@code Dataset Candidate → Validation → Approval → Hardware/VRAM Check → Training → Evaluation →
 * Model Registry → Canary → Deployment Approval}. Never auto-trains without explicit Admin approval
 * and gracefully falls back to Experience Memory + Adaptive RAG when VRAM/RAM is tight.</p>
 */
@Service
public class ControlledFineTuningService {

    public record FineTuningPreflightResult(
            boolean allowedToTrain,
            boolean fallbackToMemoryAndRag,
            String code,
            String messageVi,
            Map<String, Object> hardwareContext
    ) {}

    private final AdaptiveLearningPolicy policy;
    private final LocalTrainingCenterService trainingCenter;
    private final GpuExecutionManager gpuManager;
    private final ResourceHealthMonitor resourceMonitor;
    private final AutomatedDatasetService datasetService;
    private final ModelRegistryService modelRegistry;

    @Autowired
    public ControlledFineTuningService(
            AdaptiveLearningPolicy policy,
            @Autowired(required = false) LocalTrainingCenterService trainingCenter,
            @Autowired(required = false) GpuExecutionManager gpuManager,
            @Autowired(required = false) ResourceHealthMonitor resourceMonitor,
            AutomatedDatasetService datasetService,
            ModelRegistryService modelRegistry
    ) {
        this.policy = policy;
        this.trainingCenter = trainingCenter;
        this.gpuManager = gpuManager;
        this.resourceMonitor = resourceMonitor;
        this.datasetService = datasetService;
        this.modelRegistry = modelRegistry;
    }

    /**
     * Evaluates whether a controlled local QLoRA fine-tuning run may start safely on RTX 2050 4GB VRAM (§10).
     */
    public FineTuningPreflightResult checkPreflight(
            String datasetVersionId,
            boolean explicitAdminApproved,
            Set<RoleName> actorRoles
    ) {
        Map<String, Object> hw = new LinkedHashMap<>();
        if (!policy.isEnabled()) {
            return new FineTuningPreflightResult(false, true, "LEARNING_DISABLED",
                    "Adaptive Learning đang bị tắt.", hw);
        }
        if (!explicitAdminApproved || actorRoles == null || !actorRoles.contains(RoleName.ADMIN)) {
            return new FineTuningPreflightResult(false, true, "ADMIN_APPROVAL_REQUIRED",
                    "Cấm tự động fine-tuning: bắt buộc Quản trị viên phê duyệt riêng trước khi huấn luyện.", hw);
        }

        // Verify approved dataset version exists
        boolean datasetOk = datasetService.listVersions().stream()
                .anyMatch(v -> v.datasetVersionId().equals(datasetVersionId) && "APPROVED".equals(v.status()));
        if (!datasetOk) {
            return new FineTuningPreflightResult(false, true, "DATASET_NOT_APPROVED",
                    "Chưa có phiên bản Dataset đã phê duyệt (" + datasetVersionId + ").", hw);
        }

        // Check GPU lock (never run training concurrently with heavy inference §10, §17!)
        boolean gpuBusy = gpuManager != null && gpuManager.isGpuBusy();
        hw.put("gpuBusy", gpuBusy);
        if (gpuBusy) {
            return new FineTuningPreflightResult(false, true, "GPU_BUSY_CONCURRENT_INFERENCE",
                    "GPU RTX 2050 đang bận phục vụ suy luận — từ chối fine-tuning đồng thời; ưu tiên Experience Memory & Adaptive RAG.", hw);
        }

        // Check VRAM/RAM headroom on RTX 2050 4GB / 16GB RAM (§10, §18 #10)
        if (resourceMonitor != null) {
            ResourceSample s = resourceMonitor.sampleNow();
            if (s != null) {
                hw.put("vramPercent", s.vramPercent());
                hw.put("ramPercent", s.ramPercent());
                hw.put("gpuTempC", s.gpuTempC());
                if (s.vramPercent() != null && s.vramPercent() >= 70.0) {
                    return new FineTuningPreflightResult(false, true, "INSUFFICIENT_VRAM_HEADROOM",
                            "VRAM RTX 2050 đang sử dụng " + s.vramPercent()
                                    + "% (không đủ biên an toàn tránh CUDA OOM) — ưu tiên Experience Memory & Adaptive RAG thay vì ép buộc fine-tuning.", hw);
                }
                if (s.ramPercent() != null && s.ramPercent() >= 82.0) {
                    return new FineTuningPreflightResult(false, true, "INSUFFICIENT_RAM_HEADROOM",
                            "RAM hệ thống đang sử dụng " + s.ramPercent()
                                    + "% — tạm hoãn fine-tuning và dùng Experience Memory + Adaptive RAG.", hw);
                }
                if (s.gpuTempC() != null && s.gpuTempC() >= 85.0) {
                    return new FineTuningPreflightResult(false, true, "GPU_THERMAL_LIMIT",
                            "Nhiệt độ GPU quá cao (" + s.gpuTempC() + "°C) — tạm hoãn fine-tuning để bảo vệ phần cứng.", hw);
                }
            }
        }

        return new FineTuningPreflightResult(true, false, "READY_FOR_CONTROLLED_QLORA",
                "Đạt đủ điều kiện phê duyệt, dataset và phần cứng RTX 2050 cho QLoRA 4-bit NF4.", hw);
    }

    /**
     * Initiates a gated fine-tuning candidate registration &amp; delegates safely to LocalTrainingCenterService
     * without ever overwriting the live PRODUCTION model (§10).
     */
    public Map<String, Object> startControlledTraining(
            String datasetVersionId,
            String versionTag,
            String strategyVersionId,
            boolean explicitAdminApproved,
            Set<RoleName> actorRoles,
            String adminActor
    ) {
        FineTuningPreflightResult pre = checkPreflight(datasetVersionId, explicitAdminApproved, actorRoles);
        if (!pre.allowedToTrain()) {
            return Map.of("started", false, "preflight", pre);
        }

        ModelVersionRecord candidate = modelRegistry.registerCandidate(
                "edurepo-qwen35:2b-" + (versionTag == null ? "v8" : versionTag),
                "Qwen/Qwen3.5-2B",
                versionTag == null ? "v8-adaptive" : versionTag,
                datasetVersionId,
                strategyVersionId,
                Map.of("method", "QLoRA-4bit-NF4", "gradientCheckpointing", true, "gradientAccumulation", 8, "maxSeqLength", 512, "loraR", 8),
                3_200, 10_240, adminActor);

        Map<String, Object> trainerRes = Map.of("status", "REGISTERED_CANDIDATE_ONLY");
        if (trainingCenter != null) {
            trainerRes = trainingCenter.startJob(new TrainingJobRequest(
                    "train_v1", versionTag == null ? "v8" : versionTag,
                    "Qwen/Qwen3.5-2B", 2, 512, 8, 0.0002, false),
                    adminActor == null ? "admin" : adminActor);
        }

        return Map.of(
                "started", true,
                "preflight", pre,
                "candidateModel", candidate,
                "trainerJob", trainerRes
        );
    }
}
