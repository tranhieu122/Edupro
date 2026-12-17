package com.hieu.edurepo.assistant.mentor;

import java.util.List;
import java.util.Map;

/**
 * DTOs và cấu trúc dữ liệu (Structured Output) cho AI Learning Mentor.
 * Frontend chỉ render các block có {@code type} thuộc danh sách được kiểm soát, không thực thi HTML/JS từ AI.
 */
public final class MentorDtos {

    private MentorDtos() {}

    public static final java.util.Set<String> ALLOWED_BLOCK_TYPES = java.util.Set.of(
            "text", "table", "learning_roadmap", "learning_timeline",
            "career_comparison", "skill_assessment", "skill_chart",
            "resource_list", "learning_task", "quiz", "checklist",
            "progress", "suggested_actions", "memory_confirmation", "agent_trace"
    );

    public record StructuredBlock(
            String type,
            String title,
            Map<String, Object> payload
    ) {}

    public record SuggestedAction(
            String id,
            String label,
            String actionType,
            String prompt,
            Map<String, Object> params
    ) {}

    public record ResourceRef(
            Long documentId,
            String title,
            Integer pageNumber,
            String section,
            String url,
            String snippet
    ) {}

    public record GenerateRoadmapRequest(
            String targetGoal,
            String careerTrack,
            String major,
            Integer hoursPerWeek,
            String learningStyle,
            Boolean saveImmediately
    ) {}

    public record UpdateProfileRequest(
            String major,
            String academicYear,
            String careerGoal,
            String careerGoalStatus,
            Integer hoursPerWeek,
            String learningStyle,
            Boolean proactiveSuggestionsEnabled
    ) {}

    public record UpdateTaskRequest(
            String status,
            Double quizScore,
            String notes
    ) {}

    public record UpdateScheduleRequest(
            Integer hoursPerWeek,
            String reason
    ) {}

    public record QuizSubmissionRequest(
            String skillName,
            Double scorePercent,
            Long taskId,
            String sessionId
    ) {}

    public record MentorChatResult(
            boolean handled,
            String answerMarkdown,
            String intent,
            List<StructuredBlock> structuredBlocks,
            List<com.hieu.edurepo.assistant.dto.AssistantData.Source> sources
    ) {
        public static MentorChatResult notHandled() {
            return new MentorChatResult(false, null, null, List.of(), List.of());
        }
    }
}
