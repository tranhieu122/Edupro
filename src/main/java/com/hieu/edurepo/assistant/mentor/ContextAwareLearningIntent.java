package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Context-aware Intent Detection cho AI Learning Mentor & Tutor Mode.
 * Phân loại dựa trên câu hỏi hiện tại KẾT HỢP ngữ cảnh hội thoại và trạng thái lộ trình đang học.
 */
@Component
public class ContextAwareLearningIntent {

    public enum Intent {
        GENERAL_QUESTION,
        DOCUMENT_SEARCH,
        WEB_RESEARCH,
        CAREER_ADVICE,
        CREATE_LEARNING_ROADMAP,
        START_LEARNING,
        CONTINUE_LEARNING,
        SHOW_LEARNING_PROGRESS,
        SELECT_LEARNING_PHASE,
        EXPLAIN_PREVIOUS_CONTENT,
        REQUEST_EXAMPLE,
        REQUEST_EXERCISE,
        SUBMIT_ANSWER,
        ASSESS_KNOWLEDGE,
        REVIEW_LESSON,
        SKIP_LESSON,
        UPDATE_LEARNING_PROGRESS,
        UPDATE_LEARNING_ROADMAP
    }

    public record DetectionResult(
            Intent intent,
            List<Integer> referencedWeeks,
            Integer referencedPhase,
            Integer referencedLessonIndex,
            boolean contextDependent
    ) {
        public boolean isTutorOrLearningIntent() {
            return switch (intent) {
                case START_LEARNING, CONTINUE_LEARNING, SHOW_LEARNING_PROGRESS, SELECT_LEARNING_PHASE,
                     EXPLAIN_PREVIOUS_CONTENT, REQUEST_EXAMPLE, REQUEST_EXERCISE,
                     SUBMIT_ANSWER, REVIEW_LESSON, SKIP_LESSON,
                     UPDATE_LEARNING_PROGRESS, UPDATE_LEARNING_ROADMAP -> true;
                default -> false;
            };
        }
    }

    private static final Pattern ROADMAP_CREATE = Pattern.compile(
            "\\b(xay dung lo trinh|tao lo trinh|lap lo trinh|lo trinh hoc|learning roadmap|ke hoach hoc tap|study plan|soan (?:mot )?khoa hoc|tao (?:mot )?khoa hoc|thiet ke (?:mot )?khoa hoc|xay dung (?:mot )?khoa hoc|de cuong khoa hoc|khoa hoc ve|giao trinh hoc tap|syllabus|curriculum)\\b");
    private static final Pattern ROADMAP_UPDATE = Pattern.compile(
            "\\b(dieu chinh lo trinh|cap nhat lo trinh|sua lo trinh|doi muc tieu lo trinh|tang do kho|giam do kho|update roadmap|adjust roadmap)\\b");
    private static final Pattern SHOW_PROGRESS = Pattern.compile(
            "\\b(?:xem|hien thi|cho(?: toi|minh)?(?: xem)?)(?: lai)?\\s+(?:tien do(?: hoc tap)?|checklist|danh sach (?:cac )?bai hoc|toan bo bai hoc|lo trinh)\\b"
            + "|^(?:tien do hoc tap|checklist|danh sach bai hoc)(?: cua (?:toi|minh))?[!?.\\s]*$");
    private static final Pattern CAREER = Pattern.compile(
            "\\b(tu van nghe nghiep|dinh huong nghe nghiep|chon nghe|career advice|career path|nen theo huong nao)\\b");
    private static final Pattern ASSESS = Pattern.compile(
            "\\b(kiem tra trinh do|danh gia trinh do|kiem tra kien thuc|bai kiem tra ngan|skill gap|khoang trong ky nang|test nang luc|quiz)\\b");

