package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.RoadmapPhaseEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoadmapPhaseRepository extends JpaRepository<RoadmapPhaseEntity, Long> {
    List<RoadmapPhaseEntity> findByRoadmapIdOrderByPhaseOrderAsc(Long roadmapId);
    void deleteByRoadmapId(Long roadmapId);
}
