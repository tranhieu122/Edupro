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
    List<DocumentReview> findByDocumentIdAndHiddenFalseAndCommentIsNotNullOrderByCreatedAtDesc(Long documentId);
    List<DocumentReview> findAllByOrderByCreatedAtDesc();
    @EntityGraph(attributePaths = "document")
    List<DocumentReview> findByUserIdOrderByUpdatedAtDesc(Long userId);

    @Query("select coalesce(avg(r.rating), 0) from DocumentReview r where r.document.id = :documentId and r.hidden = false")
    double averageVisibleRating(@Param("documentId") Long documentId);

    long countByDocumentIdAndHiddenFalse(Long documentId);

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
}
