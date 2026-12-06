package com.hieu.edurepo.assistant.memory;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface SemanticKnowledgeRepository extends JpaRepository<SemanticKnowledgeEntity, Long> {

    @Query("""
            SELECT k FROM SemanticKnowledgeEntity k
            WHERE k.verificationStatus = 'VERIFIED'
              AND k.accessScope = 'PUBLIC_SHARED'
              AND (k.expiresAt IS NULL OR k.expiresAt > :now)
            ORDER BY k.qualityScore DESC, k.updatedAt DESC
            """)
    List<SemanticKnowledgeEntity> findActiveVerifiedShared(@Param("now") LocalDateTime now);

    @Query("""
            SELECT k FROM SemanticKnowledgeEntity k
            WHERE k.ownerUserId = :userId
              AND k.accessScope = 'PERSONAL'
              AND k.verificationStatus <> 'INVALIDATED'
              AND (k.expiresAt IS NULL OR k.expiresAt > :now)
            ORDER BY k.updatedAt DESC
            """)
    List<SemanticKnowledgeEntity> findActivePersonalByOwner(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Query("""
            SELECT k FROM SemanticKnowledgeEntity k
            WHERE (k.accessScope = 'PUBLIC_SHARED' OR k.ownerUserId IS NULL)
              AND (:status IS NULL OR :status = '' OR k.verificationStatus = :status)
              AND (:keyword IS NULL OR :keyword = ''
                   OR LOWER(k.title) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(k.topic) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(COALESCE(k.keywords, '')) LIKE LOWER(CONCAT('%', :keyword, '%')))
            ORDER BY k.updatedAt DESC
            """)
    Page<SemanticKnowledgeEntity> searchAdminSharedKnowledge(
            @Param("keyword") String keyword,
            @Param("status") String status,
            Pageable pageable);

    long countByVerificationStatus(String verificationStatus);

    @Transactional
    @Modifying
    @Query("UPDATE SemanticKnowledgeEntity k SET k.accessCount = k.accessCount + 1, k.lastAccessedAt = :now WHERE k.id = :id")
    int incrementAccessCount(@Param("id") Long id, @Param("now") LocalDateTime now);

    List<SemanticKnowledgeEntity> findByOwnerUserIdOrderByUpdatedAtDesc(Long ownerUserId);

    @Transactional
    void deleteByOwnerUserId(Long ownerUserId);
}
