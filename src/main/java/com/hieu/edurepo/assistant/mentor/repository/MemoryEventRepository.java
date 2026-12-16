package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MemoryEventRepository extends JpaRepository<MemoryEventEntity, Long> {
    List<MemoryEventEntity> findTop20ByUserIdOrderByOccurredAtDesc(Long userId);
    java.util.Optional<MemoryEventEntity> findFirstByUserIdAndSessionIdAndEventTypeAndStatusOrderByOccurredAtDesc(
            Long userId, String sessionId, String eventType, String status);
    void deleteByUserId(Long userId);
}
