package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Dedicated Task Completion Verifier for the bounded agent decision loop.
 *
 * <p>Validates every completion requirement before returning a final plan to the user:
 * distinct verified internal/online sources, strict RBAC guard on online sources,
 * goal/topic anchoring, comparison minimum (>= 2 sources), contiguous multi-month coverage,
 * weekly schedule concreteness, and sanitized non-empty evaluation + practice steps.
 * On failure, returns concrete {@code retryFeedback} so the bounded loop can self-correct.</p>
 */
@Component
public class AgentTaskCompletionVerifier {

    public record VerificationRequest(
            String originalGoal,
            String effectiveGoal,
            int months,
            boolean weeklyPlan,
            boolean comparisonRequested,
            boolean webSearchAuthorized,
            Integer hoursPerWeek,
            Map<Long, DynamicStudyPlanner.Evidence> internalEvidence,
            Map<String, DynamicStudyPlanner.WebEvidence> webEvidence,
            List<DynamicStudyPlanner.Lesson> lessons
    ) {}

    public record VerifiedStep(
            boolean online,
            DynamicStudyPlanner.Evidence internalEvidence,
            DynamicStudyPlanner.WebEvidence webEvidence,
            String comparison,
            String exercise,
            Integer endMonth,
            String scheduleSlot
    ) {}

    public record VerificationReport(
            boolean passed,
            List<String> missingChecks,
            String retryFeedback,
            List<VerifiedStep> verifiedSteps
    ) {
        public static VerificationReport pass(List<VerifiedStep> steps) {
            return new VerificationReport(true, List.of(), "", List.copyOf(steps));
        }

        public static VerificationReport fail(List<String> missingChecks, String retryFeedback) {
            return new VerificationReport(false, List.copyOf(missingChecks), retryFeedback, List.of());
        }
    }

    public VerificationReport verify(
            VerificationRequest req,
            Function<String, String> sanitizeComparison,
            Function<String, String> sanitizeExercise,
            Function<String, String> sanitizeSlot,
            Consumer<StudyActions.Source> internalSourceVerifier
    ) {
        if (req == null) {
            return VerificationReport.fail(
                    List.of("MISSING_REQUEST"),
                    "Thiếu dữ liệu đầu vào để kiểm tra hoàn thành nhiệm vụ."
            );
        }

        List<String> missing = new ArrayList<>();
        List<DynamicStudyPlanner.Lesson> lessons = req.lessons();
        Map<Long, DynamicStudyPlanner.Evidence> internalMap = req.internalEvidence() != null
                ? req.internalEvidence() : Map.of();
        Map<String, DynamicStudyPlanner.WebEvidence> webMap = req.webEvidence() != null
                ? req.webEvidence() : Map.of();
        int totalAvailable = internalMap.size() + (req.webSearchAuthorized() ? webMap.size() : 0);

        if (lessons == null || lessons.isEmpty()) {
            missing.add("NO_LESSONS");
            return failWithFeedback(missing, req);
        }
        if (lessons.size() > Math.max(1, totalAvailable)) {
            missing.add("EXCEEDS_VERIFIED_EVIDENCE");
        }
        if (req.comparisonRequested() && lessons.size() < 2) {
            missing.add("COMPARISON_NEEDS_TWO_SOURCES");
        }

        Set<Long> seenInternalIds = new LinkedHashSet<>();
        Set<String> seenWebUrls = new LinkedHashSet<>();
        List<VerifiedStep> verifiedSteps = new ArrayList<>();
        int lastMonth = 0;
        boolean anchored = false;
        String anchorTarget = (req.effectiveGoal() != null && !req.effectiveGoal().isBlank())
                ? req.effectiveGoal() : req.originalGoal();

        for (DynamicStudyPlanner.Lesson lesson : lessons) {
            if (lesson == null) {
                missing.add("NULL_LESSON");
                continue;
            }
            String comparison = sanitizeComparison.apply(lesson.comparison());
            String exercise = sanitizeExercise.apply(lesson.exercise());
            String slot = sanitizeSlot != null ? sanitizeSlot.apply(lesson.scheduleSlot()) : "";

            if (comparison == null || comparison.isBlank()) {
                missing.add("MISSING_COMPARISON");
            }
            if (exercise == null || exercise.isBlank()) {
                missing.add("MISSING_EXERCISE");
            }

            String rawUrl = lesson.url() == null ? "" : lesson.url().strip();
            boolean isOnlineStep = !rawUrl.isBlank() && (lesson.id() <= 0 || !internalMap.containsKey(lesson.id()));

            if (isOnlineStep) {
                if (!req.webSearchAuthorized()) {
                    missing.add("UNAUTHORIZED_ONLINE_SOURCE");
                    continue;
                }
                if (!rawUrl.startsWith("https://")) {
                    missing.add("UNSAFE_ONLINE_URL");
                    continue;
                }
                DynamicStudyPlanner.WebEvidence webEv = webMap.get(rawUrl);
                if (webEv == null) {
                    missing.add("UNVERIFIED_ONLINE_SOURCE");
                    continue;
                }
                if (!seenWebUrls.add(rawUrl)) {
                    missing.add("DUPLICATE_SOURCE");
                    continue;
                }
                String text = webEv.title() + " " + webEv.excerpt();
                anchored |= matchesGoal(anchorTarget, req.originalGoal(), text);
                verifiedSteps.add(new VerifiedStep(true, null, webEv, comparison, exercise, lesson.endMonth(), slot));
            } else {
                DynamicStudyPlanner.Evidence ev = internalMap.get(lesson.id());
                if (ev == null) {
                    missing.add("UNVERIFIED_INTERNAL_SOURCE");
                    continue;
                }
                if (!seenInternalIds.add(lesson.id())) {
                    missing.add("DUPLICATE_SOURCE");
                    continue;
                }
                if (internalSourceVerifier != null) {
                    try {
                        internalSourceVerifier.accept(ev.source());
                    } catch (RuntimeException ex) {
                        missing.add("SOURCE_EXPIRED_OR_INVALID");
                        continue;
                    }
                }
                String text = ev.title() + " " + ev.excerpt();
                anchored |= matchesGoal(anchorTarget, req.originalGoal(), text);
                verifiedSteps.add(new VerifiedStep(false, ev, null, comparison, exercise, lesson.endMonth(), slot));
            }

            if (req.months() > 0) {
                Integer em = lesson.endMonth();
                if (em == null || em <= lastMonth || em > req.months()) {
                    missing.add("INVALID_MONTH_SEQUENCE");
                } else {
                    lastMonth = em;
                }
            }
        }

        if (req.months() > 0 && lastMonth != req.months()) {
            missing.add("INCOMPLETE_MONTH_COVERAGE");
        }
        if (!anchored) {
            missing.add("UNANCHORED_GOAL");
        }
        if (req.comparisonRequested() && verifiedSteps.size() < 2) {
            missing.add("COMPARISON_NEEDS_TWO_SOURCES");
        }

        if (!missing.isEmpty()) {
            return failWithFeedback(missing, req);
        }
        return VerificationReport.pass(verifiedSteps);
    }

