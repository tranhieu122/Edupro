package com.hieu.edurepo.assistant.memory;

import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * HRAM Memory 4.0 Importance & Cross-Conversation Relevance Scorer (Phase 9.2 & 9.4).
 * Filters out low-value chitchat so only durable, useful information enters long-term memory,
 * and prioritizes user-confirmed memories over AI-inferred hypotheses.
 */
@Service
public class MemoryImportanceScorer {

    public static final double MIN_INFERRED_PERSIST_THRESHOLD = 0.40d;

    private static final Pattern TRIVIAL_UTTERANCE = Pattern.compile(
            "^(ok|oke|okay|yes|no|uh|um|cam on|thanks|thank you|xin chao|chao|hi|hello|bye|tam biet|haha|hihi|tot|hay qua|duoc roi)[!.?\\s]*$",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> HIGH_VALUE_MARKERS = Set.of(
            "mục tiêu", "muc tieu", "ngành", "nganh", "chuyên ngành", "chuyen nganh",
            "dự án", "du an", "lộ trình", "lo trinh", "kỹ năng", "ky nang",
            "java", "python", "php", "laravel", "spring", "sql", "mysql", "backend", "frontend",
            "ôn thi", "on thi", "luận văn", "luan van", "đồ án", "do an", "học mỗi ngày", "trình độ"
    );

    public double scoreImportance(String content, MemoryLayer layer, String sourceType) {
        if (content == null) return 0.0;
        String trimmed = content.trim();
        if (trimmed.length() < 6 || TRIVIAL_UTTERANCE.matcher(trimmed).matches()) {
            return 0.10;
        }

        double base = switch (layer != null ? layer : MemoryLayer.SEMANTIC) {
            case GOAL -> 0.88;
            case PROJECT -> 0.85;
            case LEARNING -> 0.82;
            case PREFERENCE -> 0.80;
            case SEMANTIC -> 0.72;
            case EPISODIC -> 0.65;
            case SHORT_TERM -> 0.45;
            case WORKING -> 0.35;
        };

        String lower = trimmed.toLowerCase(Locale.ROOT);
        long markerHits = HIGH_VALUE_MARKERS.stream().filter(lower::contains).count();
        base += Math.min(0.12, markerHits * 0.04);

        if (UserMemoryItemEntity.SRC_USER_CONFIRMED.equalsIgnoreCase(sourceType)) {
            base += 0.10;
        } else if (UserMemoryItemEntity.SRC_ASSESSMENT.equalsIgnoreCase(sourceType)) {
            base += 0.06;
        } else if (UserMemoryItemEntity.SRC_INFERRED.equalsIgnoreCase(sourceType) && trimmed.length() < 16) {
            base -= 0.25;
        }

        return Math.max(0.0, Math.min(1.0, base));
    }

    public boolean shouldPersist(String content, MemoryLayer layer, String sourceType) {
        if (UserMemoryItemEntity.SRC_USER_CONFIRMED.equalsIgnoreCase(sourceType)) {
            return content != null && !content.isBlank();
        }
        return scoreImportance(content, layer, sourceType) >= MIN_INFERRED_PERSIST_THRESHOLD;
    }

    /**
     * Computes composite cross-conversation retrieval score combining relevance, importance,
     * confidence, user-confirmation bonus, and recency decay.
     */
    public double compositeRetrievalScore(UserMemoryItemEntity item, double queryRelevance, LocalDateTime now) {
        if (item == null) return 0.0;
        double imp = Math.max(0.0, Math.min(1.0, item.getImportanceScore()));
        double conf = Math.max(0.0, Math.min(1.0, item.getConfidence()));
        double rel = Math.max(0.0, Math.min(1.0, queryRelevance));

        LocalDateTime refTime = item.getLastAccessedAt() != null ? item.getLastAccessedAt() : item.getUpdatedAt();
        double recency = 0.70;
        if (refTime != null && now != null) {
            long days = Math.max(0, Duration.between(refTime, now).toDays());
            recency = 1.0 / (1.0 + (days / 30.0));
        }

        double sourceBoost = UserMemoryItemEntity.SRC_USER_CONFIRMED.equalsIgnoreCase(item.getSourceType()) ? 0.08 : 0.0;
        return Math.min(1.0, (0.45 * rel) + (0.25 * imp) + (0.15 * conf) + (0.15 * recency) + sourceBoost);
    }
}
