package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.mentor.MentorDtos.*;
import com.hieu.edurepo.assistant.mentor.entity.*;
import com.hieu.edurepo.assistant.mentor.repository.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

/**
 * Learning Planner, Progress Tracking & Adaptive Learning Service.
 * - Sinh lộ trình cá nhân hóa đa ngành dựa trên hồ sơ, kỹ năng, quỹ thời gian và học liệu thật trong EduRepo.
 * - Tính toán tiến độ hoàn thành 100% ở Backend từ dữ liệu nhiệm vụ thực tế (không để LLM bịa %).
 * - Lưu lịch sử phiên bản lộ trình (RoadmapVersion) khi có điều chỉnh lớn.
 * - Hỗ trợ Adaptive Learning khi người dùng học nhanh, gặp khó khăn hoặc đổi lịch học / mục tiêu.
 */
@Service
public class LearningRoadmapService {

    private static final Logger log = LoggerFactory.getLogger(LearningRoadmapService.class);

    private static final String ROADMAP_SYSTEM_PROMPT = """
            Bạn là AI Learning Planner của EduRepo.
            NHIỆM VỤ: Thiết kế lộ trình học tập cá nhân hóa đa ngành, thực tế và phù hợp với quỹ thời gian của người học.
            QUY TẮC BẮT BUỘC:
            1. Trả về ĐÚNG 1 JSON OBJECT hợp lệ, không kèm markdown fence, không chứa thẻ HTML.
            2. Không bịa tên sách/tài liệu cụ thể hay đường dẫn URL (học liệu thật sẽ do hệ thống RAG đính kèm riêng).
            3. Thời lượng học phải phù hợp với hoursPerWeek và được hiểu là ước tính.
            4. Cấu trúc JSON bắt buộc:
            {
              "title": "Tên lộ trình ngắn gọn, rõ ràng",
              "targetGoal": "Mục tiêu tổng thể",
              "phases": [
                {
                  "title": "Giai đoạn 1: ...",
                  "objective": "Mục tiêu giai đoạn",
                  "prerequisites": "Kiến thức tiên quyết",
                  "estimatedHours": 12,
                  "completionCriteria": "Tiêu chí hoàn thành rõ ràng",
                  "expectedOutcome": "Kết quả đầu ra dự kiến",
                  "tasks": [
                    {
                      "title": "Tên bài học / bài tập / kiểm tra / dự án",
                      "objective": "Mục tiêu cụ thể",
                      "taskType": "LESSON | EXERCISE | QUIZ | PROJECT",
                      "estimatedHours": 3
                    }
                  ]
                }
              ]
            }
            Sinh từ 3 đến 4 giai đoạn, mỗi giai đoạn có 3 đến 4 nhiệm vụ bao gồm lý thuyết (LESSON), thực hành (EXERCISE), đánh giá (QUIZ) và dự án (PROJECT) ở giai đoạn cuối.
            """;

    private final LearningRoadmapRepository roadmapRepository;
    private final RoadmapPhaseRepository phaseRepository;
    private final LearningTaskRepository taskRepository;
    private final RoadmapVersionRepository versionRepository;
    private final LearningProfileService profileService;
    private final SkillGapAnalysisService skillGapService;
    private final LearningResourceService resourceService;
    private final AssistantProperties assistantProperties;
    private final RubricAiProvider aiProvider;
    private final ObjectMapper json;

    @Autowired
    public LearningRoadmapService(
            LearningRoadmapRepository roadmapRepository,
            RoadmapPhaseRepository phaseRepository,
            LearningTaskRepository taskRepository,
            RoadmapVersionRepository versionRepository,
            LearningProfileService profileService,
            SkillGapAnalysisService skillGapService,
            LearningResourceService resourceService,
            AssistantProperties assistantProperties,
            @Autowired(required = false) RubricAiProvider aiProvider,
            ObjectMapper json
    ) {
        this.roadmapRepository = roadmapRepository;
        this.phaseRepository = phaseRepository;
        this.taskRepository = taskRepository;
        this.versionRepository = versionRepository;
        this.profileService = profileService;
        this.skillGapService = skillGapService;
        this.resourceService = resourceService;
        this.assistantProperties = assistantProperties;
        this.aiProvider = aiProvider;
        this.json = json;
    }

