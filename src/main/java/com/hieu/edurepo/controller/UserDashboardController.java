package com.hieu.edurepo.controller;

import com.hieu.edurepo.dto.UserDashboardMetricsDto;
import com.hieu.edurepo.dto.UserDashboardMetricsDto.ActivityPoint;
import com.hieu.edurepo.dto.UserDashboardMetricsDto.CategoryCount;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentDownloadHistory;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.DocumentCollectionRepository;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.LibraryService;
import com.hieu.edurepo.service.UserActivityService;
import com.hieu.edurepo.service.UserService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bộ điều hướng Bảng điều khiển cá nhân của người dùng (User Dashboard).
 * Hiển thị KPI học tập cá nhân, biểu đồ xu hướng 7 ngày và hoạt động gần đây.
 */
@Controller
@RequestMapping("/user/dashboard")
public class UserDashboardController {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DAY_LABEL_FMT = DateTimeFormatter.ofPattern("dd/MM");
    private static final Set<RankingPeriod> SUPPORTED_PERIODS = Set.of(
            RankingPeriod.ALL, RankingPeriod.DAY, RankingPeriod.WEEK, RankingPeriod.MONTH, RankingPeriod.YEAR
    );

    private final UserActivityService userActivityService;
    private final LibraryService libraryService;
    private final UserService userService;
    private final DocumentViewEventRepository viewEventRepository;
    private final DocumentDownloadEventRepository downloadEventRepository;
    private final BookmarkRepository bookmarkRepository;
    private final DocumentCollectionRepository collectionRepository;
    private final DocumentReviewRepository reviewRepository;
    private final Clock clock;
    private final ZoneId appZoneId;

    @Autowired
    public UserDashboardController(
            UserActivityService userActivityService,
            LibraryService libraryService,
            UserService userService,
            DocumentViewEventRepository viewEventRepository,
            DocumentDownloadEventRepository downloadEventRepository,
            BookmarkRepository bookmarkRepository,
            DocumentCollectionRepository collectionRepository,
            DocumentReviewRepository reviewRepository,
            Clock clock,
            @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String appTimeZone) {
        this.userActivityService = Objects.requireNonNull(userActivityService);
        this.libraryService = Objects.requireNonNull(libraryService);
        this.userService = Objects.requireNonNull(userService);
        this.viewEventRepository = Objects.requireNonNull(viewEventRepository);
        this.downloadEventRepository = Objects.requireNonNull(downloadEventRepository);
        this.bookmarkRepository = Objects.requireNonNull(bookmarkRepository);
        this.collectionRepository = Objects.requireNonNull(collectionRepository);
        this.reviewRepository = Objects.requireNonNull(reviewRepository);
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.appZoneId = ZoneId.of(appTimeZone == null || appTimeZone.isBlank() ? "Asia/Ho_Chi_Minh" : appTimeZone.trim());
    }

