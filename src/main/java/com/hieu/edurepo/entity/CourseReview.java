package com.hieu.edurepo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * Đánh giá và nhận xét của học viên cho khóa học (Course Review & Rating).
 * <p>
 * Lưu trữ điểm đánh giá từ 1 đến 5 sao, nội dung nhận xét chi tiết và thời điểm tạo/sửa.
 * Ràng buộc duy nhất đảm bảo mỗi học viên chỉ được đánh giá một khóa học một lần (cặp {@code course_id, user_id}).
 * Hỗ trợ các phương thức tiện ích trích xuất ký tự viết tắt đại diện cho avatar (avatar initial).
 * </p>
 * <p>Bảng CSDL: {@code course_reviews}</p>
 */
@Entity
@Table(name = "course_reviews", uniqueConstraints = {
        @UniqueConstraint(name = "uk_course_reviews_course_user", columnNames = {"course_id", "user_id"})
})
public class CourseReview {

    /** Khóa chính tự động tăng của đánh giá. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Khóa học được đánh giá. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "course_id", nullable = false)
    private Course course;

    /** Học viên thực hiện đánh giá. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Điểm đánh giá (từ 1 đến 5 sao, mặc định là 5). */
    @Column(nullable = false)
    private int rating = 5;

    /** Nội dung bình luận / nhận xét chi tiết của học viên. */
    @Column(columnDefinition = "TEXT")
    private String comment;

    /** Thời điểm đăng tải đánh giá. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm cập nhật đánh giá gần nhất. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Constructor mặc định cho JPA. */
    public CourseReview() {}

    /**
     * Khởi tạo đánh giá khóa học với điểm số và nhận xét.
     *
     * @param course  khóa học được đánh giá
     * @param user    học viên đánh giá
     * @param rating  số sao (1-5)
     * @param comment lời nhận xét
     */
    public CourseReview(Course course, User user, int rating, String comment) {
        this.course = course;
        this.user = user;
        this.rating = rating;
        this.comment = comment;
    }

    /** Callback gán thời điểm tạo khi persist. */
    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
    }

    /** Callback cập nhật thời điểm sửa đổi. */
    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /** @return ID đánh giá. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Khóa học được đánh giá. */
    public Course getCourse() { return course; }
    public void setCourse(Course course) { this.course = course; }

    /** @return Học viên đánh giá. */
    public User getUser() { return user; }
    public void setUser(User user) { this.user = user; }

    /** @return Điểm số (1-5 sao). */
    public int getRating() { return rating; }
    public void setRating(int rating) { this.rating = rating; }

    /** @return Bình luận nhận xét. */
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** @return Thời điểm cập nhật. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    /**
     * Trích xuất chữ cái đầu tiên trong tên người dùng để tạo avatar mặc định hình tròn.
     *
     * @return một ký tự in hoa đại diện (mặc định "U" nếu không xác định)
     */
    public String getAvatarInitial() {
        if (user == null) return "U";
        String name = user.getFullName() != null && !user.getFullName().trim().isEmpty()
                ? user.getFullName().trim() : user.getUsername();
        if (name == null || name.isEmpty()) return "U";
        return name.substring(0, 1).toUpperCase();
    }

    /**
     * Trích xuất 2 ký tự viết tắt đầu và cuối của họ tên người dùng (vd: "Nguyễn Văn An" -> "NA").
     *
     * @return chuỗi viết tắt in hoa (mặc định "HV" - Học viên nếu không có tên)
     */
    public String getUserInitials() {
        if (user == null) return "HV";
        String name = user.getFullName() != null && !user.getFullName().trim().isEmpty()
                ? user.getFullName().trim() : user.getUsername();
        if (name == null || name.isEmpty()) return "HV";
        String[] parts = name.split("\\s+");
        if (parts.length == 1) {
            return parts[0].substring(0, Math.min(2, parts[0].length())).toUpperCase();
        }
        return (parts[0].substring(0, 1) + parts[parts.length - 1].substring(0, 1)).toUpperCase();
    }
}
