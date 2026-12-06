package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface AiMemoryIndexingJobRepository extends JpaRepository<AiMemoryIndexingJobEntity, Long> {
    Optional<AiMemoryIndexingJobEntity> findTopByOrderByIdDesc();
}
