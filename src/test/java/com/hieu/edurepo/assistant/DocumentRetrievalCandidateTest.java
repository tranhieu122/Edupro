package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DocumentRetrievalCandidateTest {

    @Test
    void indexedTermFindsDocumentOutsideRecentWindow() {
        var store = mock(AssistantStore.class);
        var named = mock(NamedParameterJdbcTemplate.class);
        var access = mock(AssistantAccessPolicy.class);
        var properties = new AssistantProperties();
        var embeddings = mock(EmbeddingService.class);
        var oldMatchingIndex = new AssistantData.Index(
                "old-spring-index", 42L, 1L, "fingerprint", "doc.pdf", "doc.pdf",
                1, "READY", 0, null, null, 1, false, "KEYWORD_FALLBACK", null, null);

        when(store.named()).thenReturn(named);
        when(named.query(anyString(), anyMap(), eq(AssistantStore.INDEX)))
                .thenReturn(List.of(oldMatchingIndex));
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(AssistantIndexService.algorithm(properties))))
                .thenReturn(List.of());
        when(access.current(oldMatchingIndex)).thenReturn(true);

        var retrieval = new DocumentRetrievalService(store, access, properties, embeddings);

        assertEquals(List.of(oldMatchingIndex), retrieval.candidateIndexes("Spring Boot là gì?"));
    }

    @Test
    void duplicateReadyGenerationsForSameDocumentAreDeduplicatedToNewest() {
        var store = mock(AssistantStore.class);
        var named = mock(NamedParameterJdbcTemplate.class);
        var access = mock(AssistantAccessPolicy.class);
        var properties = new AssistantProperties();
        var embeddings = mock(EmbeddingService.class);
        var newestGen = new AssistantData.Index(
                "newest-gen", 42L, 1L, "fingerprint", "doc.pdf", "doc.pdf",
                1, "READY", 0, null, null, 10, false, "FALLBACK", null, null);
        var olderGenSameDoc = new AssistantData.Index(
                "older-gen", 42L, 1L, "fingerprint", "doc.pdf", "doc.pdf",
                1, "READY", 0, null, null, 10, false, "FALLBACK", null, null);

        when(store.named()).thenReturn(named);
        when(named.query(anyString(), anyMap(), eq(AssistantStore.INDEX)))
                .thenReturn(List.of(newestGen, olderGenSameDoc));
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(AssistantIndexService.algorithm(properties))))
                .thenReturn(List.of(olderGenSameDoc));
        when(access.current(newestGen)).thenReturn(true);

        var retrieval = new DocumentRetrievalService(store, access, properties, embeddings);

        assertEquals(List.of(newestGen), retrieval.candidateIndexes("Spring Boot là gì?"));
        verify(access, times(1)).current(newestGen);
        verify(access, never()).current(olderGenSameDoc);
    }
}
