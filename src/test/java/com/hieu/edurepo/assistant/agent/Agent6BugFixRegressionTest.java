package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.enums.RoleName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class Agent6BugFixRegressionTest {

    @Test
    void confirmationGateHandlesNullKeyInDigestAndEvictsOnlyOldestWhenFull() {
        AgentConfirmationGate gate = new AgentConfirmationGate();

        Map<String, Object> mapWithNullKey = new HashMap<>();
        mapWithNullKey.put(null, "ignored");
        mapWithNullKey.put("title", "Test Doc");
        String d1 = AgentConfirmationGate.canonicalDigest("submit_document_preview", mapWithNullKey);
        String d2 = AgentConfirmationGate.canonicalDigest("submit_document_preview", Map.of("title", "Test Doc"));
        assertEquals(d2, d1, "Null key must be ignored safely without NPE");

        // Issue 1001 tokens and verify recent tokens are NOT wiped out
        AgentConfirmationGate.ConfirmationTokenRecord latest = null;
        for (int i = 0; i < 1001; i++) {
            latest = gate.issue(i + 1L, "submit_document_preview", Map.of("title", "Doc " + i),
                    "Preview", "WRITE", "idem-" + i);
        }
        assertNotNull(latest);
        assertTrue(gate.pendingCount() >= 900, "Evicting oldest 10% must preserve recent users' tokens");
        var res = gate.verifyAndConsume(latest.token(), 1001L, "submit_document_preview", Map.of("title", "Doc 1000"));
        assertTrue(res.valid());
    }

    @Test
    void plannerClarifiesInsteadOfEmptyPlanWhenFollowUpCompareHasNoValidDocumentIds() {
        AgentPermissionGuard guard = new AgentPermissionGuard();
        AssistantProperties props = new AssistantProperties();
        AgentTaskPlanner planner = new AgentTaskPlanner(guard, props);

        DocumentCardDto cardWithoutId = new DocumentCardDto(
                null, "Sách không có ID", "CNTT", "Tác giả", "PDF", 4.5, 2L, 10L, 5L, "", "", "");

        var outcome = planner.plan("so sánh các tài liệu vừa tìm", false, null, List.of(cardWithoutId));
        assertNotNull(outcome.clarificationMessageVi(), "Must ask for clarification instead of returning empty steps");
        assertTrue(outcome.plan().steps().isEmpty());
    }

    @Test
    void confirmPendingActionSafelyHandlesInvalidInputsAndHandlerExceptions() {
        AgentPermissionGuard guard = new AgentPermissionGuard();
        AssistantProperties props = new AssistantProperties();
        AgentTaskPlanner planner = new AgentTaskPlanner(guard, props);
        AgentArgumentValidator validator = new AgentArgumentValidator();
        AgentToolResultCache cache = new AgentToolResultCache();
        AgentConfirmationGate gate = new AgentConfirmationGate();

        ToolMetadata meta = new ToolMetadata(
                "test_confirm_tool", "Test Confirm", "Xác nhận thử", "desc", "WRITE",
                Map.of("type", "object",
                        "properties", Map.of("confirmedToken", Map.of("type", "string")),
                        "required", List.of("confirmedToken")),
                Map.of("type", "object"),
                Set.of("DOC_SUBMIT_DRAFT"),
                Set.of(RoleName.USER, RoleName.ADMIN),
                ToolRiskLevel.MEDIUM_RISK, false, true, 2000L, 0, CachePolicy.NONE, false, "LOW", true, "1.0");

        AgentToolHandler explodingHandler = Mockito.mock(AgentToolHandler.class);
        when(explodingHandler.metadata()).thenReturn(meta);
        when(explodingHandler.execute(any(), any())).thenThrow(new RuntimeException("Simulated DB crash"));

        AgentToolRegistry registry = new AgentToolRegistry(guard, List.of(explodingHandler));
        BoundedAgentOrchestrator orchestrator = new BoundedAgentOrchestrator(
                planner, registry, guard, validator, cache, gate, props, null);

        // Blank token / toolId rejected cleanly
        ToolResult badReq = orchestrator.confirmPendingAction(1L, Set.of(RoleName.USER), false, "", "test_confirm_tool", Map.of());
        assertEquals(ToolStatus.DENIED, badReq.status());
        assertEquals("CONFIRMATION_INVALID_REQUEST", badReq.errorCode());

        // Handler runtime exception caught cleanly as structured ToolResult.ERROR (no HTTP 500 crash)
        ToolResult caught = orchestrator.confirmPendingAction(1L, Set.of(RoleName.USER), false, "tok_123", "test_confirm_tool", Map.of());
        assertEquals(ToolStatus.ERROR, caught.status());
        assertEquals("TOOL_EXECUTION_EXCEPTION", caught.errorCode());
    }
}
