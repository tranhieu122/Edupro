package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.LearningRecommendationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface LearningRecommendationRepository extends JpaRepository<LearningRecommendationEntity, Long> {
    Optional<LearningRecommendationEntity> findByIdAndUserId(Long id, Long userId);
    Optional<LearningRecommendationEntity> findTopByUserIdAndRecKeyOrderByShownAtDesc(Long userId, String recKey);
    List<LearningRecommendationEntity> findByUserIdAndShownAtAfterOrderByShownAtDesc(Long userId, LocalDateTime after);
    void deleteByUserId(Long userId);
}
