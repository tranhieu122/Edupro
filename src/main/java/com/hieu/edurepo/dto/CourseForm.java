package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Biểu mẫu DTO dùng cho Quản trị viên khởi tạo hoặc cập nhật toàn bộ thông tin khóa học trực tuyến.
 * <p>
 * Hỗ trợ nhập liệu thông tin cơ bản, mô tả, phân cấp học thuật và các chuỗi văn bản phân cách
 * bởi dòng mới để tự động chuyển đổi thành danh sách chuẩn đầu ra, kỹ năng, công cụ và câu hỏi thường gặp (FAQ).
 * </p>
 */
public class CourseForm {

    /** ID khóa học (null nếu tạo mới, có giá trị nếu đang cập nhật) */
    private Long id;

    /** Tên hiển thị của khóa học (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Tên khóa học không được để trống")
    @Size(max = 255, message = "Tên khóa học tối đa 255 ký tự")
    private String title;

    /** Đường dẫn định danh tĩnh (slug) duy nhất cho khóa học (tự động tạo nếu để trống) */
    private String slug;

    /** Đường dẫn URL hình ảnh đại diện / banner của khóa học */
    private String thumbnailUrl;

    /** Tóm tắt giới thiệu ngắn gọn khóa học (tối đa 500 ký tự) */
    @Size(max = 500, message = "Mô tả ngắn tối đa 500 ký tự")
    private String shortDescription;

    /** Nội dung mô tả chi tiết toàn bộ lộ trình khóa học */
    private String description;

    /** Tên giảng viên hướng dẫn hoặc tổ chức đối tác đào tạo */
    private String authorName;

    /** Ngôn ngữ chính dùng trong bài giảng (mặc định: Tiếng Việt) */
    private String language = "Tiếng Việt";

    /** Cấp độ kiến thức của khóa học (bắt buộc: BEGINNER, INTERMEDIATE, ADVANCED) */
    @NotNull(message = "Vui lòng chọn cấp độ khóa học")
    private CourseLevel level = CourseLevel.BEGINNER;

    /** Tổng thời lượng dự kiến hoàn thành khóa học tính theo giờ */
    private int durationHours = 0;

    /** Trạng thái xuất bản khóa học (DRAFT, PUBLISHED, ARCHIVED) */
    private CourseStatus status = CourseStatus.DRAFT;

    /** ID danh mục ngành học */
    private Long categoryId;

    /** ID bộ môn trực thuộc */
    private Long departmentId;

    /** ID khoa trực thuộc */
    private Long facultyId;

    /** Điều kiện tiên quyết học viên cần đáp ứng trước khi tham gia */
    private String prerequisites;

    /** Nhóm đối tượng người học mà khóa học hướng tới */
    private String targetAudience;

    /** Những điểm nổi bật nhất của chương trình học */
    private String overviewHighlights;

    // Các trường chuỗi đa dòng hoặc phân tách bằng dấu phẩy hỗ trợ nhập liệu tiện lợi cho Admin

    /** Văn bản chứa danh sách mục tiêu đầu ra (mỗi mục tiêu trên một dòng mới) */
    private String learningObjectivesText;

    /** Văn bản chứa danh sách kỹ năng chuyên môn (phân tách bởi dấu phẩy hoặc xuống dòng) */
    private String skillsText;

    /** Văn bản chứa danh sách công cụ / phần mềm sử dụng (phân tách bởi dấu phẩy hoặc xuống dòng) */
    private String toolsText;

    /** Văn bản câu hỏi thường gặp theo định dạng Q: ...\nA: ... */
    private String faqsText;

    public CourseForm() {}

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

    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }

    public Long getDepartmentId() { return departmentId; }
    public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }

    public Long getFacultyId() { return facultyId; }
    public void setFacultyId(Long facultyId) { this.facultyId = facultyId; }

    public String getPrerequisites() { return prerequisites; }
    public void setPrerequisites(String prerequisites) { this.prerequisites = prerequisites; }

    public String getTargetAudience() { return targetAudience; }
    public void setTargetAudience(String targetAudience) { this.targetAudience = targetAudience; }

    public String getOverviewHighlights() { return overviewHighlights; }
    public void setOverviewHighlights(String overviewHighlights) { this.overviewHighlights = overviewHighlights; }

    public String getLearningObjectivesText() { return learningObjectivesText; }
    public void setLearningObjectivesText(String learningObjectivesText) { this.learningObjectivesText = learningObjectivesText; }

    public String getSkillsText() { return skillsText; }
    public void setSkillsText(String skillsText) { this.skillsText = skillsText; }

    public String getToolsText() { return toolsText; }
    public void setToolsText(String toolsText) { this.toolsText = toolsText; }

    public String getFaqsText() { return faqsText; }
    public void setFaqsText(String faqsText) { this.faqsText = faqsText; }
}
