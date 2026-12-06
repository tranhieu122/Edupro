package com.hieu.edurepo.controller;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentDownloadEvent;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.DocumentViewEvent;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentDownloadEventRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.DocumentViewEventRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(DocumentRankingIntegrationTest.FixedClockConfig.class)
@TestPropertySource(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "app.analytics.view-cooldown-seconds=300",
        "app.analytics.download-cooldown-seconds=60",
        "app.analytics.rating-min-reviews=3",
        "app.analytics.max-reviews-per-minute=4"
})
class DocumentRankingIntegrationTest {

    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock rankingTestClock() {
            // Thứ Năm 2026-12-03 16:00:00+07:00 (09:00:00Z):
            // DAY   = [2026-12-03, 2026-12-04)
            // WEEK  = [2026-11-30 (Thứ Hai), 2026-12-07)
            // MONTH = [2026-12-01, 2027-01-01)
            // YEAR  = [2026-01-01, 2027-01-01)
            return Clock.fixed(Instant.parse("2026-12-03T09:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Autowired MockMvc mockMvc;
    @Autowired DocumentRepository documentRepository;
    @Autowired DocumentViewEventRepository viewEventRepository;
    @Autowired DocumentDownloadEventRepository downloadEventRepository;
    @Autowired DocumentReviewRepository reviewRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired UserRepository userRepository;
    @Autowired RoleRepository roleRepository;
    @Autowired FileStorageService fileStorageService;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;

    @Test
    void customDatesCanCrossYearsAndQuarterUsesCurrentQuarter() throws Exception {
        User author = saveUser("range-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("Khoảng ngày");
        Document inside = saveDocument("Trong khoảng", DocumentStatus.PUBLISHED, author, category);
        Document outside = saveDocument("Ngoài khoảng", DocumentStatus.PUBLISHED, author, category);
        recordViewAt(inside, vnTime(2025, 12, 31, 23, 30), 2);
        recordViewAt(inside, vnTime(2026, 1, 1, 0, 30), 3);
        recordViewAt(outside, vnTime(2026, 1, 2, 0, 30), 4);
        recordViewAt(outside, vnTime(2026, 10, 1, 0, 30), 1);
        entityManager.flush();

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS").param("period", "CUSTOM")
                        .param("fromDate", "2025-12-31").param("toDate", "2026-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period", is("CUSTOM")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].documentId", is(inside.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(5)));
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS").param("period", "QUARTER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].documentId", is(outside.getId().intValue())));
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS").param("period", "CUSTOM")
                        .param("fromDate", "2026-01-02").param("toDate", "2026-01-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void downloadComparisonReturnsPreviousCountsForCurrentTopDocuments() throws Exception {
        User author = saveUser("compare-" + UUID.randomUUID() + "@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("So sánh lượt tải");
        Document first = saveDocument("Tài liệu dẫn đầu", DocumentStatus.PUBLISHED, author, category);
        Document second = saveDocument("Tài liệu mới", DocumentStatus.PUBLISHED, author, category);
        recordDownloadAt(first, vnTime(2026, 11, 15, 10, 0), 5);
        recordDownloadAt(first, vnTime(2026, 12, 2, 10, 0), 8);
        recordDownloadAt(second, vnTime(2026, 12, 2, 11, 0), 3);
        entityManager.flush();

        mockMvc.perform(get("/api/rankings/documents/download-comparison")
                        .param("period", "MONTH").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousLabel", is("Tháng 11/2026")))
                .andExpect(jsonPath("$.currentLabel", is("Tháng 12/2026")))
                .andExpect(jsonPath("$.items[0].documentId", is(first.getId().intValue())))
                .andExpect(jsonPath("$.items[0].previousCount", is(5)))
                .andExpect(jsonPath("$.items[0].currentCount", is(8)))
                .andExpect(jsonPath("$.items[1].previousCount", is(0)))
                .andExpect(jsonPath("$.items[1].currentCount", is(3)));
        mockMvc.perform(get("/api/rankings/documents/download-comparison")
                        .param("period", "INVALID"))
                .andExpect(status().isBadRequest());
    }

    @BeforeEach
    void clearRankingData() {
        viewEventRepository.deleteAll();
        downloadEventRepository.deleteAll();
        reviewRepository.deleteAll();
        entityManager.flush();
    }

    @Test
    @DisplayName("Kiểm tra chính xác cả 5 khoảng thời gian (Ngày, Tuần, Tháng, Năm, Tất cả) theo Asia/Ho_Chi_Minh và thứ tự giảm dần")
    void ranksViewsAndDownloadsAccuratelyAcrossAllFivePeriods() throws Exception {
        User author = saveUser("rank-author@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("Khoa học máy tính");

        Document docToday = saveDocument("Tài liệu Hôm nay", DocumentStatus.PUBLISHED, author, category);
        Document docMonth = saveDocument("Tài liệu Đầu tháng 12", DocumentStatus.PUBLISHED, author, category);
        Document docWeekNov = saveDocument("Tài liệu Thứ Hai 30/11", DocumentStatus.PUBLISHED, author, category);
        Document docEarlierYear = saveDocument("Tài liệu Tháng 05/2026", DocumentStatus.PUBLISHED, author, category);
        Document docLastYear = saveDocument("Tài liệu Năm 2025", DocumentStatus.PUBLISHED, author, category);

        // Ghi sự kiện lượt xem ở từng mốc thời gian khác nhau (giờ Việt Nam)
        recordViewAt(docToday, vnTime(2026, 12, 3, 10, 0), 3);
        recordViewAt(docMonth, vnTime(2026, 12, 2, 11, 0), 5);
        recordViewAt(docWeekNov, vnTime(2026, 11, 30, 14, 0), 7);
        recordViewAt(docEarlierYear, vnTime(2026, 5, 20, 9, 0), 9);
        recordViewAt(docLastYear, vnTime(2025, 6, 15, 8, 0), 12);

        // Ghi sự kiện lượt tải ở từng mốc
        recordDownloadAt(docToday, vnTime(2026, 12, 3, 12, 0), 2);
        recordDownloadAt(docMonth, vnTime(2026, 12, 1, 9, 30), 4);
        recordDownloadAt(docLastYear, vnTime(2025, 8, 10, 15, 0), 10);
        entityManager.flush();

        // 1. DAY (03/12/2026): chỉ có docToday (3 lượt xem)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "DAY")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.timezone", is("Asia/Ho_Chi_Minh")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].documentId", is(docToday.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(3)));

        // 2. WEEK (từ Thứ Hai 30/11/2026): docWeekNov (7) > docMonth (5) > docToday (3)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "WEEK")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].documentId", is(docWeekNov.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(7)))
                .andExpect(jsonPath("$.items[1].documentId", is(docMonth.getId().intValue())))
                .andExpect(jsonPath("$.items[2].documentId", is(docToday.getId().intValue())));

        // 3. MONTH (Tháng 12/2026): loại trừ 30/11, chỉ còn docMonth (5) > docToday (3)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "MONTH")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].documentId", is(docMonth.getId().intValue())))
                .andExpect(jsonPath("$.items[1].documentId", is(docToday.getId().intValue())));

        // 4. YEAR (Năm 2026): docEarlierYear (9) > docWeekNov (7) > docMonth (5) > docToday (3)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "YEAR")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(4)))
                .andExpect(jsonPath("$.items[0].documentId", is(docEarlierYear.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(9)));

        // 5. ALL: docLastYear (12) đứng #1
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "ALL")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].documentId", is(docLastYear.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(12)));

        // Kiểm tra DOWNLOADS cho MONTH vs ALL
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "DOWNLOADS")
                        .param("period", "MONTH")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].documentId", is(docMonth.getId().intValue())))
                .andExpect(jsonPath("$.items[0].downloadCount", is(4)))
                .andExpect(jsonPath("$.items[1].documentId", is(docToday.getId().intValue())))
                .andExpect(jsonPath("$.items[1].downloadCount", is(2)));

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "DOWNLOADS")
                        .param("period", "ALL")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].documentId", is(docLastYear.getId().intValue())))
                .andExpect(jsonPath("$.items[0].downloadCount", is(10)));
    }

    @Test
    @DisplayName("Tất cả hiển thị bộ đếm lịch sử trước khi có bảng sự kiện; bộ lọc kỳ không suy diễn thời gian cũ")
    void allTimeIncludesLegacyCountersWithoutInventingDatedEvents() throws Exception {
        User author = saveUser("legacy-rank-author@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("Học liệu cũ");
        Document legacy = saveDocument("Tài liệu có lượt tương tác cũ", DocumentStatus.PUBLISHED, author, category);
        legacy.setViewCount(42);
        legacy.setDownloadCount(7);
        documentRepository.saveAndFlush(legacy);

        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("period", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].documentId", is(legacy.getId().intValue())))
                .andExpect(jsonPath("$.items[0].viewCount", is(42)));
        mockMvc.perform(get("/api/rankings/documents").param("type", "DOWNLOADS").param("period", "ALL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].documentId", is(legacy.getId().intValue())))
                .andExpect(jsonPath("$.items[0].downloadCount", is(7)));
        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("period", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));
    }

    @Test
    @DisplayName("Biểu đồ tải Tất cả và bảng dashboard cùng ưu tiên lượt xem khi lượt tải bằng nhau")
    void allTimeDownloadRankingMatchesDashboardTieBreak() throws Exception {
        User author = saveUser("download-tie-author@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("Học liệu đồng lượt tải");

        Document olderHigherViews = saveDocument("Cũ hơn, nhiều lượt xem", DocumentStatus.PUBLISHED, author, category);
        olderHigherViews.setDownloadCount(207);
        olderHigherViews.setViewCount(500);
        olderHigherViews.setPublishedAt(LocalDateTime.of(2026, 1, 1, 9, 0));

        Document newerLowerViews = saveDocument("Mới hơn, ít lượt xem", DocumentStatus.PUBLISHED, author, category);
        newerLowerViews.setDownloadCount(207);
        newerLowerViews.setViewCount(100);
        newerLowerViews.setPublishedAt(LocalDateTime.of(2026, 11, 1, 9, 0));
        documentRepository.saveAndFlush(olderHigherViews);
        documentRepository.saveAndFlush(newerLowerViews);

        assertEquals(olderHigherViews.getId(), documentRepository
                .findDashboardTopDownloadedDocuments(org.springframework.data.domain.PageRequest.of(0, 5))
                .get(0).id());
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "DOWNLOADS")
                        .param("period", "ALL")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].documentId", is(olderHigherViews.getId().intValue())))
                .andExpect(jsonPath("$.items[1].documentId", is(newerLowerViews.getId().intValue())));
    }

    @Test
    @DisplayName("Biểu đồ đánh giá áp ngưỡng mặc định 3 đánh giá, hỗ trợ tùy chỉnh ngưỡng, loại trừ đánh giá ẩn và ưu tiên nhiều đánh giá khi bằng điểm")
    void ranksHighestRatedDocumentsWithConfigurableMinReviewsAndExcludesHiddenReviews() throws Exception {
        User author = saveUser("rating-author@example.test", RoleName.SUBMITTER);
        Category category = saveCategory("Trí tuệ nhân tạo");

        Document docTwoPerfect = saveDocument("Chỉ có 2 đánh giá 5 sao", DocumentStatus.PUBLISHED, author, category);
        Document docFourReviewsHigh = saveDocument("4 đánh giá trung bình 4.75", DocumentStatus.PUBLISHED, author, category);
        Document docThreeReviewsHigh = saveDocument("3 đánh giá trung bình 4.67", DocumentStatus.PUBLISHED, author, category);
        Document docTiedMoreReviews = saveDocument("5 đánh giá 4.67", DocumentStatus.PUBLISHED, author, category);
        Document docWithHiddenFifth = saveDocument("Có 3 đánh giá nhưng 1 bị ẩn", DocumentStatus.PUBLISHED, author, category);

        User[] readers = new User[6];
        for (int i = 0; i < readers.length; i++) {
            readers[i] = saveUser("r-user-" + i + "@example.test", RoleName.USER);
        }

        // docTwoPerfect: 2 lượt 5 sao -> bị loại khi minReviews=3 mặc định
        saveReviewAt(docTwoPerfect, readers[0], 5, false, vnTime(2026, 12, 3, 9, 0));
        saveReviewAt(docTwoPerfect, readers[1], 5, false, vnTime(2026, 12, 3, 9, 5));

        // docFourReviewsHigh: 5, 5, 5, 4 -> avg = 4.75 (4 đánh giá)
        saveReviewAt(docFourReviewsHigh, readers[0], 5, false, vnTime(2026, 12, 3, 10, 0));
        saveReviewAt(docFourReviewsHigh, readers[1], 5, false, vnTime(2026, 12, 3, 10, 1));
        saveReviewAt(docFourReviewsHigh, readers[2], 5, false, vnTime(2026, 12, 3, 10, 2));
        saveReviewAt(docFourReviewsHigh, readers[3], 4, false, vnTime(2026, 12, 3, 10, 3));

        // docThreeReviewsHigh: 5, 5, 4 -> avg = 4.666... (3 đánh giá)
        saveReviewAt(docThreeReviewsHigh, readers[0], 5, false, vnTime(2026, 12, 2, 10, 0));
        saveReviewAt(docThreeReviewsHigh, readers[1], 5, false, vnTime(2026, 12, 2, 10, 1));
        saveReviewAt(docThreeReviewsHigh, readers[2], 4, false, vnTime(2026, 12, 2, 10, 2));

        // docTiedMoreReviews: 5, 5, 5, 5, 4, 4 -> 6 đánh giá avg = 4.666... (nhiều đánh giá hơn docThreeReviewsHigh)
        int[] ratings6 = {5, 5, 5, 5, 4, 4};
        for (int i = 0; i < 6; i++) {
            saveReviewAt(docTiedMoreReviews, readers[i], ratings6[i], false, vnTime(2026, 12, 2, 11, i));
        }

        // docWithHiddenFifth: 2 hiển thị + 1 hidden -> chỉ tính 2 lượt hiển thị -> bị loại ở minReviews=3
        saveReviewAt(docWithHiddenFifth, readers[0], 5, false, vnTime(2026, 12, 3, 8, 0));
        saveReviewAt(docWithHiddenFifth, readers[1], 5, false, vnTime(2026, 12, 3, 8, 1));
        saveReviewAt(docWithHiddenFifth, readers[2], 5, true, vnTime(2026, 12, 3, 8, 2));
        entityManager.flush();

        // Mặc định minReviews = 3: kết quả xếp hạng: docFourReviewsHigh (4.75) -> docTiedMoreReviews (4.67, 6 lượt) -> docThreeReviewsHigh (4.67, 3 lượt)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "RATINGS")
                        .param("period", "MONTH"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minReviews", is(3)))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.items[0].documentId", is(docFourReviewsHigh.getId().intValue())))
                .andExpect(jsonPath("$.items[0].averageRating", is(4.75)))
                .andExpect(jsonPath("$.items[0].reviewCount", is(4)))
                .andExpect(jsonPath("$.items[1].documentId", is(docTiedMoreReviews.getId().intValue())))
                .andExpect(jsonPath("$.items[1].reviewCount", is(6)))
                .andExpect(jsonPath("$.items[2].documentId", is(docThreeReviewsHigh.getId().intValue())))
                .andExpect(jsonPath("$.items[2].reviewCount", is(3)));

        // Hạ ngưỡng minReviews = 2: docTwoPerfect (5.00, 2 lượt) được đưa vào #1 (cùng docWithHiddenFifth cũng có 2 lượt hiển thị 5.0)
        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "RATINGS")
                        .param("period", "MONTH")
                        .param("minReviews", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minReviews", is(2)))
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].averageRating", is(5.0)));
    }

    @Test
    @DisplayName("Tuyệt đối không thống kê tài liệu chưa công bố hoặc tài liệu đã bị ẩn khỏi kho công khai")
    void excludesUnpublishedAndHiddenDocumentsFromAllCharts() throws Exception {
        User admin = saveUser("hide-rank-admin@example.test", RoleName.ADMIN);
        Category category = saveCategory("An toàn thông tin");

        Document draftDoc = saveDocument("Bản nháp có lượt xem cũ", DocumentStatus.DRAFT, admin, category);
        Document pendingDoc = saveDocument("Đang chờ duyệt", DocumentStatus.SUBMITTED, admin, category);
        Document approvedNotPublished = saveDocument("Đã duyệt chưa công bố", DocumentStatus.APPROVED, admin, category);
        Document publishedThenHidden = saveDocument("Từng công bố rồi tạm ẩn", DocumentStatus.PUBLISHED, admin, category);
        Document activePublished = saveDocument("Tài liệu đang công khai", DocumentStatus.PUBLISHED, admin, category);

        LocalDateTime t = vnTime(2026, 12, 3, 10, 0);
        recordViewAt(draftDoc, t, 50);
        recordViewAt(pendingDoc, t, 40);
        recordViewAt(approvedNotPublished, t, 30);
        recordViewAt(publishedThenHidden, t, 20);
        recordViewAt(activePublished, t, 5);

        recordDownloadAt(publishedThenHidden, t, 15);
        recordDownloadAt(activePublished, t, 3);

        User r1 = saveUser("u-sec-1@example.test", RoleName.USER);
        User r2 = saveUser("u-sec-2@example.test", RoleName.USER);
        User r3 = saveUser("u-sec-3@example.test", RoleName.USER);
        for (User r : new User[]{r1, r2, r3}) {
            saveReviewAt(publishedThenHidden, r, 5, false, t);
            saveReviewAt(activePublished, r, 4, false, t);
        }
        entityManager.flush();

        // Admin tạm ẩn tài liệu publishedThenHidden -> chuyển sang UNDER_REVIEW
        mockMvc.perform(post("/documents/{id}/hide-for-review", publishedThenHidden.getId())
                        .with(user(CustomUserPrincipal.from(admin))).with(csrf()))
                .andExpect(status().is3xxRedirection());
        entityManager.flush();

        for (String type : new String[]{"VIEWS", "DOWNLOADS", "RATINGS"}) {
            mockMvc.perform(get("/api/rankings/documents")
                            .param("type", type)
                            .param("period", "ALL"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(1)))
                    .andExpect(jsonPath("$.items[0].documentId", is(activePublished.getId().intValue())));
        }
    }

    @Test
    @DisplayName("Luồng thực tế xem, tải và đánh giá chống spam chính xác và không tính tệp tải lỗi")
    void endToEndViewDownloadAndReviewEndpointsEnforceAntiSpam() throws Exception {
        User submitter = saveUser("e2e-sub@example.test", RoleName.SUBMITTER);
        User reader = saveUser("e2e-reader@example.test", RoleName.USER);
        Category category = saveCategory("Kỹ thuật phần mềm");

        String storedFile = fileStorageService.store(new MockMultipartFile(
                "file", "clean-code.pdf", "application/pdf", "%PDF-1.4 sample content".getBytes(StandardCharsets.UTF_8)));

        Document validDoc = saveDocument("Giáo trình Clean Code", DocumentStatus.PUBLISHED, submitter, category);
        validDoc.setFilePath(storedFile);
        validDoc.setFileName("clean-code.pdf");
        validDoc = documentRepository.saveAndFlush(validDoc);

        Document brokenDoc = saveDocument("Tài liệu mất tệp", DocumentStatus.PUBLISHED, submitter, category);
        brokenDoc.setFilePath("missing-" + UUID.randomUUID() + ".pdf");
        brokenDoc = documentRepository.saveAndFlush(brokenDoc);

        // 1. Mở trang chi tiết 3 lần liên tiếp cùng tài khoản -> chỉ tính 1 lượt xem
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/repository/{id}", validDoc.getId())
                            .with(user(CustomUserPrincipal.from(reader))))
                    .andExpect(status().isOk());
        }
        // Khách vãng lai gửi prefetch -> 0 lượt xem mới; khách thật -> +1 lượt xem (tổng = 2)
        mockMvc.perform(get("/repository/{id}", validDoc.getId())
                        .header("Sec-Purpose", "prefetch")
                        .header("User-Agent", "TestBrowser/1.0"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/repository/{id}", validDoc.getId())
                        .header("User-Agent", "TestBrowser/1.0"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/repository/{id}", validDoc.getId())
                        .header("User-Agent", "TestBrowser/1.0"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("period", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].viewCount", is(2)));

        // 2. Tải tệp bị mất trả về 404 và không được ghi nhận lượt tải; tải tệp hợp lệ 3 lần liên tiếp chỉ tính 1 lần
        mockMvc.perform(get("/download/{id}", brokenDoc.getId())).andExpect(status().isNotFound());
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(get("/download/{id}", validDoc.getId())
                            .with(user(CustomUserPrincipal.from(reader))))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(get("/api/rankings/documents").param("type", "DOWNLOADS").param("period", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].documentId", is(validDoc.getId().intValue())))
                .andExpect(jsonPath("$.items[0].downloadCount", is(1)));

        // 3. Chống spam gửi đánh giá hàng loạt quá ngưỡng max-reviews-per-minute=4
        for (int i = 0; i < 5; i++) {
            Document d = saveDocument("Burst Review Doc " + i, DocumentStatus.PUBLISHED, submitter, category);
            var req = post("/document-reviews/{id}", d.getId())
                    .param("rating", "5")
                    .with(user(CustomUserPrincipal.from(reader)))
                    .with(csrf());
            mockMvc.perform(req).andExpect(status().is3xxRedirection());
        }
        assertEquals(4L, reviewRepository.countByUserIdAndCreatedAtGreaterThanEqual(
                reader.getId(), vnTime(2026, 12, 3, 15, 59)));
    }

    @Test
    @DisplayName("Kiểm tra Top 5/10/15/20, dữ liệu trống, mã lỗi 400 JSON, render dashboard và không phát sinh N+1 query")
    void supportsTopLimitsEmptyStateValidationErrorsUiRenderingAndZeroNPlusOneQueries() throws Exception {
        // 1. Trạng thái dữ liệu trống trả về mảng rỗng an toàn
        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("period", "DAY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(0)));

        // 2. Lỗi tham số trả về HTTP 400 JSON chuẩn (không trả trang HTML 500)
        mockMvc.perform(get("/api/rankings/documents").param("type", "UNKNOWN"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code", is("INVALID_RANKING_FILTER")));

        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("period", "INVALID"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_RANKING_FILTER")));

        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("limit", "7"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_RANKING_FILTER")));

        mockMvc.perform(get("/api/rankings/documents").param("type", "RATINGS").param("minReviews", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_RANKING_FILTER")));

        mockMvc.perform(get("/api/rankings/documents").param("type", "VIEWS").param("limit", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_RANKING_FILTER")));

        // 3. Tạo 15 tài liệu có lượt xem để kiểm tra Top 5, Top 10, Top 20 và kiểm chứng không có N+1 query
        User author = saveUser("perf-rank-author@example.test", RoleName.SUBMITTER);
        for (int i = 1; i <= 15; i++) {
            Category cat = saveCategory("Danh mục " + i);
            Document doc = saveDocument("Học liệu xếp hạng #" + i, DocumentStatus.PUBLISHED, author, cat);
            recordViewAt(doc, vnTime(2026, 12, 3, 10, 0), i);
        }
        entityManager.flush();
        entityManager.clear();

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "DAY")
                        .param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(5)))
                .andExpect(jsonPath("$.items[0].viewCount", is(15)))
                .andExpect(jsonPath("$.items[4].viewCount", is(11)));

        long queryCount = stats.getPrepareStatementCount();
        assertTrue(queryCount <= 2, "Expected single GROUP BY query without N+1, actual queries: " + queryCount);

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "DAY")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(10)));

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "DAY")
                        .param("limit", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(15)));

        mockMvc.perform(get("/api/rankings/documents")
                        .param("type", "VIEWS")
                        .param("period", "DAY")
                        .param("limit", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(15)));

        // 4. Biểu đồ chỉ nằm trong dashboard quản trị.
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("data-document-rankings"))));

        User admin = saveUser("ranking-dashboard-admin@example.test", RoleName.ADMIN);
        mockMvc.perform(get("/admin/dashboard").with(user(CustomUserPrincipal.from(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-document-rankings")))
                .andExpect(content().string(containsString("Tài liệu được xem nhiều nhất")))
                .andExpect(content().string(containsString("Tài liệu được tải nhiều nhất")))
                .andExpect(content().string(containsString("Tài liệu được đánh giá cao nhất")));

        mockMvc.perform(get("/js/modules/document-rankings.js")).andExpect(status().isOk());
        mockMvc.perform(get("/css/components/document-rankings.css")).andExpect(status().isOk());
    }

    private LocalDateTime vnTime(int year, int month, int day, int hour, int minute) {
        ZonedDateTime zoned = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, VN_ZONE);
        return LocalDateTime.ofInstant(zoned.toInstant(), ZoneId.systemDefault());
    }

    private void recordViewAt(Document doc, LocalDateTime occurredAt, int count) {
        doc.setViewCount(doc.getViewCount() + count);
        for (int i = 0; i < count; i++) {
            DocumentViewEvent ev = new DocumentViewEvent();
            ev.setDocument(doc);
            ev.setActorFingerprint("fp-view-" + doc.getId() + "-" + i + "-" + UUID.randomUUID());
            ev.setOccurredAt(occurredAt);
            viewEventRepository.save(ev);
        }
    }

    private void recordDownloadAt(Document doc, LocalDateTime occurredAt, int count) {
        doc.setDownloadCount(doc.getDownloadCount() + count);
        for (int i = 0; i < count; i++) {
            DocumentDownloadEvent ev = new DocumentDownloadEvent();
            ev.setDocument(doc);
            ev.setActorFingerprint("fp-dl-" + doc.getId() + "-" + i + "-" + UUID.randomUUID());
            ev.setOccurredAt(occurredAt);
            downloadEventRepository.save(ev);
        }
    }

    private void saveReviewAt(Document doc, User reviewer, int rating, boolean hidden, LocalDateTime createdAt) {
        DocumentReview r = new DocumentReview();
        r.setDocument(doc);
        r.setUser(reviewer);
        r.setRating(rating);
        r.setHidden(hidden);
        r.setCreatedAt(createdAt);
        r.setUpdatedAt(createdAt);
        reviewRepository.save(r);
    }

    private User saveUser(String email, RoleName roleName) {
        Role role = roleRepository.findByName(roleName).orElseGet(() -> {
            Role created = new Role();
            created.setName(roleName);
            return roleRepository.saveAndFlush(created);
        });
        User user = new User();
        user.setUsername("u_" + UUID.randomUUID().toString().substring(0, 10));
        user.setEmail(email);
        user.setFullName("Người dùng " + email);
        user.setPassword("encoded-password");
        user.setEnabled(true);
        user.setRoles(Set.of(role));
        return userRepository.saveAndFlush(user);
    }

    private Category saveCategory(String name) {
        Category category = new Category();
        category.setName(name + " " + UUID.randomUUID().toString().substring(0, 6));
        category.setActive(true);
        return categoryRepository.saveAndFlush(category);
    }

    private Document saveDocument(String title, DocumentStatus status, User creator, Category category) {
        Document doc = new Document();
        doc.setTitle(title);
        doc.setDescription("Mô tả " + title);
        doc.setAuthorName(creator.getFullName());
        doc.setFileName("sample.pdf");
        doc.setFilePath("sample-" + UUID.randomUUID() + ".pdf");
        doc.setFileType("application/pdf");
        doc.setFileSize(2048L);
        doc.setStatus(status);
        doc.setCreatedBy(creator);
        doc.setCategory(category);
        doc.setPublishedAt(status == DocumentStatus.PUBLISHED ? LocalDateTime.now() : null);
        return documentRepository.saveAndFlush(doc);
    }
}
