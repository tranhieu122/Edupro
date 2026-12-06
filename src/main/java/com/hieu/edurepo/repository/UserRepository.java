package com.hieu.edurepo.repository;

import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RoleName;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Kho lưu trữ và quản lý dữ liệu tài khoản người dùng trong hệ thống EduRepo.
 */
public interface UserRepository extends JpaRepository<User, Long> {
    List<User> findByDeletedAtIsNull();
    List<User> findByEnabledTrueAndDeletedAtIsNullOrderByFullNameAscEmailAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(@Param("id") Long id);

    @Query("select count(u) from User u join u.roles r where r.name = :role and u.enabled = true and u.deletedAt is null")
    long countActiveRole(@Param("role") RoleName role);

    @Query("select distinct u from User u join u.roles r "
            + "where r.name in :roles and u.enabled = true and u.deletedAt is null")
    List<User> findActiveByRoles(@Param("roles") Set<RoleName> roles);

    @Query("select u from User u where lower(trim(u.email)) = :email or lower(trim(u.username)) = :email or u.bootstrapKey = :bootstrapKey")
    List<User> findBootstrapCandidates(@Param("email") String normalizedEmail, @Param("bootstrapKey") String bootstrapKey);

    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> lockByEmailIgnoreCase(@Param("email") String email);

    @Modifying
    @Query("update User u set u.passwordResetRequestedAt = :requestedAt "
            + "where lower(u.email) = :email and u.enabled = true and u.passwordResetRequestedAt is null")
    int requestPasswordReset(@Param("email") String email,
            @Param("requestedAt") LocalDateTime requestedAt);

    /** Đếm số tài khoản mới tạo hoặc có hoạt động thực tế trong khoảng [start, end). */
    @Query(value = "select count(*) from ("
            + "select id as uid from users where deleted_at is null and created_at >= :start and created_at < :end "
            + "union "
            + "select distinct actor_id as uid from audit_logs where occurred_at >= :start and occurred_at < :end and actor_id is not null "
            + "union "
            + "select distinct user_id as uid from document_view_events where occurred_at >= :start and occurred_at < :end and user_id is not null "
            + "union "
            + "select distinct user_id as uid from document_download_events where occurred_at >= :start and occurred_at < :end and user_id is not null"
            + ") period_users", nativeQuery = true)
    long countPeriodUsers(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
