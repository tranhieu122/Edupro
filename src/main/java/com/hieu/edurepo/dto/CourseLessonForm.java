package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.LessonType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class CourseLessonForm {

    private Long id;

    private Long moduleId;

    @NotBlank(message = "Tên bài học không được để trống")
    @Size(max = 255, message = "Tên bài học tối đa 255 ký tự")
    private String title;

    private String description;

    @NotNull(message = "Vui lòng chọn loại bài học")
    private LessonType lessonType = LessonType.READING;

    private Long documentId;

    private String videoUrl;

    private String content;

    private int durationMinutes = 0;

    private int displayOrder = 0;

    private boolean previewAllowed = false;

    public CourseLessonForm() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getModuleId() { return moduleId; }
    public void setModuleId(Long moduleId) { this.moduleId = moduleId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public LessonType getLessonType() { return lessonType; }
    public void setLessonType(LessonType lessonType) { this.lessonType = lessonType; }

    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }

    public String getVideoUrl() { return videoUrl; }
    public void setVideoUrl(String videoUrl) { this.videoUrl = videoUrl; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public int getDurationMinutes() { return durationMinutes; }
    public void setDurationMinutes(int durationMinutes) { this.durationMinutes = durationMinutes; }

    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int displayOrder) { this.displayOrder = displayOrder; }

    public boolean isPreviewAllowed() { return previewAllowed; }
    public void setPreviewAllowed(boolean previewAllowed) { this.previewAllowed = previewAllowed; }
}
