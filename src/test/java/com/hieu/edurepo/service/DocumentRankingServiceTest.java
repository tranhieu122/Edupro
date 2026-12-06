package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.dto.DocumentCountProjection;
import com.hieu.edurepo.dto.DocumentDownloadComparisonDto;
import com.hieu.edurepo.dto.DocumentRankingResponseDto;
import com.hieu.edurepo.dto.DocumentRatingRankingProjection;
import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.service.impl.DocumentRankingServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentRankingServiceTest {

    private static final ZoneId HO_CHI_MINH = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void comparesCurrentAndPreviousCalendarPeriodsForTheSameDocument() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T17:30:00Z"), ZoneOffset.UTC);
        DocumentViewEventRepository views = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloads = mock(DocumentDownloadEventRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);
        DocumentRankingServiceImpl service = new DocumentRankingServiceImpl(
                views, downloads, documents, reviews, clock, HO_CHI_MINH, ZoneOffset.UTC, 3);
        var currentStart = LocalDateTime.of(2026, 11, 30, 17, 0);
        var currentEnd = LocalDateTime.of(2026, 12, 31, 17, 0);
        var previousStart = LocalDateTime.of(2026, 10, 31, 17, 0);
        when(downloads.findTopDownloadedInRange(DocumentStatus.PUBLISHED,
                currentStart, currentEnd, PageRequest.of(0, 5))).thenReturn(List.of(
                new DocumentEventRankingProjection(11L, "Giáo trình Java", "CNTT", "TS. An", null,
                        currentStart, 120L)));
        when(downloads.countDownloadsForDocumentsInRange(DocumentStatus.PUBLISHED,
                List.of(11L), previousStart, currentStart)).thenReturn(List.of(
                new DocumentCountProjection(11L, 80L)));

        DocumentDownloadComparisonDto month = service.getDownloadComparison("month", 5, null);
        assertEquals("Tháng 11/2026", month.previousLabel());
        assertEquals("Tháng 12/2026", month.currentLabel());
        assertEquals(80L, month.items().get(0).previousCount());
        assertEquals(120L, month.items().get(0).currentCount());
        verify(downloads).countDownloadsForDocumentsInRange(DocumentStatus.PUBLISHED,
                List.of(11L), previousStart, currentStart);

        DocumentDownloadComparisonDto quarter = service.getDownloadComparison("QUARTER", 5, null);
        assertEquals("Quý 3/2026", quarter.previousLabel());
        assertEquals("Quý 4/2026", quarter.currentLabel());
        DocumentDownloadComparisonDto year = service.getDownloadComparison("YEAR", 5, null);
        assertEquals("Năm 2025", year.previousLabel());
        assertEquals("Năm 2026", year.currentLabel());
        assertThrows(IllegalArgumentException.class, () -> service.getDownloadComparison("WEEK", 5, null));
    }

    @Test
    @DisplayName("Tính chính xác biên thời gian Ngày, Tuần (Thứ Hai), Tháng, Năm theo Asia/Ho_Chi_Minh ngay cả khi server chạy UTC")
    void resolvesVietnamTimezoneBoundariesEvenWhenServerRunsInUtc() {
        // 2026-12-03T17:30:00Z tương ứng 2026-12-04T00:30:00+07:00 (Thứ Sáu ngày 04/12 tại Việt Nam)
        Clock utcClockAfterVnMidnight = Clock.fixed(Instant.parse("2026-12-03T17:30:00Z"), ZoneOffset.UTC);
        DocumentViewEventRepository views = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloads = mock(DocumentDownloadEventRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);

        DocumentRankingServiceImpl service = new DocumentRankingServiceImpl(
                views, downloads, documents, reviews, utcClockAfterVnMidnight, HO_CHI_MINH, ZoneOffset.UTC, 3);

        // 1. DAY: 2026-12-04 00:00+07:00 -> 2026-12-03 17:00 UTC
        when(views.findTopViewedInRange(
                eq(DocumentStatus.PUBLISHED),
                eq(LocalDateTime.of(2026, 12, 3, 17, 0)),
                eq(LocalDateTime.of(2026, 12, 4, 17, 0)),
                eq(PageRequest.of(0, 5)))).thenReturn(List.of());

        DocumentRankingResponseDto dayRes = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.DAY, 5, null, null);
        assertEquals("Asia/Ho_Chi_Minh", dayRes.timezone());
        assertEquals("2026-12-04T00:00:00+07:00", dayRes.rangeStart());
        assertEquals("2026-12-05T00:00:00+07:00", dayRes.rangeEnd());
        verify(views).findTopViewedInRange(
                DocumentStatus.PUBLISHED,
                LocalDateTime.of(2026, 12, 3, 17, 0),
                LocalDateTime.of(2026, 12, 4, 17, 0),
                PageRequest.of(0, 5));

        // 2. WEEK: Thứ Sáu 2026-12-04 thuộc tuần bắt đầu Thứ Hai 2026-11-30 00:00+07:00 -> 2026-11-29 17:00 UTC
        DocumentRankingResponseDto weekRes = service.getRankings(
                DocumentRankingType.DOWNLOADS, RankingPeriod.WEEK, 10, null, null);
        assertEquals("2026-11-30T00:00:00+07:00", weekRes.rangeStart());
        assertEquals("2026-12-07T00:00:00+07:00", weekRes.rangeEnd());
        DocumentRankingResponseDto lastSeven = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.LAST_7_DAYS, 15, null, null);
        assertEquals("2026-11-28T00:00:00+07:00", lastSeven.rangeStart());
        assertEquals("2026-12-05T00:00:00+07:00", lastSeven.rangeEnd());
        assertEquals(15, lastSeven.limit());
        DocumentRankingResponseDto lastThirty = service.getRankings(
                DocumentRankingType.DOWNLOADS, RankingPeriod.LAST_30_DAYS, 5, null, null);
        assertEquals("2026-11-05T00:00:00+07:00", lastThirty.rangeStart());
        assertEquals("2026-12-05T00:00:00+07:00", lastThirty.rangeEnd());
        verify(downloads).findTopDownloadedInRange(
                DocumentStatus.PUBLISHED,
                LocalDateTime.of(2026, 11, 29, 17, 0),
                LocalDateTime.of(2026, 12, 6, 17, 0),
                PageRequest.of(0, 10));

        // 3. MONTH: Tháng 12/2026 -> [2026-12-01T00:00+07:00, 2027-01-01T00:00+07:00)
        DocumentRankingResponseDto monthRes = service.getRankings(
                DocumentRankingType.RATINGS, RankingPeriod.MONTH, 20, null, null);
        assertEquals("2026-12-01T00:00:00+07:00", monthRes.rangeStart());
        assertEquals("2027-01-01T00:00:00+07:00", monthRes.rangeEnd());
        assertEquals(3, monthRes.minReviews());
        verify(reviews).findTopRatedInRange(
                DocumentStatus.PUBLISHED,
                LocalDateTime.of(2026, 11, 30, 17, 0),
                LocalDateTime.of(2026, 12, 31, 17, 0),
                3L,
                PageRequest.of(0, 20));

        // 4. YEAR: Năm 2026 -> [2026-01-01T00:00+07:00, 2027-01-01T00:00+07:00)
        DocumentRankingResponseDto yearRes = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.YEAR, 5, null, null);
        assertEquals("2026-01-01T00:00:00+07:00", yearRes.rangeStart());
        assertEquals("2027-01-01T00:00:00+07:00", yearRes.rangeEnd());

        // 5. ALL: Không giới hạn thời gian
        DocumentRankingResponseDto allRes = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.ALL, null, null, null);
        assertNull(allRes.rangeStart());
        assertNull(allRes.rangeEnd());
        assertEquals(5, allRes.limit());
        verify(documents).findTopViewedByCumulativeCount(DocumentStatus.PUBLISHED, PageRequest.of(0, 5));
    }

    @Test
    @DisplayName("Ánh xạ điểm đánh giá thang 5 sao, làm tròn 2 chữ số thập phân và gán thứ hạng liên tiếp")
    void mapsViewDownloadAndRatingItemsAccurately() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);
        DocumentViewEventRepository views = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloads = mock(DocumentDownloadEventRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);

        when(documents.findTopViewedByCumulativeCount(DocumentStatus.PUBLISHED, PageRequest.of(0, 5))).thenReturn(List.of(
                new DocumentEventRankingProjection(11L, "Giáo trình Java", "CNTT", "TS. An", null, LocalDateTime.now(), 150L),
                new DocumentEventRankingProjection(12L, "Mạng máy tính", null, "", "ThS. Bình", LocalDateTime.now(), 95L)
        ));
        when(reviews.findTopRatedAllTime(DocumentStatus.PUBLISHED, 5L, PageRequest.of(0, 5))).thenReturn(List.of(
                new DocumentRatingRankingProjection(21L, "Cấu trúc dữ liệu", "KHMT", "PGS. Cường", null, LocalDateTime.now(), 4.85714, 7L)
        ));

        DocumentRankingServiceImpl service = new DocumentRankingServiceImpl(
                views, downloads, documents, reviews, clock, HO_CHI_MINH, HO_CHI_MINH, 3);

        DocumentRankingResponseDto viewRes = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.ALL, 5, null, null);
        assertEquals(2, viewRes.items().size());
        assertEquals(1, viewRes.items().get(0).rank());
        assertEquals("/repository/11", viewRes.items().get(0).detailUrl());
        assertEquals(150L, viewRes.items().get(0).viewCount());
        assertEquals("Chưa phân loại", viewRes.items().get(1).categoryName());
        assertEquals("ThS. Bình", viewRes.items().get(1).authorName());

        DocumentRankingResponseDto ratingRes = service.getRankings(
                DocumentRankingType.RATINGS, RankingPeriod.ALL, 5, 5, null);
        assertEquals(5, ratingRes.minReviews());
        assertEquals(1, ratingRes.items().size());
        assertEquals(4.86, ratingRes.items().get(0).averageRating());
        assertEquals(7L, ratingRes.items().get(0).reviewCount());
        assertEquals("4.86 / 5 (7 đánh giá)", ratingRes.items().get(0).formattedValue());
    }

    @Test
    @DisplayName("Từ chối tham số limit ngoài Top 5/10/20 và ngưỡng đánh giá ngoài phạm vi hợp lệ")
    void rejectsInvalidLimitAndMinReviews() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-03T10:00:00Z"), ZoneOffset.UTC);
        DocumentRankingServiceImpl service = new DocumentRankingServiceImpl(
                mock(DocumentViewEventRepository.class),
                mock(DocumentDownloadEventRepository.class),
                mock(DocumentRepository.class),
                mock(DocumentReviewRepository.class),
                clock, HO_CHI_MINH, HO_CHI_MINH, 3);

        assertThrows(IllegalArgumentException.class, () ->
                service.getRankings(DocumentRankingType.VIEWS, RankingPeriod.ALL, 7, null, null));
        assertThrows(IllegalArgumentException.class, () ->
                service.getRankings(DocumentRankingType.RATINGS, RankingPeriod.ALL, 5, 0, null));
        assertThrows(IllegalArgumentException.class, () ->
                service.getRankings(DocumentRankingType.RATINGS, RankingPeriod.ALL, 5, 101, null));
        assertThrows(IllegalArgumentException.class, () ->
                DocumentRankingType.parse("invalid"));
        assertEquals(RankingPeriod.QUARTER, RankingPeriod.parse("quarter"));
        assertEquals(RankingPeriod.LAST_1_HOUR, RankingPeriod.parse("1h"));
        assertEquals(RankingPeriod.TODAY_MORNING, RankingPeriod.parse("morning"));
        assertThrows(IllegalArgumentException.class, () ->
                RankingPeriod.parse("invalid-period"));
    }

    @Test
    @DisplayName("Lọc xếp hạng theo khung giờ nhanh (1h, 3h, Sáng/Chiều/Tối) và khoảng ngày + giờ tùy chỉnh")
    void resolvesHourlyPresetsAndCustomDateTimeRanges() {
        // 2026-12-05T04:15:00Z == 2026-12-05T11:15:00+07:00
        Clock clock = Clock.fixed(Instant.parse("2026-12-05T04:15:00Z"), ZoneOffset.UTC);
        DocumentViewEventRepository views = mock(DocumentViewEventRepository.class);
        DocumentDownloadEventRepository downloads = mock(DocumentDownloadEventRepository.class);
        DocumentRepository documents = mock(DocumentRepository.class);
        DocumentReviewRepository reviews = mock(DocumentReviewRepository.class);
        DocumentRankingServiceImpl service = new DocumentRankingServiceImpl(
                views, downloads, documents, reviews, clock, HO_CHI_MINH, ZoneOffset.UTC, 3);

        DocumentRankingResponseDto last1h = service.getRankings(
                DocumentRankingType.VIEWS, RankingPeriod.LAST_1_HOUR, 5, null, null);
        assertEquals("2026-12-05T10:15:00+07:00", last1h.rangeStart());
        assertEquals("2026-12-05T11:15:00+07:00", last1h.rangeEnd());

        DocumentRankingResponseDto morning = service.getRankings(
                DocumentRankingType.DOWNLOADS, RankingPeriod.TODAY_MORNING, 5, null, null);
        assertEquals("2026-12-05T06:00:00+07:00", morning.rangeStart());
        assertEquals("2026-12-05T12:00:00+07:00", morning.rangeEnd());

        DocumentRankingResponseDto customSameDay = service.getRankingsForDateTimes(
                DocumentRankingType.DOWNLOADS,
                LocalDateTime.of(2026, 12, 5, 8, 0),
                LocalDateTime.of(2026, 12, 5, 11, 30),
                5, null, null);
        assertEquals("CUSTOM", customSameDay.period());
        assertEquals("05/12/2026 · 08:00 – 11:30", customSameDay.periodLabel());
        assertEquals("2026-12-05T08:00:00+07:00", customSameDay.rangeStart());
        assertEquals("2026-12-05T11:30:00+07:00", customSameDay.rangeEnd());
        verify(downloads).findTopDownloadedInRange(
                DocumentStatus.PUBLISHED,
                LocalDateTime.of(2026, 12, 5, 1, 0),
                LocalDateTime.of(2026, 12, 5, 4, 30),
                PageRequest.of(0, 5));

        DocumentRankingResponseDto customCrossDay = service.getRankingsForDateTimes(
                DocumentRankingType.RATINGS,
                LocalDateTime.of(2026, 12, 4, 20, 0),
                LocalDateTime.of(2026, 12, 5, 9, 0),
                5, 3, null);
        assertEquals("20:00 04/12/2026 – 09:00 05/12/2026", customCrossDay.periodLabel());

        assertThrows(IllegalArgumentException.class, () -> service.getRankingsForDateTimes(
                DocumentRankingType.VIEWS,
                LocalDateTime.of(2026, 12, 5, 11, 0),
                LocalDateTime.of(2026, 12, 5, 11, 0),
                5, null, null));
        assertThrows(IllegalArgumentException.class, () -> service.getRankingsForDateTimes(
                DocumentRankingType.VIEWS,
                LocalDateTime.of(2026, 12, 5, 12, 0),
                LocalDateTime.of(2026, 12, 5, 11, 0),
                5, null, null));
    }
}
