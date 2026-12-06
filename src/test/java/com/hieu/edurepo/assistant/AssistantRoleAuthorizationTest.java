package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AssistantRoleAuthorizationTest {
    private static User user(long id, RoleName... names) {
        User user = new User();
        user.setId(id);
        user.setEnabled(true);
        user.setRoles(Arrays.stream(names).map(name -> {
            Role role = new Role();
            role.setName(name);
            return role;
        }).collect(Collectors.toSet()));
        return user;
    }

    private static Document document(User owner, DocumentStatus status) {
        Document document = new Document();
        document.setId(42L);
        document.setTitle("Tài liệu riêng");
        document.setCreatedBy(owner);
        document.setStatus(status);
        return document;
    }

    @Test
    void recordPolicyFollowsUserLevelForSubmitterAndReviewerWhileAdminHasFullAccess() {
        User owner = user(1, RoleName.USER, RoleName.SUBMITTER);
        User reviewer = user(2, RoleName.USER, RoleName.REVIEWER);
        User admin = user(3, RoleName.ADMIN);
        User other = user(4, RoleName.USER);
        for (DocumentStatus status : Set.of(DocumentStatus.SUBMITTED, DocumentStatus.RESUBMITTED,
                DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED)) {
            Document doc = document(owner, status);
            assertFalse(AssistantDataAuthorization.canReadMetadata(owner, doc));
            assertFalse(AssistantDataAuthorization.canReview(reviewer, doc));
            assertTrue(AssistantDataAuthorization.canReview(admin, doc));
            assertTrue(AssistantDataAuthorization.canReadMetadata(admin, doc));
            assertFalse(AssistantDataAuthorization.canReadMetadata(other, doc));
        }
        for (DocumentStatus status : Set.of(DocumentStatus.DRAFT, DocumentStatus.REVISION_REQUIRED,
                DocumentStatus.REJECTED, DocumentStatus.ARCHIVED)) {
            Document doc = document(owner, status);
            assertFalse(AssistantDataAuthorization.canReadMetadata(owner, doc));
            assertFalse(AssistantDataAuthorization.canReadMetadata(reviewer, doc));
            assertFalse(AssistantDataAuthorization.canReadMetadata(admin, doc));
            assertTrue(AssistantDataAuthorization.canReadMetadata(admin, document(admin, status)));
        }
        assertTrue(AssistantDataAuthorization.canReadMetadata(owner, document(owner, DocumentStatus.PUBLISHED)));
        assertTrue(AssistantDataAuthorization.canReadMetadata(reviewer, document(owner, DocumentStatus.PUBLISHED)));
        assertTrue(AssistantDataAuthorization.canReadMetadata(other, document(owner, DocumentStatus.PUBLISHED)));
        assertFalse(AssistantDataAuthorization.canReadMetadata(other,
                document(other, DocumentStatus.DRAFT)));
    }

    @Test
    void definitionsAndExecutionUseCurrentDatabaseRoles() {
        UserRepository users = mock(UserRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);
        User member = user(5, RoleName.USER);
        when(users.findById(5L)).thenReturn(Optional.of(member));
        AssistantToolRegistry registry = new AssistantToolRegistry(documents,
                mock(DocumentReviewRepository.class), mock(DocumentVersionRepository.class),
                mock(ApprovalHistoryRepository.class), mock(SubmitterRequestRepository.class), users,
                mock(CatalogSearchService.class), mock(AssistantStore.class), new AssistantProperties(),
                JsonMapper.builder().build());
        String definitions = registry.openAiToolDefinitions(5).toString();
        assertFalse(definitions.contains(AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT));
        assertFalse(definitions.contains(AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY));
        assertFalse(registry.executeTool(5, AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT,
                "{\"documentId\":42}").success());
        assertFalse(registry.executeTool(5, AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY, "{}").success());
        assertFalse(registry.executeTool(5, AssistantToolRegistry.TOOL_GET_DOCUMENT_METADATA,
                "{\"documentId\":42,\"role\":\"ADMIN\"}").success());

        User submitter = user(5, RoleName.USER, RoleName.SUBMITTER);
        when(users.findById(5L)).thenReturn(Optional.of(submitter));
        assertFalse(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_LIST_MY_DOCUMENTS));
        assertFalse(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS));

        User reviewer = user(5, RoleName.USER, RoleName.REVIEWER);
        when(users.findById(5L)).thenReturn(Optional.of(reviewer));
        assertFalse(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT));
        assertFalse(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY));
        assertFalse(registry.executeTool(5, AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT,
                "{\"documentId\":42}").success());

        User admin = user(5, RoleName.USER, RoleName.ADMIN);
        when(users.findById(5L)).thenReturn(Optional.of(admin));
        assertTrue(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT));
        assertTrue(registry.openAiToolDefinitions(5).toString().contains(
                AssistantToolRegistry.TOOL_GET_ADMIN_INDEX_SUMMARY));
        when(documents.findById(42L)).thenReturn(Optional.of(document(user(7, RoleName.SUBMITTER), DocumentStatus.DRAFT)));
        var denied = registry.executeTool(5, AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT,
                "{\"documentId\":42}");
        assertFalse(denied.jsonOutput().contains("Tài liệu riêng"));

        Document queued = document(user(7, RoleName.SUBMITTER), DocumentStatus.SUBMITTED);
        Document removedFromQueue = document(user(7, RoleName.SUBMITTER), DocumentStatus.REVISION_REQUIRED);
        when(documents.findById(42L)).thenReturn(Optional.of(queued)).thenReturn(Optional.of(removedFromQueue));
        var changed = registry.executeTool(5, AssistantToolRegistry.TOOL_GET_REVIEW_DOCUMENT,
                "{\"documentId\":42}");
        assertTrue(changed.jsonOutput().contains("\"found\":false"));
        assertFalse(changed.jsonOutput().contains("Tài liệu riêng"));
    }
}
