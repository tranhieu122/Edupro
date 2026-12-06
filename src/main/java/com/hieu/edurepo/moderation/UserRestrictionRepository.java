package com.hieu.edurepo.moderation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface UserRestrictionRepository extends JpaRepository<UserRestrictionEntity, Long> {

    @Query("""
            SELECT r FROM UserRestrictionEntity r
            WHERE r.userId = :userId
              AND r.active = true
              AND r.restrictedUntil > :now
              AND (r.featureScope = :scope OR r.featureScope = 'ALL')
            ORDER BY r.restrictedUntil DESC
            """)
    List<UserRestrictionEntity> findActiveForUser(
            @Param("userId") Long userId,
            @Param("scope") String scope,
            @Param("now") LocalDateTime now);

    @Query("SELECT COUNT(DISTINCT r.userId) FROM UserRestrictionEntity r WHERE r.active = true AND r.restrictedUntil > :now")
    long countActiveRestrictedUsers(@Param("now") LocalDateTime now);

    List<UserRestrictionEntity> findByActiveTrueAndRestrictedUntilAfterOrderByRestrictedUntilDesc(LocalDateTime now);
}
