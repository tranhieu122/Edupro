package com.hieu.edurepo.dto;

import com.hieu.edurepo.enums.CourseLevel;

public class CourseFilter {
    private String keyword;
    private Long categoryId;
    private Long departmentId;
    private CourseLevel level;
    private String language;
    private String sort = "newest"; // newest, rating, popular
    private int page = 0;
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
