package com.hieu.edurepo.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/**
 * DTOs for EduRepo Discovery Experience 12.0 ({@code /explore} and {@code /explore/faculty/{id}}).
 * All counts and items are strictly derived from real {@code PUBLISHED} documents and active DB entities.
 */
public final class DiscoveryDtos {

    private DiscoveryDtos() {
    }

    /**
     * Supported time windows for Trending documents on the Discovery page.
     */
    public enum TrendingPeriod {
        DAY("DAY", "Ngày", 1),
        WEEK("WEEK", "Tuần", 7),
        MONTH("MONTH", "Tháng", 30);

        private final String code;
        private final String label;
        private final int days;

        TrendingPeriod(String code, String label, int days) {
            this.code = code;
            this.label = label;
            this.days = days;
        }

        public String getCode() {
            return code;
        }

        public String getLabel() {
            return label;
        }

        public int getDays() {
            return days;
        }

        /**
         * Parses a query parameter into a {@link TrendingPeriod}, safely defaulting to {@link #WEEK}.
         */
        public static TrendingPeriod fromParam(String raw) {
            if (raw == null || raw.isBlank()) {
                return WEEK;
            }
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "DAY" -> DAY;
                case "MONTH" -> MONTH;
                default -> WEEK;
            };
        }
    }

    /**
     * Faculty Discovery 2.0 card item.
     */
    public record FacultyCard(
            Long id,
            String name,
            String description,
            long publishedDocCount,
            long departmentCount,
            String coverImage,
            String url
    ) {
    }

    /**
     * Department Discovery item linked to its parent faculty.
     */
    public record DepartmentCard(
            Long id,
            String name,
            String description,
            Long facultyId,
            String facultyName,
            long publishedDocCount,
            String url
    ) {
    }

    /**
     * Category Discovery 2.0 card item with semantic icon key.
     */
    public record CategoryCard(
            Long id,
            String name,
            String description,
            long publishedDocCount,
            String iconKey,
            String url
    ) {
    }

    /**
     * Intelligent Topic Discovery pill extracted from published document keywords.
     */
    public record TopicItem(
            String label,
            String query,
            long docCount
    ) {
    }

    /**
     * Unified Document Card 3.0 view model for Discovery sections.
     */
    public record DocumentCard(
            Long id,
            String title,
            String authorName,
            String categoryName,
            Long categoryId,
            String facultyName,
            Long facultyId,
            String departmentName,
            String formatBadge,
            String coverUrl,
            String fallbackCoverUrl,
            String detailUrl,
            long viewCount,
            long downloadCount,
            LocalDateTime publishedAt,
            String reason
    ) {
    }

    /**
     * Aggregated view model for {@code GET /explore}.
     */
    public record ExplorePageData(
            long totalPublishedDocuments,
            long totalActiveFaculties,
            long totalActiveDepartments,
            long totalActiveCategories,
            TrendingPeriod selectedPeriod,
            List<FacultyCard> faculties,
            List<DepartmentCard> departments,
            List<CategoryCard> categories,
            List<TopicItem> topics,
            List<TopicItem> heroSuggestions,
            List<DocumentCard> trendingDocuments,
            List<DocumentCard> recentDocuments,
            List<DocumentCard> personalizedDocuments,
            boolean personalized,
            String personalizationHint
    ) {
    }

    /**
     * Aggregated view model for {@code GET /explore/faculty/{id}}.
     */
    public record FacultyDetailData(
            FacultyCard faculty,
            List<DepartmentCard> departments,
            List<CategoryCard> categories,
            List<TopicItem> topics,
            List<DocumentCard> popularDocuments,
            List<DocumentCard> recentDocuments,
            String repositoryUrl
    ) {
    }
}
