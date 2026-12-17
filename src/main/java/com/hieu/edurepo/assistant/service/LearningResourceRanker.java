package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Bounded, explainable ranking for already authorized public catalog candidates. */
final class LearningResourceRanker {
    private LearningResourceRanker() {}

    static List<DocumentCardDto> rank(List<DocumentCardDto> candidates, String question,
                                      List<String> topics, int limit) {
        if (candidates == null || candidates.isEmpty()) return List.of();
        String normalizedQuestion = normalize(question);
        Set<String> goalTerms = terms(question);
        boolean aiDomainAsk = normalizedQuestion.matches(".*\\b(ai\\s*engineer|ky\\s*su\\s*ai|artificial\\s*intelligence|tri\\s*tue\\s*nhan\\s*tao|machine\\s*learning|deep\\s*learning|hoc\\s*may|hoc\\s*sau|llm|rag|ai\\s*agent|data\\s*science|nlp|computer\\s*vision)\\b.*")
                && !normalizedQuestion.matches(".*\\b(php|wordpress|laravel|ke\\s*toan)\\b.*");
        boolean beginner = normalizedQuestion.matches(".*(?:chua biet|moi bat dau|nguoi moi|nhap mon|co ban).*"),
                advanced = normalizedQuestion.matches(".*(?:nang cao|chuyen sau|da co kinh nghiem).*"),
                current = normalizedQuestion.matches(".*(?:moi nhat|hien nay|cap nhat|phien ban moi).*" );
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            DocumentCardDto doc = candidates.get(i);
            if (doc == null || doc.id() == null || doc.viewUrl() == null
                    || !doc.viewUrl().matches("/(?:view|repository)/[1-9][0-9]*")) continue;
            String coreText = normalize(String.join(" ", safe(doc.title()), safe(doc.summary()),
                    safe(doc.description())));
            String text = normalize(String.join(" ", safe(doc.title()), safe(doc.summary()),
                    safe(doc.description()), safe(doc.categoryName()), safe(doc.departmentName())));
            // Broad programming requests must match the subject itself. Generic metadata
            // such as "học", "cơ sở" or a shared department is not evidence of relevance.
            if (normalizedQuestion.matches(".*(?:lap trinh|programming).*")
                    && !coreText.matches(".*(?:lap trinh|programming|python|java|javascript|typescript|c[+][+]|c#|thuat toan|algorithm|cau truc du lieu|data structure|computer science|khoa hoc may tinh|co so du lieu|database|sql|quick sort|sort).*")) continue;
            boolean aiRelevant = false;
            if (aiDomainAsk) {
                aiRelevant = coreText.matches(".*\\b(ai|artificial\\s*intelligence|tri\\s*tue\\s*nhan\\s*tao|machine\\s*learning|deep\\s*learning|hoc\\s*may|hoc\\s*sau|python|toan\\s*hoc|mathematics|xac\\s*suat|thong\\s*ke|linear\\s*algebra|dai\\s*so|thuat\\s*toan|algorithm|data\\s*science|nlp|neural|llm|rag|sql|database|co\\s*so\\s*du\\s*lieu|docker|fastapi|pytorch|tensorflow)\\b.*");
                boolean offTopicWebLang = coreText.matches(".*\\b(php|composer|wordpress|laravel|ke\\s*toan|accounting)\\b.*");
                if (!aiRelevant || offTopicWebLang) continue;
            }
            double relevance = overlap(goalTerms, terms(text));
            int earliestTopic = topics == null ? -1 : firstMatchingTopic(topics, text);
            if (aiRelevant) relevance = Math.max(relevance, .45);
            if (!goalTerms.isEmpty() && relevance == 0 && earliestTopic < 0) continue;
            if (earliestTopic >= 0) relevance = Math.max(relevance, .55);
            double level = levelFit(doc, text, beginner, advanced);
            double quality = .4 + (blank(doc.authorName()) ? 0 : .2)
                    + (blank(doc.summary()) ? 0 : .2)
                    + (doc.averageRating() == null ? 0 : Math.clamp(doc.averageRating() / 5.0, 0, 1) * .2);
            double sequence = earliestTopic < 0 || topics == null || topics.isEmpty() ? .5
                    : 1.0 - (double) earliestTopic / topics.size();
            double practice = text.matches(".*(?:bai tap|thuc hanh|du an|project|exercise|lab|tutorial).*" ) ? 1 : .3;
            double freshness = current ? freshness(doc.publishedAt()) : .5;
            double score = .35 * relevance + .25 * level + .15 * quality
                    + .10 * sequence + .10 * practice + .05 * freshness;
            scored.add(new Scored(doc, score, i));
        }
        return scored.stream().sorted(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparingInt(Scored::original)).limit(Math.clamp(limit, 1, 50))
                .map(Scored::document).toList();
    }

    private static double levelFit(DocumentCardDto doc, String text, boolean beginner, boolean advanced) {
        if (!beginner && !advanced) return .6;
        String level = normalize(doc.educationLevel());
        boolean intro = level.contains("beginner") || level.contains("basic")
                || text.matches(".*(?:nhap mon|co ban|beginner|introduction|fundamentals).*" );
        boolean expert = level.contains("advanced") || text.matches(".*(?:chuyen sau|nang cao|advanced|expert).*" );
        if (beginner) return intro ? 1 : expert ? .1 : .6;
        return expert ? 1 : intro ? .4 : .6;
    }

    private static int firstMatchingTopic(List<String> topics, String text) {
        for (int i = 0; i < topics.size(); i++) {
            Set<String> topicTerms = terms(topics.get(i));
            if (!topicTerms.isEmpty() && overlap(topicTerms, terms(text)) >= .5) return i;
        }
        return -1;
    }

    private static double freshness(String date) {
        if (blank(date)) return .5;
        try {
            LocalDate published = date.contains("/")
                    ? LocalDate.parse(date, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    : LocalDate.parse(date.substring(0, Math.min(10, date.length())));
            long years = Math.max(0, java.time.temporal.ChronoUnit.YEARS.between(published, LocalDate.now()));
            return years <= 2 ? 1 : years <= 5 ? .6 : .2;
        } catch (Exception ignored) { return .5; }
    }

    private static double overlap(Set<String> expected, Set<String> actual) {
        if (expected.isEmpty()) return .5;
        long shared = expected.stream().filter(actual::contains).count();
        return (double) shared / expected.size();
    }

    private static final Set<String> SHORT_TECH_TERMS = Set.of(
            "ai", "ml", "dl", "cv", "js", "ts", "go", "db", "os", "ui", "ux", "qa", "it"
    );

    private static final Set<String> STOPWORDS = Set.of(
            "toi", "cho", "cac", "nhung", "trong", "theo", "muon", "hoc", "tai", "lieu", "ve", "cua",
            "ban", "than", "minh", "mot", "cong", "viec", "tot", "vao", "nam", "the", "len", "trinh",
            "duoc", "khong", "kien", "nang", "cap", "thanh", "hay", "giup", "nhu", "nao", "voi",
            "nay", "nhieu", "hon", "rat", "khi", "dang", "phai", "can", "nguoi", "hoach", "muc",
            "tieu", "den", "sau", "truoc", "moi", "ngay", "tuan", "thang", "tap", "lam", "xem"
    );

    private static Set<String> terms(String value) {
        Set<String> result = new HashSet<>();
        for (String token : normalize(value).split("[^a-z0-9]+")) {
            if (SHORT_TECH_TERMS.contains(token)) {
                result.add(token);
            } else if (token.length() >= 3 && !STOPWORDS.contains(token)) {
                result.add(token);
            }
        }
        return result;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(safe(value).toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static String safe(String value) { return value == null ? "" : value; }
    private record Scored(DocumentCardDto document, double score, int original) {}
}
