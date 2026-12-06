package com.hieu.edurepo.assistant.orchestration;

import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Adaptive Response Engine (Phase 8.3).
 * Tailors explanation depth, format blocks, and pedagogical directives from user profile,
 * detected intents, history depth, and question complexity — avoiding rigid one-size-fits-all templates.
 */
@Service
public class AdaptiveResponsePlanner {

    public enum ExplanationDepth {
        BASIC,
        INTERMEDIATE,
        DEEP_DIVE
    }

    public enum ResponseFormat {
        CONCISE_CONVERSATION,
        BASIC_EXPLANATION,
        DEEP_EXPLANATION,
        PRACTICAL_EXAMPLES,
        COMPARISON_TABLE,
        ARCHITECTURE_DIAGRAM,
        CODE_WALKTHROUGH,
        PRACTICE_EXERCISES,
        LEARNING_ROADMAP,
        KNOWLEDGE_SUMMARY
    }

    public record AdaptiveResponseDirective(
            ExplanationDepth depth,
            List<ResponseFormat> formats,
            String language,
            String majorContext,
            String goalContext,
            String systemInstructionAddendum
    ) {}

    public AdaptiveResponseDirective plan(
            MultiIntentClassifier.ClassificationResult intentResult,
            UserLearningProfileEntity learningProfile,
            int recentHistoryTurns,
            String rawQuestion
    ) {
        ExplanationDepth depth = resolveDepth(intentResult, learningProfile, rawQuestion);
        Set<ResponseFormat> formats = new LinkedHashSet<>();

        EnhancedIntent primary = intentResult.primaryIntent();
        switch (primary) {
            case CASUAL_CHAT -> formats.add(ResponseFormat.CONCISE_CONVERSATION);
            case TECH_COMPARISON -> {
                formats.add(ResponseFormat.COMPARISON_TABLE);
                formats.add(ResponseFormat.PRACTICAL_EXAMPLES);
            }
            case CODE_ANALYSIS -> {
                formats.add(ResponseFormat.CODE_WALKTHROUGH);
                formats.add(ResponseFormat.PRACTICAL_EXAMPLES);
            }
            case ROADMAP_BUILD -> {
                formats.add(ResponseFormat.LEARNING_ROADMAP);
                formats.add(ResponseFormat.PRACTICE_EXERCISES);
            }
            case EXAM_PREP, HOMEWORK_PRACTICE -> {
                formats.add(ResponseFormat.PRACTICE_EXERCISES);
                formats.add(ResponseFormat.KNOWLEDGE_SUMMARY);
            }
            case LEARN_PROGRAMMING -> {
                formats.add(depth == ExplanationDepth.BASIC ? ResponseFormat.BASIC_EXPLANATION : ResponseFormat.DEEP_EXPLANATION);
                formats.add(ResponseFormat.CODE_WALKTHROUGH);
                formats.add(ResponseFormat.PRACTICE_EXERCISES);
            }
            case SCIENTIFIC_RESEARCH -> {
                formats.add(ResponseFormat.DEEP_EXPLANATION);
                formats.add(ResponseFormat.KNOWLEDGE_SUMMARY);
            }
            case DOCUMENT_EXPLAIN -> {
                formats.add(depth == ExplanationDepth.DEEP_DIVE ? ResponseFormat.DEEP_EXPLANATION : ResponseFormat.BASIC_EXPLANATION);
                formats.add(ResponseFormat.KNOWLEDGE_SUMMARY);
            }
            default -> {
                formats.add(depth == ExplanationDepth.DEEP_DIVE ? ResponseFormat.DEEP_EXPLANATION : ResponseFormat.BASIC_EXPLANATION);
                formats.add(ResponseFormat.PRACTICAL_EXAMPLES);
            }
        }

        // Enrich formats from secondary intents and explicit user phrasing
        for (EnhancedIntent sec : intentResult.secondaryIntents()) {
            if (sec == EnhancedIntent.TECH_COMPARISON) formats.add(ResponseFormat.COMPARISON_TABLE);
            if (sec == EnhancedIntent.CODE_ANALYSIS) formats.add(ResponseFormat.CODE_WALKTHROUGH);
            if (sec == EnhancedIntent.HOMEWORK_PRACTICE || sec == EnhancedIntent.EXAM_PREP) {
                formats.add(ResponseFormat.PRACTICE_EXERCISES);
            }
            if (sec == EnhancedIntent.ROADMAP_BUILD) formats.add(ResponseFormat.LEARNING_ROADMAP);
        }

        String lower = rawQuestion == null ? "" : rawQuestion.toLowerCase(Locale.ROOT);
        if (lower.contains("sơ đồ") || lower.contains("so do") || lower.contains("kiến trúc") || lower.contains("diagram") || lower.contains("mermaid")) {
            formats.add(ResponseFormat.ARCHITECTURE_DIAGRAM);
        }
        if (lower.contains("tóm tắt") || lower.contains("tom tat") || lower.contains("summary")) {
            formats.add(ResponseFormat.KNOWLEDGE_SUMMARY);
        }

        String major = learningProfile != null && learningProfile.getMajor() != null ? learningProfile.getMajor() : "";
        String goal = learningProfile != null && learningProfile.getCareerGoal() != null ? learningProfile.getCareerGoal() : "";
        String language = intentResult.detectedLanguage();

        List<ResponseFormat> formatList = new ArrayList<>(formats);
        String addendum = buildInstructionAddendum(depth, formatList, language, major, goal, recentHistoryTurns);

        return new AdaptiveResponseDirective(depth, List.copyOf(formatList), language, major, goal, addendum);
    }

