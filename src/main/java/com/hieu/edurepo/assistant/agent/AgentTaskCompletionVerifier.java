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

        boolean beginnerGoal = isBeginnerGoal(req.originalGoal()) || isBeginnerGoal(req.effectiveGoal());
        if (beginnerGoal && req.months() >= 2 && !verifiedSteps.isEmpty()) {
            VerifiedStep first = verifiedSteps.get(0);
            String firstTitle = sourceTitleOf(first);
            if (isAdvancedOrSpecializedSourceForIntro(firstTitle, anchorTarget)) {
                missing.add("ADVANCED_SOURCE_IN_INTRO_MONTH");
            }
        }

        for (VerifiedStep step : verifiedSteps) {
            if (!sourceSupportsStepTopic(step, anchorTarget)) {
                missing.add("SOURCE_TOPIC_MISMATCH");
                break;
            }
        }

        if (req.months() >= 6 && QueryNormalizationService.fold(anchorTarget).matches(".*\\bjava back ?end\\b.*")) {
            String plan = QueryNormalizationService.fold(verifiedSteps.stream()
                    .map(step -> step.comparison() + " " + step.exercise()).collect(java.util.stream.Collectors.joining(" ")));
            if (!plan.matches(".*\\b(oop|huong doi tuong|java core|java co ban)\\b.*")) missing.add("JAVA_OOP");
            if (!plan.matches(".*\\b(sql|mysql|postgresql|jdbc)\\b.*")) missing.add("SQL");
            if (!plan.matches(".*\\b(http|rest|restful)\\b.*")) missing.add("HTTP_REST");
            if (!plan.contains("spring boot")) missing.add("SPRING_BOOT");
            if (!plan.matches(".*\\b(kiem thu|junit|test|testing|tests)\\b.*")) missing.add("TESTING");
            if (!plan.matches(".*\\b(trien khai|deploy|docker|deployment)\\b.*")) missing.add("DEPLOYMENT");

            int javaIdx = firstStepIndexMatching(verifiedSteps, ".*\\b(oop|huong doi tuong|java core|java co ban|nhap mon java|lap trinh java)\\b.*");
            int sqlIdx = firstStepIndexMatching(verifiedSteps, ".*\\b(sql|mysql|postgresql|jdbc|csdl|co so du lieu)\\b.*");
            int springIdx = firstStepIndexMatching(verifiedSteps, ".*\\bspring\\s*boot\\b.*");
            int testDeployFirstIdx = firstStepIndexMatching(verifiedSteps, ".*\\b(kiem thu|junit|test|testing|tests|trien khai|deploy|docker|deployment)\\b.*");
            int testDeployLastIdx = lastStepIndexMatching(verifiedSteps, ".*\\b(kiem thu|junit|test|testing|tests|trien khai|deploy|docker|deployment|du an)\\b.*");
            if (javaIdx > 0 || (javaIdx >= 0 && springIdx >= 0 && javaIdx > springIdx)
                    || (sqlIdx >= 0 && springIdx >= 0 && sqlIdx > springIdx)
                    || (springIdx >= 0 && testDeployFirstIdx >= 0 && testDeployFirstIdx < springIdx)
                    || (springIdx >= 0 && testDeployLastIdx >= 0 && springIdx > testDeployLastIdx)) {
                missing.add("INVALID_LEARNING_ORDER");
            }
        }
        if (req.webSearchAuthorized() && DynamicStudyPlanner.isExplicitOnlineSupplementRequested(req.originalGoal())
                && seenWebUrls.isEmpty()) missing.add("MISSING_REQUESTED_ONLINE_SOURCE");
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
        if (dedup.contains("ADVANCED_SOURCE_IN_INTRO_MONTH")) {
            fb.append("Do NOT assign an advanced, enterprise, security, or reference-only manual to Month 1 for a beginner; start Month 1 with an introductory Java/OOP textbook. ");
        }
        if (dedup.contains("INVALID_LEARNING_ORDER")) {
            fb.append("Order lessons logically: Month 1 Java/OOP first -> SQL and HTTP/REST -> Spring Boot -> testing, deployment, and final project. ");
        }
        if (dedup.contains("SOURCE_TOPIC_MISMATCH")) {
            fb.append("Every lesson's attached source title/excerpt must genuinely support that phase's topic (do not attach unrelated language or theory books to a phase). ");
        }
        List<String> pillars = new ArrayList<>();
        if (dedup.contains("JAVA_OOP")) pillars.add("Java OOP");
        if (dedup.contains("SQL")) pillars.add("SQL");
        if (dedup.contains("HTTP_REST")) pillars.add("REST API");
        if (dedup.contains("SPRING_BOOT")) pillars.add("Spring Boot");
        if (dedup.contains("TESTING")) pillars.add("kiểm thử phần mềm");
        if (dedup.contains("DEPLOYMENT")) pillars.add("Docker triển khai");
        if (!pillars.isEmpty()) {
            fb.append("Roadmap lacks pillars ").append(pillars)
              .append(". If toolsLeft >= 2 and none of them were searched yet, call search_and_read with keyword for ONE missing pillar now (e.g. \"")
              .append(pillars.get(0)).append("\"); otherwise cover it with an already verified source or webEvidence URL. Do not repeat a failed finish unchanged. ");
        }
        if (dedup.contains("MISSING_REQUESTED_ONLINE_SOURCE")) {
            fb.append("Include a directly relevant verified webEvidence URL or clarify if unavailable. ");
        }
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

    private static boolean isBeginnerGoal(String text) {
        if (text == null || text.isBlank()) return false;
        return QueryNormalizationService.fold(text).matches(".*\\b(nguoi moi|moi bat dau|tu con so 0|tu dau|beginner|nhap mon)\\b.*");
    }

    private static String sourceTitleOf(VerifiedStep step) {
        if (step.online() && step.webEvidence() != null) return step.webEvidence().title();
        if (!step.online() && step.internalEvidence() != null) return step.internalEvidence().title();
        return "";
    }

    private static String sourceTextOf(VerifiedStep step) {
        if (step.online() && step.webEvidence() != null) {
            return step.webEvidence().title() + " " + step.webEvidence().excerpt();
        }
        if (!step.online() && step.internalEvidence() != null) {
            return step.internalEvidence().title() + " " + step.internalEvidence().excerpt();
        }
        return "";
    }

    private static boolean isAdvancedOrSpecializedSourceForIntro(String title, String goal) {
        String ft = QueryNormalizationService.fold(title);
        if (ft.isBlank()) return false;
        if (ft.matches(".*\\b(spring\\s*batch|spring\\s*security|microservices|kubernetes|k8s|docker|nist\\s*sp|enterprise|reference\\s*documentation|nang\\s*cao|chuyen\\s*sau|advanced|low[ -]?code)\\b.*")) {
            return true;
        }
        String fg = QueryNormalizationService.fold(goal != null ? goal : "");
        return ft.contains("spring boot") && !fg.contains("spring boot");
    }

    private static boolean sourceSupportsStepTopic(VerifiedStep step, String goal) {
        String src = QueryNormalizationService.fold(sourceTextOf(step));
        String body = QueryNormalizationService.fold(step.comparison() + " " + step.exercise());
        if (src.isBlank() || body.isBlank()) return false;
        // Reject obvious cross-domain / cross-language mismatches
        if (src.matches(".*\\b(javascript|laravel|ke toan|dia chat|low[ -]?code)\\b.*")
                && !body.matches(".*\\b(javascript|laravel|ke toan|dia chat|low[ -]?code)\\b.*")) {
            return false;
        }
        // Check shared meaningful domain tokens (>= 3 chars) between source and step text
        Set<String> srcTokens = domainTokens(src);
        Set<String> bodyTokens = domainTokens(body);
        if (srcTokens.stream().anyMatch(bodyTokens::contains)) return true;
        // Allow canonical Vietnamese <-> English equivalences for core backend pillars
        boolean srcJava = src.matches(".*\\b(java|oop|huong doi tuong|programming|lap trinh)\\b.*");
        boolean bodyJava = body.matches(".*\\b(java|oop|huong doi tuong|lap trinh|class|lop)\\b.*");
        if (srcJava && bodyJava) return true;
        boolean srcSql = src.matches(".*\\b(sql|mysql|postgresql|postgres|database|csdl|jdbc|truy van)\\b.*");
        boolean bodySql = body.matches(".*\\b(sql|mysql|postgresql|postgres|database|csdl|jdbc|truy van)\\b.*");
        if (srcSql && bodySql) return true;
        boolean srcHttp = src.matches(".*\\b(http|https|rest|restful|api|web|mdn)\\b.*");
        boolean bodyHttp = body.matches(".*\\b(http|https|rest|restful|api|web|spring)\\b.*");
        if (srcHttp && bodyHttp) return true;
        boolean srcSpring = src.matches(".*\\b(spring|boot|jpa|hibernate)\\b.*");
        boolean bodySpring = body.matches(".*\\b(spring|boot|rest|api|backend)\\b.*");
        if (srcSpring && bodySpring) return true;
        boolean srcTest = src.matches(".*\\b(junit|test|testing|kiem thu|chat luong phan mem|mockito)\\b.*");
        boolean bodyTest = body.matches(".*\\b(junit|test|testing|kiem thu|chat luong|unit)\\b.*");
        if (srcTest && bodyTest) return true;
        boolean srcDeploy = src.matches(".*\\b(docker|container|deploy|deployment|trien khai|ci/cd|devops|cloud)\\b.*");
        boolean bodyDeploy = body.matches(".*\\b(docker|container|deploy|deployment|trien khai|devops|du an)\\b.*");
        if (srcDeploy && bodyDeploy) return true;
        // If step only uses generic pedagogical phrasing (e.g. "Nhập môn" / "Tạo dự án") without naming a concrete tech stack,
        // accept if the source genuinely matches the user's primary goal.
        boolean bodyNamesSpecificTech = body.matches(".*\\b(java|oop|sql|mysql|postgresql|jdbc|http|rest|restful|spring|boot|jpa|hibernate|junit|test|testing|kiem thu|docker|container|deploy|trien khai|python|php|javascript|security|jwt|algorithm|thuat toan|csdl|co so du lieu)\\b.*");
        return !bodyNamesSpecificTech && goal != null && DynamicStudyPlanner.relevant(goal, src);
    }

    private static Set<String> domainTokens(String folded) {
        Set<String> stop = Set.of("tai", "lieu", "hoc", "cho", "nguoi", "moi", "ban", "voi", "cac", "cua",
                "trong", "nay", "giup", "xay", "dung", "viet", "mot", "phan", "the", "and", "for", "with", "from");
        Set<String> out = new HashSet<>();
        for (String w : folded.split("[^a-z0-9]+")) {
            if (w.length() >= 3 && !w.matches("[0-9]+") && !stop.contains(w)) out.add(w);
        }
        return out;
    }

    private static int firstStepIndexMatching(List<VerifiedStep> steps, String regex) {
        for (int i = 0; i < steps.size(); i++) {
            String s = QueryNormalizationService.fold(steps.get(i).comparison() + " " + steps.get(i).exercise());
            if (s.matches(regex)) return i;
        }
        return -1;
    }

    private static int lastStepIndexMatching(List<VerifiedStep> steps, String regex) {
        for (int i = steps.size() - 1; i >= 0; i--) {
            String s = QueryNormalizationService.fold(steps.get(i).comparison() + " " + steps.get(i).exercise());
            if (s.matches(regex)) return i;
        }
        return -1;
    }

    static boolean isComparisonRequest(String goal) {
        if (goal == null || goal.isBlank()) {
            return false;
        }
        return QueryNormalizationService.fold(goal).matches(".*(so sanh|compare).*");
    }
}
