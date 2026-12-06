package com.hieu.edurepo.assistant.cache;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface AiResponseCacheEventRepository extends JpaRepository<AiResponseCacheEventEntity, Long> {

    @Query("""
            SELECT e FROM AiResponseCacheEventEntity e
            WHERE e.createdAt >= :from AND e.createdAt <= :to
            ORDER BY e.createdAt ASC
            """)
    List<AiResponseCacheEventEntity> findByPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT AVG(e.similarityScore) FROM AiResponseCacheEventEntity e WHERE e.cacheId = :cacheId AND e.similarityScore IS NOT NULL")
    Double findAvgSimilarityByCacheId(@Param("cacheId") Long cacheId);
}
