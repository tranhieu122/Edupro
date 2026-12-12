package com.hieu.edurepo.assistant.memory.agent;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AgentMemoryRepository extends JpaRepository<AgentMemoryEntity, String> {
    Optional<AgentMemoryEntity> findFirstByContentHashAndVisibilityScope(String contentHash, String visibilityScope);
    List<AgentMemoryEntity> findByOwnerId(Long ownerId);
    Page<AgentMemoryEntity> findByMemoryTypeOrderByUpdatedAtDesc(String memoryType, Pageable pageable);
    Page<AgentMemoryEntity> findAllByOrderByUpdatedAtDesc(Pageable pageable);
}
