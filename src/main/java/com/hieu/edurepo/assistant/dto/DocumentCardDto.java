package com.hieu.edurepo.assistant.dto;

/**
 * DTO đại diện cho một thẻ tài liệu trong kết quả tìm kiếm/catalog.
 * Được định dạng an toàn cho JSON frontend, không trả về JPA entity trực tiếp,
 * tránh hoàn toàn LazyInitializationException và tuần hoàn serialize.
 */
public record DocumentCardDto(
        Long id,
        String title,
        String summary,
        String description,
        String categoryName,
        String departmentName,
        String authorName,
        String languageCode,
        String educationLevel,
        Double averageRating,
        Long ratingCount,
        Long viewCount,
        Long downloadCount,
        String publishedAt,
        String updatedAt,
        String fileName,
        String fileType,
        String viewUrl,
        String downloadUrl
) {
    /** Constructor tương thích ngược với 12 tham số trước đây */
    public DocumentCardDto(Long id, String title, String summary, String categoryName, String authorName,
                           Double averageRating, Long ratingCount, Long viewCount, Long downloadCount,
                           String publishedAt, String viewUrl, String downloadUrl) {
        this(id, title, summary, summary, categoryName, null, authorName, "vi", "ALL_LEVELS",
                averageRating, ratingCount, viewCount, downloadCount, publishedAt, publishedAt, null, "pdf", viewUrl, downloadUrl);
    }
}
