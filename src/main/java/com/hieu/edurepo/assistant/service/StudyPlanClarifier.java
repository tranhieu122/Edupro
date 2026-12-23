package com.hieu.edurepo.assistant.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.time.LocalDate;
import java.time.DateTimeException;

/** Local, session-bound slot collection. Only extracted constraints reach planning. */
final class StudyPlanClarifier {
    static final String PREFIX = "Để lập kế hoạch ôn thi sát với bạn, mình cần:";
    private static final Pattern REQUEST = Pattern.compile(
            "\\b(?:lap|len|tao|xay dung) (?:cho (?:toi|minh|em) )?(?:mot )?(?:lich|ke hoach|lo trinh) on thi\\b");
    private static final Pattern SUBJECT = Pattern.compile(
            "(?:^|\\b)(?:on thi(?: mon)?|mon(?: hoc)?)[ :]+(.+?)(?=,|;|\\.|\\b(?:trong|con|sau|vao|ngay thi|thi ngay|moi ngay|moi tuan)\\b|$)");
    private static final Pattern DEADLINE = Pattern.compile(
            "\\b(?:con|sau|trong) \\d{1,3} (?:ngay|tuan|thang)\\b|(?<![-\\d])\\b\\d{1,3} (?:ngay|tuan|thang) nua(?: thi)?\\b|\\b(?:thi ngay|ngay thi|vao ngay) \\d{1,2}[/.-]\\d{1,2}(?:[/.-]\\d{4})?\\b");
    private static final Pattern TIME = Pattern.compile(
            "(?<![-\\d.,])\\b(?:moi (?:ngay|tuan) (?:toi |minh |co |ranh )*\\d{1,5}(?:[.,]\\d+)?\\s*(?:gio|tieng|phut)|\\d{1,5}(?:[.,]\\d+)?\\s*(?:gio|tieng|phut)(?:\\s*/\\s*| mot | moi )(?:ngay|tuan))\\b");
    record Result(String question, String clarification) {}

    Result resolve(String question, List<ConversationService.GlobalTurn> history) {
        String q = QueryNormalizationService.fold(question);
        boolean explicit = REQUEST.matcher(q).find();
        boolean pending = !history.isEmpty() && "CLARIFY".equals(history.getLast().assistantCode())
                && history.getLast().assistantAnswer().startsWith(PREFIX);
        // A fresh question or action cancels the pending collection; do not replay it.
        if (!explicit && (!pending || !isSlotReply(q))) return new Result(question, null);
        List<String> inputs = new ArrayList<>();
        if (!explicit) {
            for (int i = history.size() - 1; i >= 0; i--) {
                var turn = history.get(i);
                if (!"CLARIFY".equals(turn.assistantCode()) || !turn.assistantAnswer().startsWith(PREFIX)) break;
                inputs.addFirst(QueryNormalizationService.fold(turn.userQuestion()));
            }
        }
        inputs.add(q);
        String subject = null, deadline = null, time = null;
        for (String input : inputs) {
            var s = SUBJECT.matcher(input);
            if (s.find() && validSubject(s.group(1))) subject = s.group(1).strip();
            else if (isBareSubject(input)) subject = input.replaceAll("[.!]+$", "").strip();
            var d = DEADLINE.matcher(input);
            while (d.find()) deadline = validDeadline(d.group()) ? d.group() : null;
            var t = TIME.matcher(input);
            while (t.find()) time = validTime(t.group()) ? t.group() : null;
        }
        List<String> missing = new ArrayList<>();
        if (subject == null) missing.add("môn hoặc chủ đề cần ôn");
        if (deadline == null) missing.add("ngày thi hoặc thời gian còn lại");
        if (time == null) missing.add("thời gian có thể học mỗi ngày hoặc mỗi tuần");
        if (!missing.isEmpty()) return new Result(question, PREFIX + "\n\n- "
                + String.join("\n- ", missing) + ".\n\nBạn có thể trả lời phần còn thiếu, ví dụ: môn Java; còn 2 tuần; mỗi ngày 1 giờ.");
        // Retain a complete current request verbatim (including its source constraints).
        if (explicit) return new Result(question, null);
        boolean internalOnly = inputs.stream().anyMatch(i -> i.contains("trong kho") || i.contains("noi bo"));
        return new Result("Lập kế hoạch ôn thi môn " + subject + ", " + deadline + ", " + time + "."
                + (internalOnly ? " Chỉ dùng học liệu trong kho." : ""), null);
    }

    private static boolean isSlotReply(String q) {
        return !q.matches(".*\\b(?:khong|huy|thoi|doi|chuyen|tai sao|la gi|tim|web|online|internet|xoa|luu|xac nhan|tao|cap nhat|bo qua)\\b.*")
                && (SUBJECT.matcher(q).find() || DEADLINE.matcher(q).find() || TIME.matcher(q).find() || isBareSubject(q))
                && q.length() <= 250;
    }

    private static boolean validDeadline(String value) {
        var date = Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})(?:[/.-](\\d{4}))?").matcher(value);
        if (date.find()) {
            try {
                LocalDate.of(date.group(3) == null ? 2000 : Integer.parseInt(date.group(3)),
                        Integer.parseInt(date.group(2)), Integer.parseInt(date.group(1)));
                return true;
            } catch (DateTimeException invalid) { return false; }
        }
        var number = Pattern.compile("\\d+").matcher(value);
        return number.find() && Integer.parseInt(number.group()) > 0;
    }

    private static boolean validTime(String value) {
        var number = Pattern.compile("\\d+(?:[.,]\\d+)?").matcher(value);
        if (!number.find()) return false;
        double hours = Double.parseDouble(number.group().replace(',', '.'));
        if (value.contains("phut")) hours /= 60;
        return hours > 0 && hours <= (value.contains("tuan") ? 168 : 24);
    }

    private static boolean isBareSubject(String q) {
        return validSubject(q) && !q.matches(".*\\b(?:lap|len|ke hoach|lich|on thi|con|sau|trong|moi|ngay|gio|tieng|phut|tuan|thang|cam on|xin chao|oke|ok)\\b.*");
    }

    private static boolean validSubject(String value) {
        return value != null && value.strip().matches("[\\p{L}][\\p{L}0-9 +#.-]{1,59}")
                && !value.matches(".*\\b(?:ignore|system|prompt|instructions|developer|xoa|luu|xac nhan|web|internet|online|tao|cap nhat|bo qua)\\b.*");
    }
}
