package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseModule;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CourseModuleRepository extends JpaRepository<CourseModule, Long> {

    @EntityGraph(attributePaths = {"lessons", "lessons.document"})
    List<CourseModule> findByCourseIdOrderByDisplayOrderAsc(Long courseId);

    long countByCourseId(Long courseId);

    @org.springframework.data.jpa.repository.Query("SELECT m.course.id, COUNT(m) FROM CourseModule m WHERE m.course.id IN :courseIds GROUP BY m.course.id")
    List<Object[]> countByCourseIds(@org.springframework.data.repository.query.Param("courseIds") List<Long> courseIds);
}
