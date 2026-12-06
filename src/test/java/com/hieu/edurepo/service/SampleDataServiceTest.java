package com.hieu.edurepo.service;

import com.hieu.edurepo.dto.DocumentDownloadComparisonDto;
import com.hieu.edurepo.dto.DocumentRankingResponseDto;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentReview;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentRankingType;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RankingPeriod;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentReviewRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
/**
 * Kiểm thử dịch vụ nạp dữ liệu mẫu ban đầu (Sample Data Service Test).
 * Xác minh việc nạp danh mục khoa viện, môn học và tài khoản demo vào cơ sở dữ liệu trắng.
 */
class SampleDataServiceTest {

    @Autowired
    private SampleDataService sampleDataService;

    @Autowired
    private DocumentRankingService rankingService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentReviewRepository reviewRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    private Document testDoc;

    @BeforeEach
    void setUp() {
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> {
            Role r = new Role(RoleName.USER);
            return roleRepository.save(r);
        });

        User author = userRepository.findByEmailIgnoreCase("test.author@edurepo.local").orElseGet(() -> {
            User u = new User();
            u.setUsername("test.author@edurepo.local");
            u.setEmail("test.author@edurepo.local");
            u.setPassword("password");
            u.setFullName("Tác giả kiểm thử");
            u.setEnabled(true);
            u.getRoles().add(userRole);
            return userRepository.save(u);
        });

        Category cat = categoryRepository.findAll().stream().findFirst().orElseGet(() -> {
            Category c = new Category();
            c.setName("Công nghệ thông tin");
            c.setActive(true);
            return categoryRepository.save(c);
        });

        testDoc = new Document();
        testDoc.setTitle("Giao trinh Kiem thu phan mem nang cao");
        testDoc.setStatus(DocumentStatus.PUBLISHED);
        testDoc.setCreatedBy(author);
        testDoc.setCategory(cat);
        testDoc.setViewCount(0);
        testDoc.setDownloadCount(0);
        testDoc = documentRepository.save(testDoc);
    }

    /**
     * Kiểm thử: Kiểm tra hiển thị và render view template Thymeleaf thành công
     * - Mục tiêu: Kiểm tra hiển thị và render view template Thymeleaf thành công.
     * - Kết quả mong đợi: Các ràng buộc nghiệp vụ và assertions thực thi thành công.
     */
    // Test Case: IT79
    @Test
    void testSeedViewsDownloadsAndReviews() {
        // 1. Thực hiện tạo dữ liệu tương tác ảo
        int enriched = sampleDataService.seedSampleDocuments(true);
        assertTrue(enriched >= 1, "Should enrich at least the test document");

        Document updated = documentRepository.findById(testDoc.getId()).orElseThrow();

        // 2. Kiểm tra lượt xem và lượt tải không còn là 0
        assertTrue(updated.getDownloadCount() > 0, "Download count must be greater than 0");
        assertTrue(updated.getViewCount() > updated.getDownloadCount(), "View count must be greater than download count");

        // 3. Kiểm tra bình luận / đánh giá (reviews) được tạo thành công
        List<DocumentReview> reviews = reviewRepository
                .findByDocumentIdAndHiddenFalseAndCommentIsNotNullOrderByCreatedAtDesc(updated.getId());
        assertFalse(reviews.isEmpty(), "Document must have simulated reviews/comments");

        DocumentReview firstReview = reviews.get(0);
        assertTrue(firstReview.getRating() >= 4, "Rating should be 4 or 5 stars");
        assertNotNull(firstReview.getComment(), "Review comment must not be null");
        assertFalse(firstReview.getComment().isBlank(), "Review comment must not be blank");
        assertNotNull(firstReview.getUser(), "Reviewer must not be null");

        // 4. Điểm trung bình đánh giá
        double avgRating = reviewRepository.averageVisibleRating(updated.getId());
        assertTrue(avgRating >= 4.0, "Average visible rating should be at least 4.0 stars");

        // 5. Xác minh cả 3 biểu đồ (VIEWS, DOWNLOADS, RATINGS) đều có dữ liệu ở mọi kỳ (DAY, WEEK, MONTH, YEAR, ALL)
        for (RankingPeriod period : RankingPeriod.values()) {
            for (DocumentRankingType type : DocumentRankingType.values()) {
                DocumentRankingResponseDto res = rankingService.getRankings(type, period, 5, null, null);
                assertFalse(res.items().isEmpty(),
                        "Ranking must not be empty for type=" + type + ", period=" + period);
            }
        }

        // 6. Xác minh kỳ Năm (YEAR) và Tất cả (ALL) có đủ dữ liệu ngay cả với ngưỡng Tối thiểu 12 đánh giá
        DocumentRankingResponseDto yearHighThreshold = rankingService.getRankings(
                DocumentRankingType.RATINGS, RankingPeriod.YEAR, 20, 12, null);
        assertFalse(yearHighThreshold.items().isEmpty(),
                "YEAR rating ranking with minReviews=12 must have data");

        // 7. Xác minh so sánh lượt tải theo Tháng, Quý, Năm đều có cả kỳ trước và kỳ hiện tại
        for (String compPeriod : List.of("MONTH", "QUARTER", "YEAR")) {
            DocumentDownloadComparisonDto comp = rankingService.getDownloadComparison(compPeriod, 5, null);
            assertFalse(comp.items().isEmpty(), "Download comparison must not be empty for " + compPeriod);
            assertTrue(comp.items().get(0).previousCount() > 0, "Previous period count must be > 0 for " + compPeriod);
            assertTrue(comp.items().get(0).currentCount() > 0, "Current period count must be > 0 for " + compPeriod);
        }

        // 8. Xác minh khoảng ngày tùy chỉnh (tháng trước và năm trước) có dữ liệu
        LocalDate today = LocalDate.now();
        LocalDate prevMonthStart = today.withDayOfMonth(1).minusMonths(1);
        LocalDate prevMonthEnd = today.withDayOfMonth(1).minusDays(1);
        assertFalse(rankingService.getRankingsForDates(
                DocumentRankingType.DOWNLOADS, prevMonthStart, prevMonthEnd, 5, null, null).items().isEmpty(),
                "Custom previous month range must have download data");

        LocalDate prevYearStart = LocalDate.of(today.getYear() - 1, 1, 1);
        LocalDate prevYearEnd = LocalDate.of(today.getYear() - 1, 12, 31);
        assertFalse(rankingService.getRankingsForDates(
                DocumentRankingType.VIEWS, prevYearStart, prevYearEnd, 5, null, null).items().isEmpty(),
                "Custom previous year range must have view data");

        // 9. Chạy lại lần 2 đảm bảo tính lũy đẳng (idempotent), không lỗi trùng khóa uk_document_review_user
        int secondRun = sampleDataService.seedSampleDocuments(true);
        assertTrue(secondRun >= 1, "Re-seeding sample data should succeed idempotently");
    }
}