    @GetMapping
    @Transactional(readOnly = true)
    public String dashboard(@AuthenticationPrincipal CustomUserPrincipal principal,
                            @RequestParam(name = "period", required = false) String periodParam,
                            Model model) {
        Long userId = requireUserId(principal);
        User user = userService.findById(userId);
        RankingPeriod period = parsePeriodOrDefault(periodParam);
        UserDashboardMetricsDto metrics = buildMetrics(userId, period);

        String displayName = user.getFullName() != null && !user.getFullName().isBlank()
                ? user.getFullName().strip()
                : user.getEmail();

        List<DocumentViewHistory> recentlyViewed = userActivityService.recentlyViewedPreview(userId);
        List<DocumentDownloadHistory> recentDownloads = userActivityService.downloadHistoryPreview(userId);
        List<Bookmark> recentBookmarks = libraryService.bookmarks(userId).stream().limit(5).toList();
        List<DocumentReview> recentReviews = userActivityService.reviews(userId).stream().limit(5).toList();

        model.addAttribute("displayName", displayName);
        model.addAttribute("metrics", metrics);
        model.addAttribute("metricsPeriod", metrics.period());
        model.addAttribute("recentlyViewed", recentlyViewed);
        model.addAttribute("recentDownloads", recentDownloads);
        model.addAttribute("recentBookmarks", recentBookmarks);
        model.addAttribute("recentReviews", recentReviews);
        model.addAttribute("currentDateTime", ZonedDateTime.now(clock).withZoneSameInstant(appZoneId).toLocalDateTime());
        model.addAttribute("currentDateTimeText",
                ZonedDateTime.now(clock).withZoneSameInstant(appZoneId).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
        return "user/dashboard";
    }

    @GetMapping(value = "/metrics", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    @Transactional(readOnly = true)
    public ResponseEntity<UserDashboardMetricsDto> metrics(
            @AuthenticationPrincipal CustomUserPrincipal principal,
            @RequestParam(name = "period", required = false) String periodParam) {
        Long userId = requireUserId(principal);
        RankingPeriod period = parseStrictPeriod(periodParam);
        if (period == null) {
            return ResponseEntity.badRequest().cacheControl(CacheControl.noStore()).build();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(buildMetrics(userId, period));
    }

    private UserDashboardMetricsDto buildMetrics(Long userId, RankingPeriod period) {
        LocalDateTime[] range = resolveRange(period);
        LocalDateTime start = range[0];
        LocalDateTime end = range[1];

        long viewsCount = (start == null)
                ? viewEventRepository.countByUserId(userId)
                : viewEventRepository.countByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThan(userId, start, end);
        long downloadsCount = (start == null)
                ? downloadEventRepository.countByUserId(userId)
                : downloadEventRepository.countByUserIdAndOccurredAtGreaterThanEqualAndOccurredAtLessThan(userId, start, end);
        long bookmarksCount = (start == null)
                ? bookmarkRepository.countByUserId(userId)
                : bookmarkRepository.countByUserIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(userId, start, end);
        long collectionsCount = collectionRepository.countByOwnerId(userId);

        List<Object[]> reviewSummary = (start == null)
                ? reviewRepository.summarizeByUserId(userId)
                : reviewRepository.summarizeByUserIdInRange(userId, start, end);
        long reviewsCount = 0L;
        double averageRatingGiven = 0.0;
        if (reviewSummary != null && !reviewSummary.isEmpty() && reviewSummary.getFirst() != null) {
            Object[] row = reviewSummary.getFirst();
            reviewsCount = row[0] == null ? 0L : ((Number) row[0]).longValue();
            averageRatingGiven = row[1] == null ? 0.0 : ((Number) row[1]).doubleValue();
        }

        // 7-day trend (including today)
        LocalDate today = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId).toLocalDate();
        LocalDate trendStartDay = today.minusDays(6);
        LocalDateTime trendStart = trendStartDay.atStartOfDay();
        LocalDateTime trendEnd = today.plusDays(1).atStartOfDay();

        Map<LocalDate, Long> dailyViews = new LinkedHashMap<>();
        Map<LocalDate, Long> dailyDownloads = new LinkedHashMap<>();
        for (int i = 0; i < 7; i++) {
            LocalDate day = trendStartDay.plusDays(i);
            dailyViews.put(day, 0L);
            dailyDownloads.put(day, 0L);
        }
        for (LocalDateTime ts : viewEventRepository.findOccurredAtByUserIdBetween(userId, trendStart, trendEnd)) {
            if (ts != null) {
                LocalDate day = ts.toLocalDate();
                if (dailyViews.containsKey(day)) dailyViews.merge(day, 1L, Long::sum);
            }
        }
        for (LocalDateTime ts : downloadEventRepository.findOccurredAtByUserIdBetween(userId, trendStart, trendEnd)) {
            if (ts != null) {
                LocalDate day = ts.toLocalDate();
                if (dailyDownloads.containsKey(day)) dailyDownloads.merge(day, 1L, Long::sum);
            }
        }

        List<ActivityPoint> activityTrend = new ArrayList<>(7);
        long weeklyInteractions = 0L;
        for (int i = 0; i < 7; i++) {
            LocalDate day = trendStartDay.plusDays(i);
            long v = dailyViews.getOrDefault(day, 0L);
            long d = dailyDownloads.getOrDefault(day, 0L);
            weeklyInteractions += v + d;
            activityTrend.add(new ActivityPoint(day.format(DAY_LABEL_FMT), v, d));
        }

        // Top categories from user's viewed, downloaded, and bookmarked documents
        Map<String, Long> categoryCounts = new LinkedHashMap<>();
        for (DocumentViewHistory v : userActivityService.recentlyViewed(userId)) {
            incrementCategory(categoryCounts, v.getDocument(), Math.max(1L, v.getViewCount()));
        }
        for (DocumentDownloadHistory d : userActivityService.downloadHistory(userId)) {
            incrementCategory(categoryCounts, d.getDocument(), Math.max(1L, d.getDownloadCount()));
        }
        for (Bookmark b : libraryService.bookmarks(userId)) {
            incrementCategory(categoryCounts, b.getDocument(), 1L);
        }
        List<CategoryCount> topCategories = categoryCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(6)
                .map(e -> new CategoryCount(e.getKey(), e.getValue()))
                .toList();

        String periodLabel = periodLabel(period);
        String viewsSubtitle = period == RankingPeriod.ALL
                ? "Tổng lượt bạn đã mở tài liệu"
                : "Lượt mở tài liệu · " + periodLabel.toLowerCase(Locale.ROOT);
        String downloadsSubtitle = period == RankingPeriod.ALL
                ? "Tổng lượt bạn đã tải xuống"
                : "Lượt tải xuống · " + periodLabel.toLowerCase(Locale.ROOT);
        String reviewsSubtitle = reviewsCount > 0
                ? reviewsCount + " đánh giá đã gửi"
                : "Chưa gửi đánh giá nào";

        return new UserDashboardMetricsDto(
                period.name(),
                periodLabel,
                describeRange(period, start, end),
                viewsCount,
                viewsSubtitle,
                downloadsCount,
                downloadsSubtitle,
                bookmarksCount,
                collectionsCount,
                reviewsCount,
                averageRatingGiven,
                reviewsSubtitle,
                weeklyInteractions,
                activityTrend,
                topCategories
        );
    }

    private static void incrementCategory(Map<String, Long> counts, Document document, long weight) {
        if (document == null) return;
        String name = document.getCategory() != null && document.getCategory().getName() != null
                ? document.getCategory().getName()
                : "Chưa phân loại";
        counts.merge(name, weight, Long::sum);
    }

    private static Long requireUserId(CustomUserPrincipal principal) {
        if (principal == null || principal.getId() == null) {
            throw new org.springframework.security.access.AccessDeniedException("Vui lòng đăng nhập để xem bảng điều khiển.");
        }
        return principal.getId();
    }

    private static RankingPeriod parsePeriodOrDefault(String raw) {
        RankingPeriod strict = parseStrictPeriod(raw);
        return strict != null ? strict : RankingPeriod.ALL;
    }

    private static RankingPeriod parseStrictPeriod(String raw) {
        if (raw == null || raw.isBlank()) return RankingPeriod.ALL;
        try {
            RankingPeriod p = RankingPeriod.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            return SUPPORTED_PERIODS.contains(p) ? p : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private LocalDateTime[] resolveRange(RankingPeriod period) {
        if (period == RankingPeriod.ALL) return new LocalDateTime[]{null, null};
        LocalDate today = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId).toLocalDate();
        return switch (period) {
            case DAY -> new LocalDateTime[]{today.atStartOfDay(), today.plusDays(1).atStartOfDay()};
            case WEEK -> {
                LocalDate startDay = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                yield new LocalDateTime[]{startDay.atStartOfDay(), startDay.plusWeeks(1).atStartOfDay()};
            }
            case MONTH -> {
                LocalDate startDay = today.withDayOfMonth(1);
                yield new LocalDateTime[]{startDay.atStartOfDay(), startDay.plusMonths(1).atStartOfDay()};
            }
            case YEAR -> {
                LocalDate startDay = today.withDayOfYear(1);
                yield new LocalDateTime[]{startDay.atStartOfDay(), startDay.plusYears(1).atStartOfDay()};
            }
            default -> new LocalDateTime[]{null, null};
        };
    }

    private static String periodLabel(RankingPeriod period) {
        return switch (period) {
            case DAY -> "Hôm nay";
            case WEEK -> "Tuần này";
            case MONTH -> "Tháng này";
            case YEAR -> "Năm nay";
            default -> "Tất cả";
        };
    }

    private static String describeRange(RankingPeriod period, LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) return "Toàn bộ thời gian";
        LocalDate endInclusive = end.toLocalDate().minusDays(1);
        return switch (period) {
            case DAY -> "Hôm nay (" + start.toLocalDate().format(DATE_FMT) + ")";
            case WEEK -> "Tuần này (" + start.toLocalDate().format(DATE_FMT) + " – " + endInclusive.format(DATE_FMT) + ")";
            case MONTH -> "Tháng này (" + start.toLocalDate().format(DATE_FMT) + " – " + endInclusive.format(DATE_FMT) + ")";
            case YEAR -> "Năm nay (" + start.toLocalDate().format(DATE_FMT) + " – " + endInclusive.format(DATE_FMT) + ")";
            default -> "Toàn bộ thời gian";
        };
    }
}
