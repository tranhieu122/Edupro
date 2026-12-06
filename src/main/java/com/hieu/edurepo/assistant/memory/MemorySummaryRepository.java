package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface MemorySummaryRepository extends JpaRepository<MemorySummaryEntity, Long> {

    List<MemorySummaryEntity> findByUserIdOrderByUpdatedAtDesc(Long userId);

    Optional<MemorySummaryEntity> findByUserIdAndTopicAndMemoryKind(Long userId, String topic, String memoryKind);

    @Modifying
    @Transactional
    void deleteByUserId(Long userId);
}
