package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.LearningTaskEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LearningTaskRepository extends JpaRepository<LearningTaskEntity, Long> {
    List<LearningTaskEntity> findByRoadmapIdOrderByTaskOrderAsc(Long roadmapId);
    List<LearningTaskEntity> findByPhaseIdOrderByTaskOrderAsc(Long phaseId);
    void deleteByRoadmapId(Long roadmapId);
}