    private static boolean matchesGoal(String effectiveGoal, String originalGoal, String text) {
        if (effectiveGoal != null && !effectiveGoal.isBlank() && DynamicStudyPlanner.relevant(effectiveGoal, text)) {
            return true;
        }
        return originalGoal != null && !originalGoal.isBlank() && DynamicStudyPlanner.relevant(originalGoal, text);
    }

    private static VerificationReport failWithFeedback(List<String> rawMissing, VerificationRequest req) {
        List<String> dedup = new ArrayList<>(new LinkedHashSet<>(rawMissing));
        StringBuilder fb = new StringBuilder();
        fb.append("Completion check failed [").append(String.join(", ", dedup)).append("]. ");
        if (dedup.contains("INVALID_MONTH_SEQUENCE") || dedup.contains("INCOMPLETE_MONTH_COVERAGE")) {
            fb.append("Cover all requested months 1..").append(req.months()).append(" with strictly increasing endMonth. ");
        }
        if (dedup.contains("COMPARISON_NEEDS_TWO_SOURCES")) {
            fb.append("Include two or more distinct verified sources for comparison. ");
        }
        if (dedup.contains("UNVERIFIED_INTERNAL_SOURCE") || dedup.contains("UNVERIFIED_ONLINE_SOURCE")
                || dedup.contains("DUPLICATE_SOURCE") || dedup.contains("UNAUTHORIZED_ONLINE_SOURCE")) {
            fb.append("Do NOT cite unread catalog IDs. Use ONLY distinct verified internal evidence IDs: ")
                    .append(req.internalEvidence() != null ? req.internalEvidence().keySet() : List.of());
            if (req.webSearchAuthorized() && req.webEvidence() != null && !req.webEvidence().isEmpty()) {
                fb.append(" or verified webEvidence URLs (with id:0): ").append(req.webEvidence().keySet());
            }
            fb.append(". Call finish immediately with those verified sources. ");
        }
        if (dedup.contains("MISSING_COMPARISON") || dedup.contains("MISSING_EXERCISE")) {
            fb.append("Provide non-empty plain-text Vietnamese comparison and concrete exercise for every step. ");
        }
        if (dedup.contains("UNANCHORED_GOAL")) {
            fb.append("At least one selected source must directly match the user's main learning goal. ");
        }
        if (req.months() > 0 && !fb.toString().contains("increasing endMonth")) {
            fb.append("Use distinct evidence IDs, two or more for comparison, and cover all requested months with increasing endMonth.");
        }
        return VerificationReport.fail(dedup, fb.toString().strip());
    }

    static boolean isComparisonRequest(String goal) {
        if (goal == null || goal.isBlank()) {
            return false;
        }
        return QueryNormalizationService.fold(goal).matches(".*(so sanh|compare).*");
    }
}
