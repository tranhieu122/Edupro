package com.hieu.edurepo.assistant.model;

import com.hieu.edurepo.enums.EducationLevel;

/**
 * Kết quả phân loại ý định câu hỏi từ AssistantQueryRouter.
 */
public record RoutingResult(
        QueryIntent intent,
        QueryParameters params,
        String matchedRule
) {
    public enum CatalogSortType {
        COUNT,
        LATEST,
        MOST_VIEWED,
        MOST_DOWNLOADED,
        TOP_RATED,
        BEST,
        LEAST_VIEWED,
        LEAST_DOWNLOADED,
        LOWEST_RATED,
        RECENTLY_UPDATED,
        BY_CATEGORY,
        BY_DEPARTMENT,
        BY_RATING,
        BY_LANGUAGE,
        BY_LEVEL,
        SEARCH
    }

    public enum MetadataField {
        VIEWS,
        DOWNLOADS,
        RATING,
        PUBLISHED_DATE,
        UPDATED_DATE,
        AUTHOR,
        UPLOADER,
        CATEGORY,
        DEPARTMENT,
        VERSIONS,
        FILE_INFO,
        INDEX_STATUS,
        SUMMARY,
        ALL
    }

    public enum FaqTopic {
        UPLOAD_DOC,
        SUBMITTER_REQUEST,
        SEARCH_DOC,
        REVIEW_DOC,
        CHAT_HISTORY,
        SYSTEM_OVERVIEW
    }

    public enum WorkflowTopic {
        MY_DOCUMENT_REVIEWS,
        MY_SUBMITTER_REQUEST
    }

    public record QueryParameters(
            Long documentId,
            String keyword,
            String category,
            String department,
            CatalogSortType sortType,
            Integer limit,
            String language,
            EducationLevel educationLevel,
            Double minRating,
            MetadataField metadataField,
            FaqTopic faqTopic,
            WorkflowTopic workflowTopic
    ) {
        public QueryParameters(Long documentId, String keyword, String category, String department,
                               CatalogSortType sortType, Integer limit, String language,
                               EducationLevel educationLevel, Double minRating,
                               MetadataField metadataField, FaqTopic faqTopic) {
            this(documentId, keyword, category, department, sortType, limit, language,
                    educationLevel, minRating, metadataField, faqTopic, null);
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private Long documentId;
            private String keyword;
            private String category;
            private String department;
            private CatalogSortType sortType;
            private Integer limit = 5;
            private String language;
            private EducationLevel educationLevel;
            private Double minRating;
            private MetadataField metadataField;
            private FaqTopic faqTopic;
            private WorkflowTopic workflowTopic;

            public Builder documentId(Long documentId) { this.documentId = documentId; return this; }
            public Builder keyword(String keyword) { this.keyword = keyword; return this; }
            public Builder category(String category) { this.category = category; return this; }
            public Builder department(String department) { this.department = department; return this; }
            public Builder sortType(CatalogSortType sortType) { this.sortType = sortType; return this; }
            public Builder limit(Integer limit) { this.limit = limit; return this; }
            public Builder language(String language) { this.language = language; return this; }
            public Builder educationLevel(EducationLevel educationLevel) { this.educationLevel = educationLevel; return this; }
            public Builder minRating(Double minRating) { this.minRating = minRating; return this; }
            public Builder metadataField(MetadataField metadataField) { this.metadataField = metadataField; return this; }
            public Builder faqTopic(FaqTopic faqTopic) { this.faqTopic = faqTopic; return this; }
            public Builder workflowTopic(WorkflowTopic workflowTopic) { this.workflowTopic = workflowTopic; return this; }

            public QueryParameters build() {
                return new QueryParameters(documentId, keyword, category, department, sortType, limit,
                        language, educationLevel, minRating, metadataField, faqTopic, workflowTopic);
            }
        }
    }
}

