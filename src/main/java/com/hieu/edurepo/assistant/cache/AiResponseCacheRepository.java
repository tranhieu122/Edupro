package com.hieu.edurepo.assistant.cache;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AiResponseCacheRepository extends JpaRepository<AiResponseCacheEntity, Long> {

    Optional<AiResponseCacheEntity> findByCacheKey(String cacheKey);

    List<AiResponseCacheEntity> findByQuestionHashAndStatus(String questionHash, String status);

    List<AiResponseCacheEntity> findByStatusAndExpiresAtAfter(String status, LocalDateTime now);

    @Query("""
            SELECT c FROM AiResponseCacheEntity c
            WHERE c.status = 'ACTIVE'
              AND c.expiresAt > :now
              AND c.accessScope = :accessScope
              AND c.language = :language
              AND c.knowledgeVersion = :knowledgeVersion
              AND c.promptVersion = :promptVersion
              AND c.modelVersion = :modelVersion
              AND c.embeddingVector IS NOT NULL
            ORDER BY c.hitCount DESC, c.updatedAt DESC
            """)
    List<AiResponseCacheEntity> findSemanticCandidates(
            @Param("accessScope") String accessScope,
            @Param("language") String language,
            @Param("knowledgeVersion") String knowledgeVersion,
            @Param("promptVersion") String promptVersion,
            @Param("modelVersion") String modelVersion,
            @Param("now") LocalDateTime now,
            Pageable pageable);

    @Modifying
    @Transactional
    @Query("UPDATE AiResponseCacheEntity c SET c.hitCount = c.hitCount + 1, c.lastHitAt = :now WHERE c.id = :id")
    int incrementHitCount(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("""
            UPDATE AiResponseCacheEntity c
            SET c.status = 'INVALIDATED', c.invalidationReason = :reason, c.updatedAt = :now
            WHERE c.id IN :ids AND c.status = 'ACTIVE'
            """)
    int invalidateByIds(@Param("ids") Collection<Long> ids, @Param("reason") String reason, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("""
            UPDATE AiResponseCacheEntity c
            SET c.status = 'EXPIRED', c.updatedAt = :now
            WHERE c.status = 'ACTIVE' AND c.expiresAt <= :now
            """)
    int markExpiredEntries(@Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("""
            DELETE FROM AiResponseCacheEntity c
            WHERE c.status IN ('EXPIRED', 'INVALIDATED') OR c.expiresAt <= :now
            """)
    int purgeExpiredAndInvalidated(@Param("now") LocalDateTime now);

    long countByStatus(String status);

    @Query("SELECT COUNT(c) FROM AiResponseCacheEntity c WHERE c.status = 'ACTIVE' AND c.expiresAt > :now")
    long countActiveValid(@Param("now") LocalDateTime now);

    @Query("SELECT COUNT(c) FROM AiResponseCacheEntity c WHERE c.status = 'EXPIRED' OR (c.status = 'ACTIVE' AND c.expiresAt <= :now)")
    long countExpiredTotal(@Param("now") LocalDateTime now);

    @Query("""
            SELECT c FROM AiResponseCacheEntity c
            WHERE (:status IS NULL OR :status = '' OR c.status = :status)
              AND (:accessScope IS NULL OR :accessScope = '' OR c.accessScope = :accessScope)
              AND (:keyword IS NULL OR :keyword = ''
                   OR LOWER(c.originalQuestion) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(c.normalizedQuestion) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(COALESCE(c.topic, '')) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(c.intent) LIKE LOWER(CONCAT('%', :keyword, '%')))
            ORDER BY c.hitCount DESC, c.updatedAt DESC
            """)
    Page<AiResponseCacheEntity> searchAdminEntries(
            @Param("keyword") String keyword,
            @Param("status") String status,
            @Param("accessScope") String accessScope,
            Pageable pageable);

    @Query("SELECT c FROM AiResponseCacheEntity c ORDER BY c.hitCount DESC, c.lastHitAt DESC")
    List<AiResponseCacheEntity> findTopReused(Pageable pageable);

    @Query("SELECT COALESCE(c.topic, 'Chung'), COUNT(c), COALESCE(SUM(c.hitCount), 0) FROM AiResponseCacheEntity c GROUP BY COALESCE(c.topic, 'Chung') ORDER BY COALESCE(SUM(c.hitCount), 0) DESC")
    List<Object[]> aggregateByTopic();

    @Query("SELECT c.createdAt FROM AiResponseCacheEntity c WHERE c.createdAt >= :from AND c.createdAt <= :to ORDER BY c.createdAt ASC")
    List<LocalDateTime> findCreatedTimestampsInRange(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
