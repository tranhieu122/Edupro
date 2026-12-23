package com.hieu.edurepo.assistant.service;

import java.util.List;

/** Pure study-intent rules shared by the global chat orchestration. */
final class StudyIntentRules {
    private StudyIntentRules() {}

    static String publicStudyKeyword(String question, String routedKeyword) {
        var subject = java.util.regex.Pattern.compile(
                "(?iuU)(?:muốn học tốt|học tốt|muốn học về|học về|muốn học|trở thành|liên quan đến|lộ trình|so sánh|cuốn sách|sách|khóa học|giáo trình|tài liệu|về)\\s+"
                        + "(.{2,100}?)(?=\\s*(?:[,?.!]|\\s+(?:thì|nên|như thế nào|như nào|ra sao|ra làm sao|để|từ|trong\\s+\\d+|hãy|tốt|hay nhất)\\b|\\s+cho\\s+(?:tôi|người)\\b|$))")
                .matcher(question);
        while (subject.find()) {
            String keyword = subject.group(1)
                    .replaceFirst("(?iuU)^(?:học|về|các|những|một số|cuốn|lập trình\\s+với)\\s+", "")
                    .replaceFirst("(?iuU)\\s+(?:phù hợp|liên quan|tốt|cơ bản|nâng cao)$", "")
                    .strip();
            if (keyword.length() >= 2 && keyword.length() <= 80)
                return keyword;
        }
        return routedKeyword != null && !routedKeyword.isBlank() && routedKeyword.length() <= 100
                ? routedKeyword
                : question;
    }

    static String detectExplicitCareerTrackLabel(String foldedQuestion) {
        if (foldedQuestion == null || foldedQuestion.isBlank())
            return null;
        if (foldedQuestion.matches(
                ".*\\b(ai\\s*engineer|ky\\s*su\\s*ai|applied\\s*ai|llm\\s*engineer|ml\\s*engineer|machine\\s*learning\\s*engineer)\\b.*")) {
            return "AI Engineer";
        }
        if (foldedQuestion.matches(".*\\b(data\\s*scientist|khoa\\s*hoc\\s*du\\s*lieu)\\b.*")) {
            return "Data Scientist";
        }
        if (foldedQuestion.matches(".*\\b(data\\s*engineer|ky\\s*su\\s*du\\s*lieu)\\b.*")) {
            return "Data Engineer";
        }
        if (foldedQuestion.matches(".*\\b(front[ -]?end(\\s+developer|\\s+engineer)?)\\b.*")
                && !foldedQuestion.matches(".*\\bback[ -]?end\\b.*")) {
            return "Frontend Developer";
        }
        if (foldedQuestion.matches(".*\\b(full[ -]?stack(\\s+developer|\\s+engineer)?)\\b.*")) {
            return "Fullstack Developer";
        }
        if (foldedQuestion.matches(".*\\b(devops(\\s+engineer)?|sre|site\\s*reliability)\\b.*")) {
            return "DevOps Engineer";
        }
        if (foldedQuestion.matches(".*\\b(cyber\\s*security|an\\s*toan\\s*thong\\s*tin|security\\s*engineer)\\b.*")) {
            return "Cybersecurity Engineer";
        }
        if (foldedQuestion.matches(
                ".*\\b(mobile\\s*(developer|engineer)|android\\s*developer|ios\\s*developer|flutter\\s*developer)\\b.*")) {
            return "Mobile Developer";
        }
        return null;
    }

