package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.UserDashboardMetricsDto;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentDownloadHistory;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.DocumentCollectionRepository;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentDownloadHistoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.LibraryService;
import com.hieu.edurepo.service.UserActivityService;
import com.hieu.edurepo.service.UserService;
import com.hieu.edurepo.service.impl.DocumentInteractionServiceImpl;
import com.hieu.edurepo.service.impl.UserActivityServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.ui.ConcurrentModel;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserDashboardAndClickCountTest {

    @Test
    void zeroCooldownIncrementsViewAndDownloadEveryClick() {
        DocumentRepository documents = mock(DocumentRepository.class);
        UserRepository users = mock(UserRepository.class);
        DocumentViewEventRepository viewEvents = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloadEvents = mock(DocumentDownloadEventRepository.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T04:00:00Z"), ZoneOffset.UTC);

        when(documents.incrementViewCount(10L)).thenReturn(1);
        when(documents.incrementDownloadCount(10L)).thenReturn(1);
        when(documents.getReferenceById(10L)).thenReturn(new Document());
        when(users.getReferenceById(5L)).thenReturn(new User());

        var interaction = new DocumentInteractionServiceImpl(
                documents, users, viewEvents, downloadEvents,
                TransactionOperations.withoutTransaction(), clock, ZoneOffset.UTC, 0L, 0L);

        MockHttpServletRequest req = new MockHttpServletRequest();
        assertTrue(interaction.recordViewIfEligible(10L, 5L, req));
        assertTrue(interaction.recordViewIfEligible(10L, 5L, req));
        assertTrue(interaction.recordViewIfEligible(10L, 5L, req));
        verify(documents, times(3)).incrementViewCount(10L);

        assertTrue(interaction.recordDownloadIfEligible(10L, 5L, req));
        assertTrue(interaction.recordDownloadIfEligible(10L, 5L, req));
        verify(documents, times(2)).incrementDownloadCount(10L);
    }

    @Test
    void userActivityRecordViewIncrementsPersonalViewCount() {
        DocumentViewHistoryRepository views = mock(DocumentViewHistoryRepository.class);
        DocumentDownloadHistoryRepository downloads = mock(DocumentDownloadHistoryRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);
        UserRepository users = mock(UserRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);

        User user = new User();
        user.setId(5L);
        Document doc = new Document();
        doc.setId(10L);
        when(users.lockById(5L)).thenReturn(Optional.of(user));
        when(documents.getReferenceById(10L)).thenReturn(doc);

        DocumentViewHistory existing = new DocumentViewHistory();
        existing.setUser(user);
        existing.setDocument(doc);
        existing.setViewCount(2L);
        when(views.findByUserIdAndDocumentId(5L, 10L)).thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(views.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var service = new UserActivityServiceImpl(views, downloads, reviews, users, documents);
        service.recordView(5L, 10L);
        service.recordView(5L, 10L);
        assertEquals(3L, existing.getViewCount());
    }

    @Test
    void userDashboardReturnsKpisAndBothTablesWithPeriodFilter() {
        UserActivityService activity = mock(UserActivityService.class);
        LibraryService library = mock(LibraryService.class);
        UserService users = mock(UserService.class);

        User user = new User();
        user.setId(5L);
        user.setFullName("Nguyễn Văn A");
        user.setEmail("a@edurepo.local");
        when(users.findById(5L)).thenReturn(user);

        Category cat = new Category();
        cat.setName("Công nghệ thông tin");
        Document doc = new Document();
        doc.setId(11L);
        doc.setTitle("Giáo trình Spring Boot");
        doc.setAuthorName("Trần Văn B");
        doc.setCategory(cat);

        DocumentViewHistory vh = new DocumentViewHistory();
        vh.setDocument(doc);
        vh.setViewCount(4L);
        vh.setViewedAt(LocalDateTime.of(2026, 12, 5, 10, 30));

        DocumentDownloadHistory dh = new DocumentDownloadHistory();
        dh.setDocument(doc);
        dh.setDownloadCount(2L);
        dh.setDownloadedAt(LocalDateTime.of(2026, 12, 5, 10, 35));

        DocumentViewEventRepository viewEvents = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloadEvents = mock(DocumentDownloadEventRepository.class);
        BookmarkRepository bookmarkRepo = mock(BookmarkRepository.class);
        DocumentCollectionRepository collectionRepo = mock(DocumentCollectionRepository.class);
        DocumentReviewRepository reviewRepo = mock(DocumentReviewRepository.class);

        when(viewEvents.countByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThan(eq(5L), any(), any())).thenReturn(4L);
        when(downloadEvents.countByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThan(eq(5L), any(), any())).thenReturn(2L);
        when(bookmarkRepo.countByUserIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(eq(5L), any(), any())).thenReturn(1L);
        when(collectionRepo.countByOwnerId(5L)).thenReturn(1L);
        List<Object[]> reviewRows = new java.util.ArrayList<>();
        reviewRows.add(new Object[]{1L, 5.0});
        when(reviewRepo.summarizeByUserIdInRange(eq(5L), any(), any())).thenReturn(reviewRows);
        when(viewEvents.findOccurredAtByUserIdBetween(eq(5L), any(), any())).thenReturn(List.of(LocalDateTime.of(2026, 12, 5, 10, 30)));
        when(downloadEvents.findOccurredAtByUserIdBetween(eq(5L), any(), any())).thenReturn(List.of(LocalDateTime.of(2026, 12, 5, 10, 35)));
        when(activity.recentlyViewedPreview(5L)).thenReturn(List.of(vh));
        when(activity.downloadHistoryPreview(5L)).thenReturn(List.of(dh));
        Bookmark bm = new Bookmark();
        org.springframework.test.util.ReflectionTestUtils.setField(bm, "createdAt", LocalDateTime.of(2026, 12, 5, 9, 0));
        DocumentReview rev = new DocumentReview();
        org.springframework.test.util.ReflectionTestUtils.setField(rev, "createdAt", LocalDateTime.of(2026, 12, 5, 9, 30));
        when(library.bookmarks(5L)).thenReturn(List.of(bm));
        when(activity.reviews(5L)).thenReturn(List.of(rev));

        Clock fixed = Clock.fixed(Instant.parse("2026-12-05T04:00:00Z"), ZoneOffset.UTC);
        var controller = new UserDashboardController(
                activity, library, users, viewEvents, downloadEvents, bookmarkRepo, collectionRepo, reviewRepo,
                fixed, "Asia/Ho_Chi_Minh");

        CustomUserPrincipal principal = mock(CustomUserPrincipal.class);
        when(principal.getId()).thenReturn(5L);
        when(principal.getAuthorities()).thenReturn(Set.of());

        ConcurrentModel model = new ConcurrentModel();
        String view = controller.dashboard(principal, "DAY", model);
        assertEquals("user/dashboard", view);

        UserDashboardMetricsDto dto = controller.metrics(principal, "DAY").getBody();
        assertNotNull(dto);
        assertEquals(4L, dto.viewsCount());
        assertEquals(2L, dto.downloadsCount());
        assertEquals(1L, dto.bookmarksCount());
        assertEquals(1L, dto.collectionsCount());
        assertEquals(1L, dto.reviewsCount());
        assertEquals(7, dto.activityTrend().size());
    }
}
