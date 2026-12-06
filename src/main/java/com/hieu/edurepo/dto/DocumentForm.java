package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

/**
 * Biểu mẫu DTO dùng cho tác giả đăng tải (upload) hoặc chỉnh sửa thông tin học liệu số.
 * <p>
 * Lưu trữ tiêu đề, mô tả, tóm tắt, từ khóa, ngôn ngữ, loại học liệu ({@link LearningResourceType}),
 * bậc học ({@link EducationLevel}), giấy phép ({@link LicenseType}), phân loại khoa/bộ môn/danh mục,
 * tệp đính kèm ({@link MultipartFile}) và ghi chú lý do thay đổi phiên bản.
 * </p>
 */
public class DocumentForm {

    /** Tiêu đề của tài liệu / học liệu (bắt buộc, tối đa 255 ký tự) */
    @NotBlank(message = "Tiêu đề không được để trống")
    @Size(max = 255, message = "Tiêu đề không được vượt quá 255 ký tự")
    private String title;

    /** Mô tả chi tiết nội dung học liệu (bắt buộc, tối đa 10000 ký tự) */
    @NotBlank(message = "Mô tả không được để trống")
    @Size(max = 10000, message = "Mô tả không được vượt quá 10000 ký tự")
    private String description;

    /** Tên của tác giả hoặc nhóm tác giả sáng tác tài liệu (tối đa 255 ký tự) */
    @Size(max = 255, message = "Tên tác giả không được vượt quá 255 ký tự")
    private String authorName;

    /** Bản tóm tắt cô đọng nội dung tài liệu (tối đa 2000 ký tự) */
    @Size(max = 2000, message = "Tóm tắt không được vượt quá 2000 ký tự")
    private String summary;

    /** Danh sách từ khóa tìm kiếm (tags), phân cách bởi dấu phẩy (tối đa 1000 ký tự) */
    @Size(max = 1000, message = "Từ khóa không được vượt quá 1000 ký tự")
    private String keywords;

    /** Mã ngôn ngữ trên biểu mẫu; "other" biểu thị ngôn ngữ khác. */
    @NotBlank(message = "Vui lòng chọn ngôn ngữ")
    @Pattern(regexp = "vi|en|fr|other", message = "Mã ngôn ngữ không hợp lệ")
    private String languageCode = "vi";

    /** Loại hình học liệu (SLIDE, EBOOK, EXAM, SYLLABUS,...) */
    @NotNull(message = "Vui lòng chọn loại học liệu")
    private LearningResourceType learningResourceType = LearningResourceType.OTHER;

    /** Cấp bậc giáo dục phù hợp (Đại học, Thạc sĩ, Phổ thông,...) */
    @NotNull(message = "Vui lòng chọn trình độ")
    private EducationLevel educationLevel = EducationLevel.ALL_LEVELS;

    /** Loại giấy phép bản quyền áp dụng (CC-BY, All Rights Reserved,...) */
    private LicenseType licenseType;

    /** ID danh mục ngành học trực thuộc */
    @NotNull(message = "Vui lòng chọn danh mục")
    private Long categoryId;

    /** ID khoa phụ trách chuyên môn */
    @NotNull(message = "Vui lòng chọn khoa")
    private Long facultyId;

    /** ID bộ môn trực thuộc */
    @NotNull(message = "Vui lòng chọn bộ môn")
    private Long departmentId;

    /** Tệp tin tài liệu số được tải lên (PDF, DOCX, PPTX) */
    private MultipartFile file;

    /** Optional JPEG/PNG cover; left blank when retaining the existing cover. */
    private MultipartFile coverFile;
    private boolean removeCover;

    /** Ghi chú giải thích lý do thay đổi khi tải lên phiên bản cập nhật mới */
    @Size(max = 1000, message = "Ghi chú thay đổi không được vượt quá 1000 ký tự")
    private String changeNote;

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getAuthorName() { return authorName; }
    public void setAuthorName(String authorName) { this.authorName = authorName; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getKeywords() { return keywords; }
    public void setKeywords(String keywords) { this.keywords = keywords; }
    public String getLanguageCode() { return languageCode; }
    public void setLanguageCode(String languageCode) { this.languageCode = languageCode; }
    public LearningResourceType getLearningResourceType() { return learningResourceType; }
    public void setLearningResourceType(LearningResourceType learningResourceType) { this.learningResourceType = learningResourceType; }
    public EducationLevel getEducationLevel() { return educationLevel; }
    public void setEducationLevel(EducationLevel educationLevel) { this.educationLevel = educationLevel; }
    public LicenseType getLicenseType() { return licenseType; }
    public void setLicenseType(LicenseType licenseType) { this.licenseType = licenseType; }
    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
    public Long getFacultyId() { return facultyId; }
    public void setFacultyId(Long facultyId) { this.facultyId = facultyId; }
    public Long getDepartmentId() { return departmentId; }
    public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }
    public MultipartFile getFile() { return file; }
    public void setFile(MultipartFile file) { this.file = file; }
    public MultipartFile getCoverFile() { return coverFile; }
    public void setCoverFile(MultipartFile coverFile) { this.coverFile = coverFile; }
    public boolean isRemoveCover() { return removeCover; }
    public void setRemoveCover(boolean removeCover) { this.removeCover = removeCover; }
    public String getChangeNote() { return changeNote; }
    public void setChangeNote(String changeNote) { this.changeNote = changeNote; }
}
