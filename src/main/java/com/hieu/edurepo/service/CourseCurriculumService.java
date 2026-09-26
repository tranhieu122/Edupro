package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CourseLessonForm;
import com.hieu.edurepo.dto.CourseModuleForm;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;

import java.util.List;

public interface CourseCurriculumService {

    List<CourseModule> getModulesByCourseId(Long courseId);

    CourseModule getModuleById(Long moduleId);

    CourseModule addModule(Long courseId, CourseModuleForm form);

    CourseModule updateModule(Long moduleId, CourseModuleForm form);

    void deleteModule(Long moduleId);

    void moveModule(Long moduleId, boolean up);

    List<CourseLesson> getLessonsByModuleId(Long moduleId);

    CourseLesson getLessonById(Long lessonId);

    CourseLesson addLesson(Long moduleId, CourseLessonForm form);

    CourseLesson updateLesson(Long lessonId, CourseLessonForm form);

    void deleteLesson(Long lessonId);

    void moveLesson(Long lessonId, boolean up);

    CourseLesson getFirstLesson(Long courseId);

    CourseLesson getNextLesson(Long courseId, Long currentLessonId);

    CourseLesson getPreviousLesson(Long courseId, Long currentLessonId);
}
