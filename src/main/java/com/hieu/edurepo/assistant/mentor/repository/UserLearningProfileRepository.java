package com.hieu.edurepo.assistant.mentor.repository;

import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserLearningProfileRepository extends JpaRepository<UserLearningProfileEntity, Long> {
}
