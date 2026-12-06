package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface AiMemoryFeedbackRepository extends JpaRepository<AiMemoryFeedbackEntity, Long> {

    long countByTargetTypeAndTargetIdAndSignalType(String targetType, Long targetId, String signalType);

    @Query("SELECT COUNT(f) FROM AiMemoryFeedbackEntity f WHERE f.signalType = :signal AND f.createdAt >= :from AND f.createdAt <= :to")
    long countBySignalInPeriod(@Param("signal") String signal, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT COUNT(f) FROM AiMemoryFeedbackEntity f WHERE f.createdAt >= :from AND f.createdAt <= :to")
    long countInPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<AiMemoryFeedbackEntity> findByTargetTypeAndTargetIdOrderByCreatedAtDesc(String targetType, Long targetId);
}
