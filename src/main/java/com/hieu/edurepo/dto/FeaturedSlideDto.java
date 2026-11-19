package com.hieu.edurepo.dto;

import java.io.Serializable;
import java.util.Objects;

/**
 * Data Transfer Object đại diện cho tài liệu nổi bật
 * hiển thị trong Carousel nổi bật (Featured Showcase) trên Trang chủ EduRepo.
 * <p>
 * Đóng gói nhãn danh mục, tác giả/giảng viên, xếp hạng sao, số lượt tương tác và đường dẫn hành động nhanh (CTA).
 * </p>
 */
public class FeaturedSlideDto implements Serializable {

    /**
     * Phân loại mục tiêu của slide nổi bật.
     */
    public enum SlideType {
        /** Tài liệu số / Giáo trình */
        DOCUMENT
    }

    /** ID định danh của tài liệu */
    private Long id;

    /** Loại nội dung nổi bật */
    private SlideType type;

    /** Văn bản hiển thị trên huy hiệu nổi bật */
    private String badgeText;

    /** Tiêu đề chính của slide */
    private String title;

    /** Tóm tắt mô tả ngắn gọn */
    private String description;

    /** Tên giảng viên hướng dẫn hoặc tác giả tài liệu */
    private String authorOrInstructor;

    /** Tên danh mục chuyên ngành */
    private String categoryName;

    /** Tổng số lượt xem (áp dụng cho tài liệu) */
    private Long viewCount;


    /** Điểm đánh giá sao trung bình (1.0 - 5.0) */
    private Double ratingAvg;

    /** Tổng số lượt đánh giá */
    private Long ratingCount;

    /** Đường dẫn URL điều hướng khi người dùng nhấn vào slide */
    private String targetUrl;

    /** Đường dẫn URL hình ảnh banner / thumbnail chất lượng cao */
    private String imageUrl;

    /** Nhãn định danh vị trí nổi bật (ví dụ: "hero", "trending") */
    private String featuredTag;

    public FeaturedSlideDto() {}

    public FeaturedSlideDto(Long id, SlideType type, String badgeText, String title,
                            String description, String authorOrInstructor, String categoryName,
                            Long viewCount, Double ratingAvg,
                            Long ratingCount, String targetUrl, String imageUrl, String featuredTag) {
        this.id = id;
        this.type = type;
        this.badgeText = badgeText;
        this.title = title;
        this.description = description;
        this.authorOrInstructor = authorOrInstructor;
        this.categoryName = categoryName;
        this.viewCount = viewCount;
        this.ratingAvg = ratingAvg;
        this.ratingCount = ratingCount;
        this.targetUrl = targetUrl;
        this.imageUrl = imageUrl;
        this.featuredTag = featuredTag;
    }

    public boolean isDocument() {
        return SlideType.DOCUMENT.equals(this.type);
    }

    public boolean hasRating() {
        return ratingAvg != null && ratingCount != null && ratingCount > 0 && ratingAvg > 0.0;
    }

    public boolean hasImage() {
        return imageUrl != null && !imageUrl.isBlank();
    }

    public String getFormattedStats() {
        return (viewCount != null ? viewCount : 0) + " lượt xem";
    }

    public String getCtaText() {
        return "Xem tài liệu ngay";
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public SlideType getType() {
        return type;
    }

    public void setType(SlideType type) {
        this.type = type;
    }

    public String getBadgeText() {
        return badgeText;
    }

    public void setBadgeText(String badgeText) {
        this.badgeText = badgeText;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getAuthorOrInstructor() {
        return authorOrInstructor;
    }

    public void setAuthorOrInstructor(String authorOrInstructor) {
        this.authorOrInstructor = authorOrInstructor;
    }

    public String getCategoryName() {
        return categoryName;
    }

    public void setCategoryName(String categoryName) {
        this.categoryName = categoryName;
    }

    public Long getViewCount() {
        return viewCount;
    }

    public void setViewCount(Long viewCount) {
        this.viewCount = viewCount;
    }

    public Double getRatingAvg() {
        return ratingAvg;
    }

    public void setRatingAvg(Double ratingAvg) {
        this.ratingAvg = ratingAvg;
    }

    public Long getRatingCount() {
        return ratingCount;
    }

    public void setRatingCount(Long ratingCount) {
        this.ratingCount = ratingCount;
    }

    public String getTargetUrl() {
        return targetUrl;
    }

    public void setTargetUrl(String targetUrl) {
        this.targetUrl = targetUrl;
    }

    public String getImageUrl() {
        return imageUrl;
    }

    public void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    public String getFeaturedTag() {
        return featuredTag;
    }

    public void setFeaturedTag(String featuredTag) {
        this.featuredTag = featuredTag;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        FeaturedSlideDto that = (FeaturedSlideDto) o;
        return Objects.equals(id, that.id) && type == that.type;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, type);
    }
}
