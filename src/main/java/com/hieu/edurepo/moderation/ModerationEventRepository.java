package com.hieu.edurepo.moderation;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ModerationEventRepository extends JpaRepository<ModerationEventEntity, Long> {

    @Query("SELECT e FROM ModerationEventEntity e WHERE e.createdAt >= :from AND e.createdAt <= :to ORDER BY e.createdAt ASC")
    List<ModerationEventEntity> findByPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            SELECT e FROM ModerationEventEntity e
            WHERE (:contentType IS NULL OR :contentType = '' OR e.contentType = :contentType)
              AND (:decision IS NULL OR :decision = '' OR e.decision = :decision)
              AND (:keyword IS NULL OR :keyword = ''
                   OR LOWER(COALESCE(e.reasonSummary, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(COALESCE(e.violationType, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(COALESCE(e.reasonCode, '')) LIKE LOWER(CONCAT('%', :keyword, '%')))
            ORDER BY e.createdAt DESC
            """)
    Page<ModerationEventEntity> searchEvents(
            @Param("contentType") String contentType,
            @Param("decision") String decision,
            @Param("keyword") String keyword,
            Pageable pageable);

    long countByRestoredByAdminTrue();
}
