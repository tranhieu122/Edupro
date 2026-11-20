package com.hieu.edurepo.repository;

import com.hieu.edurepo.dto.AdminRecentAuditRow;
import com.hieu.edurepo.entity.AuditLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.hieu.edurepo.enums.AuditAction;
import java.util.List;
import java.util.Optional;

/**
 * Kho lưu trữ dữ liệu nhật ký kiểm toán và giám sát hành vi người dùng trong hệ thống.
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, Long>, JpaSpecificationExecutor<AuditLog> {
    Optional<AuditLog> findTopByActionOrderByOccurredAtDescIdDesc(AuditAction action);

    @Query("select new com.hieu.edurepo.dto.AdminRecentAuditRow("
            + "a.id, a.occurredAt, a.actorName, a.actorIdentifier, a.actorRoles, "
            + "a.action, a.targetType, a.targetId, a.targetName, a.result) "
            + "from AuditLog a "
            + "order by a.occurredAt desc, a.id desc")
    List<AdminRecentAuditRow> findRecentDashboardLogs(Pageable pageable);
}
