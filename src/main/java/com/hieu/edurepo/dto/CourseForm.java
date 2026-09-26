package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class CourseForm {

    private Long id;

    @NotBlank(message = "Tên khóa học không được để trống")
    @Size(max = 255, message = "Tên khóa học tối đa 255 ký tự")
    private String title;

    private String slug;

    private String thumbnailUrl;

    @Size(max = 500, message = "Mô tả ngắn tối đa 500 ký tự")
    private String shortDescription;

    private String description;

    private String authorName;

    private String language = "Tiếng Việt";

    @NotNull(message = "Vui lòng chọn cấp độ khóa học")
    private CourseLevel level = CourseLevel.BEGINNER;

    private int durationHours = 0;

    private CourseStatus status = CourseStatus.DRAFT;

    private Long categoryId;

    private Long departmentId;

    private Long facultyId;

    private String prerequisites;

    private String targetAudience;

    private String overviewHighlights;

    // Multiline or comma-separated strings for admin convenience
    private String learningObjectivesText; // each on a new line
    private String skillsText;             // comma or newline separated
    private String toolsText;              // comma or newline separated
    private String faqsText;               // Q: ...\nA: ... format or handled via list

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
