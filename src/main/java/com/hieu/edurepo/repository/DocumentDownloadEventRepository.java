package com.hieu.edurepo.repository;

import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.dto.DocumentCountProjection;
import com.hieu.edurepo.entity.DocumentDownloadEvent;
import com.hieu.edurepo.enums.DocumentStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Kho lưu trữ và truy vấn thống kê sự kiện tải xuống thành công của học liệu.
 */
public interface DocumentDownloadEventRepository extends JpaRepository<DocumentDownloadEvent, Long> {

    boolean existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(
            Long documentId, String actorFingerprint, LocalDateTime cutoff);

    long countByOccurredAtGreaterThanEqualAndOccurredAtLessThan(LocalDateTime start, LocalDateTime end);

    long countByUserId(Long userId);

    long countByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThan(
            Long userId, LocalDateTime start, LocalDateTime end);

    @Query("select e.occurredAt from DocumentDownloadEvent e "
            + "where e.user.id = :userId and e.occurredAt >= :start and e.occurredAt < :end")
    List<LocalDateTime> findOccurredAtByUserIdBetween(
            @Param("userId") Long userId,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    @Query("select year(e.occurredAt), month(e.occurredAt), count(e.id) "
            + "from DocumentDownloadEvent e "
            + "where e.occurredAt >= :start and e.occurredAt < :end "
            + "group by year(e.occurredAt), month(e.occurredAt)")
    List<Object[]> countMonthlyBetween(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);

    @Query("select new com.hieu.edurepo.dto.DocumentEventRankingProjection("
            + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, count(e.id)) "
            + "from DocumentDownloadEvent e "
            + "join e.document d "
            + "left join d.category c "
            + "left join d.createdBy creator "
            + "where d.status = :status "
            + "and e.occurredAt >= :start and e.occurredAt < :end "
            + "group by d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt "
            + "order by count(e.id) desc, d.publishedAt desc, d.id desc")
    List<DocumentEventRankingProjection> findTopDownloadedInRange(
            @Param("status") DocumentStatus status,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end,
            Pageable pageable);

    @Query("select new com.hieu.edurepo.dto.DocumentEventRankingProjection("
            + "d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt, count(e.id)) "
            + "from DocumentDownloadEvent e "
            + "join e.document d "
            + "left join d.category c "
            + "left join d.createdBy creator "
            + "where d.status = :status "
            + "group by d.id, d.title, c.name, d.authorName, creator.fullName, d.publishedAt "
            + "order by count(e.id) desc, d.publishedAt desc, d.id desc")
    List<DocumentEventRankingProjection> findTopDownloadedAllTime(
            @Param("status") DocumentStatus status,
            Pageable pageable);

    @Query("select new com.hieu.edurepo.dto.DocumentCountProjection(d.id, count(e.id)) "
            + "from DocumentDownloadEvent e join e.document d "
            + "where d.status = :status and d.id in :documentIds "
            + "and e.occurredAt >= :start and e.occurredAt < :end "
            + "group by d.id")
    List<DocumentCountProjection> countDownloadsForDocumentsInRange(
            @Param("status") DocumentStatus status,
            @Param("documentIds") List<Long> documentIds,
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);
}
