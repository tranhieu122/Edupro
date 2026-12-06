package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface AiMemoryInvalidationRepository extends JpaRepository<AiMemoryInvalidationEntity, Long> {

    @Query("SELECT COUNT(i) FROM AiMemoryInvalidationEntity i WHERE i.createdAt >= :from AND i.createdAt <= :to")
    long countInPeriod(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<AiMemoryInvalidationEntity> findByDocumentIdOrderByCreatedAtDesc(Long documentId);

    List<AiMemoryInvalidationEntity> findTop50ByOrderByCreatedAtDesc();
}
