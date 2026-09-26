package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseEnrollment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CourseEnrollmentRepository extends JpaRepository<CourseEnrollment, Long> {

    Optional<CourseEnrollment> findByUserIdAndCourseId(Long userId, Long courseId);

    boolean existsByUserIdAndCourseId(Long userId, Long courseId);

    List<CourseEnrollment> findByUserIdOrderByEnrolledAtDesc(Long userId);

    long countByCourseId(Long courseId);

    Page<CourseEnrollment> findByCourseId(Long courseId, Pageable pageable);

    @org.springframework.data.jpa.repository.Query("SELECT e.course.id, COUNT(e) FROM CourseEnrollment e WHERE e.course.id IN :courseIds GROUP BY e.course.id")
    List<Object[]> countByCourseIds(@org.springframework.data.repository.query.Param("courseIds") List<Long> courseIds);
}
