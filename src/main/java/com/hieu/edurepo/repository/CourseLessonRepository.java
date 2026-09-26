package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseLesson;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CourseLessonRepository extends JpaRepository<CourseLesson, Long> {

    List<CourseLesson> findByModuleIdOrderByDisplayOrderAsc(Long moduleId);

    long countByModuleId(Long moduleId);

    @Query("SELECT COUNT(l) FROM CourseLesson l WHERE l.module.course.id = :courseId")
    long countByCourseId(@Param("courseId") Long courseId);

    @Query("SELECT l.module.course.id, COUNT(l) FROM CourseLesson l WHERE l.module.course.id IN :courseIds GROUP BY l.module.course.id")
    List<Object[]> countByCourseIds(@Param("courseIds") List<Long> courseIds);

    @Query("SELECT l FROM CourseLesson l WHERE l.module.course.id = :courseId ORDER BY l.module.displayOrder ASC, l.displayOrder ASC")
    List<CourseLesson> findAllByCourseIdOrdered(@Param("courseId") Long courseId);

    @Query("SELECT l FROM CourseLesson l WHERE l.module.course.id = :courseId ORDER BY l.module.displayOrder ASC, l.displayOrder ASC LIMIT 1")
    Optional<CourseLesson> findFirstByCourseId(@Param("courseId") Long courseId);
}