    private static final Pattern START_WEEK_OR_PHASE = Pattern.compile(
            "\\b(?:bat dau|hoc|vao|di vao|trien khai|mo|day)(?:\\s+(?:tu|voi|ngay|luon))?\\s+(?:tuan|phan|giai doan|bai|chuong|thang)\\s*(\\d+(?:\\s*(?:va|den|-|–|,|\\s)\\s*\\d+)*)\\b");
    private static final Pattern START_GENERIC = Pattern.compile(
            "^(?:bat dau(?:\\s+(?:di|thoi|nao|ngay|luon|hoc|bai dau tien|bai hoc dau tien)(?:\\s+trong lo trinh(?:\\s+cua toi)?)?)?|hoc ngay|let'?s start|start learning|start now)[!?.\\s]*$");
    private static final Pattern CONTINUE_GENERIC = Pattern.compile(
            "\\b(tiep tuc(?:\\s+(?:di|thoi|nao|bai hoc|lo trinh|phan tiep theo))?|hoc tiep(?:\\s+(?:di|bai hom qua|bai tiep theo|lo trinh))?|chuyen sang (?:bai|phan|tuan) tiep theo|bai hoc tiep theo|phan tiep theo|continue lesson|next lesson|tien do hoc tap)\\b");
    private static final Pattern SKIP_PATTERN = Pattern.compile(
            "\\b(bo qua (?:phan|bai|muc|tuan) nay|phan nay (?:toi |minh )?(?:da )?biet roi|bai nay (?:toi |minh )?biet roi|skip (?:this|lesson|part)|da nam vung roi)\\b");
    private static final Pattern PROGRESS_PATTERN = Pattern.compile(
            "\\b(danh dau hoan thanh|hoan thanh bai nay|xong bai nay|luu tien do|cap nhat tien do|mark (?:as )?done|completed this lesson)\\b");
    private static final Pattern EXPLAIN_PREVIOUS = Pattern.compile(
            "\\b((?:toi |minh )?(?:chua|khong) hieu(?:\\s+(?:cho do|phan nay|phan tren|doan nay|bai nay))?|giai thich (?:lai|sau hon|ky hon|ro hon|phan vua roi|phan tren|cho do)|cai thu (?:nhat|hai|ba|tu) la gi|noi ro hon|explain again|explain deeper|i don'?t understand)\\b");
    private static final Pattern REQUEST_EXAMPLE = Pattern.compile(
            "\\b(cho (?:toi |minh )?(?:them |mot )?vi du(?:\\s+(?:khac|thuc te|minh hoa|phan tren|ve phan nay))?|vi du khac|them vi du|another example|give me an example)\\b");
    private static final Pattern REQUEST_EXERCISE = Pattern.compile(
            "\\b(cho (?:toi |minh )?(?:lam |them )?bai tap(?:\\s+(?:thuc hanh|tong hop|nhe|di))?|lam bai tap|tao bai tap|give me an exercise|practice exercise)\\b");
    private static final Pattern SUBMIT_ANSWER = Pattern.compile(
            "\\b(cham bai|kiem tra bai lam|loi giai cua (?:toi|minh)|day la bai lam|code cua (?:toi|minh)|dap an cua (?:toi|minh)|check my (?:answer|code|solution))\\b");
    private static final Pattern REVIEW_PATTERN = Pattern.compile(
            "\\b(on tap lai|on lai bai|review lesson|tom tat lai bai vua hoc)\\b");
    private static final Pattern DOC_SEARCH = Pattern.compile(
            "\\b(tim tai lieu|tim hoc lieu|tai lieu nao trong kho|search documents?)\\b");

    private static final Pattern WEEK_NUMBERS = Pattern.compile("\\btuan\\s*(\\d+(?:\\s*(?:va|den|-|–|,|\\s)\\s*\\d+)*)");
    private static final Pattern PHASE_NUMBER = Pattern.compile("\\b(?:giai doan|phan|thang|chuong)\\s*(\\d+)");
    private static final Pattern LESSON_NUMBER = Pattern.compile("\\bbai\\s*(\\d+)");
    private static final Pattern ORDINAL_ITEM = Pattern.compile("\\bcai thu\\s*(nhat|hai|ba|tu|nam)\\b");

    private final QuestionNormalizer normalizer;

