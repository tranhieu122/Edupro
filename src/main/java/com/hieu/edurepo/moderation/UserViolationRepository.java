package com.hieu.edurepo.moderation;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface UserViolationRepository extends JpaRepository<UserViolationEntity, Long> {
    List<UserViolationEntity> findTop50ByOrderByViolationCountDescUpdatedAtDesc();
}
