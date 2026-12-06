package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.DocumentEventRankingProjection;
import com.hieu.edurepo.dto.DocumentCountProjection;
import com.hieu.edurepo.dto.DocumentDownloadComparisonDto;
import com.hieu.edurepo.dto.DocumentRankingItemDto;
import com.hieu.edurepo.dto.DocumentRankingResponseDto;
import com.hieu.edurepo.dto.DocumentRatingRankingProjection;
import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.service.DocumentRankingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Triển khai nghiệp vụ thống kê và xếp hạng học liệu theo múi giờ {@code Asia/Ho_Chi_Minh}.
 */
@Service
@Transactional(readOnly = true)
public class DocumentRankingServiceImpl implements DocumentRankingService {

    private static final Set<Integer> ALLOWED_LIMITS = Set.of(5, 10, 15, 20);
    private static final int DEFAULT_LIMIT = 5;
    private static final int MAX_MIN_REVIEWS = 100;
    private static final DateTimeFormatter ISO_OFFSET_FORMATTER = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
    private static final DateTimeFormatter VN_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter VN_TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    private final DocumentViewEventRepository viewEventRepository;
    private final DocumentDownloadEventRepository downloadEventRepository;
    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final Clock clock;
    private final ZoneId appZoneId;
    private final ZoneId storageZoneId;
    private final int defaultMinReviews;

    @Autowired
    public DocumentRankingServiceImpl(
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            Clock clock,
            @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String appZone,
            @Value("${app.analytics.rating-min-reviews:10}") int defaultMinReviews) {
        this(viewEventRepository, downloadEventRepository, documentRepository, reviewRepository,
                clock, ZoneId.of(appZone), ZoneId.systemDefault(), defaultMinReviews);
    }

    public DocumentRankingServiceImpl(
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            DocumentRepository documentRepository,
            DocumentReviewRepository reviewRepository,
            Clock clock,
            ZoneId appZoneId,
            ZoneId storageZoneId,
            int defaultMinReviews) {
        this.viewEventRepository = Objects.requireNonNull(viewEventRepository);
        this.downloadEventRepository = Objects.requireNonNull(downloadEventRepository);
        this.documentRepository = Objects.requireNonNull(documentRepository);
        this.reviewRepository = Objects.requireNonNull(reviewRepository);
        this.clock = Objects.requireNonNull(clock);
        this.appZoneId = Objects.requireNonNull(appZoneId);
        this.storageZoneId = Objects.requireNonNull(storageZoneId);
        this.defaultMinReviews = Math.max(1, defaultMinReviews);
    }

    @Override
    public DocumentRankingResponseDto getRankings(
            DocumentRankingType type,
            RankingPeriod period,
            Integer limit,
            Integer minReviews,
            Authentication authentication) {
        if (type == null) {
            throw new IllegalArgumentException("Loại xếp hạng không được để trống.");
        }
        RankingPeriod effectivePeriod = period == null ? RankingPeriod.ALL : period;
        int effectiveLimit = validateLimit(limit);
        int effectiveMinReviews = validateMinReviews(minReviews);
        DocumentStatus accessibleStatus = resolveAccessibleStatus(authentication);

        ZonedDateTime nowInAppZone = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        TimeWindow window = resolveTimeWindow(effectivePeriod, nowInAppZone);
        return rank(type, effectivePeriod.name(), effectivePeriod.getLabel(), effectiveLimit,
                effectiveMinReviews, accessibleStatus, nowInAppZone, window);
    }

