package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.CourseReview;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CourseReviewRepository extends JpaRepository<CourseReview, Long> {

    @EntityGraph(attributePaths = {"user"})
    Page<CourseReview> findByCourseId(Long courseId, Pageable pageable);

    @EntityGraph(attributePaths = {"user"})
    List<CourseReview> findByCourseIdOrderByCreatedAtDesc(Long courseId);

    @EntityGraph(attributePaths = {"user"})
    Optional<CourseReview> findByCourseIdAndUserId(Long courseId, Long userId);

    boolean existsByCourseIdAndUserId(Long courseId, Long userId);

    long countByCourseId(Long courseId);

    long countByCourseIdAndRating(Long courseId, int rating);

    @Query("SELECT r.rating, COUNT(r) FROM CourseReview r WHERE r.course.id = :courseId GROUP BY r.rating")
    List<Object[]> countReviewsGroupByRating(@Param("courseId") Long courseId);

    @Query("SELECT r.course.id, COUNT(r), AVG(r.rating) FROM CourseReview r WHERE r.course.id IN :courseIds GROUP BY r.course.id")
    List<Object[]> countAndAverageByCourseIds(@Param("courseIds") List<Long> courseIds);

    @Query("SELECT AVG(r.rating) FROM CourseReview r WHERE r.course.id = :courseId")
    Double getAverageRating(@Param("courseId") Long courseId);
}
