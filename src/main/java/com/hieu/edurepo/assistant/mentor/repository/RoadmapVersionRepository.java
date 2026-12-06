package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.RoadmapVersionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoadmapVersionRepository extends JpaRepository<RoadmapVersionEntity, Long> {
    List<RoadmapVersionEntity> findByRoadmapIdOrderByVersionNumberDesc(Long roadmapId);
    void deleteByRoadmapId(Long roadmapId);
}
