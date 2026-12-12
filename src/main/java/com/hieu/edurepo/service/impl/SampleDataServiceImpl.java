package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.entity.ApprovalHistory;
import com.hieu.edurepo.entity.Bookmark;
import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.CollectionItem;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentCollection;
import com.hieu.edurepo.entity.DocumentDownloadHistory;
import com.hieu.edurepo.entity.DocumentReport;
import com.hieu.edurepo.entity.DocumentVersion;
import com.hieu.edurepo.entity.DocumentViewHistory;
import com.hieu.edurepo.entity.Notification;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.SubmitterRequest;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.AuditAction;
import com.hieu.edurepo.enums.AuditResult;
import com.hieu.edurepo.enums.AuditTargetType;
import com.hieu.edurepo.enums.DocumentReportReason;
import com.hieu.edurepo.enums.DocumentReportStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import com.hieu.edurepo.enums.NotificationLevel;
import com.hieu.edurepo.enums.NotificationType;
import com.hieu.edurepo.enums.ReviewAction;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.enums.SubmitterRequestStatus;
import com.hieu.edurepo.repository.ApprovalHistoryRepository;
import com.hieu.edurepo.repository.BookmarkRepository;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.CollectionItemRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentCollectionRepository;
import com.hieu.edurepo.repository.DocumentDownloadHistoryRepository;
import com.hieu.edurepo.repository.DocumentReportRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.DocumentVersionRepository;
import com.hieu.edurepo.repository.DocumentViewHistoryRepository;
import com.hieu.edurepo.repository.NotificationRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.SubmitterRequestRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.SampleDataService;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SampleDataServiceImpl implements SampleDataService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SampleDataServiceImpl.class);
    private static final String SAMPLE_FINGERPRINT_PREFIX = "sample-seed-";
    private static final String SAMPLE_NOTIF_KEY_PREFIX = "sample-seed-notif-";
    private static final String SAMPLE_AUDIT_USER_AGENT = "EduRepo-SampleSeed/1.0";
    private static final int RANKED_POOL_LIMIT = 60;
    private static final int FULL_REVIEW_DOC_LIMIT = 35;
    private static final int JDBC_BATCH_SIZE = 500;
    private static final int ECOSYSTEM_THRESHOLD = 10;

    private static final String[][] SAMPLE_REVIEWER_ACCOUNTS = {
            // 0..9: REVIEWER + USER (cũng tham gia đánh giá tài liệu)
            {"Nguyễn Văn An", "nguyenvanan@edurepo.local"},
            {"Trần Thị Bích", "tranthibich@edurepo.local"},
            {"Lê Hoàng Cường", "lehoangcuong@edurepo.local"},
            {"Phạm Thị Dung", "phamthidung@edurepo.local"},
            {"Vũ Quang Hiếu", "vuquanghieu@edurepo.local"},
            {"Đặng Thu Hà", "dangthuha@edurepo.local"},
            {"Hoàng Minh Tuấn", "hoangminhtuan@edurepo.local"},
            {"Bùi Mai Anh", "buimaianh@edurepo.local"},
            {"Đỗ Đức Trọng", "doductrong@edurepo.local"},
            {"Ngô Thảo Nguyên", "ngothaonguyen@edurepo.local"},
            // 10..24: SUBMITTER + USER
            {"Dương Quốc Huy", "duongquochuy@edurepo.local"},
            {"Lý Thanh Thảo", "lythanhthao@edurepo.local"},
            {"Phan Minh Khôi", "phanminhkhoi@edurepo.local"},
            {"Trịnh Khánh Linh", "trinhkhanhlinh@edurepo.local"},
            {"Đinh Gia Bảo", "dinhgiabao@edurepo.local"},
            {"Hồ Phương Trang", "hophuongtrang@edurepo.local"},
            {"Lương Tuấn Kiệt", "luongtuankiet@edurepo.local"},
            {"Cao Ngọc Ánh", "caongocanh@edurepo.local"},
            {"Tạ Quốc Khánh", "taquockhanh@edurepo.local"},
            {"Mai Thanh Trúc", "maithanhtruc@edurepo.local"},
            {"Đoàn Nhật Minh", "doannhatminh@edurepo.local"},
            {"Tô Hải Yến", "tohaiyen@edurepo.local"},
            {"Hà Anh Quân", "haanhquan@edurepo.local"},
            {"Chu Bảo Ngọc", "chubaongoc@edurepo.local"},
            {"Lâm Đức Duy", "lamducduy@edurepo.local"},
            // 25..119: USER
            {"Vương Thu Thủy", "vuongthuthuy@edurepo.local"},
            {"Đặng Minh Quân", "dangminhquan@edurepo.local"},
            {"Nguyễn Khánh Vy", "nguyenkhanhvy@edurepo.local"},
            {"Trần Quốc Bảo", "tranquocbao@edurepo.local"},
            {"Lê Phương Thảo", "lephuongthao@edurepo.local"},
            {"Phạm Hoàng Nam", "phamhoangnam@edurepo.local"},
            {"Võ Thanh Tuyền", "vothanhtuyen@edurepo.local"},
            {"Bùi Gia Huy", "buigiahuy@edurepo.local"},
            {"Đỗ Ngọc Hân", "dongochan@edurepo.local"},
            {"Hoàng Tuấn Anh", "hoangtuananh@edurepo.local"},
            {"Ngô Minh Châu", "ngominhchau@edurepo.local"},
            {"Trịnh Đức Mạnh", "trinhducmanh@edurepo.local"},
            {"Lương Phương Nhi", "luongphuongnhi@edurepo.local"},
            {"Đoàn Quốc Việt", "doanquocviet@edurepo.local"},
            {"Tạ Minh Thư", "taminhthu@edurepo.local"},
            {"Nguyễn Thành Đạt", "nguyenthanhdat@edurepo.local"},
            {"Trần Hồng Nhung", "tranhongnhung@edurepo.local"},
            {"Lê Minh Triết", "leminhtriet@edurepo.local"},
            {"Phạm Gia Linh", "phamgialinh@edurepo.local"},
            {"Hoàng Hải Đăng", "hoanghaidang@edurepo.local"},
            {"Vũ Ngọc Diệp", "vungocdiep@edurepo.local"},
            {"Đặng Công Vinh", "dangcongvinh@edurepo.local"},
            {"Bùi Thanh Tâm", "buithanhtam@edurepo.local"},
            {"Đỗ Hữu Phước", "dohuuphuoc@edurepo.local"},
            {"Ngô Bảo Trâm", "ngobaotram@edurepo.local"},
            {"Dương Tấn Phát", "duongtanphat@edurepo.local"},
            {"Lý Quỳnh Anh", "lyquynhanh@edurepo.local"},
            {"Phan Xuân Bách", "phanxuanbach@edurepo.local"},
            {"Trịnh Mỹ Duyên", "trinhmyduyen@edurepo.local"},
            {"Đinh Trọng Nghĩa", "dinhtrongnghia@edurepo.local"},
            {"Hồ Cẩm Tú", "hocamtu@edurepo.local"},
            {"Lương Mạnh Hùng", "luongmanhhung@edurepo.local"},
            {"Cao Thùy Linh", "caothuylinh@edurepo.local"},
            {"Tạ Hoàng Long", "tahoanglong@edurepo.local"},
            {"Mai Kim Ngân", "maikimngan@edurepo.local"},
            {"Đoàn Văn Sơn", "doanvanson@edurepo.local"},
            {"Tô Minh Nguyệt", "tominhnguyet@edurepo.local"},
            {"Hà Quang Vinh", "haquangvinh@edurepo.local"},
            {"Chu Thảo Vy", "chuthaovy@edurepo.local"},
            {"Lâm Hoàng Phúc", "lamhoangphuc@edurepo.local"},
            {"Vương Yến Nhi", "vuongyennhi@edurepo.local"},
            {"Nguyễn Trung Kiên", "nguyentrungkien@edurepo.local"},
            {"Trần Diệu Hương", "trandieuhuong@edurepo.local"},
            {"Lê Quang Khải", "lequangkhai@edurepo.local"},
            {"Phạm Tú Quyên", "phamtuquyen@edurepo.local"},
            {"Hoàng Vĩnh Khang", "hoangvinhkhang@edurepo.local"},
            {"Vũ Minh Phương", "vuminhphuong@edurepo.local"},
            {"Đặng Thiên Ân", "dangthienan@edurepo.local"},
            {"Bùi Xuân Mai", "buixuanmai@edurepo.local"},
            {"Đỗ Nhật Hào", "donhathao@edurepo.local"},
            {"Ngô Lan Phương", "ngolanphuong@edurepo.local"},
            {"Dương Minh Đức", "duongminhduc@edurepo.local"},
            {"Lý Ngọc Bích", "lyngocbich@edurepo.local"},
            {"Phan Tiến Dũng", "phantiendung@edurepo.local"},
            {"Trịnh Hoài An", "trinhhoaian@edurepo.local"},
            {"Đinh Bảo Long", "dinhbaolong@edurepo.local"},
            {"Hồ Thanh Hằng", "hothanhhang@edurepo.local"},
            {"Lương Thế Vinh", "luongthevinh@edurepo.local"},
            {"Cao Minh Anh", "caominhanh@edurepo.local"},
            {"Tạ Đức Thịnh", "taducthinh@edurepo.local"},
            {"Mai Kiều Trang", "maikieutrang@edurepo.local"},
            {"Đoàn Hữu Lộc", "doanhuuloc@edurepo.local"},
            {"Tô Khánh Huyền", "tokhanhhuyen@edurepo.local"},
            {"Hà Đức Anh", "haducanh@edurepo.local"},
            {"Chu Minh Khuê", "chuminhkhue@edurepo.local"},
            {"Lâm Nhật Tân", "lamnhattan@edurepo.local"},
            {"Vương Bảo Hân", "vuongbaohan@edurepo.local"},
            {"Nguyễn Phúc Thịnh", "nguyenphucthinh@edurepo.local"},
            {"Trần Cát Tường", "trancattuong@edurepo.local"},
            {"Lê Hoàng Yến", "lehoangyen@edurepo.local"},
            {"Phạm Trọng Tín", "phamtrongtin@edurepo.local"},
            {"Hoàng Bảo Châu", "hoangbaochau@edurepo.local"},
            {"Vũ Gia Hưng", "vugiahung@edurepo.local"},
            {"Đặng Ngọc Ái", "dangngocai@edurepo.local"},
            {"Bùi Minh Khang", "buiminhkhang@edurepo.local"},
            {"Đỗ Phương Uyên", "dophuonguyen@edurepo.local"},
            {"Ngô Tuấn Kiệt", "ngotuankiet@edurepo.local"},
            {"Dương Khả Hân", "duongkhahan@edurepo.local"},
            {"Lý Hoàng Thái", "lyhoangthai@edurepo.local"},
            {"Phan Bích Ngọc", "phanbichngoc@edurepo.local"},
            {"Trịnh Quốc Hưng", "trinhquochung@edurepo.local"},
            {"Đinh Tường Vy", "dinhtuongvy@edurepo.local"},
            {"Hồ Minh Nhật", "hominhnhat@edurepo.local"},
            {"Lương Thảo My", "luongthaomy@edurepo.local"},
            {"Cao Trọng Hiếu", "caotronghieu@edurepo.local"},
            {"Tạ Uyển Nhi", "tauyennhi@edurepo.local"},
            {"Mai Xuân Trường", "maixuantruong@edurepo.local"},
            {"Đoàn Ngọc Lan", "doanngoclan@edurepo.local"},
            {"Tô Quốc Đạt", "toquocdat@edurepo.local"},
            {"Hà Thanh Vân", "hathanhvan@edurepo.local"},
            {"Chu Anh Khoa", "chuanhkhoa@edurepo.local"},
            {"Lâm Bảo Trân", "lambaotran@edurepo.local"},
            {"Vương Duy Khánh", "vuongduykhanh@edurepo.local"},
            {"Nguyễn Hà My", "nguyenhamy@edurepo.local"},
            {"Trần Minh Hiếu", "tranminhhieu@edurepo.local"}
    };

    private static final String[] SAMPLE_AFFILIATIONS = {
            "Khoa Công nghệ Thông tin",
            "Khoa Điện - Điện tử",
            "Khoa Cơ khí",
            "Khoa Kinh tế",
            "Khoa Ngoại ngữ",
            "Khoa Xây dựng",
            "Khoa Khoa học Cơ bản",
            "Khoa Du lịch và Dịch vụ"
    };

    private static final String[] POSITIVE_COMMENTS = {
            "Tài liệu trình bày rất mạch lạc, ví dụ minh họa trực quan dễ hiểu. Cảm ơn tác giả đã chia sẻ!",
            "Nội dung bám sát đề cương môn học, bài tập thực hành rất sát với thực tế.",
            "Giáo trình rất chất lượng, mình đã áp dụng làm đồ án môn học đạt kết quả xuất sắc.",
            "Slide và hình vẽ minh họa chi tiết, cực kỳ hữu ích cho sinh viên ôn thi cuối kỳ.",
            "Kiến thức nền tảng vững chắc, phần giải thích các khái niệm phức tạp rất dễ tiếp thu.",
            "Tài liệu hay, biên soạn khoa học, xứng đáng 5 sao!",
            "Học liệu rất thực chiến, các sơ đồ hệ thống và phân tích ca sử dụng rất trực quan.",
            "Nội dung cập nhật mới, giải thích rõ ràng và có nhiều tài liệu tham khảo giá trị.",
            "Rất khuyến khích các bạn khóa dưới tải về tham khảo để nắm chắc kiến thức chuyên ngành.",
            "Bố cục rõ ràng, văn phong mạch lạc, đọc rất cuốn và dễ thực hành theo.",
            "Bài giảng đầy đủ từ cơ bản đến nâng cao, giải quyết đúng những thắc mắc mình gặp phải.",
            "Chất lượng tệp rất rõ nét, trình bày chuyên nghiệp chuẩn học thuật.",
            "Phần tổng hợp lý thuyết kết hợp case study thực tế giúp nắm bắt vấn đề rất nhanh.",
            "Tài liệu tham khảo quý giá cho cả sinh viên đại học và học viên cao học nghiên cứu chuyên sâu.",
            "Các chương được sắp xếp logic, có câu hỏi ôn tập cuối chương rất tiện tự kiểm tra kiến thức.",
            "Ví dụ mẫu chạy tốt, giải thích từng bước rõ ràng, tiết kiệm rất nhiều thời gian tự tìm hiểu.",
            "Phần tóm tắt công thức và bảng so sánh ở cuối chương cực kỳ tiện lợi khi ôn tập.",
            "Tài liệu phân tích sâu bản chất vấn đề thay vì chỉ liệt kê lý thuyết khô khan.",
            "Rất phù hợp để tự học ở nhà, các bước triển khai thuật toán được mô tả rất chi tiết.",
            "Mình dùng tài liệu này để chuẩn bị cho bài thuyết trình nhóm và được giảng viên đánh giá cao.",
            "Tài liệu trích dẫn nguồn uy tín, dữ liệu thực nghiệm đáng tin cậy và dễ đối chiếu.",
            "Định dạng PDF sắc nét, có mục lục đầy đủ nên tra cứu từng chương rất nhanh.",
            "Phần bài tập có lời giải gợi ý giúp mình tự kiểm chứng cách làm ngay lập tức.",
            "Một trong những học liệu giá trị nhất mình tìm thấy trên hệ thống EduRepo."
    };

    private static final String[] CONSTRUCTIVE_COMMENTS = {
            "Nội dung tốt nhưng một số ví dụ ở chương sau hơi vắn tắt, mong tác giả bổ sung thêm.",
            "Tài liệu hữu ích cho việc tham khảo nhanh, tuy nhiên cần thêm bài tập có đáp án chi tiết.",
            "Ý tưởng trình bày ổn, một vài hình vẽ minh họa hơi nhỏ khi xem trên màn hình laptop.",
            "Kiến thức nền khá đầy đủ, nếu cập nhật thêm tài liệu tham khảo năm gần đây sẽ hoàn hảo hơn.",
            "Bố cục rõ ràng nhưng phần chuyển tiếp giữa các mục lý thuyết còn hơi nhanh.",
            "Tài liệu phù hợp để ôn lại khái niệm cơ bản, phần nâng cao chưa đi quá sâu.",
            "Phông chữ ổn, tuy nhiên có một vài lỗi chính tả nhỏ ở phần phụ lục.",
            "Nội dung sát thực tế nhưng thiếu phần hướng dẫn cài đặt môi trường thực hành ở đầu bài.",
            "Tài liệu dùng tốt cho sinh viên năm hai, các bạn làm nghiên cứu sâu có thể cần đọc thêm nguồn khác.",
            "Phần tóm tắt ổn, mong phiên bản sau bổ sung thêm câu hỏi trắc nghiệm tự đánh giá."
    };

    private static final String[] COLLECTION_TEMPLATES = {
            "Ôn thi cuối kỳ chuyên ngành",
            "Tài liệu nền tảng AI & Machine Learning",
            "Kho đề cương & bài giảng trọng tâm",
            "Nghiên cứu khoa học & Luận văn",
            "Kỹ thuật phần mềm & Kiến trúc hệ thống",
            "Ngôn ngữ học & Tiếng Anh học thuật",
            "Thuật toán & Cấu trúc dữ liệu",
            "Tài liệu tham khảo đồ án tốt nghiệp"
    };

    private static final int[] BUCKET_STRIDE = {1, 7, 11, 13, 17, 19, 23, 29, 31, 37};
    private static final int[] BUCKET_OFFSET = {0, 5, 13, 21, 9, 17, 3, 27, 11, 19};
    private static final int[] BUCKET_DL_PEAK = {42, 65, 55, 28, 75, 70, 95, 220, 160, 380};
    private static final int[] BUCKET_DL_MIN = {2, 3, 2, 1, 3, 3, 4, 8, 6, 10};

    private final DocumentRepository documentRepository;
    private final DocumentViewHistoryRepository viewHistoryRepository;
    private final DocumentDownloadHistoryRepository downloadHistoryRepository;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final CategoryRepository categoryRepository;
    private final DepartmentRepository departmentRepository;
    private final BookmarkRepository bookmarkRepository;
    private final DocumentCollectionRepository collectionRepository;
    private final CollectionItemRepository collectionItemRepository;
    private final DocumentReportRepository reportRepository;
    private final SubmitterRequestRepository submitterRequestRepository;
    private final DocumentVersionRepository versionRepository;
    private final ApprovalHistoryRepository approvalHistoryRepository;
    private final NotificationRepository notificationRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;
    private final Clock clock;
    private final ZoneId appZoneId;
    private final ZoneId storageZoneId;
    @Autowired
    private com.hieu.edurepo.service.FileStorageService fileStorageService;
    @Autowired(required = false)
    private Environment environment;

    @Autowired
    public SampleDataServiceImpl(DocumentRepository documentRepository,
                                 DocumentViewHistoryRepository viewHistoryRepository,
                                 DocumentDownloadHistoryRepository downloadHistoryRepository,
                                 UserRepository userRepository,
                                 RoleRepository roleRepository,
                                 CategoryRepository categoryRepository,
                                 DepartmentRepository departmentRepository,
                                 BookmarkRepository bookmarkRepository,
                                 DocumentCollectionRepository collectionRepository,
                                 CollectionItemRepository collectionItemRepository,
                                 DocumentReportRepository reportRepository,
                                 SubmitterRequestRepository submitterRequestRepository,
                                 DocumentVersionRepository versionRepository,
                                 ApprovalHistoryRepository approvalHistoryRepository,
                                 NotificationRepository notificationRepository,
                                 PasswordEncoder passwordEncoder,
                                 JdbcTemplate jdbcTemplate,
                                 EntityManager entityManager,
                                 Clock clock,
                                 @Value("${app.time.zone:Asia/Ho_Chi_Minh}") String appZone) {
        this.documentRepository = documentRepository;
        this.viewHistoryRepository = viewHistoryRepository;
        this.downloadHistoryRepository = downloadHistoryRepository;
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.categoryRepository = categoryRepository;
        this.departmentRepository = departmentRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.collectionRepository = collectionRepository;
        this.collectionItemRepository = collectionItemRepository;
        this.reportRepository = reportRepository;
        this.submitterRequestRepository = submitterRequestRepository;
        this.versionRepository = versionRepository;
        this.approvalHistoryRepository = approvalHistoryRepository;
        this.notificationRepository = notificationRepository;
        this.passwordEncoder = passwordEncoder;
        this.jdbcTemplate = jdbcTemplate;
        this.entityManager = entityManager;
        this.clock = clock;
        this.appZoneId = ZoneId.of(appZone);
        this.storageZoneId = ZoneId.systemDefault();
    }

    @Override
    @Transactional
    public int seedSampleDocuments(boolean force) {
        if (environment != null && environment.acceptsProfiles(Profiles.of("prod", "production"))) {
            throw new IllegalStateException("Chức năng tạo dữ liệu mẫu bị vô hiệu hóa trên môi trường Production.");
        }
        LOGGER.info("Bắt đầu tạo dữ liệu giả phong phú cho toàn hệ thống EduRepo...");

        List<Document> allDocs = documentRepository.findAll();
        if (allDocs.isEmpty()) {
            LOGGER.info("Kho tài liệu hiện tại chưa có tài liệu nào để tạo tương tác mẫu.");
            return 0;
        }

        List<User> reviewers = getOrCreateSampleReviewers();
        entityManager.flush();

        TimeAnchors anchors = buildTimeAnchors();

        clearPreviousSyntheticInteractions(reviewers);

        List<Document> publishedDocs = allDocs.stream()
                .filter(d -> d.getStatus() == DocumentStatus.PUBLISHED && d.getId() != null)
                .sorted(Comparator
                        .comparing(Document::getPublishedAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(Document::getId, Comparator.reverseOrder()))
                .toList();

        List<Document> rankedPool = selectRankedPool(publishedDocs);
        int rankedCount = rankedPool.size();
        Set<Long> rankedIds = new HashSet<>();

        List<Object[]> viewEventRows = new ArrayList<>();
        List<Object[]> downloadEventRows = new ArrayList<>();
        List<Object[]> reviewRows = new ArrayList<>();

        PeriodBucket[] allBuckets = PeriodBucket.values();

        for (int idx = 0; idx < rankedCount; idx++) {
            Document doc = rankedPool.get(idx);
            rankedIds.add(doc.getId());

            long totalSeededDownloads = 0L;
            long totalSeededViews = 0L;

            for (PeriodBucket bucket : allBuckets) {
                int bIdx = bucket.ordinal();
                int dlRank = Math.floorMod(idx * BUCKET_STRIDE[bIdx] + BUCKET_OFFSET[bIdx], Math.max(1, rankedCount));
                int dlCount = zipfCount(BUCKET_DL_PEAK[bIdx], BUCKET_DL_MIN[bIdx], dlRank, doc.getId() + bIdx * 17L);

                int vwRank = Math.floorMod(idx * BUCKET_STRIDE[(bIdx + 3) % allBuckets.length] + bIdx * 7 + 3,
                        Math.max(1, rankedCount));
                int vwCount = (int) Math.round(dlCount * (2.35 + (vwRank % 4) * 0.25))
                        + zipfCount(Math.max(8, BUCKET_DL_PEAK[bIdx] / 2), 4, vwRank, doc.getId() * 3L + bIdx);

                String tagSuffix = bucket.tag();
                appendEvents(downloadEventRows, doc.getId(), reviewers, "dl-" + tagSuffix, idx, dlCount, anchors, bucket);
                appendEvents(viewEventRows, doc.getId(), reviewers, "vw-" + tagSuffix, idx, vwCount, anchors, bucket);

                totalSeededDownloads += dlCount;
                totalSeededViews += vwCount;
            }

            // Đánh giá sao: Top 35 có đủ dữ liệu cho mọi khung thời gian (LAST_1_HOUR, TODAY_MORNING, TODAY_AFTERNOON, TODAY_EVENING, DAY..ALL)
            int revToday = (idx < FULL_REVIEW_DOC_LIMIT) ? (40 + (idx % 5)) : (12 + (idx % 6));
            int revRecentMonth = (idx < FULL_REVIEW_DOC_LIMIT) ? (8 + (idx % 6)) : (4 + (idx % 3));
            int revLast30Prev = (idx < FULL_REVIEW_DOC_LIMIT) ? (10 + (idx % 7)) : (5 + (idx % 3));
            int revEarlierPrevMonth = (idx < FULL_REVIEW_DOC_LIMIT) ? (10 + (idx % 6)) : (4 + (idx % 3));
            int revEarlierQuarter = (idx < FULL_REVIEW_DOC_LIMIT) ? (10 + (idx % 6)) : (4 + (idx % 3));
            int revPrevQuarter = (idx < FULL_REVIEW_DOC_LIMIT) ? (14 + (idx % 6)) : (6 + (idx % 4));
            int revEarlierYear = (idx < FULL_REVIEW_DOC_LIMIT) ? (14 + (idx % 6)) : (6 + (idx % 4));
            int revPrevYear = (idx < FULL_REVIEW_DOC_LIMIT) ? (12 + (idx % 6)) : (5 + (idx % 4));

            int cursor = 0;
            Set<Long> usedReviewers = new HashSet<>();
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revToday, anchors, PeriodBucket.TODAY);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revRecentMonth, anchors, PeriodBucket.RECENT_DAYS_THIS_MONTH);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revLast30Prev, anchors, PeriodBucket.LAST_30_DAYS_PREV_MONTH);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revEarlierPrevMonth, anchors, PeriodBucket.EARLIER_PREV_MONTH);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revEarlierQuarter, anchors, PeriodBucket.EARLIER_THIS_QUARTER);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revPrevQuarter, anchors, PeriodBucket.PREV_QUARTER);
            cursor = appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revEarlierYear, anchors, PeriodBucket.EARLIER_THIS_YEAR);
            appendReviewsForBucket(reviewRows, doc, reviewers, usedReviewers, idx, cursor, revPrevYear, anchors, PeriodBucket.PREVIOUS_YEAR);

            long allRank = Math.floorMod(idx * 13 + 7, Math.max(1, rankedCount));
            long zipfLegacyDl = Math.round(1450.0 / Math.pow(allRank + 1.0, 0.72)) + ((doc.getId() * 19L) % 40);
            long zipfLegacyVw = Math.round(zipfLegacyDl * (2.6 + (allRank % 3) * 0.25)) + 90 + ((doc.getId() * 23L) % 110);

            doc.setDownloadCount(Math.max(doc.getDownloadCount(), totalSeededDownloads + zipfLegacyDl));
            doc.setViewCount(Math.max(doc.getViewCount(),
                    Math.max(totalSeededViews + zipfLegacyVw, doc.getDownloadCount() * 2 + 120)));
        }

        // Các tài liệu PUBLISHED ngoài Top 60 vẫn có số liệu nền, sự kiện rải đều trong năm và 6-14 đánh giá
        int enrichedCount = 0;
        for (Document doc : allDocs) {
            boolean changed = rankedIds.contains(doc.getId());
            long docId = doc.getId() != null ? doc.getId() : 1L;

            if (!rankedIds.contains(doc.getId()) && doc.getStatus() == DocumentStatus.PUBLISHED) {
                int baseDl = 35 + (int) ((docId * 17) % 165);
                if (doc.getDownloadCount() < baseDl) {
                    doc.setDownloadCount(baseDl);
                    changed = true;
                }
                long minViews = doc.getDownloadCount() * 2 + 80;
                if (doc.getViewCount() < minViews) {
                    doc.setViewCount(minViews + ((docId * 29) % 240));
                    changed = true;
                }

                int tailDl = 3 + (int) (docId % 6);
                int tailVw = tailDl * 2 + 4 + (int) (docId % 5);
                PeriodBucket tailBucket = (docId % 2 == 0) ? PeriodBucket.PREV_QUARTER : PeriodBucket.EARLIER_THIS_YEAR;
                appendEvents(downloadEventRows, docId, reviewers, "dl-tail", (int) (docId % 59), tailDl, anchors, tailBucket);
                appendEvents(viewEventRows, docId, reviewers, "vw-tail", (int) (docId % 59), tailVw, anchors, tailBucket);

                Set<Long> tailReviewers = new HashSet<>();
                int c = 0;
                c = appendReviewsForBucket(reviewRows, doc, reviewers, tailReviewers, (int) (docId % 31), c, 3 + (int) (docId % 3), anchors, PeriodBucket.LAST_30_DAYS_PREV_MONTH);
                c = appendReviewsForBucket(reviewRows, doc, reviewers, tailReviewers, (int) (docId % 31), c, 3 + (int) ((docId + 1) % 3), anchors, PeriodBucket.PREV_QUARTER);
                appendReviewsForBucket(reviewRows, doc, reviewers, tailReviewers, (int) (docId % 31), c, 2 + (int) (docId % 4), anchors, PeriodBucket.PREVIOUS_YEAR);
            }

            if (doc.getKeywords() == null || doc.getKeywords().isBlank()) {
                doc.setKeywords(generateKeywords(doc));
                changed = true;
            }

            if (doc.getSummary() == null || doc.getSummary().isBlank()) {
                if (doc.getDescription() != null && !doc.getDescription().isBlank()) {
                    doc.setSummary(doc.getDescription());
                } else {
                    doc.setSummary("Tài liệu học tập và nghiên cứu lưu trữ tại EduRepo: " + doc.getTitle());
                }
                changed = true;
            }

            if (changed) {
                documentRepository.save(doc);
                enrichedCount++;
            }
        }

        batchInsertEvents("INSERT INTO document_view_events (document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                viewEventRows);
        batchInsertEvents("INSERT INTO document_download_events (document_id, user_id, actor_fingerprint, occurred_at) VALUES (?, ?, ?, ?)",
                downloadEventRows);
        batchInsertReviews(reviewRows);

        seedUserHistories(publishedDocs, reviewers, anchors);

        if (publishedDocs.size() >= ECOSYSTEM_THRESHOLD) {
            seedEcosystemData(publishedDocs, reviewers, anchors);
        }

        entityManager.flush();
        entityManager.clear();

        LOGGER.info("Hoàn tất nạp dữ liệu giả: {} tài liệu, {} sự kiện xem, {} sự kiện tải, {} đánh giá.",
                enrichedCount, viewEventRows.size(), downloadEventRows.size(), reviewRows.size());
        return Math.max(enrichedCount, rankedCount);
    }

    private List<Document> selectRankedPool(List<Document> publishedDocs) {
        if (publishedDocs.size() <= RANKED_POOL_LIMIT) {
            return publishedDocs;
        }
        Map<Long, List<Document>> byCategory = new LinkedHashMap<>();
        for (Document doc : publishedDocs) {
            long catId = doc.getCategory() != null && doc.getCategory().getId() != null
                    ? doc.getCategory().getId()
                    : -1L;
            byCategory.computeIfAbsent(catId, k -> new ArrayList<>()).add(doc);
        }

        List<Document> pool = new ArrayList<>(RANKED_POOL_LIMIT);
        List<List<Document>> buckets = new ArrayList<>(byCategory.values());
        int[] cursors = new int[buckets.size()];
        boolean progressed = true;
        while (pool.size() < RANKED_POOL_LIMIT && progressed) {
            progressed = false;
            for (int i = 0; i < buckets.size() && pool.size() < RANKED_POOL_LIMIT; i++) {
                List<Document> catDocs = buckets.get(i);
                if (cursors[i] < catDocs.size()) {
                    pool.add(catDocs.get(cursors[i]++));
                    progressed = true;
                }
            }
        }
        return pool;
    }

    private int zipfCount(int peak, int minCount, int rank, long seed) {
        double raw = peak / Math.pow(rank + 1.0, 0.75);
        int jitter = (int) Math.floorMod(seed * 31L + rank * 17L, 3L);
        return Math.max(minCount, (int) Math.round(raw) + jitter);
    }

    private void clearPreviousSyntheticInteractions(List<User> reviewers) {
        String pattern = SAMPLE_FINGERPRINT_PREFIX + "%";
        jdbcTemplate.update("DELETE FROM document_view_events WHERE actor_fingerprint LIKE ?", pattern);
        jdbcTemplate.update("DELETE FROM document_download_events WHERE actor_fingerprint LIKE ?", pattern);

        List<Long> reviewerIds = reviewers.stream()
                .map(User::getId)
                .filter(id -> id != null)
                .toList();
        if (!reviewerIds.isEmpty()) {
            String placeholders = String.join(",", Collections.nCopies(reviewerIds.size(), "?"));
            jdbcTemplate.update(
                    "DELETE FROM document_reviews WHERE user_id IN (" + placeholders + ")",
                    reviewerIds.toArray());
        }
    }

    private void appendEvents(List<Object[]> rows,
                              Long documentId,
                              List<User> reviewers,
                              String tag,
                              int docIdx,
                              int count,
                              TimeAnchors anchors,
                              PeriodBucket bucket) {
        for (int i = 0; i < count; i++) {
            long seed = documentId * 1_003L + docIdx * 97L + i * 31L + tag.hashCode();
            User actor = (!reviewers.isEmpty() && (i % 3 != 0))
                    ? reviewers.get(Math.floorMod(docIdx + i, reviewers.size()))
                    : null;
            Long userId = actor != null ? actor.getId() : null;
            String fingerprint = SAMPLE_FINGERPRINT_PREFIX + tag + "-d" + documentId + "-" + i;
            Timestamp occurredAt = Timestamp.valueOf(pickStorageDateTime(anchors, bucket, seed));
            rows.add(new Object[]{documentId, userId, fingerprint, occurredAt});
        }
    }

    private int appendReviewsForBucket(List<Object[]> reviewRows,
                                       Document doc,
                                       List<User> reviewers,
                                       Set<Long> usedReviewers,
                                       int docIdx,
                                       int startCursor,
                                       int count,
                                       TimeAnchors anchors,
                                       PeriodBucket bucket) {
        if (reviewers.isEmpty() || doc.getId() == null || count <= 0) {
            return startCursor;
        }
        int fiveStarThreshold = 18 + Math.floorMod(docIdx * 19 + bucket.ordinal() * 11, 80);
        boolean olderBucket = bucket == PeriodBucket.EARLIER_PREV_MONTH
                || bucket == PeriodBucket.PREV_QUARTER
                || bucket == PeriodBucket.EARLIER_THIS_YEAR
                || bucket == PeriodBucket.PREVIOUS_YEAR;

        int added = 0;
        int n = reviewers.size();
        for (int step = 0; step < n && added < count; step++) {
            int idx = Math.floorMod(docIdx * 11 + startCursor + step * 7, n);
            User reviewer = reviewers.get(idx);
            if (reviewer.getId() == null || !usedReviewers.add(reviewer.getId())) {
                continue;
            }
            long seed = doc.getId() * 733L + (startCursor + added) * 53L + bucket.ordinal() * 19L;
            LocalDateTime reviewTime;
            if (bucket == PeriodBucket.TODAY && added < 10) {
                reviewTime = LocalDateTime.ofInstant(anchors.dayEndForSeed().minusMinutes(1L + added * 3L).toInstant(), storageZoneId);
            } else if (bucket == PeriodBucket.TODAY && added < 20) {
                reviewTime = LocalDateTime.ofInstant(anchors.dayStart().plusHours(8).plusMinutes((added - 10) * 12L).toInstant(), storageZoneId);
            } else if (bucket == PeriodBucket.TODAY && added < 30) {
                reviewTime = LocalDateTime.ofInstant(anchors.dayStart().plusHours(13).plusMinutes(15L + (added - 20) * 12L).toInstant(), storageZoneId);
            } else if (bucket == PeriodBucket.TODAY && added < 40) {
                reviewTime = LocalDateTime.ofInstant(anchors.dayStart().plusHours(18).plusMinutes(5L + (added - 30) * 15L).toInstant(), storageZoneId);
            } else {
                reviewTime = pickStorageDateTime(anchors, bucket, seed);
            }
            LocalDateTime dayStartStorage = LocalDateTime.ofInstant(anchors.dayStart().toInstant(), storageZoneId);

            int roll = Math.floorMod(docIdx * 23 + (startCursor + added) * 37 + bucket.ordinal() * 17, 100);
            int rating;
            String comment;
            if (olderBucket && reviewTime.isBefore(dayStartStorage) && roll >= 92) {
                rating = 3;
                comment = CONSTRUCTIVE_COMMENTS[Math.floorMod(docIdx * 3 + added, CONSTRUCTIVE_COMMENTS.length)];
            } else {
                rating = roll < fiveStarThreshold ? 5 : 4;
                comment = POSITIVE_COMMENTS[Math.floorMod(docIdx * 5 + (startCursor + added) * 3, POSITIVE_COMMENTS.length)];
            }

            Timestamp ts = Timestamp.valueOf(reviewTime);
            reviewRows.add(new Object[]{
                    doc.getId(),
                    reviewer.getId(),
                    rating,
                    comment,
                    true,
                    rating >= 4,
                    true,
                    rating >= 4,
                    false,
                    ts,
                    ts
            });
            added++;
        }
        return startCursor + added;
    }

    private void batchInsertEvents(String sql, List<Object[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        jdbcTemplate.batchUpdate(sql, rows, JDBC_BATCH_SIZE, (ps, row) -> {
            ps.setLong(1, (Long) row[0]);
            if (row[1] != null) {
                ps.setLong(2, (Long) row[1]);
            } else {
                ps.setNull(2, Types.BIGINT);
            }
            ps.setString(3, (String) row[2]);
            ps.setTimestamp(4, (Timestamp) row[3]);
        });
    }

    private void batchInsertReviews(List<Object[]> rows) {
        if (rows.isEmpty()) {
            return;
        }
        String sql = "INSERT INTO document_reviews "
                + "(document_id, user_id, rating, comment, helpful, easy_to_understand, on_topic, good_file_quality, hidden, moderation_status, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'PUBLISHED', ?, ?)";
        jdbcTemplate.batchUpdate(sql, rows, JDBC_BATCH_SIZE, (ps, row) -> {
            ps.setLong(1, (Long) row[0]);
            ps.setLong(2, (Long) row[1]);
            ps.setInt(3, (Integer) row[2]);
            ps.setString(4, (String) row[3]);
            ps.setBoolean(5, (Boolean) row[4]);
            ps.setBoolean(6, (Boolean) row[5]);
            ps.setBoolean(7, (Boolean) row[6]);
            ps.setBoolean(8, (Boolean) row[7]);
            ps.setBoolean(9, (Boolean) row[8]);
            ps.setTimestamp(10, (Timestamp) row[9]);
            ps.setTimestamp(11, (Timestamp) row[10]);
        });
    }

    private void seedEcosystemData(List<Document> publishedDocs, List<User> sampleUsers, TimeAnchors anchors) {
        List<User> libraryUsers = new ArrayList<>();
        userRepository.findByEmailIgnoreCase("user@edurepo.local").ifPresent(libraryUsers::add);
        userRepository.findByEmailIgnoreCase("admin@edurepo.local").ifPresent(libraryUsers::add);
        for (int i = 0; i < Math.min(35, sampleUsers.size()); i++) {
            User u = sampleUsers.get(i);
            if (libraryUsers.stream().noneMatch(x -> x.getId().equals(u.getId()))) {
                libraryUsers.add(u);
            }
        }

        User adminUser = userRepository.findByEmailIgnoreCase("admin@edurepo.local").orElse(sampleUsers.get(0));
        User demoUser = userRepository.findByEmailIgnoreCase("user@edurepo.local").orElse(sampleUsers.get(1));

        // 1. Bookmarks, Collections, Collection Items & Extra User Histories
        seedBookmarksAndCollections(publishedDocs, libraryUsers, adminUser, demoUser, anchors);

        // 2. Submitter Requests
        seedSubmitterRequests(sampleUsers, adminUser);

        // 3. Document Reports
        seedDocumentReports(publishedDocs, sampleUsers, adminUser);

        // 4. Workflow Documents (DRAFT, SUBMITTED, UNDER_REVIEW, REVISION_REQUIRED, RESUBMITTED, APPROVED, REJECTED, ARCHIVED)
        List<Document> workflowDocs = seedWorkflowDocuments(publishedDocs, sampleUsers, adminUser);

        // 5. Notifications
        seedNotifications(publishedDocs, workflowDocs, sampleUsers, adminUser, demoUser);

        // 6. Audit Logs
        seedAuditLogs(publishedDocs, libraryUsers, anchors);
    }

    private void seedBookmarksAndCollections(List<Document> publishedDocs,
                                             List<User> libraryUsers,
                                             User adminUser,
                                             User demoUser,
                                             TimeAnchors anchors) {
        int docCount = publishedDocs.size();
        for (int uIdx = 0; uIdx < libraryUsers.size(); uIdx++) {
            User user = libraryUsers.get(uIdx);
            boolean isPrimaryDemo = user.getId().equals(demoUser.getId()) || user.getId().equals(adminUser.getId());
            int bookmarkTarget = isPrimaryDemo ? 16 : 8;

            for (int j = 0; j < bookmarkTarget && j < docCount; j++) {
                Document doc = publishedDocs.get(Math.floorMod(uIdx * 7 + j * 5, docCount));
                if (!bookmarkRepository.existsByUserIdAndDocumentId(user.getId(), doc.getId())) {
                    Bookmark bm = new Bookmark();
                    bm.setUser(user);
                    bm.setDocument(doc);
                    bookmarkRepository.save(bm);
                }
            }

            int viewTarget = isPrimaryDemo ? 26 : 16;
            for (int j = 0; j < viewTarget && j < docCount; j++) {
                Document doc = publishedDocs.get(Math.floorMod(uIdx * 5 + j * 3, docCount));
                if (viewHistoryRepository.findByUserIdAndDocumentId(user.getId(), doc.getId()).isEmpty()) {
                    DocumentViewHistory vh = new DocumentViewHistory();
                    vh.setUser(user);
                    vh.setDocument(doc);
                    PeriodBucket b = (j % 3 == 0) ? PeriodBucket.TODAY : PeriodBucket.LAST_30_DAYS_PREV_MONTH;
                    vh.setViewedAt(pickStorageDateTime(anchors, b, uIdx * 31L + j));
                    viewHistoryRepository.save(vh);
                }
            }

            int dlTarget = isPrimaryDemo ? 14 : 7;
            for (int j = 0; j < dlTarget && j < docCount; j++) {
                Document doc = publishedDocs.get(Math.floorMod(uIdx * 11 + j * 4, docCount));
                if (downloadHistoryRepository.findByUserIdAndDocumentId(user.getId(), doc.getId()).isEmpty()) {
                    DocumentDownloadHistory dh = new DocumentDownloadHistory();
                    dh.setUser(user);
                    dh.setDocument(doc);
                    PeriodBucket b = (j % 2 == 0) ? PeriodBucket.TODAY : PeriodBucket.RECENT_DAYS_THIS_MONTH;
                    dh.setDownloadedAt(pickStorageDateTime(anchors, b, uIdx * 43L + j));
                    dh.setDownloadCount(1 + (j % 4));
                    downloadHistoryRepository.save(dh);
                }
            }

            int collectionQuota = user.getId().equals(demoUser.getId()) ? 5
                    : (user.getId().equals(adminUser.getId()) ? 4 : (uIdx < 18 ? 2 : 0));
            for (int cIdx = 0; cIdx < collectionQuota; cIdx++) {
                String colName = COLLECTION_TEMPLATES[(uIdx + cIdx) % COLLECTION_TEMPLATES.length]
                        + (cIdx >= 2 ? " #" + (cIdx + 1) : "");
                DocumentCollection col;
                if (collectionRepository.existsByOwnerIdAndNameIgnoreCase(user.getId(), colName)) {
                    col = collectionRepository.findByOwnerIdOrderByUpdatedAtDesc(user.getId()).stream()
                            .filter(existing -> colName.equalsIgnoreCase(existing.getName()))
                            .findFirst()
                            .orElse(null);
                } else {
                    DocumentCollection newCol = new DocumentCollection();
                    newCol.setOwner(user);
                    newCol.setName(colName);
                    newCol.setDescription("Bộ sưu tập học liệu phục vụ học tập và nghiên cứu môn " + colName.toLowerCase());
                    col = collectionRepository.save(newCol);
                }
                if (col != null) {
                    int itemsCount = 6 + ((uIdx + cIdx) % 3);
                    for (int k = 0; k < itemsCount && k < docCount; k++) {
                        Document doc = publishedDocs.get(Math.floorMod(uIdx * 13 + cIdx * 7 + k * 9, docCount));
                        if (collectionItemRepository.findByCollectionIdAndDocumentId(col.getId(), doc.getId()).isEmpty()) {
                            CollectionItem item = new CollectionItem();
                            item.setCollection(col);
                            item.setDocument(doc);
                            collectionItemRepository.save(item);
                        }
                    }
                }
            }
        }
    }

    private void seedSubmitterRequests(List<User> sampleUsers, User adminUser) {
        String[] reasons = {
                "Tôi là giảng viên thỉnh giảng muốn đóng góp bộ bài giảng và đề thi mẫu cho sinh viên tham khảo.",
                "Nhóm nghiên cứu của chúng tôi có nhiều báo cáo chuyên đề AI và Khoa học dữ liệu muốn chia sẻ công khai.",
                "Tôi đang làm trợ giảng bộ môn Kỹ thuật Phần mềm, muốn đăng tải tài liệu hướng dẫn thực hành lab.",
                "Là học viên cao học, tôi muốn đóng góp các bản tổng hợp lý thuyết và tài liệu tham khảo môn học.",
                "Tôi có bộ slide và bài tập thực hành môn Mạng máy tính đã biên soạn chi tiết theo chương trình mới.",
                "Xin cấp quyền đăng tải để chia sẻ tài liệu ôn tập Tiếng Anh chuyên ngành và đề mẫu chuẩn đầu ra."
        };
        String[] rejectionReasons = {
                "Hồ sơ chưa nêu rõ minh chứng chuyên môn hoặc đơn vị công tác hiện tại.",
                "Tài liệu dự kiến đóng góp trùng lặp với học liệu đã được xuất bản trên hệ thống.",
                "Mô tả mục đích đóng góp quá ngắn, vui lòng bổ sung danh mục môn học dự kiến.",
                "Tài khoản chưa hoàn thiện thông tin liên hệ và đơn vị đào tạo trong hồ sơ cá nhân."
        };

        int totalRequests = Math.min(18, Math.max(0, sampleUsers.size() - 30));
        for (int i = 0; i < totalRequests; i++) {
            User requester = sampleUsers.get(30 + i);
            if (!submitterRequestRepository.findByRequesterIdOrderByCreatedAtDesc(requester.getId()).isEmpty()) {
                continue;
            }
            SubmitterRequest req = new SubmitterRequest();
            req.setRequester(requester);
            req.setReason(reasons[i % reasons.length]);
            if (i < 7) {
                req.setStatus(SubmitterRequestStatus.PENDING);
            } else if (i < 14) {
                req.setStatus(SubmitterRequestStatus.APPROVED);
                req.setReviewedBy(adminUser);
                req.setReviewedAt(LocalDateTime.now().minusDays(2 + i));
            } else {
                req.setStatus(SubmitterRequestStatus.REJECTED);
                req.setReviewedBy(adminUser);
                req.setReviewedAt(LocalDateTime.now().minusDays(4 + i));
                req.setRejectionReason(rejectionReasons[(i - 14) % rejectionReasons.length]);
            }
            submitterRequestRepository.save(req);
        }
    }

    private void seedDocumentReports(List<Document> publishedDocs, List<User> sampleUsers, User adminUser) {
        DocumentReportReason[] reasons = DocumentReportReason.values();
        String[] descriptions = {
                "Một số trang cuối trong tệp PDF bị mờ nhẹ và khó đọc công thức toán học.",
                "Tài liệu được gắn nhầm sang chuyên mục khác với nội dung thực tế bên trong.",
                "Nội dung tài liệu trùng khớp phần lớn với một bản giảng đã xuất bản trước đó.",
                "Có đoạn trích dẫn chưa ghi rõ nguồn tài liệu tham khảo gốc ở chương 3.",
                "Tệp đính kèm có biểu mẫu tham khảo chưa đầy đủ trang phụ lục.",
                "Đề nghị ban biên tập rà soát lại phần bản quyền và cấp phép chia sẻ học liệu."
        };

        int reportCount = Math.min(24, publishedDocs.size());
        for (int i = 0; i < reportCount; i++) {
            Document doc = publishedDocs.get(Math.floorMod(i * 5 + 2, publishedDocs.size()));
            User reporter = sampleUsers.get(Math.floorMod(25 + i * 3, sampleUsers.size()));
            DocumentReportReason reason = reasons[i % reasons.length];

            if (reportRepository.existsByDocumentIdAndReporterIdAndReason(doc.getId(), reporter.getId(), reason)) {
                continue;
            }

            DocumentReport report = new DocumentReport();
            report.setDocument(doc);
            report.setReporter(reporter);
            report.setReason(reason);
            report.setDescription(descriptions[i % descriptions.length]);

            if (i < 8) {
                report.setStatus(DocumentReportStatus.PENDING);
            } else if (i < 13) {
                report.setStatus(DocumentReportStatus.UNDER_REVIEW);
                report.setHandledBy(adminUser);
            } else if (i < 20) {
                report.setStatus(DocumentReportStatus.RESOLVED);
                report.setHandledBy(adminUser);
                report.setHandledAt(LocalDateTime.now().minusDays(1 + (i % 7)));
            } else {
                report.setStatus(DocumentReportStatus.IGNORED);
                report.setHandledBy(adminUser);
                report.setHandledAt(LocalDateTime.now().minusDays(2 + (i % 5)));
            }
            reportRepository.save(report);
        }
    }

    private List<Document> seedWorkflowDocuments(List<Document> publishedDocs, List<User> sampleUsers, User adminUser) {
        record WorkflowTemplate(String title, DocumentStatus status, LearningResourceType type, EducationLevel level) {
        }

        List<WorkflowTemplate> templates = List.of(
                // 4 DRAFT
                new WorkflowTemplate("[Bản nháp] Giáo trình Kiến trúc Microservices với Spring Boot 4", DocumentStatus.DRAFT, LearningResourceType.TEXTBOOK, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Bản nháp] Tài liệu thực hành Docker & Kubernetes cơ bản", DocumentStatus.DRAFT, LearningResourceType.GUIDE, EducationLevel.INTERMEDIATE),
                new WorkflowTemplate("[Bản nháp] Đề cương ôn tập Học máy ứng dụng trong Y sinh", DocumentStatus.DRAFT, LearningResourceType.LECTURE_NOTES, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Bản nháp] Bộ bài tập Ngữ pháp Tiếng Anh học thuật IELTS 7.0+", DocumentStatus.DRAFT, LearningResourceType.EXERCISE, EducationLevel.INTERMEDIATE),
                // 5 SUBMITTED
                new WorkflowTemplate("[Chờ duyệt] Phân tích thiết kế hệ thống phân tán chịu lỗi", DocumentStatus.SUBMITTED, LearningResourceType.TEXTBOOK, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Chờ duyệt] Bài giảng Cấu trúc dữ liệu và Giải thuật nâng cao", DocumentStatus.SUBMITTED, LearningResourceType.LECTURE_NOTES, EducationLevel.INTERMEDIATE),
                new WorkflowTemplate("[Chờ duyệt] Slide Trình bày Thị giác máy tính & Transformer", DocumentStatus.SUBMITTED, LearningResourceType.PRESENTATION, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Chờ duyệt] Hướng dẫn xây dựng hệ thống RAG với Vector Database", DocumentStatus.SUBMITTED, LearningResourceType.GUIDE, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Chờ duyệt] Tuyển tập đề thi thử An toàn bảo mật thông tin", DocumentStatus.SUBMITTED, LearningResourceType.EXERCISE, EducationLevel.INTERMEDIATE),
                // 4 UNDER_REVIEW
                new WorkflowTemplate("[Đang duyệt] Nghiên cứu tối ưu hóa truy vấn SQL quy mô lớn", DocumentStatus.UNDER_REVIEW, LearningResourceType.RESEARCH_PAPER, EducationLevel.ADVANCED),
                new WorkflowTemplate("[Đang duyệt] Giáo trình Lập trình Web hiện đại với Java & Thymeleaf", DocumentStatus.UNDER_REVIEW, LearningResourceType.TEXTBOOK, EducationLevel.BEGINNER),
                new WorkflowTemplate("[Đang duyệt] Phương pháp giảng dạy Giao tiếp Tiếng Anh chuyên ngành", DocumentStatus.UNDER_REVIEW, LearningResourceType.RESEARCH_PAPER, EducationLevel.INTERMEDIATE),
                new WorkflowTemplate("[Đang duyệt] Tổng quan Mạng nơ-ron đồ thị (Graph Neural Networks)", DocumentStatus.UNDER_REVIEW, LearningResourceType.RESEARCH_PAPER, EducationLevel.ADVANCED),
                // 4 REVISION_REQUIRED
                new WorkflowTemplate("[Cần sửa] Bài tập lớn Thiết kế cơ sở dữ liệu quan hệ chuẩn 3NF", DocumentStatus.REVISION_REQUIRED, LearningResourceType.EXERCISE, EducationLevel.BEGINNER),
                new WorkflowTemplate("[Cần sửa] Slide Nhập môn Trí tuệ nhân tạo và Tìm kiếm Heuristic", DocumentStatus.REVISION_REQUIRED, LearningResourceType.PRESENTATION, EducationLevel.BEGINNER),
                new WorkflowTemplate("[Cần sửa] Hướng dẫn triển khai CI/CD tự động cho dự án Maven", DocumentStatus.REVISION_REQUIRED, LearningResourceType.GUIDE, EducationLevel.INTERMEDIATE),
                new WorkflowTemplate("[Cần sửa] Tài liệu Biên dịch và Xử lý ngôn ngữ tự nhiên tiếng Việt", DocumentStatus.REVISION_REQUIRED, LearningResourceType.LECTURE_NOTES, EducationLevel.ADVANCED),
                // 2 RESUBMITTED
                new WorkflowTemplate("[Nộp lại] Thiết kế API RESTful bảo mật chuẩn OAuth2 & JWT (v2)", DocumentStatus.RESUBMITTED, LearningResourceType.GUIDE, EducationLevel.INTERMEDIATE),
                new WorkflowTemplate("[Nộp lại] Mô hình dự báo chuỗi thời gian bằng LSTM & Attention (v2)", DocumentStatus.RESUBMITTED, LearningResourceType.RESEARCH_PAPER, EducationLevel.ADVANCED),
                // 2 APPROVED
                new WorkflowTemplate("[Đã duyệt] Giáo trình Nhập môn Khoa học dữ liệu & Python", DocumentStatus.APPROVED, LearningResourceType.TEXTBOOK, EducationLevel.BEGINNER),
                new WorkflowTemplate("[Đã duyệt] Kỹ năng đọc hiểu văn bản học thuật Tiếng Anh", DocumentStatus.APPROVED, LearningResourceType.TEXTBOOK, EducationLevel.INTERMEDIATE),
                // 2 REJECTED
                new WorkflowTemplate("[Từ chối] Tổng hợp ghi chú bài giảng chưa biên tập hoàn chỉnh", DocumentStatus.REJECTED, LearningResourceType.OTHER, EducationLevel.ALL_LEVELS),
                new WorkflowTemplate("[Từ chối] Slide bài tập nhóm thiếu trích dẫn nguồn số liệu", DocumentStatus.REJECTED, LearningResourceType.PRESENTATION, EducationLevel.BEGINNER),
                // 1 ARCHIVED
                new WorkflowTemplate("[Lưu trữ] Đề cương môn học Công nghệ phần mềm khóa 2021", DocumentStatus.ARCHIVED, LearningResourceType.LECTURE_NOTES, EducationLevel.ALL_LEVELS)
        );

        List<Document> allExisting = documentRepository.findAll();
        Map<String, Document> byTitle = new HashMap<>();
        for (Document d : allExisting) {
            if (d.getTitle() != null) {
                byTitle.put(d.getTitle(), d);
            }
        }

        List<Category> categories = categoryRepository.findAll();
        List<Department> departments = departmentRepository.findAll();
        List<Document> result = new ArrayList<>();

        for (int i = 0; i < templates.size(); i++) {
            WorkflowTemplate tpl = templates.get(i);
            Document existing = byTitle.get(tpl.title());
            if (existing != null) {
                result.add(existing);
                continue;
            }

            Document templateFileSource = publishedDocs.stream()
                    .filter(d -> d.getFilePath() != null && !d.getFilePath().isBlank())
                    .skip(i % Math.max(1, publishedDocs.size()))
                    .findFirst()
                    .orElse(publishedDocs.get(0));

            User submitter = sampleUsers.get(10 + (i % 15));
            User reviewer = sampleUsers.get(i % 10);

            Document doc = new Document();
            doc.setTitle(tpl.title());
            doc.setDescription("Học liệu mẫu phục vụ kiểm thử và trình diễn quy trình nghiệp vụ (" + tpl.status().getLabel() + ").");
            doc.setSummary("Tóm tắt học thuật của tài liệu: " + tpl.title());
            doc.setAuthorName(submitter.getFullName());
            doc.setFileName(templateFileSource.getFileName() != null ? templateFileSource.getFileName() : "sample-document.pdf");
            doc.setFilePath(templateFileSource.getFilePath());
            doc.setFileType(templateFileSource.getFileType() != null ? templateFileSource.getFileType() : "application/pdf");
            doc.setFileSize(templateFileSource.getFileSize() != null ? templateFileSource.getFileSize() : 256_000L);
            doc.setStatus(tpl.status());
            doc.setLearningResourceType(tpl.type());
            doc.setEducationLevel(tpl.level());
            doc.setLicenseType(LicenseType.CC_BY_NC);
            doc.setLanguageCode(tpl.title().contains("Tiếng Anh") ? "en" : "vi");
            doc.setCreatedBy(submitter);
            if (!categories.isEmpty()) {
                doc.setCategory(categories.get(i % categories.size()));
            }
            if (!departments.isEmpty()) {
                doc.setDepartment(departments.get(i % departments.size()));
            }
            doc.setKeywords(generateKeywords(doc));

            LocalDateTime now = LocalDateTime.now();
            if (tpl.status() != DocumentStatus.DRAFT) {
                doc.setSubmittedAt(now.minusDays(1 + (i % 12)));
            }
            if (tpl.status() == DocumentStatus.ARCHIVED) {
                doc.setPublishedAt(now.minusMonths(8));
                doc.setViewCount(420);
                doc.setDownloadCount(115);
            }

            Document saved = documentRepository.save(doc);
            result.add(saved);

            // Create version(s)
            if (tpl.status() == DocumentStatus.RESUBMITTED) {
                saveVersion(saved, 1, false, "Nộp bản thảo lần đầu", submitter);
                saveVersion(saved, 2, true, "Đã chỉnh sửa bố cục, bổ sung ví dụ và tài liệu tham khảo theo góp ý kiểm duyệt", submitter);
            } else {
                saveVersion(saved, 1, true, "Phiên bản khởi tạo ban đầu", submitter);
            }

            // Create approval history matching workflow state
            seedApprovalHistoryForWorkflowDoc(saved, submitter, reviewer, adminUser);
        }

        return result;
    }

    private void saveVersion(Document doc, int versionNumber, boolean current, String note, User creator) {
        DocumentVersion ver = new DocumentVersion();
        ver.setDocument(doc);
        ver.setVersionNumber(versionNumber);
        ver.setFileName(doc.getFileName());
        ver.setFilePath(doc.getFilePath() != null ? doc.getFilePath() : "sample/dummy.pdf");
        ver.setFileType(doc.getFileType());
        ver.setFileSize(doc.getFileSize());
        // Versions refer to the stored bytes, including sample workflow documents.
        // Never fabricate an integrity checksum from document metadata.
        if (doc.getFilePath() != null) {
            ver.setChecksum(fileStorageService.checksum(doc.getFilePath()));
        }
        ver.setChangeNote(note);
        ver.setCurrentVersion(current);
        ver.setCreatedBy(creator);
        versionRepository.save(ver);
    }

    private void seedApprovalHistoryForWorkflowDoc(Document doc, User submitter, User reviewer, User adminUser) {
        DocumentStatus status = doc.getStatus();
        if (status == DocumentStatus.DRAFT) {
            return;
        }
        recordHistory(doc, submitter, ReviewAction.SUBMITTED, DocumentStatus.DRAFT, DocumentStatus.SUBMITTED,
                "Tác giả gửi tài liệu lên hàng đợi kiểm duyệt.", null, null, null);

        if (status == DocumentStatus.SUBMITTED) {
            return;
        }
        recordHistory(doc, reviewer, ReviewAction.START_REVIEW, DocumentStatus.SUBMITTED, DocumentStatus.UNDER_REVIEW,
                "Giảng viên tiếp nhận hồ sơ và bắt đầu chấm điểm theo Rubric.", null, null, null);

        if (status == DocumentStatus.UNDER_REVIEW) {
            return;
        }
        if (status == DocumentStatus.REVISION_REQUIRED || status == DocumentStatus.RESUBMITTED) {
            recordHistory(doc, reviewer, ReviewAction.REVISION_REQUESTED, DocumentStatus.UNDER_REVIEW, DocumentStatus.REVISION_REQUIRED,
                    "Cần bổ sung mục lục chi tiết, kiểm tra lại công thức ở Chương 2 và bổ sung trích dẫn nguồn.",
                    3, 4, 3);
            if (status == DocumentStatus.RESUBMITTED) {
                recordHistory(doc, submitter, ReviewAction.RESUBMITTED, DocumentStatus.REVISION_REQUIRED, DocumentStatus.RESUBMITTED,
                        "Đã cập nhật phiên bản v2 theo đầy đủ góp ý của giảng viên kiểm duyệt.", null, null, null);
            }
            return;
        }
        if (status == DocumentStatus.APPROVED) {
            recordHistory(doc, reviewer, ReviewAction.APPROVED, DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED,
                    "Nội dung học thuật đạt chuẩn, trình bày mạch lạc, đủ điều kiện công bố.",
                    5, 5, 4);
            return;
        }
        if (status == DocumentStatus.REJECTED) {
            recordHistory(doc, reviewer, ReviewAction.REJECTED, DocumentStatus.UNDER_REVIEW, DocumentStatus.REJECTED,
                    "Tài liệu chưa đạt yêu cầu tối thiểu về trích dẫn học thuật và tính đầy đủ của nội dung.",
                    2, 2, 2);
            return;
        }
        if (status == DocumentStatus.ARCHIVED) {
            recordHistory(doc, reviewer, ReviewAction.APPROVED, DocumentStatus.UNDER_REVIEW, DocumentStatus.APPROVED,
                    "Đạt chuẩn xuất bản.", 4, 4, 4);
            recordHistory(doc, adminUser, ReviewAction.PUBLISHED, DocumentStatus.APPROVED, DocumentStatus.PUBLISHED,
                    "Xuất bản lên kho học liệu công khai.", null, null, null);
            recordHistory(doc, adminUser, ReviewAction.ARCHIVED, DocumentStatus.PUBLISHED, DocumentStatus.ARCHIVED,
                    "Chuyển lưu trữ do đã có phiên bản chương trình đào tạo mới thay thế.", null, null, null);
        }
    }

    private void recordHistory(Document doc,
                               User actor,
                               ReviewAction action,
                               DocumentStatus oldStatus,
                               DocumentStatus newStatus,
                               String comment,
                               Integer contentScore,
                               Integer teachingScore,
                               Integer easeScore) {
        ApprovalHistory h = new ApprovalHistory();
        h.setDocument(doc);
        h.setReviewer(actor);
        h.setAction(action);
        h.setOldStatus(oldStatus);
        h.setNewStatus(newStatus);
        h.setComment(comment);
        h.setContentQualityScore(contentScore);
        h.setTeachingEffectivenessScore(teachingScore);
        h.setEaseOfUseScore(easeScore);
        approvalHistoryRepository.save(h);
    }

    private void seedNotifications(List<Document> publishedDocs,
                                   List<Document> workflowDocs,
                                   List<User> sampleUsers,
                                   User adminUser,
                                   User demoUser) {
        jdbcTemplate.update("DELETE FROM notifications WHERE event_key LIKE ?", SAMPLE_NOTIF_KEY_PREFIX + "%");

        List<Document> pool = !workflowDocs.isEmpty() ? workflowDocs : publishedDocs;
        NotificationType[] types = {
                NotificationType.DOCUMENT_SUBMITTED,
                NotificationType.DOCUMENT_UNDER_REVIEW,
                NotificationType.DOCUMENT_REVISION_REQUIRED,
                NotificationType.DOCUMENT_APPROVED,
                NotificationType.DOCUMENT_PUBLISHED,
                NotificationType.SUBMITTER_REQUEST_CREATED,
                NotificationType.ADMIN_MESSAGE
        };
        NotificationLevel[] levels = {
                NotificationLevel.NORMAL,
                NotificationLevel.IMPORTANT,
                NotificationLevel.URGENT
        };

        for (int i = 0; i < 48; i++) {
            User recipient;
            if (i < 16) {
                recipient = adminUser;
            } else if (i < 30) {
                recipient = demoUser;
            } else {
                recipient = sampleUsers.get((i - 30) % Math.min(20, sampleUsers.size()));
            }
            User sender = (i % 5 == 0) ? null : sampleUsers.get(i % Math.min(15, sampleUsers.size()));
            Document refDoc = pool.get(i % pool.size());
            NotificationType type = types[i % types.length];
            NotificationLevel level = levels[i % levels.length];

            Notification n = new Notification();
            n.setRecipient(recipient);
            n.setSender(sender);
            n.setType(type);
            n.setLevel(level);
            n.setDocumentId(refDoc.getId());
            n.setEventKey(SAMPLE_NOTIF_KEY_PREFIX + i);
            n.setTitle(buildNotificationTitle(type, i));
            n.setMessage("Cập nhật liên quan đến học liệu \"" + truncate(refDoc.getTitle(), 100) + "\". Vui lòng kiểm tra chi tiết trên hệ thống.");
            LocalDateTime sendTime = LocalDateTime.now().minusHours(i * 3L + 1);
            n.setSendAt(sendTime);
            boolean isRead = (i % 3 == 0);
            n.setRead(isRead);
            if (isRead) {
                n.setReadAt(sendTime.plusMinutes(25));
            }
            notificationRepository.save(n);
        }
    }

    private String buildNotificationTitle(NotificationType type, int index) {
        return switch (type) {
            case DOCUMENT_SUBMITTED -> "Học liệu mới chờ kiểm duyệt #" + (index + 1);
            case DOCUMENT_UNDER_REVIEW -> "Học liệu đã được tiếp nhận thẩm định";
            case DOCUMENT_REVISION_REQUIRED -> "Yêu cầu chỉnh sửa học liệu theo góp ý";
            case DOCUMENT_APPROVED -> "Học liệu đã đạt chuẩn phê duyệt";
            case DOCUMENT_PUBLISHED -> "Học liệu mới đã được công bố công khai";
            case SUBMITTER_REQUEST_CREATED -> "Đơn xin cấp quyền đóng góp học liệu mới";
            case ADMIN_MESSAGE -> "Thông báo từ Ban quản trị EduRepo";
            default -> "Thông báo hệ thống EduRepo";
        };
    }

    private void seedAuditLogs(List<Document> publishedDocs, List<User> libraryUsers, TimeAnchors anchors) {
        jdbcTemplate.update("DELETE FROM audit_logs WHERE user_agent = ?", SAMPLE_AUDIT_USER_AGENT);

        AuditAction[] actions = {
                AuditAction.HOME_VIEWED,
                AuditAction.REPOSITORY_VIEWED,
                AuditAction.DOCUMENT_DETAIL_VIEWED,
                AuditAction.DOCUMENT_DOWNLOADED,
                AuditAction.LOGIN_SUCCESS,
                AuditAction.LOGIN_FAILURE,
                AuditAction.BOOKMARK_SAVED,
                AuditAction.DOCUMENT_SUBMITTED,
                AuditAction.DOCUMENT_REVIEW_STARTED,
                AuditAction.DOCUMENT_APPROVED,
                AuditAction.DOCUMENT_REVISION_REQUESTED,
                AuditAction.DOCUMENT_REJECTED,
                AuditAction.DOCUMENT_PUBLISHED,
                AuditAction.DOCUMENT_REPORTED,
                AuditAction.USER_ROLE_CHANGED,
                AuditAction.SYSTEM_NOTIFICATION_SENT
        };

        String sql = "INSERT INTO audit_logs "
                + "(occurred_at, actor_id, actor_name, actor_identifier, actor_roles, action, target_type, target_id, target_name, description, result, ip_address, user_agent) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        List<Object[]> rows = new ArrayList<>(320);
        for (int i = 0; i < 320; i++) {
            User actor = libraryUsers.get(i % libraryUsers.size());
            Document doc = publishedDocs.get(i % publishedDocs.size());
            AuditAction action = actions[i % actions.length];
            AuditResult result = (action == AuditAction.LOGIN_FAILURE || (i % 17 == 0))
                    ? AuditResult.FAILURE
                    : AuditResult.SUCCESS;

            AuditTargetType targetType = switch (action) {
                case HOME_VIEWED, REPOSITORY_VIEWED -> AuditTargetType.PAGE;
                case LOGIN_SUCCESS, LOGIN_FAILURE -> AuditTargetType.LOGIN;
                case USER_ROLE_CHANGED -> AuditTargetType.USER;
                case SYSTEM_NOTIFICATION_SENT -> AuditTargetType.NOTIFICATION;
                case BOOKMARK_SAVED -> AuditTargetType.BOOKMARK;
                case DOCUMENT_APPROVED, DOCUMENT_REVISION_REQUESTED, DOCUMENT_REJECTED, DOCUMENT_REVIEW_STARTED -> AuditTargetType.REVIEW;
                default -> AuditTargetType.DOCUMENT;
            };

            PeriodBucket bucket = (i < 80) ? PeriodBucket.TODAY
                    : (i < 160 ? PeriodBucket.RECENT_DAYS_THIS_MONTH
                    : (i < 240 ? PeriodBucket.LAST_30_DAYS_PREV_MONTH : PeriodBucket.EARLIER_PREV_MONTH));
            LocalDateTime occurredAt = pickStorageDateTime(anchors, bucket, i * 197L + 13L);

            String rolesStr = actor.getRoles().stream()
                    .map(r -> r.getName().name())
                    .sorted()
                    .reduce((a, b) -> a + "," + b)
                    .orElse("USER");

            Long targetId = (targetType == AuditTargetType.USER) ? actor.getId()
                    : (targetType == AuditTargetType.PAGE || targetType == AuditTargetType.LOGIN ? null : doc.getId());
            String targetName = (targetType == AuditTargetType.USER) ? actor.getEmail()
                    : (targetType == AuditTargetType.PAGE ? "Kho học liệu EduRepo"
                    : (targetType == AuditTargetType.LOGIN ? actor.getEmail() : truncate(doc.getTitle(), 240)));

            rows.add(new Object[]{
                    Timestamp.valueOf(occurredAt),
                    actor.getId(),
                    actor.getFullName(),
                    actor.getEmail(),
                    rolesStr,
                    action.name(),
                    targetType.name(),
                    targetId,
                    targetName,
                    action.getLabel() + " (" + result.getLabel() + ")",
                    result.name(),
                    "10.24." + ((i * 7) % 250) + "." + (10 + (i % 200)),
                    SAMPLE_AUDIT_USER_AGENT
            });
        }

        jdbcTemplate.batchUpdate(sql, rows, JDBC_BATCH_SIZE, (ps, row) -> {
            ps.setTimestamp(1, (Timestamp) row[0]);
            ps.setLong(2, (Long) row[1]);
            ps.setString(3, (String) row[2]);
            ps.setString(4, (String) row[3]);
            ps.setString(5, (String) row[4]);
            ps.setString(6, (String) row[5]);
            ps.setString(7, (String) row[6]);
            if (row[7] != null) {
                ps.setLong(8, (Long) row[7]);
            } else {
                ps.setNull(8, Types.BIGINT);
            }
            ps.setString(9, (String) row[8]);
            ps.setString(10, (String) row[9]);
            ps.setString(11, (String) row[10]);
            ps.setString(12, (String) row[11]);
            ps.setString(13, (String) row[12]);
        });
    }

    private TimeAnchors buildTimeAnchors() {
        ZonedDateTime nowZoned = ZonedDateTime.now(clock).withZoneSameInstant(appZoneId);
        LocalDate today = nowZoned.toLocalDate();
        ZonedDateTime dayStart = today.atStartOfDay(appZoneId);
        ZonedDateTime dayEndForSeed = nowZoned.isAfter(dayStart.plusMinutes(3))
                ? nowZoned.minusSeconds(30)
                : dayStart.plusMinutes(5);

        ZonedDateTime weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(appZoneId);
        ZonedDateTime monthStart = today.withDayOfMonth(1).atStartOfDay(appZoneId);
        ZonedDateTime prevMonthStart = monthStart.minusMonths(1);

        int quarterFirstMonth = ((today.getMonthValue() - 1) / 3) * 3 + 1;
        ZonedDateTime quarterStart = today.withMonth(quarterFirstMonth).withDayOfMonth(1).atStartOfDay(appZoneId);
        ZonedDateTime prevQuarterStart = quarterStart.minusMonths(3);

        ZonedDateTime yearStart = today.withDayOfYear(1).atStartOfDay(appZoneId);
        ZonedDateTime prevYearStart = yearStart.minusYears(1);

        return new TimeAnchors(
                dayStart,
                dayEndForSeed,
                weekStart,
                monthStart,
                prevMonthStart,
                quarterStart,
                prevQuarterStart,
                yearStart,
                prevYearStart
        );
    }

    private LocalDateTime pickStorageDateTime(TimeAnchors a, PeriodBucket bucket, long seed) {
        ZonedDateTime rangeStart;
        ZonedDateTime rangeEnd;

        ZonedDateTime last7Start = a.dayStart().minusDays(6);
        ZonedDateTime last30Start = a.dayStart().minusDays(29);

        switch (bucket) {
            case TODAY -> {
                int slot = Math.floorMod(seed, 4);
                if (slot == 0) {
                    // LAST_1_HOUR / LAST_6_HOURS
                    ZonedDateTime recentStart = a.dayEndForSeed().minusMinutes(50);
                    rangeStart = recentStart.isAfter(a.dayStart()) ? recentStart : a.dayStart();
                    rangeEnd = a.dayEndForSeed();
                } else if (slot == 1) {
                    // TODAY_MORNING (06:00 - 12:00)
                    rangeStart = a.dayStart().plusHours(6).plusMinutes(15);
                    rangeEnd = a.dayStart().plusHours(11).plusMinutes(45);
                } else if (slot == 2) {
                    // TODAY_AFTERNOON (12:00 - 18:00)
                    rangeStart = a.dayStart().plusHours(12).plusMinutes(15);
                    rangeEnd = a.dayStart().plusHours(17).plusMinutes(45);
                } else {
                    // TODAY_EVENING (18:00 - 24:00)
                    rangeStart = a.dayStart().plusHours(18).plusMinutes(15);
                    rangeEnd = a.dayStart().plusHours(23).plusMinutes(45);
                }
            }
            case RECENT_DAYS_THIS_MONTH -> {
                ZonedDateTime start = a.monthStart().isAfter(last7Start) ? a.monthStart() : last7Start;
                if (start.isBefore(a.dayStart().minusMinutes(5))) {
                    rangeStart = start;
                    rangeEnd = a.dayStart().minusMinutes(2);
                } else {
                    rangeStart = a.dayStart();
                    rangeEnd = a.dayEndForSeed();
                }
            }
            case EARLIER_THIS_MONTH -> {
                ZonedDateTime end = a.monthStart().isAfter(last7Start) ? a.monthStart() : last7Start;
                if (a.monthStart().isBefore(end.minusMinutes(5))) {
                    rangeStart = a.monthStart();
                    rangeEnd = end.minusMinutes(2);
                } else if (a.monthStart().isBefore(a.dayStart().minusMinutes(5))) {
                    rangeStart = a.monthStart();
                    rangeEnd = a.dayStart().minusMinutes(2);
                } else {
                    rangeStart = a.dayStart();
                    rangeEnd = a.dayEndForSeed();
                }
            }
            case LAST_7_DAYS_PREV_MONTH -> {
                if (last7Start.isBefore(a.monthStart().minusMinutes(5))) {
                    rangeStart = last7Start;
                    rangeEnd = a.monthStart().minusMinutes(2);
                } else {
                    rangeStart = a.prevMonthStart();
                    rangeEnd = a.monthStart().minusMinutes(2);
                }
            }
            case LAST_30_DAYS_PREV_MONTH -> {
                ZonedDateTime start = a.prevMonthStart().isAfter(last30Start) ? a.prevMonthStart() : last30Start;
                ZonedDateTime end = a.monthStart().isBefore(last7Start) ? a.monthStart() : last7Start;
                if (start.isBefore(end.minusMinutes(5))) {
                    rangeStart = start;
                    rangeEnd = end.minusMinutes(2);
                } else {
                    rangeStart = a.prevMonthStart();
                    rangeEnd = a.monthStart().minusMinutes(2);
                }
            }
            case EARLIER_PREV_MONTH -> {
                ZonedDateTime end = a.monthStart().isBefore(last30Start) ? a.monthStart() : last30Start;
                if (a.prevMonthStart().isBefore(end.minusMinutes(5))) {
                    rangeStart = a.prevMonthStart();
                    rangeEnd = end.minusMinutes(2);
                } else {
                    rangeStart = a.prevMonthStart();
                    rangeEnd = a.monthStart().minusMinutes(2);
                }
            }
            case EARLIER_THIS_QUARTER -> {
                if (a.quarterStart().isBefore(a.prevMonthStart().minusMinutes(5))) {
                    rangeStart = a.quarterStart();
                    rangeEnd = a.prevMonthStart().minusMinutes(2);
                } else if (a.quarterStart().isBefore(a.monthStart().minusMinutes(5))) {
                    rangeStart = a.quarterStart();
                    rangeEnd = a.monthStart().minusMinutes(2);
                } else {
                    rangeStart = a.prevQuarterStart();
                    rangeEnd = a.quarterStart().minusMinutes(2);
                }
            }
            case PREV_QUARTER -> {
                rangeStart = a.prevQuarterStart();
                rangeEnd = a.quarterStart().minusMinutes(2);
            }
            case EARLIER_THIS_YEAR -> {
                ZonedDateTime cutoff = a.quarterStart().isBefore(a.prevQuarterStart())
                        ? a.quarterStart()
                        : a.prevQuarterStart();
                if (a.yearStart().isBefore(cutoff.minusMinutes(5))) {
                    rangeStart = a.yearStart();
                    rangeEnd = cutoff.minusMinutes(2);
                } else {
                    rangeStart = a.prevYearStart().plusMonths(6);
                    rangeEnd = a.yearStart().minusMinutes(2);
                }
            }
            case PREVIOUS_YEAR -> {
                rangeStart = a.prevYearStart();
                rangeEnd = a.yearStart().minusMinutes(2);
            }
            default -> {
                rangeStart = a.dayStart();
                rangeEnd = a.dayEndForSeed();
            }
        }

        if (!rangeEnd.isAfter(rangeStart)) {
            rangeStart = a.dayStart();
            rangeEnd = a.dayEndForSeed();
        }

        long spanSeconds = Math.max(60L, Duration.between(rangeStart, rangeEnd).getSeconds());
        long offsetSeconds = Math.floorMod(seed * 2_654_435_761L, spanSeconds);
        ZonedDateTime chosen = rangeStart.plusSeconds(offsetSeconds);
        return LocalDateTime.ofInstant(chosen.toInstant(), storageZoneId);
    }

    private List<User> getOrCreateSampleReviewers() {
        Role userRole = roleRepository.findByName(RoleName.USER).orElseGet(() -> roleRepository.save(new Role(RoleName.USER)));
        Role reviewerRole = roleRepository.findByName(RoleName.REVIEWER).orElseGet(() -> roleRepository.save(new Role(RoleName.REVIEWER)));
        Role submitterRole = roleRepository.findByName(RoleName.SUBMITTER).orElseGet(() -> roleRepository.save(new Role(RoleName.SUBMITTER)));

        String sharedEncodedPassword = null;
        List<User> list = new ArrayList<>(SAMPLE_REVIEWER_ACCOUNTS.length);

        for (int i = 0; i < SAMPLE_REVIEWER_ACCOUNTS.length; i++) {
            String name = SAMPLE_REVIEWER_ACCOUNTS[i][0];
            String email = SAMPLE_REVIEWER_ACCOUNTS[i][1];
            String affiliation = SAMPLE_AFFILIATIONS[i % SAMPLE_AFFILIATIONS.length];
            String phone = String.format("09%08d", 10_000_000 + i * 13_579);
            String bio = (i < 10)
                    ? "Giảng viên / Kiểm duyệt viên chuyên môn thuộc " + affiliation + "."
                    : ((i < 25)
                    ? "Giảng viên và tác giả đóng góp học liệu tại " + affiliation + "."
                    : "Sinh viên và người học nghiên cứu học liệu tại " + affiliation + ".");

            Set<Role> targetRoles = new HashSet<>();
            targetRoles.add(userRole);
            if (i < 10) {
                targetRoles.add(reviewerRole);
            } else if (i < 25) {
                targetRoles.add(submitterRole);
            }

            User existing = userRepository.findByEmailIgnoreCase(email).orElse(null);
            if (existing != null) {
                boolean updated = false;
                if (existing.getAffiliation() == null || existing.getAffiliation().isBlank()) {
                    existing.setAffiliation(affiliation);
                    updated = true;
                }
                if (existing.getBio() == null || existing.getBio().isBlank()) {
                    existing.setBio(bio);
                    updated = true;
                }
                if (existing.getPhoneNumber() == null || existing.getPhoneNumber().isBlank()) {
                    existing.setPhoneNumber(phone);
                    updated = true;
                }
                if (existing.getRoles().size() <= 1 && targetRoles.size() > 1) {
                    Set<Role> merged = new HashSet<>(existing.getRoles());
                    merged.addAll(targetRoles);
                    existing.setRoles(merged);
                    updated = true;
                }
                list.add(updated ? userRepository.save(existing) : existing);
                continue;
            }

            if (sharedEncodedPassword == null) {
                sharedEncodedPassword = passwordEncoder.encode("User@123456");
            }
            User u = new User();
            u.setUsername(email);
            u.setEmail(email);
            u.setFullName(name);
            u.setPassword(sharedEncodedPassword);
            u.setEnabled(true);
            u.setAffiliation(affiliation);
            u.setPhoneNumber(phone);
            u.setBio(bio);
            u.setRoles(targetRoles);
            list.add(userRepository.save(u));
        }
        return list;
    }

    private void seedUserHistories(List<Document> published, List<User> reviewers, TimeAnchors anchors) {
        List<Document> topDocs = published.stream().limit(10).toList();
        if (topDocs.isEmpty() || reviewers.isEmpty()) {
            return;
        }

        for (int i = 0; i < Math.min(3, reviewers.size()); i++) {
            User user = reviewers.get(i);
            for (int j = 0; j < Math.min(5, topDocs.size()); j++) {
                Document doc = topDocs.get(j);

                if (viewHistoryRepository.findByUserIdAndDocumentId(user.getId(), doc.getId()).isEmpty()) {
                    DocumentViewHistory view = new DocumentViewHistory();
                    view.setUser(user);
                    view.setDocument(doc);
                    view.setViewedAt(pickStorageDateTime(anchors, PeriodBucket.TODAY, i * 17L + j));
                    viewHistoryRepository.save(view);
                }

                if (j % 2 == 0 && downloadHistoryRepository.findByUserIdAndDocumentId(user.getId(), doc.getId()).isEmpty()) {
                    DocumentDownloadHistory dl = new DocumentDownloadHistory();
                    dl.setUser(user);
                    dl.setDocument(doc);
                    dl.setDownloadedAt(pickStorageDateTime(anchors, PeriodBucket.TODAY, i * 29L + j));
                    dl.setDownloadCount(1 + (j % 3));
                    downloadHistoryRepository.save(dl);
                }
            }
        }
    }

    private String generateKeywords(Document doc) {
        List<String> list = new ArrayList<>();
        if (doc.getTitle() != null) {
            String[] tokens = doc.getTitle().split("[\\s,._:;()\\[\\]/-]+");
            for (String token : tokens) {
                if (token.length() >= 3 && !list.contains(token)) {
                    list.add(token);
                }
            }
        }
        if (doc.getCategory() != null && !list.contains(doc.getCategory().getName())) {
            list.add(doc.getCategory().getName());
        }
        if (doc.getDepartment() != null && !list.contains(doc.getDepartment().getName())) {
            list.add(doc.getDepartment().getName());
        }
        return String.join(", ", list);
    }

    private String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen - 3) + "...";
    }

    private enum PeriodBucket {
        TODAY("today"),
        RECENT_DAYS_THIS_MONTH("rcmo"),
        EARLIER_THIS_MONTH("emo"),
        LAST_7_DAYS_PREV_MONTH("l7pm"),
        LAST_30_DAYS_PREV_MONTH("l30pm"),
        EARLIER_PREV_MONTH("epm"),
        EARLIER_THIS_QUARTER("eqtr"),
        PREV_QUARTER("pqtr"),
        EARLIER_THIS_YEAR("eyr"),
        PREVIOUS_YEAR("pyr");

        private final String tag;

        PeriodBucket(String tag) {
            this.tag = tag;
        }

        String tag() {
            return tag;
        }
    }

    private record TimeAnchors(
            ZonedDateTime dayStart,
            ZonedDateTime dayEndForSeed,
            ZonedDateTime weekStart,
            ZonedDateTime monthStart,
            ZonedDateTime prevMonthStart,
            ZonedDateTime quarterStart,
            ZonedDateTime prevQuarterStart,
            ZonedDateTime yearStart,
            ZonedDateTime prevYearStart
    ) {
    }
}
