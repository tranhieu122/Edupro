package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Entity đại diện cho một khóa học trực tuyến (Online Course) trong hệ sinh thái EduRepo.
 * <p>
 * Lưu trữ đầy đủ siêu dữ liệu của khóa học bao gồm: tiêu đề, đường dẫn định danh tĩnh (slug),
 * thông tin giảng viên/đối tác đào tạo, độ khó ({@link CourseLevel}), thời lượng, trạng thái phát hành ({@link CourseStatus}),
 * phân loại danh mục, khoa/bộ môn và các quan hệ 1-N (One-to-Many) với chương trình học (modules),
 * bài học (lessons), mục tiêu đầu ra (learning objectives), kỹ năng (skills), công cụ (tools),
 * câu hỏi thường gặp (FAQs), lượt đăng ký (enrollments) và đánh giá (reviews).
 * </p>
 */
@Entity
@Table(name = "courses")
public class Course {

    /** Khóa chính tự động tăng của khóa học */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Tiêu đề hiển thị của khóa học (bắt buộc) */
    @Column(nullable = false)
    private String title;

    /** Chuỗi định danh tĩnh URL-friendly duy nhất trong toàn hệ thống */
    @Column(nullable = false, unique = true)
    private String slug;

    /** Đường dẫn ảnh đại diện (banner/thumbnail) của khóa học */
    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    /** Mô tả ngắn gọn (tóm tắt) hiển thị trên danh thiếp khóa học hoặc thẻ tìm kiếm */
    @Column(name = "short_description", length = 500)
    private String shortDescription;

    /** Mô tả chi tiết toàn bộ nội dung, lộ trình và lợi ích của khóa học (hỗ trợ định dạng văn bản lớn) */
    @Column(columnDefinition = "TEXT")
    private String description;

    /** Tên giảng viên phụ trách hoặc người hướng dẫn khóa học */
    @Column(name = "author_name")
    private String authorName;

    /** Ngôn ngữ giảng dạy chính của khóa học (mặc định: Tiếng Việt) */
    @Column(length = 50)
    private String language = "Tiếng Việt";

    /** Cấp độ/độ khó của khóa học (BEGINNER, INTERMEDIATE, ADVANCED) */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CourseLevel level = CourseLevel.BEGINNER;

    /** Ước tính tổng thời lượng học tập tính theo giờ */
    @Column(name = "duration_hours")
    private int durationHours = 0;

    /** Trạng thái xuất bản của khóa học (DRAFT, PUBLISHED, ARCHIVED) */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CourseStatus status = CourseStatus.DRAFT;

    /** Danh mục ngành/chủ đề mà khóa học trực thuộc */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    /** Bộ môn phụ trách chuyên môn của khóa học */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private Department department;

