package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserInterestRepository extends JpaRepository<UserInterestEntity, Long> {
    Optional<UserInterestEntity> findByUserIdAndTopicKey(Long userId, String topicKey);
    Optional<UserInterestEntity> findByIdAndUserId(Long id, Long userId);
    List<UserInterestEntity> findByUserIdOrderByConfidenceScoreDescLastSeenAtDesc(Long userId);
    void deleteByUserId(Long userId);
}
