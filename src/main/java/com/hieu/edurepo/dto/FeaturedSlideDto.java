package com.hieu.edurepo.dto;

import java.io.Serializable;
import java.util.Objects;

/**
 * Data Transfer Object hợp nhất đại diện cho Khóa học và Tài liệu
 * trong Carousel nổi bật (Featured Showcase) trên Trang chủ EduRepo.
 */
public class FeaturedSlideDto implements Serializable {

    public enum SlideType {
        COURSE,
        DOCUMENT
    }

    private Long id;
    private SlideType type;
    private String badgeText;
    private String title;
    private String description;
    private String authorOrInstructor;
    private String categoryName;
    private Long viewCount;
    private Integer enrollmentCount;
    private Double ratingAvg;
    private Long ratingCount;
    private String targetUrl;
    private String imageUrl;
    private String featuredTag;

    public FeaturedSlideDto() {}

    public FeaturedSlideDto(Long id, SlideType type, String badgeText, String title,
                            String description, String authorOrInstructor, String categoryName,
                            Long viewCount, Integer enrollmentCount, Double ratingAvg,
                            Long ratingCount, String targetUrl, String imageUrl, String featuredTag) {
        this.id = id;
        this.type = type;
        this.badgeText = badgeText;
        this.title = title;
        this.description = description;
        this.authorOrInstructor = authorOrInstructor;
        this.categoryName = categoryName;
        this.viewCount = viewCount;
        this.enrollmentCount = enrollmentCount;
        this.ratingAvg = ratingAvg;
        this.ratingCount = ratingCount;
        this.targetUrl = targetUrl;
        this.imageUrl = imageUrl;
        this.featuredTag = featuredTag;
    }

    public boolean isCourse() {
        return SlideType.COURSE.equals(this.type);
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
        if (isCourse()) {
            return (enrollmentCount != null ? enrollmentCount : 0) + " học viên";
        }
        return (viewCount != null ? viewCount : 0) + " lượt xem";
    }

    public String getCtaText() {
        return isCourse() ? "Bắt đầu học" : "Xem tài liệu ngay";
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

    public Integer getEnrollmentCount() {
        return enrollmentCount;
    }

    public void setEnrollmentCount(Integer enrollmentCount) {
        this.enrollmentCount = enrollmentCount;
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
