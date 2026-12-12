package com.hieu.edurepo.assistant.training;

import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Admin-only EduRepo AI Training Center MVC &amp; REST Controller.
 * Strictly guarded with {@code @PreAuthorize("hasRole('ADMIN')")} and single-GPU job locking.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
public class AdminAiTrainingController {

    private final LocalTrainingCenterService trainingService;

    public AdminAiTrainingController(LocalTrainingCenterService trainingService) {
        this.trainingService = trainingService;
    }

    public record ReviewRequest(@NotBlank @Size(max = 64) String sampleId, @NotBlank @Size(max = 24) String decision) {}
    public record ActivateModelRequest(@NotBlank @Size(max = 80) String modelTag) {}
    public record ModeRequest(@NotBlank @Size(max = 24) String mode) {}

    @GetMapping("/admin/ai-training")
    public String trainingCenterPage() {
        return "admin/ai-training";
    }

    @GetMapping("/api/admin/ai-training/overview")
    @ResponseBody
    public Map<String, Object> overview() {
        return trainingService.buildOverview();
    }

    @GetMapping("/api/admin/ai-training/logs")
    @ResponseBody
    public Map<String, Object> logs() {
        return Map.of("lines", trainingService.getLiveLogs());
    }

    @GetMapping("/api/admin/ai-training/dataset")
    @ResponseBody
    public Map<String, Object> dataset() {
        return trainingService.getDatasetAndQueue();
    }

    @PostMapping("/api/admin/ai-training/dataset/queue")
    @ResponseBody
    public ResponseEntity<?> enqueueSample(@AuthenticationPrincipal CustomUserPrincipal principal,
                                           @RequestBody LocalTrainingCenterService.DatasetSampleInput input) {
        try {
            return ResponseEntity.ok(trainingService.enqueueReviewSample(input, actorName(principal)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-training/dataset/review")
    @ResponseBody
    public ResponseEntity<?> reviewSample(@AuthenticationPrincipal CustomUserPrincipal principal,
                                          @RequestBody @Valid ReviewRequest req) {
        try {
            return ResponseEntity.ok(trainingService.reviewQueueSample(req.sampleId(), req.decision(), actorName(principal)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-training/jobs/start")
    @ResponseBody
    public ResponseEntity<?> startJob(@AuthenticationPrincipal CustomUserPrincipal principal,
                                      @RequestBody LocalTrainingCenterService.TrainingJobRequest req) {
        try {
            return ResponseEntity.accepted().body(trainingService.startJob(req, actorName(principal)));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", ex.getMessage()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-training/jobs/stop")
    @ResponseBody
    public Map<String, Object> stopJob() {
        return trainingService.stopRunningJob();
    }

    @PostMapping("/api/admin/ai-training/models/activate")
    @ResponseBody
    public ResponseEntity<?> activateModel(@AuthenticationPrincipal CustomUserPrincipal principal,
                                           @RequestBody @Valid ActivateModelRequest req) {
        try {
            return ResponseEntity.ok(trainingService.activateModel(req.modelTag(), actorName(principal)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-training/models/rollback")
    @ResponseBody
    public ResponseEntity<?> rollbackModel(@AuthenticationPrincipal CustomUserPrincipal principal) {
        try {
            return ResponseEntity.ok(trainingService.rollbackModel(actorName(principal)));
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/api/admin/ai-training/mode")
    @ResponseBody
    public ResponseEntity<?> updateMode(@AuthenticationPrincipal CustomUserPrincipal principal,
                                        @RequestBody @Valid ModeRequest req) {
        try {
            return ResponseEntity.ok(trainingService.updateProcessingMode(req.mode(), actorName(principal)));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    private static String actorName(CustomUserPrincipal principal) {
        return principal != null ? principal.getUsername() : "admin";
    }
}
