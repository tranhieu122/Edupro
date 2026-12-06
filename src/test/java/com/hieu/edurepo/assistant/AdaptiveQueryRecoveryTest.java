package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.*;
import com.hieu.edurepo.assistant.provider.*;
import com.hieu.edurepo.assistant.retrieval.*;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService.Context;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.service.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdaptiveQueryRecoveryTest {
    final AssistantProperties properties = new AssistantProperties();
    final OpenAiChatProvider rewriteProvider = mock(OpenAiChatProvider.class);
    final DocumentRetrievalService retrieval = mock(DocumentRetrievalService.class);
    final ChatGenerationProvider generator = mock(ChatGenerationProvider.class);
    final AssistantStore store = mock(AssistantStore.class);
    final AssistantAccessPolicy access = mock(AssistantAccessPolicy.class);
    final ConversationService history = mock(ConversationService.class);
    final AssistantQueryRouter router = mock(AssistantQueryRouter.class);
    final Context empty = new Context(List.of(), "", false, "KEYWORD_FALLBACK");
    final Chunk chunk = new Chunk("chunk-one", "index-one", 0, 1, "Framework", "Spring Boot is a framework for standalone applications.");
    final Context evidence = new Context(List.of(chunk), "\n[S1] Framework\n" + chunk.content(), false, "KEYWORD_FALLBACK");
    AdaptiveQueryRecovery recovery;
    GlobalChatService global;

    @BeforeEach void setup() {
        properties.setEmbeddingEnabled(false);
        recovery = new AdaptiveQueryRecovery(properties, new QueryRewriteService(properties, rewriteProvider), retrieval);
        global = new GlobalChatService(retrieval, generator, new CitationValidationService(), store, access, history,
                router, mock(CatalogQueryService.class), mock(CatalogSearchService.class), mock(SystemFaqService.class));
        global.setQueryRecovery(recovery);
        when(router.route(anyString(), eq(ChatScope.GLOBAL), isNull())).thenReturn(new RoutingResult(
                QueryIntent.RAG_CONTENT_QUERY, RoutingResult.QueryParameters.builder().build(), "fixture"));
        when(retrieval.retrieveAny(anyString(), eq(""))).thenReturn(empty);
        when(retrieval.revalidateGlobal(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var index = new Index("index-one", 7, 8L, "fp", "book.pdf", "book.pdf", 1,
                "READY", 1, null, null, 1, false, "FALLBACK", null, null);
        when(store.index("index-one")).thenReturn(index);
        when(access.document(7)).thenReturn(new DocumentInfo(7, 8L, 1, "Framework", "book.pdf", "book.pdf", "fp"));
        when(generator.generate(anyString(), anyString(), anyString())).thenReturn(new ProviderAnswer("Spring Boot là framework [S1].", "ANSWER"));
        // The mock consumes the same provider envelope that a real HTTP operation reserves.
        when(rewriteProvider.rewriteQuery(anyString())).thenAnswer(invocation -> {
            AssistantWorkflowBudget.currentOrNew(properties).reserve("rewrite-envelope", Duration.ofSeconds(5));
            return QueryRewriteServiceTest.json("Spring Boot là gì?");
        });
    }

    GlobalAnswer ask(String question) { return global.ask(0, new Ask(question, "adaptive-test-01")); }

    @Test void fastPathHasOneRetrievalNoRewriteAndOriginalGeneration() {
        when(retrieval.retrieveAny(anyString(), eq(""))).thenReturn(evidence);
        assertEquals("ANSWER", ask("Spring Boot là gì?").status());
        verify(retrieval, times(1)).retrieveAny("Spring Boot là gì?", "");
        verifyNoInteractions(rewriteProvider);
        verify(generator).generate("Spring Boot là gì?", "", evidence.text());
    }

    @Test void modelRejectingInitialEvidenceCanRecoverUsingNewCitations() {
        String original = "Có cách nào đóng gói ứng dụng Java thành một tệp chạy ngay, có sẵn máy chủ web và ít phải cấu hình không?";
        var unrelated = new Chunk("unrelated", "index-one", 1, 2, "Miscellaneous", "Java project configuration.");
        var initial = new Context(List.of(unrelated), "[S1] " + unrelated.content(), false, "KEYWORD_FALLBACK");
        when(retrieval.retrieveAny(original, "")).thenReturn(initial);
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(generator.generate(original, "", initial.text())).thenReturn(new ProviderAnswer("", "NO_EVIDENCE"));

        var answer = ask(original);

        assertEquals("ANSWER", answer.status());
        assertEquals(chunk.id(), answer.sources().getFirst().chunkId());
        verify(rewriteProvider).rewriteQuery(original);
        verify(retrieval, times(2)).retrieveAny(anyString(), eq(""));
        verify(generator).generate(original, "", evidence.text());
    }

    @Test void modelRejectingSecondEvidenceDoesNotTriggerAnotherRewrite() {
        String original = "sring bôt dung lam gi vay?";
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(generator.generate(original, "", evidence.text())).thenReturn(new ProviderAnswer("", "NO_EVIDENCE"));

        assertEquals("NO_EVIDENCE", ask(original).status());

        verify(rewriteProvider).rewriteQuery(original);
        verify(retrieval, times(2)).retrieveAny(anyString(), eq(""));
        verify(generator).generate(original, "", evidence.text());
    }

    @Test void repeatedContextDoesNotTriggerSecondGeneration() {
        String original = "sring bôt dung lam gi vay?";
        when(retrieval.retrieveAny(anyString(), eq(""))).thenReturn(evidence);
        when(generator.generate(original, "", evidence.text())).thenReturn(new ProviderAnswer("", "NO_EVIDENCE"));

        assertEquals("NO_EVIDENCE", ask(original).status());

        verify(rewriteProvider).rewriteQuery(original);
        verify(retrieval, times(2)).retrieveAny(anyString(), eq(""));
        verify(generator, times(1)).generate(original, "", evidence.text());
    }

    @Test void firstGenerationCanExhaustTheBudgetWithoutStartingRecovery() {
        properties.setMaxOpenAiCallsPerWorkflow(1);
        String original = "sring bôt dung lam gi vay?";
        when(retrieval.retrieveAny(original, "")).thenReturn(evidence);
        when(generator.generate(original, "", evidence.text())).thenAnswer(invocation -> {
            AssistantWorkflowBudget.currentOrNew(properties).reserve("generation", Duration.ofSeconds(1));
            return new ProviderAnswer("", "NO_EVIDENCE");
        });

        assertEquals("NO_EVIDENCE", ask(original).status());

        verifyNoInteractions(rewriteProvider);
        verify(retrieval, times(1)).retrieveAny(anyString(), eq(""));
    }

    @Test void disabledFlagRetainsOriginalEmptyBehavior() {
        properties.setQueryRecoveryEnabled(false);
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        verify(retrieval, times(1)).retrieveAny(anyString(), anyString());
        verifyNoInteractions(rewriteProvider, generator);
        verify(retrieval, never()).revalidateGlobal(any());
    }

    @Test void successfulRecoveryKeepsOriginalQuestionHistoryAndCitation() {
        String original = "sring bôt dung lam gi vay?";
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        var answer = global.ask(23, new Ask(original, "adaptive-test-02"));
        assertEquals("ANSWER", answer.status());
        verify(retrieval, times(2)).retrieveAny(anyString(), anyString());
        verify(rewriteProvider, times(1)).rewriteQuery(original);
        verify(generator).generate(original, "", evidence.text());
        verify(history).saveGlobalEvidence(23, null, "adaptive-test-02", original,
                "Spring Boot là framework [1].", evidence.chunks(), true);
        // No rewritten query becomes a history message.
        verify(history, never()).saveGlobalEvidence(anyLong(), any(), anyString(), eq("Spring Boot là gì?"),
                anyString(), anyList(), anyBoolean());
    }

    @Test void bothRetrievalsEmptyNeverGenerate() {
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        verify(retrieval, times(2)).retrieveAny(anyString(), anyString());
        verifyNoInteractions(generator);
    }

    @Test void historyLookupFailureKeepsValidatedCitation() {
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(history.standaloneSources(23, "adaptive-citation")).thenThrow(new IllegalStateException("fixture"));
        var answer = global.ask(23, new Ask("sring bôt dung lam gi vay?", "adaptive-citation"));
        assertEquals("ANSWER", answer.status());
        assertEquals(chunk.id(), answer.sources().getFirst().chunkId());
        assertEquals(1, answer.sources().getFirst().number());
    }

    @Test void staleHistorySourceNeverFallsBackToTheOldAnswer() {
        when(retrieval.retrieveAny(anyString(), eq(""))).thenReturn(evidence);
        when(history.standaloneSources(anyLong(), anyString())).thenThrow(
                new AssistantFailure(409, "STALE_SOURCE", "fixture"));
        var answer = global.ask(23, new Ask("Spring Boot là gì?", "adaptive-citation"));
        assertEquals("ERROR", answer.status());
        assertEquals("STALE_SOURCE", answer.code());
        assertTrue(answer.sources().isEmpty());
    }

    @Test void mismatchedPersistedCitationCannotReplaceRetrievedChunk() {
        when(retrieval.retrieveAny(anyString(), eq(""))).thenReturn(evidence);
        var unrelated = new Source(1, "Other", 1, 1, "Section", "Quote", "/view/99",
                99L, "other-chunk", "other-index", "en", "en");
        when(history.standaloneSources(anyLong(), anyString())).thenReturn(List.of(unrelated));
        var answer = global.ask(23, new Ask("Spring Boot là gì?", "adaptive-citation"));
        assertEquals("ANSWER", answer.status());
        assertEquals(chunk.id(), answer.sources().getFirst().chunkId());
        assertEquals("/view/7#page=1", answer.sources().getFirst().url());
    }

    @Test void clarifyDoesNotSearchAgainOrGuess() {
        assertEquals("CLARIFY", ask("Cái đó hoạt động thế nào?").status());
        verifyNoInteractions(retrieval);
        verifyNoInteractions(rewriteProvider, generator);
    }

    @ParameterizedTest @ValueSource(strings = {"not json", "{\"decision\":\"STOP\",\"rewrittenQuery\":null,\"clarificationQuestion\":null}",
            "{\"decision\":\"RETRY_SEARCH\",\"rewrittenQuery\":\"sring bôt dung lam gi vay?\",\"clarificationQuestion\":null}"})
    void invalidDuplicateAndStopNeverTriggerSecondRetrieval(String raw) {
        when(rewriteProvider.rewriteQuery(anyString())).thenReturn(raw);
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        verify(rewriteProvider, times(1)).rewriteQuery(anyString());
        verify(retrieval, times(1)).retrieveAny(anyString(), anyString());
        verifyNoInteractions(generator);
    }

    @ParameterizedTest @ValueSource(strings = {"PROVIDER_AUTH", "PROVIDER_TIMEOUT", "PROVIDER_NOT_CONFIGURED", "PROVIDER_NETWORK_ERROR"})
    void rewriteInfrastructureFailuresRemainErrors(String code) {
        when(rewriteProvider.rewriteQuery(anyString())).thenThrow(new AssistantFailure(503, code, "fixture"));
        var answer = ask("sring bôt dung lam gi vay?");
        assertEquals("ERROR", answer.status()); assertEquals(code, answer.code());
        verify(retrieval, times(1)).retrieveAny(anyString(), anyString());
        verifyNoInteractions(generator);
    }

    @Test void embeddingFailureDoesNotTriggerRewrite() {
        when(retrieval.retrieveAny(anyString(), anyString())).thenReturn(new Context(List.of(), "", false,
                "KEYWORD_FALLBACK", "EMBEDDING_NETWORK_ERROR"));
        assertEquals("ERROR", ask("Spring Boot là gì?").status());
        verifyNoInteractions(rewriteProvider, generator);
    }

    @Test void retrievalExceptionDoesNotTriggerRewrite() {
        when(retrieval.retrieveAny(anyString(), anyString())).thenThrow(new AssistantFailure(503, "INDEX_NOT_READY", "fixture"));
        assertEquals("ERROR", ask("Spring Boot là gì?").status());
        verifyNoInteractions(rewriteProvider, generator);
    }

    @Test void insufficientCallsOrTokensOrTimeSkipsRecovery() {
        properties.setMaxOpenAiCallsPerWorkflow(1);
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        properties.setMaxOpenAiCallsPerWorkflow(4);
        properties.setMaxWorkflowInputTokens(1000);
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        properties.setMaxWorkflowInputTokens(24000);
        properties.setTimeoutSeconds(1);
        assertEquals("NO_EVIDENCE", ask("sring bôt dung lam gi vay?").status());
        verifyNoInteractions(rewriteProvider, generator);
    }

    @Test void cancellationAfterInitialRetrievalStopsNewWork() {
        when(retrieval.retrieveAny(anyString(), anyString())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt(); return empty;
        });
        try { assertEquals("ERROR", ask("sring bôt dung lam gi vay?").status()); }
        finally { Thread.interrupted(); }
        verifyNoInteractions(rewriteProvider, generator);
    }

    @Test void initialEmbeddingAndRecoveryFitDefaultFourCallBudget() {
        properties.setEmbeddingEnabled(true);
        when(retrieval.retrieveAny(anyString(), anyString())).thenAnswer(invocation -> {
            AssistantWorkflowBudget.currentOrNew(properties).reserve("query embedding", Duration.ofSeconds(1));
            return "Spring Boot là gì?".equals(invocation.getArgument(0)) ? evidence : empty;
        });
        when(generator.generate(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            var budget = AssistantWorkflowBudget.currentOrNew(properties);
            budget.reserve("generation", Duration.ofSeconds(1));
            assertEquals(4, budget.calls());
            return new ProviderAnswer("Spring Boot là framework [S1].", "ANSWER");
        });
        assertEquals("ANSWER", ask("sring bôt dung lam gi vay?").status());
        verify(rewriteProvider, times(1)).rewriteQuery(anyString());
        verify(retrieval, times(2)).retrieveAny(anyString(), anyString());
    }

    @Test void expiredSharedDeadlineAfterRetrievalCannotBeReset() throws Exception {
        try (var _ = recovery.openBudget()) {
            var budget = AssistantWorkflowBudget.currentOrNew(properties);
            var deadline = budget.getClass().getDeclaredField("deadline");
            deadline.setAccessible(true); deadline.setLong(budget, System.nanoTime() - 1);
            assertEquals("ERROR", ask("sring bôt dung lam gi vay?").status());
            verifyNoInteractions(rewriteProvider, generator);
        }
    }

    @Test void authorizationRevokedBeforeGenerationFailsClosed() {
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(retrieval.revalidateGlobal(evidence)).thenThrow(AssistantFailure.missing());
        assertEquals("ERROR", ask("sring bôt dung lam gi vay?").status());
        verifyNoInteractions(generator);
    }

    @Test void invalidCitationStillUsesExistingSingleRepairWithOriginalQuestion() {
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(generator.generate(anyString(), anyString(), anyString()))
                .thenReturn(new ProviderAnswer("Framework [S2].", "ANSWER"));
        assertEquals("ERROR", ask("sring bôt dung lam gi vay?").status());
        verify(generator, times(2)).generate(eq("sring bôt dung lam gi vay?"), anyString(), eq(evidence.text()));
        verify(rewriteProvider, times(1)).rewriteQuery(anyString());
    }

    @Test void concurrentRequestsHaveIndependentCountersAndBudgets() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> ask("sring bôt dung lam gi vay?"));
            var second = pool.submit(() -> ask("sring bôt dung lam gi vay?"));
            assertEquals("NO_EVIDENCE", first.get(10, TimeUnit.SECONDS).status());
            assertEquals("NO_EVIDENCE", second.get(10, TimeUnit.SECONDS).status());
        }
        verify(rewriteProvider, times(2)).rewriteQuery(anyString());
        verify(retrieval, times(4)).retrieveAny(anyString(), anyString());
    }

    @Test void sameQuestionDoesNotCacheAcrossOwnersAndGenerationKeepsThreadIdentity() throws Exception {
        var owners = java.util.concurrent.ConcurrentHashMap.<Long>newKeySet();
        when(retrieval.retrieveAny("Spring Boot là gì?", "")).thenReturn(evidence);
        when(generator.generate(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            owners.add(com.hieu.edurepo.assistant.mcp.AssistantToolRegistry.currentOwnerId());
            return new ProviderAnswer("Spring Boot là framework [S1].", "ANSWER");
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> global.ask(101, new Ask("sring bôt dung lam gi vay?", "adaptive-owner-01")));
            var second = pool.submit(() -> global.ask(202, new Ask("sring bôt dung lam gi vay?", "adaptive-owner-02")));
            assertEquals("ANSWER", first.get(10, TimeUnit.SECONDS).status());
            assertEquals("ANSWER", second.get(10, TimeUnit.SECONDS).status());
        }
        assertEquals(Set.of(101L, 202L), owners);
        verify(rewriteProvider, times(2)).rewriteQuery(anyString());
        verify(retrieval, times(4)).retrieveAny(anyString(), anyString());
        assertNull(com.hieu.edurepo.assistant.mcp.AssistantToolRegistry.currentOwnerId());
    }
}
