package com.hieu.edurepo.assistant.metadata;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

public interface AiMetadataCacheRepository extends JpaRepository<AiMetadataCacheEntity, String> {

    Optional<AiMetadataCacheEntity> findByCacheKeyAndOwnerIdAndExpiresAtAfter(
            String cacheKey, Long ownerId, LocalDateTime now);

    @Modifying
    @Transactional
    @Query("delete from AiMetadataCacheEntity e where e.expiresAt <= :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
