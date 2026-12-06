package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.LearningRoadmapEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearningRoadmapRepository extends JpaRepository<LearningRoadmapEntity, Long> {
    List<LearningRoadmapEntity> findByUserIdOrderByUpdatedAtDesc(Long userId);
    Optional<LearningRoadmapEntity> findByIdAndUserId(Long id, Long userId);
    Optional<LearningRoadmapEntity> findFirstByUserIdAndStatusOrderByUpdatedAtDesc(Long userId, String status);
}
