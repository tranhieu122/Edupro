package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.CourseProgressDto;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.LessonProgress;

public interface CourseProgressService {

    CourseProgressDto getCourseProgress(Long userId, Long courseId, Long currentLessonId);

    LessonProgress markLessonComplete(Long userId, Long courseId, Long lessonId);

    LessonProgress unmarkLessonComplete(Long userId, Long courseId, Long lessonId);

    void recordLessonAccess(Long userId, Long courseId, Long lessonId);

    CourseLesson getNextUnfinishedLesson(Long userId, Long courseId);
}
