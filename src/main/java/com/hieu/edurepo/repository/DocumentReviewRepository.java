package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.dto.DocumentRatingSummary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Collection;

/**
 * Kho lưu trữ đánh giá, chấm điểm sao và nhận xét tài liệu của người dùng.
 */
public interface DocumentReviewRepository extends JpaRepository<DocumentReview, Long> {
    Optional<DocumentReview> findByDocumentIdAndUserId(Long documentId, Long userId);
    boolean existsByDocumentIdAndUserId(Long documentId, Long userId);
    List<DocumentReview> findByDocumentIdAndHiddenFalseOrderByCreatedAtDesc(Long documentId);
    List<DocumentReview> findByDocumentIdAndHiddenFalseAndCommentIsNotNullOrderByCreatedAtDesc(Long documentId);
    @EntityGraph(attributePaths = {"document", "user"})
    List<DocumentReview> findAllByOrderByCreatedAtDesc();
    @EntityGraph(attributePaths = {"document", "user"})
    List<DocumentReview> findTop100ByOrderByCreatedAtDesc();
    @EntityGraph(attributePaths = {"document", "user"})
    List<DocumentReview> findTop100ByModerationStatusIgnoreCaseOrderByCreatedAtDesc(String moderationStatus);
    @EntityGraph(attributePaths = {"document", "user"})
    List<DocumentReview> findTop200ByOrderByCreatedAtDesc();
    long countByModerationStatus(String moderationStatus);
    @EntityGraph(attributePaths = "document")
    List<DocumentReview> findByUserIdOrderByUpdatedAtDesc(Long userId);

    @Query("select coalesce(avg(r.rating), 0) from DocumentReview r where r.document.id = :documentId and r.hidden = false")
    double averageVisibleRating(@Param("documentId") Long documentId);

    long countByDocumentIdAndHiddenFalse(Long documentId);

    long countByHiddenFalse();

    @Query("select coalesce(avg(r.rating), 0) from DocumentReview r where r.hidden = false")
    double averageAllVisibleRating();

    @Query("select count(r.id), coalesce(avg(r.rating), 0) from DocumentReview r where r.hidden = false")
    List<Object[]> summarizeAllVisible();

    long countByHiddenFalseAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            java.time.LocalDateTime start, java.time.LocalDateTime end);

    @Query("select coalesce(avg(r.rating), 0) from DocumentReview r where r.hidden = false "
            + "and r.createdAt >= :start and r.createdAt < :end")
    double averageVisibleRatingInRange(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end);

    @Query("select count(r.id), coalesce(avg(r.rating), 0) from DocumentReview r where r.hidden = false "
            + "and r.createdAt >= :start and r.createdAt < :end")
    List<Object[]> summarizeVisibleInRange(
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end);

    @Query("select count(r.id), coalesce(avg(r.rating), 0) from DocumentReview r where r.user.id = :userId")
    List<Object[]> summarizeByUserId(@Param("userId") Long userId);

    @Query("select count(r.id), coalesce(avg(r.rating), 0) from DocumentReview r "
            + "where r.user.id = :userId and r.createdAt >= :start and r.createdAt < :end")
    List<Object[]> summarizeByUserIdInRange(
            @Param("userId") Long userId,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end);

    @Query("select new com.hieu.edurepo.dto.DocumentRatingSummary(r.document.id, avg(r.rating), count(r.id)) "
            + "from DocumentReview r where r.hidden = false and r.document.id in :documentIds "
            + "group by r.document.id")
    List<DocumentRatingSummary> findVisibleRatingSummaries(@Param("documentIds") Collection<Long> documentIds);

    @Query("select r.document from DocumentReview r "
            + "where r.hidden = false and r.document.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
            + "group by r.document "
            + "order by avg(r.rating) desc, count(r.id) desc")
    List<com.hieu.edurepo.entity.Document> findTopRatedDocuments(org.springframework.data.domain.Pageable pageable);

    @Query("select r.document from DocumentReview r "
            + "where r.hidden = false and r.document.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
            + "group by r.document "
            + "order by avg(r.rating) asc, count(r.id) desc")
    List<com.hieu.edurepo.entity.Document> findLowestRatedDocuments(org.springframework.data.domain.Pageable pageable);

    @Query("select r.document from DocumentReview r "
            + "where r.hidden = false and r.document.status = com.hieu.edurepo.enums.DocumentStatus.PUBLISHED "
            + "group by r.document having avg(r.rating) >= :minRating "
            + "order by avg(r.rating) desc, count(r.id) desc")
    List<com.hieu.edurepo.entity.Document> findDocumentsByMinRating(@Param("minRating") double minRating, org.springframework.data.domain.Pageable pageable);

    long countByUserIdAndCreatedAtGreaterThanEqual(Long userId, java.time.LocalDateTime cutoff);

    @Query("select new com.hieu.edurepo.dto.DocumentRatingRankingProjection("
            + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, avg(r.rating), count(r.id)) "
            + "from DocumentReview r "
            + "join r.document d "
            + "left join d.category c "
            + "left join d.createdBy creator "
            + "where r.hidden = false and d.status = :status "
            + "and r.createdAt >= :start and r.createdAt < :end "
            + "group by d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt "
            + "having count(r.id) >= :minReviews "
            + "order by avg(r.rating) desc, count(r.id) desc, d.publishedAt desc, d.id desc")
    List<com.hieu.edurepo.dto.DocumentRatingRankingProjection> findTopRatedInRange(
            @Param("status") com.hieu.edurepo.enums.DocumentStatus status,
            @Param("start") java.time.LocalDateTime start,
            @Param("end") java.time.LocalDateTime end,
            @Param("minReviews") long minReviews,
            org.springframework.data.domain.Pageable pageable);

    @Query("select new com.hieu.edurepo.dto.DocumentRatingRankingProjection("
            + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, avg(r.rating), count(r.id)) "
            + "from DocumentReview r "
            + "join r.document d "
            + "left join d.category c "
            + "left join d.createdBy creator "
            + "where r.hidden = false and d.status = :status "
            + "group by d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt "
            + "having count(r.id) >= :minReviews "
            + "order by avg(r.rating) desc, count(r.id) desc, d.publishedAt desc, d.id desc")
    List<com.hieu.edurepo.dto.DocumentRatingRankingProjection> findTopRatedAllTime(
            @Param("status") com.hieu.edurepo.enums.DocumentStatus status,
            @Param("minReviews") long minReviews,
            org.springframework.data.domain.Pageable pageable);
}
