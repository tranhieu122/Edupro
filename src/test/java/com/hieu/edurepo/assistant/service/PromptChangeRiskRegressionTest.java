package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.dto.AssistantData.Ask;
import com.hieu.edurepo.assistant.memory.SessionTaskStateService;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PromptChangeRiskRegressionTest {
    final SessionReferenceRegressionTest fixture = new SessionReferenceRegressionTest();
    final SessionTaskStateService states = new SessionTaskStateService(fixture.repo);
    final String session = "QA_VERIFY_REVIEW";

    @Test void staleJavaCompletionMustNotReplaceCurrentPythonReferences() throws Exception {
        var chat = fixture.chat();
        states.updateAfterTurn(7,session,"Tôi muốn học Java trong 7 tháng","QA_VERIFY_answer","ANSWER",List.of(),null);
        chat.rememberSessionDocuments(7,session,List.of(SessionReferenceRegressionTest.card(31)));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(fixture.conversations.saveStandaloneGlobalWithContext(anyLong(),anyString(),anyString(),anyString(),anyString(),anyString(),any()))
                .thenAnswer(i -> { i.<Consumer<String>>getArgument(6).accept(i.getArgument(1)); return i.getArgument(1); });
        when(fixture.agent.execute(anyLong(),anySet(),anyBoolean(),eq(session),nullable(String.class),eq("QA_VERIFY_late_java"),
                anyString(),nullable(Long.class),anyList(),any())).thenAnswer(i -> {
            entered.countDown();
            assertTrue(release.await(10,TimeUnit.SECONDS));
            return new AgentOutcome(true,"QA_VERIFY_task",ExecutionMode.MODE_0_DIRECT,AgentState.COMPLETED,
                    "QA_VERIFY_late_answer","ANSWER","ANSWER","DB",List.of(SessionReferenceRegressionTest.card(31)),List.of(),0,0,0,null);
        });
        var pool = Executors.newSingleThreadExecutor();
        try {
            var old = pool.submit(() -> chat.ask(7,new Ask("Tìm tài liệu Java","QA_VERIFY_late_java",null,session)));
            assertTrue(entered.await(10,TimeUnit.SECONDS));
            states.updateAfterTurn(7,session,"Chuyển sang Python trong 3 tháng","QA_VERIFY_answer","ANSWER",List.of(),null);
            chat.rememberSessionDocuments(7,session,List.of(SessionReferenceRegressionTest.card(93)));
            String pythonGoalId = states.references(7,session).orElseThrow().goalId();
            release.countDown();
            var rejected = assertThrows(ExecutionException.class,() -> old.get(10,TimeUnit.SECONDS));
            var failure = assertInstanceOf(AssistantFailure.class,rejected.getCause());
            assertEquals("STALE_SESSION_CONTEXT",failure.code);
            assertEquals("Python / Data & AI",states.load(7,session).orElseThrow().getLearningGoal());
            assertEquals(pythonGoalId,states.references(7,session).orElseThrow().goalId());
            assertEquals(List.of(93L),states.references(7,session).orElseThrow().items().stream().map(i -> i.documentId()).toList());
            assertEquals("ANSWER",pool.submit(() -> chat.ask(8,new Ask("Python là gì?","QA_VERIFY_next_user",null,
                    "QA_VERIFY_OTHER"))).get(10,TimeUnit.SECONDS).status(),"Worker reuse must not retain the rejected request scope");
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test void returningToJavaMustRestoreJavaTopicAfterThreeGoals() {
        states.updateAfterTurn(7,session,"Tôi muốn học Java","## Tuần 1 – QA_VERIFY_JAVA_TOPIC","ANSWER",List.of(),null);
        states.updateAfterTurn(7,session,"Chuyển sang Python","## Tuần 1 – QA_VERIFY_PYTHON_TOPIC","ANSWER",List.of(),null);
        states.updateAfterTurn(7,session,"Chuyển sang Node.js","## Tuần 1 – QA_VERIFY_NODE_TOPIC","ANSWER",List.of(),null);
        String returning = "Quay lại lộ trình Java trước đó. " + "QA_VERIFY_context ".repeat(10);
        states.updateAfterTurn(7,session,returning,"QA_VERIFY_answer","ANSWER",List.of(),null);
        var restored = states.load(7,session).orElseThrow();
        assertEquals("Java Backend Developer",restored.getLearningGoal());
        assertEquals("QA_VERIFY_JAVA_TOPIC",restored.getActiveTopic());
        states.updateAfterTurn(7,session,"Quay lại Python","QA_VERIFY_answer","ANSWER",List.of(),null);
        assertEquals("QA_VERIFY_PYTHON_TOPIC",states.load(7,session).orElseThrow().getActiveTopic());
    }

    @Test void conceptualPronounMustReachNormalResolverWithoutDocumentList() {
        String question = "Máy chủ web nhúng của nó có vai trò gì?";
        when(fixture.conversations.globalQuestions(7L,session,"QA_VERIFY_concept"))
                .thenReturn(List.of("Spring Boot là gì?"));
        var answer = fixture.chat().ask(7,new Ask(question,"QA_VERIFY_concept",null,session));
        assertEquals("ANSWER",answer.status());
        verify(fixture.agent).execute(eq(7L),anySet(),anyBoolean(),eq(session),nullable(String.class),eq("QA_VERIFY_concept"),
                eq("Máy chủ web nhúng của Spring Boot có vai trò gì?"),nullable(Long.class),anyList(),any());
    }

    @Test void clearConceptualTopicMustAlsoWinOverAnOlderDocumentList() {
        var chat = fixture.chat();
        chat.rememberSessionDocuments(7,session,List.of(SessionReferenceRegressionTest.card(31),SessionReferenceRegressionTest.card(93)));
        when(fixture.conversations.globalQuestions(7L,session,"QA_VERIFY_concept_with_list"))
                .thenReturn(List.of("Spring Boot là gì?","Tìm tài liệu Java"));
        assertEquals("ANSWER",chat.ask(7,new Ask("Máy chủ web nhúng của nó có vai trò gì?",
                "QA_VERIFY_concept_with_list",null,session)).status());
        verify(fixture.agent).execute(eq(7L),anySet(),anyBoolean(),eq(session),nullable(String.class),eq("QA_VERIFY_concept_with_list"),
                eq("Máy chủ web nhúng của Spring Boot có vai trò gì?"),nullable(Long.class),anyList(),any());
    }

    @Test void historyBootstrapCannotReplayOldJavaOverAnInitializedPythonGoal() {
        states.updateAfterTurn(7,session,"Tôi muốn học Python","QA_VERIFY_answer","ANSWER",List.of(),null);
        var before = states.captureTurn(7,session,states.load(7,session).orElseThrow());
        states.bootstrapFromRecentTurns(7,session,List.of(new ConversationService.GlobalTurn(
                "Tôi muốn học Java","QA_VERIFY_answer","ANSWER")),null);
        assertEquals(before,states.captureTurn(7,session,states.load(7,session).orElseThrow()));
    }
}
