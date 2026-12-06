package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.impl.DocumentInteractionServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentInteractionServiceTest {

    @Test
    @DisplayName("Chặn spam lượt xem trong cửa sổ cooldown và bỏ qua request prefetch trình duyệt")
    void deduplicatesRepeatedViewsAndSkipsBrowserPrefetch() {
        DocumentRepository documents = mock(DocumentRepository.class);
        UserRepository users = mock(UserRepository.class);
        DocumentViewEventRepository viewEvents = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloadEvents = mock(DocumentDownloadEventRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC);

        when(documents.incrementViewCount(10L)).thenReturn(1);
        when(documents.getReferenceById(10L)).thenReturn(new Document());
        when(users.getReferenceById(5L)).thenReturn(new User());

        DocumentInteractionServiceImpl service = new DocumentInteractionServiceImpl(
                documents, users, viewEvents, downloadEvents,
                TransactionOperations.withoutTransaction(), clock, ZoneOffset.UTC, 300L, 60L);
        RealtimeChangeTracker realtimeChanges = mock(RealtimeChangeTracker.class);
        service.setRealtimeChanges(realtimeChanges);

        // Prefetch bị bỏ qua hoàn toàn
        MockHttpServletRequest prefetch = new MockHttpServletRequest();
        prefetch.addHeader("Sec-Purpose", "prefetch");
        assertFalse(service.recordViewIfEligible(10L, 5L, prefetch));
        verify(documents, never()).incrementViewCount(any());
        verify(realtimeChanges, never()).analyticsChangedAfterCommit();

        // Lượt xem thực tế đầu tiên được ghi nhận
        MockHttpServletRequest normalReq = new MockHttpServletRequest();
        when(viewEvents.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(eq(10L), any(), any()))
                .thenReturn(false);
        assertTrue(service.recordViewIfEligible(10L, 5L, normalReq));
        verify(documents, times(1)).incrementViewCount(10L);
        verify(viewEvents, times(1)).save(any());
        verify(realtimeChanges, times(1)).analyticsChangedAfterCommit();

        // Lượt xem lặp lại trong thời gian cooldown bị từ chối
        when(viewEvents.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(eq(10L), any(), any()))
                .thenReturn(true);
        assertFalse(service.recordViewIfEligible(10L, 5L, normalReq));
        verify(documents, times(1)).incrementViewCount(10L);
        verify(viewEvents, times(1)).save(any());
        verify(realtimeChanges, times(1)).analyticsChangedAfterCommit();
    }

    @Test
    @DisplayName("Chặn spam lượt tải, bỏ qua Range tiếp nối và không ghi sự kiện cho tài liệu chưa công bố")
    void deduplicatesDownloadsIgnoresPartialRangeAndSkipsUnpublishedDocuments() {
        DocumentRepository documents = mock(DocumentRepository.class);
        UserRepository users = mock(UserRepository.class);
        DocumentViewEventRepository viewEvents = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloadEvents = mock(DocumentDownloadEventRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T08:00:00Z"), ZoneOffset.UTC);

        DocumentInteractionServiceImpl service = new DocumentInteractionServiceImpl(
                documents, users, viewEvents, downloadEvents,
                TransactionOperations.withoutTransaction(), clock, ZoneOffset.UTC, 300L, 60L);
        RealtimeChangeTracker realtimeChanges = mock(RealtimeChangeTracker.class);
        service.setRealtimeChanges(realtimeChanges);

        // HTTP Range khác bytes=0- (chunk tiếp nối của download manager) không được đếm lặp
        MockHttpServletRequest rangeContinuation = new MockHttpServletRequest();
        rangeContinuation.addHeader("Range", "bytes=1048576-2097151");
        assertFalse(service.recordDownloadIfEligible(20L, null, rangeContinuation));
        verify(documents, never()).incrementDownloadCount(any());
        verify(realtimeChanges, never()).analyticsChangedAfterCommit();

        // Tài liệu chưa công bố (incrementDownloadCount trả về 0) không ghi nhận event
        MockHttpServletRequest guestRequest = new MockHttpServletRequest();
        guestRequest.setRemoteAddr("203.0.113.10");
        guestRequest.addHeader("User-Agent", "Mozilla/5.0");
        when(downloadEvents.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(eq(99L), any(), any()))
                .thenReturn(false);
        when(documents.incrementDownloadCount(99L)).thenReturn(0);
        assertFalse(service.recordDownloadIfEligible(99L, null, guestRequest));
        verify(downloadEvents, never()).save(any());
        verify(realtimeChanges, never()).analyticsChangedAfterCommit();

        // Tải công khai hợp lệ (kể cả bytes=0-) được tính đúng 1 lần
        MockHttpServletRequest initialRange = new MockHttpServletRequest();
        initialRange.setRemoteAddr("203.0.113.10");
        initialRange.addHeader("User-Agent", "Mozilla/5.0");
        initialRange.addHeader("Range", "bytes=0-1023");
        when(downloadEvents.existsByDocumentIdAndActorFingerprintAndOccurredAtGreaterThanEqual(eq(20L), any(), any()))
                .thenReturn(false);
        when(documents.incrementDownloadCount(20L)).thenReturn(1);
        when(documents.getReferenceById(20L)).thenReturn(new Document());

        assertTrue(service.recordDownloadIfEligible(20L, null, initialRange));
        verify(downloadEvents, times(1)).save(any());
        verify(realtimeChanges, times(1)).analyticsChangedAfterCommit();
    }
}