    @Override
    public DocumentRankingResponseDto getRankingsForDates(
            DocumentRankingType type, LocalDate fromDate, LocalDate toDate,
            Integer limit, Integer minReviews, Authentication authentication) {
        if (type == null) throw new IllegalArgumentException("Loại xếp hạng không được để trống.");
        if (fromDate == null || toDate == null || fromDate.isAfter(toDate))
            throw new IllegalArgumentException("Vui lòng chọn ngày bắt đầu và kết thúc hợp lệ.");
        if (fromDate.plusYears(10).isBefore(toDate))
            throw new IllegalArgumentException("Khoảng ngày không được dài quá 10 năm.");
        ZonedDateTime start = fromDate.atStartOfDay(appZoneId);
        ZonedDateTime end = toDate.plusDays(1).atStartOfDay(appZoneId);
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        TimeWindow window = new TimeWindow(start, end, toStorageTime(start), toStorageTime(end));
        return rank(type, "CUSTOM", "Từ " + fromDate.format(VN_DATE_FORMATTER) + " đến " + toDate.format(VN_DATE_FORMATTER),
                validateLimit(limit), validateMinReviews(minReviews),
                resolveAccessibleStatus(authentication), now, window);
    }

    @Override
    public DocumentRankingResponseDto getRankingsForDateTimes(
            DocumentRankingType type, LocalDateTime fromDateTime, LocalDateTime toDateTime,
            Integer limit, Integer minReviews, Authentication authentication) {
        if (type == null) throw new IllegalArgumentException("Loại xếp hạng không được để trống.");
        if (fromDateTime == null || toDateTime == null || !fromDateTime.isBefore(toDateTime))
            throw new IllegalArgumentException("Vui lòng chọn thời điểm bắt đầu nhỏ hơn thời điểm kết thúc.");
        if (fromDateTime.plusYears(10).isBefore(toDateTime))
            throw new IllegalArgumentException("Khoảng thời gian không được dài quá 10 năm.");
        ZonedDateTime start = fromDateTime.atZone(appZoneId);
        ZonedDateTime end = toDateTime.atZone(appZoneId);
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        TimeWindow window = new TimeWindow(start, end, toStorageTime(start), toStorageTime(end));
        String label = fromDateTime.toLocalDate().equals(toDateTime.toLocalDate())
                ? fromDateTime.toLocalDate().format(VN_DATE_FORMATTER) + " · "
                    + fromDateTime.toLocalTime().format(VN_TIME_FORMATTER) + " – "
                    + toDateTime.toLocalTime().format(VN_TIME_FORMATTER)
                : fromDateTime.toLocalTime().format(VN_TIME_FORMATTER) + " "
                    + fromDateTime.toLocalDate().format(VN_DATE_FORMATTER) + " – "
                    + toDateTime.toLocalTime().format(VN_TIME_FORMATTER) + " "
                    + toDateTime.toLocalDate().format(VN_DATE_FORMATTER);
        return rank(type, "CUSTOM", label,
                validateLimit(limit), validateMinReviews(minReviews),
                resolveAccessibleStatus(authentication), now, window);
    }

    private DocumentRankingResponseDto rank(DocumentRankingType type, String period, String periodLabel,
            int effectiveLimit, int effectiveMinReviews, DocumentStatus accessibleStatus,
            ZonedDateTime nowInAppZone, TimeWindow window) {
        PageRequest pageRequest = PageRequest.of(0, effectiveLimit);

        List<DocumentRankingItemDto> items = switch (type) {
            case VIEWS -> mapViewItems(queryTopViewed(accessibleStatus, window, pageRequest));
            case DOWNLOADS -> mapDownloadItems(queryTopDownloaded(accessibleStatus, window, pageRequest));
            case RATINGS -> mapRatingItems(queryTopRated(accessibleStatus, window, effectiveMinReviews, pageRequest));
        };

        return new DocumentRankingResponseDto(
                type.name(),
                period,
                periodLabel,
                effectiveLimit,
                effectiveMinReviews,
                appZoneId.getId(),
                window.startZoned() != null ? ISO_OFFSET_FORMATTER.format(window.startZoned()) : null,
                window.endZoned() != null ? ISO_OFFSET_FORMATTER.format(window.endZoned()) : null,
                ISO_OFFSET_FORMATTER.format(nowInAppZone),
                items
        );
    }

