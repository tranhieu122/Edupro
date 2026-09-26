package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CourseRepository extends JpaRepository<Course, Long> {

    Optional<Course> findBySlug(String slug);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department", "faculty", "createdBy"})
    @Query("SELECT c FROM Course c WHERE c.slug = :slug")
    Optional<Course> findWithRelationsBySlug(@Param("slug") String slug);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department", "faculty", "createdBy"})
    @Query("SELECT c FROM Course c WHERE c.id = :id")
    Optional<Course> findWithRelationsById(@Param("id") Long id);

    boolean existsBySlug(String slug);

    Page<Course> findByStatus(CourseStatus status, Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department"})
    @Query("SELECT c FROM Course c WHERE c.status = 'PUBLISHED' " +
           "AND (:keyword IS NULL OR LOWER(c.title) LIKE LOWER(CONCAT('%', :keyword, '%')) " +
           "     OR LOWER(c.shortDescription) LIKE LOWER(CONCAT('%', :keyword, '%')) " +
           "     OR LOWER(c.authorName) LIKE LOWER(CONCAT('%', :keyword, '%'))) " +
           "AND (:categoryId IS NULL OR c.category.id = :categoryId) " +
           "AND (:departmentId IS NULL OR c.department.id = :departmentId) " +
           "AND (:level IS NULL OR c.level = :level) " +
           "AND (:language IS NULL OR c.language = :language)")
    Page<Course> findPublishedCourses(
            @Param("keyword") String keyword,
            @Param("categoryId") Long categoryId,
            @Param("departmentId") Long departmentId,
            @Param("level") CourseLevel level,
            @Param("language") String language,
            Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department"})
    @Query("SELECT c FROM Course c WHERE c.status = 'PUBLISHED' ORDER BY c.createdAt DESC")
    List<Course> findTopPublished(Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department"})
    @Query("SELECT c FROM Course c WHERE c.status = com.hieu.edurepo.enums.CourseStatus.PUBLISHED " +
           "ORDER BY SIZE(c.enrollments) DESC, (SELECT COALESCE(AVG(r.rating), 0.0) FROM CourseReview r WHERE r.course = c) DESC, c.createdAt DESC")
    List<Course> findTopFeaturedPublished(Pageable pageable);

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department"})
    @Query("SELECT c FROM Course c WHERE c.status = 'PUBLISHED' " +
           "AND (LOWER(c.title) LIKE LOWER(CONCAT('%', :keyword, '%')) " +
           "     OR LOWER(c.shortDescription) LIKE LOWER(CONCAT('%', :keyword, '%')) " +
           "     OR (c.category IS NOT NULL AND LOWER(c.category.name) LIKE LOWER(CONCAT('%', :keyword, '%')))) " +
           "ORDER BY c.createdAt DESC")
    List<Course> findTopPublishedByKeyword(@Param("keyword") String keyword, Pageable pageable);

    @Query("SELECT c FROM Course c WHERE c.status = 'PUBLISHED' ORDER BY c.createdAt DESC")
    List<Course> findTopRecentPublished(Pageable pageable);

    long countByStatus(CourseStatus status);

    @Query("SELECT DISTINCT c.language FROM Course c WHERE c.status = 'PUBLISHED' AND c.language IS NOT NULL")
    List<String> findDistinctPublishedLanguages();

    @org.springframework.data.jpa.repository.EntityGraph(attributePaths = {"category", "department"})
    @Query(value = "SELECT c FROM Course c",
           countQuery = "SELECT COUNT(c) FROM Course c")
    Page<Course> findAllForAdmin(Pageable pageable);
}
