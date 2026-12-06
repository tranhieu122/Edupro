package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface AiMemoryIndexRepository extends JpaRepository<AiMemoryIndexEntity, Long> {

    boolean existsByUserIdAndUserMessageId(Long userId, String userMessageId);

    List<AiMemoryIndexEntity> findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(Long userId, String indexingStatus);

    @Query("""
            SELECT m FROM AiMemoryIndexEntity m
            WHERE m.userId = :userId
              AND m.indexingStatus = 'INDEXED'
              AND m.sourceCreatedAt >= :from
              AND m.sourceCreatedAt <= :to
            ORDER BY m.sourceCreatedAt DESC
            """)
    List<AiMemoryIndexEntity> findByUserIdInRange(
            @Param("userId") Long userId,
            @Param("from") LocalDateTime from,
            @Param("to") LocalDateTime to);

    @Modifying
    @Transactional
    @Query("UPDATE AiMemoryIndexEntity m SET m.retrievalCount = m.retrievalCount + 1, m.lastRetrievedAt = :now WHERE m.id = :id")
    int incrementRetrievalCount(@Param("id") Long id, @Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    void deleteByUserIdAndConversationId(Long userId, String conversationId);

    @Modifying
    @Transactional
    void deleteByConversationId(String conversationId);

    @Modifying
    @Transactional
    void deleteByUserId(Long userId);

    long countByUserIdAndIndexingStatus(Long userId, String indexingStatus);

    long countByIndexingStatus(String indexingStatus);

    @Query("SELECT COUNT(DISTINCT m.conversationId) FROM AiMemoryIndexEntity m WHERE m.indexingStatus = 'INDEXED'")
    long countDistinctIndexedConversations();

    List<AiMemoryIndexEntity> findByIndexingStatus(String indexingStatus);
}