    @Override
    public DocumentDownloadComparisonDto getDownloadComparison(
            String period, Integer limit, Authentication authentication) {
        String comparisonPeriod = period == null ? "MONTH" : period.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("MONTH", "QUARTER", "YEAR").contains(comparisonPeriod)) {
            throw new IllegalArgumentException("Chỉ hỗ trợ so sánh theo tháng, quý hoặc năm.");
        }
        int effectiveLimit = validateLimit(limit);
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        LocalDate today = now.toLocalDate();
        ZonedDateTime currentStart = switch (comparisonPeriod) {
            case "MONTH" -> today.withDayOfMonth(1).atStartOfDay(appZoneId);
            case "QUARTER" -> today.withMonth(((today.getMonthValue() - 1) / 3) * 3 + 1)
                    .withDayOfMonth(1).atStartOfDay(appZoneId);
            default -> today.withDayOfYear(1).atStartOfDay(appZoneId);
        };
        ZonedDateTime currentEnd = switch (comparisonPeriod) {
            case "MONTH" -> currentStart.plusMonths(1);
            case "QUARTER" -> currentStart.plusMonths(3);
            default -> currentStart.plusYears(1);
        };
        ZonedDateTime previousStart = switch (comparisonPeriod) {
            case "MONTH" -> currentStart.minusMonths(1);
            case "QUARTER" -> currentStart.minusMonths(3);
            default -> currentStart.minusYears(1);
        };

