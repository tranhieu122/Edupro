package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.impl.FeaturedContentServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FeaturedContentServiceTest {
    @Test
    void featuredSlidesContainOnlyPublishedDocuments() {
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);
        Document document = new Document();
        document.setId(42L);
        document.setTitle("Giáo trình Java");
        document.setViewCount(20L);
        when(documents.findTopPublishedByViews(any(Pageable.class))).thenReturn(List.of(document));
        when(reviews.findVisibleRatingSummaries(List.of(42L))).thenReturn(List.of());

        var slides = new FeaturedContentServiceImpl(documents, reviews).getFeaturedSlides();

        assertEquals(1, slides.size());
        assertTrue(slides.get(0).isDocument());
        assertEquals("/repository/42", slides.get(0).getTargetUrl());
        assertEquals("20 lượt xem", slides.get(0).getFormattedStats());
    }
}
