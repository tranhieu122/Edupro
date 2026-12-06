package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class AssistantOperationService {
    private enum OperationType { REINDEX_DOCUMENTS }
    private enum Scope { ALL, STALE, DOCUMENT }
    private enum State { PREPARED, EXECUTING, SUCCEEDED, CANCELED, EXPIRED, FAILED }
    public enum Action { VIEW, CONFIRM, CANCEL }

    public record Preview(String operationId, String operationType, String scope, Long targetId,
                          long actorId, int expectedDocuments, String expiresAt, String status,
                          String errorCode, AssistantData.ReindexBatchResult result) {}

    private record Operation(String id, long actorId, OperationType type, Scope scope, Long targetId,
                             String fingerprint, int count, Instant expiresAt, State state,
                             String error, String result) {}
    private record Outcome(Preview preview, AssistantFailure error) {
        Preview value() {
            if (error != null) throw error;
            return preview;
        }
    }

    private final AssistantStore store;
    private final AssistantIndexService indexes;
    private final UserRepository users;
    private final AuditLogService audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public AssistantOperationService(AssistantStore store, AssistantIndexService indexes, UserRepository users,
                                     AuditLogService audit, ObjectMapper json, PlatformTransactionManager manager) {
        this.store = store;
        this.indexes = indexes;
        this.users = users;
        this.audit = audit;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setTimeout(30);
    }

    public Preview prepare(long actorId, String requestedScope, Long targetId) {
        Scope scope;
        try {
            scope = Scope.valueOf(requestedScope);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw invalid();
        }
        if ((scope == Scope.DOCUMENT) != (targetId != null) || (targetId != null && targetId <= 0))
            throw invalid();
        String id = UUID.randomUUID().toString();
        return Objects.requireNonNull(tx.execute(status -> {
            User actor = lockActor(actorId);
            if (!isAdmin(actor)) return forbidden(actor, id);
            var targets = indexes.reindexTargets(scope.name(), targetId, false);
            if (scope == Scope.DOCUMENT && targets.isEmpty())
                return new Outcome(null, conflict());
            Instant now = Instant.now();
            String fingerprint = fingerprint(targets);
            var pending = store.query("""
                    select * from assistant_operations where actor_id=? and operation_type='REINDEX_DOCUMENTS'
                    and scope_type=? and coalesce(target_id,0)=?
                    and fingerprint=? and status='PREPARED' and expires_at>?
                    order by created_at desc,id desc limit 1
                    """, this::map, actorId, scope.name(), targetId == null ? 0L : targetId,
                    fingerprint, java.sql.Timestamp.from(now));
            if (!pending.isEmpty()) return handleOwned(actor, pending.getFirst(), Action.VIEW);
            var operation = new Operation(id, actorId, OperationType.REINDEX_DOCUMENTS, scope, targetId,
                    fingerprint, targets.size(), now.plusSeconds(300), State.PREPARED, null, null);
            store.update("""
                    insert into assistant_operations(id,actor_id,operation_type,scope_type,target_id,fingerprint,
                    expected_documents,status,created_at,expires_at) values (?,?,?,?,?,?,?,?,?,?)
                    """, id, actorId, operation.type().name(), scope.name(), targetId, operation.fingerprint(),
                    targets.size(), State.PREPARED.name(), java.sql.Timestamp.from(now),
                    java.sql.Timestamp.from(operation.expiresAt()));
            event(actor, operation, "PREPARED", null);
            return new Outcome(preview(operation), null);
        })).value();
    }

    public List<Preview> latest(long actorId) {
        return Objects.requireNonNull(tx.execute(status -> {
            User actor = lockActor(actorId);
            if (!isAdmin(actor)) return List.<Preview>of();
            return store.query("""
                    select * from assistant_operations where actor_id=?
                    order by created_at desc,id desc limit 1 for update
                    """, this::map, actorId).stream().map(operation ->
                    handleOwned(actor, operation, Action.VIEW).value()).toList();
        }));
    }

    public Preview apply(long actorId, UUID id, Action action) {
        Outcome outcome;
        try {
            outcome = tx.execute(status -> {
                User actor = lockActor(actorId);
                if (!isAdmin(actor)) return forbidden(actor, id.toString());
                Operation operation = find(id.toString());
                if (operation == null || operation.actorId() != actorId) return forbidden(actor, id.toString());
                return handleOwned(actor, operation, action);
            });
        } catch (RuntimeException failure) {
            if (action != Action.CONFIRM) throw failure;
            AssistantFailure response = failure instanceof AssistantFailure known ? known
                    : new AssistantFailure(500, "INTERNAL_ERROR",
                            "Thao tác chưa hoàn tất. Vui lòng kiểm tra trạng thái trước khi tạo đề xuất mới.", failure);
            outcome = tx.execute(status -> {
                User actor = lockActor(actorId);
                if (!isAdmin(actor)) return forbidden(actor, id.toString());
                Operation operation = find(id.toString());
                if (operation == null || operation.actorId() != actorId) return forbidden(actor, id.toString());
                if (operation.state() == State.SUCCEEDED) return new Outcome(preview(operation), null);
                if (operation.state() == State.PREPARED) {
                    transition(operation, State.FAILED, response.code, null);
                    event(actor, operation, "FAILED", response.code);
                }
                return new Outcome(null, response);
            });
        }
        return Objects.requireNonNull(outcome).value();
    }

    private Outcome handleOwned(User actor, Operation operation, Action action) {
        if (operation.state() == State.PREPARED && !operation.expiresAt().isAfter(Instant.now())) {
            operation = transition(operation, State.EXPIRED, "EXPIRED_CONFIRMATION", null);
            event(actor, operation, "EXPIRED", operation.error());
        }
        if (action == Action.VIEW) {
            event(actor, operation, "VIEWED", null);
            return new Outcome(preview(operation), null);
        }
        if (action == Action.CANCEL && operation.state() == State.PREPARED) {
            operation = transition(operation, State.CANCELED, null, null);
            event(actor, operation, "CANCELED", null);
            return new Outcome(preview(operation), null);
        }
        if (action == Action.CANCEL && operation.state() == State.CANCELED
                || action == Action.CONFIRM && operation.state() == State.SUCCEEDED)
            return new Outcome(preview(operation), null);
        if (operation.state() != State.PREPARED) {
            boolean expired = operation.state() == State.EXPIRED;
            String code = expired ? "EXPIRED_CONFIRMATION" : "CONFLICT";
            event(actor, operation, "DENIED", code);
            return new Outcome(null, expired ? new AssistantFailure(409, code,
                    "Đề xuất đã hết hạn. Vui lòng tạo đề xuất mới.") : conflict());
        }

        event(actor, operation, "CONFIRMED", null);
        var targets = indexes.reindexTargets(operation.scope().name(), operation.targetId(), true);
        if (!operation.expiresAt().isAfter(Instant.now())) {
            operation = transition(operation, State.EXPIRED, "EXPIRED_CONFIRMATION", null);
            event(actor, operation, "EXPIRED", operation.error());
            return new Outcome(null, new AssistantFailure(409, operation.error(),
                    "Đề xuất đã hết hạn. Vui lòng tạo đề xuất mới."));
        }
        if (!fingerprint(targets).equals(operation.fingerprint())) {
            transition(operation, State.FAILED, "CONFLICT", null);
            event(actor, operation, "DENIED", "CONFLICT");
            return new Outcome(null, conflict());
        }
        // The database job inserts, success audit and receipt commit together.
        // A process crash before commit rolls the entire operation back to PREPARED.
        transition(operation, State.EXECUTING, null, null);
        event(actor, operation, "STARTED", null);
        var result = indexes.enqueueConfirmed(operation.scope().name(), targets);
        operation = transition(operation, State.SUCCEEDED, null, json.writeValueAsString(result));
        event(actor, operation, "SUCCEEDED", null);
        return new Outcome(preview(operation), null);
    }

    private User lockActor(long actorId) {
        var ids = store.query("select id from users where id=? for update", (r,n)->r.getLong(1), actorId);
        if (ids.isEmpty()) return null;
        store.query("select role_id from user_roles where user_id=? for update", (r,n)->r.getLong(1), actorId);
        return users.findById(actorId).orElse(null);
    }

    private boolean isAdmin(User actor) {
        return actor != null && store.count("""
                select count(*) from users u join user_roles ur on ur.user_id=u.id
                join roles r on r.id=ur.role_id where u.id=? and u.enabled=true
                and u.deleted_at is null and r.name='ADMIN'
                """, actor.getId()) == 1;
    }

    private String fingerprint(List<AssistantIndexService.ReindexTarget> targets) {
        return AssistantAccessPolicy.hash(indexes.reindexConfiguration() + ":" + json.writeValueAsString(targets));
    }

    private Operation find(String id) {
        return store.query("select * from assistant_operations where id=? for update", this::map, id)
                .stream().findFirst().orElse(null);
    }

    private Operation map(ResultSet rs, int row) throws SQLException {
        return new Operation(rs.getString("id"), rs.getLong("actor_id"),
                OperationType.valueOf(rs.getString("operation_type")), Scope.valueOf(rs.getString("scope_type")),
                rs.getObject("target_id", Long.class), rs.getString("fingerprint"), rs.getInt("expected_documents"),
                rs.getTimestamp("expires_at").toInstant(), State.valueOf(rs.getString("status")),
                rs.getString("error_code"), rs.getString("result_json"));
    }

    private Operation transition(Operation op, State state, String code, String result) {
        store.update("update assistant_operations set status=?,error_code=?,result_json=? where id=?",
                state.name(), code, result, op.id());
        return new Operation(op.id(), op.actorId(), op.type(), op.scope(), op.targetId(), op.fingerprint(),
                op.count(), op.expiresAt(), state, code, result);
    }

    private Preview preview(Operation op) {
        return new Preview(op.id(), op.type().name(), op.scope().name(), op.targetId(), op.actorId(), op.count(),
                op.expiresAt().toString(), op.state().name(), op.error(), op.result() == null ? null
                : json.readValue(op.result(), AssistantData.ReindexBatchResult.class));
    }

    private void event(User actor, Operation op, String event, String code) {
        audit(actor, op.id(), op.type().name(), op.targetId(), event, code);
    }

    private void audit(User actor, String id, String type, Long targetId, String event, String code) {
        String requestId = MDC.get("requestId");
        String description = "source=AGENT event=" + event + " operationId=" + id + " type=" + type
                + " requestId=" + (requestId == null ? "none" : requestId)
                + (code == null ? "" : " code=" + code);
        audit.recordTransactionalAsUser(actor, AuditAction.AGENT_OPERATION,
                targetId == null ? AuditTargetType.SYSTEM : AuditTargetType.DOCUMENT, targetId,
                null, description, code == null ? AuditResult.SUCCESS : AuditResult.FAILURE);
    }

    private Outcome forbidden(User actor, String id) {
        audit(actor, id, OperationType.REINDEX_DOCUMENTS.name(), null, "DENIED", "FORBIDDEN");
        return new Outcome(null, new AssistantFailure(403, "FORBIDDEN", "Bạn không có quyền thực hiện thao tác này."));
    }

    private static AssistantFailure conflict() {
        return new AssistantFailure(409, "CONFLICT", "Dữ liệu hoặc trạng thái thao tác đã thay đổi. Vui lòng tạo đề xuất mới.");
    }

    private static AssistantFailure invalid() {
        return new AssistantFailure(400, "VALIDATION_ERROR", "Phạm vi lập chỉ mục không hợp lệ.");
    }
}
