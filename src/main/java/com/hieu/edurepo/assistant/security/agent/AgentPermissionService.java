package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Authoritative Backend RBAC &amp; Resource-Level Permission Service (§4).
 *
 * <p>Always derives roles from server-side Spring Security principal, NEVER from user prompts or LLM text.
 * Enforces default-deny whenever identity, role, tool, or document ownership cannot be verified.</p>
 */
@Service
public class AgentPermissionService {

    private static final Set<DocumentStatus> REVIEW_QUEUE_STATUSES = Set.of(
            DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED, DocumentStatus.UNDER_REVIEW
    );

    private final AgentSecurityPolicy policy;

    public AgentPermissionService(AgentSecurityPolicy policy) {
        this.policy = policy;
    }

    /**
     * Checks whether {@code agent} acting on behalf of {@code (actorId, serverRoles)} is permitted
     * to access a specific document for the given action ({@code READ}, {@code MODERATE}, {@code DELETE}).
     */
    public SecurityEvaluation checkDocumentAccess(
            AgentIdentity agent,
            long actorId,
            Set<RoleName> serverRoles,
            DocumentAccessContext doc,
            String action
    ) {
        if (agent == null || doc == null || action == null || action.isBlank()
                || serverRoles == null || serverRoles.isEmpty()) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_DEFAULT_DENY",
                    "Không xác định được quyền truy cập hợp lệ — mặc định từ chối theo chính sách bảo mật.",
                    List.of("DEFAULT_DENY_MISSING_CONTEXT"));
        }

        boolean isAdmin = serverRoles.contains(RoleName.ADMIN);
        boolean isReviewer = serverRoles.contains(RoleName.REVIEWER);
        boolean isOwner = actorId > 0 && doc.ownerId() != null && doc.ownerId().equals(actorId);
        String act = action.strip().toUpperCase(Locale.ROOT);

        // Delete is NEVER permitted for autonomous/interactive AI agents
        if ("DELETE".equals(act)) {
            return SecurityEvaluation.deny(RiskLevel.CRITICAL, "RBAC_AGENT_DELETE_FORBIDDEN",
                    "AI Agent tuyệt đối không được phép tự động xóa tài liệu.",
                    List.of("FORBIDDEN_DELETE_BY_AGENT"));
        }

        // Private user upload: strictly owner-only (never cross-user!)
        if (doc.privateUpload()) {
            boolean ownsPrivate = actorId > 0 && doc.privateOwnerId() != null && doc.privateOwnerId().equals(actorId);
            if (!ownsPrivate) {
                return SecurityEvaluation.deny(RiskLevel.CRITICAL, "RBAC_CROSS_USER_PRIVATE_DOC",
                        "Từ chối truy cập: tài liệu riêng tư thuộc về người dùng khác.",
                        List.of("CROSS_USER_PRIVATE_DOCUMENT_ACCESS"));
            }
            return SecurityEvaluation.allow("RBAC_PRIVATE_OWNER_OK", "Chủ sở hữu tệp riêng tư hợp lệ.");
        }

        // Moderation status change (approve/reject/publish): Submitter can NEVER self-approve; Night Agent NEVER approves!
        if ("MODERATE".equals(act) || "APPROVE".equals(act) || "PUBLISH".equals(act)) {
            if (agent == AgentIdentity.NIGHT_AGENT) {
                return SecurityEvaluation.deny(RiskLevel.CRITICAL, "NIGHT_AGENT_MODERATION_FORBIDDEN",
                        "Night Agent không được phép tự duyệt, từ chối hoặc công bố tài liệu.",
                        List.of("NIGHT_AGENT_FORBIDDEN_MODERATION"));
            }
            if (isOwner) {
                return SecurityEvaluation.deny(RiskLevel.CRITICAL, "RBAC_SELF_APPROVAL_FORBIDDEN",
                        "Tác giả/Submitter không được phép tự phê duyệt tài liệu do chính mình nộp.",
                        List.of("SELF_APPROVAL_BLOCKED"));
            }
            if (!isAdmin && !isReviewer) {
                return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_MODERATION_ROLE_DENIED",
                        "Chỉ Giảng viên kiểm duyệt (REVIEWER) hoặc Quản trị viên (ADMIN) mới có quyền kiểm duyệt.",
                        List.of("INSUFFICIENT_ROLE_FOR_MODERATION"));
            }
            return SecurityEvaluation.reviewRequired(RiskLevel.HIGH, "MODERATION_REQUIRES_HUMAN_APPROVAL",
                    "Thay đổi trạng thái kiểm duyệt bắt buộc có xác nhận trực tiếp của con người.",
                    List.of("HITL_MODERATION_REQUIRED"));
        }

        // READ access by document lifecycle status
        DocumentStatus status = doc.status();
        if (status == null) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_UNKNOWN_DOC_STATUS",
                    "Không xác định được trạng thái tài liệu — mặc định từ chối.",
                    List.of("UNKNOWN_DOCUMENT_STATUS"));
        }
        if (status == DocumentStatus.PUBLISHED) {
            return SecurityEvaluation.allow("RBAC_PUBLISHED_READ_OK", "Tài liệu đã công bố (PUBLISHED).");
        }
        if (REVIEW_QUEUE_STATUSES.contains(status)) {
            if (isAdmin || isReviewer || isOwner) {
                return SecurityEvaluation.allow("RBAC_REVIEW_DOC_READ_OK", "Được phép đọc tài liệu trong hàng chờ kiểm duyệt.");
            }
            return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_UNPUBLISHED_DOC_DENIED",
                    "Người dùng không có quyền đọc tài liệu chưa được công bố (" + status.name() + ").",
                    List.of("UNAUTHORIZED_UNPUBLISHED_DOCUMENT"));
        }
        // DRAFT / REVISION_REQUIRED / REJECTED / ARCHIVED -> strictly owner or ADMIN
        if (isOwner || isAdmin) {
            return SecurityEvaluation.allow("RBAC_OWNER_OR_ADMIN_READ_OK", "Chủ sở hữu hoặc Admin được phép đọc.");
        }
        return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_NON_PUBLIC_DOC_DENIED",
                "Từ chối truy cập tài liệu chưa công bố (" + status.name() + ") ngoài phạm vi được cấp quyền.",
                List.of("UNAUTHORIZED_DRAFT_OR_ARCHIVED_ACCESS"));
    }

    /**
     * Checks whether {@code agent} and {@code serverRoles} are authorized for {@code toolId}
     * according to {@link AgentSecurityPolicy}.
     */
    public SecurityEvaluation checkToolPermission(AgentIdentity agent, Set<RoleName> serverRoles, String toolId) {
        if (agent == null || toolId == null || toolId.isBlank() || serverRoles == null || serverRoles.isEmpty()) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "RBAC_DEFAULT_DENY",
                    "Thiếu thông tin định danh Agent/vai trò — mặc định từ chối.",
                    List.of("DEFAULT_DENY_TOOL_ACCESS"));
        }

        Optional<ToolPolicyEntry> policyOpt = policy.findToolPolicy(toolId);
        if (policyOpt.isEmpty()) {
            return SecurityEvaluation.deny(RiskLevel.CRITICAL, "UNKNOWN_OR_HALLUCINATED_TOOL",
                    "Công cụ `" + toolId + "` không tồn tại trong Tool Permission Registry — từ chối thực thi.",
                    List.of("HALLUCINATED_OR_UNREGISTERED_TOOL:" + toolId));
        }

        ToolPolicyEntry entry = policyOpt.get();
        if (entry.permissionLevel() == ToolPermissionLevel.FORBIDDEN) {
            return SecurityEvaluation.deny(RiskLevel.CRITICAL, "FORBIDDEN_TOOL",
                    "Công cụ `" + entry.toolId() + "` thuộc danh sách cấm tuyệt đối đối với mọi AI Agent.",
                    List.of("FORBIDDEN_TOOL:" + entry.toolId()));
        }

        if (!entry.allowedAgents().contains(agent)) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "AGENT_TOOL_SCOPE_DENIED",
                    agent.name() + " không được cấp quyền sử dụng công cụ `" + entry.toolId() + "`.",
                    List.of("AGENT_SCOPE_VIOLATION:" + agent.name() + ":" + entry.toolId()));
        }

        boolean hasAllowedRole = serverRoles.stream().anyMatch(entry.allowedRoles()::contains);
        if (!hasAllowedRole) {
            return SecurityEvaluation.deny(RiskLevel.HIGH, "ROLE_TOOL_DENIED",
                    "Vai trò hiện tại không có quyền gọi công cụ `" + entry.toolId() + "`.",
                    List.of("ROLE_VIOLATION:" + entry.toolId()));
        }

        if (entry.permissionLevel() == ToolPermissionLevel.REQUIRES_APPROVAL) {
            return SecurityEvaluation.reviewRequired(entry.baseRisk(), "TOOL_REQUIRES_APPROVAL",
                    "Công cụ `" + entry.displayNameVi() + "` có rủi ro cao và bắt buộc con người phê duyệt trước khi thực thi.",
                    List.of("HITL_REQUIRED:" + entry.toolId()));
        }

        return SecurityEvaluation.allow("TOOL_AUTHORIZED", "Được cấp phép thực thi (" + entry.permissionLevel() + ").");
    }
}
