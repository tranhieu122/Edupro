package com.hieu.edurepo.assistant;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;

import java.util.EnumSet;
import java.util.Objects;

/** Record-level access for assistant tools. The review queue follows ReviewController. */
final class AssistantDataAuthorization {
    private static final EnumSet<DocumentStatus> REVIEW_QUEUE = EnumSet.of(
            DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED);

    private AssistantDataAuthorization() {}

    static boolean hasRole(User user, RoleName role) {
        return user != null && user.getRoles() != null && user.getRoles().stream()
                .anyMatch(granted -> granted.getName() == role);
    }

    static boolean owns(User user, Document document) {
        return user != null && document != null && document.getCreatedBy() != null
                && Objects.equals(user.getId(), document.getCreatedBy().getId());
    }

    static boolean canReview(User user, Document document) {
        return document != null && REVIEW_QUEUE.contains(document.getStatus())
                && (hasRole(user, RoleName.REVIEWER) || hasRole(user, RoleName.ADMIN));
    }

    static boolean canReadOwnSubmission(User user, Document document) {
        return owns(user, document) && (hasRole(user, RoleName.SUBMITTER)
                || hasRole(user, RoleName.ADMIN));
    }

    static boolean canReadMetadata(User user, Document document) {
        return document != null && (document.getStatus() == DocumentStatus.PUBLISHED
                || canReadOwnSubmission(user, document) || canReview(user, document));
    }

    static boolean canUseTool(User user, String tool) {
        if (user == null || !user.isEnabled() || user.getDeletedAt() != null
                || !(hasRole(user, RoleName.USER) || hasRole(user, RoleName.SUBMITTER)
                    || hasRole(user, RoleName.REVIEWER) || hasRole(user, RoleName.ADMIN))) return false;
        return switch (tool) {
            case AssistantToolRegistry.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                 AssistantToolRegistry.TOOL_LIST_MY_DOCUMENTS -> hasRole(user, RoleName.SUBMITTER)
                    || hasRole(user, RoleName.ADMIN);
            case AssistantToolRegistry.TOOL_LIST_REVIEW_DOCUMENTS,
                 AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT -> hasRole(user, RoleName.REVIEWER)
                    || hasRole(user, RoleName.ADMIN);
            case AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY,
                 AssistantToolRegistry.TOOL_LIST_PENDING_SUBMITTER_REQUESTS -> hasRole(user, RoleName.ADMIN);
            default -> true;
        };
    }
}
