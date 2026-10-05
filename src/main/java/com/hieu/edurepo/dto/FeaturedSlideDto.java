package com.hieu.edurepo.dto;

import java.io.Serializable;
import java.util.Objects;

/**
 * Data Transfer Object hợp nhất đại diện cho Khóa học (Course) và Tài liệu (Document)
 * hiển thị trong Carousel nổi bật (Featured Showcase) trên Trang chủ EduRepo.
 * <p>
 * Đóng gói nhãn danh mục, tác giả/giảng viên, xếp hạng sao, số lượt tương tác và đường dẫn hành động nhanh (CTA).
 * </p>
 */
public class FeaturedSlideDto implements Serializable {

    /**
     * Phân loại mục tiêu của Slide nổi bật: Khóa học trực tuyến hoặc Tài liệu học liệu.
     */
    public enum SlideType {
        /** Khóa học trực tuyến */
        COURSE,
        /** Tài liệu số / Giáo trình */
        DOCUMENT
    }

    /** ID định danh của khóa học hoặc tài liệu */
    private Long id;

    /** Loại nội dung nổi bật (COURSE hoặc DOCUMENT) */
    private SlideType type;

    /** Văn bản hiển thị trên huy hiệu nổi bật (ví dụ: "Khóa học Hot", "Tài liệu tiêu biểu") */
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

    /** Tổng số lượt đăng ký học (áp dụng cho khóa học) */
    private Integer enrollmentCount;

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