    /** Khoa quản lý của khóa học */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "faculty_id")
    private Faculty faculty;

    /** Kiến thức/điều kiện tiên quyết học viên cần có trước khi tham gia khóa học */
    @Column(columnDefinition = "TEXT")
    private String prerequisites;

    /** Đối tượng người học mục tiêu mà khóa học hướng tới */
    @Column(name = "target_audience", columnDefinition = "TEXT")
    private String targetAudience;

    /** Điểm nổi bật, điểm khác biệt chính của khóa học */
    @Column(name = "overview_highlights", columnDefinition = "TEXT")
    private String overviewHighlights;

    /** Tài khoản người dùng (giảng viên/admin) đã tạo khóa học này */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    /** Thời điểm khởi tạo bản ghi khóa học trong hệ thống */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm cập nhật thông tin khóa học gần nhất */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Thời điểm chính thức phê duyệt và phát hành khóa học ra cộng đồng */
    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    /** Danh sách các chương/học phần trong khóa học, sắp xếp theo thứ tự hiển thị tăng dần */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseModule> modules = new ArrayList<>();

    /** Danh sách chuẩn đầu ra / mục tiêu học tập của khóa học */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<LearningObjective> learningObjectives = new ArrayList<>();

    /** Danh sách kỹ năng chuyên môn học viên sẽ đạt được */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseSkill> skills = new ArrayList<>();

    /** Danh sách các công cụ, phần mềm, thư viện sử dụng trong khóa học */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseTool> tools = new ArrayList<>();

    /** Danh sách các câu hỏi thường gặp (FAQ) liên quan đến khóa học */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseFAQ> faqs = new ArrayList<>();

    /** Danh sách các lượt ghi danh / đăng ký học của học viên */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CourseEnrollment> enrollments = new ArrayList<>();

    /** Danh sách các đánh giá, phản hồi và xếp hạng sao từ học viên */
    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt DESC")
    private List<CourseReview> reviews = new ArrayList<>();

    /** Khởi tạo đối tượng Course mặc định */
    public Course() {}

    /**
     * Tự động gán thời điểm tạo và cập nhật trước khi lưu xuống cơ sở dữ liệu.
     */
    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    /**
     * Tự động cập nhật thời điểm sửa đổi trước khi cập nhật bản ghi trong cơ sở dữ liệu.
     */
    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    /** Biến tạm thời (Transient): Tổng số học phần được tính toán hoặc nạp trước */
    @jakarta.persistence.Transient
    private Integer moduleCount;

    /** Biến tạm thời (Transient): Tổng số bài học được tính toán hoặc nạp trước */
    @jakarta.persistence.Transient
    private Integer lessonCount;

    /** Biến tạm thời (Transient): Tổng số học viên đã đăng ký */
    @jakarta.persistence.Transient
    private Integer enrollmentCount;

    /** Biến tạm thời (Transient): Điểm đánh giá trung bình */
    @jakarta.persistence.Transient
    private Double averageRating;

    /** Biến tạm thời (Transient): Tổng số lượt đánh giá */
    @jakarta.persistence.Transient
    private Integer reviewCount;

    /**
     * Tính tổng số bài học của toàn bộ các học phần trong khóa học.
     * @return số lượng bài học thực tế hoặc giá trị đã nạp sẵn
     */
    public int getLessonCount() {
        if (lessonCount != null) return lessonCount;
        if (modules != null && org.hibernate.Hibernate.isInitialized(modules)) {
            return modules.stream().mapToInt(m -> (m.getLessons() != null && org.hibernate.Hibernate.isInitialized(m.getLessons())) ? m.getLessons().size() : 0).sum();
        }
        return 0;
    }

    public void setLessonCount(Integer lessonCount) { this.lessonCount = lessonCount; }

    /**
     * Tính tổng số học phần trong khóa học.
     * @return số lượng module
     */
    public int getModuleCount() {
        if (moduleCount != null) return moduleCount;
        if (modules != null && org.hibernate.Hibernate.isInitialized(modules)) {
            return modules.size();
        }
        return 0;
    }

    public void setModuleCount(Integer moduleCount) { this.moduleCount = moduleCount; }

    /**
     * Tính tổng số học viên đăng ký khóa học.
     * @return số lượt ghi danh
     */
    public int getEnrollmentCount() {
        if (enrollmentCount != null) return enrollmentCount;
        if (enrollments != null && org.hibernate.Hibernate.isInitialized(enrollments)) {
            return enrollments.size();
        }
        return 0;
    }

    public void setEnrollmentCount(Integer enrollmentCount) { this.enrollmentCount = enrollmentCount; }

    /**
     * Tính điểm đánh giá trung bình (làm tròn đến 1 chữ số thập phân).
     * @return điểm trung bình từ 1.0 đến 5.0 (mặc định 5.0 nếu chưa có đánh giá)
     */
    public double getAverageRating() {
        if (averageRating != null) return averageRating;
        if (reviews != null && org.hibernate.Hibernate.isInitialized(reviews) && !reviews.isEmpty()) {
            double sum = 0;
            for (CourseReview r : reviews) {
                sum += r.getRating();
            }
            return Math.round((sum / reviews.size()) * 10.0) / 10.0;
        }
        return 5.0;
    }

    public void setAverageRating(Double averageRating) { this.averageRating = averageRating; }

    /**
     * Tính tổng số lượt đánh giá của khóa học.
     * @return số lượng nhận xét
     */
    public int getReviewCount() {
        if (reviewCount != null) return reviewCount;
        if (reviews != null && org.hibernate.Hibernate.isInitialized(reviews)) {
            return reviews.size();
        }
        return 0;
    }

    public void setReviewCount(Integer reviewCount) { this.reviewCount = reviewCount; }

    // Getters and Setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getSlug() { return slug; }
    public void setSlug(String slug) { this.slug = slug; }

    public String getThumbnailUrl() { return thumbnailUrl; }
    public void setThumbnailUrl(String thumbnailUrl) { this.thumbnailUrl = thumbnailUrl; }

    public String getShortDescription() { return shortDescription; }
    public void setShortDescription(String shortDescription) { this.shortDescription = shortDescription; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getAuthorName() { return authorName; }
    public void setAuthorName(String authorName) { this.authorName = authorName; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public CourseLevel getLevel() { return level; }
    public void setLevel(CourseLevel level) { this.level = level; }

    public int getDurationHours() { return durationHours; }
    public void setDurationHours(int durationHours) { this.durationHours = durationHours; }

    public CourseStatus getStatus() { return status; }
    public void setStatus(CourseStatus status) { this.status = status; }

    public Category getCategory() { return category; }
    public void setCategory(Category category) { this.category = category; }

    public Department getDepartment() { return department; }
    public void setDepartment(Department department) { this.department = department; }

    public Faculty getFaculty() { return faculty; }
    public void setFaculty(Faculty faculty) { this.faculty = faculty; }

    public String getPrerequisites() { return prerequisites; }
    public void setPrerequisites(String prerequisites) { this.prerequisites = prerequisites; }

    public String getTargetAudience() { return targetAudience; }
    public void setTargetAudience(String targetAudience) { this.targetAudience = targetAudience; }

    public String getOverviewHighlights() { return overviewHighlights; }
    public void setOverviewHighlights(String overviewHighlights) { this.overviewHighlights = overviewHighlights; }

    public User getCreatedBy() { return createdBy; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public LocalDateTime getPublishedAt() { return publishedAt; }
    public void setPublishedAt(LocalDateTime publishedAt) { this.publishedAt = publishedAt; }

    public List<CourseModule> getModules() { return modules; }
    public void setModules(List<CourseModule> modules) { this.modules = modules; }

    public List<LearningObjective> getLearningObjectives() { return learningObjectives; }
    public void setLearningObjectives(List<LearningObjective> learningObjectives) { this.learningObjectives = learningObjectives; }

    public List<CourseSkill> getSkills() { return skills; }
    public void setSkills(List<CourseSkill> skills) { this.skills = skills; }

    public List<CourseTool> getTools() { return tools; }
    public void setTools(List<CourseTool> tools) { this.tools = tools; }

    public List<CourseFAQ> getFaqs() { return faqs; }
    public void setFaqs(List<CourseFAQ> faqs) { this.faqs = faqs; }

    public List<CourseEnrollment> getEnrollments() { return enrollments; }
    public void setEnrollments(List<CourseEnrollment> enrollments) { this.enrollments = enrollments; }

    public List<CourseReview> getReviews() { return reviews; }
    public void setReviews(List<CourseReview> reviews) { this.reviews = reviews; }

    /**
     * Xác định tên đối tác hoặc đơn vị đào tạo (ưu tiên tên tác giả, kế đến tên bộ môn, mặc định là EduPro).
     * @return tên đại diện đối tác đào tạo
     */
    public String getPartnerName() {
        if (authorName != null && !authorName.isBlank()) {
            return authorName;
        }
        if (department != null && department.getName() != null && !department.getName().isBlank()) {
            return department.getName();
        }
        return "EduPro";
    }

    /**
     * Lấy 2 ký tự viết tắt đại diện cho đối tác đào tạo phục vụ hiển thị avatar ngắn gọn.
     * @return 2 chữ cái in hoa viết tắt
     */
    public String getPartnerInitial() {
        String name = getPartnerName();
        if (name == null || name.isBlank() || name.equalsIgnoreCase("EduPro")) return "EP";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2) {
            String p1 = parts[0].replaceAll("[^a-zA-Z0-9À-ỹ]", "");
            String p2 = parts[1].replaceAll("[^a-zA-Z0-9À-ỹ]", "");
            String c1 = p1.isEmpty() ? "E" : p1.substring(0, 1);
            String c2 = p2.isEmpty() ? "P" : p2.substring(0, 1);
            return (c1 + c2).toUpperCase();
        }
        return name.substring(0, Math.min(2, name.length())).toUpperCase();
    }

    /**
     * Kiểm tra khóa học có thuộc dạng chuyên đề chuyên sâu (Specialization) hay không.
     * @return true nếu khóa học thuộc cấp độ ADVANCED hoặc có thời lượng >= 20 giờ
     */
    public boolean isSpecialization() {
        return level == CourseLevel.ADVANCED || durationHours >= 20;
    }

    /**
     * Kiểm tra xem khóa học có phải khóa học mới phát hành trong vòng 30 ngày qua hay không.
     * @return true nếu được tạo trong 30 ngày trở lại đây
     */
    public boolean isNewRelease() {
        return createdAt != null && createdAt.isAfter(LocalDateTime.now().minusDays(30));
    }
}