        DocumentStatus status = resolveAccessibleStatus(authentication);
        TimeWindow currentWindow = new TimeWindow(currentStart, currentEnd,
                toStorageTime(currentStart), toStorageTime(currentEnd));
        List<DocumentEventRankingProjection> rows = queryTopDownloaded(
                status, currentWindow, PageRequest.of(0, effectiveLimit));
        if (rows.isEmpty()) {
            return new DocumentDownloadComparisonDto(comparisonPeriod,
                    comparisonLabel(comparisonPeriod, previousStart),
                    comparisonLabel(comparisonPeriod, currentStart), appZoneId.getId(), List.of());
        }
        List<Long> documentIds = rows.stream().map(DocumentEventRankingProjection::documentId).toList();
        Map<Long, Long> previousCounts = downloadEventRepository.countDownloadsForDocumentsInRange(
                        status, documentIds, toStorageTime(previousStart), toStorageTime(currentStart))
                .stream().collect(Collectors.toMap(DocumentCountProjection::documentId,
                        DocumentCountProjection::count));
        List<DocumentDownloadComparisonDto.Item> items = new ArrayList<>(rows.size());
        for (int index = 0; index < rows.size(); index++) {
            DocumentEventRankingProjection row = rows.get(index);
            items.add(new DocumentDownloadComparisonDto.Item(index + 1, row.documentId(),
                    row.title(), "/repository/" + row.documentId(),
                    previousCounts.getOrDefault(row.documentId(), 0L), row.eventCount()));
        }
        return new DocumentDownloadComparisonDto(comparisonPeriod,
                comparisonLabel(comparisonPeriod, previousStart),
                comparisonLabel(comparisonPeriod, currentStart), appZoneId.getId(), items);
    }

    private LocalDateTime toStorageTime(ZonedDateTime dateTime) {
        return LocalDateTime.ofInstant(dateTime.toInstant(), storageZoneId);
    }

    private String comparisonLabel(String period, ZonedDateTime start) {
        return switch (period) {
            case "MONTH" -> "Tháng " + start.getMonthValue() + "/" + start.getYear();
            case "QUARTER" -> "Quý " + (((start.getMonthValue() - 1) / 3) + 1) + "/" + start.getYear();
            default -> "Năm " + start.getYear();
        };
    }

    private int validateLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }
        if (!ALLOWED_LIMITS.contains(limit)) {
            throw new IllegalArgumentException("Số lượng kết quả chỉ hỗ trợ Top 5, Top 10, Top 15 hoặc Top 20.");
        }
        return limit;
    }

    private int validateMinReviews(Integer minReviews) {
        if (minReviews == null) {
            return defaultMinReviews;
        }
        if (minReviews < 1 || minReviews > MAX_MIN_REVIEWS) {
            throw new IllegalArgumentException("Ngưỡng lượt đánh giá tối thiểu phải từ 1 đến " + MAX_MIN_REVIEWS + ".");
        }
        return minReviews;
    }

    /**
     * Chỉ các học liệu ở trạng thái PUBLISHED mới được công bố trên kho và mở được tại /repository/{id}.
     * Mọi tài liệu nháp, đang chờ duyệt, yêu cầu sửa, từ chối hoặc lưu trữ đều bị loại trừ nghiêm ngặt.
     */
    private DocumentStatus resolveAccessibleStatus(Authentication authentication) {
        return DocumentStatus.PUBLISHED;
    }

    TimeWindow resolveTimeWindow(RankingPeriod period, ZonedDateTime nowInAppZone) {
        if (period == RankingPeriod.ALL) {
            return new TimeWindow(null, null, null, null);
        }
        LocalDate today = nowInAppZone.toLocalDate();
        ZonedDateTime startZoned;
        ZonedDateTime endZoned;
        switch (period) {
            case LAST_1_HOUR -> {
                endZoned = nowInAppZone;
                startZoned = nowInAppZone.minusHours(1);
            }
            case LAST_3_HOURS -> {
                endZoned = nowInAppZone;
                startZoned = nowInAppZone.minusHours(3);
            }
            case LAST_6_HOURS -> {
                endZoned = nowInAppZone;
                startZoned = nowInAppZone.minusHours(6);
            }
            case TODAY_MORNING -> {
                startZoned = today.atTime(6, 0).atZone(appZoneId);
                endZoned = today.atTime(12, 0).atZone(appZoneId);
            }
            case TODAY_AFTERNOON -> {
                startZoned = today.atTime(12, 0).atZone(appZoneId);
                endZoned = today.atTime(18, 0).atZone(appZoneId);
            }
            case TODAY_EVENING -> {
                startZoned = today.atTime(18, 0).atZone(appZoneId);
                endZoned = today.plusDays(1).atStartOfDay(appZoneId);
            }
            case DAY -> {
                startZoned = today.atStartOfDay(appZoneId);
                endZoned = startZoned.plusDays(1);
            }
            case LAST_7_DAYS -> {
                startZoned = today.minusDays(6).atStartOfDay(appZoneId);
                endZoned = today.plusDays(1).atStartOfDay(appZoneId);
            }
            case LAST_30_DAYS -> {
                startZoned = today.minusDays(29).atStartOfDay(appZoneId);
                endZoned = today.plusDays(1).atStartOfDay(appZoneId);
            }
            case WEEK -> {
                LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                startZoned = monday.atStartOfDay(appZoneId);
                endZoned = startZoned.plusWeeks(1);
            }
            case MONTH -> {
                LocalDate firstDayOfMonth = today.withDayOfMonth(1);
                startZoned = firstDayOfMonth.atStartOfDay(appZoneId);
                endZoned = startZoned.plusMonths(1);
            }
            case QUARTER -> {
                int firstMonth = ((today.getMonthValue() - 1) / 3) * 3 + 1;
                startZoned = today.withMonth(firstMonth).withDayOfMonth(1).atStartOfDay(appZoneId);
                endZoned = startZoned.plusMonths(3);
            }
            case YEAR -> {
                LocalDate firstDayOfYear = today.withDayOfYear(1);
                startZoned = firstDayOfYear.atStartOfDay(appZoneId);
                endZoned = startZoned.plusYears(1);
            }
            default -> throw new IllegalArgumentException("Khoảng thời gian không hợp lệ: " + period);
        }
        LocalDateTime dbStart = LocalDateTime.ofInstant(startZoned.toInstant(), storageZoneId);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(endZoned.toInstant(), storageZoneId);
        return new TimeWindow(startZoned, endZoned, dbStart, dbEnd);
    }

    private List<DocumentEventRankingProjection> queryTopViewed(
            DocumentStatus status, TimeWindow window, PageRequest pageRequest) {
        if (window.dbStart() == null) {
            return documentRepository.findTopViewedByCumulativeCount(status, pageRequest);
        }
        return viewEventRepository.findTopViewedInRange(status, window.dbStart(), window.dbEnd(), pageRequest);
    }

    private List<DocumentEventRankingProjection> queryTopDownloaded(
            DocumentStatus status, TimeWindow window, PageRequest pageRequest) {
        if (window.dbStart() == null) {
            return documentRepository.findTopDownloadedByCumulativeCount(status, pageRequest);
        }
        return downloadEventRepository.findTopDownloadedInRange(status, window.dbStart(), window.dbEnd(), pageRequest);
    }

    private List<DocumentRatingRankingProjection> queryTopRated(
            DocumentStatus status, TimeWindow window, int minReviews, PageRequest pageRequest) {
        if (window.dbStart() == null) {
            return reviewRepository.findTopRatedAllTime(status, minReviews, pageRequest);
        }
        return reviewRepository.findTopRatedInRange(
                status, window.dbStart(), window.dbEnd(), minReviews, pageRequest);
    }

    private List<DocumentRankingItemDto> mapViewItems(List<DocumentEventRankingProjection> rows) {
        List<DocumentRankingItemDto> result = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            DocumentEventRankingProjection row = rows.get(i);
            long count = row.eventCount();
            result.add(new DocumentRankingItemDto(
                    i + 1,
                    row.documentId(),
                    row.title(),
                    row.resolvedCategory(),
                    row.resolvedAuthor(),
                    "/repository/" + row.documentId(),
                    count,
                    count + " lượt xem",
                    count,
                    null,
                    null,
                    null
            ));
        }
        return result;
    }

    private List<DocumentRankingItemDto> mapDownloadItems(List<DocumentEventRankingProjection> rows) {
        List<DocumentRankingItemDto> result = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            DocumentEventRankingProjection row = rows.get(i);
            long count = row.eventCount();
            result.add(new DocumentRankingItemDto(
                    i + 1,
                    row.documentId(),
                    row.title(),
                    row.resolvedCategory(),
                    row.resolvedAuthor(),
                    "/repository/" + row.documentId(),
                    count,
                    count + " lượt tải",
                    null,
                    count,
                    null,
                    null
            ));
        }
        return result;
    }

    private List<DocumentRankingItemDto> mapRatingItems(List<DocumentRatingRankingProjection> rows) {
        List<DocumentRankingItemDto> result = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            DocumentRatingRankingProjection row = rows.get(i);
            double rawAvg = row.averageRating() == null ? 0.0 : row.averageRating();
            double clampedAvg = Math.max(0.0, Math.min(5.0, rawAvg));
            double roundedAvg = Math.round(clampedAvg * 100.0) / 100.0;
            String avgText = String.format(Locale.US, "%.2f", roundedAvg);
            long reviewCount = row.reviewCount();
            result.add(new DocumentRankingItemDto(
                    i + 1,
                    row.documentId(),
                    row.title(),
                    row.resolvedCategory(),
                    row.resolvedAuthor(),
                    "/repository/" + row.documentId(),
                    roundedAvg,
                    avgText + " / 5 (" + reviewCount + " đánh giá)",
                    null,
                    null,
                    roundedAvg,
                    reviewCount
            ));
        }
        return result;
    }

    record TimeWindow(
            ZonedDateTime startZoned,
            ZonedDateTime endZoned,
            LocalDateTime dbStart,
            LocalDateTime dbEnd
    ) {
    }
}
