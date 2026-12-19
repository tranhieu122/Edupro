package com.hieu.edurepo.util;

import java.text.Normalizer;
import java.util.Locale;

/** Chuẩn hóa text dùng chung cho tìm kiếm metadata. */
public final class SearchTextNormalizer {

    private SearchTextNormalizer() {
    }

    public static String fold(String value) {
        if (value == null || value.isBlank()) return "";
        String folded = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .strip();
        return folded.replaceAll("\\s+", " ");
    }

    /**
     * Escapes SQL LIKE wildcards ({@code %}, {@code _}) and the escape character ({@code !})
     * for queries using {@code ESCAPE '!'} (portable across MySQL 8 and H2), collapsing extra whitespace.
     */
    public static String escapeLike(String value) {
        if (value == null || value.isBlank()) return "";
        return value.trim()
                .replaceAll("\\s+", " ")
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    /**
     * Same as {@link #escapeLike(String)} and normalizes Vietnamese {@code đ/Đ -> d}
     * to pair with JPQL {@code replace(lower(col), 'đ', 'd')}.
     */
    public static String escapeLikeVietnamese(String value) {
        String escaped = escapeLike(value);
        if (escaped.isEmpty()) return "";
        return escaped.replace('đ', 'd').replace('Đ', 'd');
    }

    /**
     * Splits a multi-word search query into distinct escaped Vietnamese tokens (up to {@code maxTokens})
     * so queries like {@code "java spring"} match documents containing both tokens in any order.
     */
    public static java.util.List<String> tokenizeVietnameseLike(String value, int maxTokens) {
        if (value == null || value.isBlank() || maxTokens <= 0) return java.util.List.of();
        String normalized = value.trim().replaceAll("\\s+", " ");
        String[] parts = normalized.split(" ");
        java.util.LinkedHashSet<String> tokens = new java.util.LinkedHashSet<>();
        for (String part : parts) {
            String escaped = escapeLikeVietnamese(part);
            if (!escaped.isEmpty()) {
                tokens.add(escaped);
                if (tokens.size() >= maxTokens) break;
            }
        }
        return java.util.List.copyOf(tokens);
    }
}
