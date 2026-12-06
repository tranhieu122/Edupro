package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface UserMemoryItemRepository extends JpaRepository<UserMemoryItemEntity, Long> {

    List<UserMemoryItemEntity> findByUserIdAndStatusOrderByUpdatedAtDesc(Long userId, String status);

    Optional<UserMemoryItemEntity> findByIdAndUserId(Long id, Long userId);

    Optional<UserMemoryItemEntity> findTopByUserIdAndMemoryKeyAndStatusOrderByVersionDesc(Long userId, String memoryKey, String status);

    @Modifying
    @Transactional
    void deleteByUserId(Long userId);

    @Modifying
    @Transactional
    void deleteByUserIdAndSourceSessionId(Long userId, String sourceSessionId);
}
