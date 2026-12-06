package com.hieu.edurepo.config;

import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.service.DocumentRankingService;
import com.hieu.edurepo.service.SampleDataService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Trình khởi tạo dữ liệu tương tác mẫu (Sample Data Initializer).
 * <p>
 * Tự động chạy khi khởi động ứng dụng (Order 2): Nếu kho học liệu công khai chưa có số liệu thống kê
 * hoặc bảng xếp hạng theo kỳ hiện tại (Ngày / 7 ngày / 30 ngày / Tuần / Tháng / Quý / Năm) chưa có dữ liệu,
 * hệ thống tự động làm giàu dữ liệu demo để các biểu đồ xếp hạng và thẻ tài liệu hiển thị đầy đủ, trực quan.
 * Hỗ trợ cờ {@code app.seed.force-run=true} và {@code app.seed.exit-after-seed=true} cho tác vụ nạp dữ liệu một lần.
 * </p>
 */
@Component
@Order(2)
public class SampleDataInitializer implements CommandLineRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(SampleDataInitializer.class);

    private final SampleDataService sampleDataService;
    private final DocumentRankingService rankingService;
    private final DocumentRepository documentRepository;
    private final DocumentReviewRepository reviewRepository;
    private final ApplicationContext applicationContext;
    private final boolean seedEnabled;
    private final boolean forceRun;
    private final boolean exitAfterSeed;
    @Autowired(required = false)
    private Environment environment;

    public SampleDataInitializer(SampleDataService sampleDataService,
                                 DocumentRankingService rankingService,
                                 DocumentRepository documentRepository,
                                 DocumentReviewRepository reviewRepository,
                                 ApplicationContext applicationContext,
                                 @Value("${app.seed.sample-data:false}") boolean seedEnabled,
                                 @Value("${app.seed.force-run:false}") boolean forceRun,
                                 @Value("${app.seed.exit-after-seed:false}") boolean exitAfterSeed) {
        this.sampleDataService = sampleDataService;
        this.rankingService = rankingService;
        this.documentRepository = documentRepository;
        this.reviewRepository = reviewRepository;
        this.applicationContext = applicationContext;
        this.seedEnabled = seedEnabled;
        this.forceRun = forceRun;
        this.exitAfterSeed = exitAfterSeed;
    }

    @Override
    public void run(String... args) {
        if (isProductionProfile()) {
            if (seedEnabled || forceRun) {
                LOGGER.error("Từ chối khởi tạo dữ liệu mẫu trên môi trường Production (profile prod đang hoạt động).");
            } else {
                LOGGER.info("Môi trường Production: chức năng khởi tạo dữ liệu mẫu đã bị khóa vĩnh viễn.");
            }
            exitIfRequested(0);
            return;
        }
        if (!seedEnabled) {
            LOGGER.info("Khởi tạo dữ liệu mẫu bị tắt theo cấu hình (app.seed.sample-data=false).");
            exitIfRequested(0);
            return;
        }

        try {
            long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);
            if (publishedCount == 0) {
                LOGGER.info("Kho học liệu chưa có tài liệu PUBLISHED nào để tạo dữ liệu xếp hạng mẫu.");
                exitIfRequested(0);
                return;
            }

            long totalDownloads = documentRepository.sumDownloadCount();
            long totalReviews = reviewRepository.count();
            boolean missingPeriodRankings = isMissingCurrentPeriodRankings();

            if (forceRun || totalDownloads == 0 || totalReviews == 0 || missingPeriodRankings) {
                LOGGER.info("Đang nạp dữ liệu mẫu (forceRun={}, downloads={}, reviews={}, missingPeriodRankings={})...",
                        forceRun, totalDownloads, totalReviews, missingPeriodRankings);
                int count = sampleDataService.seedSampleDocuments(true);
                LOGGER.info("Đã làm giàu tương tác, bảng xếp hạng và dữ liệu nghiệp vụ cho {} tài liệu học liệu mẫu.", count);
            } else {
                LOGGER.info("Kho học liệu đã có đầy đủ dữ liệu thống kê và xếp hạng theo kỳ (downloads={}, reviews={}).",
                        totalDownloads, totalReviews);
            }
            exitIfRequested(0);
        } catch (Exception e) {
            LOGGER.warn("Không thể khởi tạo dữ liệu tương tác mẫu: {}", e.getMessage(), e);
            exitIfRequested(1);
        }
    }

    private boolean isProductionProfile() {
        Environment env = environment != null
                ? environment
                : (applicationContext != null ? applicationContext.getEnvironment() : null);
        return env != null && env.acceptsProfiles(Profiles.of("prod", "production"));
    }

    private void exitIfRequested(int exitCode) {
        if (exitAfterSeed) {
            int code = SpringApplication.exit(applicationContext, () -> exitCode);
            System.exit(code);
        }
    }

    private boolean isMissingCurrentPeriodRankings() {
        long publishedCount = documentRepository.countByStatus(DocumentStatus.PUBLISHED);
        int expectedDayRatings = (int) Math.min(20L, publishedCount);
        for (RankingPeriod period : List.of(
                RankingPeriod.DAY,
                RankingPeriod.LAST_7_DAYS,
                RankingPeriod.LAST_30_DAYS,
                RankingPeriod.WEEK,
                RankingPeriod.MONTH,
                RankingPeriod.QUARTER,
                RankingPeriod.YEAR)) {
            if (rankingService.getRankings(DocumentRankingType.VIEWS, period, 5, null, null).items().isEmpty()
                    || rankingService.getRankings(DocumentRankingType.DOWNLOADS, period, 5, null, null).items().isEmpty()
                    || rankingService.getRankings(DocumentRankingType.RATINGS, period, 5, null, null).items().isEmpty()) {
                return true;
            }
        }
        return rankingService.getRankings(DocumentRankingType.RATINGS, RankingPeriod.DAY, 20, 10, null).items().size() < expectedDayRatings
                || rankingService.getRankings(DocumentRankingType.RATINGS, RankingPeriod.YEAR, 5, 12, null).items().isEmpty()
                || rankingService.getDownloadComparison("MONTH", 5, null).items().isEmpty();
    }
}
