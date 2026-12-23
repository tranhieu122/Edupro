package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.AssistantData.*;
import com.hieu.edurepo.assistant.memory.*;
import com.hieu.edurepo.assistant.agent.*;
import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SessionReferenceRegressionTest {
    final Map<String, SessionTaskStateEntity> db = new HashMap<>();
    final SessionTaskStateRepository repo = mock(SessionTaskStateRepository.class);
    final ConversationService conversations = mock(ConversationService.class);
    final AssistantAccessPolicy access = mock(AssistantAccessPolicy.class);
    final BoundedAgentOrchestrator agent = mock(BoundedAgentOrchestrator.class);

    SessionReferenceRegressionTest() {
        when(repo.findByOwnerIdAndSessionId(anyLong(), anyString())).thenAnswer(i ->
                Optional.ofNullable(db.get(i.getArgument(0) + ":" + i.getArgument(1))));
        when(repo.findTurnRevision(anyLong(),anyString())).thenAnswer(i -> {
            var s = db.get(i.getArgument(0) + ":" + i.getArgument(1));
            return s == null ? Optional.empty() : Optional.of(new SessionTaskStateRepository.TurnRevision() {
                public Long getId() { return s.getId(); }
                public Integer getTurnCount() { return s.getTurnCount(); }
                public String getLearningGoal() { return s.getLearningGoal(); }
                public String getSelectedResourcesJson() { return s.getSelectedResourcesJson(); }
            });
        });
        when(repo.save(any())).thenAnswer(i -> {
            SessionTaskStateEntity s = i.getArgument(0);
            db.put(s.getOwnerId() + ":" + s.getSessionId(), s); return s;
        });
        when(access.document(anyLong())).thenAnswer(i -> new DocumentInfo(i.getArgument(0), null, 1,
                "QA_VERIFY_Java", "QA_VERIFY_path", "QA_VERIFY.txt", "QA_VERIFY_hash"));
        when(conversations.globalQuestions(anyLong(), anyString(), anyString())).thenReturn(List.of("Tìm ba tài liệu Java"));
        when(agent.execute(anyLong(), anySet(), anyBoolean(), anyString(), nullable(String.class),
                anyString(), anyString(), nullable(Long.class), anyList(), any())).thenReturn(new AgentOutcome(
                true, "QA_VERIFY_task", ExecutionMode.MODE_0_DIRECT, AgentState.COMPLETED,
                "QA_VERIFY_answer", "ANSWER", "ANSWER", "DB", List.of(), List.of(), 0, 0, 0, null));
    }

    GlobalChatService chat() {
        var chat = new GlobalChatService(null, null, null, null, access, conversations, null, null, null, null);
        chat.setSessionTaskStateService(new SessionTaskStateService(repo));
        chat.setAgentOrchestrator(agent);
        return chat;
    }

    static DocumentCardDto card(long id) {
        return new DocumentCardDto(id, "QA_VERIFY_Java_" + id, "", "", "", null, null, null, null, "", "/view/"+id, "");
    }

    @Test void restartLikeRestoresOrderedDocumentIdsFromPersistedState() {
        var first = chat();
        first.rememberSessionDocuments(7, "QA_VERIFY_A", List.of(card(31), card(12), card(93)));
        var restarted = chat();
        assertEquals(List.of(31L, 12L, 93L), restarted.recallSessionDocuments(7, "QA_VERIFY_A").stream().map(DocumentCardDto::id).toList());
    }

    @Test void emptySessionClarifiesInsteadOfUsingAnotherSessionsDocuments() {
        var chat = chat();
        chat.rememberSessionDocuments(7, "QA_VERIFY_A", List.of(card(31), card(12), card(93)));
        var answer = chat.ask(7, new Ask("So sánh chúng", "QA_VERIFY_msg_B", null, "QA_VERIFY_B"));
        assertEquals("CLARIFY", answer.status());
        verify(agent, never()).execute(anyLong(), anySet(), anyBoolean(), anyString(), nullable(String.class),
                anyString(), anyString(), nullable(Long.class), anyList(), any());
    }

    @Test void agentReceivesResolvedQuestionWithExactOrderedIds() {
        var chat = chat();
        chat.rememberSessionDocuments(7, "QA_VERIFY_A", List.of(card(31), card(12), card(93)));
        chat.ask(7, new Ask("So sánh chúng bằng bảng", "QA_VERIFY_msg_A", null, "QA_VERIFY_A"));
        verify(agent).execute(eq(7L), anySet(), anyBoolean(), eq("QA_VERIFY_A"), nullable(String.class),
                eq("QA_VERIFY_msg_A"), argThat(q -> q.contains("31") && q.contains("12") && q.contains("93") && !q.equals("So sánh chúng bằng bảng")),
                nullable(Long.class), anyList(), any());
    }

    @Test void parkedGoalRestoresItsOwnConstraintsAndDocumentsAfterSeveralSwitches() {
        var states = new SessionTaskStateService(repo);
        states.updateAfterTurn(7,"QA_VERIFY_A","Tôi muốn học Java trong 7 tháng cho người mới", "QA_VERIFY_answer","ANSWER",List.of(),null);
        states.rememberReferences(7,"QA_VERIFY_A",List.of(new SessionContextData.Item(1,31,null),new SessionContextData.Item(2,12,null)),"SEARCH");
        states.updateAfterTurn(7,"QA_VERIFY_A","Chuyển sang Python trong 3 tháng", "QA_VERIFY_answer","ANSWER",List.of(),null);
        assertTrue(states.references(7,"QA_VERIFY_A").isEmpty());
        assertNull(states.load(7,"QA_VERIFY_A").orElseThrow().getLearnerLevel());
        states.updateAfterTurn(7,"QA_VERIFY_A","Chuyển sang Node.js trong 2 tháng", "QA_VERIFY_answer","ANSWER",List.of(),null);
        assertNotNull(states.goalReturnClarification(states.load(7,"QA_VERIFY_A").orElseThrow(),"quay lại"));
        var before = states.load(7,"QA_VERIFY_A").orElseThrow();
        var shift = states.detectGoalShift(before,"Quay lại lộ trình Java trước đó");
        assertTrue(states.formatPromptContext(before,shift).contains("7 tháng"));
        states.updateAfterTurn(7,"QA_VERIFY_A","Quay lại lộ trình Java trước đó", "QA_VERIFY_answer","ANSWER",List.of(),null);
        var restored = new SessionTaskStateService(repo).load(7,"QA_VERIFY_A").orElseThrow();
        assertEquals("Java Backend Developer",restored.getLearningGoal());
        assertEquals("7 tháng",restored.getDurationPlan());
        assertEquals("Người mới bắt đầu",restored.getLearnerLevel());
        assertEquals(List.of(31L,12L),states.references(7,"QA_VERIFY_A").orElseThrow().items().stream().map(SessionContextData.Item::documentId).toList());
    }

    @Test void independentQuestionReachesAgentUnchangedWithoutResolverModelCalls() {
        var chat = chat();
        chat.rememberSessionDocuments(7,"QA_VERIFY_A",List.of(card(31),card(12),card(93)));
        chat.ask(7,new Ask("Python là gì?","QA_VERIFY_independent",null,"QA_VERIFY_A"));
        verify(agent).execute(eq(7L),anySet(),anyBoolean(),eq("QA_VERIFY_A"),nullable(String.class),
                eq("QA_VERIFY_independent"),eq("Python là gì?"),nullable(Long.class),anyList(),any());
    }

    @Test void changedVersionCannotBecomeAnOrdinalReference() {
        var chat = chat();
        chat.rememberSessionDocuments(7,"QA_VERIFY_A",List.of(card(31),card(12),card(93)));
        when(access.document(12)).thenReturn(new DocumentInfo(12,999L,2,"QA_VERIFY_new","QA_VERIFY_path","QA_VERIFY.txt","QA_VERIFY_new_hash"));
        var answer = chat.ask(7,new Ask("cuon thu hai","QA_VERIFY_changed",null,"QA_VERIFY_A"));
        assertEquals("CLARIFY",answer.status());
        verify(agent,never()).execute(anyLong(),anySet(),anyBoolean(),anyString(),nullable(String.class),anyString(),anyString(),nullable(Long.class),anyList(),any());
    }

    @Test void newGoalWeekUsesSessionStateBeforeOlderQuestions() {
        var states = new SessionTaskStateService(repo);
        states.updateAfterTurn(7,"QA_VERIFY_A","Tôi muốn học Java trong 7 tháng","QA_VERIFY_answer","ANSWER",List.of(),null);
        states.updateAfterTurn(7,"QA_VERIFY_A","Chuyển sang Python vẫn 7 tháng","QA_VERIFY_answer","ANSWER",List.of(),null);
        chat().ask(7,new Ask("Tuần 1 của mục tiêu mới cần làm gì?","QA_VERIFY_week",null,"QA_VERIFY_A"));
        verify(agent).execute(eq(7L),anySet(),anyBoolean(),eq("QA_VERIFY_A"),nullable(String.class),eq("QA_VERIFY_week"),
                argThat(q -> q.contains("Python") && q.contains("7 tháng") && !q.contains("Java")),nullable(Long.class),anyList(),any());
    }

    @Test void deletedMemoryCannotReturnThroughSessionGoalEnrichment() {
        var states = new SessionTaskStateService(repo);
        states.updateAfterTurn(7,"QA_VERIFY_A","Tôi muốn học Java trong 7 tháng","QA_VERIFY_answer","ANSWER",List.of(),null);
        var memories = mock(MemoryConsolidationService.class);
        when(memories.filterHistoricalContext(eq(7L),anyString())).thenAnswer(i -> {
            String text = i.getArgument(1); return text.contains("Java") ? "" : text;
        });
        var chat = chat();
        org.springframework.test.util.ReflectionTestUtils.setField(chat,"personalMemory",memories);
        assertEquals("CLARIFY",chat.ask(7,new Ask("Tuần 1 học gì?","QA_VERIFY_deleted_goal",null,"QA_VERIFY_A")).status());
        verifyNoInteractions(agent);
    }
}
