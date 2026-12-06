package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.ScopedRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("ScopedRetrievalService Unit Tests")
class ScopedRetrievalServiceTest {

    @Mock
    private DocumentRepository documentRepository;
    @Mock
    private AssistantStore store;
    @Mock
    private AssistantAccessPolicy access;
    @Mock
    private DocumentRetrievalService retrieval;

    private ScopedRetrievalService scopedRetrievalService;

    @BeforeEach
    void setUp() {
        scopedRetrievalService = new ScopedRetrievalService(documentRepository, store, access, retrieval, new AssistantProperties());
    }

    @Test
    @DisplayName("Document Not Found -> returns notFound result")
    void testDocumentNotFound() {
        when(documentRepository.findById(999L)).thenReturn(Optional.empty());

        ScopedRetrievalService.ScopedRetrievalResult result =
                scopedRetrievalService.retrieveForDocument(999L, "Câu hỏi", "");

        assertFalse(result.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.NOT_FOUND, result.state());
        assertTrue(result.message().toLowerCase().contains("không tìm thấy"));
    }

    @Test
    @DisplayName("Document Not Published -> returns notPublished result")
    void testDocumentNotPublished() {
        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.DRAFT);
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        ScopedRetrievalService.ScopedRetrievalResult result =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", "");

        assertFalse(result.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.NOT_PUBLISHED, result.state());
        assertTrue(result.message().contains("chưa được xuất bản"));
    }

    @Test
    @DisplayName("Index Processing -> returns friendly processing message without 500 error")
    void testIndexProcessing() {
        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.PUBLISHED);
        when(doc.getFilePath()).thenReturn("/path/doc.pdf");
        when(doc.getFileName()).thenReturn("doc.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        AssistantData.Index index = new AssistantData.Index(
                "idx-1", 10L, 1L, "fp", "/path/doc.pdf", "doc.pdf",
                1, "PROCESSING", 0, null, null, 0, false, null, null, null
        );
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(index));

        ScopedRetrievalService.ScopedRetrievalResult result =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", "");

        assertFalse(result.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.INDEX_PROCESSING, result.state());
        assertTrue(result.message().contains("đang được xử lý"));
    }

    @Test
    @DisplayName("Index Failed -> returns friendly failed message without 500 error")
    void testIndexFailed() {
        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.PUBLISHED);
        when(doc.getFilePath()).thenReturn("/path/doc.pdf");
        when(doc.getFileName()).thenReturn("doc.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        AssistantData.Index index = new AssistantData.Index(
                "idx-1", 10L, 1L, "fp", "/path/doc.pdf", "doc.pdf",
                1, "FAILED", 1, null, "EXTRACTION_FAILED", 0, false, null, null, null
        );
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(index));

        ScopedRetrievalService.ScopedRetrievalResult result =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", "");

        assertFalse(result.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.INDEX_FAILED, result.state());
        assertTrue(result.message().contains("chưa thể lập chỉ mục"));
    }

    @Test
    @DisplayName("A chunk not joined to the session document is rejected")
    void rejectsChunkOutsideTrustedDocument() {
        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.PUBLISHED);
        when(doc.getFilePath()).thenReturn("/path/doc.pdf");
        when(doc.getFileName()).thenReturn("doc.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        AssistantData.Index index = new AssistantData.Index(
                "idx-1", 10L, 1L, "fp", "/path/doc.pdf", "doc.pdf",
                1, "READY", 0, null, null, 1, false, "READY", "test", null
        );
        AssistantData.Chunk foreign = new AssistantData.Chunk(
                "chunk-foreign", "idx-1", 0, 1, "Trang 1", "Nội dung tài liệu khác");
        NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
        when(store.named()).thenReturn(named);
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(index));
        when(access.current(index)).thenReturn(true);
        when(retrieval.retrieve(index, "Câu hỏi", ""))
                .thenReturn(new DocumentRetrievalService.Context(List.of(foreign), "[S1] nội dung", false));
        when(named.queryForObject(anyString(), anyMap(), eq(Long.class))).thenReturn(0L);

        AssistantFailure failure = assertThrows(AssistantFailure.class,
                () -> scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", ""));
        assertEquals(403, failure.status);
        assertEquals("DOCUMENT_SCOPE_VIOLATION", failure.code);
        verify(retrieval).retrieve(index, "Câu hỏi", "");
        verify(named, times(1)).queryForObject(anyString(), anyMap(), eq(Long.class));
    }

    @Test
    @DisplayName("No class-level @Transactional so DB connections are not held across OpenAI embedding HTTP calls")
    void doesNotHoldClassLevelTransactionAcrossNetworkCall() {
        assertNull(ScopedRetrievalService.class.getAnnotation(Transactional.class));
    }

    @Test
    @DisplayName("Null index status or blank question does not throw NullPointerException")
    void nullIndexStatusAndBlankQuestionAreHandledSafely() {
        ScopedRetrievalService.ScopedRetrievalResult blankResult =
                scopedRetrievalService.retrieveForDocument(10L, "   ", "");
        assertEquals(ScopedRetrievalService.RetrievalState.NO_EVIDENCE, blankResult.state());

        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.PUBLISHED);
        when(doc.getFilePath()).thenReturn("/path/doc.pdf");
        when(doc.getFileName()).thenReturn("doc.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        AssistantData.Index nullStatusIndex = new AssistantData.Index(
                "idx-null", 10L, 1L, "fp", "/path/doc.pdf", "doc.pdf",
                1, null, 0, null, null, 0, false, null, null, null
        );
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(nullStatusIndex));

        ScopedRetrievalService.ScopedRetrievalResult result =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", "");
        assertFalse(result.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.INDEX_PROCESSING, result.state());
    }

    @Test
    @DisplayName("Batched scope validation uses 1 SQL query for multiple chunks and handles reindex race gracefully")
    void batchedValidationAvoidsNPlusOneAndHandlesReindexRace() {
        Document doc = mock(Document.class);
        when(doc.getStatus()).thenReturn(DocumentStatus.PUBLISHED);
        when(doc.getFilePath()).thenReturn("/path/doc.pdf");
        when(doc.getFileName()).thenReturn("doc.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        AssistantData.Index index = new AssistantData.Index(
                "idx-1", 10L, 1L, "fp", "/path/doc.pdf", "doc.pdf",
                1, "READY", 0, null, null, 3, false, "READY", "test", null
        );
        List<AssistantData.Chunk> chunks = List.of(
                new AssistantData.Chunk("c1", "idx-1", 0, 1, "Trang 1", "Đoạn 1"),
                new AssistantData.Chunk("c2", "idx-1", 1, 2, "Trang 2", "Đoạn 2"),
                new AssistantData.Chunk("c3", "idx-1", 2, 3, "Trang 3", "Đoạn 3")
        );
        NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);
        when(store.named()).thenReturn(named);
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(index));
        when(access.current(index)).thenReturn(true);
        when(retrieval.retrieve(index, "Câu hỏi", ""))
                .thenReturn(new DocumentRetrievalService.Context(chunks, "[S1]...", false));
        when(named.queryForObject(anyString(), anyMap(), eq(Long.class))).thenReturn(3L);

        ScopedRetrievalService.ScopedRetrievalResult ok =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", "");
        assertTrue(ok.isUsable());
        assertEquals(3, ok.context().chunks().size());
        verify(named, times(1)).queryForObject(anyString(), anyMap(), eq(Long.class));

        // Race condition: worker bắt đầu reindex ngay khi gọi retrieval.retrieve()
        when(retrieval.retrieve(index, "Câu hỏi 2", ""))
                .thenThrow(new AssistantFailure(409, "INDEX_REINDEX_REQUIRED", "Đang lập lại chỉ mục"));
        ScopedRetrievalService.ScopedRetrievalResult raceResult =
                scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi 2", "");
        assertFalse(raceResult.isUsable());
        assertEquals(ScopedRetrievalService.RetrievalState.INDEX_PROCESSING, raceResult.state());
    }
}
