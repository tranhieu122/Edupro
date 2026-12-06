package com.hieu.edurepo.assistant.cache;

import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Set;

/**
 * Enforces strict semantic guardrails so high cosine similarity NEVER causes false-positive reuse
 * when factual constraints differ (versions, durations, counts, negations, question frame, or tech stack).
 */
@Component
public class SemanticConstraintValidator {

    public record ValidationResult(boolean compatible, String reason) {
        public static ValidationResult ok() { return new ValidationResult(true, "OK"); }
        public static ValidationResult reject(String reason) { return new ValidationResult(false, reason); }
    }

    public ValidationResult validate(
            QuestionNormalizer.SemanticConstraints incoming,
            QuestionNormalizer.SemanticConstraints cached
    ) {
        if (incoming == null || cached == null) {
            return ValidationResult.reject("MISSING_CONSTRAINTS");
        }

        // 1. Tech versions must match strictly (e.g. Spring Boot 2 vs Spring Boot 3)
        if (!Objects.equals(incoming.techVersions(), cached.techVersions())) {
            return ValidationResult.reject("TECH_VERSION_MISMATCH");
        }

        // 2. Durations must match strictly (e.g. 30 ngày vs 6 tháng)
        if (!Objects.equals(incoming.durations(), cached.durations())) {
            return ValidationResult.reject("DURATION_MISMATCH");
        }

        // 3. Explicit numbers must match (e.g. top 3 vs top 10, Java 17 vs Java 21)
        if (!Objects.equals(incoming.numbers(), cached.numbers())) {
            return ValidationResult.reject("NUMBER_MISMATCH");
        }

        // 4. Negation polarity must match
        if (incoming.hasNegation() != cached.hasNegation()) {
            return ValidationResult.reject("NEGATION_MISMATCH");
        }

        // 5. Question frame compatibility (e.g. YES_NO vs WHY_NOT, COMPARE vs DEFINITION)
        if (!areFramesCompatible(incoming.questionFrame(), cached.questionFrame())) {
            return ValidationResult.reject("QUESTION_FRAME_MISMATCH:" + incoming.questionFrame() + "!=" + cached.questionFrame());
        }

        // 6. Core technologies must match (e.g. Java vs Python)
        if (!areTechnologiesCompatible(incoming.technologies(), cached.technologies())) {
            return ValidationResult.reject("TECHNOLOGY_MISMATCH");
        }

        // 7. Skill level must not conflict when explicitly specified (e.g. BEGINNER vs ADVANCED)
        if (!areSkillLevelsCompatible(incoming.skillLevel(), cached.skillLevel())) {
            return ValidationResult.reject("SKILL_LEVEL_MISMATCH:" + incoming.skillLevel() + "!=" + cached.skillLevel());
        }

        return ValidationResult.ok();
    }

    private boolean areSkillLevelsCompatible(String s1, String s2) {
        String a = (s1 == null || s1.isBlank()) ? "ANY" : s1;
        String b = (s2 == null || s2.isBlank()) ? "ANY" : s2;
        if ("ANY".equals(a) || "ANY".equals(b)) return true;
        return Objects.equals(a, b);
    }

    private boolean areFramesCompatible(String f1, String f2) {
        if (Objects.equals(f1, f2)) return true;
        // ROADMAP and RECOMMEND are closely related learning-advice frames only if similarity is high
        if (("ROADMAP".equals(f1) && "GENERAL".equals(f2)) || ("GENERAL".equals(f1) && "ROADMAP".equals(f2))) {
            return true;
        }
        // Strict separation for analytical/factual frames
        return false;
    }

    private boolean areTechnologiesCompatible(Set<String> t1, Set<String> t2) {
        if (t1.isEmpty() && t2.isEmpty()) return true;
        return Objects.equals(t1, t2);
    }
}