    public List<Map<String, Object>> listRoadmaps(long userId) {
        return roadmapRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .map(r -> toRoadmapSummaryDto(r))
                .toList();
    }

    public Map<String, Object> getRoadmapDetail(long userId, long roadmapId) {
        LearningRoadmapEntity roadmap = requireOwnedRoadmap(userId, roadmapId);
        return toRoadmapDetailDto(roadmap);
    }

    public Optional<Map<String, Object>> getActiveRoadmapDetail(long userId) {
        return roadmapRepository.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, LearningRoadmapEntity.STATUS_ACTIVE)
                .map(this::toRoadmapDetailDto);
    }

    /**
     * Tạo và lưu lộ trình học tập cá nhân hóa (khi người dùng đã xác nhận/gọi API tạo lộ trình).
     * Nếu đổi mục tiêu và đang có lộ trình cũ -> chuyển lộ trình cũ sang PAUSED (KHÔNG xóa tiến độ cũ!).
     */
    @Transactional
    public Map<String, Object> generateAndSaveRoadmap(long userId, GenerateRoadmapRequest req) {
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        String goal = (req.targetGoal() != null && !req.targetGoal().isBlank())
                ? req.targetGoal().trim()
                : (profile.getCareerGoal() != null && !profile.getCareerGoal().isBlank()
                    ? profile.getCareerGoal()
                    : (profile.getCurrentFocusTopic() != null ? profile.getCurrentFocusTopic() : "Phát triển kỹ năng chuyên môn"));

        int hoursPerWeek = req.hoursPerWeek() != null && req.hoursPerWeek() > 0
                ? Math.min(80, req.hoursPerWeek())
                : profile.getHoursPerWeek();
        String major = req.major() != null && !req.major().isBlank() ? req.major().trim() : profile.getMajor();
        String careerTrack = req.careerTrack() != null && !req.careerTrack().isBlank() ? req.careerTrack().trim() : profile.getCareerGoal();
        String style = req.learningStyle() != null && !req.learningStyle().isBlank() ? req.learningStyle().trim() : profile.getLearningStyle();

        // Chuyển lộ trình ACTIVE cũ sang PAUSED để bảo toàn 100% tiến độ cũ
        roadmapRepository.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, LearningRoadmapEntity.STATUS_ACTIVE)
                .ifPresent(old -> {
                    old.setStatus(LearningRoadmapEntity.STATUS_PAUSED);
                    roadmapRepository.save(old);
                });

        List<UserSkillEntity> currentSkills = skillGapService.listSkills(userId);
        PlannedRoadmap plan = generatePlanWithAiOrFallback(goal, careerTrack, major, hoursPerWeek, style, currentSkills);

        int totalHours = Math.max(4, plan.phases().stream()
                .flatMap(p -> p.tasks().stream())
                .mapToInt(PlannedTask::estimatedHours).sum());
        int estimatedWeeks = Math.max(1, (int) Math.ceil((double) totalHours / Math.max(1, hoursPerWeek)));

        LearningRoadmapEntity roadmap = new LearningRoadmapEntity();
        roadmap.setUserId(userId);
        roadmap.setTitle(truncate(plan.title(), 255));
        roadmap.setTargetGoal(truncate(plan.targetGoal(), 400));
        roadmap.setCareerTrack(truncate(careerTrack, 160));
        roadmap.setMajor(truncate(major, 160));
        roadmap.setHoursPerWeek(hoursPerWeek);
        roadmap.setEstimatedTotalHours(totalHours);
        roadmap.setEstimatedWeeks(estimatedWeeks);
        roadmap.setStatus(Boolean.FALSE.equals(req.saveImmediately())
                ? LearningRoadmapEntity.STATUS_DRAFT
                : LearningRoadmapEntity.STATUS_ACTIVE);
        roadmap.setVersion(1);
        roadmap.setCurrentPhaseOrder(1);
        roadmap.setProgressPercent(0);
        roadmap = roadmapRepository.save(roadmap);

        int taskOrder = 0;
        int cumulativeHours = 0;
        Long firstTaskId = null;

        for (int pIdx = 0; pIdx < plan.phases().size(); pIdx++) {
            PlannedPhase pp = plan.phases().get(pIdx);
            RoadmapPhaseEntity phase = new RoadmapPhaseEntity();
            phase.setRoadmapId(roadmap.getId());
            phase.setPhaseOrder(pIdx + 1);
            phase.setTitle(truncate(pp.title(), 255));
            phase.setObjective(truncate(pp.objective(), 600));
            phase.setPrerequisites(truncate(pp.prerequisites(), 400));
            phase.setEstimatedHours(Math.max(2, pp.estimatedHours()));
            phase.setCompletionCriteria(truncate(pp.completionCriteria(), 500));
            phase.setExpectedOutcome(truncate(pp.expectedOutcome(), 500));
            phase = phaseRepository.save(phase);

            // Truy xuất học liệu thật từ EduRepo Hybrid Search cho giai đoạn này
            List<ResourceRef> phaseResources = resourceService.findGroundedResources(goal + " " + pp.title(), 2);
            String resourcesJson = serializeQuietly(phaseResources);

            for (PlannedTask pt : pp.tasks()) {
                taskOrder++;
                int weekNum = Math.max(1, (cumulativeHours / Math.max(1, hoursPerWeek)) + 1);
                cumulativeHours += Math.max(1, pt.estimatedHours());

                LearningTaskEntity task = new LearningTaskEntity();
                task.setRoadmapId(roadmap.getId());
                task.setPhaseId(phase.getId());
                task.setTaskOrder(taskOrder);
                task.setWeekNumber(weekNum);
                task.setTitle(truncate(pt.title(), 255));
                task.setObjective(truncate(pt.objective(), 600));
                task.setTaskType(normalizeTaskType(pt.taskType()));
                task.setStatus(LearningTaskEntity.STATUS_NOT_STARTED);
                task.setEstimatedHours(Math.max(1, pt.estimatedHours()));
                task.setResourcesJson(resourcesJson);
                task = taskRepository.save(task);
                if (firstTaskId == null) firstTaskId = task.getId();
            }
        }

        roadmap.setCurrentTaskId(firstTaskId);
        roadmap = roadmapRepository.save(roadmap);
        saveVersionSnapshot(roadmap, "Khởi tạo lộ trình học tập cá nhân hóa");
        profileService.bumpMemoryVersion(userId);
        return toRoadmapDetailDto(roadmap);
    }

    /**
     * Cập nhật tiến độ 1 nhiệm vụ, tính lại % thực tế phía Backend và kích hoạt Adaptive Learning.
     */
    @Transactional
    public Map<String, Object> updateTaskProgress(long userId, long taskId, UpdateTaskRequest req) {
        LearningTaskEntity task = taskRepository.findById(taskId)
                .orElseThrow(() -> new AssistantFailure(404, "TASK_NOT_FOUND", "Không tìm thấy nhiệm vụ học tập."));
        LearningRoadmapEntity roadmap = requireOwnedRoadmap(userId, task.getRoadmapId());

        String adaptiveNotice = null;
        if (req.notes() != null) {
            task.setNotes(truncate(req.notes(), 1000));
        }
        if (req.quizScore() != null) {
            double score = Math.max(0.0d, Math.min(100.0d, req.quizScore()));
            task.setQuizScore(score);
            skillGapService.recordAssessmentResult(userId, task.getTitle(), score,
                    LearningTaskEntity.TYPE_EXERCISE.equals(task.getTaskType()), null);
            if (score < 60.0d) {
                task.setStatus(LearningTaskEntity.STATUS_NEEDS_REVIEW);
                adaptiveNotice = "Điểm đánh giá (" + Math.round(score) + "/100) cho thấy bạn nên ôn tập lại kiến thức nền tảng của mục \""
                        + task.getTitle() + "\". Tôi có thể chia nhỏ bài học và tạo thêm bài tập cơ bản cho bạn.";
            } else if (score >= 90.0d) {
                task.setStatus(LearningTaskEntity.STATUS_QUIZ_PASSED);
                adaptiveNotice = "Kết quả xuất sắc (" + Math.round(score) + "/100)! Bạn đã nắm chắc phần \""
                        + task.getTitle() + "\" và có thể chuyển sang nội dung nâng cao tiếp theo.";
            } else {
                task.setStatus(LearningTaskEntity.STATUS_QUIZ_PASSED);
            }
        } else if (req.status() != null && !req.status().isBlank()) {
            String nextStatus = normalizeTaskStatus(req.status());
            task.setStatus(nextStatus);
            if (LearningTaskEntity.STATUS_COMPLETED.equals(nextStatus)) {
                profileService.recordEvent(userId, task.getTitle(), MemoryEventEntity.EVENT_COMPLETED_EXERCISE,
                        "Hoàn thành nhiệm vụ: " + task.getTitle(), "USER_CONFIRMED", null);
            } else if (LearningTaskEntity.STATUS_NEEDS_REVIEW.equals(nextStatus)) {
                profileService.recordEvent(userId, task.getTitle(), MemoryEventEntity.EVENT_STRUGGLED,
                        "Cần ôn tập lại: " + task.getTitle(), "USER_CONFIRMED", null);
                adaptiveNotice = "Đã đánh dấu cần ôn tập. Khi sẵn sàng, hãy nói \"Giải thích lại " + task.getTitle() + " theo cách dễ hiểu hơn\".";
            }
        }
        taskRepository.save(task);

        recalculateRoadmapProgress(roadmap);
        Map<String, Object> detail = new LinkedHashMap<>(toRoadmapDetailDto(roadmap));
        if (adaptiveNotice != null) {
            detail.put("adaptiveNotice", adaptiveNotice);
        }
        return detail;
    }

    /**
     * Điều chỉnh quỹ thời gian học/tuần -> tính lại lịch học dự kiến và lưu phiên bản lộ trình mới.
     */
    @Transactional
    public Map<String, Object> updateSchedule(long userId, long roadmapId, UpdateScheduleRequest req) {
        LearningRoadmapEntity roadmap = requireOwnedRoadmap(userId, roadmapId);
        int newHours = req.hoursPerWeek() != null ? Math.max(1, Math.min(80, req.hoursPerWeek())) : roadmap.getHoursPerWeek();
        roadmap.setHoursPerWeek(newHours);

        List<LearningTaskEntity> tasks = taskRepository.findByRoadmapIdOrderByTaskOrderAsc(roadmap.getId());
        int totalHours = 0;
        int remainingHours = 0;
        for (LearningTaskEntity t : tasks) {
            totalHours += t.getEstimatedHours();
            if (!t.isDone()) {
                int week = Math.max(1, (remainingHours / newHours) + 1);
                t.setWeekNumber(week);
                remainingHours += t.getEstimatedHours();
                taskRepository.save(t);
            }
        }
        roadmap.setEstimatedTotalHours(Math.max(1, totalHours));
        roadmap.setEstimatedWeeks(Math.max(1, (int) Math.ceil((double) Math.max(1, remainingHours) / newHours)));
        roadmap.setVersion(roadmap.getVersion() + 1);
        roadmap = roadmapRepository.save(roadmap);

        String reason = (req.reason() != null && !req.reason().isBlank())
                ? req.reason().trim()
                : "Điều chỉnh quỹ thời gian học thành " + newHours + " giờ/tuần";
        saveVersionSnapshot(roadmap, reason);
        return toRoadmapDetailDto(roadmap);
    }

    @Transactional
    public Map<String, Object> updateRoadmapStatus(long userId, long roadmapId, String newStatus) {
        LearningRoadmapEntity roadmap = requireOwnedRoadmap(userId, roadmapId);
        String norm = newStatus == null ? "" : newStatus.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "PAUSED", "ARCHIVED", "COMPLETED").contains(norm)) {
            throw new AssistantFailure(400, "INVALID_STATUS", "Trạng thái lộ trình không hợp lệ.");
        }
        roadmap.setStatus(norm);
        roadmap = roadmapRepository.save(roadmap);
        return toRoadmapDetailDto(roadmap);
    }

    @Transactional
    public void deleteRoadmap(long userId, long roadmapId) {
        LearningRoadmapEntity roadmap = requireOwnedRoadmap(userId, roadmapId);
        versionRepository.deleteByRoadmapId(roadmap.getId());
        taskRepository.deleteByRoadmapId(roadmap.getId());
        phaseRepository.deleteByRoadmapId(roadmap.getId());
        roadmapRepository.delete(roadmap);
    }

    /**
     * Lấy đúng bài học cần tiếp tục khi người dùng quay lại ở phiên hội thoại mới.
     */
    public Map<String, Object> getContinueContext(long userId, Long roadmapId) {
        LearningRoadmapEntity roadmap = roadmapId != null
                ? requireOwnedRoadmap(userId, roadmapId)
                : roadmapRepository.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(userId, LearningRoadmapEntity.STATUS_ACTIVE)
                    .orElseThrow(() -> new AssistantFailure(404, "NO_ACTIVE_ROADMAP", "Bạn chưa có lộ trình học tập đang hoạt động."));

        List<LearningTaskEntity> tasks = taskRepository.findByRoadmapIdOrderByTaskOrderAsc(roadmap.getId());
        LearningTaskEntity nextTask = tasks.stream()
                .filter(t -> LearningTaskEntity.STATUS_IN_PROGRESS.equals(t.getStatus())
                        || LearningTaskEntity.STATUS_NEEDS_REVIEW.equals(t.getStatus()))
                .findFirst()
                .orElseGet(() -> tasks.stream().filter(t -> !t.isDone()).findFirst().orElse(tasks.isEmpty() ? null : tasks.getLast()));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("roadmapId", roadmap.getId());
        out.put("roadmapTitle", roadmap.getTitle());
        out.put("progressPercent", roadmap.getProgressPercent());
        out.put("estimatedWeeks", roadmap.getEstimatedWeeks());
        out.put("hoursPerWeek", roadmap.getHoursPerWeek());
        if (nextTask != null) {
            out.put("task", toTaskDto(nextTask));
        }
        return out;
    }

    private void recalculateRoadmapProgress(LearningRoadmapEntity roadmap) {
        List<LearningTaskEntity> tasks = taskRepository.findByRoadmapIdOrderByTaskOrderAsc(roadmap.getId());
        if (tasks.isEmpty()) {
            roadmap.setProgressPercent(0);
            roadmapRepository.save(roadmap);
            return;
        }
        long done = tasks.stream().filter(LearningTaskEntity::isDone).count();
        int percent = (int) Math.round((done * 100.0d) / tasks.size());
        roadmap.setProgressPercent(percent);

        LearningTaskEntity next = tasks.stream().filter(t -> !t.isDone()).findFirst().orElse(null);
        if (next != null) {
            roadmap.setCurrentTaskId(next.getId());
            phaseRepository.findById(next.getPhaseId()).ifPresent(p -> roadmap.setCurrentPhaseOrder(p.getPhaseOrder()));
        } else {
            roadmap.setStatus(LearningRoadmapEntity.STATUS_COMPLETED);
        }
        roadmapRepository.save(roadmap);
    }

    private LearningRoadmapEntity requireOwnedRoadmap(long userId, long roadmapId) {
        Optional<LearningRoadmapEntity> owned = roadmapRepository.findByIdAndUserId(roadmapId, userId);
        if (owned.isPresent()) return owned.get();
        if (roadmapRepository.existsById(roadmapId)) {
            throw new AssistantFailure(403, "ROADMAP_ACCESS_DENIED", "Bạn không có quyền truy cập lộ trình của tài khoản khác.");
        }
        throw new AssistantFailure(404, "ROADMAP_NOT_FOUND", "Không tìm thấy lộ trình học tập.");
    }

    private void saveVersionSnapshot(LearningRoadmapEntity roadmap, String reason) {
        try {
            RoadmapVersionEntity v = new RoadmapVersionEntity();
            v.setRoadmapId(roadmap.getId());
            v.setVersionNumber(roadmap.getVersion());
            v.setChangeReason(truncate(reason, 400));
            v.setSnapshotJson(json.writeValueAsString(toRoadmapSummaryDto(roadmap)));
            versionRepository.save(v);
        } catch (Exception ex) {
            log.debug("Roadmap version snapshot skipped: {}", ex.getMessage());
        }
    }

    private PlannedRoadmap generatePlanWithAiOrFallback(
            String goal, String careerTrack, String major, int hoursPerWeek, String style, List<UserSkillEntity> skills
    ) {
        if (aiProvider != null && assistantProperties.ready()) {
            try {
                Map<String, Object> input = new LinkedHashMap<>();
                input.put("targetGoal", goal);
                input.put("careerTrack", careerTrack);
                input.put("major", major);
                input.put("hoursPerWeek", hoursPerWeek);
                input.put("learningStyle", style);
                input.put("knownSkills", skills.stream()
                        .map(s -> Map.of("skill", s.getSkillName(), "level", s.getLevel(), "source", s.getEvidenceSource()))
                        .toList());
                RubricAiProvider.RubricModelResult res = aiProvider.evaluate(ROADMAP_SYSTEM_PROMPT, json.writeValueAsString(input));
                if (res != null && res.rawJson() != null && !res.rawJson().isBlank()) {
                    PlannedRoadmap parsed = parsePlannedRoadmap(res.rawJson(), goal);
                    if (parsed != null && !parsed.phases().isEmpty()) {
                        return parsed;
                    }
                }
            } catch (Exception ex) {
                log.warn("AI roadmap generation fallback due to {}", ex.getClass().getSimpleName());
            }
        }
        return buildFallbackPlan(goal, hoursPerWeek);
    }

    PlannedRoadmap parsePlannedRoadmap(String rawJson, String fallbackGoal) {
        try {
            String clean = rawJson.trim();
            if (clean.startsWith("```")) {
                int nl = clean.indexOf('\n');
                int end = clean.lastIndexOf("```");
                if (nl > 0 && end > nl) clean = clean.substring(nl + 1, end).trim();
            }
            JsonNode root = json.readTree(clean);
            if (root == null || !root.isObject() || !root.path("phases").isArray()) return null;

            String title = stripHtml(root.path("title").asString("Lộ trình học tập: " + fallbackGoal));
            String target = stripHtml(root.path("targetGoal").asString(fallbackGoal));
            List<PlannedPhase> phases = new ArrayList<>();
            for (JsonNode pNode : root.path("phases")) {
                List<PlannedTask> tasks = new ArrayList<>();
                if (pNode.path("tasks").isArray()) {
                    for (JsonNode tNode : pNode.path("tasks")) {
                        String tTitle = stripHtml(tNode.path("title").asString(""));
                        if (tTitle.isBlank()) continue;
                        tasks.add(new PlannedTask(
                                tTitle,
                                stripHtml(tNode.path("objective").asString("")),
                                normalizeTaskType(tNode.path("taskType").asString("LESSON")),
                                Math.max(1, Math.min(40, tNode.path("estimatedHours").asInt(2)))
                        ));
                    }
                }
                if (tasks.isEmpty()) continue;
                phases.add(new PlannedPhase(
                        stripHtml(pNode.path("title").asString("Giai đoạn " + (phases.size() + 1))),
                        stripHtml(pNode.path("objective").asString("")),
                        stripHtml(pNode.path("prerequisites").asString("Không yêu cầu")),
                        Math.max(2, Math.min(200, pNode.path("estimatedHours").asInt(8))),
                        stripHtml(pNode.path("completionCriteria").asString("Hoàn thành toàn bộ nhiệm vụ và bài kiểm tra")),
                        stripHtml(pNode.path("expectedOutcome").asString("Nắm vững kiến thức cốt lõi của giai đoạn")),
                        tasks
                ));
            }
            return phases.isEmpty() ? null : new PlannedRoadmap(title, target, phases);
        } catch (Exception ex) {
            return null;
        }
    }

    private PlannedRoadmap buildFallbackPlan(String goal, int hoursPerWeek) {
        int unit = Math.max(2, Math.min(4, hoursPerWeek / 2));
        return new PlannedRoadmap(
                "Lộ trình học tập cá nhân hóa: " + goal,
                "Xây dựng nền tảng vững chắc, thực hành bài bản và hoàn thiện sản phẩm thực tế về " + goal,
                List.of(
                        new PlannedPhase("Giai đoạn 1: Nền tảng & Khái niệm cốt lõi",
                                "Hiểu bản chất, thuật ngữ và nguyên lý cơ bản của " + goal,
                                "Kiến thức đại cương cơ bản", unit * 3,
                                "Đạt tối thiểu 70% bài kiểm tra nền tảng",
                                "Giải thích và vận dụng được các khái niệm cốt lõi",
                                List.of(
                                        new PlannedTask("Tổng quan và khái niệm cốt lõi về " + goal, "Nắm rõ phạm vi, vai trò và kiến trúc tổng thể", "LESSON", unit),
                                        new PlannedTask("Bài tập củng cố nền tảng " + goal, "Áp dụng lý thuyết vào các tình huống cơ bản", "EXERCISE", unit),
                                        new PlannedTask("Kiểm tra đánh giá nền tảng", "Xác nhận mức độ hiểu kiến thức giai đoạn 1", "QUIZ", Math.max(1, unit / 2))
                                )),
                        new PlannedPhase("Giai đoạn 2: Chuyên sâu & Phương pháp thực hành",
                                "Phân tích kỹ thuật trọng tâm, quy trình và giải quyết bài toán thực tế về " + goal,
                                "Hoàn thành Giai đoạn 1", unit * 4,
                                "Hoàn thành bài tập thực hành và phân tích tình huống",
                                "Tự triển khai được các thành phần chính trong " + goal,
                                List.of(
                                        new PlannedTask("Nguyên lý và kỹ thuật trọng tâm trong " + goal, "Đào sâu cấu trúc và phương pháp cốt lõi", "LESSON", unit),
                                        new PlannedTask("Thực hành bài toán tình huống " + goal, "Xây dựng lời giải hoàn chỉnh theo từng bước", "EXERCISE", unit * 2),
                                        new PlannedTask("Đánh giá năng lực thực hành", "Kiểm tra khả năng phân tích và sửa lỗi", "QUIZ", Math.max(1, unit / 2))
                                )),
                        new PlannedPhase("Giai đoạn 3: Dự án tổng hợp & Tối ưu",
                                "Tích hợp kiến thức vào một dự án thực tế hoàn chỉnh về " + goal,
                                "Hoàn thành Giai đoạn 2", unit * 4,
                                "Hoàn thiện dự án, kiểm thử và tổng kết bài học",
                                "Sở hữu dự án cá nhân chứng minh năng lực thực chiến",
                                List.of(
                                        new PlannedTask("Thiết kế và lập kế hoạch dự án " + goal, "Xác định bài toán, tiêu chí và kiến trúc", "PROJECT", unit),
                                        new PlannedTask("Triển khai, đánh giá và tối ưu dự án", "Hoàn thiện sản phẩm và tự phản biện kỹ thuật", "PROJECT", unit * 2),
                                        new PlannedTask("Tổng kết và đánh giá đầu ra", "Rà soát khoảng trống kỹ năng và định hướng tiếp theo", "QUIZ", Math.max(1, unit / 2))
                                ))
                )
        );
    }

    public StructuredBlock toRoadmapStructuredBlock(Map<String, Object> detail) {
        return new StructuredBlock("learning_roadmap", String.valueOf(detail.getOrDefault("title", "Lộ trình học tập")), detail);
    }

    private Map<String, Object> toRoadmapSummaryDto(LearningRoadmapEntity r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("title", r.getTitle());
        m.put("targetGoal", r.getTargetGoal());
        m.put("careerTrack", r.getCareerTrack());
        m.put("major", r.getMajor());
        m.put("hoursPerWeek", r.getHoursPerWeek());
        m.put("estimatedWeeks", r.getEstimatedWeeks());
        m.put("estimatedTotalHours", r.getEstimatedTotalHours());
        m.put("status", r.getStatus());
        m.put("version", r.getVersion());
        m.put("currentPhaseOrder", r.getCurrentPhaseOrder());
        m.put("currentTaskId", r.getCurrentTaskId());
        m.put("progressPercent", r.getProgressPercent());
        m.put("estimateDisclaimer", "Thời lượng học là ước tính dựa trên quỹ thời gian bạn cung cấp.");
        m.put("updatedAt", r.getUpdatedAt() != null ? r.getUpdatedAt().toString() : null);
        return m;
    }

    private Map<String, Object> toRoadmapDetailDto(LearningRoadmapEntity r) {
        Map<String, Object> m = toRoadmapSummaryDto(r);
        List<RoadmapPhaseEntity> phases = phaseRepository.findByRoadmapIdOrderByPhaseOrderAsc(r.getId());
        List<LearningTaskEntity> allTasks = taskRepository.findByRoadmapIdOrderByTaskOrderAsc(r.getId());
        Map<Long, List<Map<String, Object>>> tasksByPhase = new LinkedHashMap<>();
        for (LearningTaskEntity t : allTasks) {
            tasksByPhase.computeIfAbsent(t.getPhaseId(), k -> new ArrayList<>()).add(toTaskDto(t));
        }
        List<Map<String, Object>> phaseDtos = new ArrayList<>();
        for (RoadmapPhaseEntity p : phases) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", p.getId());
            pm.put("phaseOrder", p.getPhaseOrder());
            pm.put("title", p.getTitle());
            pm.put("objective", p.getObjective());
            pm.put("prerequisites", p.getPrerequisites());
            pm.put("estimatedHours", p.getEstimatedHours());
            pm.put("completionCriteria", p.getCompletionCriteria());
            pm.put("expectedOutcome", p.getExpectedOutcome());
            pm.put("tasks", tasksByPhase.getOrDefault(p.getId(), List.of()));
            phaseDtos.add(pm);
        }
        m.put("phases", phaseDtos);
        m.put("versions", versionRepository.findByRoadmapIdOrderByVersionNumberDesc(r.getId()).stream()
                .limit(5)
                .map(v -> Map.of("version", v.getVersionNumber(), "reason", v.getChangeReason(),
                        "createdAt", v.getCreatedAt() != null ? v.getCreatedAt().toString() : ""))
                .toList());
        return m;
    }

    private Map<String, Object> toTaskDto(LearningTaskEntity t) {
        Map<String, Object> tm = new LinkedHashMap<>();
        tm.put("id", t.getId());
        tm.put("phaseId", t.getPhaseId());
        tm.put("taskOrder", t.getTaskOrder());
        tm.put("weekNumber", t.getWeekNumber());
        tm.put("title", t.getTitle());
        tm.put("objective", t.getObjective());
        tm.put("taskType", t.getTaskType());
        tm.put("status", t.getStatus());
        tm.put("estimatedHours", t.getEstimatedHours());
        tm.put("quizScore", t.getQuizScore());
        tm.put("notes", t.getNotes());
        tm.put("resources", parseResourcesQuietly(t.getResourcesJson()));
        return tm;
    }

    private String serializeQuietly(Object o) {
        try { return json.writeValueAsString(o); } catch (Exception e) { return "[]"; }
    }

    private List<Map<String, Object>> parseResourcesQuietly(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            JsonNode arr = json.readTree(raw);
            if (arr == null || !arr.isArray()) return List.of();
            List<Map<String, Object>> list = new ArrayList<>();
            for (JsonNode n : arr) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("documentId", n.path("documentId").asLong());
                m.put("title", n.path("title").asString(""));
                m.put("pageNumber", n.has("pageNumber") && !n.path("pageNumber").isNull() ? n.path("pageNumber").asInt() : null);
                m.put("section", n.path("section").asString(""));
                m.put("url", n.path("url").asString(""));
                list.add(m);
            }
            return list;
        } catch (Exception e) {
            return List.of();
        }
    }

    private static String normalizeTaskType(String raw) {
        if (raw == null) return LearningTaskEntity.TYPE_LESSON;
        String up = raw.trim().toUpperCase(Locale.ROOT);
        return Set.of("LESSON", "EXERCISE", "QUIZ", "PROJECT").contains(up) ? up : LearningTaskEntity.TYPE_LESSON;
    }

    private static String normalizeTaskStatus(String raw) {
        String up = raw.trim().toUpperCase(Locale.ROOT);
        if (Set.of("NOT_STARTED", "IN_PROGRESS", "COMPLETED", "NEEDS_REVIEW", "PAUSED", "QUIZ_PASSED").contains(up)) {
            return up;
        }
        throw new AssistantFailure(400, "INVALID_TASK_STATUS", "Trạng thái nhiệm vụ không hợp lệ.");
    }

    private static String stripHtml(String s) {
        return s == null ? "" : s.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        String c = stripHtml(s);
        return c.length() <= max ? c : c.substring(0, max).trim();
    }

    record PlannedTask(String title, String objective, String taskType, int estimatedHours) {}
    record PlannedPhase(String title, String objective, String prerequisites, int estimatedHours,
                        String completionCriteria, String expectedOutcome, List<PlannedTask> tasks) {}
    record PlannedRoadmap(String title, String targetGoal, List<PlannedPhase> phases) {}
}
