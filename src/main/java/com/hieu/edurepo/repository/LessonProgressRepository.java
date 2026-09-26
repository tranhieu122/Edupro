package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.LessonProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface LessonProgressRepository extends JpaRepository<LessonProgress, Long> {

    List<LessonProgress> findByEnrollmentId(Long enrollmentId);

    Optional<LessonProgress> findByEnrollmentIdAndLessonId(Long enrollmentId, Long lessonId);

    @Query("SELECT p FROM LessonProgress p WHERE p.enrollment.user.id = :userId AND p.enrollment.course.id = :courseId")
    List<LessonProgress> findByUserIdAndCourseId(@Param("userId") Long userId, @Param("courseId") Long courseId);

    long countByEnrollmentIdAndCompletedTrue(Long enrollmentId);

    @Query("SELECT COUNT(p) FROM LessonProgress p WHERE p.enrollment.id = :enrollmentId AND p.lesson.module.id = :moduleId AND p.completed = true")
    long countCompletedByEnrollmentIdAndModuleId(@Param("enrollmentId") Long enrollmentId, @Param("moduleId") Long moduleId);
}
