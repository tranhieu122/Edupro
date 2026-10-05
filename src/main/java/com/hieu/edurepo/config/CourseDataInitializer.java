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
 * Tự động gắn tài liệu PDF học thuật thực tế trong uploads/ và link Video bài
 * giảng YouTube.
 */
@Component
@Order(3)
public class CourseDataInitializer implements CommandLineRunner {

        private static final Logger LOGGER = LoggerFactory.getLogger(CourseDataInitializer.class);

        private final CourseRepository courseRepository;
        private final CourseLessonRepository lessonRepository;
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
                this.lessonRepository = lessonRepository;
                this.categoryRepository = categoryRepository;
                this.departmentRepository = departmentRepository;
                this.documentRepository = documentRepository;
                this.userRepository = userRepository;
                this.seedEnabled = seedEnabled;
        }

        @Override
        @Transactional
        public void run(String... args) {
                if (!seedEnabled)
                        return;

                try {
                        // Nếu hệ thống đã nạp đủ các khóa học, giữ nguyên toàn bộ dữ liệu để bảo vệ
                        // tiến độ và lượt đăng ký của học viên
                        if (courseRepository.count() >= 11 && lessonRepository.count() >= 100) {
                                LOGGER.info("Hệ thống đã có {} khóa học và {} bài học đầy đủ. Bỏ qua khởi tạo để bảo toàn dữ liệu học viên.",
                                                courseRepository.count(), lessonRepository.count());
                                return;
                        }

                        LOGGER.info("Đang khởi tạo/cập nhật giáo trình khóa học EduPro với Video YouTube thực tế đang hoạt động...");

                        User admin = userRepository.findAll().stream().findFirst().orElse(null);
                        List<Category> categories = categoryRepository.findAll();
                        Category defaultCat = categories.isEmpty() ? null : categories.get(0);
                        List<Department> departments = departmentRepository.findAll();
                        Department defaultDept = departments.isEmpty() ? null : departments.get(0);

                        // 1. Ensure 3 real Document entities exist and point to actual PDF files in
                        // uploads/
                        Document docAi = ensureDocument(
                                        "Cẩm nang Kỹ thuật Prompt Engineering và Ứng dụng AI",
                                        "TS. Nguyễn Văn Hùng",
                                        "giao-trinh-prompt-engineering-ai.pdf",
                                        "application/pdf",
                                        "Tài liệu hướng dẫn an toàn, đạo đức và kỹ thuật viết câu lệnh prompt tối ưu cho mô hình ngôn ngữ lớn (LLM).",
                                        defaultCat, defaultDept, admin);

                        Document docSpring = ensureDocument(
                                        "Giáo trình Lập trình Web Spring Boot 3 và Java 21 Enterprise",
                                        "ThS. Trần Minh Đức",
                                        "giao-trinh-spring-boot-3-java-21.pdf",
                                        "application/pdf",
                                        "Giáo trình chuyên sâu về xây dựng Web RESTful API với Spring Boot 3.x, Spring Security 6 và Java 21 Virtual Threads.",
                                        defaultCat, defaultDept, admin);

                        Document docPython = ensureDocument(
                                        "Sổ tay Khoa học Dữ liệu và Trực quan hóa với Python",
                                        "TS. Lê Hoàng Mai",
                                        "giao-trinh-python-data-science.pdf",
                                        "application/pdf",
                                        "Cẩm nang hướng dẫn phân tích dữ liệu thực chiến với thư viện Pandas, NumPy, Matplotlib và Seaborn.",
                                        defaultCat, defaultDept, admin);

                        // =================================================================
                        // KHÓA HỌC 1: AI & PROMPT ENGINEERING
                        // =================================================================
                        if (courseRepository.findBySlug("nhap-mon-tri-tue-nhan-tao-va-prompt-engineering").isEmpty()) {
                                Course c1 = new Course();
                                c1.setTitle("Nhập môn Trí tuệ nhân tạo và Prompt Engineering");
                                c1.setSlug("nhap-mon-tri-tue-nhan-tao-va-prompt-engineering");
                                c1.setAuthorName("TS. Nguyễn Văn Hùng & Nhóm AI EduRepo");
                                c1.setThumbnailUrl(
                                                "https://images.unsplash.com/photo-1677442136019-21780ecad995?auto=format&fit=crop&w=800&q=80");
                                c1.setShortDescription(
                                                "Làm chủ tư duy Trí tuệ nhân tạo hiện đại, kỹ thuật thiết kế câu lệnh chuyên sâu (Prompt Engineering) và ứng dụng mô hình ngôn ngữ lớn (LLM) vào học tập và công việc.");
                                c1.setDescription(
                                                "Khóa học cung cấp kiến thức nền tảng vững chắc và kỹ năng thực hành toàn diện về Trí tuệ nhân tạo hiện đại. "
                                                                +
                                                                "Bạn sẽ học cách tương tác hiệu quả với các mô hình ngôn ngữ lớn tiên tiến (LLM) như GPT-4, Google Gemini, "
                                                                +
                                                                "nắm vững các kỹ thuật Prompting từ cơ bản đến nâng cao (Few-shot, Chain-of-Thought, ReAct), "
                                                                +
                                                                "và tự tay xây dựng hệ thống hỏi đáp thông minh trên kho học liệu nội sinh (RAG).");
                                c1.setLanguage("Tiếng Việt");
                                c1.setLevel(CourseLevel.BEGINNER);
                                c1.setDurationHours(16);
                                c1.setStatus(CourseStatus.PUBLISHED);
                                c1.setPublishedAt(LocalDateTime.now().minusDays(10));
                                c1.setCategory(defaultCat);
                                c1.setDepartment(defaultDept);
                                c1.setCreatedBy(admin);
                                c1.setPrerequisites(
                                                "Không yêu cầu kiến thức lập trình trước, chỉ cần biết sử dụng máy tính và trình duyệt web.");
                                c1.setTargetAudience(
                                                "Sinh viên, giảng viên, nhà nghiên cứu và người đi làm muốn tối ưu hóa năng suất bằng AI.");
                                c1.setOverviewHighlights(
                                                "Nắm bắt công nghệ cốt lõi của thế kỷ 21, chuyển hóa cách làm việc và nghiên cứu học thuật với sự trợ giúp của AI thế hệ mới.");

                                c1.getLearningObjectives().add(new LearningObjective(c1,
                                                "Hiểu rõ nguyên lý hoạt động của Generative AI và Large Language Models",
                                                0));
                                c1.getLearningObjectives().add(new LearningObjective(c1,
                                                "Làm chủ các mẫu thiết kế Prompt từ cơ bản đến nâng cao", 1));
                                c1.getLearningObjectives().add(new LearningObjective(c1,
                                                "Ứng dụng kỹ thuật Chain-of-Thought và Few-shot để giải bài toán phức tạp",
                                                2));
                                c1.getLearningObjectives().add(new LearningObjective(c1,
                                                "Biết cách kết nối mô hình ngôn ngữ lớn với tài liệu học thuật cá nhân (RAG)",
                                                3));

                                c1.getSkills().add(new CourseSkill(c1, "Prompt Engineering", 0));
                                c1.getSkills().add(new CourseSkill(c1, "Generative AI", 1));
                                c1.getSkills().add(new CourseSkill(c1, "RAG Pipeline", 2));
                                c1.getSkills().add(new CourseSkill(c1, "OpenAI API", 3));
                                c1.getSkills().add(new CourseSkill(c1, "Gemini API", 4));

                                c1.getTools().add(new CourseTool(c1, "OpenAI ChatGPT", 0));
                                c1.getTools().add(new CourseTool(c1, "Google Gemini", 1));
                                c1.getTools().add(new CourseTool(c1, "EduBot Assistant", 2));
                                c1.getTools().add(new CourseTool(c1, "Python", 3));

                                c1.getFaqs().add(new CourseFAQ(c1, "Khóa học này dành cho ai?",
                                                "Khóa học phù hợp cho cả người mới bắt đầu và người muốn hệ thống hóa kỹ năng ứng dụng AI vào thực tế học tập.",
                                                0));
                                c1.getFaqs().add(new CourseFAQ(c1, "Tôi có thể tải tài liệu về máy không?",
                                                "Tất cả bài học đều có đính kèm file PDF tài liệu học thuật chính thức để bạn tải về học offline.",
                                                1));
                                c1.getFaqs().add(new CourseFAQ(c1, "Tôi có thể xem lại bài giảng sau khi học xong không?",
                                                "Bạn có thể truy cập và xem lại toàn bộ bài giảng video cùng tài liệu học tập bất kỳ lúc nào mà không bị giới hạn.",
                                                2));

                                // Module 1
                                CourseModule m1_1 = new CourseModule();
                                m1_1.setCourse(c1);
                                m1_1.setTitle("Chương 1: Nền tảng Trí tuệ nhân tạo và Mô hình ngôn ngữ lớn (LLM)");
                                m1_1.setDescription(
                                                "Khám phá lịch sử phát triển, nguyên lý học máy cơ bản và cấu trúc vận hành của các mô hình sinh ngôn ngữ hiện đại.");
                                m1_1.setEstimatedDurationMinutes(120);
                                m1_1.setDisplayOrder(1);

                                CourseLesson l1_1 = createLesson(m1_1,
                                                "Bài 1.1: Giới thiệu cuộc cách mạng Generative AI", LessonType.READING,
                                                20, 1, true,
                                                null, null,
                                                "### 1. Cuộc cách mạng Generative AI\n\nTrong những năm gần đây, **Trí tuệ nhân tạo tạo sinh (Generative AI)** đã chuyển dịch mạnh mẽ từ các phòng thí nghiệm nghiên cứu ra thực tế đời sống...\n\n#### Điểm cốt lõi:\n- Khả năng thấu hiểu ngữ cảnh tự nhiên sâu sắc.\n- Sinh văn bản, mã nguồn, hình ảnh và phân tích tài liệu theo yêu cầu.\n- Tự động hóa các tác vụ lặp lại và hỗ trợ sáng tạo học thuật vượt bậc.");
                                m1_1.getLessons().add(l1_1);

                                CourseLesson l1_2 = createLesson(m1_1,
                                                "Bài 1.2: Giới thiệu chuyên sâu về Large Language Models (LLM)",
                                                LessonType.VIDEO, 30, 2, true,
                                                "https://www.youtube.com/watch?v=zjkBMFhNj_g", null,
                                                "Bài giảng nổi tiếng của Andrej Karpathy giải thích chi tiết về nguyên lý hoạt động, quá trình tiền huấn luyện và tinh chỉnh các mô hình ngôn ngữ lớn.");
                                m1_1.getLessons().add(l1_2);

                                CourseLesson l1_3 = createLesson(m1_1,
                                                "Bài 1.3: Cẩm nang ứng dụng AI và Prompt Engineering",
                                                LessonType.DOCUMENT, 40, 3, false,
                                                null, docAi,
                                                "Tài liệu nghiên cứu chuyên sâu về đạo đức AI, an toàn dữ liệu và kỹ thuật câu lệnh tối ưu trong môi trường giáo dục đại học.");
                                m1_1.getLessons().add(l1_3);

                                c1.getModules().add(m1_1);

                                // Module 2
                                CourseModule m1_2 = new CourseModule();
                                m1_2.setCourse(c1);
                                m1_2.setTitle("Chương 2: Nghệ thuật và Khoa học Prompt Engineering");
                                m1_2.setDescription(
                                                "Thực chiến các công thức xây dựng câu lệnh: vai trò, ngữ cảnh, định dạng đầu ra và các phương pháp Few-shot.");
                                m1_2.setEstimatedDurationMinutes(180);
                                m1_2.setDisplayOrder(2);

                                CourseLesson l1_4 = createLesson(m1_2,
                                                "Bài 2.1: Bộ khung câu lệnh chuẩn (Role - Context - Task - Format)",
                                                LessonType.READING, 25, 1, false,
                                                null, null,
                                                "### Công thức thiết kế câu lệnh chuẩn 4 bước\n\n1. **Role (Vai trò)**: Đặt cho AI một vị trí chuyên gia (ví dụ: 'Bạn là chuyên gia thẩm định học liệu...').\n2. **Context (Bối cảnh)**: Cung cấp đầy đủ thông tin môi trường và học phần liên quan.\n3. **Task (Nhiệm vụ cụ thể)**: Nêu rõ yêu cầu cần hoàn thành.\n4. **Format (Định dạng kết quả)**: Bảng biểu, mã JSON, gạch đầu dòng Markdown...");
                                m1_2.getLessons().add(l1_4);

                                CourseLesson l1_5 = createLesson(m1_2,
                                                "Bài 2.2: Kỹ thuật Chain-of-Thought và Suy luận từng bước",
                                                LessonType.VIDEO, 35, 2, false,
                                                "https://www.youtube.com/watch?v=jC4v5AS4RIM", null,
                                                "Bài giảng chuyên sâu từ chuyên gia AI Andrej Karpathy về bản chất của LLM và cách định hướng tư duy từng bước cho AI.");
                                m1_2.getLessons().add(l1_5);

                                c1.getModules().add(m1_2);

                                // Module 3
                                CourseModule m1_3 = new CourseModule();
                                m1_3.setCourse(c1);
                                m1_3.setTitle("Chương 3: Xây dựng Trợ lý học tập thông minh với RAG");
                                m1_3.setDescription(
                                                "Tích hợp tài liệu học thuật số EduRepo vào mô hình ngôn ngữ lớn để trả lời câu hỏi chính xác.");
                                m1_3.setEstimatedDurationMinutes(200);
                                m1_3.setDisplayOrder(3);

                                CourseLesson l1_6 = createLesson(m1_3,
                                                "Bài 3.1: Kiến trúc Retrieval-Augmented Generation (RAG)",
                                                LessonType.DOCUMENT, 40, 1, false,
                                                null, docAi,
                                                "Khám phá quy trình trích xuất văn bản (Chunking), mã hóa vector (Embedding) và truy vấn ngữ nghĩa trong EduRepo.");
                                m1_3.getLessons().add(l1_6);

                                CourseLesson l1_7 = createLesson(m1_3, "Bài 3.2: Kết nối API và chạy mô hình thực tế",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=aircAruvnKk", null,
                                                "Xem chuyên gia demo từng bước gọi API OpenAI/Gemini và xử lý kết quả streaming trực tiếp.");
                                m1_3.getLessons().add(l1_7);

                                c1.getModules().add(m1_3);

                                if (admin != null) {
                                        c1.getReviews().add(new CourseReview(c1, admin, 5,
                                                        "Khóa học rất thực tế, kiến thức rõ ràng và dễ ứng dụng ngay vào công việc nghiên cứu học tập!"));
                                }
                                courseRepository.save(c1);
                        }

                        // =================================================================
                        // KHÓA HỌC 2: SPRING BOOT 3 & JAVA 21
                        // =================================================================
                        if (courseRepository.findBySlug("lap-trinh-web-hien-dai-voi-spring-boot-3-java-21").isEmpty()) {
                                Course c2 = new Course();
                                c2.setTitle("Lập trình Web hiện đại với Spring Boot 3 & Java 21");
                                c2.setSlug("lap-trinh-web-hien-dai-voi-spring-boot-3-java-21");
                                c2.setAuthorName("ThS. Trần Minh Đức");
                                c2.setThumbnailUrl(
                                                "https://images.unsplash.com/photo-1517694712202-14dd9538aa97?auto=format&fit=crop&w=800&q=80");
                                c2.setShortDescription(
                                                "Xây dựng các ứng dụng Web và RESTful API chuẩn doanh nghiệp với Spring Boot 3.x, Spring Security 6, Virtual Threads của Java 21 và kiến trúc Clean Architecture.");
                                c2.setDescription(
                                                "Khóa học hướng dẫn trọn vẹn quy trình xây dựng các dịch vụ Web mạnh mẽ, có khả năng mở rộng cao trên nền tảng Spring Boot 3 và Java 21 LTS. "
                                                                +
                                                                "Học viên sẽ thực hành thiết kế cơ sở dữ liệu với Spring Data JPA, kiểm soát phân quyền đa tầng bằng Spring Security 6, "
                                                                +
                                                                "áp dụng các kỹ thuật lập trình bất đồng bộ với Virtual Threads và kiểm thử tự động toàn diện.");
                                c2.setLanguage("Tiếng Việt");
                                c2.setLevel(CourseLevel.INTERMEDIATE);
                                c2.setDurationHours(24);
                                c2.setStatus(CourseStatus.PUBLISHED);
                                c2.setPublishedAt(LocalDateTime.now().minusDays(5));
                                c2.setCategory(defaultCat);
                                c2.setDepartment(defaultDept);
                                c2.setCreatedBy(admin);
                                c2.setPrerequisites(
                                                "Kiến thức cơ bản về Java Core và lập trình hướng đối tượng (OOP).");
                                c2.setTargetAudience(
                                                "Sinh viên ngành Công nghệ thông tin, kỹ sư phần mềm muốn làm chủ Spring Boot 3.x và Java 21.");
                                c2.setOverviewHighlights(
                                                "Trở thành kỹ sư Backend chuyên nghiệp với tư duy kiến trúc sạch, nắm vững các chuẩn mực phát triển phần mềm doanh nghiệp và thành thạo công nghệ Java hiện đại nhất.");

                                c2.getLearningObjectives().add(new LearningObjective(c2,
                                                "Thành thạo kiến trúc Spring Boot 3 và hệ sinh thái Spring Framework",
                                                0));
                                c2.getLearningObjectives().add(new LearningObjective(c2,
                                                "Nắm vững các tính năng mới của Java 21: Virtual Threads, Pattern Matching, Record",
                                                1));
                                c2.getLearningObjectives().add(new LearningObjective(c2,
                                                "Thiết kế và bảo mật API với Spring Security 6 & Session/JWT", 2));
                                c2.getLearningObjectives().add(new LearningObjective(c2,
                                                "Tối ưu hóa truy vấn CSDL với Spring Data JPA & Hibernate", 3));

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
                                m2_1.setDescription(
                                                "Khám phá hệ sinh thái Spring Boot 3, cơ chế cấu hình tự động và luồng ảo Virtual Threads.");
                                m2_1.setEstimatedDurationMinutes(180);
                                m2_1.setDisplayOrder(1);

                                CourseLesson l2_1 = createLesson(m2_1,
                                                "Bài 1.1: Khám phá Java 21 LTS - Virtual Threads và Records",
                                                LessonType.READING, 30, 1, true,
                                                null, null,
                                                "### Java 21 LTS: Cột mốc quan trọng của hệ sinh thái Java\n\nJava 21 mang đến **Virtual Threads (Project Loom)**, cho phép hệ thống xử lý hàng triệu request đồng thời với chi phí bộ nhớ cực thấp...\n\n```java\ntry (var executor = Executors.newVirtualThreadPerTaskExecutor()) {\n    IntStream.range(0, 10_000).forEach(i -> executor.submit(() -> {\n        Thread.sleep(Duration.ofSeconds(1));\n        return i;\n    }));\n}\n```");
                                m2_1.getLessons().add(l2_1);

                                CourseLesson l2_2 = createLesson(m2_1,
                                                "Bài 1.2: Khởi tạo dự án Spring Boot 3 chuẩn Enterprise từ đầu",
                                                LessonType.VIDEO, 45, 2, true,
                                                "https://www.youtube.com/watch?v=9SGDpanrc8U", null,
                                                "Video hướng dẫn từng bước tạo project Spring Boot 3 với Spring Initializr, cấu hình Maven, kết nối MySQL và cấu trúc thư mục Controller-Service-Repository.");
                                m2_1.getLessons().add(l2_2);

                                CourseLesson l2_3 = createLesson(m2_1,
                                                "Bài 1.3: Giáo trình Spring Boot 3 & Java 21 Enterprise",
                                                LessonType.DOCUMENT, 60, 3, false,
                                                null, docSpring,
                                                "Tài liệu học tập chính thức với đầy đủ lý thuyết, sơ đồ kiến trúc và mẫu code thực hành chuẩn Clean Architecture.");
                                m2_1.getLessons().add(l2_3);

                                c2.getModules().add(m2_1);

                                // Module 2: RESTful API, JPA & Security
                                CourseModule m2_2 = new CourseModule();
                                m2_2.setCourse(c2);
                                m2_2.setTitle("Chương 2: Thiết kế RESTful API, Spring Data JPA & Spring Security 6");
                                m2_2.setDescription(
                                                "Xây dựng API chuẩn REST, quản lý giao dịch CSDL với Hibernate và kiểm soát phân quyền đa tầng.");
                                m2_2.setEstimatedDurationMinutes(240);
                                m2_2.setDisplayOrder(2);

                                CourseLesson l2_4 = createLesson(m2_2,
                                                "Bài 2.1: Tối ưu truy vấn Spring Data JPA & Hibernate tránh N+1",
                                                LessonType.VIDEO, 40, 1, false,
                                                "https://www.youtube.com/watch?v=8SGI_XS5OPw", null,
                                                "Video phân tích chuyên sâu về FetchType.LAZY, FetchType.EAGER, @EntityGraph và giải pháp loại bỏ triệt để lỗi N+1 Query.");
                                m2_2.getLessons().add(l2_4);

                                CourseLesson l2_5 = createLesson(m2_2,
                                                "Bài 2.2: Phân quyền và bảo mật ứng dụng với Spring Security 6",
                                                LessonType.VIDEO, 50, 2, false,
                                                "https://www.youtube.com/watch?v=b9O9NI-RJ3o", null,
                                                "Hướng dẫn xây dựng SecurityFilterChain, mã hóa mật khẩu BCrypt, cơ chế kiểm soát CSRF và phân quyền theo Role/Authority.");
                                m2_2.getLessons().add(l2_5);

                                CourseLesson l2_6 = createLesson(m2_2, "Bài 2.3: Cẩm nang thực hành Spring Security 6",
                                                LessonType.DOCUMENT, 45, 3, false,
                                                null, docSpring,
                                                "Tài liệu chi tiết hướng dẫn thiết lập bảo mật nhiều tầng cho ứng dụng Web và RESTful API doanh nghiệp.");
                                m2_2.getLessons().add(l2_6);

                                c2.getModules().add(m2_2);

                                if (admin != null) {
                                        c2.getReviews().add(new CourseReview(c2, admin, 5,
                                                        "Khóa học rất chi tiết và cập nhật đầy đủ kiến thức mới của Java 21 và Spring Boot 3!"));
                                }
                                courseRepository.save(c2);
                        }

                        // =================================================================
                        // KHÓA HỌC 3: KHOA HỌC DỮ LIỆU VỚI PYTHON
                        // =================================================================
                        if (courseRepository.findBySlug("khoa-hoc-du-lieu-va-truc-quan-hoa-voi-python").isEmpty()) {
                                Course c3 = new Course();
                                c3.setTitle("Khoa học Dữ liệu và Trực quan hóa với Python");
                                c3.setSlug("khoa-hoc-du-lieu-va-truc-quan-hoa-voi-python");
                                c3.setAuthorName("TS. Lê Hoàng Mai");
                                c3.setThumbnailUrl(
                                                "https://images.unsplash.com/photo-1551288049-bebda4e38f71?auto=format&fit=crop&w=800&q=80");
                                c3.setShortDescription(
                                                "Khám phá thế giới phân tích dữ liệu: từ thu thập, làm sạch, xử lý với Pandas, NumPy đến trực quan hóa chuyên nghiệp với Matplotlib & Seaborn.");
                                c3.setDescription(
                                                "Khóa học trang bị các công cụ và kỹ thuật nền tảng của nhà khoa học dữ liệu hiện đại. "
                                                                +
                                                                "Bạn sẽ thành thạo xử lý các tập dữ liệu lớn, làm sạch dữ liệu nhiễu, phân tích khám phá (EDA) "
                                                                +
                                                                "và tạo ra các biểu đồ sinh động phục vụ báo cáo và nghiên cứu.");
                                c3.setLanguage("Tiếng Việt");
                                c3.setLevel(CourseLevel.BEGINNER);
                                c3.setDurationHours(14);
                                c3.setStatus(CourseStatus.PUBLISHED);
                                c3.setPublishedAt(LocalDateTime.now().minusDays(2));
                                c3.setCategory(defaultCat);
                                c3.setDepartment(defaultDept);
                                c3.setCreatedBy(admin);

                                c3.getLearningObjectives().add(new LearningObjective(c3,
                                                "Thu thập và xử lý các tập dữ liệu bảng thực tế", 0));
                                c3.getLearningObjectives().add(new LearningObjective(c3,
                                                "Thành thạo thư viện Pandas và NumPy để làm sạch dữ liệu", 1));
                                c3.getLearningObjectives().add(new LearningObjective(c3,
                                                "Thiết kế biểu đồ trực quan hóa dữ liệu sinh động", 2));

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
                                m3_1.setDescription(
                                                "Cấu trúc Series, DataFrame và các thao tác lọc, nhóm, biến đổi dữ liệu.");
                                m3_1.setEstimatedDurationMinutes(150);
                                m3_1.setDisplayOrder(1);

                                CourseLesson l3_1 = createLesson(m3_1,
                                                "Bài 1.1: Nhập môn DataFrame và Series trong Pandas",
                                                LessonType.READING, 25, 1, true,
                                                null, null,
                                                "### Làm việc với Pandas DataFrame\n\nPandas là thư viện tiêu chuẩn để thao tác với dữ liệu có cấu trúc dạng bảng trong Python...\n\n```python\nimport pandas as pd\ndf = pd.read_csv('students_data.csv')\nprint(df.describe())\n```");
                                m3_1.getLessons().add(l3_1);

                                CourseLesson l3_2 = createLesson(m3_1,
                                                "Bài 1.2: Phân tích dữ liệu thực chiến với Python Pandas",
                                                LessonType.VIDEO, 45, 2, true,
                                                "https://www.youtube.com/watch?v=vmEHCJofslg", null,
                                                "Video hướng dẫn từng bước xử lý dữ liệu thực tế: đọc file CSV, lọc dữ liệu khuyết thiếu, groupby và tính toán thống kê.");
                                m3_1.getLessons().add(l3_2);

                                CourseLesson l3_3 = createLesson(m3_1,
                                                "Bài 1.3: Sổ tay thực hành Khoa học Dữ liệu Python",
                                                LessonType.DOCUMENT, 40, 3, false,
                                                null, docPython,
                                                "Tài liệu tham khảo chính thức gồm tóm tắt lệnh Pandas, NumPy và các mẹo tối ưu hóa hiệu năng xử lý dữ liệu lớn.");
                                m3_1.getLessons().add(l3_3);

                                c3.getModules().add(m3_1);

                                // Module 2: Trực quan hóa dữ liệu với Matplotlib & Seaborn
                                CourseModule m3_2 = new CourseModule();
                                m3_2.setCourse(c3);
                                m3_2.setTitle("Chương 2: Trực quan hóa dữ liệu với Matplotlib và Seaborn");
                                m3_2.setDescription(
                                                "Biến các con số khô khan thành biểu đồ trực quan, sinh động và giàu thông tin.");
                                m3_2.setEstimatedDurationMinutes(180);
                                m3_2.setDisplayOrder(2);

                                CourseLesson l3_4 = createLesson(m3_2,
                                                "Bài 2.1: Vẽ biểu đồ trực quan hóa dữ liệu đỉnh cao", LessonType.VIDEO,
                                                45, 1, false,
                                                "https://www.youtube.com/watch?v=LHBE6Q9XlzI", null,
                                                "Video hướng dẫn thiết kế các biểu đồ Line plot, Bar chart, Scatter plot, Histogram và Heatmap với Matplotlib & Seaborn.");
                                m3_2.getLessons().add(l3_4);

                                CourseLesson l3_5 = createLesson(m3_2,
                                                "Bài 2.2: Cẩm nang Trực quan hóa dữ liệu thực chiến",
                                                LessonType.DOCUMENT, 40, 2, false,
                                                null, docPython,
                                                "Tài liệu hướng dẫn lựa chọn đúng loại biểu đồ cho từng bài toán kinh doanh và quy chuẩn trình bày báo cáo trực quan.");
                                m3_2.getLessons().add(l3_5);

                                c3.getModules().add(m3_2);

                                if (admin != null) {
                                        c3.getReviews().add(new CourseReview(c3, admin, 5,
                                                        "Nội dung rất hay, có sẵn file PDF giáo trình để tải về thực hành!"));
                                }
                                courseRepository.save(c3);
                        }

                        // =================================================================
                        // CÁC KHÓA HỌC CHUYÊN ĐỀ EDUPRO (CHUẨN COURSERA - TÁC GIẢ EDUPRO)
                        // =================================================================

                        // Dải 1: Phát triển Java cho kỹ sư phần mềm
                        // Khóa 1: Giới thiệu về phát triển phần mềm
                        if (courseRepository.findBySlug("gioi-thieu-ve-phat-trien-phan-mem").isEmpty()) {
                                Course c = createEduProCourseBase("gioi-thieu-ve-phat-trien-phan-mem",
                                                "Giới thiệu về phát triển phần mềm", "EduPro",
                                                "https://images.unsplash.com/photo-1573496359142-b8d87734a5a2?auto=format&fit=crop&w=600&q=80",
                                                "Tìm hiểu các nguyên lý cốt lõi của kỹ thuật phần mềm, vòng đời SDLC, quy trình Agile/Scrum, kiến trúc phần mềm và văn hóa kỹ thuật hiện đại.",
                                                CourseLevel.BEGINNER, 24, defaultCat, defaultDept, admin);

                                // Module 1 (4 lessons)
                                CourseModule m1 = addModule(c,
                                                "Chương 1: Bản chất của Kỹ thuật Phần mềm & Vòng đời SDLC",
                                                "Hiểu rõ sự khác biệt giữa lập trình và kỹ thuật phần mềm, các mô hình SDLC kinh điển và quy trình Agile.",
                                                120, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Kỹ thuật phần mềm vs Lập trình thông thường: Tư duy hệ thống và quy mô",
                                                LessonType.READING, 25, 1, true, null, null,
                                                "### Kỹ thuật phần mềm vs Lập trình thông thường\n\n" +
                                                                "Nhiều người mới bắt đầu thường đồng nhất giữa **lập trình (programming)** và **kỹ thuật phần mềm (software engineering)**. Tuy nhiên, lập trình chủ yếu tập trung vào việc viết mã để một máy tính thực thi một tác vụ cụ thể, trong khi kỹ thuật phần mềm là kỷ luật ứng dụng các nguyên lý khoa học máy tính, quản lý dự án và đảm bảo chất lượng để xây dựng, vận hành và tiến hóa các hệ thống phần mềm có quy mô lớn theo thời gian.\n\n"
                                                                +
                                                                "#### 1. Cuộc khủng hoảng phần mềm (The Software Crisis)\n"
                                                                +
                                                                "Vào những năm 1960, các dự án phần mềm ngày càng trở nên phức tạp, dẫn đến tình trạng vượt ngân sách, trễ hạn và chứa đầy lỗi nghiêm trọng. Thuật ngữ 'Software Engineering' ra đời tại hội nghị NATO năm 1968 nhằm định hình một phương pháp tiếp cận có hệ thống, kỷ luật và có thể đo lường được.\n\n"
                                                                +
                                                                "#### 2. Các yếu tố cốt lõi của Kỹ thuật phần mềm\n" +
                                                                "- **Quy mô (Scale):** Phần mềm không chỉ chạy cho một người dùng mà phải phục vụ hàng triệu người dùng đồng thời.\n"
                                                                +
                                                                "- **Thời gian (Time):** Mã nguồn phải duy trì được trong 5, 10 năm hoặc lâu hơn khi đội ngũ lập trình viên liên tục thay đổi.\n"
                                                                +
                                                                "- **Thỏa hiệp (Trade-offs):** Kỹ sư luôn phải cân đối giữa tốc độ phát triển, độ tin cậy, hiệu năng và chi phí hạ tầng."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Quy trình phát triển phần mềm theo mô hình Agile/Scrum",
                                                LessonType.VIDEO, 35, 2, true,
                                                "https://www.youtube.com/watch?v=XU0llRltyFM", null,
                                                "Video bài giảng chuyên sâu về phương pháp luận Agile, Scrum Framework và cách vận hành Sprint trong doanh nghiệp công nghệ hiện đại."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.3: Các mô hình SDLC kinh điển: Waterfall, V-Model đến Agile & DevOps",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### So sánh các mô hình vòng đời phát triển phần mềm (SDLC)\n\n" +
                                                                "Mỗi mô hình SDLC định nghĩa các giai đoạn từ tiếp nhận yêu cầu, phân tích, thiết kế, triển khai mã nguồn, kiểm thử đến bảo trì.\n\n"
                                                                +
                                                                "#### Waterfall (Mô hình thác nước)\n" +
                                                                "- Các giai đoạn diễn ra tuần tự, giai đoạn sau chỉ bắt đầu khi giai đoạn trước đã hoàn thành và nghiệm thu.\n"
                                                                +
                                                                "- **Ưu điểm:** Cấu trúc rõ ràng, dễ quản lý mốc thời gian.\n"
                                                                +
                                                                "- **Nhược điểm:** Kém linh hoạt khi yêu cầu thay đổi, rủi ro phát hiện lỗi muộn ở giai đoạn kiểm thử.\n\n"
                                                                +
                                                                "#### Agile & DevOps\n" +
                                                                "- Chia nhỏ sản phẩm thành các phần tăng trưởng (increments) có thể phân phối sau mỗi chu kỳ ngắn (1-4 tuần).\n"
                                                                +
                                                                "- Tích hợp phản hồi liên tục từ người dùng và tự động hóa quy trình phân phối sản phẩm."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.4: Cẩm nang quy chuẩn viết mã và quản lý mã nguồn Git",
                                                LessonType.DOCUMENT, 30, 4, false, null, docSpring,
                                                "Tài liệu hướng dẫn quy chuẩn Git Branching, Code Review, quy tắc Clean Code và tài liệu hóa phần mềm trong môi trường chuyên nghiệp."));

                                // Module 2 (4 lessons)
                                CourseModule m2 = addModule(c,
                                                "Chương 2: Quản lý mã nguồn hiện đại với Git & Quy trình Code Review",
                                                "Làm chủ Git ở mức độ bản chất, quy chuẩn tạo nhánh và kỹ năng đánh giá mã nguồn chuyên nghiệp.",
                                                110, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Git Internals: Cây đối tượng Commit, Blob, Tree và DAG",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Bản chất cấu trúc dữ liệu bên trong Git\n\n" +
                                                                "Git không lưu trữ sự thay đổi theo dạng diff từng dòng (delta storage) mà lưu ảnh chụp nhanh (snapshot) của toàn bộ hệ thống tệp tin qua cấu trúc đồ thị có hướng không chu trình (Directed Acyclic Graph - DAG).\n\n"
                                                                +
                                                                "#### Bốn đối tượng cốt lõi trong `.git/objects`:\n" +
                                                                "1. **Blob (Binary Large Object):** Chỉ lưu nội dung của tệp tin, không lưu tên hay quyền truy cập.\n"
                                                                +
                                                                "2. **Tree:** Đại diện cho thư mục, ánh xạ tên tệp tin với hash SHA-1 của Blob hoặc Sub-tree tương ứng.\n"
                                                                +
                                                                "3. **Commit:** Chứa con trỏ tới Tree gốc, thông tin tác giả, thời gian, thông điệp commit và hash của commit cha (parent commits).\n"
                                                                +
                                                                "4. **Annotated Tag:** Điểm đánh dấu phiên bản cố định trong lịch sử dự án."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Thực hành Git & GitHub cho kỹ sư phần mềm chuyên nghiệp",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=RGOj5yH7evk", null,
                                                "Bài giảng video thực hành các thao tác Git thiết yếu: rebase, cherry-pick, giải quyết xung đột (merge conflicts) và làm việc nhóm trên GitHub."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.3: Chiến lược phân nhánh: GitFlow vs Trunk-based Development",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Lựa chọn chiến lược phân nhánh cho dự án phần mềm\n\n" +
                                                                "#### GitFlow\n" +
                                                                "- Sử dụng các nhánh cố định: `main` (production), `develop` (staging) và các nhánh phụ trợ: `feature/*`, `release/*`, `hotfix/*`.\n"
                                                                +
                                                                "- Phù hợp với các sản phẩm có chu kỳ phát hành định kỳ (ví dụ: phần mềm đóng gói, ứng dụng di động theo đợt).\n\n"
                                                                +
                                                                "#### Trunk-based Development\n" +
                                                                "- Mọi kỹ sư tích hợp mã nguồn trực tiếp vào một nhánh chính (`main`/`trunk`) thường xuyên, tối thiểu 1 lần/ngày.\n"
                                                                +
                                                                "- Kết hợp chặt chẽ với **Feature Flags** và quy trình CI/CD tự động.\n"
                                                                +
                                                                "- Là tiêu chuẩn vàng tại các công ty công nghệ phát triển nhanh như Google, Netflix, Meta."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.4: Quy chuẩn kỹ thuật về Code Review và Pull Request trong doanh nghiệp",
                                                LessonType.READING, 20, 4, false, null, null,
                                                "### Nghệ thuật và kỷ luật Code Review\n\n" +
                                                                "Code Review không phải là tìm kiếm lỗi chính tả hay tranh cãi về phong cách thụt lề (việc này nên do Linter và Formatter tự động hóa). Mục tiêu chính của Code Review là:\n\n"
                                                                +
                                                                "- Đảm bảo thiết kế kiến trúc phù hợp và tính dễ bảo trì lâu dài.\n"
                                                                +
                                                                "- Phát hiện các lỗ hổng bảo mật, lỗi logic ngầm và rủi ro hiệu năng.\n"
                                                                +
                                                                "- Chia sẻ tri thức nghiệp vụ giữa các thành viên trong nhóm.\n"
                                                                +
                                                                "- Đưa ra nhận xét mang tính xây dựng, tôn trọng đồng nghiệp và đặt câu hỏi thay vì ra lệnh."));

                                // Module 3 (4 lessons)
                                CourseModule m3 = addModule(c,
                                                "Chương 3: Phân tích yêu cầu, Mô hình hóa và Thiết kế Hệ thống UML",
                                                "Chuyển hóa nghiệp vụ thực tế thành đặc tả kỹ thuật và mô hình kiến trúc phân lớp chuẩn mực.",
                                                115, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Từ User Stories đến Đặc tả Kỹ thuật SRS (Software Requirements Specification)",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Phân tích yêu cầu phần mềm chuẩn công nghiệp\n\n" +
                                                                "#### Cấu trúc User Story chuẩn\n" +
                                                                "`As a [role], I want to [action], so that [business value]`\n\n"
                                                                +
                                                                "#### Tiêu chí INVEST cho User Story chất lượng cao\n" +
                                                                "- **I**ndependent: Độc lập với các story khác.\n" +
                                                                "- **N**egotiable: Có thể thương lượng giải pháp.\n" +
                                                                "- **V**aluable: Mang lại giá trị trực tiếp cho khách hàng/doanh nghiệp.\n"
                                                                +
                                                                "- **E**stimable: Đội ngũ kỹ sư có thể ước lượng được độ phức tạp.\n"
                                                                +
                                                                "- **S**mall: Đủ nhỏ để hoàn thành trong 1 Sprint.\n" +
                                                                "- **T**estable: Có tiêu chí nghiệm thu (Acceptance Criteria - Gherkin Given/When/Then) rõ ràng.\n\n"
                                                                +
                                                                "#### Phân biệt Yêu cầu Chức năng (Functional) & Phi chức năng (Non-Functional)\n"
                                                                +
                                                                "Yêu cầu phi chức năng (NFR) xác định các thuộc tính chất lượng hệ thống như: Độ trễ (Latency < 200ms tại p99), Khả năng sẵn sàng (Availability 99.99%), Khả năng mở rộng (Scalability) và Bảo mật dữ liệu."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Các mô hình kiến trúc phần mềm doanh nghiệp phổ biến",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=SqcXvc3ZmRU", null,
                                                "Video bài giảng phân tích và so sánh các phong cách kiến trúc: Monolithic, Microservices, Event-Driven, Serverless và Clean/Hexagonal Architecture."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.3: Mô hình hóa hệ thống với UML: Class Diagram và Sequence Diagram",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Sử dụng UML trong thiết kế kỹ thuật\n\n" +
                                                                "#### 1. Sơ đồ lớp (Class Diagram)\n" +
                                                                "Mô tả cấu trúc tĩnh của hệ thống qua các lớp, thuộc tính, phương thức và các mối quan hệ:\n"
                                                                +
                                                                "- **Dependency (Phụ thuộc):** Lớp A sử dụng lớp B làm tham số phương thức (`- - ->`).\n"
                                                                +
                                                                "- **Association (Liên kết):** Lớp A giữ tham chiếu tới lớp B (`--->`).\n"
                                                                +
                                                                "- **Aggregation (Tụ hợp):** Quan hệ Has-A lỏng lẻo, B tồn tại độc lập khi A bị hủy (`◇---`).\n"
                                                                +
                                                                "- **Composition (Hợp thành):** Quan hệ Has-A chặt chẽ, B biến mất khi A bị hủy (`◆---`).\n"
                                                                +
                                                                "- **Inheritance (Kế thừa / Thực thi):** Is-A hoặc Implements (`─▷` hoặc `- - -▷`).\n\n"
                                                                +
                                                                "#### 2. Sơ đồ tuần tự (Sequence Diagram)\n" +
                                                                "Mô tả sự tương tác động giữa các đối tượng theo trục thời gian, làm rõ luồng gọi hàm từ Controller -> Service -> Repository -> Database."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.4: Chuyển hóa sơ đồ phân tích nghiệp vụ thành mã nguồn hướng đối tượng",
                                                LessonType.READING, 20, 4, false, null, null,
                                                "### Chuyển giao thiết kế sang mã nguồn (Design to Code)\n\n" +
                                                                "Cách xây dựng các Domain Entities, Value Objects và Service Interfaces từ bản vẽ thiết kế kỹ thuật, đảm bảo mã nguồn tuân thủ nguyên tắc Single Responsibility và dễ dàng mở rộng."));

                                // Module 4 (4 lessons)
                                CourseModule m4 = addModule(c,
                                                "Chương 4: Đảm bảo chất lượng, Kiểm thử và Tự động hóa CI/CD",
                                                "Thiết lập văn hóa chất lượng, thấu hiểu kim tự tháp kiểm thử và tự động hóa với CI/CD Pipeline.",
                                                120, 4);
                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.1: Kim tự tháp kiểm thử phần mềm (The Test Pyramid)",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Kim tự tháp kiểm thử (Test Pyramid)\n\n" +
                                                                "Được đề xuất bởi Mike Cohn và phổ biến bởi Martin Fowler, mô hình kim tự tháp chia chiến lược kiểm thử thành 3 tầng cốt lõi:\n\n"
                                                                +
                                                                "1. **Tầng đáy - Unit Tests (70%):**\n" +
                                                                "   - Kiểm tra các hàm, phương thức nhỏ nhất trong điều kiện cô lập.\n"
                                                                +
                                                                "   - Thời gian chạy tính bằng mili-giây, chi phí bảo trì thấp, độ ổn định cực cao.\n"
                                                                +
                                                                "2. **Tầng giữa - Integration Tests (20%):**\n" +
                                                                "   - Kiểm tra sự tương tác giữa các thành phần: Service kết nối Database, Message Queue hoặc bên thứ 3.\n"
                                                                +
                                                                "   - Đảm bảo các mảnh ghép hoạt động nhịp nhàng cùng nhau.\n"
                                                                +
                                                                "3. **Tầng đỉnh - End-to-End (E2E) & UI Tests (10%):**\n"
                                                                +
                                                                "   - Mô phỏng hành vi của người dùng thật từ giao diện tới cơ sở dữ liệu.\n"
                                                                +
                                                                "   - Tốc độ chạy chậm nhất, dễ xảy ra lỗi chập chờn (flaky tests), chi phí bảo trì cao nhất."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.2: Quy trình CI/CD và tự động hóa kiểm thử phần mềm",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=scEDHsr3APg", null,
                                                "Video hướng dẫn thiết lập Pipeline Tích hợp liên tục (CI) và Phân phối liên tục (CD) với GitHub Actions, tự động chạy Unit Test và đóng gói Docker container."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.3: Xây dựng Pipeline CI/CD hoàn chỉnh với GitHub Actions",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Thực hành thiết lập file workflow GitHub Actions\n\n" +
                                                                "Cấu hình chi tiết workflow `.github/workflows/ci.yml` tự động build mã nguồn Java với Maven, chạy toàn bộ bộ kiểm thử tự động, kiểm tra chất lượng mã nguồn bằng SonarQube và đẩy artifact lên kho lưu trữ khi có Pull Request mới."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.4: Cẩm nang Best Practices về kiểm thử tự động và đảm bảo chất lượng QA/QC",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu quy chuẩn về độ bao phủ mã nguồn (Code Coverage), phân tích mã tĩnh (Static Code Analysis) và tiêu chuẩn chất lượng đầu ra phần mềm."));

                                // Module 5 (4 lessons)
                                CourseModule m5 = addModule(c,
                                                "Chương 5: Văn hóa Kỹ thuật, Bảo mật và Lộ trình Kỹ sư Phần mềm",
                                                "Định hình tư duy giải quyết sự cố, bảo mật Security by Design và con đường thăng tiến chuyên môn.",
                                                110, 5);
                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.1: Văn hóa Kỹ thuật Xuất sắc: Blameless Post-mortem và Quản lý Nợ Kỹ thuật",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Văn hóa Kỹ thuật Xuất sắc (Engineering Excellence)\n\n" +
                                                                "#### 1. Blameless Post-mortem (Hậu kiểm không đổ lỗi)\n"
                                                                +
                                                                "Khi sự cố sản xuất (Production Incident) xảy ra, mục tiêu không phải là tìm ra ai đã đẩy đoạn mã lỗi, mà là tìm hiểu lý do tại sao hệ thống và quy trình lại cho phép lỗi đó lọt ra môi trường sản xuất. Đặt trọng tâm vào việc gia cố rào chắn tự động hóa.\n\n"
                                                                +
                                                                "#### 2. Quản lý Nợ Kỹ thuật (Technical Debt)\n" +
                                                                "Giống như nợ tài chính, nợ kỹ thuật phát sinh khi chọn giải pháp tạm thời ngắn hạn thay vì giải pháp bài bản. Nếu không trả lãi định kỳ bằng việc refactor mã nguồn, tốc độ phát triển tính năng mới sẽ giảm dần về zero."));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.2: Lộ trình phát triển toàn diện cho kỹ sư phần mềm",
                                                LessonType.VIDEO, 35, 2, false,
                                                "https://www.youtube.com/watch?v=BGTx91t8q50", null,
                                                "Video chia sẻ kinh nghiệm định hình sự nghiệp, lộ trình từ Junior, Mid-level, Senior đến Staff Software Engineer và cách xây dựng tư duy giải quyết vấn đề."));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.3: Bảo mật phần mềm ngay từ khâu thiết kế: Security by Design & OWASP Top 10",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Triết lý Shift-Left Security & OWASP Top 10\n\n" +
                                                                "Bảo mật không thể là việc làm thêm sau khi sản phẩm đã hoàn thiện mà phải được cân nhắc ngay từ khâu thiết kế kiến trúc:\n\n"
                                                                +
                                                                "- **Injection Flaws (SQLi, Command Injection):** Luôn dùng Prepared Statements và tham số hóa truy vấn.\n"
                                                                +
                                                                "- **Broken Authentication:** Sử dụng các chuẩn bảo mật đã được kiểm chứng (OAuth2, OpenID Connect) thay vì tự viết lại cơ chế xác thực.\n"
                                                                +
                                                                "- **Sensitive Data Exposure:** Mã hóa dữ liệu khi truyền tải (TLS 1.3) và khi lưu trữ (AES-256)."));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.4: Tổng kết khóa học và xây dựng hồ sơ kỹ sư phần mềm chuẩn mực",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Tổng kết chặng 1 & Hướng tới lập trình Java chuyên sâu\n\n" +
                                                                "Chúc mừng bạn đã hoàn thành khóa học nền tảng! Bạn đã nắm vững tư duy hệ thống, quy trình phát triển chuyên nghiệp và văn hóa kỹ thuật. Khóa tiếp theo trong chuyên đề sẽ đưa bạn vào thế giới lập trình Java hướng đối tượng và kiến trúc JVM."));

                                courseRepository.save(c);
                        }

                        // Khóa 2: Các kiến thức cơ bản về lập trình Java
                        if (courseRepository.findBySlug("cac-kien-thuc-co-ban-ve-lap-trinh-java").isEmpty()) {
                                Course c = createEduProCourseBase("cac-kien-thuc-co-ban-ve-lap-trinh-java",
                                                "Các kiến thức cơ bản về lập trình Java", "EduPro",
                                                "https://images.unsplash.com/photo-1517694712202-14dd9538aa97?auto=format&fit=crop&w=600&q=80",
                                                "Nắm vững cú pháp Java hiện đại, kiến trúc máy ảo JVM, lập trình hướng đối tượng OOP, Collections Framework và xử lý ngoại lệ chuẩn doanh nghiệp.",
                                                CourseLevel.BEGINNER, 26, defaultCat, defaultDept, admin);

                                // Module 1 (4 lessons)
                                CourseModule m1 = addModule(c,
                                                "Chương 1: Nền tảng JVM, Cú pháp Java Hiện đại và Kiểu dữ liệu",
                                                "Khám phá kiến trúc máy ảo JVM, quy trình biên dịch Bytecode và các kiểu dữ liệu cốt lõi trong Java.",
                                                120, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Kiến trúc máy ảo Java (JVM): Bytecode, JIT Compiler và Garbage Collector",
                                                LessonType.READING, 25, 1, true, null, null,
                                                "### Kiến trúc nền tảng của Java Virtual Machine (JVM)\n\n" +
                                                                "Triết lý nổi tiếng 'Write Once, Run Anywhere' (WORA) của Java đạt được nhờ lớp trừu tượng JVM:\n\n"
                                                                +
                                                                "#### 1. Quy trình biên dịch và thực thi\n" +
                                                                "1. Trình biên dịch `javac` chuyển mã nguồn `.java` thành mã nhị phân trung gian gọi là **Bytecode** (`.class`).\n"
                                                                +
                                                                "2. **ClassLoader Subsystem** nạp file `.class` vào bộ nhớ, xác thực tính toàn vẹn (Bytecode Verifier) và cấp phát vùng nhớ tĩnh.\n"
                                                                +
                                                                "3. **Execution Engine** gồm **Interpreter** (thông dịch nhanh từng dòng) kết hợp với **JIT Compiler** (Just-In-Time Compiler) để biên dịch các đoạn mã chạy thường xuyên (hotspots) thành mã máy gốc (Native Code) để đạt hiệu năng tối đa.\n\n"
                                                                +
                                                                "#### 2. Phân vùng bộ nhớ JVM Runtime Data Areas\n" +
                                                                "- **Stack Memory:** Lưu trữ các khung ngăn xếp phương thức (Stack Frames), các biến cục bộ nguyên thủy và tham chiếu đối tượng. Cấp phát và giải phóng tức thì theo phạm vi hàm.\n"
                                                                +
                                                                "- **Heap Memory:** Lưu trữ toàn bộ các đối tượng (`new Object()`) và mảng trong ứng dụng. Được quản lý tự động bởi bộ thu gom rác **Garbage Collector (GC)**."));

                                m1.getLessons().add(createLesson(m1, "Bài 1.2: Nền tảng lập trình Java căn bản từ A-Z",
                                                LessonType.VIDEO, 45, 2, true,
                                                "https://www.youtube.com/watch?v=eIrMbAQSU34", null,
                                                "Video bài giảng trực quan hướng dẫn cài đặt OpenJDK, thiết lập môi trường phát triển IntelliJ IDEA và viết chương trình Java đầu tiên."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.3: Biến, Kiểu nguyên thủy vs Kiểu tham chiếu và Cơ chế Autoboxing",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Phân biệt Primitive Types và Reference Types trong Java\n\n" +
                                                                "#### 1. Kiểu nguyên thủy (Primitive Types)\n" +
                                                                "Gồm 8 kiểu cơ bản: `byte` (8-bit), `short` (16-bit), `int` (32-bit), `long` (64-bit), `float` (32-bit IEEE 754), `double` (64-bit IEEE 754), `char` (16-bit Unicode), `boolean` (true/false).\n\n"
                                                                +
                                                                "#### 2. Kiểu tham chiếu và Lớp bao bọc (Wrapper Classes)\n"
                                                                +
                                                                "Mỗi kiểu nguyên thủy có một Wrapper Class tương ứng (`int` -> `Integer`, `double` -> `Double`, ...). Java tự động chuyển đổi qua lại thông qua cơ chế **Autoboxing** và **Unboxing**.\n\n"
                                                                +
                                                                "```java\n" +
                                                                "Integer num = 100; // Autoboxing: Integer.valueOf(100)\n"
                                                                +
                                                                "int val = num;     // Unboxing: num.intValue()\n" +
                                                                "```\n\n" +
                                                                "#### 3. Bản chất Pass-by-Value của Java\n" +
                                                                "Java **luôn luôn** truyền tham số theo giá trị (Pass-by-Value). Khi truyền một đối tượng vào phương thức, Java sao chép giá trị của *con trỏ tham chiếu*, chứ không truyền tham chiếu gốc."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.4: Giáo trình thực hành cú pháp Java 21 hiện đại",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu tuyển tập bài tập cú pháp, bài toán thuật toán nền tảng và các tính năng mới trong Java 21 LTS."));

                                // Module 2 (4 lessons)
                                CourseModule m2 = addModule(c,
                                                "Chương 2: Cấu trúc Điều khiển, Mảng và Kỹ thuật Debugging",
                                                "Làm chủ cấu trúc rẽ nhánh, vòng lặp tối ưu, thao tác mảng và kỹ năng gỡ lỗi chuyên nghiệp.",
                                                115, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Cấu trúc điều khiển nâng cao và Pattern Matching cho Switch",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Cấu trúc rẽ nhánh hiện đại trong Java\n\n" +
                                                                "Kể từ Java 14 và hoàn thiện trong Java 17/21, câu lệnh `switch` đã được nâng cấp thành **Switch Expressions** hỗ trợ trả về giá trị trực tiếp và loại bỏ lỗi quên `break`:\n\n"
                                                                +
                                                                "```java\n" +
                                                                "String result = switch (dayOfWeek) {\n" +
                                                                "    case MONDAY, FRIDAY -> \"Busy day\";\n" +
                                                                "    case TUESDAY -> \"Meetings\";\n" +
                                                                "    case SATURDAY, SUNDAY -> \"Weekend rest\";\n" +
                                                                "    default -> \"Regular work\";\n" +
                                                                "};\n" +
                                                                "```\n\n" +
                                                                "Ngoài ra, tính năng **Pattern Matching for switch** cho phép kiểm tra kiểu dữ liệu và gán biến cục bộ ngay trong biểu thức case với cú pháp thanh lịch và an toàn."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Kỹ thuật phân tích luồng điều khiển và vòng lặp trong Java",
                                                LessonType.VIDEO, 35, 2, false,
                                                "https://www.youtube.com/watch?v=pTB0EiLXUC8", null,
                                                "Video bài giảng chi tiết về cấu trúc lặp for, while, do-while và cách tránh vòng lặp vô tận cũng như tối ưu hóa điều kiện thoát vòng lặp."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.3: Mảng 1 chiều, Mảng đa chiều và Thao tác an toàn với java.util.Arrays",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Thao tác chuyên nghiệp với Mảng trong Java\n\n" +
                                                                "Mảng trong Java là một đối tượng kích thước cố định được cấp phát trên Heap. Lớp tiện ích `java.util.Arrays` cung cấp các phương thức tĩnh quan trọng:\n\n"
                                                                +
                                                                "- `Arrays.sort(arr)`: Sắp xếp mảng sử dụng thuật toán Dual-Pivot Quicksort (cho kiểu nguyên thủy) và TimSort (cho kiểu đối tượng).\n"
                                                                +
                                                                "- `Arrays.binarySearch(arr, key)`: Tìm kiếm nhị phân với độ phức tạp O(log n) trên mảng đã sắp xếp.\n"
                                                                +
                                                                "- `Arrays.copyOf()` và `System.arraycopy()`: Sao chép mảng ở mức bộ nhớ nguyên bản (native memory copy) để đạt tốc độ cao nhất."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.4: Kỹ năng gỡ lỗi (Debugging): Sử dụng Breakpoints và Watches trong IntelliJ",
                                                LessonType.READING, 30, 4, false, null, null,
                                                "### Gỡ lỗi mã nguồn như một chuyên gia\n\n" +
                                                                "Lập trình viên dành hơn 50% thời gian để đọc và gỡ lỗi mã nguồn. Khóa học hướng dẫn bạn các kỹ thuật IntelliJ IDEA Debugger:\n\n"
                                                                +
                                                                "- **Line Breakpoint vs Conditional Breakpoint:** Chỉ dừng chương trình khi một điều kiện logic thỏa mãn (ví dụ: `index == 999`).\n"
                                                                +
                                                                "- **Step Over (F8), Step Into (F7), Step Out (Shift+F8):** Điều hướng từng bước thực thi.\n"
                                                                +
                                                                "- **Evaluate Expression (Alt+F8):** Tính toán giá trị biến và gọi hàm ngay tại thời điểm dừng của chương trình.\n"
                                                                +
                                                                "- **Phân tích Stack Trace:** Xác định chính xác file và số dòng gây ra ngoại lệ `NullPointerException` hoặc `ArrayIndexOutOfBoundsException`."));

                                // Module 3 (4 lessons)
                                CourseModule m3 = addModule(c,
                                                "Chương 3: Lập trình Hướng đối tượng (OOP) Cốt lõi trong Java",
                                                "Thấu hiểu và áp dụng 4 trụ cột OOP, thiết kế Interface, Abstract Class và Sealed Classes.",
                                                125, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Lớp (Class), Đối tượng (Object), Constructor và Access Modifiers",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Nền tảng của Lập trình Hướng đối tượng\n\n" +
                                                                "Một đối tượng đại diện cho một thực thể gồm **trạng thái (State)** biểu diễn qua các trường dữ liệu và **hành vi (Behavior)** biểu diễn qua các phương thức.\n\n"
                                                                +
                                                                "#### Bốn mức độ kiểm soát truy cập (Access Modifiers):\n"
                                                                +
                                                                "1. `private`: Chỉ truy cập được bên trong chính lớp đó (đảm bảo tính đóng gói tuyệt đối).\n"
                                                                +
                                                                "2. `default` (package-private): Truy cập được trong cùng package.\n"
                                                                +
                                                                "3. `protected`: Truy cập trong cùng package hoặc lớp con ở package khác.\n"
                                                                +
                                                                "4. `public`: Truy cập từ bất kỳ đâu trong toàn bộ dự án.\n\n"
                                                                +
                                                                "#### Từ khóa `static` và `final`:\n" +
                                                                "- `static`: Thuộc về cấp độ lớp (Class-level), chia sẻ chung giữa mọi thực thể.\n"
                                                                +
                                                                "- `final`: Ngăn chặn gán lại biến, ghi đè phương thức hoặc kế thừa lớp."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Bốn trụ cột OOP trong Java: Đóng gói, Kế thừa, Đa hình, Trừu tượng",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=pTB0EiLXUC8", null,
                                                "Video bài giảng chi tiết phân tích sinh động về tư duy thiết kế 4 tính chất OOP và cách ánh xạ vào các bài toán thực tế trong kỹ thuật phần mềm."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.3: Kế thừa, Ghi đè (Overriding) và Đa hình động (Dynamic Method Dispatch)",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Cơ chế Đa hình Động (Runtime Polymorphism)\n\n" +
                                                                "Trong Java, khi phương thức được gọi trên một biến tham chiếu kiểu cha nhưng trỏ tới đối tượng con, JVM sẽ xác định phương thức thực thi dựa trên kiểu của đối tượng thực tế tại thời điểm chạy (Runtime Type):\n\n"
                                                                +
                                                                "```java\n" +
                                                                "Animal pet = new Dog();\n" +
                                                                "pet.makeSound(); // JVM gọi phương thức makeSound() của Dog thông qua Virtual Method Table (vtable)\n"
                                                                +
                                                                "```\n\n" +
                                                                "#### Phân biệt Overloading vs Overriding\n" +
                                                                "- **Overloading:** Cùng tên phương thức trong một lớp, khác tham số (xác định tại thời điểm biên dịch - Compile time).\n"
                                                                +
                                                                "- **Overriding:** Lớp con viết lại phương thức của lớp cha với cùng chữ ký, sử dụng annotation `@Override` để trình biên dịch kiểm tra an toàn."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.4: Abstract Class vs Interface và Sealed Classes trong Java hiện đại",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Lựa chọn thiết kế: Abstract Class hay Interface?\n\n" +
                                                                "- **Interface:** Định nghĩa một hợp đồng (Contract) về những gì một đối tượng có thể làm (Can-Do relationship), hỗ trợ đa kế thừa kiểu.\n"
                                                                +
                                                                "- **Default Methods:** Kể từ Java 8, Interface có thể chứa mã cài đặt mặc định (`default void doSomething()`) giúp bổ sung phương thức mà không phá vỡ các lớp hiện có.\n"
                                                                +
                                                                "- **Sealed Classes (Java 17+):** Cho phép một lớp hoặc interface giới hạn danh sách chính xác các lớp được phép kế thừa (`public sealed class Shape permits Circle, Square {}`), giúp kiểm soát trọn vẹn mô hình phân cấp miền nghiệp vụ."));

                                // Module 4 (4 lessons)
                                CourseModule m4 = addModule(c,
                                                "Chương 4: Java Collections Framework và Generic Programming",
                                                "Thành thạo cấu trúc dữ liệu Java: List, Set, Map, cơ chế băm và lập trình Generic.",
                                                120, 4);
                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.1: Tổng quan Java Collections Framework: Hierarchy giữa List, Set, Queue và Map",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Hệ thống phân cấp Java Collections Framework\n\n" +
                                                                "Mọi cấu trúc dữ liệu cốt lõi trong Java đều bắt nguồn từ interface `java.util.Collection` (ngoại trừ `Map`):\n\n"
                                                                +
                                                                "- **`List` (ArrayList, LinkedList):** Danh sách có thứ tự, cho phép phần tử trùng lặp, truy cập theo chỉ số `get(index)`.\n"
                                                                +
                                                                "- **`Set` (HashSet, TreeSet, LinkedHashSet):** Tập hợp không chứa phần tử trùng lặp, tối ưu cho phép kiểm tra tồn tại `contains()`.\n"
                                                                +
                                                                "- **`Queue` / `Deque` (ArrayDeque, PriorityQueue):** Hàng đợi FIFO (First In, First Out) hoặc ưu tiên theo trọng số.\n"
                                                                +
                                                                "- **`Map` (HashMap, TreeMap, ConcurrentHashMap):** Cấu trúc lưu trữ cặp khóa - giá trị (Key - Value), không thể chứa key trùng lặp."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.2: Làm chủ Java Collections: ArrayList, HashSet, HashMap và Stream API",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=viTHc_4XfCA", null,
                                                "Video bài giảng chuyên sâu về cách sử dụng thực chiến các Collections thông dụng và các thao tác lọc, duyệt dữ liệu hiệu quả trong Java."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.3: Đi sâu cơ chế hoạt động của HashMap: Hash Function và Collision Resolution",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Cơ chế bên dưới của HashMap trong Java\n\n" +
                                                                "`HashMap` là cấu trúc dữ liệu được hỏi nhiều nhất trong các buổi phỏng vấn kỹ sư Java:\n\n"
                                                                +
                                                                "1. **Mảng Buckets:** Mặc định có dung lượng khởi tạo là 16 phần tử và tỷ lệ lấp đầy (Load Factor) là 0.75.\n"
                                                                +
                                                                "2. **Hàm băm (Hash Function):** Tính toán hash code của Key thông qua phương thức `hashCode()` và thuật toán bitwise để xác định vị trí index trong mảng.\n"
                                                                +
                                                                "3. **Xử lý xung đột (Collision Resolution):** Sử dụng danh sách liên kết đơn (Separate Chaining). Kể từ Java 8, khi số lượng phần tử trong một bucket vượt quá ngưỡng 8 (`TREEIFY_THRESHOLD`), danh sách liên kết sẽ được tự động chuyển đổi thành **Cây đỏ-đen (Red-Black Tree)** để duy trì độ phức tạp tìm kiếm O(log n) thay vì O(n).\n"
                                                                +
                                                                "4. **Quy tắc vàng:** Bất cứ khi nào bạn ghi đè `equals()`, bạn **bắt buộc** phải ghi đè `hashCode()`."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.4: Lập trình Generic: Type Parameters và Nguyên lý PECS",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Sức mạnh của Generic Programming trong Java\n\n" +
                                                                "Generic giúp phát hiện lỗi sai kiểu dữ liệu ngay tại thời điểm biên dịch (Compile-time type safety) và loại bỏ việc ép kiểu tường minh:\n\n"
                                                                +
                                                                "- `List<T>`: Tham số hóa kiểu dữ liệu.\n" +
                                                                "- **Ký tự đại diện có giới hạn (Bounded Wildcards):**\n"
                                                                +
                                                                "  + Upper Bounded: `List<? extends Number>` - chỉ chấp nhận Number hoặc lớp con của nó.\n"
                                                                +
                                                                "  + Lower Bounded: `List<? super Integer>` - chấp nhận Integer hoặc lớp cha của nó.\n\n"
                                                                +
                                                                "#### Nguyên tắc PECS (Producer Extends, Consumer Super)\n"
                                                                +
                                                                "Nếu bạn chỉ đọc dữ liệu từ một tập hợp (Producer), hãy dùng `? extends`. Nếu bạn chỉ ghi dữ liệu vào tập hợp (Consumer), hãy dùng `? super`."));

                                // Module 5 (4 lessons)
                                CourseModule m5 = addModule(c,
                                                "Chương 5: Xử lý Ngoại lệ (Exception Handling) và Quản lý Tài nguyên",
                                                "Xây dựng hệ thống bắt lỗi tin cậy, tự động đóng tài nguyên và ghi log chuyên nghiệp.",
                                                110, 5);
                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.1: Hệ thống phân cấp Throwable: Error, Checked vs Unchecked Exceptions",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Phân cấp cây ngoại lệ trong Java\n\n" +
                                                                "Tất cả ngoại lệ và lỗi trong Java đều kế thừa từ lớp `java.lang.Throwable`:\n\n"
                                                                +
                                                                "1. **`Error` (OutOfMemoryError, StackOverflowError):** Các sự cố nghiêm trọng của JVM mà ứng dụng không nên cố gắng bắt hay xử lý.\n"
                                                                +
                                                                "2. **`Checked Exception` (IOException, SQLException):** Kế thừa từ `Exception`. Trình biên dịch bắt buộc lập trình viên phải xử lý bằng khối `try-catch` hoặc khai báo `throws` ở chữ ký phương thức.\n"
                                                                +
                                                                "3. **`Unchecked Exception` (NullPointerException, IllegalArgumentException):** Kế thừa từ `RuntimeException`. Đại diện cho các lỗi logic lập trình và không bị bắt buộc khai báo."));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.2: Xử lý ngoại lệ an toàn và cơ chế Try-with-resources",
                                                LessonType.VIDEO, 35, 2, false,
                                                "https://www.youtube.com/watch?v=1XATv6v99W4", null,
                                                "Video bài giảng phân tích kỹ thuật bắt ngoại lệ nhiều tầng, rethrowing exception và cách sử dụng cấu trúc try-with-resources để tự động đóng file/kết nối."));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.3: Kỹ thuật Try-with-resources và Giao diện AutoCloseable",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Tránh rò rỉ bộ nhớ với Try-with-resources\n\n" +
                                                                "Trước Java 7, việc giải phóng tài nguyên hệ thống (File streams, JDBC connections, Sockets) trong khối `finally` rất cồng kềnh và dễ phát sinh lỗi lồng nhau.\n\n"
                                                                +
                                                                "Cú pháp **Try-with-resources** tự động gọi phương thức `close()` trên mọi đối tượng triển khai interface `java.lang.AutoCloseable`:\n\n"
                                                                +
                                                                "```java\n" +
                                                                "try (BufferedReader br = new BufferedReader(new FileReader(\"data.txt\"))) {\n"
                                                                +
                                                                "    String line = br.readLine();\n" +
                                                                "    System.out.println(line);\n" +
                                                                "} catch (IOException e) {\n" +
                                                                "    log.error(\"Lỗi đọc tệp tin: \", e);\n" +
                                                                "} // br được tự động đóng ngay cả khi có ngoại lệ xảy ra\n"
                                                                +
                                                                "```"));

                                m5.getLessons().add(createLesson(m5,
                                                "Bài 5.4: Cẩm nang chuẩn mực thiết kế Custom Exception và Logging trong Java Doanh nghiệp",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu hướng dẫn quy chuẩn đặt tên ngoại lệ tùy biến, xây dựng Global Exception Handler và cấu hình SLF4J / Logback tiêu chuẩn cho dự án doanh nghiệp."));

                                courseRepository.save(c);
                        }

                        // Khóa 3: Lập trình Java: Giải quyết vấn đề với phần mềm
                        if (courseRepository.findBySlug("lap-trinh-java-giai-quyet-van-de-voi-phan-mem").isEmpty()) {
                                Course c = createEduProCourseBase("lap-trinh-java-giai-quyet-van-de-voi-phan-mem",
                                                "Lập trình Java: Giải quyết vấn đề với phần mềm", "EduPro",
                                                "https://images.unsplash.com/photo-1526374965328-7f61d4dc18c5?auto=format&fit=crop&w=600&q=80",
                                                "Phát triển tư duy giải thuật, kỹ thuật phân rã bài toán, xử lý tệp dữ liệu bảng CSV quy mô lớn và lập trình hàm với Java Stream API theo phương pháp chuẩn mực của Duke University.",
                                                CourseLevel.INTERMEDIATE, 26, defaultCat, defaultDept, admin);

                                // Module 1 (4 lessons)
                                CourseModule m1 = addModule(c,
                                                "Chương 1: Phương pháp Tư duy Thuật toán và Phân rã Bài toán Phức tạp",
                                                "Khám phá quy trình 7 bước giải quyết vấn đề, phân tích độ phức tạp Big-O và tư duy phân rã hàm.",
                                                120, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: 7 bước tư duy giải quyết vấn đề bằng phần mềm theo phương pháp Duke University",
                                                LessonType.READING, 25, 1, true, null, null,
                                                "### Phương pháp 7 bước giải quyết vấn đề của Duke University\n\n" +
                                                                "Khi đứng trước một bài toán lập trình thực tế, sai lầm phổ biến nhất của lập trình viên là nhảy ngay vào gõ mã nguồn. Phương pháp của Đại học Duke rèn luyện quy trình tiếp cận khoa học:\n\n"
                                                                +
                                                                "1. **Hiểu bài toán (Understand the Problem):** Xác định chính xác đầu vào (Input), đầu ra (Output) và các ràng buộc biên.\n"
                                                                +
                                                                "2. **Giải thủ công bằng tay (Work an Example by Hand):** Tự mình tính toán trên một bộ dữ liệu mẫu nhỏ với giấy bút.\n"
                                                                +
                                                                "3. **Ghi lại các bước (Write Down What You Did):** Từng bước tư duy của bộ não cần được chuyển thành các hành động nguyên tử.\n"
                                                                +
                                                                "4. **Tìm kiếm quy luật (Find Patterns):** Nhận diện vòng lặp, điều kiện rẽ nhánh và các biến tích lũy.\n"
                                                                +
                                                                "5. **Thiết kế mã giả (Write High-Level Pseudo-code):** Diễn đạt giải thuật bằng ngôn ngữ tự nhiên có cấu trúc trước khi quan tâm tới cú pháp ngôn ngữ.\n"
                                                                +
                                                                "6. **Chuyển hóa thành mã Java (Translate to Code):** Viết từng phương thức nhỏ và kiểm tra tính hợp lệ.\n"
                                                                +
                                                                "7. **Kiểm thử với các trường hợp đặc biệt (Test Cases):** Thử nghiệm với tập dữ liệu rỗng, dữ liệu cực lớn và các giá trị biên (Edge Cases)."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Tư duy giải thuật và giải quyết bài toán lập trình thực tế",
                                                LessonType.VIDEO, 40, 2, true,
                                                "https://www.youtube.com/watch?v=8hly31xKli0", null,
                                                "Video bài giảng chuyên sâu về cách phân rã bài toán phức tạp thành các bài toán con độc lập và ghép nối giải pháp tối ưu."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.3: Phân tích độ phức tạp thời gian và không gian: Ký hiệu Big-O",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Phân tích hiệu năng giải thuật với ký hiệu Big-O\n\n" +
                                                                "Độ phức tạp thuật toán đo lường tốc độ tăng trưởng của thời gian thực thi hoặc bộ nhớ cần thiết khi kích thước đầu vào N tăng lên vô hạn:\n\n"
                                                                +
                                                                "- **O(1) - Constant Time:** Truy cập mảng theo index, chèn/xóa phần tử trong HashMap (trường hợp lý tưởng).\n"
                                                                +
                                                                "- **O(log N) - Logarithmic Time:** Thuật toán tìm kiếm nhị phân (Binary Search), tìm kiếm trên cây tìm kiếm cân bằng.\n"
                                                                +
                                                                "- **O(N) - Linear Time:** Duyệt qua danh sách một chiều, tìm giá trị lớn nhất trong mảng chưa sắp xếp.\n"
                                                                +
                                                                "- **O(N log N) - Linearithmic Time:** Các thuật toán sắp xếp tối ưu như MergeSort, QuickSort, TimSort.\n"
                                                                +
                                                                "- **O(N^2) - Quadratic Time:** Hai vòng lặp lồng nhau duyệt qua dữ liệu, thường gặp trong các giải pháp brute-force cần tối ưu."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.4: Phân rã chức năng (Functional Decomposition) và Thiết kế hàm đơn nhiệm",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Nguyên lý phân rã hàm đơn nhiệm\n\n" +
                                                                "Một phương thức tốt chỉ nên thực hiện duy nhất một nhiệm vụ (Single Responsibility). Khóa học hướng dẫn bạn kỹ thuật trích xuất hàm (Extract Method) và cách truyền dữ liệu giữa các bước xử lý mà không làm rò rỉ biến trạng thái toàn cục."));

                                // Module 2 (4 lessons)
                                CourseModule m2 = addModule(c,
                                                "Chương 2: Xử lý Dữ liệu Chuỗi và Tệp tin Bảng (CSV/TSV Data Processing)",
                                                "Kỹ thuật thao tác chuỗi nâng cao, biểu thức chính quy Regex và đọc ghi dữ liệu tệp tin hiệu năng cao.",
                                                120, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Kỹ thuật xử lý chuỗi: String Immutability, StringBuilder và Biểu thức chính quy Regex",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Xử lý chuỗi hiệu năng cao trong Java\n\n" +
                                                                "#### 1. Tính bất biến của String (Immutability)\n" +
                                                                "Mọi đối tượng `String` trong Java là bất biến và được tối ưu trong **String Constant Pool**. Khi bạn thực hiện phép cộng chuỗi `str += \"abc\"` trong vòng lặp hàng nghìn lần, hàng nghìn đối tượng rác sẽ bị tạo ra trên Heap.\n\n"
                                                                +
                                                                "#### 2. Khi nào sử dụng `StringBuilder` vs `StringBuffer`?\n"
                                                                +
                                                                "- `StringBuilder`: Có thể thay đổi nội dung (mutable), không đồng bộ hóa luồng (non-synchronized), tốc độ nhanh nhất cho các thao tác ghép chuỗi đơn luồng.\n"
                                                                +
                                                                "- `StringBuffer`: Đồng bộ hóa luồng (thread-safe), an toàn trong môi trường đa luồng nhưng chi phí hiệu năng cao hơn.\n\n"
                                                                +
                                                                "#### 3. Biểu thức chính quy (Regular Expressions - Regex)\n"
                                                                +
                                                                "Sử dụng `java.util.regex.Pattern` và `Matcher` để tìm kiếm mẫu văn bản phức tạp, trích xuất dữ liệu email, số điện thoại hoặc mã định danh người dùng."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Cấu trúc dữ liệu và giải thuật trong khoa học máy tính",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=kM9ASKAni_s", null,
                                                "Video bài giảng về nền tảng cấu trúc dữ liệu, cách tổ chức mảng dữ liệu nhiều chiều và tối ưu hóa giải thuật tìm kiếm trong các tập dữ liệu lớn."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.3: Đọc và phân tích tệp dữ liệu CSV quy mô lớn với Java I/O",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Thao tác với tệp tin dạng bảng CSV\n\n" +
                                                                "Dữ liệu thực tế thường được lưu trữ dưới định dạng CSV (Comma-Separated Values). Bài học hướng dẫn kỹ thuật đọc dòng dữ liệu lớn với `BufferedReader`, phân tách trường dữ liệu có chứa dấu phẩy bên trong dấu ngoặc kép và lưu trữ vào các đối tượng Java Model (POJO)."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.4: Tài liệu thực hành xử lý tập dữ liệu học thuật số với Java I/O",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu mẫu code xử lý dữ liệu theo luồng (Stream) và tối ưu hóa tốc độ đọc ghi với tập dữ liệu hàng triệu bản ghi."));

                                // Module 3 (4 lessons)
                                CourseModule m3 = addModule(c,
                                                "Chương 3: Lập trình Hàm và Phân tích Dữ liệu Hiện đại với Java Stream API",
                                                "Làm chủ biểu thức Lambda, Functional Interfaces và xử lý dữ liệu theo đường ống (Pipeline).",
                                                125, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Lập trình hàm trong Java: Functional Interfaces và Lambda Expressions",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Triết lý Lập trình Hàm (Functional Programming) trong Java\n\n" +
                                                                "Từ Java 8, Java hỗ trợ tư duy lập trình khai báo (Declarative Programming) thông qua biểu thức Lambda và 4 Functional Interfaces cốt lõi trong gói `java.util.function`:\n\n"
                                                                +
                                                                "1. `Predicate<T>`: Nhận vào kiểu T, trả về `boolean` (dùng cho phép lọc điều kiện `test(t)`).\n"
                                                                +
                                                                "2. `Function<T, R>`: Nhận vào kiểu T, biến đổi và trả về kiểu R (`apply(t)`).\n"
                                                                +
                                                                "3. `Consumer<T>`: Nhận vào kiểu T, thực thi hành động và không trả về giá trị (`accept(t)`).\n"
                                                                +
                                                                "4. `Supplier<T>`: Không nhận tham số, cung cấp một đối tượng kiểu T (`get()`)."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Các tính năng nâng cao và Functional Programming trong Java",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=grEKMHGYyns", null,
                                                "Hướng dẫn thực chiến Lambda expressions, method references (`ClassName::methodName`) và cách xây dựng các hàm bậc cao (Higher-order functions)."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.3: Chinh phục Stream API: Filter, Map, FlatMap, Reduce và GroupingBy",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Xây dựng đường ống xử lý dữ liệu với Stream API\n\n" +
                                                                "Đặc điểm cốt lõi của Stream là tính toán trì hoãn (Lazy Evaluation). Các thao tác trung gian (Intermediate Operations) như `filter()`, `map()`, `sorted()` chỉ thực sự được thực thi khi một thao tác kết thúc (Terminal Operation) như `collect()`, `reduce()`, `count()` được gọi.\n\n"
                                                                +
                                                                "```java\n" +
                                                                "Map<Department, List<Employee>> employeesByDept = employees.stream()\n"
                                                                +
                                                                "    .filter(e -> e.getSalary() > 50_000)\n" +
                                                                "    .collect(Collectors.groupingBy(Employee::getDepartment));\n"
                                                                +
                                                                "```\n\n" +
                                                                "Sử dụng `Collectors.groupingBy` và `Collectors.summarizingDouble` giúp việc tổng hợp dữ liệu trở nên ngắn gọn, dễ đọc và loại bỏ hoàn toàn các vòng lặp thủ công rườm rà."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.4: Xử lý song song dữ liệu với Parallel Streams và các cạm bẫy đa luồng",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Tận dụng đa nhân CPU với Parallel Streams\n\n" +
                                                                "`list.parallelStream()` tự động phân bổ tác vụ lên **ForkJoinPool.commonPool()**. Tuy nhiên, lập trình viên cần cẩn trọng tránh các cạm bẫy:\n"
                                                                +
                                                                "- Không áp dụng cho các tác vụ I/O blocking.\n" +
                                                                "- Không thao tác trên các biến chia sẻ trạng thái không an toàn (Shared Mutable State).\n"
                                                                +
                                                                "- Với tập dữ liệu nhỏ (N < 10,000), chi phí phân chia luồng sẽ lớn hơn lợi ích tăng tốc."));

                                // Module 4 (4 lessons)
                                CourseModule m4 = addModule(c,
                                                "Chương 4: Đồ án Thực chiến: Xây dựng Hệ thống Phân tích & Trực quan hóa Dữ liệu",
                                                "Thiết kế và triển khai hoàn chỉnh một ứng dụng phân tích dữ liệu giáo dục tổng hợp.",
                                                120, 4);
                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.1: Thiết kế kiến trúc và mô hình dữ liệu cho bài toán phân tích thông tin giáo dục",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Đặc tả kỹ thuật đồ án thực hành\n\n" +
                                                                "Xây dựng phần mềm xử lý dữ liệu kết quả học tập và hoạt động nghiên cứu của sinh viên từ tệp dữ liệu thô. Ứng dụng phải hỗ trợ nạp dữ liệu, lọc theo nhiều tiêu chí, xếp loại tự động và xuất báo cáo thống kê trực quan."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.2: Xây dựng ứng dụng Java xử lý và thống kê dữ liệu thực tế",
                                                LessonType.VIDEO, 45, 2, false,
                                                "https://www.youtube.com/watch?v=BGTx91t8q50", null,
                                                "Video demo từng bước viết phần mềm thống kê dữ liệu học tập, chuẩn hóa dữ liệu đầu vào và xuất báo cáo tự động bằng Java."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.3: Thực thi logic truy vấn, xếp hạng (Ranking) và tổng hợp số liệu tự động",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Triển khai thuật toán xếp hạng và tổng hợp số liệu\n\n" +
                                                                "Sử dụng Custom Comparator và Stream API để xếp hạng sinh viên theo điểm tích lũy GPA, tính điểm phân vị (Percentile Rank) và phát hiện các trường hợp đặc biệt cần hỗ trợ học vụ."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.4: Hướng dẫn hoàn thiện báo cáo kỹ thuật và kiểm thử giải thuật trên tập dữ liệu thực tế",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu hướng dẫn cấu trúc một bài báo cáo kỹ thuật hoàn chỉnh, kiểm thử giải thuật trên tập dữ liệu biên và các tiêu chí đánh giá mã nguồn chuẩn mực."));

                                courseRepository.save(c);
                        }

                        // Khóa 4: Java: Mẫu thiết kế, thử nghiệm và triển khai
                        if (courseRepository.findBySlug("java-mau-thiet-ke-thu-nghiem-va-trien-khai").isEmpty()) {
                                Course c = createEduProCourseBase("java-mau-thiet-ke-thu-nghiem-va-trien-khai",
                                                "Java: Mẫu thiết kế, thử nghiệm và triển khai", "EduPro",
                                                "https://images.unsplash.com/photo-1555066931-4365d14bab8c?auto=format&fit=crop&w=600&q=80",
                                                "Làm chủ 5 nguyên lý SOLID, các mẫu thiết kế Design Patterns kinh điển, kiểm thử tự động với JUnit 5 & Mockito, đóng gói Docker container và tối ưu hóa hiệu năng ứng dụng Java.",
                                                CourseLevel.ADVANCED, 28, defaultCat, defaultDept, admin);

                                // Module 1 (4 lessons)
                                CourseModule m1 = addModule(c,
                                                "Chương 1: Nguyên lý Thiết kế Phần mềm & Design Patterns Kinh điển",
                                                "Làm chủ 5 nguyên lý SOLID và áp dụng các mẫu thiết kế Gang of Four (GoF) vào kiến trúc ứng dụng.",
                                                130, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: 5 Nguyên lý SOLID trong Java: Từ lý thuyết hàn lâm đến giải pháp kiến trúc",
                                                LessonType.READING, 30, 1, true, null, null,
                                                "### 5 Nguyên lý Thiết kế Phần mềm SOLID\n\n" +
                                                                "SOLID là bộ quy tắc cốt lõi giúp mã nguồn linh hoạt, dễ bảo trì và dễ mở rộng:\n\n"
                                                                +
                                                                "1. **Single Responsibility Principle (SRP):** Một lớp chỉ nên có một lý do duy nhất để thay đổi. Tách biệt logic nghiệp vụ khỏi logic lưu trữ cơ sở dữ liệu.\n"
                                                                +
                                                                "2. **Open/Closed Principle (OCP):** Các thực thể phần mềm nên mở rộng cho tính năng mới (Open for extension) nhưng đóng đối với việc chỉnh sửa mã nguồn hiện có (Closed for modification).\n"
                                                                +
                                                                "3. **Liskov Substitution Principle (LSP):** Các đối tượng của lớp con phải có khả năng thay thế lớp cha mà không làm gián đoạn tính đúng đắn của chương trình.\n"
                                                                +
                                                                "4. **Interface Segregation Principle (ISP):** Thà có nhiều interface chuyên biệt, nhỏ gọn còn hơn là một interface khổng lồ ép lớp cài đặt phải chứa các phương thức rỗng.\n"
                                                                +
                                                                "5. **Dependency Inversion Principle (DIP):** Các module cấp cao không nên phụ thuộc vào các module cấp thấp, cả hai nên phụ thuộc vào sự trừu tượng (Abstraction / Interface)."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Thực chiến các mẫu thiết kế: Singleton, Factory, Strategy và Observer",
                                                LessonType.VIDEO, 50, 2, true,
                                                "https://www.youtube.com/watch?v=v9ejT8FO-7I", null,
                                                "Video phân tích cách áp dụng các Design Pattern kinh điển vào kiến trúc ứng dụng Java doanh nghiệp kèm ví dụ phản mẫu (Anti-patterns) cần tránh."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.3: Nhóm Mẫu Sáng tạo và Cấu trúc: Builder, Adapter, Decorator và Proxy",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "### Chi tiết các mẫu thiết kế Creational và Structural\n\n" +
                                                                "#### 1. Builder Pattern\n" +
                                                                "Giải quyết bài toán Telescope Constructor khi đối tượng có nhiều thuộc tính tùy chọn. Cung cấp cú pháp Fluent API rõ ràng và đảm bảo tính bất biến (Immutability).\n\n"
                                                                +
                                                                "#### 2. Adapter Pattern & Decorator Pattern\n" +
                                                                "- **Adapter:** Chuyển đổi giao diện của một lớp thành một giao diện khác mà client mong đợi (tương tự như đầu chuyển đổi điện thoại).\n"
                                                                +
                                                                "- **Decorator:** Bổ sung trách nhiệm mới cho đối tượng một cách động tại runtime mà không cần sử dụng kế thừa lớp (điển hình như `new BufferedReader(new FileReader(...))` trong Java I/O)."));

                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.4: Nhóm Mẫu Hành vi: Strategy, Observer, Command và Template Method",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Thiết kế linh hoạt với Behavioral Patterns\n\n" +
                                                                "- **Strategy Pattern:** Định nghĩa một họ thuật toán (ví dụ: các chiến lược thanh toán VNPay, MoMo, Stripe), đóng gói từng thuật toán và cho phép hoán đổi linh hoạt tại thời điểm chạy.\n"
                                                                +
                                                                "- **Observer Pattern:** Cơ sở của kiến trúc hướng sự kiện (Event-Driven Architecture), một-đến-nhiều phụ thuộc giữa các đối tượng để khi một đối tượng thay đổi trạng thái, toàn bộ đối tượng quan sát sẽ nhận được thông báo tự động."));

                                // Module 2 (4 lessons)
                                CourseModule m2 = addModule(c,
                                                "Chương 2: Kiểm thử Tự động Chuyên sâu với JUnit 5 & Mockito",
                                                "Thiết lập văn hóa kiểm thử đáng tin cậy, làm chủ Unit Test, Mocking và Test-Driven Development.",
                                                120, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Nền tảng Kiểm thử Đơn vị với JUnit 5: Lifecycle, Assertions và Parameterized Tests",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Hiện đại hóa kiểm thử với JUnit 5 (Jupiter)\n\n" +
                                                                "JUnit 5 chia tách rõ ràng giữa Test Engine, API và Platform:\n\n"
                                                                +
                                                                "- **Vòng đời kiểm thử:** `@BeforeAll`, `@BeforeEach`, `@Test`, `@AfterEach`, `@AfterAll`.\n"
                                                                +
                                                                "- **Assertions:** `assertEquals()`, `assertThrows()`, `assertTimeout()`, `assertAll()` kiểm tra đồng thời nhiều điều kiện mà không dừng lại ở lỗi đầu tiên.\n"
                                                                +
                                                                "- **Parameterized Tests (`@ParameterizedTest`):** Chạy cùng một bài kiểm thử với nhiều bộ tham số khác nhau sử dụng `@ValueSource`, `@CsvSource` hoặc `@MethodSource`."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Kỹ thuật kiểm thử và thiết kế mã nguồn có khả năng kiểm thử",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=scEDHsr3APg", null,
                                                "Video hướng dẫn cách viết mã nguồn tuân thủ nguyên tắc Testability, loại bỏ hard-coded dependencies và cấu hình môi trường kiểm thử tự động."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.3: Kỹ thuật Mocking chuyên sâu với Mockito: Stubbing, Spying và Verification",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Cô lập phụ thuộc với thư viện Mockito\n\n" +
                                                                "Trong Unit Test, chúng ta không được phép gọi vào Database thật hoặc API bên thứ ba. Mockito giúp tạo ra các đối tượng giả lập (Mock objects):\n\n"
                                                                +
                                                                "- `@Mock` và `@InjectMocks`: Khởi tạo và tự động tiêm mock vào lớp cần kiểm thử.\n"
                                                                +
                                                                "- **Stubbing:** `when(mockRepo.findById(1L)).thenReturn(Optional.of(sampleUser));`\n"
                                                                +
                                                                "- **Verification:** `verify(mockEmailService, times(1)).sendWelcomeEmail(anyString());`\n"
                                                                +
                                                                "- **ArgumentCaptor:** Bắt và kiểm tra chính xác giá trị tham số được truyền vào mock method trong quá trình thực thi."));

                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.4: Cẩm nang Best Practices về kiểm thử tích hợp và Test-Driven Development (TDD)",
                                                LessonType.DOCUMENT, 25, 4, false, null, docSpring,
                                                "Tài liệu tiêu chuẩn về quy trình kiểm thử TDD (Red - Green - Refactor), kiểm thử tích hợp với cơ sở dữ liệu in-memory H2 và tiêu chí đo độ bao phủ JaCoCo."));

                                // Module 3 (4 lessons)
                                CourseModule m3 = addModule(c,
                                                "Chương 3: Quản lý Bản dựng Hiện đại với Maven/Gradle & Đóng gói Ứng dụng",
                                                "Tối ưu hóa quy trình quản lý phụ thuộc, build artifact và đóng gói Container an toàn.",
                                                120, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Vòng đời bản dựng Maven (Build Lifecycle) và Quản lý Phụ thuộc",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Thấu hiểu cơ chế hoạt động của Apache Maven\n\n" +
                                                                "Tệp `pom.xml` là trái tim của dự án Java Maven:\n\n" +
                                                                "#### Vòng đời bản dựng chuẩn (Default Lifecycle):\n" +
                                                                "`validate` -> `compile` -> `test` -> `package` -> `verify` -> `install` -> `deploy`\n\n"
                                                                +
                                                                "#### Phạm vi phụ thuộc (Dependency Scopes):\n" +
                                                                "- `compile`: Mặc định, có mặt ở cả khâu biên dịch, kiểm thử và chạy runtime.\n"
                                                                +
                                                                "- `provided`: Cần lúc biên dịch nhưng môi trường chạy đã có sẵn (ví dụ: Servlet API do Tomcat cung cấp).\n"
                                                                +
                                                                "- `test`: Chỉ dùng trong thư mục `src/test/java` (JUnit, Mockito, AssertJ).\n"
                                                                +
                                                                "- `runtime`: Chỉ cần khi chạy, không cần lúc biên dịch (ví dụ: JDBC Driver)."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Đóng gói ứng dụng Java thành Docker Image và cấu hình môi trường",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=gAkwW2tuIqE", null,
                                                "Video hướng dẫn viết Dockerfile nhiều tầng (Multi-stage build) cho ứng dụng Java hiện đại và chạy ứng dụng trong Container."));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.3: Tối ưu hóa Dockerfile cho Java: Multi-stage Build và Temurin JRE",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Nghệ thuật tối ưu hóa Docker Container cho Java\n\n" +
                                                                "Sử dụng kỹ thuật **Multi-stage Build** giúp giảm kích thước Docker Image từ hơn 800MB (JDK đầy đủ) xuống chỉ còn dưới 100MB (JRE siêu nhẹ):\n\n"
                                                                +
                                                                "```dockerfile\n" +
                                                                "# Stage 1: Build source\n" +
                                                                "FROM maven:3.9-eclipse-temurin-21-alpine AS builder\n"
                                                                +
                                                                "WORKDIR /app\n" +
                                                                "COPY pom.xml . \n" +
                                                                "RUN mvn dependency:go-offline\n" +
                                                                "COPY src ./src\n" +
                                                                "RUN mvn clean package -DskipTests\n\n" +
                                                                "# Stage 2: Runtime image\n" +
                                                                "FROM eclipse-temurin:21-jre-alpine\n" +
                                                                "WORKDIR /app\n" +
                                                                "RUN addgroup -S appgroup && adduser -S appuser -G appgroup\n"
                                                                +
                                                                "USER appuser\n" +
                                                                "COPY --from=builder /app/target/*.jar app.jar\n" +
                                                                "ENTRYPOINT [\"java\", \"-jar\", \"app.jar\"]\n" +
                                                                "```"));

                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.4: Cấu hình biến môi trường, Twelve-Factor App và Quản lý Bí mật",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Triết lý Twelve-Factor App trong ứng dụng Java\n\n" +
                                                                "Không bao giờ lưu mật khẩu, API keys hoặc URL cơ sở dữ liệu trong mã nguồn. Toàn bộ cấu hình hệ thống phải được tiêm từ biến môi trường (Environment Variables) hoặc hệ thống quản lý bí mật tập trung (Vault, Kubernetes Secrets)."));

                                // Module 4 (4 lessons)
                                CourseModule m4 = addModule(c,
                                                "Chương 4: Triển khai Ứng dụng, Giám sát và Tối ưu hóa Hiệu năng Production",
                                                "Nắm vững kỹ thuật triển khai Cloud, quan sát hệ thống (Observability) và định hướng sự nghiệp kỹ sư cấp cao.",
                                                120, 4);
                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.1: Triển khai ứng dụng Java lên Cloud và Cơ chế Zero-Downtime Deployment",
                                                LessonType.READING, 25, 1, false, null, null,
                                                "### Vận hành ứng dụng trên nền tảng Cloud & Kubernetes\n\n" +
                                                                "- **Liveness Probe:** Kiểm tra ứng dụng có còn hoạt động không, tự động khởi động lại container nếu bị treo hoặc deadlock.\n"
                                                                +
                                                                "- **Readiness Probe:** Kiểm tra ứng dụng đã sẵn sàng tiếp nhận lượt truy cập mạng hay chưa (sau khi đã nạp cache và kết nối database thành công).\n"
                                                                +
                                                                "- **Graceful Shutdown:** Hoàn tất xử lý các HTTP request đang dang dở trước khi tiến trình JVM chính thức dừng lại, ngăn ngừa mất mát dữ liệu của người dùng."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.2: Giám sát hiệu năng hệ thống và quản lý nhật ký vận hành",
                                                LessonType.VIDEO, 40, 2, false,
                                                "https://www.youtube.com/watch?v=SqcXvc3ZmRU", null,
                                                "Video bài giảng về cách thu thập chỉ số hiệu năng (Metrics), cấu hình APM và xử lý sự cố hạ tầng hệ thống trong môi trường sản xuất."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.3: Quan sát hệ thống (Observability): Logging, Metrics và Tracing",
                                                LessonType.READING, 30, 3, false, null, null,
                                                "### Ba trụ cột của Khả năng quan sát (Observability)\n\n" +
                                                                "1. **Logging (Nhật ký):** Ghi lại các sự kiện có cấu trúc (JSON Format) qua SLF4J, Logback và tập trung về Elasticsearch / Grafana Loki.\n"
                                                                +
                                                                "2. **Metrics (Số liệu đo lường):** Tỷ lệ sử dụng CPU, dung lượng Heap Memory, tần suất Garbage Collection, số lượng kết nối Database Connection Pool (HikariCP) thu thập qua Micrometer và Prometheus.\n"
                                                                +
                                                                "3. **Distributed Tracing (Dấu vết phân tán):** Theo dõi đường đi của một request qua nhiều microservices bằng Correlation ID / Trace ID với OpenTelemetry và Zipkin."));

                                m4.getLessons().add(createLesson(m4,
                                                "Bài 4.4: Tổng kết Chuyên đề Java: Định hướng phát triển từ Junior lên Senior Software Engineer",
                                                LessonType.READING, 25, 4, false, null, null,
                                                "### Lộ trình vươn tới Staff Software Engineer\n\n" +
                                                                "Chúc mừng bạn đã hoàn thành trọn vẹn Chuyên đề Đào tạo 'Phát triển Java cho kỹ sư phần mềm'! Bạn đã trang bị đầy đủ kiến thức từ nền tảng SDLC, cú pháp Java hiện đại, tư duy thuật toán, cấu trúc dữ liệu, nguyên lý thiết kế SOLID, kiểm thử tự động đến đóng gói và triển khai. Đây là bước đệm vững chắc để bạn tiếp tục chinh phục các framework doanh nghiệp chuyên sâu như Spring Boot 3 và kiến trúc Microservices."));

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

                                CourseModule m1 = addModule(c, "Chương 1: Các cấu trúc câu hỏi tiếng Anh học thuật",
                                                "Làm chủ cách đặt câu hỏi trực tiếp, gián tiếp và câu hỏi trong phỏng vấn chuyên môn.",
                                                80, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Tổng quan về các dạng câu hỏi trực tiếp và gián tiếp",
                                                LessonType.READING, 15, 1, true, null, null,
                                                "### Ngữ pháp câu hỏi tiếng Anh học thuật\n\nCấu trúc đảo ngữ trợ động từ và cách chuyển đổi câu hỏi gián tiếp lịch sự trong môi trường học thuật."));
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Mastering English Communication and Mindset",
                                                LessonType.VIDEO, 30, 2, true,
                                                "https://www.youtube.com/watch?v=H14bBuluwB8", null,
                                                "Bài chia sẻ truyền cảm hứng của Angela Lee Duckworth về phương pháp kiên trì và tư duy rèn luyện kỹ năng ngôn ngữ."));

                                CourseModule m2 = addModule(c,
                                                "Chương 2: Nhóm thì Hiện tại hoàn thành và Hiện tại tiếp diễn",
                                                "Diễn đạt chính xác các hành động bắt đầu trong quá khứ và còn liên quan hiện tại.",
                                                90, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Overcoming Procrastination in Academic Learning",
                                                LessonType.VIDEO, 35, 1, false,
                                                "https://www.youtube.com/watch?v=arj7oStGLkU", null,
                                                "Bài thuyết trình nổi tiếng của Tim Urban về cơ chế trì hoãn và cách thiết lập kỷ luật trong học tập và nghiên cứu."));
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Bảng đối chiếu và bài tập thực hành các thì hiện tại",
                                                LessonType.DOCUMENT, 30, 2, false, null, docAi,
                                                "Tài liệu tóm tắt công thức, dấu hiệu nhận biết và bài tập trắc nghiệm có giải thích chi tiết."));

                                CourseModule m3 = addModule(c, "Chương 3: Diễn đạt dự báo và kế hoạch trong tương lai",
                                                "Sử dụng linh hoạt will, going to và future continuous trong thuyết trình.",
                                                80, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Academic Presentation: Confidence and Vulnerability",
                                                LessonType.VIDEO, 35, 1, false,
                                                "https://www.youtube.com/watch?v=iCvmsMzlF7o", null,
                                                "Bài diễn thuyết của Brené Brown về sự tự tin, vượt qua nỗi sợ sai khi giao tiếp và thuyết trình tiếng Anh trước đám đông."));
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Ứng dụng trong viết báo cáo nghiên cứu và đề tài khoa học",
                                                LessonType.READING, 20, 2, false, null, null,
                                                "Tổng hợp các mẫu câu tương lai thường gặp trong phần Kết luận và Hướng phát triển của bài báo khoa học."));

                                courseRepository.save(c);
                        }

                        // Khóa 6: Học tiếng Anh: Bắt đầu ngữ pháp
                        if (courseRepository.findBySlug("hoc-tieng-anh-bat-dau-ngu-phap").isEmpty()) {
                                Course c = createEduProCourseBase("hoc-tieng-anh-bat-dau-ngu-phap",
                                                "Học tiếng Anh: Bắt đầu ngữ pháp", "EduPro",
                                                "https://images.unsplash.com/photo-1456513080510-7bf3a84b82f8?auto=format&fit=crop&w=600&q=80",
                                                "Khóa học ngữ pháp nền tảng cho sinh viên và người nghiên cứu tài liệu học thuật quốc tế.",
                                                CourseLevel.INTERMEDIATE, 15, defaultCat, defaultDept, admin);

                                CourseModule m1 = addModule(c, "Chương 1: Các từ loại cơ bản trong tiếng Anh",
                                                "Hiểu bản chất và vị trí của Danh từ, Động từ, Tính từ, Trạng từ.", 90,
                                                1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Nhận diện Danh từ, Động từ, Tính từ và Trạng từ trong ngữ cảnh",
                                                LessonType.READING, 20, 1, true, null, null,
                                                "### 8 từ loại cốt lõi trong tiếng Anh\n\nQuy tắc chuyển đổi từ loại và vị trí đứng trong câu đơn chuẩn ngữ pháp."));
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Harvard CS50: Giới thiệu tư duy máy tính và học thuật số",
                                                LessonType.VIDEO, 35, 2, true,
                                                "https://www.youtube.com/watch?v=LfaMVlDaQ24", null,
                                                "Bài giảng kinh điển của Đại học Harvard CS50 về nền tảng khoa học máy tính và ngôn ngữ học thuật quốc tế."));

                                CourseModule m2 = addModule(c, "Chương 2: Cấu trúc câu đơn và Sự hòa hợp chủ - vị",
                                                "Tránh các lỗi ngữ pháp kinh điển khi viết báo cáo và bài tập lớn.", 95,
                                                2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Kỹ năng quản lý thời gian và học tập hiệu quả",
                                                LessonType.VIDEO, 40, 1, false,
                                                "https://www.youtube.com/watch?v=arj7oStGLkU", null,
                                                "Video phân tích cách tối ưu hóa thời gian học tập, giữ vững sự tập trung khi học kỹ năng mới."));
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Sổ tay quy tắc ngữ pháp nền tảng cho người mới bắt đầu",
                                                LessonType.DOCUMENT, 30, 2, false, null, docAi,
                                                "Sổ tay tóm lược toàn bộ quy tắc ngữ pháp căn bản giúp xây dựng nền tảng vững chắc."));

                                CourseModule m3 = addModule(c, "Chương 3: Kỹ năng đọc hiểu văn bản học thuật cơ bản",
                                                "Đọc hiểu tài liệu chuyên ngành nhanh chóng và chính xác.", 85, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Xây dựng sự kiên trì trong việc học ngôn ngữ và công nghệ",
                                                LessonType.VIDEO, 35, 1, false,
                                                "https://www.youtube.com/watch?v=H14bBuluwB8", null,
                                                "Bài giảng TED về Grit: sức mạnh của đam mê và lòng kiên trì giúp bạn đạt mục tiêu học tập bền vững."));
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Phương pháp tra cứu thuật ngữ chuyên ngành tiếng Anh",
                                                LessonType.READING, 20, 2, false, null, null,
                                                "Cách xây dựng sổ tay từ vựng học thuật cá nhân phục vụ việc làm đồ án tốt nghiệp."));

                                courseRepository.save(c);
                        }

                        // Khóa 7: Tiếng Anh Trung cấp B1
                        if (courseRepository.findBySlug("tieng-anh-trung-cap-b1").isEmpty()) {
                                Course c = createEduProCourseBase("tieng-anh-trung-cap-b1",
                                                "Tiếng Anh Trung cấp B1", "EduPro",
                                                "https://images.unsplash.com/photo-1522202176988-66273c2fd55f?auto=format&fit=crop&w=600&q=80",
                                                "Khóa học chuyên sâu trang bị kỹ năng giao tiếp, đọc hiểu tài liệu chuyên khảo bậc B1 châu Âu.",
                                                CourseLevel.INTERMEDIATE, 16, defaultCat, defaultDept, admin);

                                CourseModule m1 = addModule(c, "Chương 1: Mệnh đề quan hệ và Câu phức trung cấp",
                                                "Mở rộng câu đơn thành câu phức linh hoạt và mạch lạc.", 95, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Mệnh đề quan hệ xác định và không xác định trong tiếng Anh",
                                                LessonType.READING, 20, 1, true, null, null,
                                                "### Mệnh đề quan hệ B1\n\nCách dùng who, whom, which, that, whose và kỹ thuật rút gọn mệnh đề quan hệ."));
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Vượt qua rào cản tâm lý khi giao tiếp và làm việc nhóm",
                                                LessonType.VIDEO, 40, 2, true,
                                                "https://www.youtube.com/watch?v=iCvmsMzlF7o", null,
                                                "Bài chia sẻ về sức mạnh của việc đối diện khó khăn và cách tự tin trình bày ý tưởng trước nhóm."));

                                CourseModule m2 = addModule(c, "Chương 2: Câu điều kiện và Động từ khuyết thiếu",
                                                "Diễn đạt các giả định, lời khuyên và nghĩa vụ trong giao tiếp chuyên nghiệp.",
                                                100, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Làm chủ thói quen và nâng cao năng suất cá nhân",
                                                LessonType.VIDEO, 40, 1, false,
                                                "https://www.youtube.com/watch?v=arj7oStGLkU", null,
                                                "Phương pháp đánh bại thói quen trì hoãn để hoàn thành các mục tiêu học tập và dự án đúng thời hạn."));
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Bộ tài liệu bài tập ngữ pháp B1 có đáp án chi tiết",
                                                LessonType.DOCUMENT, 35, 2, false, null, docPython,
                                                "Bộ tài liệu 50 câu hỏi ôn tập ngữ pháp B1 đạt chuẩn khung tham chiếu châu Âu CEFR."));

                                CourseModule m3 = addModule(c, "Chương 3: Kỹ năng nghe hiểu và Thuyết trình học thuật",
                                                "Luyện nghe hội thoại chuyên ngành và thuyết trình trước đám đông.", 90,
                                                3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: B1 Listening & Speaking: Xây dựng nội lực tự học",
                                                LessonType.VIDEO, 45, 1, false,
                                                "https://www.youtube.com/watch?v=H14bBuluwB8", null,
                                                "Bài giảng truyền cảm hứng giúp bạn rèn luyện sự bền bỉ trong quá trình chinh phục ngôn ngữ chuyên ngành."));
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Mẹo ghi nhớ từ vựng B1 theo chủ đề công nghệ và khoa học",
                                                LessonType.READING, 20, 2, false, null, null,
                                                "Phương pháp Spaced Repetition và Mindmap giúp ghi nhớ từ vựng B1 lâu dài."));

                                courseRepository.save(c);
                        }

                        // Khóa 8: Học tiếng Anh: Ngữ pháp trung cấp
                        if (courseRepository.findBySlug("hoc-tieng-anh-ngu-phap-trung-cap").isEmpty()) {
                                Course c = createEduProCourseBase("hoc-tieng-anh-ngu-phap-trung-cap",
                                                "Học tiếng Anh: Ngữ pháp trung cấp", "EduPro",
                                                "https://images.unsplash.com/photo-1497633762265-9d179a990aa6?auto=format&fit=crop&w=600&q=80",
                                                "Chuyên ngành ngữ pháp nâng cao, ứng dụng vào viết báo cáo khoa học và đồ án tốt nghiệp.",
                                                CourseLevel.ADVANCED, 20, defaultCat, defaultDept, admin);

                                CourseModule m1 = addModule(c, "Chương 1: Thể bị động nâng cao và Danh động từ",
                                                "Thể hiện tính khách quan trong các báo cáo khoa học.", 100, 1);
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.1: Sử dụng câu bị động trong văn bản khoa học và báo cáo kỹ thuật",
                                                LessonType.READING, 20, 1, true, null, null,
                                                "### Thể bị động học thuật\n\nTại sao các bài báo khoa học luôn ưu tiên câu bị động để làm nổi bật kết quả nghiên cứu."));
                                m1.getLessons().add(createLesson(m1,
                                                "Bài 1.2: Nền tảng tư duy học thuật và khoa học máy tính",
                                                LessonType.VIDEO, 45, 2, true,
                                                "https://www.youtube.com/watch?v=LfaMVlDaQ24", null,
                                                "Bài giảng chuyên sâu từ giảng viên Harvard về tư duy phân tích và giải quyết vấn đề bằng công nghệ."));

                                CourseModule m2 = addModule(c, "Chương 2: Đảo ngữ và Cấu trúc câu nhấn mạnh",
                                                "Tạo điểm nhấn và phong cách viết học thuật tinh tế.", 95, 2);
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.1: Tự tin trong nghiên cứu và diễn đạt học thuật quốc tế",
                                                LessonType.VIDEO, 40, 1, false,
                                                "https://www.youtube.com/watch?v=iCvmsMzlF7o", null,
                                                "Bài giảng về tư duy cởi mở và phương pháp nâng cao chất lượng diễn đạt học thuật trong môi trường hội nhập."));
                                m2.getLessons().add(createLesson(m2,
                                                "Bài 2.2: Tài liệu mẫu viết luận học thuật đạt chuẩn quốc tế",
                                                LessonType.DOCUMENT, 30, 2, false, null, docAi,
                                                "Các bài luận mẫu phân tích cấu trúc câu nhấn mạnh và cách phát triển luận điểm logic."));

                                CourseModule m3 = addModule(c,
                                                "Chương 3: Viết học thuật và Phong cách bài báo khoa học",
                                                "Hoàn thiện kỹ năng viết bài báo học thuật theo chuẩn quốc tế.", 95, 3);
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.1: Quản lý kế hoạch nghiên cứu và viết bài báo khoa học",
                                                LessonType.VIDEO, 45, 1, false,
                                                "https://www.youtube.com/watch?v=arj7oStGLkU", null,
                                                "Chiến lược tổ chức thời gian và kế hoạch viết đồ án, bài báo nghiên cứu khoa học chuyên nghiệp."));
                                m3.getLessons().add(createLesson(m3,
                                                "Bài 3.2: Quy chuẩn trích dẫn APA/IEEE trong bài báo học thuật",
                                                LessonType.READING, 25, 2, false, null, null,
                                                "Tránh lỗi đạo văn (Plagiarism) và quy tắc trích dẫn tài liệu tham khảo chính xác tuyệt đối."));

                                courseRepository.save(c);
                        }

                        // =================================================================
                        // KHÓA HỌC: LẬP TRÌNH WEBSITE TỪ CƠ BẢN ĐẾN NÂNG CAO (5 MODULES)
                        // =================================================================
                        Course cWeb = courseRepository.findBySlug("lap-trinh-website-tu-co-ban-den-nang-cao")
                                        .orElseGet(() -> {
                                                Course c = createEduProCourseBase("lap-trinh-website-tu-co-ban-den-nang-cao",
                                                                "Lập trình Website từ cơ bản đến nâng cao",
                                                                "Đội ngũ Giảng viên Công nghệ EduRepo",
                                                                "https://images.unsplash.com/photo-1547658719-da2b51169166?auto=format&fit=crop&w=800&q=80",
                                                                "Lộ trình toàn diện từ số 0 trở thành Web Developer chuyên nghiệp. Nắm vững HTML5, CSS3 hiện đại (Flexbox, Grid), JavaScript (ES6+), tích hợp RESTful API và hoàn thiện dự án thực chiến.",
                                                                CourseLevel.BEGINNER, 25, defaultCat, defaultDept, admin);
                                                return courseRepository.save(c);
                                        });

                        if (cWeb.getModules().isEmpty()) {
                                CourseModule m1 = addModule(cWeb, "Chương 1: Kiến thức nền tảng về Website & Cấu trúc HTML5",
                                                "Nắm vững nguyên lý hoạt động của Website (Client - Server, HTTP), cách trình duyệt hiển thị trang web và cấu trúc tài liệu HTML5 chuẩn SEO.", 120, 1);
                                m1.getLessons().add(createLesson(m1, "Bài 1.1: Tổng quan Website hoạt động như thế nào & Mô hình Client - Server",
                                                LessonType.VIDEO, 25, 1, true, "https://www.youtube.com/watch?v=O6P86uwfdR0", null,
                                                "Khám phá cách một trang web hoạt động từ khi người dùng nhập địa chỉ URL đến khi trình duyệt hiển thị giao diện. Hiểu rõ vai trò của DNS, Máy chủ (Web Server), giao thức HTTP/HTTPS và quy trình trình duyệt biên dịch HTML/CSS/JavaScript thành điểm ảnh trực quan."));
                                m1.getLessons().add(createLesson(m1, "Bài 1.2: Cấu trúc văn bản chuẩn HTML5, Semantic Elements & SEO On-page",
                                                LessonType.READING, 30, 2, false, null, null,
                                                "Trong bài học này, chúng ta sẽ tìm hiểu các thẻ ngữ nghĩa (Semantic Tags) cốt lõi của HTML5 bao gồm: <header>, <nav>, <main>, <article>, <section>, <aside> và <footer>."));
                                m1.getLessons().add(createLesson(m1, "Bài 1.3: Làm việc với Biểu mẫu (HTML Forms), Input và Validation dữ liệu",
                                                LessonType.READING, 25, 3, false, null, null,
                                                "Biểu mẫu (Form) là cầu nối giao tiếp quan trọng nhất giữa người dùng và máy chủ."));
                                m1.getLessons().add(createLesson(m1, "Bài 1.4: Tài liệu giáo trình nền tảng Web & Mạng máy tính",
                                                LessonType.DOCUMENT, 40, 4, false, null, docSpring,
                                                "Tài liệu tham khảo học thuật bổ trợ về kiến trúc mạng máy tính, cơ chế đóng gói dữ liệu TCP/IP và bảo mật kết nối TLS/SSL trong truyền tải học liệu số."));

                                CourseModule m2 = addModule(cWeb, "Chương 2: Thiết kế giao diện hiện đại với CSS3, Flexbox & Grid",
                                                "Làm chủ nghệ thuật tạo hình trang web với CSS3, hệ thống căn chỉnh linh hoạt Flexbox, CSS Grid và tư duy thiết kế Responsive thích ứng mọi màn hình.", 150, 2);
                                m2.getLessons().add(createLesson(m2, "Bài 2.1: CSS Box Model, Đơn vị hiển thị và Kỹ thuật Định vị (Positioning)",
                                                LessonType.VIDEO, 35, 1, true, "https://www.youtube.com/watch?v=yfoY53QXEnI", null,
                                                "Tìm hiểu cấu trúc nền tảng của mọi khối tử giao diện trong CSS thông qua mô hình Box Model. Nắm vững box-sizing: border-box, các đơn vị đo lường tương đối (rem, em, vh, vw, %) và các kỹ thuật định vị position: relative, absolute, fixed, sticky."));
                                m2.getLessons().add(createLesson(m2, "Bài 2.2: Làm chủ bố cục linh hoạt với CSS Flexbox & CSS Grid thực chiến",
                                                LessonType.VIDEO, 45, 2, false, "https://www.youtube.com/watch?v=kUMe1FH4CHE", null,
                                                "Video thực chiến hướng dẫn chi tiết hai công cụ căn chỉnh bố cục mạnh mẽ nhất của CSS hiện đại: Flexbox và CSS Grid."));
                                m2.getLessons().add(createLesson(m2, "Bài 2.3: Responsive Web Design: Media Queries và Triết lý Mobile-First",
                                                LessonType.READING, 35, 3, false, null, null,
                                                "Chiến lược thiết kế web đáp ứng thích ứng mọi độ phân giải màn hình. Cú pháp Media Queries và thiết kế ưu tiên thiết bị di động."));
                                m2.getLessons().add(createLesson(m2, "Bài 2.4: Hiệu ứng chuyển động mượt mà với CSS Transitions & Animations",
                                                LessonType.READING, 35, 4, false, null, null,
                                                "Tạo vi tương tác, hiệu ứng hover nút bấm và hoạt họa trượt trang 60fps mượt mà."));

                                CourseModule m3 = addModule(cWeb, "Chương 3: Lập trình JavaScript cốt lõi & Tương tác DOM (ES6+)",
                                                "Đưa linh hồn và sự sống vào trang web bằng JavaScript. Nắm vững cú pháp hiện đại ES6+, xử lý sự kiện người dùng và thao tác linh hoạt cây DOM.", 180, 3);
                                m3.getLessons().add(createLesson(m3, "Bài 3.1: Cú pháp JavaScript nền tảng: Biến, Kiểu dữ liệu, Hàm và Phạm vi (Scope)",
                                                LessonType.VIDEO, 40, 1, false, "https://www.youtube.com/watch?v=W6NZfCO5SIk", null,
                                                "Giới thiệu toàn diện ngôn ngữ lập trình JavaScript chạy trong trình duyệt: Khai báo biến với let và const, primitive types, arrow functions và scope."));
                                m3.getLessons().add(createLesson(m3, "Bài 3.2: Thao tác Document Object Model (DOM) và Lắng nghe sự kiện (Event Listener)",
                                                LessonType.VIDEO, 45, 2, false, "https://www.youtube.com/watch?v=PkZNo7MFNFg", null,
                                                "DOM là giao diện kết nối giữa mã JavaScript và cấu trúc HTML của trang web. Hướng dẫn querySelector, classList và addEventListener."));
                                m3.getLessons().add(createLesson(m3, "Bài 3.3: JavaScript hiện đại ES6+: Destructuring, Spread/Rest, Modules",
                                                LessonType.READING, 35, 3, false, null, null,
                                                "Tổng hợp các tính năng nổi bật giúp lập trình viên JavaScript làm việc hiệu quả: Destructuring, Spread, Rest, Modules."));
                                m3.getLessons().add(createLesson(m3, "Bài 3.4: Xử lý Bất đồng bộ (Asynchronous JS): Promise và Async/Await",
                                                LessonType.READING, 35, 4, false, null, null,
                                                "Hiểu rõ mô hình thực thi đơn luồng (Single Thread) và Event Loop trong trình duyệt. Tránh Callback Hell với Promise và Async/Await."));
                                m3.getLessons().add(createLesson(m3, "Bài 3.5: Giáo trình Nghệ thuật lập trình JavaScript hiện đại (Eloquent JS)",
                                                LessonType.DOCUMENT, 45, 5, false, null, docSpring,
                                                "Tài liệu tham khảo chương trình Eloquent JavaScript - kiến trúc ngôn ngữ, kỹ thuật xử lý mảng nâng cao và lập trình hàm."));

                                CourseModule m4 = addModule(cWeb, "Chương 4: Làm việc với Web API, Fetch/Axios & Quản lý dữ liệu Client",
                                                "Kết nối trang web với máy chủ. Gọi RESTful API lấy dữ liệu động, xử lý định dạng JSON và lưu trữ phiên làm việc phía Client.", 110, 4);
                                m4.getLessons().add(createLesson(m4, "Bài 4.1: Tổng quan RESTful API, HTTP Methods và Định dạng dữ liệu JSON",
                                                LessonType.READING, 30, 1, false, null, null,
                                                "RESTful API là chuẩn mực kiến trúc trao đổi dữ liệu phổ biến nhất trên Internet hiện nay. Các phương thức GET, POST, PUT, DELETE và mã phản hồi."));
                                m4.getLessons().add(createLesson(m4, "Bài 4.2: Tích hợp Fetch API gọi dữ liệu thời tiết / sản phẩm thực tế",
                                                LessonType.VIDEO, 45, 2, false, "https://www.youtube.com/watch?v=cuEtnrL9-H0", null,
                                                "Video bài giảng thực hành xây dựng ứng dụng Web lấy dữ liệu thời gian thực từ API. Hướng dẫn fetch, promise, render danh sách và xử lý lỗi mạng."));
                                m4.getLessons().add(createLesson(m4, "Bài 4.3: Lưu trữ dữ liệu phía Trình duyệt: LocalStorage, SessionStorage & Cookies",
                                                LessonType.READING, 35, 3, false, null, null,
                                                "So sánh các giải pháp lưu trữ dữ liệu phía Client và ứng dụng lưu giỏ hàng, chế độ Dark/Light mode."));

                                CourseModule m5 = addModule(cWeb, "Chương 5: Hoàn thiện Dự án Web thực chiến, Tối ưu & Triển khai Online",
                                                "Tổng hợp toàn bộ kiến thức để hoàn thành một dự án Website thực tế từ A-Z, tối ưu hiệu năng tốc độ tải trang và xuất bản website lên Internet.", 160, 5);
                                m5.getLessons().add(createLesson(m5, "Bài 5.1: Thực hành dự án: Xây dựng Website Bán hàng / Tin tức Responsive đa trang",
                                                LessonType.VIDEO, 60, 1, false, "https://www.youtube.com/watch?v=hdI2bqOjy3c", null,
                                                "Dự án thực chiến tổng kết: Lập trình giao diện Trang chủ giới thiệu, Danh sách sản phẩm có tính năng lọc theo danh mục và tìm kiếm thời gian thực, Giỏ hàng tính tổng tiền tự động và trang Chi tiết sản phẩm hoàn chỉnh."));
                                m5.getLessons().add(createLesson(m5, "Bài 5.2: Tối ưu hiệu năng Web (Web Performance) & Tiêu chuẩn Core Web Vitals",
                                                LessonType.READING, 35, 2, false, null, null,
                                                "Tối ưu hiệu năng là yếu tố quyết định tỷ lệ giữ chân người dùng và thứ hạng tìm kiếm: WebP, Lazy Loading, Minify code, Core Web Vitals."));
                                m5.getLessons().add(createLesson(m5, "Bài 5.3: Quản lý mã nguồn với Git/GitHub & Triển khai website miễn phí lên Vercel / Netlify",
                                                LessonType.READING, 35, 3, false, null, null,
                                                "Hướng dẫn quy trình đưa sản phẩm từ máy tính cá nhân lên môi trường Internet: Git, GitHub repository, kết nối Vercel/Netlify CI/CD."));
                                m5.getLessons().add(createLesson(m5, "Bài 5.4: Tài liệu Hướng dẫn Đồ án tốt nghiệp và Bộ tiêu chí chấm điểm chuyên môn",
                                                LessonType.DOCUMENT, 30, 4, false, null, docSpring,
                                                "Tài liệu đặc tả yêu cầu kỹ thuật đồ án tốt nghiệp khóa học: Quality Checklist, tiêu chuẩn Clean Code, hướng dẫn viết tài liệu Readme chuyên nghiệp."));

                                courseRepository.save(cWeb);
                        }

                        LOGGER.info("Đã khởi tạo thành công hệ thống khóa học EduPro hoàn chỉnh với Video YouTube và nhiều Chương học!");

                } catch (Exception ex) {
                        LOGGER.error("Lỗi khi khởi tạo khóa học mẫu: {}", ex.getMessage(), ex);
                }
        }

        private Document ensureDocument(String title, String author, String fileName, String fileType,
                        String description,
                        Category category, Department department, User creator) {
                return documentRepository.findByStatus(DocumentStatus.PUBLISHED).stream()
                                .filter(d -> title.equalsIgnoreCase(d.getTitle())
                                                || fileName.equalsIgnoreCase(d.getFileName()))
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

        private CourseLesson createLesson(CourseModule module, String title, LessonType type, int duration, int order,
                        boolean preview,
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
                c.setDescription(shortDesc
                                + " Được thiết kế bài bản theo tiêu chuẩn học thuật với video bài giảng YouTube và tài liệu số đính kèm.");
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
