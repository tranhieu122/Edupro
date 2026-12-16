package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SessionTaskStateRepository extends JpaRepository<SessionTaskStateEntity, Long> {

    Optional<SessionTaskStateEntity> findByOwnerIdAndSessionId(Long ownerId, String sessionId);

    void deleteByOwnerIdAndSessionId(Long ownerId, String sessionId);
}