    public ContextAwareLearningIntent(QuestionNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    private static final Pattern EXPLICIT_ROADMAP_CREATE_VERB = Pattern.compile(
            "\\b(xay dung|tao|lap|thiet ke|soan)\\s+(?:mot\\s+)?(?:lo trinh|ke hoach hoc|khoa hoc)\\b");
    private static final Pattern CONCEPT_OR_ROADMAP_REFERENCE = Pattern.compile(
            "\\b(trong|cua|o|tu|phan|muc|bai)\\s+lo\\s+trinh\\b"
            + "|\\b(cu phap|y toi la|giai thich|la gi|vi du|khai niem|so sanh|phan biet|cach viet|cach dung|gioi thieu.*ve)\\b");

    public static boolean isConceptOrReferenceToRoadmap(String foldedQuestion) {
        if (foldedQuestion == null || foldedQuestion.isBlank()) return false;
        return CONCEPT_OR_ROADMAP_REFERENCE.matcher(foldedQuestion).find()
                && !EXPLICIT_ROADMAP_CREATE_VERB.matcher(foldedQuestion).find();
    }

    public static boolean isProgressRequest(String foldedQuestion) {
        return foldedQuestion != null && SHOW_PROGRESS.matcher(foldedQuestion).find();
    }

    public DetectionResult detect(String rawQuestion, boolean hasActiveLearningContext, boolean hasPendingExercise) {
        if (rawQuestion == null || rawQuestion.isBlank()) {
            return new DetectionResult(Intent.GENERAL_QUESTION, List.of(), null, null, false);
        }
        String folded = normalizer.stripDiacritics(normalizer.normalize(rawQuestion));

        List<Integer> weeks = extractWeeks(folded);
        Integer phase = extractFirstInt(PHASE_NUMBER, folded);
        Integer lesson = extractFirstInt(LESSON_NUMBER, folded);
        if (lesson == null) {
            lesson = extractOrdinal(folded);
        }

        // 1. Explicit non-context-dependent mentor intents
        if (hasActiveLearningContext && isProgressRequest(folded)) {
            return new DetectionResult(Intent.SHOW_LEARNING_PROGRESS, weeks, phase, lesson, true);
        }
        if (ROADMAP_UPDATE.matcher(folded).find()) {
            return new DetectionResult(Intent.UPDATE_LEARNING_ROADMAP, weeks, phase, lesson, true);
        }
        if (ROADMAP_CREATE.matcher(folded).find() && !isConceptOrReferenceToRoadmap(folded)) {
            return new DetectionResult(Intent.CREATE_LEARNING_ROADMAP, weeks, phase, lesson, false);
        }
        if (CAREER.matcher(folded).find()) {
            return new DetectionResult(Intent.CAREER_ADVICE, weeks, phase, lesson, false);
        }
        if (ASSESS.matcher(folded).find()) {
            return new DetectionResult(Intent.ASSESS_KNOWLEDGE, weeks, phase, lesson, hasActiveLearningContext);
        }

        // 2. Context-aware learning & tutor intents
        if (SKIP_PATTERN.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.SKIP_LESSON, weeks, phase, lesson, true);
        }
        if (PROGRESS_PATTERN.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.UPDATE_LEARNING_PROGRESS, weeks, phase, lesson, true);
        }
        if (SUBMIT_ANSWER.matcher(folded).find() || (hasPendingExercise && looksLikeSubmittedSolution(rawQuestion, folded))) {
            return new DetectionResult(Intent.SUBMIT_ANSWER, weeks, phase, lesson, true);
        }
        if (START_WEEK_OR_PHASE.matcher(folded).find() || (!weeks.isEmpty() && hasActiveLearningContext)) {
            Intent intent = !weeks.isEmpty() ? Intent.START_LEARNING
                    : (phase != null ? Intent.SELECT_LEARNING_PHASE : Intent.START_LEARNING);
            return new DetectionResult(intent, weeks, phase, lesson, true);
        }
        if (START_GENERIC.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.START_LEARNING, weeks, phase, lesson, true);
        }
        if (CONTINUE_GENERIC.matcher(folded).find()) {
            return new DetectionResult(Intent.CONTINUE_LEARNING, weeks, phase, lesson, true);
        }
        if (EXPLAIN_PREVIOUS.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.EXPLAIN_PREVIOUS_CONTENT, weeks, phase, lesson, true);
        }
        if (REQUEST_EXAMPLE.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.REQUEST_EXAMPLE, weeks, phase, lesson, true);
        }
        if (REQUEST_EXERCISE.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.REQUEST_EXERCISE, weeks, phase, lesson, true);
        }
        if (REVIEW_PATTERN.matcher(folded).find() && hasActiveLearningContext) {
            return new DetectionResult(Intent.REVIEW_LESSON, weeks, phase, lesson, true);
        }
        if (DOC_SEARCH.matcher(folded).find()) {
            return new DetectionResult(Intent.DOCUMENT_SEARCH, List.of(), null, null, false);
        }

        return new DetectionResult(Intent.GENERAL_QUESTION, weeks, phase, lesson, false);
    }

    private static boolean looksLikeSubmittedSolution(String raw, String folded) {
        if (raw.contains("```") || raw.contains("print(") || raw.contains("def ") || raw.contains("for ")
                || raw.contains("class ") || raw.contains("SELECT ") || raw.contains("=")) {
            return raw.length() >= 15;
        }
        return folded.startsWith("dap an") || folded.startsWith("ket qua la") || folded.startsWith("tra loi:");
    }

    private static List<Integer> extractWeeks(String folded) {
        Matcher m = WEEK_NUMBERS.matcher(folded);
        if (!m.find()) return List.of();
        String rawNums = m.group(1);
        LinkedHashSet<Integer> nums = new LinkedHashSet<>();
        Matcher digits = Pattern.compile("\\d+").matcher(rawNums);
        while (digits.find()) {
            try {
                int w = Integer.parseInt(digits.group());
                if (w >= 1 && w <= 52) nums.add(w);
            } catch (NumberFormatException ignored) {}
        }
        // Nếu người dùng viết "tuần 1 đến 3" hoặc "tuần 1-3" -> mở rộng khoảng
        if (nums.size() == 2 && (rawNums.contains("den") || rawNums.contains("-") || rawNums.contains("–"))) {
            List<Integer> list = new ArrayList<>(nums);
            int start = Math.min(list.get(0), list.get(1));
            int end = Math.min(start + 4, Math.max(list.get(0), list.get(1)));
            nums.clear();
            for (int i = start; i <= end; i++) nums.add(i);
        }
        return List.copyOf(nums);
    }

    private static Integer extractFirstInt(Pattern p, String folded) {
        Matcher m = p.matcher(folded);
        if (!m.find()) return null;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Integer extractOrdinal(String folded) {
        Matcher m = ORDINAL_ITEM.matcher(folded);
        if (!m.find()) return null;
        return switch (m.group(1)) {
            case "nhat" -> 1;
            case "hai" -> 2;
            case "ba" -> 3;
            case "tu" -> 4;
            case "nam" -> 5;
            default -> null;
        };
    }
}
