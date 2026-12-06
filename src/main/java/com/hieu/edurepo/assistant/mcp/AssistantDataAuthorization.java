package com.hieu.edurepo.assistant.mcp;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;

import java.util.EnumSet;
import java.util.Objects;

/** Record-level access for assistant tools and MCP handlers. The review queue follows ReviewController. */
public final class AssistantDataAuthorization {
    private static final EnumSet<DocumentStatus> REVIEW_QUEUE = EnumSet.of(
            DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED);

    private AssistantDataAuthorization() {}

    public static boolean hasRole(User user, RoleName role) {
        return user != null && user.getRoles() != null && user.getRoles().stream()
                .anyMatch(granted -> granted.getName() == role);
    }

    public static boolean owns(User user, Document document) {
        return user != null && document != null && document.getCreatedBy() != null
                && Objects.equals(user.getId(), document.getCreatedBy().getId());
    }

    public static boolean canReview(User user, Document document) {
        return document != null && REVIEW_QUEUE.contains(document.getStatus())
                && hasRole(user, RoleName.ADMIN);
    }

    public static boolean canReadOwnSubmission(User user, Document document) {
        return owns(user, document) && hasRole(user, RoleName.ADMIN);
    }

    public static boolean canReadMetadata(User user, Document document) {
        return document != null && (document.getStatus() == DocumentStatus.PUBLISHED
                || canReadOwnSubmission(user, document) || canReview(user, document));
    }

    public static boolean canUseTool(User user, String tool) {
        if (tool == null || tool.isBlank() || user == null || !user.isEnabled() || user.getDeletedAt() != null
                || !(hasRole(user, RoleName.USER) || hasRole(user, RoleName.SUBMITTER)
                    || hasRole(user, RoleName.REVIEWER) || hasRole(user, RoleName.ADMIN))) return false;
        if (com.hieu.edurepo.assistant.service.AdminUserQueryService.TOOLS.contains(tool)) {
            return hasRole(user, RoleName.ADMIN);
        }
        return switch (tool) {
            case AssistantToolRegistry.TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                 AssistantToolRegistry.TOOL_GET_DOCUMENT_METADATA,
                 AssistantToolRegistry.TOOL_GET_MY_SUBMITTER_REQUEST_STATUS -> true;
            case AssistantToolRegistry.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                 AssistantToolRegistry.TOOL_LIST_MY_DOCUMENTS,
                 AssistantToolRegistry.TOOL_LIST_REVIEW_DOCUMENTS,
                 AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT,
                 AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY,
                 AssistantToolRegistry.TOOL_LIST_PENDING_SUBMITTER_REQUESTS -> hasRole(user, RoleName.ADMIN);
            default -> false;
        };
    }
}
