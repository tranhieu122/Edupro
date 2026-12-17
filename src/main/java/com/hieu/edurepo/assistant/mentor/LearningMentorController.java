package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.MentorDtos.*;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.mentor.repository.MemoryEventRepository;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * REST API cho hệ thống AI Learning Mentor & Intelligent Memory.
 * Mọi thao tác đều xác thực chủ sở hữu từ {@link CustomUserPrincipal} — tuyệt đối không tin userId từ client.
 */
@RestController
@RequestMapping("/api/assistant/mentor")
public class LearningMentorController {

    private final LearningProfileService profileService;
    private final InterestDetectionService interestService;
    private final SkillGapAnalysisService skillGapService;
    private final LearningRoadmapService roadmapService;
    private final ProactiveRecommendationService proactiveService;
    private final MemoryEventRepository eventRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private KnowledgeGapDetectionService knowledgeGapService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private LearningDurationPlanner durationPlanner;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.MemoryConsolidationService memoryConsolidationService;

    public LearningMentorController(
            LearningProfileService profileService,
            InterestDetectionService interestService,
            SkillGapAnalysisService skillGapService,
            LearningRoadmapService roadmapService,
            ProactiveRecommendationService proactiveService,
            MemoryEventRepository eventRepository
    ) {
        this.profileService = profileService;
        this.interestService = interestService;
        this.skillGapService = skillGapService;
        this.roadmapService = roadmapService;
        this.proactiveService = proactiveService;
        this.eventRepository = eventRepository;
    }

    private long requireOwner(CustomUserPrincipal principal) {
        if (principal == null) {
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để sử dụng AI Learning Mentor.");
        }
        return principal.getId();
    }

    @GetMapping("/overview")
    public ResponseEntity<Map<String, Object>> overview(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        var settings = profileService.getSettings(userId);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("settings", Map.of(
                "longTermMemoryEnabled", settings.isLongTermMemoryEnabled(),
                "personalizationEnabled", settings.isPersonalizationEnabled(),
                "proactiveSuggestionsEnabled", settings.isProactiveSuggestionsEnabled()
        ));
        Map<String, Object> profileDto = new LinkedHashMap<>();
        profileDto.put("major", profile.getMajor());
        profileDto.put("academicYear", profile.getAcademicYear());
        profileDto.put("careerGoal", profile.getCareerGoal());
        profileDto.put("careerGoalStatus", profile.getCareerGoalStatus());
        profileDto.put("hoursPerWeek", profile.getHoursPerWeek());
        profileDto.put("learningStyle", profile.getLearningStyle());
        profileDto.put("currentFocusTopic", profile.getCurrentFocusTopic());
        profileDto.put("memoryVersion", profile.getMemoryVersion());
        body.put("profile", profileDto);

        body.put("interests", interestService.listInterestsWithDecay(userId));
        body.put("skills", skillGapService.listSkills(userId));
        body.put("roadmaps", roadmapService.listRoadmaps(userId));
        body.put("activeRoadmap", roadmapService.getActiveRoadmapDetail(userId).orElse(null));
        body.put("recentEvents", eventRepository.findTop20ByUserIdOrderByOccurredAtDesc(userId));
        return ResponseEntity.ok(body);
    }

    @PatchMapping("/profile")
    public ResponseEntity<Map<String, Object>> updateProfile(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody UpdateProfileRequest request
    ) {
        long userId = requireOwner(principal);
        UserLearningProfileEntity saved = profileService.updateProfile(userId, request);
        return ResponseEntity.ok(Map.of("ok", true, "memoryVersion", saved.getMemoryVersion()));
    }

