package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CourseFilter;
import com.hieu.edurepo.dto.CourseForm;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

public interface CourseService {

    Page<Course> getPublishedCourses(CourseFilter filter);

    Course getBySlug(String slug);

    Course getById(Long id);

    Course createCourse(CourseForm form, User createdBy);

    Course updateCourse(Long id, CourseForm form);

    void publishCourse(Long id);

    void archiveCourse(Long id);

    void deleteCourse(Long id);

    List<Course> getRecentPublishedCourses(int limit);

    Page<Course> getAllCoursesForAdmin(Pageable pageable);

    long countTotalCourses();

    long countPublishedCourses();

    List<String> getAvailableLanguages();
}
