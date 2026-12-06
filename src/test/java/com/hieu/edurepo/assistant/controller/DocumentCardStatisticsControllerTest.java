package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.dto.DocumentRatingSummary;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class DocumentCardStatisticsControllerTest {
    @Test
    void returnsPublishedCountsAndVisibleRatingsInOneBatch() {
        var documents = mock(DocumentRepository.class);
        var reviews = mock(DocumentReviewRepository.class);
        var published = new Document();
        published.setId(12L);
        published.setStatus(DocumentStatus.PUBLISHED);
        published.setViewCount(1240);
        published.setDownloadCount(86);
        var unpublished = new Document();
        unpublished.setId(13L);
        unpublished.setStatus(DocumentStatus.SUBMITTED);
        when(documents.findAllById(List.of(12L, 13L))).thenReturn(List.of(published, unpublished));
        when(reviews.findVisibleRatingSummaries(List.of(12L)))
                .thenReturn(List.of(new DocumentRatingSummary(12L, 4.6, 32)));

        var response = new DocumentCardStatisticsController(documents, reviews).statistics(List.of(12L, 13L));
        assertEquals(1, response.getBody().size());
        assertEquals(1240, response.getBody().get(12L).viewCount());
        assertEquals(86, response.getBody().get(12L).downloadCount());
        assertEquals(4.6, response.getBody().get(12L).averageRating());
        assertEquals(32, response.getBody().get(12L).ratingCount());
        assertFalse(response.getBody().containsKey(13L));
        verify(reviews).findVisibleRatingSummaries(List.of(12L));
    }

    @Test
    void unratedPublishedDocumentHasNoAverageAndNoReviews() {
        var documents = mock(DocumentRepository.class);
        var reviews = mock(DocumentReviewRepository.class);
        var published = new Document();
        published.setId(15L);
        published.setStatus(DocumentStatus.PUBLISHED);
        when(documents.findAllById(List.of(15L))).thenReturn(List.of(published));
        when(reviews.findVisibleRatingSummaries(List.of(15L))).thenReturn(List.of());

        var rating = new DocumentCardStatisticsController(documents, reviews)
                .statistics(List.of(15L)).getBody().get(15L);
        assertNull(rating.averageRating());
        assertEquals(0, rating.ratingCount());
    }

    @Test
    void httpEndpointSerializesStatisticsUsingDocumentIds() throws Exception {
        var documents = mock(DocumentRepository.class);
        var reviews = mock(DocumentReviewRepository.class);
        var published = new Document();
        published.setId(44L);
        published.setStatus(DocumentStatus.PUBLISHED);
        published.setViewCount(12);
        published.setDownloadCount(3);
        when(documents.findAllById(List.of(44L))).thenReturn(List.of(published));
        when(reviews.findVisibleRatingSummaries(List.of(44L))).thenReturn(List.of());
        MockMvcBuilders.standaloneSetup(new DocumentCardStatisticsController(documents, reviews)).build()
                .perform(get("/api/assistant/document-card-stats").param("ids", "44"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['44'].viewCount").value(12))
                .andExpect(jsonPath("$['44'].downloadCount").value(3))
                .andExpect(jsonPath("$['44'].ratingCount").value(0));
    }
}
