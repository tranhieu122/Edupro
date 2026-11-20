package com.hieu.edurepo.assistant;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
                "chunk-foreign", "idx-foreign", 0, 1, "Trang 1", "Nội dung tài liệu khác");
        when(store.query(anyString(), eq(AssistantStore.INDEX), eq(10L), anyString())).thenReturn(List.of(index));
        when(access.current(index)).thenReturn(true);
        when(retrieval.retrieve(index, "Câu hỏi", ""))
                .thenReturn(new DocumentRetrievalService.Context(List.of(foreign), "[S1] nội dung", false));
        when(store.count(anyString(), any(), any(), any())).thenReturn(0L);

        AssistantFailure failure = assertThrows(AssistantFailure.class,
                () -> scopedRetrievalService.retrieveForDocument(10L, "Câu hỏi", ""));
        assertEquals(403, failure.status);
        assertEquals("DOCUMENT_SCOPE_VIOLATION", failure.code);
        verify(retrieval).retrieve(index, "Câu hỏi", "");
    }
}
