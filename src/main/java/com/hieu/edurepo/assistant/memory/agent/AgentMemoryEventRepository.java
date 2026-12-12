package com.hieu.edurepo.assistant.memory.agent;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AgentMemoryEventRepository extends JpaRepository<AgentMemoryEventEntity, String> {
    List<AgentMemoryEventEntity> findTop50ByOrderByOccurredAtDesc();
}
