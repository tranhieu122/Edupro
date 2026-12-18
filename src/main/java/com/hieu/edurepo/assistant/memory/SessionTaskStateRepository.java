package com.hieu.edurepo.assistant.memory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface SessionTaskStateRepository extends JpaRepository<SessionTaskStateEntity, Long> {

    interface TurnRevision {
        Long getId();
        Integer getTurnCount();
        String getLearningGoal();
        String getSelectedResourcesJson();
    }

    // Scalar projection reads the database even if the request still has an older managed entity.
    @org.springframework.data.jpa.repository.Query("""
            select s.id as id, s.turnCount as turnCount, s.learningGoal as learningGoal,
                   s.selectedResourcesJson as selectedResourcesJson
            from SessionTaskStateEntity s where s.ownerId=:owner and s.sessionId=:session
            """)
    Optional<TurnRevision> findTurnRevision(@org.springframework.data.repository.query.Param("owner") long owner,
                                          @org.springframework.data.repository.query.Param("session") String session);

    @org.springframework.data.jpa.repository.Query(value = "select id from users where id=:owner for update", nativeQuery = true)
    Long lockOwner(@org.springframework.data.repository.query.Param("owner") long owner);

    Optional<SessionTaskStateEntity> findByOwnerIdAndSessionId(Long ownerId, String sessionId);

    void deleteByOwnerIdAndSessionId(Long ownerId, String sessionId);
}