    static boolean isRichVisualRoadmapRequest(String text) {
        if (text == null || text.isBlank())
            return false;
        String q = QueryNormalizationService.fold(text);
        if (q.matches(".*\\b(tiep tuc|tien do|bai hoc dau tien|bai hoc tiep theo|continue lesson|"
                + "kiem tra trinh do|danh gia trinh do|skill gap|khoang trong ky nang|dieu chinh.*gio)\\b.*")) {
            return false;
        }
        // Never hijack concept / syntax / code explanation follow-ups (e.g., "ý tôi là
        // hàm trong lộ trình học ấy, cú pháp lập trình ấy")
        boolean conceptOrSyntaxAsk = q.matches(
                ".*\\b(cu phap|giai thich|la gi|vi du|khai niem|so sanh|phan biet|cach dung|cach viet|y toi la|gioi thieu.*ve)\\b.*");
        boolean explicitDurationPlan = q.matches(
                ".*\\b(lo trinh|roadmap|ke hoach hoc|study plan|lich hoc)\\b.*\\b([1-9]|[12]\\d|3[0-6])\\s*(thang|tuan|nam)\\b.*");
        if (conceptOrSyntaxAsk && !explicitDurationPlan) {
            return false;
        }
        boolean roadmapSignal = q.matches(".*\\b(lo trinh|roadmap|learning plan|ke hoach hoc|study plan|"
                + "lich hoc|lich thang|lich tuan|de cuong|syllabus|curriculum|tu van.*hoc|hoc nhu the nao|hoc nhu nao|tro thanh|de thanh)\\b.*");
        roadmapSignal = roadmapSignal || q.matches(".*\\b(?:muon hoc|hoc lai|nen hoc).*\\b(?:[1-9]\\d*|mot)\\s*(?:thang|tuan|nam)\\b.*");
        if (!roadmapSignal)
            return false;
        boolean multiMonthOrDuration = q.matches(".*\\b([1-9]|[12]\\d|3[0-6])\\s*(thang|tuan|nam)\\b.*");
        multiMonthOrDuration = multiMonthOrDuration || q.matches(".*\\bmot\\s+nam\\b.*");
        boolean targetYearOrCareer = q.matches(".*\\bnam\\s*20[2-9]\\d\\b.*")
                || q.matches(".*\\b(len|lap|xay dung|tao|thiet ke|de xuat)\\s+(?:giup\\s+)?lo\\s+trinh\\b.*")
                || q.matches(
                        ".*\\b(ai\\s*engineer|ky\\s*su\\s*ai|machine\\s*learning|data\\s*scientist|data\\s*engineer|back[ -]?end|front[ -]?end|full[ -]?stack|devops|mobile|cybersecurity|software\\s*engineer|developer)\\b.*");
        boolean weekOrStage = q
                .matches(".*\\b(tuan|thang|giai doan|phase|week|month)\\s*([1-9]\\d*|nay|dau|tiep theo)\\b.*");
        boolean courseOrCurriculum = q
                .matches(".*\\b(khoa hoc|giao trinh|sach|tai lieu|nguon hoc|course|book|resource)\\b.*");
        boolean beginnerOrSchedule = q
                .matches(".*\\b(nguoi moi|moi bat dau|mat goc|tu dau|chua biet|moi ngay|tieng/ngay|gio/ngay)\\b.*");
        return multiMonthOrDuration || targetYearOrCareer || weekOrStage || courseOrCurriculum || beginnerOrSchedule;
    }

    static boolean isWeeklyPlanRequest(String text, List<ConversationService.GlobalTurn> recentTurns) {
        if (text == null || text.isBlank())
            return false;
        String q = QueryNormalizationService.fold(text);
        if (q.matches(
                ".*\\b(tiep tuc|bai hoc tiep theo|continue lesson|kiem tra trinh do|danh gia trinh do|cham bai|sua bai)\\b.*")) {
            return false;
        }
        boolean explicitWeek = q.matches(".*\\b(?:(?:tuan|week)\\s*[1-9]\\d*|tuan dau(?: tien)?|first week)\\b.*");
        if (!explicitWeek)
            return false;
        // Avoid matching multi-month overview requests like "lộ trình 7 tháng từ tuần
        // 1"
        if (q.matches(".*\\b(?:[2-9]|[1-9]\\d)\\s*(?:thang|nam)\\b.*"))
            return false;
        boolean planWord = q.matches(
                ".*\\b(lo trinh|lich hoc|ke hoach|chi tiet|hoc gi|nen hoc|hoc nhung gi|noi dung|bat dau|xem|goi y|de xuat|plan|schedule|roadmap)\\b.*");
        boolean shortWeekOnly = q.length() <= 24;
        boolean followsRoadmap = recentTurns != null && recentTurns.stream()
                .anyMatch(t -> t.assistantAnswer() != null
                        && (t.assistantAnswer().contains("```roadmap")
                                || t.assistantAnswer().contains("Tổng quan lộ trình")
                                || t.assistantAnswer().contains("```week-plan")));
        return planWord || shortWeekOnly || followsRoadmap;
    }

    static String recentRoadmap(List<ConversationService.GlobalTurn> turns) {
        for (var turn : turns.reversed()) {
            String answer = java.util.Objects.toString(turn.assistantAnswer(), "");
            String folded = QueryNormalizationService.fold(answer);
            if ("PERSONAL_STUDY".equals(turn.assistantCode()) || answer.contains("```roadmap")
                    || answer.contains("```week-plan") || folded.contains("thang 1")
                    || folded.contains("tuan 1") || folded.contains("lo trinh")) {
                return GlobalChatService.compactHistory(List.of(turn));
            }
        }
        return "";
    }
}
