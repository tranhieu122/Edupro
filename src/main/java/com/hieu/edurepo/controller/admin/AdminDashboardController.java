package com.hieu.edurepo.controller.admin;

import com.hieu.edurepo.dto.AdminAttentionDocumentRow;
import com.hieu.edurepo.dto.AdminDashboardMetricsDto;
import com.hieu.edurepo.dto.AuditLogFilter;
import com.hieu.edurepo.dto.DocumentHandlerProjection;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.SubmitterRequestStatus;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.AuditLogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bộ điều hướng Bảng điều khiển tổng quan quản trị (Admin Dashboard Controller).
 * Hiển thị các chỉ số KPI: Tổng tài liệu, lượt tải, số thành viên, biểu đồ và các bảng điều hành.
 */
@Controller
@RequestMapping("/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminDashboardController {

    private static final int DASHBOARD_TABLE_LIMIT = 10;
    private static final int RECENT_DOCUMENTS_LIMIT = 8;
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DAY_MONTH_FORMATTER = DateTimeFormatter.ofPattern("dd/MM");
    private static final Set<RankingPeriod> SUPPORTED_KPI_PERIODS = Set.of(
            RankingPeriod.ALL,
            RankingPeriod.DAY,
            RankingPeriod.WEEK,
            RankingPeriod.MONTH,
            RankingPeriod.YEAR
    );
    private static final List<DocumentStatus> PENDING_REVIEW_STATUSES = List.of(
            DocumentStatus.SUBMITTED,
            DocumentStatus.RESUBMITTED,
            DocumentStatus.UNDER_REVIEW
    );
    private static final List<DocumentStatus> ATTENTION_DOCUMENT_STATUSES = List.of(
            DocumentStatus.REVISION_REQUIRED,
            DocumentStatus.REJECTED
    );
    private static final List<ReviewAction> ATTENTION_REVIEW_ACTIONS = List.of(
            ReviewAction.REVISION_REQUESTED,
            ReviewAction.REJECTED
    );

    private final DocumentRepository documentRepository;
    private final ApprovalHistoryRepository approvalHistoryRepository;
    private final UserRepository userRepository;
    private final SubmitterRequestRepository submitterRequestRepository;
    private final AuditLogService auditLogs;
    private final DocumentViewEventRepository viewEventRepository;
    private final DocumentDownloadEventRepository downloadEventRepository;
    private DocumentReviewRepository reviewRepository;
    private final Clock clock;
    private final ZoneId appZoneId;
    private final ZoneId storageZoneId;

    @Autowired(required = false)
    public void setReviewRepository(DocumentReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }

    public AdminDashboardController(DocumentRepository documentRepository,
                                    ApprovalHistoryRepository approvalHistoryRepository,
                                    UserRepository userRepository,
                                    SubmitterRequestRepository submitterRequestRepository,
                                    AuditLogService auditLogs) {
        this(documentRepository, approvalHistoryRepository, userRepository,
                submitterRequestRepository, auditLogs, null, null,
                Clock.systemUTC(), "Asia/Ho_Chi_Minh");
    }

    /**
     * Khởi tạo bộ điều phối bảng điều khiển quản trị với các kho dữ liệu và dịch vụ kiểm toán.
     *
     * @param documentRepository         kho dữ liệu tài liệu học liệu
     * @param approvalHistoryRepository  kho dữ liệu lịch sử kiểm duyệt tài liệu
     * @param userRepository             kho dữ liệu người dùng hệ thống
     * @param submitterRequestRepository kho dữ liệu yêu cầu quyền Submitter
     * @param auditLogs                  dịch vụ ghi nhận và tra cứu nhật ký kiểm toán hành vi
     * @param viewEventRepository        kho lưu sự kiện lượt xem theo thời gian
     * @param downloadEventRepository    kho lưu sự kiện lượt tải theo thời gian
     * @param clock                      đồng hồ hệ thống
     * @param appZone                    múi giờ nghiệp vụ (mặc định Asia/Ho_Chi_Minh)
     */
    @Autowired
    public AdminDashboardController(DocumentRepository documentRepository,
                                    ApprovalHistoryRepository approvalHistoryRepository,
                                    UserRepository userRepository,
                                    SubmitterRequestRepository submitterRequestRepository,
                                    AuditLogService auditLogs,
                                    DocumentViewEventRepository viewEventRepository,
                                    DocumentDownloadEventRepository downloadEventRepository,
                                    Clock clock,
                                    @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String appZone) {
        this.documentRepository = documentRepository;
        this.approvalHistoryRepository = approvalHistoryRepository;
        this.userRepository = userRepository;
        this.submitterRequestRepository = submitterRequestRepository;
        this.auditLogs = auditLogs;
        this.viewEventRepository = viewEventRepository;
        this.downloadEventRepository = downloadEventRepository;
        this.clock = Objects.requireNonNullElseGet(clock, Clock::systemUTC);
        this.appZoneId = ZoneId.of(appZone == null || appZone.isBlank() ? "Asia/Ho_Chi_Minh" : appZone);
        this.storageZoneId = ZoneId.systemDefault();
    }

    /** Dành cho các unit test gọi trực tiếp không truyền tham số period. */
    public String dashboard(Model model) {
        return dashboard("ALL", model);
    }

    /**
     * Tổng hợp và hiển thị toàn bộ số liệu thống kê quản trị (KPIs) và các bảng điều hành của hệ thống EduRepo.
     *
     * @param period khoảng thời gian lọc 7 thẻ KPI chính ({@code ALL, DAY, WEEK, MONTH, YEAR})
     * @param model  đối tượng truyền tải số liệu KPI và các bảng điều hành sang giao diện dashboard
     * @return tên mẫu giao diện tổng quan quản trị ("admin/dashboard")
     */
    @GetMapping("/dashboard")
    public String dashboard(@RequestParam(defaultValue = "ALL") String period, Model model) {
        long userCount = userRepository.count();
        long totalDocuments = documentRepository.count();
        long draftCount = documentRepository.countByStatus(DocumentStatus.DRAFT);
        long submittedCount = documentRepository.countByStatus(DocumentStatus.SUBMITTED);
        long resubmittedCount = documentRepository.countByStatus(DocumentStatus.RESUBMITTED);
        long underReviewCount = documentRepository.countByStatus(DocumentStatus.UNDER_REVIEW);
        long approvedCount = documentRepository.countByStatus(DocumentStatus.APPROVED);
        long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);
        long revisionCount = documentRepository.countByStatus(DocumentStatus.REVISION_REQUIRED);
        long rejectedCount = documentRepository.countByStatus(DocumentStatus.REJECTED);
        long archivedCount = documentRepository.countByStatus(DocumentStatus.ARCHIVED);
        long pendingCount = submittedCount + resubmittedCount + underReviewCount;
        long completedCount = approvedCount + publishedCount + rejectedCount + archivedCount;
        long totalViews = documentRepository.sumViewCount();
        long totalDownloads = documentRepository.sumDownloadCount();
        long pendingSubmitterCount = submitterRequestRepository.countByStatus(SubmitterRequestStatus.PENDING);

        PageRequest topTen = PageRequest.of(0, DASHBOARD_TABLE_LIMIT);
        var pendingReviewDocuments = documentRepository.findDashboardPendingDocuments(PENDING_REVIEW_STATUSES, topTen);
        var topDownloadedDocuments = documentRepository.findDashboardTopDownloadedDocuments(topTen);
        var attentionDocuments = loadAttentionDocuments(topTen);
        var recentAuditLogs = auditLogs.findRecentForDashboard(DASHBOARD_TABLE_LIMIT);
        var auditDashboard = auditLogs.dashboardSnapshot(new AuditLogFilter());
        var actionCounts = auditDashboard.topActionCounts();
        var recentDocuments = documentRepository.findDashboardRecentDocuments(PageRequest.of(0, RECENT_DOCUMENTS_LIMIT));

        RankingPeriod requestedPeriod = parseMetricsPeriodOrDefault(period);
        AdminDashboardMetricsDto kpiMetrics = requestedPeriod == RankingPeriod.ALL
                ? buildAllTimeMetrics(userCount, totalDocuments, pendingCount, publishedCount, rejectedCount, totalViews, totalDownloads, false)
                : computePeriodMetrics(requestedPeriod, false);

        model.addAttribute("userCount", userCount);
        model.addAttribute("documentCount", totalDocuments);
        model.addAttribute("pendingSubmitterCount", pendingSubmitterCount);
        model.addAttribute("draftCount", draftCount);
        model.addAttribute("pendingCount", pendingCount);
        model.addAttribute("publishedCount", publishedCount);
        model.addAttribute("approvedCount", approvedCount);
        model.addAttribute("revisionCount", revisionCount);
        model.addAttribute("rejectedCount", rejectedCount);
        model.addAttribute("publicationRate", percent(publishedCount, totalDocuments));
        model.addAttribute("reviewRate", reviewCompletionRate(completedCount, pendingCount + revisionCount));
        model.addAttribute("pendingRate", percent(pendingCount, totalDocuments));
        model.addAttribute("approvedRate", percent(approvedCount, totalDocuments));
        model.addAttribute("categoryCounts", documentRepository.countByCategory());
        model.addAttribute("facultyCounts", documentRepository.countByFaculty());
        model.addAttribute("totalViews", totalViews);
        model.addAttribute("totalDownloads", totalDownloads);

        model.addAttribute("metricsPeriod", kpiMetrics.period());
        model.addAttribute("metricsPeriodLabel", kpiMetrics.periodLabel());
        model.addAttribute("metricsRangeDescription", kpiMetrics.rangeDescription());
        model.addAttribute("metricsViewsSubtitle", kpiMetrics.viewsSubtitle());
        model.addAttribute("metricsDownloadsSubtitle", kpiMetrics.downloadsSubtitle());
        model.addAttribute("metricsReviewsSubtitle", kpiMetrics.reviewsSubtitle());
        model.addAttribute("kpiUserCount", kpiMetrics.userCount());
        model.addAttribute("kpiDocumentCount", kpiMetrics.documentCount());
        model.addAttribute("kpiPendingCount", kpiMetrics.pendingCount());
        model.addAttribute("kpiPublishedCount", kpiMetrics.publishedCount());
        model.addAttribute("kpiRejectedCount", kpiMetrics.rejectedCount());
        model.addAttribute("kpiTotalViews", kpiMetrics.totalViews());
        model.addAttribute("kpiTotalDownloads", kpiMetrics.totalDownloads());
        model.addAttribute("kpiTotalReviews", kpiMetrics.totalReviews());
        model.addAttribute("kpiAverageRating", kpiMetrics.averageRating());

        model.addAttribute("pendingReviewDocuments", pendingReviewDocuments);
        model.addAttribute("topDownloadedDocuments", topDownloadedDocuments);
        model.addAttribute("attentionDocuments", attentionDocuments);
        model.addAttribute("recentAuditLogs", recentAuditLogs);
        model.addAttribute("dashboard", auditDashboard);
        model.addAttribute("actionCounts", actionCounts);
        model.addAttribute("topAuditAction", actionCounts.stream()
                .filter(item -> !item.aggregate())
                .max(java.util.Comparator.comparingLong(com.hieu.edurepo.dto.AuditActionCount::count))
                .orElse(null));
        model.addAttribute("auditOutcome", new com.hieu.edurepo.dto.AuditOutcomeSummary(
                auditDashboard.success(), auditDashboard.failure()));
        model.addAttribute("auditChartTotal", auditDashboard.total());
        model.addAttribute("recentDocuments", recentDocuments);

        auditLogs.record(AuditAction.ADMIN_DASHBOARD_VIEWED,
                AuditTargetType.PAGE, null, "Dashboard quản trị",
                "Xem dashboard quản trị", AuditResult.SUCCESS);
        return "admin/dashboard";
    }

    /**
     * API JSON trả về 7 chỉ số KPI chính trên Admin Dashboard theo khoảng thời gian (Tất cả / Ngày / Tuần / Tháng / Năm).
     */
    @GetMapping(value = "/dashboard/metrics", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<AdminDashboardMetricsDto> dashboardMetrics(
            @RequestParam(defaultValue = "ALL") String period) {
        RankingPeriod parsed = RankingPeriod.parse(period);
        if (!SUPPORTED_KPI_PERIODS.contains(parsed)) {
            throw new IllegalArgumentException("Chỉ số tổng quan chỉ hỗ trợ lọc theo Tất cả, Ngày, Tuần, Tháng hoặc Năm.");
        }
        AdminDashboardMetricsDto dto = parsed == RankingPeriod.ALL
                ? buildAllTimeMetrics(
                        userRepository.count(),
                        documentRepository.count(),
                        documentRepository.countByStatusIn(PENDING_REVIEW_STATUSES),
                        documentRepository.countByStatus(DocumentStatus.PUBLISHED),
                        documentRepository.countByStatus(DocumentStatus.REJECTED),
                        documentRepository.sumViewCount(),
                        documentRepository.sumDownloadCount(),
                        true)
                : computePeriodMetrics(parsed, true);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(dto);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseBody
    public ResponseEntity<Map<String, Object>> handleInvalidMetricsPeriod(IllegalArgumentException exception) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("code", "INVALID_METRICS_PERIOD");
        body.put("message", exception.getMessage());
        return ResponseEntity.badRequest()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    private RankingPeriod parseMetricsPeriodOrDefault(String rawPeriod) {
        try {
            RankingPeriod parsed = RankingPeriod.parse(rawPeriod);
            return SUPPORTED_KPI_PERIODS.contains(parsed) ? parsed : RankingPeriod.ALL;
        } catch (IllegalArgumentException ignored) {
            return RankingPeriod.ALL;
        }
    }

    private AdminDashboardMetricsDto buildAllTimeMetrics(
            long userCount,
            long documentCount,
            long pendingCount,
            long publishedCount,
            long rejectedCount,
            long totalViews,
            long totalDownloads,
            boolean includeMonthlyTrend) {
        ReviewStats reviewStats = readReviewStats(null, null);
        return new AdminDashboardMetricsDto(
                RankingPeriod.ALL.name(),
                RankingPeriod.ALL.getLabel(),
                "Toàn bộ thời gian",
                "Tổng lượt truy cập học liệu",
                "Tổng lượt tải học liệu",
                reviewStats.count() > 0 ? reviewStats.count() + " lượt đánh giá" : "Chưa có đánh giá",
                userCount,
                documentCount,
                pendingCount,
                publishedCount,
                rejectedCount,
                totalViews,
                totalDownloads,
                reviewStats.count(),
                reviewStats.average(),
                includeMonthlyTrend ? buildSixMonthTrend() : List.of()
        );
    }

    private List<AdminDashboardMetricsDto.MonthlyTrendPoint> buildSixMonthTrend() {
        ZonedDateTime nowInAppZone = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        LocalDate currentMonthStart = nowInAppZone.toLocalDate().withDayOfMonth(1);
        LocalDate firstMonthStart = currentMonthStart.minusMonths(5);
        LocalDate nextMonthAfterCurrent = currentMonthStart.plusMonths(1);

        Map<java.time.YearMonth, Long> viewsByMonth = new HashMap<>();
        Map<java.time.YearMonth, Long> downloadsByMonth = new HashMap<>();
        if (appZoneId.equals(storageZoneId)) {
            LocalDateTime dbStart = firstMonthStart.atStartOfDay();
            LocalDateTime dbEnd = nextMonthAfterCurrent.atStartOfDay();
            if (viewEventRepository != null) {
                for (Object[] row : viewEventRepository.countMonthlyBetween(dbStart, dbEnd)) {
                    viewsByMonth.put(
                            java.time.YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue()),
                            ((Number) row[2]).longValue());
                }
            }
            if (downloadEventRepository != null) {
                for (Object[] row : downloadEventRepository.countMonthlyBetween(dbStart, dbEnd)) {
                    downloadsByMonth.put(
                            java.time.YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue()),
                            ((Number) row[2]).longValue());
                }
            }
        } else {
            for (int offset = 5; offset >= 0; offset--) {
                LocalDate monthStart = currentMonthStart.minusMonths(offset);
                LocalDateTime dbStart = LocalDateTime.ofInstant(monthStart.atStartOfDay(appZoneId).toInstant(), storageZoneId);
                LocalDateTime dbEnd = LocalDateTime.ofInstant(monthStart.plusMonths(1).atStartOfDay(appZoneId).toInstant(), storageZoneId);
                java.time.YearMonth ym = java.time.YearMonth.from(monthStart);
                if (viewEventRepository != null) {
                    viewsByMonth.put(ym, viewEventRepository.countByOccurredAtGreaterThanEqualAndOccurredAtLessThan(dbStart, dbEnd));
                }
                if (downloadEventRepository != null) {
                    downloadsByMonth.put(ym, downloadEventRepository.countByOccurredAtGreaterThanEqualAndOccurredAtLessThan(dbStart, dbEnd));
                }
            }
        }

        List<AdminDashboardMetricsDto.MonthlyTrendPoint> points = new java.util.ArrayList<>(6);
        for (int offset = 5; offset >= 0; offset--) {
            LocalDate monthStart = currentMonthStart.minusMonths(offset);
            java.time.YearMonth ym = java.time.YearMonth.from(monthStart);
            points.add(new AdminDashboardMetricsDto.MonthlyTrendPoint(
                    "Thg " + monthStart.getMonthValue(),
                    viewsByMonth.getOrDefault(ym, 0L),
                    downloadsByMonth.getOrDefault(ym, 0L)));
        }
        return points;
    }

    private AdminDashboardMetricsDto computePeriodMetrics(RankingPeriod period, boolean includeMonthlyTrend) {
        ZonedDateTime nowInAppZone = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        LocalDate today = nowInAppZone.toLocalDate();
        ZonedDateTime startZoned;
        ZonedDateTime endZoned;
        String rangeDescription;
        String viewsSubtitle;
        String downloadsSubtitle;

        switch (period) {
            case DAY -> {
                startZoned = today.atStartOfDay(appZoneId);
                endZoned = startZoned.plusDays(1);
                rangeDescription = "Hôm nay (" + DATE_FORMATTER.format(today) + ")";
                viewsSubtitle = "Lượt truy cập hôm nay";
                downloadsSubtitle = "Lượt tải hôm nay";
            }
            case WEEK -> {
                LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                LocalDate sunday = monday.plusDays(6);
                startZoned = monday.atStartOfDay(appZoneId);
                endZoned = startZoned.plusWeeks(1);
                rangeDescription = "Tuần này (" + DAY_MONTH_FORMATTER.format(monday) + " – " + DATE_FORMATTER.format(sunday) + ")";
                viewsSubtitle = "Lượt truy cập tuần này";
                downloadsSubtitle = "Lượt tải tuần này";
            }
            case MONTH -> {
                LocalDate firstDay = today.withDayOfMonth(1);
                startZoned = firstDay.atStartOfDay(appZoneId);
                endZoned = startZoned.plusMonths(1);
                rangeDescription = "Tháng " + today.getMonthValue() + "/" + today.getYear();
                viewsSubtitle = "Lượt truy cập tháng này";
                downloadsSubtitle = "Lượt tải tháng này";
            }
            case YEAR -> {
                LocalDate firstDayOfYear = today.withDayOfYear(1);
                startZoned = firstDayOfYear.atStartOfDay(appZoneId);
                endZoned = startZoned.plusYears(1);
                rangeDescription = "Năm " + today.getYear();
                viewsSubtitle = "Lượt truy cập năm nay";
                downloadsSubtitle = "Lượt tải năm nay";
            }
            default -> throw new IllegalArgumentException("Khoảng thời gian thống kê không hợp lệ: " + period);
        }

        LocalDateTime dbStart = LocalDateTime.ofInstant(startZoned.toInstant(), storageZoneId);
        LocalDateTime dbEnd = LocalDateTime.ofInstant(endZoned.toInstant(), storageZoneId);

        long periodUsers = userRepository.countPeriodUsers(dbStart, dbEnd);
        long periodDocuments = documentRepository.countByCreatedAtGreaterThanEqualAndCreatedAtLessThan(dbStart, dbEnd);
        long periodPending = documentRepository.countPendingInRange(PENDING_REVIEW_STATUSES, dbStart, dbEnd);
        long periodPublished = documentRepository.countPublishedInRange(DocumentStatus.PUBLISHED, dbStart, dbEnd);
        long periodRejected = documentRepository.countByStatusAndUpdatedAtRange(DocumentStatus.REJECTED, dbStart, dbEnd);
        long periodViews = viewEventRepository == null ? 0L
                : viewEventRepository.countByOccurredAtGreaterThanEqualAndOccurredAtLessThan(dbStart, dbEnd);
        long periodDownloads = downloadEventRepository == null ? 0L
                : downloadEventRepository.countByOccurredAtGreaterThanEqualAndOccurredAtLessThan(dbStart, dbEnd);
        ReviewStats reviewStats = readReviewStats(dbStart, dbEnd);

        return new AdminDashboardMetricsDto(
                period.name(),
                period.getLabel(),
                rangeDescription,
                viewsSubtitle,
                downloadsSubtitle,
                reviewStats.count() > 0 ? reviewStats.count() + " lượt đánh giá" : "Chưa có đánh giá",
                periodUsers,
                periodDocuments,
                periodPending,
                periodPublished,
                periodRejected,
                periodViews,
                periodDownloads,
                reviewStats.count(),
                reviewStats.average(),
                includeMonthlyTrend ? buildSixMonthTrend() : List.of()
        );
    }

    private ReviewStats readReviewStats(LocalDateTime start, LocalDateTime end) {
        if (reviewRepository == null) {
            return new ReviewStats(0L, 0.0);
        }
        List<Object[]> rows = (start == null || end == null)
                ? reviewRepository.summarizeAllVisible()
                : reviewRepository.summarizeVisibleInRange(start, end);
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return new ReviewStats(0L, 0.0);
        }
        Object[] row = rows.get(0);
        long count = row[0] == null ? 0L : ((Number) row[0]).longValue();
        double rawAvg = (count == 0L || row[1] == null) ? 0.0 : ((Number) row[1]).doubleValue();
        double roundedAvg = Math.round(rawAvg * 100.0) / 100.0;
        return new ReviewStats(count, roundedAvg);
    }

    private record ReviewStats(long count, double average) {
    }

    private List<AdminAttentionDocumentRow> loadAttentionDocuments(PageRequest topTen) {
        List<AdminAttentionDocumentRow> rows = documentRepository.findDashboardAttentionDocuments(
                ATTENTION_DOCUMENT_STATUSES, topTen);
        if (rows.isEmpty()) {
            return rows;
        }
        List<Long> documentIds = rows.stream().map(AdminAttentionDocumentRow::id).toList();
        Map<Long, String> handlersByDocumentId = new HashMap<>();
        for (DocumentHandlerProjection projection : approvalHistoryRepository.findLatestHandlersForDocuments(
                documentIds, ATTENTION_REVIEW_ACTIONS)) {
            handlersByDocumentId.putIfAbsent(projection.documentId(), projection.displayName());
        }
        return rows.stream()
                .map(row -> row.withHandlerName(handlersByDocumentId.get(row.id())))
                .toList();
    }

    /**
     * Tính toán phần trăm tỷ lệ giữa giá trị thành phần và tổng số lượng, làm tròn số nguyên.
     *
     * @param value giá trị thành phần
     * @param total tổng số lượng mẫu
     * @return phần trăm (0 đến 100)
     */
    private long percent(long value, long total) {
        return total == 0 ? 0 : Math.round(value * 100.0 / total);
    }

    /** Bản nháp chưa vào quy trình; chỉ hiển thị 100% khi không còn hồ sơ cần xử lý. */
    private long reviewCompletionRate(long completed, long outstanding) {
        long total = completed + outstanding;
        return total == 0 ? 0 : (long) Math.floor(completed * 100.0 / total);
    }
}
