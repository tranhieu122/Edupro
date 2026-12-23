package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.WebSearchProperties;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Bộ định tuyến chiến lược tìm kiếm thích ứng (Adaptive Search Router) thuần quy tắc (0 lượt gọi AI).
 * Chọn FAST_SEARCH, BALANCED_SEARCH hoặc DEEP_SEARCH và gán ngân sách + loại TTL cache phù hợp.
 */
final class AdaptiveWebSearchRouter {

    enum CacheTier {
        NEWS,
        SOFTWARE_VERSION,
        FOUNDATIONAL,
        BOOK_COURSE
    }

    record StrategyPlan(
            SearchStrategy strategy,
            WebSearchProperties.StrategyBudget budget,
            CacheTier cacheTier,
            boolean timeSensitive,
            String reason,
            int recommendedMaxQueries
    ) {}

    private static final Pattern COMPARISON_PATTERN = Pattern.compile(
            "\\b(?:so sanh|khac nhau|nen chon|hay la|uu nhuoc diem|vs|versus|compare|difference|trade[- ]?off)\\b");
    private static final Pattern ROADMAP_PATTERN = Pattern.compile(
            "\\b(?:lo trinh|roadmap|learning plan|tu mat goc|mat goc|tro thanh|de thanh|hoc nhu nao|hoc nhu the nao|muon hoc .* trong \\d+|ke hoach hoc)\\b");
    private static final Pattern DEEP_RESEARCH_PATTERN = Pattern.compile(
            "\\b(?:nghien cuu sau|chuyen sau|toan dien|chi tiet nhat|kien truc|reranking|hybrid search|"
            + "phan tich sau|tong hop nghien cuu|deep research|comprehensive|architecture|benchmark|survey)\\b");
    private static final Pattern VERSION_PATTERN = Pattern.compile(
            "\\b(?:phien ban|lts|release|version|spring boot|java \\d+|python 3\\.\\d+|jdk)\\b");
    private static final Pattern BOOK_COURSE_PATTERN = Pattern.compile(
            "\\b(?:sach|giao trinh|khoa hoc|tai lieu|book|course|tutorial|goi y|de xuat|gioi thieu|recommend)\\b");
    private static final Pattern MULTI_TOPIC_CONNECTOR = Pattern.compile(
            "\\b(?:va|cung voi|ket hop|dong thoi|ngoai ra|and|with|plus)\\b");

    private AdaptiveWebSearchRouter() {}

    static StrategyPlan route(String question,
                              ResearchIntent.Depth requestedDepth,
                              boolean freshRequest,
                              WebSearchProperties properties) {
        String q = fold(question);
        WebSearchProperties props = properties != null ? properties : new WebSearchProperties();

        boolean isDeep = requestedDepth == ResearchIntent.Depth.DEEP || DEEP_RESEARCH_PATTERN.matcher(q).find();
        boolean isComparison = COMPARISON_PATTERN.matcher(q).find();
        boolean isRoadmap = ROADMAP_PATTERN.matcher(q).find();
        boolean isBookOrCourse = BOOK_COURSE_PATTERN.matcher(q).find();
        boolean isVersion = VERSION_PATTERN.matcher(q).find();
        boolean hasMultiTopic = MULTI_TOPIC_CONNECTOR.matcher(q).find() && q.length() > 45;

        SearchStrategy strategy;
        String reason;
        int recommendedMaxQueries;
        if (isDeep) {
            strategy = SearchStrategy.DEEP_SEARCH;
            reason = "DEEP_RESEARCH_SIGNAL";
            recommendedMaxQueries = Math.clamp(Math.min(props.getDeepQueries(), props.getDeep().getMaxQueries()), 3, 5);
        } else if (isComparison) {
            strategy = SearchStrategy.BALANCED_SEARCH;
            reason = "TECHNOLOGY_COMPARISON";
            recommendedMaxQueries = Math.clamp(Math.min(props.getComparisonMaxQueries(), props.getBalanced().getMaxQueries()), 2, 3);
        } else if (isRoadmap) {
            strategy = SearchStrategy.BALANCED_SEARCH;
            reason = "LEARNING_ROADMAP";
            recommendedMaxQueries = Math.clamp(Math.min(props.getRoadmapMaxQueries(), props.getBalanced().getMaxQueries()), 1, 3);
        } else if (ResearchIntent.isCourseLookup(question)) {
            strategy = SearchStrategy.FAST_SEARCH;
            reason = "DIRECT_COURSE_LOOKUP";
            recommendedMaxQueries = 1;
        } else if (isBookOrCourse) {
            strategy = SearchStrategy.BALANCED_SEARCH;
            reason = "BOOK_COURSE_ADVISORY";
            recommendedMaxQueries = Math.clamp(Math.min(props.getBookCourseMaxQueries(), props.getBalanced().getMaxQueries()), 1, 2);
        } else if (requestedDepth == ResearchIntent.Depth.STANDARD || hasMultiTopic) {
            strategy = SearchStrategy.BALANCED_SEARCH;
            reason = "MULTI_TOPIC_BALANCED";
            recommendedMaxQueries = Math.clamp(Math.min(props.getStandardQueries(), props.getBalanced().getMaxQueries()), 1, 3);
        } else {
            strategy = SearchStrategy.FAST_SEARCH;
            reason = "SIMPLE_DIRECT_QUERY";
            recommendedMaxQueries = Math.clamp(props.getFast().getMaxQueries(), 1, 1);
        }

        WebSearchProperties.StrategyBudget budget = switch (strategy) {
            case FAST_SEARCH -> props.getFast();
            case BALANCED_SEARCH -> props.getBalanced();
            case DEEP_SEARCH -> props.getDeep();
        };

        CacheTier tier = freshRequest ? CacheTier.NEWS
                : isVersion ? CacheTier.SOFTWARE_VERSION
                : (isBookOrCourse || isRoadmap) ? CacheTier.BOOK_COURSE
                : CacheTier.FOUNDATIONAL;

        return new StrategyPlan(strategy, budget, tier, freshRequest, reason, recommendedMaxQueries);
    }

    static String fold(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replaceAll("\\s+", " ")
                .strip();
    }
}
