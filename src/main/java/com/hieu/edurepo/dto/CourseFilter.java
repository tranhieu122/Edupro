package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.CourseLevel;

/**
 * DTO chứa các tiêu chí lọc, tìm kiếm và phân trang danh sách khóa học trực tuyến.
 * <p>
 * Phục vụ thanh công cụ tìm kiếm và lọc trên trang danh mục khóa học người dùng (Course Catalog).
 * </p>
 */
public class CourseFilter {

    /** Từ khóa tìm kiếm trong tiêu đề hoặc mô tả khóa học */
    private String keyword;

    /** ID danh mục khóa học cần lọc */
    private Long categoryId;

    /** ID bộ môn / khoa quản lý cần lọc */
    private Long departmentId;

    /** Cấp độ khó của khóa học (BEGINNER, INTERMEDIATE, ADVANCED) */
    private CourseLevel level;

    /** Ngôn ngữ giảng dạy (ví dụ: Tiếng Việt, English) */
    private String language;

    /** Tiêu chí sắp xếp: "newest" (mới nhất), "rating" (đánh giá cao nhất), "popular" (nhiều học viên nhất) */
    private String sort = "newest";

    /** Chỉ số trang hiển thị (bắt đầu từ 0) */
    private int page = 0;

    /** Kích thước phân trang (số khóa học hiển thị trên một trang) */
    private int size = 12;

    public CourseFilter() {}

    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }

    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }

    public Long getDepartmentId() { return departmentId; }
    public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }

    public CourseLevel getLevel() { return level; }
    public void setLevel(CourseLevel level) { this.level = level; }

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; }

    public String getSort() { return sort; }
    public void setSort(String sort) { this.sort = sort; }

    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }

    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }
}
