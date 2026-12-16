package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.mentor.MentorDtos.*;
import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Điều phối các tương tác Learning Mentor trong luồng chatbot:
 * - Nhận diện intent học tập chuyên biệt (tạo lộ trình, tiếp tục bài học, đánh giá trình độ, tư vấn nghề nghiệp).
 * - Tái sử dụng RAG Hybrid Search cho học liệu thật, không bịa tài liệu/lương/thị trường lao động.
 * - Trả về StructuredBlock đã kiểm soát + Markdown fallback sạch.
 * - Quan sát hội thoại thường để cập nhật InterestDetection và ProactiveRecommendation mà không ảnh hưởng câu trả lời chính.
 */
@Service
public class MentorChatOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(MentorChatOrchestrator.class);

    private static final Pattern ROADMAP_INTENT = Pattern.compile(
            "\\b(xay dung lo trinh|tao lo trinh|lap lo trinh|lo trinh hoc|learning roadmap|ke hoach hoc tap|study plan"
            + "|soan (?:mot )?khoa hoc|tao (?:mot )?khoa hoc|thiet ke (?:mot )?khoa hoc|xay dung (?:mot )?khoa hoc|lap (?:mot )?khoa hoc|de cuong khoa hoc|khoa hoc ve|syllabus|curriculum|course outline)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTINUE_INTENT = Pattern.compile(
            "\\b(tiep tuc bai hoc|hoc tiep|bat dau bai hoc dau tien|bai hoc tiep theo|continue lesson|tien do hoc tap)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ASSESSMENT_INTENT = Pattern.compile(
            "\\b(kiem tra trinh do|danh gia trinh do|bai kiem tra ngan|skill gap|khoang trong ky nang|test nang luc)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CAREER_INTENT = Pattern.compile(
            "\\b(tu van nghe nghiep|dinh huong nghe nghiep|chon nghe|career advice|career path|nen theo huong nao)\\b",
            Pattern.CASE_INSENSITIVE);

    private final LearningProfileService profileService;
    private final InterestDetectionService interestService;
    private final SkillGapAnalysisService skillGapService;
    private final LearningRoadmapService roadmapService;
    private final LearningResourceService resourceService;
    private final ProactiveRecommendationService proactiveService;
    private final QuestionNormalizer normalizer;
    private ContextualTutorService contextualTutorService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setContextualTutorService(ContextualTutorService contextualTutorService) {
        this.contextualTutorService = contextualTutorService;
    }

    public MentorChatOrchestrator(
            LearningProfileService profileService,
            InterestDetectionService interestService,
            SkillGapAnalysisService skillGapService,
            LearningRoadmapService roadmapService,
            LearningResourceService resourceService,
            ProactiveRecommendationService proactiveService,
            QuestionNormalizer normalizer
    ) {
        this.profileService = profileService;
        this.interestService = interestService;
        this.skillGapService = skillGapService;
        this.roadmapService = roadmapService;
        this.resourceService = resourceService;
        this.proactiveService = proactiveService;
        this.normalizer = normalizer;
    }

    /**
     * Kiểm tra xem câu hỏi có thuộc phạm vi cá nhân hóa/mentor hay không (để không dùng chung shared cache giữa các tài khoản).
     */
    public boolean isPersonalizedMentorQuery(String question) {
        if (question == null || question.isBlank()) return false;
        String folded = normalizer.stripDiacritics(normalizer.normalize(question));
        boolean wantsRoadmap = ROADMAP_INTENT.matcher(folded).find()
                && !ContextAwareLearningIntent.isConceptOrReferenceToRoadmap(folded);
        return wantsRoadmap
                || ContextAwareLearningIntent.isProgressRequest(folded)
                || CONTINUE_INTENT.matcher(folded).find()
                || ASSESSMENT_INTENT.matcher(folded).find()
                || CAREER_INTENT.matcher(folded).find();
    }

    /**
     * Xử lý các yêu cầu Learning Mentor & AI Tutor có ngữ cảnh hội thoại (Context Awareness).
     * Ưu tiên AI Tutor Mode khi người dùng tham chiếu tuần/phần/bài trong giáo trình vừa tạo hoặc lộ trình đang học.
     */
    public MentorChatResult tryHandleContextualTurn(
            long userId,
            String sessionId,
            String question,
            List<com.hieu.edurepo.assistant.service.ConversationService.GlobalTurn> recentTurns) {
        if (question == null || question.isBlank()) {
            return MentorChatResult.notHandled();
        }
        if (contextualTutorService != null) {
            var tutor = contextualTutorService.tryHandle(userId, sessionId, question, recentTurns);
            if (tutor.handled()) {
                return tutor.result();
            }
        }
        if (userId > 0 && isPersonalizedMentorQuery(question)) {
            return tryHandleMentorIntent(userId, sessionId, question);
        }
        return MentorChatResult.notHandled();
    }

    /**
     * Xử lý các yêu cầu Learning Mentor trực tiếp trong luồng chat.
     * Trả về {@link MentorChatResult#notHandled()} nếu đây là câu hỏi RAG/catalog/MCP thông thường.
     */
    public MentorChatResult tryHandleMentorIntent(long userId, String sessionId, String question) {
        if (userId <= 0 || question == null || question.isBlank()) {
            return MentorChatResult.notHandled();
        }
        String folded = normalizer.stripDiacritics(normalizer.normalize(question));

        if (CONTINUE_INTENT.matcher(folded).find()) {
            return handleContinueLesson(userId);
        }
        if (ROADMAP_INTENT.matcher(folded).find()
                && !ContextAwareLearningIntent.isConceptOrReferenceToRoadmap(folded)) {
            return handleRoadmapRequest(userId, question, folded);
        }
        if (ASSESSMENT_INTENT.matcher(folded).find()) {
            return handleSkillAssessment(userId, question, folded);
        }
        if (CAREER_INTENT.matcher(folded).find()) {
            return handleCareerAdvice(userId, question);
        }
        return MentorChatResult.notHandled();
    }

    /**
     * Quan sát lượt hỏi đáp thông thường (khi bật long-term memory) để cập nhật sở thích
     * và trả về gợi ý chủ động (nếu đạt ngưỡng và không vi phạm cooldown/dismissed).
     */
    public List<StructuredBlock> observeAndSuggestProactively(long userId, String sessionId, String question) {
        if (userId <= 0 || question == null || question.isBlank()) return List.of();
        try {
            Optional<UserInterestEntity> interest = interestService.observeInteraction(userId, sessionId, question);
            if (interest.isPresent()) {
                skillGapService.noteMentionedSkill(userId, interest.get().getTopicLabel());
                Optional<StructuredBlock> offer = proactiveService.evaluateProactiveOffer(userId, interest.get());
                if (offer.isPresent()) {
                    return List.of(offer.get());
                }
            }
        } catch (Exception ex) {
            log.debug("Mentor post-interaction observe skipped: {}", ex.getMessage());
        }
        return List.of();
    }

    private MentorChatResult handleRoadmapRequest(long userId, String question, String folded) {
        InterestDetectionService.DetectedTopic topic = interestService.detectTopic(question, folded);
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        String goal = topic != null ? topic.topicLabel()
                : (profile.getCareerGoal() != null && !profile.getCareerGoal().isBlank()
                    ? profile.getCareerGoal() : question.trim());

        Map<String, Object> roadmap = roadmapService.generateAndSaveRoadmap(userId,
                new GenerateRoadmapRequest(goal, profile.getCareerGoal(), profile.getMajor(),
                        profile.getHoursPerWeek(), profile.getLearningStyle(), true));

        List<ResourceRef> resources = resourceService.findGroundedResources(goal, 4);
        List<StructuredBlock> blocks = new ArrayList<>();
        blocks.add(roadmapService.toRoadmapStructuredBlock(roadmap));
        blocks.add(resourceService.buildResourceBlock(goal, resources));
        Map<String, Object> startFirstPayload = new LinkedHashMap<>();
        startFirstPayload.put("roadmapId", roadmap.get("id"));
        Map<String, Object> adjustHoursPayload = new LinkedHashMap<>();
        adjustHoursPayload.put("roadmapId", roadmap.get("id"));
        blocks.add(new StructuredBlock("suggested_actions", "Bạn muốn bắt đầu từ đâu?", Map.of(
                "actions", List.of(
                        new SuggestedAction("start_first", "Bắt đầu bài học đầu tiên", "SEND_PROMPT",
                                "Bắt đầu bài học đầu tiên trong lộ trình của tôi", startFirstPayload),
                        new SuggestedAction("take_quiz", "Kiểm tra trình độ trước", "SEND_PROMPT",
                                "Tạo bài kiểm tra ngắn đánh giá trình độ của tôi về " + goal, Map.of()),
                        new SuggestedAction("adjust_hours", "Điều chỉnh số giờ học/tuần", "OPEN_MENTOR_PANEL",
                                "", adjustHoursPayload)
                )
        )));

        List<UserInterestEntity> interests = interestService.selectRelevantInterests(userId, goal, 3);
        List<String> recentTopics = interests.stream()
                .map(UserInterestEntity::getTopicLabel)
                .filter(Objects::nonNull)
                .filter(label -> !label.equalsIgnoreCase(goal))
                .limit(3)
                .toList();

        StringBuilder md = new StringBuilder();
        md.append("### Lộ trình / Khóa học cá nhân hóa đã sẵn sàng\n\n")
                .append("- Chủ đề: ").append(roadmap.get("title")).append("\n")
                .append("- Ước tính thời lượng: ~").append(roadmap.get("estimatedWeeks")).append(" tuần (~")
                .append(roadmap.get("estimatedTotalHours")).append(" giờ với quỹ thời gian ")
                .append(roadmap.get("hoursPerWeek")).append(" giờ/tuần)\n");
        if (!recentTopics.isEmpty()) {
            md.append("- Kết hợp từ các chủ đề bạn đã quan tâm: ").append(String.join(", ", recentTopics)).append("\n");
        }
        md.append("\nBạn muốn bắt đầu bài học đầu tiên, kiểm tra trình độ hiện tại hay điều chỉnh quỹ thời gian học?");

        return new MentorChatResult(true, md.toString(), "LEARNING_ROADMAP", blocks, List.of());
    }

    @SuppressWarnings("unchecked")
    private MentorChatResult handleContinueLesson(long userId) {
        try {
            Map<String, Object> ctx = roadmapService.getContinueContext(userId, null);
            Map<String, Object> task = (Map<String, Object>) ctx.get("task");
            List<StructuredBlock> blocks = new ArrayList<>();
            Map<String, Object> progressPayload = new LinkedHashMap<>();
            progressPayload.put("roadmapId", ctx.get("roadmapId"));
            progressPayload.put("roadmapTitle", ctx.get("roadmapTitle"));
            progressPayload.put("progressPercent", ctx.get("progressPercent"));
            progressPayload.put("hoursPerWeek", ctx.get("hoursPerWeek"));
            progressPayload.put("estimatedWeeks", ctx.get("estimatedWeeks"));
            blocks.add(new StructuredBlock("progress", "Tiến độ lộ trình hiện tại", progressPayload));
            if (task != null) {
                blocks.add(new StructuredBlock("learning_task", "Bài học tiếp theo của bạn", task));
                String taskTitle = Objects.toString(task.get("title"), "Bài học tiếp theo");
                List<ResourceRef> resources = resourceService.findGroundedResources(taskTitle, 3);
                blocks.add(resourceService.buildResourceBlock(taskTitle, resources));
                Map<String, Object> markDonePayload = new LinkedHashMap<>();
                markDonePayload.put("taskId", task.get("id"));
                blocks.add(new StructuredBlock("suggested_actions", "Chu trình học cùng Gia sư AI", Map.of(
                        "actions", List.of(
                                new SuggestedAction("explain_theory", "Giải thích lý thuyết & ví dụ", "SEND_PROMPT",
                                        "Hãy giải thích dễ hiểu kèm ví dụ thực tế về: " + taskTitle, Map.of()),
                                new SuggestedAction("practice_ex", "Cho tôi bài tập thực hành", "SEND_PROMPT",
                                        "Hãy cho tôi 1 bài tập thực hành có hướng dẫn về: " + taskTitle, Map.of()),
                                new SuggestedAction("mark_done", "Đánh dấu hoàn thành bài này", "COMPLETE_TASK",
                                        "", markDonePayload)
                        )
                )));
                String md = "### Tiếp tục học: " + taskTitle + "\n\n"
                        + "- Lộ trình: " + ctx.get("roadmapTitle") + " (tiến độ thực tế: " + ctx.get("progressPercent") + "%)\n"
                        + "- Mục tiêu bài học: " + Objects.toString(task.get("objective"), "Nắm vững nội dung trọng tâm") + "\n\n"
                        + "Hãy chọn Giải thích lý thuyết & ví dụ, Làm bài tập thực hành hoặc Đánh dấu hoàn thành ngay bên dưới.";
                return new MentorChatResult(true, md, "CONTINUE_LESSON", blocks, List.of());
            }
            return new MentorChatResult(true, "Bạn đã hoàn thành toàn bộ nhiệm vụ trong lộ trình hiện tại!", "CONTINUE_LESSON", blocks, List.of());
        } catch (Exception ex) {
            return new MentorChatResult(true,
                    "Bạn chưa có lộ trình học tập đang hoạt động. Hãy cho tôi biết chủ đề hoặc mục tiêu bạn muốn học để tôi xây dựng lộ trình cá nhân hóa cho bạn.",
                    "CONTINUE_LESSON",
                    List.of(new StructuredBlock("suggested_actions", "Bắt đầu nhanh", Map.of(
                            "actions", List.of(
                                    new SuggestedAction("new_roadmap", "Tạo lộ trình học tập mới", "OPEN_MENTOR_PANEL", "", Map.of())
                            )
                    ))),
                    List.of());
        }
    }

    private MentorChatResult handleSkillAssessment(long userId, String question, String folded) {
        InterestDetectionService.DetectedTopic topic = interestService.detectTopic(question, folded);
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        String skillName = topic != null ? topic.topicLabel()
                : (profile.getCareerGoal() != null && !profile.getCareerGoal().isBlank()
                    ? profile.getCareerGoal()
                    : Objects.requireNonNullElse(profile.getCurrentFocusTopic(), "Chuyên môn hiện tại"));

        List<StructuredBlock> blocks = new ArrayList<>();
        blocks.add(skillGapService.buildSkillChartBlock(userId, "Hồ sơ kỹ năng hiện tại của bạn"));
        blocks.add(new StructuredBlock("quiz", "Bài kiểm tra nhanh đánh giá trình độ: " + skillName, Map.of(
                "skillName", skillName,
                "questions", List.of(
                        Map.of("id", 1, "question", "Mức độ tự tin của bạn khi giải thích các khái niệm cốt lõi của " + skillName + "?",
                                "options", List.of("Chưa từng tiếp xúc", "Hiểu sơ lược khái niệm", "Có thể giải thích và lấy ví dụ", "Áp dụng thành thạo trong dự án thực tế"),
                                "weights", List.of(20, 50, 75, 95)),
                        Map.of("id", 2, "question", "Bạn đã từng tự tay thực hành bài tập hoặc dự án liên quan đến " + skillName + " chưa?",
                                "options", List.of("Chưa từng", "Mới làm bài tập nhỏ theo hướng dẫn", "Tự làm được bài tập độc lập", "Đã xây dựng và tối ưu sản phẩm hoàn chỉnh"),
                                "weights", List.of(20, 55, 80, 95))
                ),
                "note", "Kết quả sẽ cập nhật hồ sơ kỹ năng của bạn để AI điều chỉnh độ khó bài học và lộ trình phù hợp."
        )));

        String md = "### Đánh giá khoảng trống kỹ năng: " + skillName + "\n\n"
                + "Hãy hoàn thành nhanh bài đánh giá bên dưới để hệ thống xác định chính xác trình độ hiện tại của bạn trước khi xây dựng hoặc điều chỉnh lộ trình.";
        return new MentorChatResult(true, md, "SKILL_ASSESSMENT", blocks, List.of());
    }

    private MentorChatResult handleCareerAdvice(long userId, String question) {
        UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
        String careerGoal = profile.getCareerGoal() != null ? profile.getCareerGoal().trim() : "";
        String interestAnchor = !careerGoal.isBlank() ? careerGoal : question;
        List<UserInterestEntity> interests = interestService.selectRelevantInterests(userId, interestAnchor, 3);
        List<String> topTopics = interests.stream()
                .limit(3)
                .map(UserInterestEntity::getTopicLabel)
                .toList();
        String focus = !careerGoal.isBlank() ? careerGoal
                : (!topTopics.isEmpty() ? String.join(", ", topTopics)
                    : (profile.getMajor() != null && !profile.getMajor().isBlank() ? profile.getMajor() : "lĩnh vực bạn đang tìm hiểu"));

        List<Map<String, Object>> tracks = List.of(
                Map.of("track", "Hướng Nghiên cứu & Chuyên sâu Học thuật",
                        "dailyWork", "Phân tích lý thuyết, đọc/tổng hợp tài liệu khoa học, thực nghiệm mô hình hoặc phương pháp mới.",
                        "coreSkills", "Tư duy phân tích, phương pháp nghiên cứu, trình bày học thuật, kiến thức nền vững.",
                        "estimatedTime", "Ước tính 6–12 tháng rèn luyện liên tục",
                        "projectIdea", "Báo cáo nghiên cứu hoặc đề tài phân tích chuyên sâu về " + focus),
                Map.of("track", "Hướng Ứng dụng & Triển khai Thực tế",
                        "dailyWork", "Xây dựng giải pháp/sản phẩm giải quyết bài toán cụ thể, kiểm thử và cải tiến quy trình.",
                        "coreSkills", "Thực hành công cụ chuyên ngành, giải quyết vấn đề, làm việc nhóm và quản lý dự án.",
                        "estimatedTime", "Ước tính 4–9 tháng kết hợp thực hành dự án",
                        "projectIdea", "Sản phẩm/ứng dụng mẫu giải quyết một bài toán thực tiễn về " + focus)
        );

        StructuredBlock comparison = new StructuredBlock("career_comparison", "So sánh định hướng phát triển liên quan đến " + focus, Map.of(
                "columns", List.of("Hướng đi", "Công việc thường thực hiện", "Kỹ năng trọng tâm", "Thời gian ước tính", "Dự án gợi ý"),
                "rows", tracks,
                "disclaimer", "Phân tích mang tính định hướng học tập, không cam kết mức lương hay nhu cầu tuyển dụng thị trường."
        ));

        String md = "### Gợi ý định hướng phát triển (" + focus + ")\n\n"
                + (!careerGoal.isBlank()
                    ? ("Dựa trên định hướng **" + careerGoal + "** bạn đã chọn trong hồ sơ cá nhân")
                    : ("Dựa trên thông tin hiện có trong hồ sơ của bạn"
                        + (topTopics.isEmpty() ? " (chưa có đủ dữ liệu sở thích xác nhận nên tôi trình bày 2 hướng tổng quan để bạn cân nhắc)" : "")))
                + ", bạn có thể so sánh các hướng đi bên dưới rồi chọn hướng muốn xây dựng lộ trình chi tiết.";

        return new MentorChatResult(true, md, "CAREER_ADVICE", List.of(comparison), List.of());
    }
}
