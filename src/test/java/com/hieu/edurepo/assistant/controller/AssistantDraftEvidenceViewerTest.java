package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.HighlightBox;
import com.hieu.edurepo.assistant.dto.AssistantData.Index;
import com.hieu.edurepo.assistant.dto.AssistantData.Source;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.ui.ExtendedModelMap;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class AssistantDraftEvidenceViewerTest {
    private static final String CONTENT = "Dependency Injection decouples components.";
    private static final Index INDEX = new Index("idx-1", 5L, 1L, "fp", "doc.pdf", "doc.pdf", 1,
            "READY", 1, null, null, 1, false, "READY", "text-embedding-3-small", null, "algorithm");

    @Test
    void rubricViewerOnlyOffersHighlightForValidatedChunkAndPage() {
        String boxes = DocumentChunker.serializeBoxes(List.of(
                new HighlightBox(2, 40.0, 120.0, 320.0, 14.0, 595.0, 842.0, 0, 0)));
        Chunk valid = chunk(DocumentChunker.hash(CONTENT), 10L + CONTENT.length(), boxes);
        assertHighlight(valid, "AVAILABLE", 1);
        assertHighlight(chunk("forged-hash", 10L + CONTENT.length(), boxes), "HIGHLIGHT_UNAVAILABLE", 0);
        assertHighlight(chunk(DocumentChunker.hash(CONTENT), 15L, boxes), "HIGHLIGHT_UNAVAILABLE", 0);
        String wrongPage = DocumentChunker.serializeBoxes(List.of(
                new HighlightBox(3, 40.0, 120.0, 320.0, 14.0, 595.0, 842.0, 0, 0)));
        assertHighlight(chunk(DocumentChunker.hash(CONTENT), 10L + CONTENT.length(), wrongPage),
                "HIGHLIGHT_UNAVAILABLE", 0);
    }

    private static Chunk chunk(String hash, Long endOffset, String boxes) {
        return new Chunk("c1", "idx-1", 0, 2, "Trang 2", CONTENT,
                10L, endOffset, null, null, null, null, "PAGE", hash, 595.0, 842.0, boxes);
    }

    private static void assertHighlight(Chunk chunk, String expectedStatus, int expectedBoxCount) {
        var model = new ExtendedModelMap();
        var response = new MockHttpServletResponse();
        assertEquals("assistant/source", AssistantSourceViewerController.renderDraftEvidenceViewer(
                5L, 1L, 1, "Document", INDEX, chunk, "/evidence/file", mock(AssistantStore.class),
                JsonMapper.builder().build(), model, response));
        Source source = (Source) model.get("source");
        assertEquals(expectedStatus, source.highlightStatus());
        assertEquals(expectedBoxCount, source.highlightBoxes().size());
        assertEquals("no-store", response.getHeader("Cache-Control"));
    }
}
