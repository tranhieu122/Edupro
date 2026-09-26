package com.hieu.edurepo.config;

import com.hieu.edurepo.entity.Category;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseFAQ;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.CourseReview;
import com.hieu.edurepo.entity.CourseSkill;
import com.hieu.edurepo.entity.CourseTool;
import com.hieu.edurepo.entity.Department;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.LearningObjective;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.CourseLevel;
import com.hieu.edurepo.enums.CourseStatus;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.LessonType;
import com.hieu.edurepo.repository.CategoryRepository;
import com.hieu.edurepo.repository.CourseLessonRepository;
import com.hieu.edurepo.repository.CourseModuleRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.CourseReviewRepository;
import com.hieu.edurepo.repository.DepartmentRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Trình khởi tạo dữ liệu khóa học mẫu chất lượng cao cho nền tảng EduRepo.
 * Tự động gắn tài liệu PDF học thuật thực tế trong uploads/ và link Video bài giảng YouTube.
 */
@Component
@Order(3)
public class CourseDataInitializer implements CommandLineRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(CourseDataInitializer.class);

    private final CourseRepository courseRepository;
    private final CourseModuleRepository moduleRepository;
    private final CourseLessonRepository lessonRepository;
    private final CourseReviewRepository reviewRepository;
    private final CategoryRepository categoryRepository;
    private final DepartmentRepository departmentRepository;
    private final DocumentRepository documentRepository;
    private final UserRepository userRepository;
    private final boolean seedEnabled;

    public CourseDataInitializer(CourseRepository courseRepository,
                                 CourseModuleRepository moduleRepository,
                                 CourseLessonRepository lessonRepository,
                                 CourseReviewRepository reviewRepository,
                                 CategoryRepository categoryRepository,
                                 DepartmentRepository departmentRepository,
                                 DocumentRepository documentRepository,
                                 UserRepository userRepository,
                                 @Value("${app.seed.sample-data:true}") boolean seedEnabled) {
        this.courseRepository = courseRepository;
        this.moduleRepository = moduleRepository;
        this.lessonRepository = lessonRepository;
        this.reviewRepository = reviewRepository;
        this.categoryRepository = categoryRepository;
        this.departmentRepository = departmentRepository;
        this.documentRepository = documentRepository;
        this.userRepository = userRepository;
        this.seedEnabled = seedEnabled;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (!seedEnabled) return;

        try {
            // Kiểm tra xem hệ thống đã nạp đầy đủ giáo trình đa chương của EduPro và video hợp lệ chưa
            boolean needsEduProReseed = courseRepository.findBySlug("gioi-thieu-ve-phat-trien-phan-mem")
                    .map(c -> !"EduPro".equalsIgnoreCase(c.getAuthorName()) || c.getModules().size() < 3)
                    .orElse(true);

            boolean needsVerifiedVideoUpdate = lessonRepository.findAll().stream()
                    .anyMatch(l -> l.getVideoUrl() != null && (
                            l.getVideoUrl().contains("8wK9y1p_k9s") ||
                            l.getVideoUrl().contains("S0T01Fk9kY0") ||
                            l.getVideoUrl().contains("4E1Uk45vPms") ||
                            l.getVideoUrl().contains("wjZofJX0v4U") ||
                            l.getVideoUrl().contains("ScUExWjZb-E") ||
                            l.getVideoUrl().contains("Geq68OVyQR4") ||
                            l.getVideoUrl().contains("5V_fM4xQz_E") ||
                            l.getVideoUrl().contains("7u2m3a8wX6g") ||
                            l.getVideoUrl().contains("uK1Jt5Z3V_0") ||
                            l.getVideoUrl().contains("aG3J7w2c8hA") ||
                            l.getVideoUrl().contains("0m_1A_Nl4s0") ||
                            l.getVideoUrl().contains("jW2C_0T7pkw") ||
                            l.getVideoUrl().contains("I4sm2xGq2X8") ||
                            l.getVideoUrl().contains("4FqV2a_k7y0") ||
                            l.getVideoUrl().contains("7lUf1g-bY3c") ||
                            l.getVideoUrl().contains("3nO4f4q-e1Y") ||
                            l.getVideoUrl().contains("zJg5nL5_y0o")
                    ));

            if (!needsEduProReseed && !needsVerifiedVideoUpdate && courseRepository.count() >= 10 && lessonRepository.count() >= 50) {
                LOGGER.info("Hệ thống đã có {} khóa học và {} bài học EduPro hoàn chỉnh với video chuẩn. Bỏ qua khởi tạo lại.",
                        courseRepository.count(), lessonRepository.count());
                return;
            }

            LOGGER.info("Đang khởi tạo/cập nhật giáo trình khóa học EduPro với Video YouTube thực tế đang hoạt động...");

            User admin = userRepository.findAll().stream().findFirst().orElse(null);
            List<Category> categories = categoryRepository.findAll();
            Category defaultCat = categories.isEmpty() ? null : categories.get(0);
            List<Department> departments = departmentRepository.findAll();
            Department defaultDept = departments.isEmpty() ? null : departments.get(0);

            // 1. Ensure 3 real Document entities exist and point to actual PDF files in uploads/
            Document docAi = ensureDocument(
                    "Cẩm nang Kỹ thuật Prompt Engineering và Ứng dụng AI",
                    "TS. Nguyễn Văn Hùng",
                    "giao-trinh-prompt-engineering-ai.pdf",
                    "application/pdf",
                    "Tài liệu hướng dẫn an toàn, đạo đức và kỹ thuật viết câu lệnh prompt tối ưu cho mô hình ngôn ngữ lớn (LLM).",
                    defaultCat, defaultDept, admin
            );

            Document docSpring = ensureDocument(
                    "Giáo trình Lập trình Web Spring Boot 3 và Java 21 Enterprise",
                    "ThS. Trần Minh Đức",
                    "giao-trinh-spring-boot-3-java-21.pdf",
                    "application/pdf",
                    "Giáo trình chuyên sâu về xây dựng Web RESTful API với Spring Boot 3.x, Spring Security 6 và Java 21 Virtual Threads.",
                    defaultCat, defaultDept, admin
            );

            Document docPython = ensureDocument(
                    "Sổ tay Khoa học Dữ liệu và Trực quan hóa với Python",
                    "TS. Lê Hoàng Mai",
                    "giao-trinh-python-data-science.pdf",
                    "application/pdf",
                    "Cẩm nang hướng dẫn phân tích dữ liệu thực chiến với thư viện Pandas, NumPy, Matplotlib và Seaborn.",
                    defaultCat, defaultDept, admin
            );

            // Xóa khóa học cũ theo slug (nếu có) trước khi nạp giáo trình mới đầy đủ 18 bài
            deleteCourseBySlugIfExists("nhap-mon-tri-tue-nhan-tao-va-prompt-engineering");

            // =================================================================
            // KHÓA HỌC 1: AI & PROMPT ENGINEERING
            // =================================================================
            Course c1 = new Course();
            c1.setTitle("Nhập môn Trí tuệ nhân tạo và Prompt Engineering");
            c1.setSlug("nhap-mon-tri-tue-nhan-tao-va-prompt-engineering");
            c1.setAuthorName("TS. Nguyễn Văn Hùng & Nhóm AI EduRepo");
            c1.setThumbnailUrl("https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=800&q=80");
            c1.setShortDescription("Làm chủ tư duy Trí tuệ nhân tạo hiện đại, kỹ thuật thiết kế câu lệnh chuyên sâu (Prompt Engineering) và ứng dụng mô hình ngôn ngữ lớn (LLM) vào học tập và công việc.");
            c1.setDescription("Khóa học cung cấp kiến thức nền tảng vững chắc và kỹ năng thực hành toàn diện về Trí tuệ nhân tạo hiện đại. " +
                    "Bạn sẽ học cách tương tác hiệu quả với các mô hình ngôn ngữ lớn tiên tiến (LLM) như GPT-4, Google Gemini, " +
                    "nắm vững các kỹ thuật Prompting từ cơ bản đến nâng cao (Few-shot, Chain-of-Thought, ReAct), " +
                    "và tự tay xây dựng hệ thống hỏi đáp thông minh trên kho học liệu nội sinh (RAG).");
            c1.setLanguage("Tiếng Việt");
            c1.setLevel(CourseLevel.BEGINNER);
            c1.setDurationHours(16);
            c1.setStatus(CourseStatus.PUBLISHED);
            c1.setPublishedAt(LocalDateTime.now().minusDays(10));
            c1.setCategory(defaultCat);
            c1.setDepartment(defaultDept);
            c1.setCreatedBy(admin);
            c1.setPrerequisites("Không yêu cầu kiến thức lập trình trước, chỉ cần biết sử dụng máy tính và trình duyệt web.");
            c1.setTargetAudience("Sinh viên, giảng viên, nhà nghiên cứu và người đi làm muốn tối ưu hóa năng suất bằng AI.");
            c1.setOverviewHighlights("Nắm bắt công nghệ cốt lõi của thế kỷ 21, chuyển hóa cách làm việc và nghiên cứu học thuật với sự trợ giúp của AI thế hệ mới.");

            c1.getLearningObjectives().add(new LearningObjective(c1, "Hiểu rõ nguyên lý hoạt động của Generative AI và Large Language Models", 0));
            c1.getLearningObjectives().add(new LearningObjective(c1, "Làm chủ các mẫu thiết kế Prompt từ cơ bản đến nâng cao", 1));
            c1.getLearningObjectives().add(new LearningObjective(c1, "Ứng dụng kỹ thuật Chain-of-Thought và Few-shot để giải bài toán phức tạp", 2));
            c1.getLearningObjectives().add(new LearningObjective(c1, "Biết cách kết nối mô hình ngôn ngữ lớn với tài liệu học thuật cá nhân (RAG)", 3));

            c1.getSkills().add(new CourseSkill(c1, "Prompt Engineering", 0));
            c1.getSkills().add(new CourseSkill(c1, "Generative AI", 1));
            c1.getSkills().add(new CourseSkill(c1, "RAG Pipeline", 2));
            c1.getSkills().add(new CourseSkill(c1, "OpenAI API", 3));
            c1.getSkills().add(new CourseSkill(c1, "Gemini API", 4));

            c1.getTools().add(new CourseTool(c1, "OpenAI ChatGPT", 0));
            c1.getTools().add(new CourseTool(c1, "Google Gemini", 1));
            c1.getTools().add(new CourseTool(c1, "EduBot Assistant", 2));
            c1.getTools().add(new CourseTool(c1, "Python", 3));

            c1.getFaqs().add(new CourseFAQ(c1, "Khóa học này dành cho ai?", "Khóa học phù hợp cho cả người mới bắt đầu và người muốn hệ thống hóa kỹ năng ứng dụng AI vào thực tế học tập.", 0));
            c1.getFaqs().add(new CourseFAQ(c1, "Tôi có thể tải tài liệu về máy không?", "Tất cả bài học đều có đính kèm file PDF tài liệu học thuật chính thức để bạn tải về học offline.", 1));
            c1.getFaqs().add(new CourseFAQ(c1, "Có chứng chỉ hoàn thành không?", "Khi hoàn thành 100% bài học, hệ thống EduRepo sẽ cấp chứng nhận số hoàn thành khóa học.", 2));

            // Module 1
            CourseModule m1_1 = new CourseModule();
            m1_1.setCourse(c1);
            m1_1.setTitle("Chương 1: Nền tảng Trí tuệ nhân tạo và Mô hình ngôn ngữ lớn (LLM)");
            m1_1.setDescription("Khám phá lịch sử phát triển, nguyên lý học máy cơ bản và cấu trúc vận hành của các mô hình sinh ngôn ngữ hiện đại.");
            m1_1.setEstimatedDurationMinutes(120);
            m1_1.setDisplayOrder(1);

            CourseLesson l1_1 = createLesson(m1_1, "Bài 1.1: Giới thiệu cuộc cách mạng Generative AI", LessonType.READING, 20, 1, true,
                    null, null,
                    "### 1. Cuộc cách mạng Generative AI\n\nTrong những năm gần đây, **Trí tuệ nhân tạo tạo sinh (Generative AI)** đã chuyển dịch mạnh mẽ từ các phòng thí nghiệm nghiên cứu ra thực tế đời sống...\n\n#### Điểm cốt lõi:\n- Khả năng thấu hiểu ngữ cảnh tự nhiên sâu sắc.\n- Sinh văn bản, mã nguồn, hình ảnh và phân tích tài liệu theo yêu cầu.\n- Tự động hóa các tác vụ lặp lại và hỗ trợ sáng tạo học thuật vượt bậc.");
            m1_1.getLessons().add(l1_1);

            CourseLesson l1_2 = createLesson(m1_1, "Bài 1.2: Giới thiệu chuyên sâu về Large Language Models (LLM)", LessonType.VIDEO, 30, 2, true,
                    "https://www.youtube.com/watch?v=zjkBMFhNj_g", null,
                    "Bài giảng nổi tiếng của Andrej Karpathy giải thích chi tiết về nguyên lý hoạt động, quá trình tiền huấn luyện và tinh chỉnh các mô hình ngôn ngữ lớn.");
            m1_1.getLessons().add(l1_2);

            CourseLesson l1_3 = createLesson(m1_1, "Bài 1.3: Cẩm nang ứng dụng AI và Prompt Engineering", LessonType.DOCUMENT, 40, 3, false,
                    null, docAi,
                    "Tài liệu nghiên cứu chuyên sâu về đạo đức AI, an toàn dữ liệu và kỹ thuật câu lệnh tối ưu trong môi trường giáo dục đại học.");
            m1_1.getLessons().add(l1_3);

            c1.getModules().add(m1_1);

            // Module 2
            CourseModule m1_2 = new CourseModule();
            m1_2.setCourse(c1);
            m1_2.setTitle("Chương 2: Nghệ thuật và Khoa học Prompt Engineering");
            m1_2.setDescription("Thực chiến các công thức xây dựng câu lệnh: vai trò, ngữ cảnh, định dạng đầu ra và các phương pháp Few-shot.");
            m1_2.setEstimatedDurationMinutes(180);
            m1_2.setDisplayOrder(2);

            CourseLesson l1_4 = createLesson(m1_2, "Bài 2.1: Bộ khung câu lệnh chuẩn (Role - Context - Task - Format)", LessonType.READING, 25, 1, false,
                    null, null,
                    "### Công thức thiết kế câu lệnh chuẩn 4 bước\n\n1. **Role (Vai trò)**: Đặt cho AI một vị trí chuyên gia (ví dụ: 'Bạn là chuyên gia thẩm định học liệu...').\n2. **Context (Bối cảnh)**: Cung cấp đầy đủ thông tin môi trường và học phần liên quan.\n3. **Task (Nhiệm vụ cụ thể)**: Nêu rõ yêu cầu cần hoàn thành.\n4. **Format (Định dạng kết quả)**: Bảng biểu, mã JSON, gạch đầu dòng Markdown...");
            m1_2.getLessons().add(l1_4);

            CourseLesson l1_5 = createLesson(m1_2, "Bài 2.2: Kỹ thuật Chain-of-Thought và Suy luận từng bước", LessonType.VIDEO, 35, 2, false,
                    "https://www.youtube.com/watch?v=jC4v5AS4RIM", null,
                    "Bài giảng chuyên sâu từ chuyên gia AI Andrej Karpathy về bản chất của LLM và cách định hướng tư duy từng bước cho AI.");
            m1_2.getLessons().add(l1_5);

            c1.getModules().add(m1_2);

            // Module 3
            CourseModule m1_3 = new CourseModule();
            m1_3.setCourse(c1);
            m1_3.setTitle("Chương 3: Xây dựng Trợ lý học tập thông minh với RAG");
            m1_3.setDescription("Tích hợp tài liệu học thuật số EduRepo vào mô hình ngôn ngữ lớn để trả lời câu hỏi chính xác.");
            m1_3.setEstimatedDurationMinutes(200);
            m1_3.setDisplayOrder(3);

            CourseLesson l1_6 = createLesson(m1_3, "Bài 3.1: Kiến trúc Retrieval-Augmented Generation (RAG)", LessonType.DOCUMENT, 40, 1, false,
                    null, docAi,
                    "Khám phá quy trình trích xuất văn bản (Chunking), mã hóa vector (Embedding) và truy vấn ngữ nghĩa trong EduRepo.");
            m1_3.getLessons().add(l1_6);

            CourseLesson l1_7 = createLesson(m1_3, "Bài 3.2: Kết nối API và chạy mô hình thực tế", LessonType.VIDEO, 45, 2, false,
                    "https://www.youtube.com/watch?v=aircAruvnKk", null,
                    "Xem chuyên gia demo từng bước gọi API OpenAI/Gemini và xử lý kết quả streaming trực tiếp.");
            m1_3.getLessons().add(l1_7);

            c1.getModules().add(m1_3);

            if (admin != null) {
                c1.getReviews().add(new CourseReview(c1, admin, 5, "Khóa học rất thực tế, kiến thức rõ ràng và dễ ứng dụng ngay vào công việc nghiên cứu học tập!"));
            }
            courseRepository.save(c1);

            // =================================================================
            // KHÓA HỌC 2: SPRING BOOT 3 & JAVA 21
            // =================================================================
            deleteCourseBySlugIfExists("lap-trinh-web-hien-dai-voi-spring-boot-3-java-21");
            Course c2 = new Course();
            c2.setTitle("Lập trình Web hiện đại với Spring Boot 3 & Java 21");
            c2.setSlug("lap-trinh-web-hien-dai-voi-spring-boot-3-java-21");
            c2.setAuthorName("ThS. Trần Minh Đức");
            c2.setThumbnailUrl("https://images.unsplash.com/photo-1517694712202-14dd9538aa97?auto=format&fit=crop&w=800&q=80");
            c2.setShortDescription("Xây dựng các ứng dụng Web và RESTful API chuẩn doanh nghiệp với Spring Boot 3.x, Spring Security 6, Virtual Threads của Java 21 và kiến trúc Clean Architecture.");
            c2.setDescription("Khóa học hướng dẫn trọn vẹn quy trình xây dựng các dịch vụ Web mạnh mẽ, có khả năng mở rộng cao trên nền tảng Spring Boot 3 và Java 21 LTS. " +
                    "Học viên sẽ thực hành thiết kế cơ sở dữ liệu với Spring Data JPA, kiểm soát phân quyền đa tầng bằng Spring Security 6, " +
                    "áp dụng các kỹ thuật lập trình bất đồng bộ với Virtual Threads và kiểm thử tự động toàn diện.");
            c2.setLanguage("Tiếng Việt");
            c2.setLevel(CourseLevel.INTERMEDIATE);
            c2.setDurationHours(24);
            c2.setStatus(CourseStatus.PUBLISHED);
            c2.setPublishedAt(LocalDateTime.now().minusDays(5));
            c2.setCategory(defaultCat);
            c2.setDepartment(defaultDept);
            c2.setCreatedBy(admin);
            c2.setPrerequisites("Kiến thức cơ bản về Java Core và lập trình hướng đối tượng (OOP).");
            c2.setTargetAudience("Sinh viên ngành Công nghệ thông tin, kỹ sư phần mềm muốn làm chủ Spring Boot 3.x và Java 21.");
            c2.setOverviewHighlights("Trở thành kỹ sư Backend chuyên nghiệp với tư duy kiến trúc sạch, nắm vững các chuẩn mực phát triển phần mềm doanh nghiệp và thành thạo công nghệ Java hiện đại nhất.");

            c2.getLearningObjectives().add(new LearningObjective(c2, "Thành thạo kiến trúc Spring Boot 3 và hệ sinh thái Spring Framework", 0));
            c2.getLearningObjectives().add(new LearningObjective(c2, "Nắm vững các tính năng mới của Java 21: Virtual Threads, Pattern Matching, Record", 1));
            c2.getLearningObjectives().add(new LearningObjective(c2, "Thiết kế và bảo mật API với Spring Security 6 & Session/JWT", 2));
            c2.getLearningObjectives().add(new LearningObjective(c2, "Tối ưu hóa truy vấn CSDL với Spring Data JPA & Hibernate", 3));

            c2.getSkills().add(new CourseSkill(c2, "Java 21", 0));
            c2.getSkills().add(new CourseSkill(c2, "Spring Boot 3", 1));
            c2.getSkills().add(new CourseSkill(c2, "Spring Security 6", 2));
            c2.getSkills().add(new CourseSkill(c2, "Spring Data JPA", 3));
            c2.getSkills().add(new CourseSkill(c2, "RESTful API", 4));

            c2.getTools().add(new CourseTool(c2, "IntelliJ IDEA", 0));
            c2.getTools().add(new CourseTool(c2, "MySQL 8", 1));
            c2.getTools().add(new CourseTool(c2, "Flyway", 2));
            c2.getTools().add(new CourseTool(c2, "Postman", 3));
            c2.getTools().add(new CourseTool(c2, "Maven", 4));

            // Module 1: Nền tảng Spring Boot 3 & Java 21
            CourseModule m2_1 = new CourseModule();
            m2_1.setCourse(c2);
            m2_1.setTitle("Chương 1: Nền tảng Spring Boot 3 và Đột phá Java 21 LTS");
            m2_1.setDescription("Khám phá hệ sinh thái Spring Boot 3, cơ chế cấu hình tự động và luồng ảo Virtual Threads.");
            m2_1.setEstimatedDurationMinutes(180);
            m2_1.setDisplayOrder(1);

            CourseLesson l2_1 = createLesson(m2_1, "Bài 1.1: Khám phá Java 21 LTS - Virtual Threads và Records", LessonType.READING, 30, 1, true,
                    null, null,
                    "### Java 21 LTS: Cột mốc quan trọng của hệ sinh thái Java\n\nJava 21 mang đến **Virtual Threads (Project Loom)**, cho phép hệ thống xử lý hàng triệu request đồng thời với chi phí bộ nhớ cực thấp...\n\n```java\ntry (var executor = Executors.newVirtualThreadPerTaskExecutor()) {\n    IntStream.range(0, 10_000).forEach(i -> executor.submit(() -> {\n        Thread.sleep(Duration.ofSeconds(1));\n        return i;\n    }));\n}\n```");
            m2_1.getLessons().add(l2_1);

            CourseLesson l2_2 = createLesson(m2_1, "Bài 1.2: Khởi tạo dự án Spring Boot 3 chuẩn Enterprise từ đầu", LessonType.VIDEO, 45, 2, true,
                    "https://www.youtube.com/watch?v=9SGDpanrc8U", null,
                    "Video hướng dẫn từng bước tạo project Spring Boot 3 với Spring Initializr, cấu hình Maven, kết nối MySQL và cấu trúc thư mục Controller-Service-Repository.");
            m2_1.getLessons().add(l2_2);

            CourseLesson l2_3 = createLesson(m2_1, "Bài 1.3: Giáo trình Spring Boot 3 & Java 21 Enterprise", LessonType.DOCUMENT, 60, 3, false,
                    null, docSpring,
                    "Tài liệu học tập chính thức với đầy đủ lý thuyết, sơ đồ kiến trúc và mẫu code thực hành chuẩn Clean Architecture.");
            m2_1.getLessons().add(l2_3);

            c2.getModules().add(m2_1);

            // Module 2: RESTful API, JPA & Security
            CourseModule m2_2 = new CourseModule();
            m2_2.setCourse(c2);
            m2_2.setTitle("Chương 2: Thiết kế RESTful API, Spring Data JPA & Spring Security 6");
            m2_2.setDescription("Xây dựng API chuẩn REST, quản lý giao dịch CSDL với Hibernate và kiểm soát phân quyền đa tầng.");
            m2_2.setEstimatedDurationMinutes(240);
            m2_2.setDisplayOrder(2);

            CourseLesson l2_4 = createLesson(m2_2, "Bài 2.1: Tối ưu truy vấn Spring Data JPA & Hibernate tránh N+1", LessonType.VIDEO, 40, 1, false,
                    "https://www.youtube.com/watch?v=8SGI_XS5OPw", null,
                    "Video phân tích chuyên sâu về FetchType.LAZY, FetchType.EAGER, @EntityGraph và giải pháp loại bỏ triệt để lỗi N+1 Query.");
            m2_2.getLessons().add(l2_4);

            CourseLesson l2_5 = createLesson(m2_2, "Bài 2.2: Phân quyền và bảo mật ứng dụng với Spring Security 6", LessonType.VIDEO, 50, 2, false,
                    "https://www.youtube.com/watch?v=b9O9NI-RJ3o", null,
                    "Hướng dẫn xây dựng SecurityFilterChain, mã hóa mật khẩu BCrypt, cơ chế kiểm soát CSRF và phân quyền theo Role/Authority.");
            m2_2.getLessons().add(l2_5);

            CourseLesson l2_6 = createLesson(m2_2, "Bài 2.3: Cẩm nang thực hành Spring Security 6", LessonType.DOCUMENT, 45, 3, false,
                    null, docSpring,
                    "Tài liệu chi tiết hướng dẫn thiết lập bảo mật nhiều tầng cho ứng dụng Web và RESTful API doanh nghiệp.");
            m2_2.getLessons().add(l2_6);

            c2.getModules().add(m2_2);

            if (admin != null) {
                c2.getReviews().add(new CourseReview(c2, admin, 5, "Khóa học rất chi tiết và cập nhật đầy đủ kiến thức mới của Java 21 và Spring Boot 3!"));
            }
            courseRepository.save(c2);

            // =================================================================
            // KHÓA HỌC 3: KHOA HỌC DỮ LIỆU VỚI PYTHON
            // =================================================================
            deleteCourseBySlugIfExists("khoa-hoc-du-lieu-va-truc-quan-hoa-voi-python");
            Course c3 = new Course();
            c3.setTitle("Khoa học Dữ liệu và Trực quan hóa với Python");
            c3.setSlug("khoa-hoc-du-lieu-va-truc-quan-hoa-voi-python");
            c3.setAuthorName("TS. Lê Hoàng Mai");
            c3.setThumbnailUrl("https://images.unsplash.com/photo-1551288049-bebda4e38f71?auto=format&fit=crop&w=800&q=80");
            c3.setShortDescription("Khám phá thế giới phân tích dữ liệu: từ thu thập, làm sạch, xử lý với Pandas, NumPy đến trực quan hóa chuyên nghiệp với Matplotlib & Seaborn.");
            c3.setDescription("Khóa học trang bị các công cụ và kỹ thuật nền tảng của nhà khoa học dữ liệu hiện đại. " +
                    "Bạn sẽ thành thạo xử lý các tập dữ liệu lớn, làm sạch dữ liệu nhiễu, phân tích khám phá (EDA) " +
                    "và tạo ra các biểu đồ sinh động phục vụ báo cáo và nghiên cứu.");
            c3.setLanguage("Tiếng Việt");
            c3.setLevel(CourseLevel.BEGINNER);
            c3.setDurationHours(14);
            c3.setStatus(CourseStatus.PUBLISHED);
            c3.setPublishedAt(LocalDateTime.now().minusDays(2));
            c3.setCategory(defaultCat);
            c3.setDepartment(defaultDept);
            c3.setCreatedBy(admin);

            c3.getLearningObjectives().add(new LearningObjective(c3, "Thu thập và xử lý các tập dữ liệu bảng thực tế", 0));
            c3.getLearningObjectives().add(new LearningObjective(c3, "Thành thạo thư viện Pandas và NumPy để làm sạch dữ liệu", 1));
            c3.getLearningObjectives().add(new LearningObjective(c3, "Thiết kế biểu đồ trực quan hóa dữ liệu sinh động", 2));

            c3.getSkills().add(new CourseSkill(c3, "Python", 0));
            c3.getSkills().add(new CourseSkill(c3, "Data Analysis", 1));
            c3.getSkills().add(new CourseSkill(c3, "Pandas", 2));
            c3.getSkills().add(new CourseSkill(c3, "Matplotlib", 3));

            c3.getTools().add(new CourseTool(c3, "Python 3", 0));
            c3.getTools().add(new CourseTool(c3, "Jupyter Notebook", 1));
            c3.getTools().add(new CourseTool(c3, "Anaconda", 2));

            // Module 1: Xử lý dữ liệu với Pandas & NumPy
            CourseModule m3_1 = new CourseModule();
            m3_1.setCourse(c3);
            m3_1.setTitle("Chương 1: Xử lý dữ liệu bảng với Pandas và NumPy");
            m3_1.setDescription("Cấu trúc Series, DataFrame và các thao tác lọc, nhóm, biến đổi dữ liệu.");
            m3_1.setEstimatedDurationMinutes(150);
            m3_1.setDisplayOrder(1);

            CourseLesson l3_1 = createLesson(m3_1, "Bài 1.1: Nhập môn DataFrame và Series trong Pandas", LessonType.READING, 25, 1, true,
                    null, null,
                    "### Làm việc với Pandas DataFrame\n\nPandas là thư viện tiêu chuẩn để thao tác với dữ liệu có cấu trúc dạng bảng trong Python...\n\n```python\nimport pandas as pd\ndf = pd.read_csv('students_data.csv')\nprint(df.describe())\n```");
            m3_1.getLessons().add(l3_1);

            CourseLesson l3_2 = createLesson(m3_1, "Bài 1.2: Phân tích dữ liệu thực chiến với Python Pandas", LessonType.VIDEO, 45, 2, true,
                    "https://www.youtube.com/watch?v=vmEHCJofslg", null,
                    "Video hướng dẫn từng bước xử lý dữ liệu thực tế: đọc file CSV, lọc dữ liệu khuyết thiếu, groupby và tính toán thống kê.");
            m3_1.getLessons().add(l3_2);

            CourseLesson l3_3 = createLesson(m3_1, "Bài 1.3: Sổ tay thực hành Khoa học Dữ liệu Python", LessonType.DOCUMENT, 40, 3, false,
                    null, docPython,
                    "Tài liệu tham khảo chính thức gồm tóm tắt lệnh Pandas, NumPy và các mẹo tối ưu hóa hiệu năng xử lý dữ liệu lớn.");
            m3_1.getLessons().add(l3_3);

            c3.getModules().add(m3_1);

            // Module 2: Trực quan hóa dữ liệu với Matplotlib & Seaborn
            CourseModule m3_2 = new CourseModule();
            m3_2.setCourse(c3);
            m3_2.setTitle("Chương 2: Trực quan hóa dữ liệu với Matplotlib và Seaborn");
            m3_2.setDescription("Biến các con số khô khan thành biểu đồ trực quan, sinh động và giàu thông tin.");
            m3_2.setEstimatedDurationMinutes(180);
            m3_2.setDisplayOrder(2);

            CourseLesson l3_4 = createLesson(m3_2, "Bài 2.1: Vẽ biểu đồ trực quan hóa dữ liệu đỉnh cao", LessonType.VIDEO, 45, 1, false,
                    "https://www.youtube.com/watch?v=LHBE6Q9XlzI", null,
                    "Video hướng dẫn thiết kế các biểu đồ Line plot, Bar chart, Scatter plot, Histogram và Heatmap với Matplotlib & Seaborn.");
            m3_2.getLessons().add(l3_4);

            CourseLesson l3_5 = createLesson(m3_2, "Bài 2.2: Cẩm nang Trực quan hóa dữ liệu thực chiến", LessonType.DOCUMENT, 40, 2, false,
                    null, docPython,
                    "Tài liệu hướng dẫn lựa chọn đúng loại biểu đồ cho từng bài toán kinh doanh và quy chuẩn trình bày báo cáo trực quan.");
            m3_2.getLessons().add(l3_5);

            c3.getModules().add(m3_2);

            if (admin != null) {
                c3.getReviews().add(new CourseReview(c3, admin, 5, "Nội dung rất hay, có sẵn file PDF giáo trình để tải về thực hành!"));
            }
            courseRepository.save(c3);

            // =================================================================
            // CÁC KHÓA HỌC CHUYÊN ĐỀ EDUPRO (CHUẨN COURSERA - TÁC GIẢ EDUPRO)
            // Khóa học gồm 3 chương học chuyên sâu và video YouTube thực tế
            // =================================================================
            List<String> sampleSlugs = List.of(
                    "gioi-thieu-ve-phat-trien-phan-mem",
                    "cac-kien-thuc-co-ban-ve-lap-trinh-java",
                    "lap-trinh-java-giai-quyet-van-de-voi-phan-mem",
                    "java-mau-thiet-ke-thu-nghiem-va-trien-khai",
                    "cau-hoi-thi-tien-bo-hien-tai-va-tuong-lai",
                    "hoc-tieng-anh-bat-dau-ngu-phap",
                    "tieng-anh-trung-cap-b1",
                    "hoc-tieng-anh-ngu-phap-trung-cap"
            );
            for (String slug : sampleSlugs) {
                deleteCourseBySlugIfExists(slug);
            }

            // Dải 1: Phát triển Java cho kỹ sư phần mềm
            // Khóa 1: Giới thiệu về phát triển phần mềm
            if (courseRepository.findBySlug("gioi-thieu-ve-phat-trien-phan-mem").isEmpty()) {
                Course c = createEduProCourseBase("gioi-thieu-ve-phat-trien-phan-mem",
                        "Giới thiệu về phát triển phần mềm", "EduPro",
                        "https://images.unsplash.com/photo-1573496359142-b8d87734a5a2?auto=format&fit=crop&w=600&q=80",
                        "Tìm hiểu các nguyên lý cốt lõi của kỹ thuật phần mềm, vòng đời SDLC, quy trình Agile/Scrum và văn hóa kỹ thuật hiện đại.",
                        CourseLevel.BEGINNER, 16, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Tổng quan Kỹ thuật phần mềm & Vòng đời SDLC", "Tìm hiểu bức tranh toàn cảnh về ngành kỹ thuật phần mềm và các giai đoạn phát triển.", 90, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Giới thiệu ngành Kỹ thuật phần mềm hiện đại", LessonType.READING, 15, 1, true, null, null, "### Ngành Kỹ thuật phần mềm hiện đại\n\nKỹ thuật phần mềm là kỷ luật ứng dụng các nguyên lý khoa học máy tính vào việc thiết kế, xây dựng và bảo trì các hệ thống phần mềm quy mô lớn..."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Quy trình phát triển phần mềm theo mô hình Agile/Scrum", LessonType.VIDEO, 30, 2, true, "https://www.youtube.com/watch?v=XU0llRltyFM", null, "Video bài giảng chuyên sâu về phương pháp luận Agile, Scrum Framework và cách vận hành Sprint trong doanh nghiệp công nghệ."));
                m1.getLessons().add(createLesson(m1, "Bài 1.3: Cẩm nang quy chuẩn viết mã và quản lý mã nguồn Git", LessonType.DOCUMENT, 45, 3, false, null, docSpring, "Tài liệu hướng dẫn quy chuẩn Git Branching, Code Review và tài liệu hóa phần mềm."));

                CourseModule m2 = addModule(c, "Chương 2: Kiến trúc phần mềm và Thiết kế hệ thống", "Phân tích yêu cầu, thiết kế kiến trúc phân lớp và các mô hình dịch vụ.", 100, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Các mô hình kiến trúc phần mềm doanh nghiệp phổ biến", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=SqcXvc3ZmRU", null, "Bài giảng phân tích kiến trúc Monolith, Microservices, Event-Driven và Clean Architecture."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Phân tích yêu cầu và thiết kế sơ đồ tuần tự UML", LessonType.READING, 30, 2, false, null, null, "### Thiết kế sơ đồ phân tích hệ thống\n\nCách chuyển hóa nghiệp vụ thực tế thành sơ đồ Use Case, Class Diagram và Sequence Diagram chuẩn mực."));

                CourseModule m3 = addModule(c, "Chương 3: Kiểm thử, Tích hợp liên tục và Triển khai CI/CD", "Tự động hóa kiểm thử, quy trình CI/CD và vận hành ứng dụng trong môi trường thực tế.", 90, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Quy trình CI/CD và tự động hóa kiểm thử phần mềm", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=scEDHsr3APg", null, "Video hướng dẫn thiết lập Pipeline CI/CD với GitHub Actions và Docker."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Tổng kết khóa học và định hướng nghề nghiệp kỹ sư phần mềm", LessonType.READING, 20, 2, false, null, null, "Tổng kết kiến thức cốt lõi và lộ trình phát triển thành Senior Software Engineer tại EduPro."));

                courseRepository.save(c);
            }

            // Khóa 2: Các kiến thức cơ bản về lập trình Java
            if (courseRepository.findBySlug("cac-kien-thuc-co-ban-ve-lap-trinh-java").isEmpty()) {
                Course c = createEduProCourseBase("cac-kien-thuc-co-ban-ve-lap-trinh-java",
                        "Các kiến thức cơ bản về lập trình Java", "EduPro",
                        "https://images.unsplash.com/photo-1517694712202-14dd9538aa97?auto=format&fit=crop&w=600&q=80",
                        "Nắm vững cú pháp Java, hướng đối tượng OOP, Collections Framework và các mẫu thiết kế cơ bản.",
                        CourseLevel.BEGINNER, 18, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Cú pháp Java căn bản và Cấu trúc điều khiển", "Nắm chắc cú pháp, kiểu dữ liệu, toán tử và cấu trúc rẽ nhánh.", 100, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Cài đặt JDK 21+ và kiến trúc nền tảng máy ảo JVM", LessonType.READING, 20, 1, true, null, null, "### Kiến trúc nền tảng JVM\n\nTìm hiểu cách JVM nạp Bytecode, cơ chế Garbage Collection và quản lý bộ nhớ Heap/Stack."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Biến, kiểu dữ liệu và cấu trúc rẽ nhánh trong Java", LessonType.VIDEO, 45, 2, true, "https://www.youtube.com/watch?v=eIrMbAQSU34", null, "Video bài giảng chi tiết về cú pháp Java, kiểu nguyên thủy và cấu trúc điều khiển if-else, switch-case."));
                m1.getLessons().add(createLesson(m1, "Bài 1.3: Giáo trình thực hành cú pháp Java cơ bản", LessonType.DOCUMENT, 35, 3, false, null, docSpring, "Tài liệu bài tập và ví dụ thực hành lập trình Java từ cơ bản đến nâng cao."));

                CourseModule m2 = addModule(c, "Chương 2: Lập trình hướng đối tượng OOP với Java", "Thành thạo 4 tính chất OOP và cách thiết kế Class chuẩn mực.", 110, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Bốn trụ cột OOP trong Java: Đóng gói, Kế thừa, Đa hình, Trừu tượng", LessonType.VIDEO, 50, 1, false, "https://www.youtube.com/watch?v=pTB0EiLXUC8", null, "Video phân tích sinh động về tư duy lập trình hướng đối tượng và cách áp dụng vào bài toán thực tế."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Thiết kế Interface, Abstract Class và quy tắc đặt tên chuẩn Java", LessonType.READING, 30, 2, false, null, null, "### Interface vs Abstract Class\n\nPhân biệt rõ mục đích sử dụng và các nguyên tắc thiết kế sạch (Clean Code) trong Java."));

                CourseModule m3 = addModule(c, "Chương 3: Java Collections Framework và Xử lý ngoại lệ", "Làm chủ cấu trúc dữ liệu và xử lý lỗi an toàn trong ứng dụng.", 100, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Làm chủ Java Collections: ArrayList, HashSet, HashMap và Stream API", LessonType.VIDEO, 45, 1, false, "https://www.youtube.com/watch?v=viTHc_4XfCA", null, "Video hướng dẫn sử dụng các Collection phổ biến và xử lý dữ liệu với Stream API trong Java."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Cơ chế bắt và xử lý ngoại lệ Exception Handling an toàn", LessonType.READING, 25, 2, false, null, null, "### Xử lý ngoại lệ trong Java\n\nPhân biệt Checked Exception, Unchecked Exception và kỹ thuật Try-with-resources."));

                courseRepository.save(c);
            }

            // Khóa 3: Lập trình Java: Giải quyết vấn đề với phần mềm
            if (courseRepository.findBySlug("lap-trinh-java-giai-quyet-van-de-voi-phan-mem").isEmpty()) {
                Course c = createEduProCourseBase("lap-trinh-java-giai-quyet-van-de-voi-phan-mem",
                        "Lập trình Java: Giải quyết vấn đề với phần mềm", "EduPro",
                        "https://images.unsplash.com/photo-1526374965328-7f61d4dc18c5?auto=format&fit=crop&w=600&q=80",
                        "Phát triển tư duy giải thuật, xử lý dữ liệu file CSV và tối ưu hóa giải pháp phần mềm thực tế theo phương pháp của EduPro.",
                        CourseLevel.INTERMEDIATE, 20, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Tư duy giải thuật và Phân tích bài toán", "Rèn luyện tư duy logic và kỹ thuật giải quyết vấn đề qua từng bước.", 90, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Phương pháp phân tích bài toán thực tế và thiết kế thuật toán", LessonType.READING, 20, 1, true, null, null, "### 7 bước giải quyết vấn đề bằng mã nguồn\n\nQuy trình tiếp cận bài toán từ phát biểu ngôn ngữ tự nhiên đến thuật toán tối ưu."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Tư duy giải thuật và giải quyết bài toán lập trình thực tế", LessonType.VIDEO, 40, 2, true, "https://www.youtube.com/watch?v=8hly31xKli0", null, "Video bài giảng chuyên sâu về cách phân rã bài toán phức tạp thành các module nhỏ dễ quản lý."));

                CourseModule m2 = addModule(c, "Chương 2: Thao tác tệp tin, dữ liệu bảng CSV và chuỗi", "Xử lý dữ liệu dạng bảng, trích xuất thông tin và thao tác I/O.", 100, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Cấu trúc dữ liệu và giải thuật trong khoa học máy tính", LessonType.VIDEO, 45, 1, false, "https://www.youtube.com/watch?v=kM9ASKAni_s", null, "Video phân tích nền tảng tư duy giải thuật, cấu trúc dữ liệu và cách tiếp cận bài toán lập trình chuẩn mực."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Tài liệu thực hành xử lý tập dữ liệu lớn với Java I/O", LessonType.DOCUMENT, 35, 2, false, null, docSpring, "Tài liệu mẫu code xử lý dữ liệu theo luồng (Stream) và tối ưu hóa tốc độ đọc ghi."));

                CourseModule m3 = addModule(c, "Chương 3: Dự án thực tế: Phân tích dữ liệu học thuật số", "Xây dựng ứng dụng tổng hợp hoàn chỉnh từ đầu đến cuối.", 100, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Xây dựng ứng dụng Java xử lý và thống kê dữ liệu thực tế", LessonType.VIDEO, 50, 1, false, "https://www.youtube.com/watch?v=BGTx91t8q50", null, "Video demo từng bước viết phần mềm thống kê dữ liệu học tập và xuất báo cáo tự động."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Đánh giá độ phức tạp thuật toán và tối ưu hóa bộ nhớ", LessonType.READING, 25, 2, false, null, null, "Cách phân tích Big-O thời gian và không gian để mã nguồn chạy nhanh hơn gấp nhiều lần."));

                courseRepository.save(c);
            }

            // Khóa 4: Java: Mẫu thiết kế, thử nghiệm và triển khai
            if (courseRepository.findBySlug("java-mau-thiet-ke-thu-nghiem-va-trien-khai").isEmpty()) {
                Course c = createEduProCourseBase("java-mau-thiet-ke-thu-nghiem-va-trien-khai",
                        "Java: Mẫu thiết kế, thử nghiệm và triển khai", "EduPro",
                        "https://images.unsplash.com/photo-1555066931-4365d14bab8c?auto=format&fit=crop&w=600&q=80",
                        "Làm chủ Design Patterns, kiểm thử tự động với JUnit 5, Mockito và quy trình đóng gói container.",
                        CourseLevel.ADVANCED, 22, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Các mẫu thiết kế Design Patterns kinh điển", "Làm chủ các mẫu thiết kế hướng đối tượng được áp dụng rộng rãi trong doanh nghiệp.", 110, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Nguyên lý thiết kế SOLID và vai trò của Design Patterns", LessonType.READING, 25, 1, true, null, null, "### 5 nguyên lý SOLID trong Java\n\nGiải thích cặn kẽ SRP, OCP, LSP, ISP, DIP kèm mã nguồn ví dụ thực tế."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Thực chiến các mẫu thiết kế: Singleton, Factory, Strategy và Observer", LessonType.VIDEO, 50, 2, true, "https://www.youtube.com/watch?v=v9ejT8FO-7I", null, "Video phân tích cách áp dụng các Design Pattern kinh điển vào kiến trúc ứng dụng Java doanh nghiệp."));

                CourseModule m2 = addModule(c, "Chương 2: Kiểm thử tự động với JUnit 5 và Mockito", "Viết mã kiểm thử đáng tin cậy, cô lập phụ thuộc và đạt độ bao phủ cao.", 100, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Các tính năng nâng cao và Functional Programming trong Java", LessonType.VIDEO, 45, 1, false, "https://www.youtube.com/watch?v=grEKMHGYyns", null, "Hướng dẫn thực chiến Lambda expressions, functional interfaces và Stream API trong các bài toán thực tế."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Cẩm nang Best Practices về kiểm thử tự động trong doanh nghiệp", LessonType.DOCUMENT, 40, 2, false, null, docSpring, "Tài liệu tiêu chuẩn kiểm thử tích hợp (Integration Test) và cấu hình Maven Surefire."));

                CourseModule m3 = addModule(c, "Chương 3: Đóng gói và Triển khai ứng dụng Java", "Đóng gói ứng dụng thành Container và giám sát vận hành.", 90, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Đóng gói ứng dụng Java thành Docker Image và cấu hình môi trường", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=gAkwW2tuIqE", null, "Video hướng dẫn viết Dockerfile nhiều tầng (Multi-stage build) cho ứng dụng Java hiện đại."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Giám sát hiệu năng và quản lý phiên bản phần mềm", LessonType.READING, 20, 2, false, null, null, "Các công cụ APM, quản lý log và phát hành bản vá an toàn trong môi trường Production."));

                courseRepository.save(c);
            }

            // Dải 2: Khóa học trực tuyến nổi bật dành cho bạn
            // Khóa 5: Câu hỏi, thì tiến bộ hiện tại và tương lai
            if (courseRepository.findBySlug("cau-hoi-thi-tien-bo-hien-tai-va-tuong-lai").isEmpty()) {
                Course c = createEduProCourseBase("cau-hoi-thi-tien-bo-hien-tai-va-tuong-lai",
                        "Câu hỏi, thì tiến bộ hiện tại và tương lai", "EduPro",
                        "https://images.unsplash.com/photo-1434030216411-0b793f4b4173?auto=format&fit=crop&w=600&q=80",
                        "Nâng cao khả năng diễn đạt học thuật chuẩn quốc tế, làm chủ các cấu trúc câu phức và ngữ pháp tiếng Anh.",
                        CourseLevel.BEGINNER, 12, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Các cấu trúc câu hỏi tiếng Anh học thuật", "Làm chủ cách đặt câu hỏi trực tiếp, gián tiếp và câu hỏi trong phỏng vấn chuyên môn.", 80, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Tổng quan về các dạng câu hỏi trực tiếp và gián tiếp", LessonType.READING, 15, 1, true, null, null, "### Ngữ pháp câu hỏi tiếng Anh học thuật\n\nCấu trúc đảo ngữ trợ động từ và cách chuyển đổi câu hỏi gián tiếp lịch sự trong môi trường học thuật."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Mastering English Communication and Mindset", LessonType.VIDEO, 30, 2, true, "https://www.youtube.com/watch?v=H14bBuluwB8", null, "Bài chia sẻ truyền cảm hứng của Angela Lee Duckworth về phương pháp kiên trì và tư duy rèn luyện kỹ năng ngôn ngữ."));

                CourseModule m2 = addModule(c, "Chương 2: Nhóm thì Hiện tại hoàn thành và Hiện tại tiếp diễn", "Diễn đạt chính xác các hành động bắt đầu trong quá khứ và còn liên quan hiện tại.", 90, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Overcoming Procrastination in Academic Learning", LessonType.VIDEO, 35, 1, false, "https://www.youtube.com/watch?v=arj7oStGLkU", null, "Bài thuyết trình nổi tiếng của Tim Urban về cơ chế trì hoãn và cách thiết lập kỷ luật trong học tập và nghiên cứu."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Bảng đối chiếu và bài tập thực hành các thì hiện tại", LessonType.DOCUMENT, 30, 2, false, null, docAi, "Tài liệu tóm tắt công thức, dấu hiệu nhận biết và bài tập trắc nghiệm có giải thích chi tiết."));

                CourseModule m3 = addModule(c, "Chương 3: Diễn đạt dự báo và kế hoạch trong tương lai", "Sử dụng linh hoạt will, going to và future continuous trong thuyết trình.", 80, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Academic Presentation: Confidence and Vulnerability", LessonType.VIDEO, 35, 1, false, "https://www.youtube.com/watch?v=iCvmsMzlF7o", null, "Bài diễn thuyết của Brené Brown về sự tự tin, vượt qua nỗi sợ sai khi giao tiếp và thuyết trình tiếng Anh trước đám đông."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Ứng dụng trong viết báo cáo nghiên cứu và đề tài khoa học", LessonType.READING, 20, 2, false, null, null, "Tổng hợp các mẫu câu tương lai thường gặp trong phần Kết luận và Hướng phát triển của bài báo khoa học."));

                courseRepository.save(c);
            }

            // Khóa 6: Học tiếng Anh: Bắt đầu ngữ pháp
            if (courseRepository.findBySlug("hoc-tieng-anh-bat-dau-ngu-phap").isEmpty()) {
                Course c = createEduProCourseBase("hoc-tieng-anh-bat-dau-ngu-phap",
                        "Học tiếng Anh: Bắt đầu ngữ pháp", "EduPro",
                        "https://images.unsplash.com/photo-1456513080510-7bf3a84b82f8?auto=format&fit=crop&w=600&q=80",
                        "Khóa học ngữ pháp nền tảng cho sinh viên và người nghiên cứu tài liệu học thuật quốc tế.",
                        CourseLevel.INTERMEDIATE, 15, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Các từ loại cơ bản trong tiếng Anh", "Hiểu bản chất và vị trí của Danh từ, Động từ, Tính từ, Trạng từ.", 90, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Nhận diện Danh từ, Động từ, Tính từ và Trạng từ trong ngữ cảnh", LessonType.READING, 20, 1, true, null, null, "### 8 từ loại cốt lõi trong tiếng Anh\n\nQuy tắc chuyển đổi từ loại và vị trí đứng trong câu đơn chuẩn ngữ pháp."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Harvard CS50: Giới thiệu tư duy máy tính và học thuật số", LessonType.VIDEO, 35, 2, true, "https://www.youtube.com/watch?v=LfaMVlDaQ24", null, "Bài giảng kinh điển của Đại học Harvard CS50 về nền tảng khoa học máy tính và ngôn ngữ học thuật quốc tế."));

                CourseModule m2 = addModule(c, "Chương 2: Cấu trúc câu đơn và Sự hòa hợp chủ - vị", "Tránh các lỗi ngữ pháp kinh điển khi viết báo cáo và bài tập lớn.", 95, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Kỹ năng quản lý thời gian và học tập hiệu quả", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=arj7oStGLkU", null, "Video phân tích cách tối ưu hóa thời gian học tập, giữ vững sự tập trung khi học kỹ năng mới."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Sổ tay quy tắc ngữ pháp nền tảng cho người mới bắt đầu", LessonType.DOCUMENT, 30, 2, false, null, docAi, "Sổ tay tóm lược toàn bộ quy tắc ngữ pháp căn bản giúp xây dựng nền tảng vững chắc."));

                CourseModule m3 = addModule(c, "Chương 3: Kỹ năng đọc hiểu văn bản học thuật cơ bản", "Đọc hiểu tài liệu chuyên ngành nhanh chóng và chính xác.", 85, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Xây dựng sự kiên trì trong việc học ngôn ngữ và công nghệ", LessonType.VIDEO, 35, 1, false, "https://www.youtube.com/watch?v=H14bBuluwB8", null, "Bài giảng TED về Grit: sức mạnh của đam mê và lòng kiên trì giúp bạn đạt mục tiêu học tập bền vững."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Phương pháp tra cứu thuật ngữ chuyên ngành tiếng Anh", LessonType.READING, 20, 2, false, null, null, "Cách xây dựng sổ tay từ vựng học thuật cá nhân phục vụ việc làm đồ án tốt nghiệp."));

                courseRepository.save(c);
            }

            // Khóa 7: Tiếng Anh Trung cấp B1
            if (courseRepository.findBySlug("tieng-anh-trung-cap-b1").isEmpty()) {
                Course c = createEduProCourseBase("tieng-anh-trung-cap-b1",
                        "Tiếng Anh Trung cấp B1", "EduPro",
                        "https://images.unsplash.com/photo-1522202176988-66273c2fd55f?auto=format&fit=crop&w=600&q=80",
                        "Khóa học chuyên sâu trang bị kỹ năng giao tiếp, đọc hiểu tài liệu chuyên khảo bậc B1 châu Âu.",
                        CourseLevel.INTERMEDIATE, 16, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Mệnh đề quan hệ và Câu phức trung cấp", "Mở rộng câu đơn thành câu phức linh hoạt và mạch lạc.", 95, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Mệnh đề quan hệ xác định và không xác định trong tiếng Anh", LessonType.READING, 20, 1, true, null, null, "### Mệnh đề quan hệ B1\n\nCách dùng who, whom, which, that, whose và kỹ thuật rút gọn mệnh đề quan hệ."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Vượt qua rào cản tâm lý khi giao tiếp và làm việc nhóm", LessonType.VIDEO, 40, 2, true, "https://www.youtube.com/watch?v=iCvmsMzlF7o", null, "Bài chia sẻ về sức mạnh của việc đối diện khó khăn và cách tự tin trình bày ý tưởng trước nhóm."));

                CourseModule m2 = addModule(c, "Chương 2: Câu điều kiện và Động từ khuyết thiếu", "Diễn đạt các giả định, lời khuyên và nghĩa vụ trong giao tiếp chuyên nghiệp.", 100, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Làm chủ thói quen và nâng cao năng suất cá nhân", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=arj7oStGLkU", null, "Phương pháp đánh bại thói quen trì hoãn để hoàn thành các mục tiêu học tập và dự án đúng thời hạn."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Bộ tài liệu bài tập ngữ pháp B1 có đáp án chi tiết", LessonType.DOCUMENT, 35, 2, false, null, docPython, "Bộ tài liệu 50 câu hỏi ôn tập ngữ pháp B1 đạt chuẩn khung tham chiếu châu Âu CEFR."));

                CourseModule m3 = addModule(c, "Chương 3: Kỹ năng nghe hiểu và Thuyết trình học thuật", "Luyện nghe hội thoại chuyên ngành và thuyết trình trước đám đông.", 90, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: B1 Listening & Speaking: Xây dựng nội lực tự học", LessonType.VIDEO, 45, 1, false, "https://www.youtube.com/watch?v=H14bBuluwB8", null, "Bài giảng truyền cảm hứng giúp bạn rèn luyện sự bền bỉ trong quá trình chinh phục ngôn ngữ chuyên ngành."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Mẹo ghi nhớ từ vựng B1 theo chủ đề công nghệ và khoa học", LessonType.READING, 20, 2, false, null, null, "Phương pháp Spaced Repetition và Mindmap giúp ghi nhớ từ vựng B1 lâu dài."));

                courseRepository.save(c);
            }

            // Khóa 8: Học tiếng Anh: Ngữ pháp trung cấp
            if (courseRepository.findBySlug("hoc-tieng-anh-ngu-phap-trung-cap").isEmpty()) {
                Course c = createEduProCourseBase("hoc-tieng-anh-ngu-phap-trung-cap",
                        "Học tiếng Anh: Ngữ pháp trung cấp", "EduPro",
                        "https://images.unsplash.com/photo-1497633762265-9d179a990aa6?auto=format&fit=crop&w=600&q=80",
                        "Chuyên ngành ngữ pháp nâng cao, ứng dụng vào viết báo cáo khoa học và đồ án tốt nghiệp.",
                        CourseLevel.ADVANCED, 20, defaultCat, defaultDept, admin);

                CourseModule m1 = addModule(c, "Chương 1: Thể bị động nâng cao và Danh động từ", "Thể hiện tính khách quan trong các báo cáo khoa học.", 100, 1);
                m1.getLessons().add(createLesson(m1, "Bài 1.1: Sử dụng câu bị động trong văn bản khoa học và báo cáo kỹ thuật", LessonType.READING, 20, 1, true, null, null, "### Thể bị động học thuật\n\nTại sao các bài báo khoa học luôn ưu tiên câu bị động để làm nổi bật kết quả nghiên cứu."));
                m1.getLessons().add(createLesson(m1, "Bài 1.2: Nền tảng tư duy học thuật và khoa học máy tính", LessonType.VIDEO, 45, 2, true, "https://www.youtube.com/watch?v=LfaMVlDaQ24", null, "Bài giảng chuyên sâu từ giảng viên Harvard về tư duy phân tích và giải quyết vấn đề bằng công nghệ."));

                CourseModule m2 = addModule(c, "Chương 2: Đảo ngữ và Cấu trúc câu nhấn mạnh", "Tạo điểm nhấn và phong cách viết học thuật tinh tế.", 95, 2);
                m2.getLessons().add(createLesson(m2, "Bài 2.1: Tự tin trong nghiên cứu và diễn đạt học thuật quốc tế", LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=iCvmsMzlF7o", null, "Bài giảng về tư duy cởi mở và phương pháp nâng cao chất lượng diễn đạt học thuật trong môi trường hội nhập."));
                m2.getLessons().add(createLesson(m2, "Bài 2.2: Tài liệu mẫu viết luận học thuật đạt chuẩn quốc tế", LessonType.DOCUMENT, 30, 2, false, null, docAi, "Các bài luận mẫu phân tích cấu trúc câu nhấn mạnh và cách phát triển luận điểm logic."));

                CourseModule m3 = addModule(c, "Chương 3: Viết học thuật và Phong cách bài báo khoa học", "Hoàn thiện kỹ năng viết bài báo học thuật theo chuẩn quốc tế.", 95, 3);
                m3.getLessons().add(createLesson(m3, "Bài 3.1: Quản lý kế hoạch nghiên cứu và viết bài báo khoa học", LessonType.VIDEO, 45, 1, false, "https://www.youtube.com/watch?v=arj7oStGLkU", null, "Chiến lược tổ chức thời gian và kế hoạch viết đồ án, bài báo nghiên cứu khoa học chuyên nghiệp."));
                m3.getLessons().add(createLesson(m3, "Bài 3.2: Quy chuẩn trích dẫn APA/IEEE trong bài báo học thuật", LessonType.READING, 25, 2, false, null, null, "Tránh lỗi đạo văn (Plagiarism) và quy tắc trích dẫn tài liệu tham khảo chính xác tuyệt đối."));

                courseRepository.save(c);
            }

            LOGGER.info("Đã khởi tạo thành công hệ thống khóa học EduPro hoàn chỉnh với Video YouTube và nhiều Chương học!");

        } catch (Exception ex) {
            LOGGER.error("Lỗi khi khởi tạo khóa học mẫu: {}", ex.getMessage(), ex);
        }
    }

    private Document ensureDocument(String title, String author, String fileName, String fileType, String description,
                                    Category category, Department department, User creator) {
        return documentRepository.findByStatus(DocumentStatus.PUBLISHED).stream()
                .filter(d -> title.equalsIgnoreCase(d.getTitle()) || fileName.equalsIgnoreCase(d.getFileName()))
                .findFirst()
                .orElseGet(() -> {
                    Document doc = new Document();
                    doc.setTitle(title);
                    doc.setAuthorName(author);
                    doc.setFileName(fileName);
                    doc.setFilePath(fileName);
                    doc.setFileType(fileType);
                    doc.setDescription(description);
                    doc.setStatus(DocumentStatus.PUBLISHED);
                    doc.setCategory(category);
                    doc.setDepartment(department);
                    doc.setCreatedBy(creator);
                    doc.setPublishedAt(LocalDateTime.now().minusDays(7));
                    return documentRepository.save(doc);
                });
    }

    private CourseLesson createLesson(CourseModule module, String title, LessonType type, int duration, int order, boolean preview,
                                     String videoUrl, Document document, String content) {
        CourseLesson lesson = new CourseLesson();
        lesson.setModule(module);
        lesson.setTitle(title);
        lesson.setLessonType(type);
        lesson.setDurationMinutes(duration);
        lesson.setDisplayOrder(order);
        lesson.setPreviewAllowed(preview);
        lesson.setVideoUrl(videoUrl);
        lesson.setDocument(document);
        lesson.setContent(content);
        return lesson;
    }

    private Course createEduProCourseBase(String slug, String title, String author, String thumb, String shortDesc,
                                          CourseLevel level, int hours, Category cat, Department dept, User admin) {
        Course c = new Course();
        c.setSlug(slug);
        c.setTitle(title);
        c.setAuthorName(author);
        c.setThumbnailUrl(thumb);
        c.setShortDescription(shortDesc);
        c.setDescription(shortDesc + " Được thiết kế bài bản theo tiêu chuẩn học thuật với video bài giảng YouTube và tài liệu số đính kèm.");
        c.setLevel(level);
        c.setDurationHours(hours);
        c.setStatus(CourseStatus.PUBLISHED);
        c.setPublishedAt(LocalDateTime.now().minusDays(3));
        c.setCategory(cat);
        c.setDepartment(dept);
        c.setCreatedBy(admin);
        return c;
    }

    private CourseModule addModule(Course c, String title, String desc, int minutes, int order) {
        CourseModule m = new CourseModule();
        m.setCourse(c);
        m.setTitle(title);
        m.setDescription(desc);
        m.setEstimatedDurationMinutes(minutes);
        m.setDisplayOrder(order);
        c.getModules().add(m);
        return m;
    }

    @Transactional
    public void deleteCourseBySlugIfExists(String slug) {
        courseRepository.findBySlug(slug).ifPresent(course -> {
            courseRepository.delete(course);
            courseRepository.flush();
        });
    }
}
