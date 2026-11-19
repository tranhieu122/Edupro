package com.hieu.edurepo.assistant;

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
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(AssistantIndexService.ALGORITHM)))
                .thenReturn(List.of());
        when(access.current(oldMatchingIndex)).thenReturn(true);

        var retrieval = new DocumentRetrievalService(store, access, properties, embeddings);

        assertEquals(List.of(oldMatchingIndex), retrieval.candidateIndexes("Spring Boot là gì?"));
    }
}
