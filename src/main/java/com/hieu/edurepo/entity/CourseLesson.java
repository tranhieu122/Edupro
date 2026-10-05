package com.hieu.edurepo.entity;

import com.hieu.edurepo.enums.LessonType;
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
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * Bài học cụ thể trong một Chương/Module của khóa học (Course Lesson).
 * <p>
 * Hỗ trợ đa dạng các hình thức học tập: VIDEO (bài giảng video có videoUrl),
 * READING (bài đọc lý thuyết với trình soạn thảo Markdown/HTML trong content),
 * DOCUMENT (bài học liên kết trực tiếp với tài liệu học thuật đã qua phê duyệt từ kho EduRepo),
 * và ASSIGNMENT (bài tập thực hành). Quản lý thời lượng học (durationMinutes),
 * thứ tự hiển thị (displayOrder) và cờ cho phép học thử miễn phí (previewAllowed).
 * </p>
 * <p>Bảng CSDL: {@code course_lessons}</p>
 */
@Entity
@Table(name = "course_lessons")
public class CourseLesson {

    /** Khóa chính tự động tăng của bài học. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Chương học (CourseModule) chứa bài học này. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "module_id", nullable = false)
    private CourseModule module;

    /** Tiêu đề của bài học. */
    @Column(nullable = false)
    private String title;

    /** Tóm tắt hoặc mô tả ngắn về mục tiêu bài học. */
    @Column(columnDefinition = "TEXT")
    private String description;

    /** Định dạng bài học: VIDEO, READING, DOCUMENT, hoặc ASSIGNMENT. */
    @Enumerated(EnumType.STRING)
    @Column(name = "lesson_type", nullable = false, length = 30)
    private LessonType lessonType = LessonType.READING;

    /**
     * Tham chiếu đến tài liệu học thuật đã có trong kho học liệu EduRepo (nếu bài học thuộc loại DOCUMENT).
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "document_id")
    private Document document;

    /** Đường dẫn URL video bài giảng (hỗ trợ Youtube, Vimeo hoặc video storage nội bộ). */
    @Column(name = "video_url", length = 500)
    private String videoUrl;

    /** Nội dung chi tiết bài học (định dạng HTML/Markdown lưu dưới dạng LONGTEXT). */
    @Column(columnDefinition = "LONGTEXT")
    private String content;

    /** Thời lượng ước tính để hoàn thành bài học (tính bằng phút). */
    @Column(name = "duration_minutes")
    private int durationMinutes = 0;

    /** Thứ tự hiển thị bài học trong chương học (bắt đầu từ 0). */
    @Column(name = "display_order", nullable = false)
    private int displayOrder = 0;

    /** Cờ cho phép học viên chưa đăng ký được học thử trước bài này. */
    @Column(name = "preview_allowed", nullable = false)
    private boolean previewAllowed = false;

    /** Thời điểm bài học được tạo. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Thời điểm nội dung bài học được cập nhật gần nhất. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /** Constructor mặc định cho JPA. */
    public CourseLesson() {}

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

    /** @return ID bài học. */
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    /** @return Chương học sở hữu. */
    public CourseModule getModule() { return module; }
    public void setModule(CourseModule module) { this.module = module; }

    /** @return Tiêu đề bài học. */
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    /** @return Mô tả tóm tắt bài học. */
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    /** @return Loại hình bài học. */
    public LessonType getLessonType() { return lessonType; }
    public void setLessonType(LessonType lessonType) { this.lessonType = lessonType; }

    /** @return Tài liệu học liệu đính kèm. */
    public Document getDocument() { return document; }
    public void setDocument(Document document) { this.document = document; }

    /** @return Đường dẫn URL video. */
    public String getVideoUrl() { return videoUrl; }
    public void setVideoUrl(String videoUrl) { this.videoUrl = videoUrl; }

    /** @return Nội dung bài học. */
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    /** @return Thời lượng học (phút). */
    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }

    /** @return Thứ tự hiển thị. */
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    /** @return Có cho phép học thử không. */
    public boolean isPreviewAllowed() { return previewAllowed; }
    public void setPreviewAllowed(boolean previewAllowed) { this.previewAllowed = previewAllowed; }

    /** @return Thời điểm tạo. */
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** @return Thời điểm cập nhật. */
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