    private ExplanationDepth resolveDepth(
            MultiIntentClassifier.ClassificationResult intentResult,
            UserLearningProfileEntity profile,
            String rawQuestion
    ) {
        String lower = rawQuestion == null ? "" : rawQuestion.toLowerCase(Locale.ROOT);
        if (lower.contains("cơ bản") || lower.contains("co ban") || lower.contains("dễ hiểu") || lower.contains("cho người mới")) {
            return ExplanationDepth.BASIC;
        }
        if (lower.contains("chuyên sâu") || lower.contains("chuyen sau") || lower.contains("nâng cao")
                || lower.contains("architecture") || intentResult.primaryIntent() == EnhancedIntent.SCIENTIFIC_RESEARCH
                || intentResult.complexityScore() >= 7) {
            return ExplanationDepth.DEEP_DIVE;
        }
        if (profile != null) {
            String levelHint = ((profile.getAcademicYear() != null ? profile.getAcademicYear() : "") + " "
                    + (profile.getLearningStyle() != null ? profile.getLearningStyle() : "")).toUpperCase(Locale.ROOT);
            if (levelHint.contains("BEGINNER") || levelHint.contains("NĂM 1") || levelHint.contains("NAM 1") || levelHint.contains("CƠ BẢN")) {
                return ExplanationDepth.BASIC;
            }
            if (levelHint.contains("ADVANCED") || levelHint.contains("CAO HỌC") || levelHint.contains("DEEP") || levelHint.contains("RESEARCH")) {
                return ExplanationDepth.DEEP_DIVE;
            }
        }
        return ExplanationDepth.INTERMEDIATE;
    }

    private String buildInstructionAddendum(
            ExplanationDepth depth,
            List<ResponseFormat> formats,
            String language,
            String major,
            String goal,
            int recentHistoryTurns
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("[ADAPTIVE_STYLE] Ngôn ngữ trả lời: ").append("en".equals(language) ? "English" : "Tiếng Việt").append(". ");
        sb.append("Độ sâu giải thích: ").append(depth.name()).append(". ");
        if (!major.isBlank()) sb.append("Ngành học người dùng: ").append(major).append(". ");
        if (!goal.isBlank()) sb.append("Mục tiêu học tập: ").append(goal).append(". ");
        if (recentHistoryTurns > 0) sb.append("Kế thừa mạch hội thoại (").append(recentHistoryTurns).append(" lượt gần nhất), không lặp lại phần đã giải thích. ");
        sb.append("Cấu trúc linh hoạt nên kết hợp: ");
        sb.append(formats.stream().map(Enum::name).reduce((a, b) -> a + ", " + b).orElse("BASIC_EXPLANATION"));
        sb.append(". Không ép khuôn mẫu cố định nếu câu hỏi ngắn gọn.");
        return sb.toString();
    }
}