    @PostMapping("/interests/{id}/confirm")
    public ResponseEntity<Map<String, Object>> confirmInterest(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean asCareerGoal
    ) {
        long userId = requireOwner(principal);
        return interestService.confirmInterest(userId, id, asCareerGoal)
                .map(e -> ResponseEntity.ok(Map.<String, Object>of("ok", true, "interest", e)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/interests/{id}/dismiss")
    public ResponseEntity<Map<String, Object>> dismissInterest(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id
    ) {
        long userId = requireOwner(principal);
        return interestService.dismissInterest(userId, id)
                .map(e -> ResponseEntity.ok(Map.<String, Object>of("ok", true, "interest", e)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/skills/assess")
    public ResponseEntity<Map<String, Object>> submitQuizAssessment(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody QuizSubmissionRequest req
    ) {
        long userId = requireOwner(principal);
        if (req == null || req.skillName() == null || req.skillName().isBlank() || req.scorePercent() == null) {
            throw new AssistantFailure(400, "INVALID_REQUEST", "Thiếu tên kỹ năng hoặc điểm đánh giá.");
        }
        var updated = skillGapService.recordAssessmentResult(userId, req.skillName(), req.scorePercent(), false, req.sessionId());
        if (req.taskId() != null) {
            roadmapService.updateTaskProgress(userId, req.taskId(), new UpdateTaskRequest(null, req.scorePercent(), null));
        }
        if (memoryConsolidationService != null && memoryConsolidationService.isPersonalizationEnabled(userId)) {
            try {
                long rounded = Math.round(req.scorePercent());
                String key = "quiz_skill:" + req.skillName().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
                String summary = rounded < 70
                        ? "Cần ôn thêm kỹ năng " + req.skillName().trim() + " (điểm kiểm tra gần nhất: " + rounded + "%)."
                        : rounded >= 80
                        ? "Nắm khá vững kỹ năng " + req.skillName().trim() + " (điểm kiểm tra gần nhất: " + rounded + "%)."
                        : "Đang rèn luyện kỹ năng " + req.skillName().trim() + " (điểm kiểm tra gần nhất: " + rounded + "%).";
                memoryConsolidationService.upsertUserMemoryV4(
                        userId, key,
                        com.hieu.edurepo.assistant.memory.UserMemoryItemEntity.CAT_SKILL_LEVEL,
                        com.hieu.edurepo.assistant.memory.MemoryLayer.SEMANTIC,
                        summary, req.sessionId(), 0.95d,
                        com.hieu.edurepo.assistant.memory.UserMemoryItemEntity.SRC_USER_CONFIRMED, null);
            } catch (Exception ignored) {}
        }
        return ResponseEntity.ok(Map.of("ok", true, "skill", updated));
    }

    @PostMapping("/roadmaps/generate")
    public ResponseEntity<Map<String, Object>> generateRoadmap(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestBody GenerateRoadmapRequest request
    ) {
        long userId = requireOwner(principal);
        return ResponseEntity.ok(roadmapService.generateAndSaveRoadmap(userId, request));
    }

    @GetMapping("/roadmaps")
    public ResponseEntity<List<Map<String, Object>>> listRoadmaps(@AuthenticationPrincipal CustomUserPrincipal principal) {
        return ResponseEntity.ok(roadmapService.listRoadmaps(requireOwner(principal)));
    }

    @GetMapping("/roadmaps/{id}")
    public ResponseEntity<Map<String, Object>> getRoadmap(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id
    ) {
        return ResponseEntity.ok(roadmapService.getRoadmapDetail(requireOwner(principal), id));
    }

    @GetMapping("/roadmaps/{id}/continue")
    public ResponseEntity<Map<String, Object>> continueRoadmap(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id
    ) {
        return ResponseEntity.ok(roadmapService.getContinueContext(requireOwner(principal), id));
    }

    @GetMapping("/knowledge-gaps")
    public ResponseEntity<Map<String, Object>> knowledgeGaps(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        List<KnowledgeGapDetectionService.KnowledgeGap> gaps = knowledgeGapService != null
                ? knowledgeGapService.detectGaps(userId)
                : List.of();
        return ResponseEntity.ok(Map.of(
                "count", gaps.size(),
                "confirmedCount", gaps.stream().filter(KnowledgeGapDetectionService.KnowledgeGap::confirmedGap).count(),
                "gaps", gaps
        ));
    }

    @GetMapping("/duration-plan")
    public ResponseEntity<Map<String, Object>> durationPlan(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) Integer hoursPerDay
    ) {
        long userId = requireOwner(principal);
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        LearningDurationPlanner planner = durationPlanner != null ? durationPlanner : new LearningDurationPlanner();
        return ResponseEntity.ok(planner.toMap(planner.plan(days, hoursPerDay, profile.getHoursPerWeek())));
    }

    @PatchMapping("/roadmaps/{id}/status")
    public ResponseEntity<Map<String, Object>> updateRoadmapStatus(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id,
            @RequestBody Map<String, String> body
    ) {
        long userId = requireOwner(principal);
        String status = body != null ? body.get("status") : null;
        return ResponseEntity.ok(roadmapService.updateRoadmapStatus(userId, id, status));
    }

    @PatchMapping("/roadmaps/{id}/schedule")
    public ResponseEntity<Map<String, Object>> updateSchedule(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id,
            @RequestBody UpdateScheduleRequest request
    ) {
        return ResponseEntity.ok(roadmapService.updateSchedule(requireOwner(principal), id, request));
    }

    @DeleteMapping("/roadmaps/{id}")
    public ResponseEntity<Map<String, Object>> deleteRoadmap(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id
    ) {
        roadmapService.deleteRoadmap(requireOwner(principal), id);
        return ResponseEntity.ok(Map.of("ok", true, "deletedId", id));
    }

    @PatchMapping("/tasks/{taskId}")
    public ResponseEntity<Map<String, Object>> updateTask(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long taskId,
            @RequestBody UpdateTaskRequest request
    ) {
        return ResponseEntity.ok(roadmapService.updateTaskProgress(requireOwner(principal), taskId, request));
    }

    @PostMapping("/recommendations/{id}/respond")
    public ResponseEntity<Map<String, Object>> respondRecommendation(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @PathVariable long id,
            @RequestBody Map<String, String> body
    ) {
        long userId = requireOwner(principal);
        String decision = body != null ? body.getOrDefault("decision", "DISMISSED") : "DISMISSED";
        return proactiveService.respond(userId, id, decision)
                .map(r -> ResponseEntity.ok(Map.<String, Object>of("ok", true, "status", r.getStatus())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @DeleteMapping("/memory/wipe")
    public ResponseEntity<Map<String, Object>> wipeConversationalMemory(@AuthenticationPrincipal CustomUserPrincipal principal) {
        long userId = requireOwner(principal);
        profileService.wipeConversationalMemoryPreservingRoadmaps(userId);
        return ResponseEntity.ok(Map.of("ok", true));
    }
}
