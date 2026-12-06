package com.hieu.edurepo.assistant.cache;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface AiResponseCacheSourceRepository extends JpaRepository<AiResponseCacheSourceEntity, Long> {

    List<AiResponseCacheSourceEntity> findByCacheId(Long cacheId);

    @Query("SELECT DISTINCT s.cacheId FROM AiResponseCacheSourceEntity s WHERE s.documentId = :documentId")
    List<Long> findCacheIdsByDocumentId(@Param("documentId") Long documentId);

    @Modifying
    @Transactional
    void deleteByCacheId(Long cacheId);
}
