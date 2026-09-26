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
 * Entity đại diện cho một khóa học trực tuyến trong hệ thống EduRepo.
 */
@Entity
@Table(name = "courses")
public class Course {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    @Column(name = "short_description", length = 500)
    private String shortDescription;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "author_name")
    private String authorName;

    @Column(length = 50)
    private String language = "Tiếng Việt";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CourseLevel level = CourseLevel.BEGINNER;

    @Column(name = "duration_hours")
    private int durationHours = 0;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private CourseStatus status = CourseStatus.DRAFT;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private Department department;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "faculty_id")
    private Faculty faculty;

    @Column(columnDefinition = "TEXT")
    private String prerequisites;

    @Column(name = "target_audience", columnDefinition = "TEXT")
    private String targetAudience;

    @Column(name = "overview_highlights", columnDefinition = "TEXT")
    private String overviewHighlights;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseModule> modules = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<LearningObjective> learningObjectives = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseSkill> skills = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseTool> tools = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<CourseFAQ> faqs = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<CourseEnrollment> enrollments = new ArrayList<>();

    @OneToMany(mappedBy = "course", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("createdAt DESC")
    private List<CourseReview> reviews = new ArrayList<>();

    public Course() {}

    @PrePersist
    public void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    public void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    @jakarta.persistence.Transient
    private Integer moduleCount;

    @jakarta.persistence.Transient
    private Integer lessonCount;

    @jakarta.persistence.Transient
    private Integer enrollmentCount;

    @jakarta.persistence.Transient
    private Double averageRating;

    @jakarta.persistence.Transient
    private Integer reviewCount;

    public int getLessonCount() {
        if (lessonCount != null) return lessonCount;
        if (modules != null && org.hibernate.Hibernate.isInitialized(modules)) {
            return modules.stream().mapToInt(m -> (m.getLessons() != null && org.hibernate.Hibernate.isInitialized(m.getLessons())) ? m.getLessons().size() : 0).sum();
        }
        return 0;
    }

    public void setLessonCount(Integer lessonCount) { this.lessonCount = lessonCount; }

    public int getModuleCount() {
        if (moduleCount != null) return moduleCount;
        if (modules != null && org.hibernate.Hibernate.isInitialized(modules)) {
            return modules.size();
        }
        return 0;
    }

    public void setModuleCount(Integer moduleCount) { this.moduleCount = moduleCount; }

    public int getEnrollmentCount() {
        if (enrollmentCount != null) return enrollmentCount;
        if (enrollments != null && org.hibernate.Hibernate.isInitialized(enrollments)) {
            return enrollments.size();
        }
        return 0;
    }

    public void setEnrollmentCount(Integer enrollmentCount) { this.enrollmentCount = enrollmentCount; }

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

    public String getPartnerName() {
        if (authorName != null && !authorName.isBlank()) {
            return authorName;
        }
        if (department != null && department.getName() != null && !department.getName().isBlank()) {
            return department.getName();
        }
        return "EduPro";
    }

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

    public boolean isSpecialization() {
        return level == CourseLevel.ADVANCED || durationHours >= 20;
    }

    public boolean isNewRelease() {
        return createdAt != null && createdAt.isAfter(LocalDateTime.now().minusDays(30));
    }
}
