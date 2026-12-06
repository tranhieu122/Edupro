package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface AiMemoryRetrievalMetricRepository extends JpaRepository<AiMemoryRetrievalMetricEntity, Long> {

    long countByHitTrue();

    long countByHitTrueAndCrossSessionTrue();

    @Query("SELECT COALESCE(AVG(m.latencyMs), 0.0) FROM AiMemoryRetrievalMetricEntity m")
    double averageLatencyMs();

    @Query("SELECT COUNT(m) FROM AiMemoryRetrievalMetricEntity m WHERE m.retrievalType = :type AND m.createdAt >= :from AND m.createdAt <= :to")
    long countByRetrievalTypeInPeriod(@Param("type") String type, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT COALESCE(SUM(m.tokensUsed), 0) FROM AiMemoryRetrievalMetricEntity m WHERE m.createdAt >= :from AND m.createdAt <= :to")
    long sumTokensUsedInPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT COALESCE(SUM(m.tokensSaved), 0) FROM AiMemoryRetrievalMetricEntity m WHERE m.createdAt >= :from AND m.createdAt <= :to")
    long sumTokensSavedInPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
