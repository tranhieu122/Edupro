# BÁO CÁO TOÀN DIỆN KIẾN TRÚC MÃ NGUỒN EDUREPO
> **Dự án**: EduRepo - Hệ thống Quản lý, Lưu trữ Học liệu Trực tuyến và Trợ lý Học tập AI (RAG)  
> **Nền tảng**: Spring Boot 3.5.x | Java 21/25 | Spring Security 6 | Spring Data JPA | MySQL & Flyway | Thymeleaf & SSE  
> **Tài liệu tạo ngày**: 08/10/2026  

---

## MỤC LỤC
1. [TỔNG QUAN KIẾN TRÚC HỆ THỐNG](#1-tổng-quan-kiến-trúc-hệ-thống)
2. [CHI TIẾT 12 THƯ MỤC CỐT LÕI](#2-chi-tiết-12-thư-mục-cốt-lõi)
   - [2.1. Thư mục `config` (Cấu hình hệ thống & Beans)](#21-thư-mục-config)
   - [2.2. Thư mục `controller` (Điều hướng & Tiếp nhận yêu cầu)](#22-thư-mục-controller)
   - [2.3. Thư mục `dto` (Data Transfer Objects & Form Binding)](#23-thư-mục-dto)
   - [2.4. Thư mục `entity` (Thực thể CSDL & ORM Mapping)](#24-thư-mục-entity)
   - [2.5. Thư mục `enums` (Hằng số định danh & Trạng thái quy trình)](#25-thư-mục-enums)
   - [2.6. Thư mục `exception` (Xử lý lỗi tập trung & Điều hướng)](#26-thư-mục-exception)
   - [2.7. Thư mục `observability` (Giám sát, Metrics & MDC Tracing)](#27-thư-mục-observability)
   - [2.8. Thư mục `repository` (Tầng giao tiếp Cơ sở dữ liệu)](#28-thư-mục-repository)
   - [2.9. Thư mục `security` (Bảo mật, Xác thực & Phân quyền)](#29-thư-mục-security)
   - [2.10. Thư mục `service` (Nghiệp vụ cốt lõi & AI RAG Pipeline)](#210-thư-mục-service)
   - [2.11. Thư mục `util` (Công cụ tiện ích dùng chung)](#211-thư-mục-util)
   - [2.12. Thư mục `resources` (Tài nguyên, Cấu hình, DB Migrations & Giao diện)](#212-thư-mục-resources)
3. [CÁC LUỒNG HOẠT ĐỘNG CHÍNH (END-TO-END WORKFLOWS)](#3-các-luồng-hoạt-động-chính)
   - [3.1. Luồng Xác thực & Bảo mật Phiên (Auth, OTP & Session Lifecycle)](#31-luồng-xác-thực--bảo-mật-phiên)
   - [3.2. Luồng Nộp & Phê duyệt Tài liệu (Document Submission & Review)](#32-luồng-nộp--phê-duyệt-tài-liệu)
   - [3.3. Pipeline Trợ lý AI RAG (Extraction -> Chunking -> Vector -> OpenAI)](#33-pipeline-trợ-lý-ai-rag)
   - [3.4. Luồng Học tập Khóa học LMS (Course & Learning Tracker)](#34-luồng-học-tập-khóa-học-lms)
   - [3.5. Luồng Cập nhật Realtime qua Server-Sent Events (SSE)](#35-luồng-cập-nhật-realtime-qua-sse)

---

## 1. TỔNG QUAN KIẾN TRÚC HỆ THỐNG

Hệ thống **EduRepo** được xây dựng theo mô hình **Kiến trúc Phân tầng Đa lớp (Layered Multi-Tier Architecture)** kết hợp với mô hình **MVC (Model-View-Controller)** phía Server-side rendering (Thymeleaf) cùng các endpoint **REST API / SSE (Server-Sent Events)** phục vụ các tính năng tương tác thời gian thực và Trợ lý AI.

```mermaid
graph TD
    Client[Browser / User Client] -->|HTTP Request / SSE| WebFilter[Filters & Observability<br>RequestCorrelationFilter, AccountSessionFilter]
    WebFilter -->|Security Chain| Sec[Spring Security 6<br>CustomUserDetailsService, RateLimiter]
    Sec -->|Dispatch| Ctrl[Controller Layer<br>MVC Controllers & REST Controllers]
    Ctrl -->|DTO / Forms| Svc[Service Layer<br>Nghiệp vụ, RAG Pipeline, AI, Realtime]
    Svc -->|Entities| Repo[Repository Layer<br>Spring Data JPA / Custom JPQL]
    Repo -->|SQL / Transactions| DB[(MySQL Database / Flyway Migrations)]
    Svc -->|Read / Write| Storage[Local Disk Storage<br>Uploads, PDF, Avatars]
    Svc -->|REST API| OpenAI[OpenAI API<br>Embeddings, Chat Completions, Tools]
    Ctrl -->|Model & Data| View[Thymeleaf Templates<br>HTML5, Modern CSS, Modular JS]
```

### Nguyên tắc phân tầng dữ liệu:
1. **Client** gửi request đến hệ thống -> đi qua `RequestCorrelationFilter` gán ID truy vết (`X-Request-ID`) -> qua chuỗi bảo mật của `SecurityConfig`.
2. Controller tiếp nhận dữ liệu từ Client qua các đối tượng `DTO` (Data Transfer Objects), tiến hành kiểm tra hợp lệ với `@Valid`.
3. Controller ủy quyền xử lý nghiệp vụ cho các interface trong tầng `Service`.
4. Service thực hiện logic nghiệp vụ, gọi `Repository` để đọc/ghi dữ liệu thực thể `Entity` xuống CSDL MySQL.
5. Service tương tác với các hệ thống ngoại vi (Disk Storage để lưu file, OpenAI API để tính vector embedding và sinh câu trả lời RAG, JavaMailSender để gửi OTP).
6. Kết quả được đóng gói trả về qua Model (đưa ra Thymeleaf View) hoặc trả JSON (đối với REST API / Chatbot / Realtime SSE).

---

## 2. CHI TIẾT 12 THƯ MỤC CỐT LÕI

---

### 2.1. Thư mục `config`
**Vị trí**: `src/main/java/com/hieu/edurepo/config`  
**Số lượng**: 11 files  
**Chức năng chính**: Khởi tạo cấu hình hệ thống, nạp dữ liệu ban đầu khi khởi động ứng dụng, thiết lập bảo mật Spring Security và ánh xạ các thuộc tính cấu hình từ file properties.

| Tên File | Cơ chế hoạt động | Chức năng chi tiết |
| :--- | :--- | :--- |
| `SecurityConfig.java` | Khởi tạo Bean `@Bean SecurityFilterChain`, `PasswordEncoder` (BCrypt), `Clock`. Định nghĩa quyền truy cập URL theo vai trò. | Thiết lập tường lửa bảo mật: phân quyền truy cập (Public, USER, SUBMITTER, REVIEWER, ADMIN), cấu hình trang login/logout tùy chỉnh, tắt CSRF cho SSE, quản lý Session. |
| `DataInitializer.java` | Thực thi `@Order(1) CommandLineRunner`. Chạy ngay khi ứng dụng khởi động. | Đảm bảo hệ thống có đầy đủ các vai trò cố định (`ROLE_USER`, `ROLE_SUBMITTER`, `ROLE_REVIEWER`, `ROLE_ADMIN`), khởi tạo cây danh mục Khoa/Bộ môn ban đầu và tài khoản Admin mặc định. |
| `SampleDataInitializer.java` | Thực thi `@Order(2) CommandLineRunner`. Kiểm tra flag cấu hình `app.sample-data.enabled`. | Tự động tạo dữ liệu tài liệu mẫu, danh mục học liệu, đánh giá, lượt xem giả lập để nhà phát triển có dữ liệu test ngay lập tức. |
| `CourseDataInitializer.java` | Thực thi `@Order(3) CommandLineRunner`. | Khởi tạo các khóa học mẫu chất lượng cao, bài học, chương học, câu hỏi FAQ, đính kèm file giáo trình PDF có sẵn trong thư mục uploads và liên kết video bài giảng YouTube. |
| `RagIndexInitializer.java` | Triển khai `ApplicationRunner`. Chạy trong background thread sau khi context sẵn sàng. | Tự động kiểm tra bảng `document_chunks`. Nếu hệ thống chưa có dữ liệu vector chunk nào, nó sẽ tự động kích hoạt tiến trình lập chỉ mục toàn bộ tài liệu đã duyệt để AI sẵn sàng hoạt động. |
| `FileThreatScanConfiguration.java` | Cấu hình Spring Bean `@Configuration(proxyBeanMethods = false)` với `@ConditionalOnMissingBean`. | Quản lý và cung cấp Bean máy quét an ninh tệp tin (`FileThreatScanner`). Cho phép thay thế máy quét giả lập (Mock) hoặc máy quét thật khi triển khai. |
| `OtpProductionConfiguration.java` | Cấu hình bảo mật môi trường Production. | Kiểm tra biến bí mật OTP (`app.auth.otp.pepper`). Ngăn chặn ứng dụng khởi động trên Production nếu quản trị viên sử dụng chuỗi pepper mặc định không an toàn. |
| `ProductionConfigurationValidator.java` | Bean kiểm tra tính hợp lệ môi trường `@Configuration`. | Kiểm tra toàn diện các thông số bắt buộc trên Production (như kết nối MySQL, SSL, khóa bí mật, thư mục lưu trữ) nhằm ngăn chặn rủi ro vận hành. |
| `OpenAiProperties.java` | Nạp cấu hình từ prefix `openai` trong `application.properties`. | Đóng gói API Key, URL endpoint, model chat (`gpt-4o-mini`), model embedding (`text-embedding-3-small`), timeout và nhiệt độ sinh câu (temperature). |
| `RagProperties.java` | Nạp cấu hình từ prefix `rag` trong `application.properties`. | Quản lý các tham số của bộ máy RAG: kích thước đoạn văn (`chunk-size`), độ chồng lấn (`chunk-overlap`), ngưỡng tương đồng cosine (`similarity-threshold`), số lượng đoạn trích dẫn tối đa (`top-k`). |
| `WeatherProperties.java` | Nạp cấu hình từ prefix `app.weather`. | Cấu hình kết nối API thời tiết bên ngoài phục vụ cho tính năng Tool Calling của trợ lý AI (hỏi thời tiết thời gian thực). |

---

### 2.2. Thư mục `controller`
**Vị trí**: `src/main/java/com/hieu/edurepo/controller` (bao gồm thư mục con `controller/admin`)  
**Số lượng**: 29 files (20 Controller công khai/người dùng + 9 Controller dành cho Quản trị viên)  
**Chức năng chính**: Tiếp nhận HTTP Request từ trình duyệt, kiểm tra xác thực, trích xuất tham số, gọi Service xử lý và điều hướng hiển thị giao diện Thymeleaf hoặc trả dữ liệu JSON/SSE.

#### A. Controller Người dùng & Nghiệp vụ chung (20 files)
| Tên File | Đường dẫn chính | Chức năng & Luồng hoạt động |
| :--- | :--- | :--- |
| `HomeController.java` | `/`, `/repository` | Hiển thị trang chủ, thanh tìm kiếm thông minh, tài liệu xem nhiều nhất, khóa học tiêu biểu và các số liệu thống kê chung. |
| `AuthController.java` | `/login`, `/register`, `/verify-otp`, `/forgot-password`, `/reset-password` | Xử lý toàn bộ chu trình xác thực tài khoản: Đăng nhập, đăng ký thành viên mới kèm mã xác thực OTP qua Email, quên mật khẩu và đặt lại mật khẩu an toàn. |
| `ProfileController.java` | `/profile` | Quản lý hồ sơ cá nhân: Cập nhật họ tên, số điện thoại, khoa/bộ môn, đổi mật khẩu và upload ảnh đại diện (avatar). |
| `LibraryController.java` | `/library/**` | Quản lý không gian học tập cá nhân: Danh sách tài liệu đã bookmark (yêu thích), bộ sưu tập tự tạo (Collections), lịch sử đọc và lịch sử tải về. |
| `DocumentController.java` | `/documents/**` | Quản lý tài liệu học thuật: Nộp tài liệu mới (dành cho SUBMITTER), cập nhật phiên bản tài liệu mới, xem tài liệu của tôi, chi tiết tài liệu công khai. |
| `DownloadController.java` | `/documents/download/{id}` | Xử lý tải xuống file tài liệu: Kiểm tra quyền xem/tải, tăng số lượt tải, ghi nhận lịch sử vào `document_download_history` và xuất luồng byte trực tiếp. |
| `ReviewController.java` | `/reviews/**` | Giao diện kiểm duyệt học liệu dành cho REVIEWER/ADMIN: Xem hàng đợi tài liệu chờ duyệt, so sánh phiên bản, chấm điểm chất lượng, phê duyệt (Approve), từ chối (Reject) hoặc yêu cầu sửa đổi (Needs Revision). |
| `ModerationController.java` | `/moderation/**` | Tiếp nhận và xử lý khiếu nại/báo cáo vi phạm bản quyền hoặc nội dung độc hại từ người dùng đối với tài liệu. |
| `DocumentFeedbackController.java` | `/documents/{id}/feedback` | Xử lý đánh giá sao (1-5 sao) và gửi bình luận nhận xét về chất lượng của tài liệu. |
| `SubmitterRequestController.java` | `/submitter-request` | Cho phép người dùng thường gửi biểu mẫu xin nâng cấp tài khoản lên quyền Người đăng tải (SUBMITTER). |
| `CourseController.java` | `/courses/**` | Hiển thị danh mục khóa học, tìm kiếm, lọc theo trình độ/khoa, xem trang giới thiệu chi tiết khóa học và đánh giá của học viên. |
| `CourseLearningController.java` | `/courses/{slug}/learn` | Không gian lớp học trực tuyến (LMS): Xem video bài giảng, đọc tài liệu giáo trình đính kèm, đánh dấu hoàn thành bài học và theo dõi thanh tiến độ. |
| `CourseApiController.java` | `/api/courses/**` | Cung cấp REST API cho khóa học: Đăng ký ghi danh khóa học, gửi nhận xét đánh giá, cập nhật tiến độ học tập qua AJAX. |
| `DocumentAssistantController.java`| `/api/assistant/**` | Cung cấp API cho Trợ lý AI: Nhận câu hỏi, tìm kiếm thông tin RAG theo phạm vi (tài liệu đơn hoặc toàn thư viện), gọi OpenAI và trả câu trả lời kèm trích dẫn trang. |
| `ChatSessionController.java` | `/api/chat-sessions/**` | Quản lý lịch sử hội thoại của AI: Tạo phiên chat mới, đổi tiêu đề phiên, xóa phiên trò chuyện, gửi phản hồi (Like/Dislike) cho từng câu trả lời của AI. |
| `RealtimeController.java` | `/events/**` | Cung cấp luồng Server-Sent Events (SSE) để đẩy dữ liệu thời gian thực tới trình duyệt: Cập nhật thông báo mới, thay đổi trạng thái duyệt, tiến độ học. |
| `NotificationController.java` | `/notifications/**` | Xem danh sách thông báo cá nhân, đánh dấu đã đọc hoặc xóa thông báo. |
| `AdminRagController.java` | `/api/admin/rag/**` | API dành cho quản trị viên kích hoạt tiến trình Re-index toàn bộ CSDL vector hoặc kiểm tra trạng thái chỉ mục RAG. |
| `GlobalModelAttributes.java` | `@ControllerAdvice` | Tự động bổ sung các thuộc tính toàn cục vào Model Thymeleaf cho mọi trang (thông tin người dùng hiện tại, số thông báo chưa đọc, cài đặt hệ thống). |
| `AccountModelAdvice.java` | `@ControllerAdvice` | Kiểm tra tình trạng tài khoản và cảnh báo các phiên đăng nhập bị khóa hoặc thông báo bảo mật đột xuất. |

#### B. Controller Quản trị viên (`controller/admin`) (9 files)
| Tên File | Đường dẫn URL | Chức năng chính |
| :--- | :--- | :--- |
| `AdminDashboardController.java` | `/admin` | Bảng điều khiển quản trị: Biểu đồ số liệu tăng trưởng người dùng, tài liệu nộp mới, lượt tải, tỷ lệ duyệt tài liệu. |
| `UserManagementController.java` | `/admin/users` | Quản lý toàn bộ người dùng: Tìm kiếm, lọc theo vai trò, gán quyền hạn, kích hoạt hoặc khóa tài khoản vi phạm. |
| `CategoryManagementController.java`| `/admin/categories` | Quản lý cây danh mục học liệu: Thêm mới, chỉnh sửa, xóa danh mục chuyên ngành. |
| `OrganizationManagementController.java`| `/admin/organization` | Quản lý cơ cấu trường học: Quản lý danh sách các Khoa đào tạo (Faculty) và các Bộ môn trực thuộc (Department). |
| `SubmitterRequestAdminController.java`| `/admin/submitter-requests` | Duyệt danh sách các yêu cầu cấp quyền Submitter từ người dùng. |
| `CourseAdminController.java` | `/admin/courses` | Quản lý nội dung khóa học: Tạo khóa học mới, biên soạn chương học (Modules), thêm bài học (Lessons), tải lên tài liệu giáo trình và video. |
| `AdminNotificationController.java` | `/admin/notifications` | Soạn thảo và phát thông báo hệ thống trên diện rộng đến toàn bộ người dùng hoặc một nhóm đối tượng cụ thể. |
| `AdminAuditLogController.java` | `/admin/audit-logs` | Xem nhật ký kiểm toán hệ thống: Tra cứu ai đã làm gì, vào thời điểm nào, từ IP nào, kết quả hành động ra sao. |
| `SampleDataAdminController.java` | `/admin/sample-data` | Giao diện quản trị cho phép reset hoặc nạp lại dữ liệu mẫu vào cơ sở dữ liệu. |

---

### 2.3. Thư mục `dto`
**Vị trí**: `src/main/java/com/hieu/edurepo/dto`  
**Số lượng**: 52 files  
**Chức năng chính**: Định nghĩa các đối tượng truyền dữ liệu (Data Transfer Objects), biểu mẫu form binding cho giao diện Thymeleaf, yêu cầu/phản hồi REST API, và các cấu trúc dữ liệu trung gian trong pipeline AI RAG.

```mermaid
classDiagram
    class RegisterForm {
        +String fullName
        +String email
        +String password
        +String confirmPassword
    }
    class DocumentForm {
        +String title
        +String description
        +Long categoryId
        +MultipartFile file
    }
    class DocumentAssistantQuery {
        +String question
        +Long documentId
        +String sessionId
    }
    class DocumentAssistantResponse {
        +String answer
        +List citations
        +String executionTime
    }
    class CourseProgressDto {
        +Long courseId
        +Double percentCompleted
        +Integer completedLessons
    }
```

#### Phân nhóm DTO chi tiết:
1. **Xác thực & Người dùng (Auth & Profile)**:
   - `LoginRequest.java`: Dữ liệu gửi lên khi đăng nhập (email, password, remember-me).
   - `RegisterForm.java`: Form đăng ký tài khoản (họ tên, email, mật khẩu, xác nhận mật khẩu).
   - `OtpForm.java`: Form nhập mã OTP 6 số để xác thực tài khoản hoặc reset mật khẩu.
   - `ResetPasswordForm.java`: Biểu mẫu nhập mật khẩu mới sau khi xác thực OTP thành công.
   - `ProfileForm.java`: Form cập nhật thông tin cá nhân (họ tên, điện thoại, bộ môn).
   - `ProfileView.java`: DTO hiển thị thông tin trang hồ sơ cá nhân và các huy hiệu đạt được.
   - `UserForm.java`: Form quản trị viên tạo mới hoặc cập nhật tài khoản người dùng.
   - `SubmitterRequestForm.java`: Biểu mẫu lý do và thông tin xin nâng cấp quyền Submitter.

2. **Quản lý Tài liệu & Kiểm duyệt (Document & Review)**:
   - `DocumentForm.java`: Form upload tài liệu (tiêu đề, tóm tắt, môn học, tác giả, file đính kèm).
   - `ReviewForm.java` & `DocumentReviewForm.java`: Form đánh giá kiểm duyệt (hành động duyệt/từ chối, điểm chất lượng, lý do).
   - `DocumentReviewSummary.java`: Thống kê tổng hợp kết quả đánh giá của các giám khảo.
   - `DocumentRatingSummary.java`: Tổng hợp điểm số đánh giá trung bình từ học viên.
   - `DocumentReportForm.java`: Biểu mẫu báo cáo vi phạm nội dung tài liệu.
   - `CollectionForm.java`: Form tạo mới hoặc đổi tên bộ sưu tập tài liệu cá nhân.
   - `LiveDocument.java`: Đối tượng đóng gói thông tin tài liệu phục vụ cập nhật realtime.

3. **Hệ thống Khóa học (Course & Learning)**:
   - `CourseForm.java`: Biểu mẫu tạo mới/sửa thông tin khóa học (tên, slug, mô tả, cấp độ, ảnh bìa).
   - `CourseModuleForm.java`: Form tạo chương học trong khóa học.
   - `CourseLessonForm.java`: Form tạo bài học (loại bài: video, tài liệu đọc, thời lượng, đính kèm).
   - `CourseFilter.java`: Bộ tiêu chí lọc khóa học (theo danh mục, cấp độ, giảng viên, từ khóa).
   - `CourseProgressDto.java`: Thông tin tiến độ hoàn thành khóa học của học viên (phần trăm hoàn thành, bài đã học).
   - `ModuleProgressDto.java` & `LessonItemDto.java`: Chi tiết tiến độ theo từng chương và bài học.
   - `CourseReviewForm.java` & `CourseReviewStatsDto.java`: Form gửi nhận xét khóa học và thống kê biểu đồ sao.
   - `WeeklyGoalDto.java`: Dữ liệu mục tiêu học tập hàng tuần của học viên.

4. **Trợ lý AI & Pipeline RAG (AI Assistant & RAG)**:
   - `DocumentAssistantQuery.java`: Câu hỏi người dùng gửi cho AI, phạm vi tài liệu (Scope: Single Document hoặc Global Repository).
   - `DocumentAssistantResponse.java`: Câu trả lời hoàn chỉnh từ AI kèm nguồn trích dẫn, thời gian phản hồi.
   - `DocumentAssistantContext.java`: Ngữ cảnh trích xuất từ tài liệu đưa vào Prompt của AI.
   - `DocumentAssistantItem.java` & `DocumentAssistantAction.java`: Các hành động tương tác nhanh với AI (Tóm tắt, Giải thích khái niệm, Tạo câu hỏi trắc nghiệm ôn tập).
   - `RagSearchResult.java`: Kết quả tìm kiếm tương đồng vector (đoạn text, độ tương đồng cosine, số trang).
   - `RagAnswer.java` & `RagSource.java`: Mô hình câu trả lời và nguồn tài liệu tham chiếu.
   - `StructuredChunk.java`: Cấu trúc một đoạn văn bản sau khi chia nhỏ (Chunk ID, văn bản, vị trí trang, tiêu đề chương).
   - `ExtractedPage.java`: Dữ liệu văn bản thô bóc tách theo từng trang PDF.
   - `CitationDetailDto.java`: Chi tiết trích dẫn (số trang, tọa độ bounding box để tô vàng trên PDF).
   - `ChatSessionDto.java` & `ChatMessageDto.java`: Thông tin phiên chat và danh sách tin nhắn giữa User - Assistant.
   - `CreateChatSessionRequest.java` & `UpdateChatSessionTitleRequest.java`: DTO thao tác với phiên hội thoại.
   - `ChatFeedbackRequest.java`: Phản hồi đánh giá chất lượng câu trả lời của AI (Like, Dislike, lý do).
   - `ToolExecutionResult.java` & `ToolChatResponse.java`: Kết quả thực thi công cụ gọi ngoài (Function Calling: tra cứu thời tiết, tra cứu tài liệu).
   - `GuestMigrationRequest.java`: Dữ liệu di chuyển lịch sử chat của khách vãng lai sang tài khoản chính thức sau khi đăng nhập.

5. **Quản trị & Giám sát (Admin & Monitoring)**:
   - `AdminNotificationForm.java`: Form soạn thông báo hệ thống gửi tới người dùng.
   - `AuditLogFilter.java`: Tiêu chí lọc nhật ký kiểm toán (theo người thực hiện, hành động, thời gian).
   - `NotificationPage.java` & `NotificationView.java`: DTO hiển thị danh sách thông báo phân trang.
   - `FeaturedSlideDto.java`: Dữ liệu hiển thị banner/slide nổi bật ở trang chủ.
   - `NamedCount.java`: DTO chứa cặp Tên - Số lượng dùng cho các biểu đồ thống kê.

---

### 2.4. Thư mục `entity`
**Vị trí**: `src/main/java/com/hieu/edurepo/entity`  
**Số lượng**: 34 files  
**Chức năng chính**: Định nghĩa các bảng trong cơ sở dữ liệu qua Java Persistence API (JPA / Hibernate). Chứa các trường dữ liệu, khóa chính, khóa ngoại, quan hệ `@OneToMany`, `@ManyToOne`, `@ManyToMany` và các phương thức vòng đời bản ghi.

| Tên Entity | Tên Bảng tương ứng | Mô tả vai trò & Quan hệ dữ liệu |
| :--- | :--- | :--- |
| `User.java` | `users` | Người dùng hệ thống (Admin, Reviewer, Submitter, User). Chứa email, mật khẩu băm BCrypt, trạng thái kích hoạt, liên kết với Roles, Department. |
| `Role.java` | `roles` | Bảng vai trò hệ thống (`ROLE_USER`, `ROLE_ADMIN`...). |
| `Faculty.java` | `faculties` | Khoa đào tạo của trường học (ví dụ: Khoa Công nghệ Thông tin). |
| `Department.java` | `departments` | Bộ môn trực thuộc Khoa (ví dụ: Bộ môn Kỹ thuật Phần mềm). |
| `Document.java` | `documents` | Tài liệu học thuật chính: Tiêu đề, mô tả, danh mục, trạng thái duyệt (`DocumentStatus`), số lượt xem, số lượt tải, điểm trung bình. |
| `DocumentVersion.java` | `document_versions` | Lịch sử các phiên bản của tài liệu: Đường dẫn file trên đĩa cứng, dung lượng, phiên bản (v1, v2...), ngày nộp. |
| `Category.java` | `categories` | Danh mục phân loại học liệu (Giáo trình, Đề thi, Bài giảng, Đồ án). |
| `DocumentReview.java` | `document_reviews` | Kết quả đánh giá kiểm duyệt của từng Reviewer: Điểm chấm, nhận xét, hành động (`ReviewAction`). |
| `ApprovalHistory.java` | `approval_histories` | Nhật ký ghi nhận các lần chuyển trạng thái duyệt của tài liệu. |
| `DocumentReport.java` | `document_reports` | Báo cáo vi phạm từ người dùng đối với tài liệu có vấn đề. |
| `DocumentChunk.java` | `document_chunks` | Các đoạn văn bản đã bóc tách từ tài liệu phục vụ RAG: Số trang, nội dung text, vector embedding JSON, độ dài từ. |
| `ChatSession.java` | `chat_sessions` | Phiên trò chuyện giữa người dùng và trợ lý AI: Tiêu đề phiên, người sở hữu, thời gian tạo. |
| `ChatMessage.java` | `chat_messages` | Từng tin nhắn trong phiên chat: Nội dung, vai trò (User/Assistant), các trích dẫn tài liệu liên quan. |
| `ChatMessageFeedback.java`| `chat_message_feedbacks`| Đánh giá chất lượng của người dùng đối với từng câu trả lời của AI. |
| `Bookmark.java` | `bookmarks` | Danh sách tài liệu được người dùng lưu lại vào mục yêu thích. |
| `DocumentCollection.java` | `document_collections` | Bộ sưu tập tài liệu do cá nhân người dùng tự tạo để gom nhóm tài liệu theo chủ đề. |
| `CollectionItem.java` | `collection_items` | Bảng liên kết trung gian giữa Bộ sưu tập và Tài liệu. |
| `DocumentViewHistory.java`| `document_view_histories` | Lịch sử các lần người dùng xem tài liệu. |
| `DocumentDownloadHistory.java`| `document_download_histories` | Lịch sử các lần người dùng tải file về máy. |
| `Course.java` | `courses` | Khóa học trực tuyến: Tiêu đề, slug, mô tả, trình độ, trạng thái xuất bản, giảng viên phụ trách. |
| `CourseModule.java` | `course_modules` | Các chương học trong một khóa học. |
| `CourseLesson.java` | `course_lessons` | Bài học cụ thể: Video URL, tài liệu học tập đính kèm, thời lượng bài học. |
| `CourseEnrollment.java` | `course_enrollments` | Thông tin đăng ký ghi danh của học viên vào khóa học. |
| `LessonProgress.java` | `lesson_progress` | Tiến độ học tập của học viên đối với từng bài học cụ thể (chưa học, đang học, đã hoàn thành). |
| `CourseReview.java` | `course_reviews` | Nhận xét và chấm điểm sao của học viên cho khóa học. |
| `LearningObjective.java` | `learning_objectives` | Các mục tiêu đầu ra cần đạt được sau khi hoàn thành khóa học. |
| `CourseSkill.java` | `course_skills` | Danh sách kỹ năng học viên sẽ thu được sau khóa học. |
| `CourseTool.java` | `course_tools` | Các công cụ, phần mềm được sử dụng trong khóa học. |
| `CourseFAQ.java` | `course_faqs` | Các câu hỏi thường gặp và câu trả lời giải đáp về khóa học. |
| `Notification.java` | `notifications` | Thông báo gửi tới người dùng: Tiêu đề, nội dung, đường link chuyển tiếp, trạng thái đã đọc. |
| `AuditLog.java` | `audit_logs` | Nhật ký kiểm toán bảo mật: Hành vi, đối tượng tác động, địa chỉ IP, kết quả (SUCCESS/FAILURE). |
| `AuthOtpToken.java` | `auth_otp_tokens` | Mã OTP dùng một lần đã được băm bảo mật: Lưu hạn sử dụng, mục đích (đăng ký/quên mật khẩu), số lần thử. |
| `SubmitterRequest.java` | `submitter_requests` | Đơn yêu cầu xin nâng cấp quyền nộp tài liệu (SUBMITTER). |
| `StudyActivity.java` | `study_activities` | Ghi nhận thời gian và hành vi học tập của học viên để tính biểu đồ hoạt động. |

---

### 2.5. Thư mục `enums`
**Vị trí**: `src/main/java/com/hieu/edurepo/enums`  
**Số lượng**: 26 files  
**Chức năng chính**: Khai báo tập hợp các hằng số định danh kiểu liệt kê (Java Enum) nhằm đảm bảo an toàn kiểu dữ liệu (Type-Safety) và tính nhất quán trên toàn bộ logic nghiệp vụ cũng như tầng CSDL.

| Tên Enum | Giá trị tiêu biểu | Mục đích sử dụng |
| :--- | :--- | :--- |
| `RoleName.java` | `ROLE_USER`, `ROLE_SUBMITTER`, `ROLE_REVIEWER`, `ROLE_ADMIN` | Định nghĩa 4 cấp quyền trong hệ thống. |
| `DocumentStatus.java` | `DRAFT`, `PENDING`, `APPROVED`, `REJECTED`, `NEEDS_REVISION` | Các trạng thái trong vòng đời kiểm duyệt tài liệu. |
| `ReviewAction.java` | `APPROVE`, `REJECT`, `REQUEST_CHANGES` | Quyết định của người kiểm duyệt đối với tài liệu. |
| `CourseStatus.java` | `DRAFT`, `PUBLISHED`, `ARCHIVED` | Trạng thái hiển thị của khóa học. |
| `CourseLevel.java` | `BEGINNER`, `INTERMEDIATE`, `ADVANCED`, `ALL_LEVELS` | Trình độ yêu cầu của khóa học. |
| `LessonType.java` | `VIDEO`, `DOCUMENT`, `QUIZ`, `ASSIGNMENT` | Định dạng nội dung của từng bài học. |
| `ProgressStatus.java` | `NOT_STARTED`, `IN_PROGRESS`, `COMPLETED` | Trạng thái hoàn thành bài học của học viên. |
| `EnrollmentStatus.java` | `ACTIVE`, `COMPLETED`, `CANCELLED` | Tình trạng ghi danh khóa học của học viên. |
| `DocumentReportReason.java`| `INAPPROPRIATE_CONTENT`, `COPYRIGHT_VIOLATION`, `SPAM`, `OTHER` | Lý do người dùng báo cáo sai phạm tài liệu. |
| `DocumentReportStatus.java`| `PENDING`, `INVESTIGATING`, `RESOLVED`, `DISMISSED` | Tiến độ xử lý đơn báo cáo vi phạm. |
| `ChatScopeType.java` | `DOCUMENT`, `GLOBAL` | Phạm vi tìm kiếm thông tin của AI Assistant (trong 1 tài liệu hoặc toàn bộ kho). |
| `ChatSenderType.java` | `USER`, `ASSISTANT`, `SYSTEM` | Đối tượng gửi tin nhắn trong phiên hội thoại AI. |
| `ChatSessionStatus.java` | `ACTIVE`, `ARCHIVED` | Tình trạng hoạt động của phiên trò chuyện AI. |
| `FeedbackRating.java` | `POSITIVE`, `NEGATIVE` | Người dùng Like hoặc Dislike câu trả lời của AI. |
| `PageSourceType.java` | `PDF_TEXT`, `OCR` | Nguồn gốc dữ liệu bóc tách được từ file (PDF số hóa hoặc ảnh quét qua OCR). |
| `OtpPurpose.java` | `REGISTRATION`, `PASSWORD_RESET` | Mục đích sinh mã OTP qua email. |
| `NotificationLevel.java`| `INFO`, `SUCCESS`, `WARNING`, `DANGER` | Mức độ cảnh báo của thông báo (hiển thị màu sắc trên UI). |
| `NotificationType.java` | `SYSTEM`, `REVIEW_RESULT`, `COURSE_UPDATE`, `ENROLLMENT` | Phân loại chủ đề của thông báo. |
| `NotificationTargetType.java`| `ALL`, `ROLE`, `INDIVIDUAL` | Đối tượng nhận thông báo (Toàn bộ, theo Role, hoặc đích danh). |
| `AuditAction.java` | `LOGIN`, `LOGOUT`, `UPLOAD_DOCUMENT`, `APPROVE_DOCUMENT`... | Hành động cụ thể được ghi vào nhật ký kiểm toán. |
| `AuditResult.java` | `SUCCESS`, `FAILURE` | Kết quả thực thi hành động trong Audit Log. |
| `AuditTargetType.java` | `USER`, `DOCUMENT`, `COURSE`, `CATEGORY`... | Thực thể bị tác động trong Audit Log. |
| `SubmitterRequestStatus.java`| `PENDING`, `APPROVED`, `REJECTED` | Trạng thái xét duyệt đơn xin làm Submitter. |
| `EducationLevel.java` | `UNDERGRADUATE`, `POSTGRADUATE`, `HIGH_SCHOOL` | Bậc đào tạo áp dụng cho tài liệu. |
| `LearningResourceType.java`| `LECTURE_NOTE`, `TEXTBOOK`, `EXAM_PAPER`, `THESIS` | Thể loại học liệu. |
| `LicenseType.java` | `OPEN_ACCESS`, `CC_BY`, `ALL_RIGHTS_RESERVED` | Giấy phép bản quyền phân phối tài liệu. |

---

### 2.6. Thư mục `exception`
**Vị trí**: `src/main/java/com/hieu/edurepo/exception`  
**Số lượng**: 4 files  
**Chức năng chính**: Định nghĩa các ngoại lệ nghiệp vụ tùy chỉnh (Custom Exceptions) và bộ bắt lỗi toàn cục (Global Exception Handler) nhằm chặn mọi lỗi không mong muốn, ghi log chi tiết và chuyển đổi thành giao diện lỗi thân thiện với người dùng.

```mermaid
graph LR
    Req[Client Request] --> Controller
    Controller -->|Throws Exception| GEH[GlobalExceptionHandler<br>@ControllerAdvice]
    GEH -->|ResourceNotFoundException| P404[Trả về error/404.html]
    GEH -->|FileStorageException| P400[Trả về error/400.html hoặc alert]
    GEH -->|MaxUploadSizeExceededException| P413[Trả về error/413.html]
    GEH -->|AccessDeniedException| P403[Trả về auth/access-denied.html]
    GEH -->|Exception không xác định| P500[Ghi Log và trả error/500.html]
```

1. **`ResourceNotFoundException.java`**:
   - Kế thừa `RuntimeException`.
   - Bắn ra khi không tìm thấy tài nguyên theo ID hoặc Slug (ví dụ không thấy Document id=999, không tìm thấy User với email tương ứng).
   - Tự động chuyển hướng người dùng tới trang `404 Not Found`.

2. **`FileStorageException.java`**:
   - Bắn ra khi có lỗi trong quá trình ghi tệp lên đĩa, tệp tin bị hỏng, vượt quá dung lượng cho phép hoặc vi phạm chính sách an toàn tệp tin.

3. **`InvalidStatusException.java`**:
   - Bắn ra khi người dùng hoặc kiểm duyệt viên cố tình thực hiện hành động trái với quy trình nghiệp vụ (ví dụ: cố gắng duyệt một tài liệu đang ở trạng thái nháp `DRAFT`, hoặc hủy một khóa học đã bị lưu trữ).

4. **`GlobalExceptionHandler.java`**:
   - Được chú thích với `@ControllerAdvice`.
   - Đóng vai trò là "chốt chặn cuối cùng" bắt mọi ngoại lệ phát sinh từ bất kỳ Controller nào trong hệ thống.
   - Bắt các lỗi phân quyền `AccessDeniedException` -> chuyển hướng `error/403.html`.
   - Bắt lỗi tải file quá lớn `MaxUploadSizeExceededException` -> chuyển hướng `error/413.html`.
   - Bắt lỗi dữ liệu nhập không hợp lệ `MethodArgumentNotValidException` -> trả về lỗi trường dữ liệu tương ứng.
   - Bắt mọi lỗi hệ thống nghiêm trọng chưa lường trước `Exception.class` -> ghi log chi tiết và chuyển hướng `error/500.html`.

---

### 2.7. Thư mục `observability`
**Vị trí**: `src/main/java/com/hieu/edurepo/observability`  
**Số lượng**: 2 files  
**Chức năng chính**: Cung cấp khả năng quan sát vận hành hệ thống (Observability), đo đạc hiệu năng và định danh truy vết từng yêu cầu của người dùng.

1. **`RequestCorrelationFilter.java`**:
   - Là một bộ lọc Servlet triển khai `OncePerRequestFilter`, chạy với độ ưu tiên cao nhất (`HIGHEST_PRECEDENCE + 10`).
   - Tự động sinh một mã ngẫu nhiên duy nhất `UUID` và gắn vào header phản hồi `X-Request-ID`.
   - Đưa `requestId` vào **MDC (Mapped Diagnostic Context)** của SLF4J/Logback.
   - **Tác dụng**: Giúp mọi dòng log sinh ra trong cùng một yêu cầu HTTP đều có chung một mã ID, hỗ trợ đội ngũ phát triển dễ dàng tra cứu log và tìm kiếm lỗi khi hệ thống có hàng nghìn người dùng truy cập cùng lúc.

2. **`OperationalMetrics.java`**:
   - Tích hợp với **Micrometer** (`MeterRegistry`) và Spring Boot Actuator.
   - Đo lường và duy trì các chỉ số vận hành quan trọng:
     - `activeSseConnections`: Theo dõi số lượng kết nối thời gian thực (SSE) đang duy trì trực tiếp.
     - Bộ đếm số lần gửi OTP thành công / thất bại theo từng mục đích.
     - Đo lường thời gian trích xuất văn bản và độ trễ phản hồi của API OpenAI.
     - Cung cấp dữ liệu định dạng chuẩn để hệ thống giám sát bên ngoài như **Prometheus / Grafana** thu thập.

---

### 2.8. Thư mục `repository`
**Vị trí**: `src/main/java/com/hieu/edurepo/repository`  
**Số lượng**: 35 files  
**Chức năng chính**: Tầng giao tiếp dữ liệu (Data Access Layer). Triển khai `JpaRepository` của Spring Data JPA để tự động hóa các thao tác CRUD cơ bản và định nghĩa các truy vấn phức tạp (JPQL, Derived Queries, Native SQL).

| Tên Repository | Thực thể thao tác | Truy vấn tiêu biểu |
| :--- | :--- | :--- |
| `UserRepository.java` | `User` | Tìm kiếm người dùng theo Email, kiểm tra tồn tại Email, lấy danh sách phân trang theo Role, đếm số tài khoản bị khóa. |
| `RoleRepository.java` | `Role` | Tìm Role theo enum `RoleName`. |
| `DocumentRepository.java` | `Document` | Tìm kiếm tài liệu theo từ khóa (Full-text/Fuzzy), lọc theo danh mục, trạng thái duyệt (`DocumentStatus.APPROVED`), top tài liệu xem nhiều, top tài liệu tải nhiều. |
| `DocumentVersion.java` / `DocumentVersionRepository.java` | `DocumentVersion` | Lấy danh sách các phiên bản file của một tài liệu, tìm phiên bản mới nhất đang hoạt động. |
| `DocumentChunkRepository.java` | `DocumentChunk` | Tìm các đoạn văn bản thuộc một tài liệu, tìm kiếm đoạn văn phục vụ bộ máy RAG, xóa chunks khi tài liệu cập nhật. |
| `DocumentReviewRepository.java` | `DocumentReview` | Tìm danh sách đánh giá của một tài liệu, kiểm tra xem Reviewer đã chấm tài liệu này chưa. |
| `ApprovalHistoryRepository.java` | `ApprovalHistory` | Truy xuất toàn bộ lịch sử thay đổi trạng thái kiểm duyệt của một tài liệu. |
| `DocumentReportRepository.java` | `DocumentReport` | Lấy danh sách các báo cáo vi phạm đang chờ xử lý (`PENDING`). |
| `CategoryRepository.java` | `Category` | Lấy danh mục đang hoạt động, đếm số lượng tài liệu thuộc từng danh mục. |
| `FacultyRepository.java` | `Faculty` | Quản lý các Khoa đào tạo, tìm theo mã hoặc tên khoa. |
| `DepartmentRepository.java` | `Department` | Quản lý các Bộ môn trực thuộc Khoa. |
| `CourseRepository.java` | `Course` | Tìm khóa học theo Slug, lọc khóa học theo cấp độ/trạng thái, thống kê số lượng học viên ghi danh. |
| `CourseModuleRepository.java` | `CourseModule` | Lấy toàn bộ danh sách chương học theo thứ tự sắp xếp (`orderIndex`) của một khóa học. |
| `CourseLessonRepository.java` | `CourseLesson` | Lấy danh sách bài học thuộc một chương, tìm bài học kế tiếp/trước đó. |
| `CourseEnrollmentRepository.java` | `CourseEnrollment` | Kiểm tra xem học viên đã ghi danh vào khóa học chưa, lấy danh sách khóa học của học viên. |
| `LessonProgressRepository.java` | `LessonProgress` | Truy xuất tiến độ từng bài học của học viên, đếm số bài học đã hoàn thành để tính % tiến độ. |
| `CourseReviewRepository.java` | `CourseReview` | Lấy nhận xét đánh giá khóa học, tính điểm đánh giá trung bình. |
| `CourseSkillRepository.java`, `CourseToolRepository.java`, `CourseFAQRepository.java`, `CourseLearningObjectiveRepository.java` | Các thành phần chi tiết của khóa học | Truy xuất danh sách kỹ năng, công cụ, FAQ và mục tiêu học tập theo từng khóa học. |
| `ChatSessionRepository.java` | `ChatSession` | Lấy danh sách các phiên trò chuyện của một User sắp xếp theo thời gian mới nhất. |
| `ChatMessageRepository.java` | `ChatMessage` | Lấy toàn bộ lịch sử tin nhắn của một phiên chat theo thứ tự thời gian. |
| `ChatMessageFeedbackRepository.java`| `ChatMessageFeedback`| Quản lý phản hồi đánh giá câu trả lời của AI. |
| `BookmarkRepository.java` | `Bookmark` | Kiểm tra tài liệu đã được bookmark chưa, lấy danh sách tài liệu yêu thích của User. |
| `DocumentCollectionRepository.java` | `DocumentCollection` | Quản lý các bộ sưu tập tài liệu cá nhân của người dùng. |
| `CollectionItemRepository.java` | `CollectionItem` | Quản lý các tài liệu nằm trong từng bộ sưu tập. |
| `DocumentViewHistoryRepository.java`| `DocumentViewHistory` | Ghi nhận và thống kê lượt xem tài liệu theo ngày/tuần. |
| `DocumentDownloadHistoryRepository.java`| `DocumentDownloadHistory`| Ghi nhận và thống kê lượt tải file về máy. |
| `StudyActivityRepository.java` | `StudyActivity` | Truy vấn dữ liệu hoạt động học tập để vẽ biểu đồ đóng góp (Contribution Heatmap) trên trang Profile. |
| `NotificationRepository.java` | `Notification` | Đếm số lượng thông báo chưa đọc, lấy danh sách thông báo của người dùng phân trang. |
| `AuditLogRepository.java` | `AuditLog` | Tìm kiếm và lọc lịch sử kiểm toán bảo mật theo Actor, Action, Target, ngày tạo. |
| `AuthOtpTokenRepository.java` | `AuthOtpToken` | Tìm mã OTP hợp lệ gần nhất theo email và mục đích sử dụng. |
| `SubmitterRequestRepository.java` | `SubmitterRequest` | Lấy các đơn xin quyền Submitter đang chờ duyệt (`PENDING`). |
| `DocumentAssistantRepository.java` | Hỗ trợ truy vấn trợ lý AI | Truy vấn tài liệu và nội dung ngữ cảnh phục vụ trợ lý. |

---

### 2.9. Thư mục `security`
**Vị trí**: `src/main/java/com/hieu/edurepo/security`  
**Số lượng**: 8 files  
**Chức năng chính**: Hiện thực hóa cơ chế bảo vệ của Spring Security 6, quản lý vòng đời phiên đăng nhập (Session Lifecycle), phòng chống tấn công vét cạn (Brute-Force), giới hạn tần suất gọi API (Rate Limiting) và ghi nhật ký kiểm toán đăng nhập/đăng xuất.

```mermaid
graph TD
    Client[Người dùng gửi biểu mẫu Login] --> AuthFilter[Spring Security UsernamePasswordAuthFilter]
    AuthFilter --> LDS[CustomUserDetailsService]
    LDS -->|Truy vấn User| DB[(UserRepository)]
    AuthFilter -->|Xác thực thất bại| FailHandler[LoginAuthenticationFailureHandler]
    FailHandler --> LAS[LoginAttemptService: Tăng số lần thử sai]
    FailHandler --> AuditLog1[Ghi AuditLog: LOGIN FAILURE]
    AuthFilter -->|Xác thực thành công| SuccHandler[LoginAuthenticationSuccessHandler]
    SuccHandler --> LAS2[LoginAttemptService: Reset bộ đếm lỗi]
    SuccHandler --> AuditLog2[Ghi AuditLog: LOGIN SUCCESS]
    SuccHandler --> Redirect[Điều hướng: Admin vào /admin, User vào trang trước đó]
```

1. **`CustomUserDetailsService.java`**:
   - Triển khai interface `UserDetailsService` chuẩn của Spring Security.
   - Nhận diện người dùng qua Email, truy vấn bảng `users` và chuyển đổi thành đối tượng `CustomUserPrincipal`.

2. **`CustomUserPrincipal.java`**:
   - Triển khai `UserDetails` và `CredentialsContainer`.
   - Bọc thực thể `User`, cung cấp danh sách quyền hạn `GrantedAuthority` (dựa trên các Roles như `ROLE_ADMIN`, `ROLE_USER`...) cho Spring Security ngữ cảnh bảo mật.

3. **`LoginAttemptService.java`**:
   - Cơ chế phòng chống tấn công Brute-force mật khẩu.
   - Lưu trữ số lần đăng nhập thất bại theo địa chỉ IP và Email trong bộ nhớ đệm (Cache/Map có thời hạn).
   - Nếu đăng nhập sai quá số lần quy định (mặc định 5 lần), tài khoản/IP sẽ bị khóa tạm thời (mặc định 15 phút).

4. **`LoginAuthenticationSuccessHandler.java`**:
   - Kích hoạt khi người dùng đăng nhập thành công.
   - Reset số lần đếm thất bại trong `LoginAttemptService`.
   - Ghi nhật ký kiểm toán `AuditLog` với hành động `LOGIN` và kết quả `SUCCESS`.
   - Thực hiện chuyển hướng thông minh: Nếu tài khoản là `ROLE_ADMIN` -> chuyển tới `/admin`; nếu là người dùng thông thường -> chuyển về trang đang xem dở trước khi bấm đăng nhập.

5. **`LoginAuthenticationFailureHandler.java`**:
   - Kích hoạt khi người dùng nhập sai email hoặc mật khẩu.
   - Tăng số lần thử sai trong `LoginAttemptService`.
   - Ghi nhật ký `AuditLog` với kết quả `FAILURE`.
   - Điều hướng về trang `/login?error` kèm thông điệp báo lỗi chi tiết (hoặc thông báo tài khoản bị khóa tạm thời nếu vượt ngưỡng).

6. **`AuditLogoutSuccessHandler.java`**:
   - Kích hoạt khi người dùng bấm Đăng xuất (Logout).
   - Xóa bỏ SecurityContext, hủy Session và ghi nhận nhật ký kiểm toán hành động `LOGOUT`.

7. **`AccountSessionFilter.java`**:
   - Là bộ lọc kiểm tra an toàn phiên làm việc trên từng HTTP Request.
   - **Tình huống xử lý**: Nếu một người dùng đang đăng nhập nhưng bị Quản trị viên khóa tài khoản (`enabled = false`) ngay trong phiên đó, filter này sẽ lập tức phát hiện, hủy bỏ Session và đá người dùng ra màn hình đăng nhập.

8. **`DocumentAssistantRateLimiter.java`**:
   - Giới hạn tần suất gọi AI Assistant (Rate Limiting).
   - Đảm bảo mỗi người dùng hoặc địa chỉ IP chỉ được gửi số lượng câu hỏi nhất định trong một phút (ví dụ tối đa 20 requests/phút).
   - Ngăn chặn hành vi spam, tự động hóa làm quá tải hệ thống và gây lãng phí chi phí gọi API OpenAI.

---

### 2.10. Thư mục `service`
**Vị trí**: `src/main/java/com/hieu/edurepo/service` (gồm các Interface/Core classes tại thư mục gốc và các lớp cài đặt cụ thể trong thư mục con `service/impl`)  
**Số lượng**: 81 files (46 Interface/Core Service + 35 Implementation Classes)  
**Chức năng chính**: Trái tim nghiệp vụ của hệ thống. Chịu trách nhiệm thực thi toàn bộ luồng xử lý: Quản lý người dùng, xử lý tệp tin, kiểm duyệt học liệu, vận hành hệ thống khóa học, cơ chế cập nhật thời gian thực và toàn bộ pipeline AI RAG.

```mermaid
graph TD
    subgraph RAG Pipeline
        Upload[Tài liệu PDF được phê duyệt] --> Extract[TextExtractionService / PDFBox / OCR]
        Extract --> Clean[TextCleaningService: Làm sạch text]
        Clean --> Chunk[DocumentChunker: Chia đoạn & Overlap]
        Chunk --> Embed[EmbeddingService: Tạo vector text-embedding-3-small]
        Embed --> Index[DocumentIndexingService: Lưu chunks vào MySQL]
    end

    subgraph Chat & Retrieval
        Query[Người dùng hỏi] --> Retrieve[RetrievalService: Cosine Similarity Search]
        Index -.->|Dữ liệu Chunks| Retrieve
        Retrieve --> Ctx[ContextBuilder: Xây dựng Prompt]
        Query --> Tool[ToolExecutorService: Gọi công cụ tra cứu ngoài nếu cần]
        Tool --> Ctx
        Ctx --> OpenAI[OpenAIService: Gọi OpenAI Chat Completions]
        OpenAI --> Response[Trả lời kèm Trích dẫn trang & Tô màu PDF]
    end
```

#### Phân loại các cụm Service chính:

#### 1. Nhóm Quản trị Tài khoản & Người dùng
- `UserService.java` / `UserServiceImpl.java`: Đăng ký, kích hoạt tài khoản, mã hóa mật khẩu, đổi mật khẩu, quản lý trạng thái tài khoản người dùng.
- `ProfileService.java`: Cập nhật thông tin hồ sơ, liên kết bộ môn và khoa.
- `AvatarStorageService.java`: Lưu trữ và xử lý cắt/đổi kích thước ảnh đại diện đại diện người dùng.
- `EmailService.java`: Soạn thảo và gửi email HTML qua giao thức SMTP (gửi mã OTP, thông báo duyệt tài liệu).
- `OtpService.java`: Sinh mã OTP ngẫu nhiên 6 chữ số, băm mã với chuỗi bí mật (Pepper) trước khi lưu CSDL, kiểm tra hạn sử dụng và chống brute-force OTP.
- `SubmitterRequestService.java` / `SubmitterRequestServiceImpl.java`: Tiếp nhận hồ sơ xin cấp quyền nộp bài và xử lý phê duyệt từ Admin.

#### 2. Nhóm Quản lý Học liệu & Kiểm duyệt (Document & Review)
- `DocumentService.java` / `DocumentServiceImpl.java`: Tìm kiếm tài liệu, phân trang, lọc học liệu, quản lý tạo mới và cập nhật phiên bản tài liệu.
- `FileStorageService.java` / `FileStorageServiceImpl.java`: Quản lý lưu trữ tệp vật lý trên ổ cứng hệ thống: tạo tên tệp ngẫu nhiên chống trùng lặp, kiểm tra dung lượng, xóa tệp cũ khi có phiên bản mới.
- `FileThreatScanner.java`: Quét phần mềm độc hại và kiểm tra chữ ký định dạng tệp trước khi cho phép lưu trữ.
- `CategoryService.java` / `CategoryServiceImpl.java`: Quản lý cây danh mục học liệu.
- `ReviewService.java` / `ReviewServiceImpl.java`: Quản lý hàng đợi duyệt tài liệu của Reviewer, ghi nhận điểm số và phê duyệt xuất bản.
- `DocumentReviewService.java` / `DocumentReviewServiceImpl.java`: Xử lý chi tiết các nhận xét và tiêu chí chấm điểm học liệu.
- `DocumentReportService.java` / `DocumentReportServiceImpl.java`: Xử lý các khiếu nại báo cáo vi phạm nội dung.
- `LibraryService.java` / `LibraryServiceImpl.java`: Quản lý tủ sách cá nhân: thêm/xóa Bookmark, tạo và quản lý Bộ sưu tập cá nhân.
- `FeaturedContentService.java` / `FeaturedContentServiceImpl.java`: Xác định các tài liệu và khóa học nổi bật nhất để đưa lên trang chủ.

#### 3. Nhóm Hệ thống Khóa học & Phòng học trực tuyến (LMS)
- `CourseService.java` / `CourseServiceImpl.java`: CRUD khóa học, hiển thị chi tiết khóa học, tìm kiếm và lọc khóa học.
- `CourseCurriculumService.java` / `CourseCurriculumServiceImpl.java`: Xây dựng cấu trúc chương trình học: Chương (Modules) và Bài học (Lessons).
- `CourseEnrollmentService.java` / `CourseEnrollmentServiceImpl.java`: Xử lý ghi danh học viên vào khóa học.
- `CourseProgressService.java` / `CourseProgressServiceImpl.java`: Cập nhật trạng thái hoàn thành từng bài học, tính tỷ lệ % hoàn thành toàn khóa học.
- `CourseReviewService.java` / `CourseReviewServiceImpl.java`: Quản lý đánh giá, bình luận và xếp hạng sao khóa học từ học viên.
- `StudyActivityService.java` / `StudyActivityServiceImpl.java`: Ghi nhận nhật ký thời gian học tập, thống kê thời lượng học trong tuần/tháng.

#### 4. Nhóm Trợ lý AI & Pipeline RAG (Retrieval-Augmented Generation)
- `TextExtractionService.java` / `TextExtractionServiceImpl.java`: Trích xuất nội dung văn bản từ tài liệu PDF bằng thư viện **Apache PDFBox 3.0**.
- `OcrService.java` / `TesseractOcrService.java`: Tích hợp OCR (Tesseract) để nhận diện ký tự quang học cho các tài liệu PDF dạng ảnh scan.
- `TextCleaningService.java` / `TextCleaningServiceImpl.java`: Chuẩn hóa văn bản sau bóc tách: loại bỏ ký tự rác, sửa lỗi ngắt dòng, chuẩn hóa font tiếng Việt.
- `SectionDetectionService.java` / `SectionDetectionServiceImpl.java`: Tự động nhận diện cấu trúc tiêu đề, chương mục và phân đoạn trong tài liệu.
- `DocumentChunker.java`: Thuật toán chia văn bản thành các đoạn nhỏ (chunks) theo kích thước cấu hình (ví dụ 800 ký tự) có độ chồng lấn (overlap 150 ký tự) để giữ ngữ cảnh liền mạch.
- `EmbeddingService.java` / `EmbeddingServiceImpl.java`: Gửi nội dung từng chunk đến OpenAI để tính toán vector đặc trưng (1536 chiều bằng model `text-embedding-3-small`).
- `DocumentIndexingService.java` / `DocumentIndexingServiceImpl.java`: Điều phối toàn bộ quá trình lập chỉ mục: Đọc file -> Bóc tách -> Làm sạch -> Chunking -> Vector Embedding -> Lưu vào bảng `document_chunks`.
- `RetrievalService.java` / `RetrievalServiceImpl.java`: Tìm kiếm các đoạn tài liệu liên quan nhất với câu hỏi người dùng bằng thuật toán so khớp độ tương đồng Cosine (Cosine Similarity). Hỗ trợ chế độ Lexical Search (Full-Text) làm phương án dự phòng.
- `ContextBuilder.java`: Tập hợp các đoạn văn bản có độ tương đồng cao nhất, đóng gói kèm số trang và thông tin tài liệu thành chuỗi System Prompt hoàn chỉnh.
- `OpenAIService.java` / `OpenAIServiceImpl.java`: Gửi câu hỏi kèm ngữ cảnh tới OpenAI Chat Completion API (model `gpt-4o-mini`) và nhận phản hồi.
- `ToolExecutorService.java` / `ToolExecutorServiceImpl.java`: Thực thi các công cụ mở rộng (Function Calling): ví dụ tra cứu thời tiết (`WeatherService`), tra cứu thời gian (`TimeService`) khi người dùng đặt câu hỏi nằm ngoài phạm vi tài liệu.
- `ConversationMemoryService.java` / `ConversationMemoryServiceImpl.java`: Duy trì ngữ cảnh hội thoại đa lượt (Multi-turn Conversation) để AI nhớ được câu hỏi trước đó của người dùng.
- `DocumentAssistantService.java` / `DocumentAssistantServiceImpl.java`: Đầu mối điều phối trung tâm của tính năng trợ lý học tập: tiếp nhận câu hỏi, gọi phân luồng RAG, kiểm tra quyền truy cập và trả kết quả cho Controller.
- `ChatSessionService.java` / `ChatSessionServiceImpl.java`: Quản lý lưu trữ phiên trò chuyện và tin nhắn vào cơ sở dữ liệu.
- `ChatMessageFeedbackService.java` / `ChatMessageFeedbackServiceImpl.java`: Lưu nhận xét đánh giá của người dùng cho câu trả lời của AI.
- `PdfHighlightService.java` / `PdfHighlightServiceImpl.java`: Tính toán vị trí và tọa độ đoạn trích dẫn trong file PDF để giao diện người dùng có thể tự động nhảy tới đúng trang và tô sáng (Highlight) đoạn văn bản làm căn cứ trả lời.

#### 5. Nhóm Realtime, Thông báo & Hệ thống
- `RealtimeService.java`: Quản lý các kết nối thời gian thực sử dụng **Server-Sent Events (SSE - SseEmitter)**, phát tín hiệu (broadcast) tới người dùng khi có sự kiện mới.
- `RealtimeChangeTracker.java`: Lắng nghe và theo dõi các thay đổi dữ liệu trong hệ thống (tài liệu được duyệt, bài học hoàn thành) để kích hoạt thông báo realtime.
- `RealtimeSnapshotService.java`: Đóng gói trạng thái tức thời của hệ thống gửi ngay cho Client khi vừa mở trang hoặc khi kết nối mạng được phục hồi.
- `NotificationService.java`: Quản lý gửi thông báo, lưu lịch sử thông báo và đếm thông báo chưa đọc.
- `AuditLogService.java` / `AuditLogServiceImpl.java`: Ghi nhận và truy vấn nhật ký kiểm toán bảo mật.
- `SampleDataService.java` / `SampleDataServiceImpl.java`: Dịch vụ tạo dữ liệu mẫu phục vụ kiểm thử và thử nghiệm ứng dụng.

---

### 2.11. Thư mục `util`
**Vị trí**: `src/main/java/com/hieu/edurepo/util`  
**Số lượng**: 3 files  
**Chức năng chính**: Cung cấp các hàm tĩnh tiện ích (Static Utility Classes) phục vụ kiểm tra tính hợp lệ của tệp tin, chuẩn hóa chuỗi văn bản và ràng buộc chính sách mật khẩu.

1. **`FileValidationUtil.java`**:
   - Xác thực an toàn tệp tin tải lên theo mô hình **Phòng thủ đa tầng (Defense-in-Depth)**:
     - **Tầng 1 (Đuôi tệp)**: Chỉ cho phép các phần mở rộng an toàn (`.pdf`, `.doc`, `.docx`).
     - **Tầng 2 (MIME Type)**: Kiểm tra `Content-Type` gửi lên từ trình duyệt.
     - **Tầng 3 (Magic Bytes)**: Đọc các byte chữ ký đầu tiên của tệp tin (ví dụ `%PDF-` đối với file PDF) để phát hiện tệp tin giả mạo đuôi.
   - **Chống tấn công Path Traversal**: Loại bỏ triệt để các ký tự nguy hiểm (`..`, `/`, `\`, null bytes) và các tên tệp dành riêng của hệ điều hành Windows (`CON`, `PRN`, `AUX`, `NUL`...).
   - Giới hạn kích thước tệp tin tối đa mặc định là 200 MB.

2. **`PasswordPolicy.java`**:
   - Định nghĩa chính sách độ mạnh của mật khẩu người dùng:
     - Độ dài tối thiểu: 8 ký tự.
     - Bắt buộc phải chứa ít nhất: 1 chữ cái in hoa, 1 chữ cái in thường, 1 chữ số và 1 ký tự đặc biệt (`!@#$%^&*...`).
   - Cung cấp phương thức kiểm tra và trả về thông báo hướng dẫn cụ thể khi mật khẩu chưa đạt yêu cầu.

3. **`SearchTextNormalizer.java`**:
   - Chuẩn hóa văn bản tiếng Việt phục vụ tìm kiếm thông minh và tìm kiếm từ khóa dự phòng trong RAG:
     - Sử dụng `java.text.Normalizer` để bóc tách dấu thanh (NFD).
     - Chuyển đổi toàn bộ chữ cái có dấu sang không dấu (ví dụ: `đ` -> `d`, `ế` -> `e`).
     - Loại bỏ toàn bộ ký tự đặc biệt, đưa về chữ thường và chuẩn hóa khoảng trắng thừa.

---

### 2.12. Thư mục `resources`
**Vị trí**: `src/main/resources`  
**Chức năng chính**: Chứa toàn bộ cấu hình môi trường, kịch bản tạo lập và cập nhật CSDL (Flyway Migrations), giao diện HTML (Thymeleaf Templates) và tài nguyên tĩnh (CSS, JS, Hình ảnh).

```mermaid
graph TD
    Resources[src/main/resources] --> AppProps[Cấu hình Properties<br>application.properties, dev, local, prod]
    Resources --> DB[db/migration<br>V1 đến V21 Flyway SQL Scripts]
    Resources --> Templates[templates/<br>Thymeleaf HTML Views]
    Resources --> Static[static/<br>css, js, images]
    
    Templates --> AdminT[admin/: Quản trị viên]
    Templates --> AuthT[auth/: Đăng nhập, Đăng ký, OTP]
    Templates --> CourseT[courses/: Khóa học & Phòng học]
    Templates --> DocT[documents/: Nộp & Quản lý tài liệu]
    Templates --> PublicT[public/: Trang chủ & Kho học liệu]
    Templates --> FragT[fragments/: Header, Footer, AI Chatbot]
```

#### 1. Các File Cấu hình Môi trường (`application*.properties`)
- `application.properties`: Cấu hình nền tảng chung: Cổng chạy (`server.port=8080`), cấu hình Cookie Session, đường dẫn lưu file uploads, cấu hình gửi email SMTP Gmail, kích thước upload tệp (200MB), cấu hình Flyway migration và Actuator metrics.
- `application-local.properties`: Cấu hình chạy thử nghiệm trên máy cục bộ của lập trình viên (sử dụng H2 in-memory hoặc MySQL local, bật log SQL chi tiết).
- `application-dev.properties`: Cấu hình môi trường phát triển (Development).
- `application-prod.properties`: Cấu hình môi trường Production khắt khe: Bắt buộc HTTPS/Secure Cookies, tối ưu Connection Pool HikariCP, ẩn chi tiết lỗi hệ thống, bật rate-limiting nghiêm ngặt.
- `populate_web_course.sql`: Script nạp nhanh dữ liệu các khóa học lập trình Web chất lượng cao.

#### 2. Thư mục Cơ sở dữ liệu (`db/migration`) - 21 Scripts Flyway
Hệ thống sử dụng **Flyway** để quản lý tiến trình nâng cấp cấu trúc cơ sở dữ liệu có phiên bản, từ `V1` đến `V21`:
- `V1__initial_schema.sql`: Khởi tạo bảng người dùng, vai trò, danh mục, khoa và bộ môn.
- `V2__academic_repository_features.sql`: Khởi tạo cấu trúc tài liệu, phiên bản tài liệu và bộ sưu tập.
- `V3__password_reset_requests.sql` đến `V5__login_attempt_lock.sql`: Thêm bảng quên mật khẩu, hồ sơ cá nhân và khóa tài khoản khi đăng nhập sai nhiều lần.
- `V6__notification_history.sql` & `V7__admin_notifications.sql`: Thêm bảng thông báo người dùng và thông báo quản trị.
- `V8__document_reviews_and_reports.sql` & `V9__system_audit_logs.sql`: Thêm bảng kiểm duyệt tài liệu, báo cáo sai phạm và nhật ký kiểm toán hệ thống.
- `V10` đến `V15`: Chuẩn hóa cột kiểm duyệt, bảng token OTP, phân quyền nộp bài và đồng bộ danh mục.
- `V16__document_chunks_and_embeddings.sql` đến `V18__enhanced_document_chunk_metadata.sql`: **Xây dựng cấu trúc dữ liệu cho RAG**: Bảng `document_chunks` lưu nội dung đoạn văn, số trang, vector embedding và siêu dữ liệu trích dẫn.
- `V19__chat_message_feedback.sql` & `V20__add_chat_session_history.sql`: Bảng lưu lịch sử phiên trò chuyện AI và phản hồi chất lượng của người dùng.
- `V21__create_course_system.sql`: **Toàn bộ hệ thống LMS**: Bảng `courses`, `course_modules`, `course_lessons`, `course_enrollments`, `lesson_progress`, `course_reviews`...

#### 3. Thư mục Giao diện Server (`templates/`) - 51 Files Thymeleaf
- `admin/`: Các màn hình quản trị (Dashboard thống kê, quản lý người dùng, quản trị khóa học, quản lý danh mục, cơ cấu trường học, kiểm toán hệ thống).
- `auth/`: Màn hình Đăng nhập (`login.html`), Đăng ký (`register.html`), Xác thực OTP (`verify-register.html`, `verify-reset.html`), Quên mật khẩu (`forgot-password.html`), Đặt lại mật khẩu (`reset-password.html`), Từ chối truy cập (`access-denied.html`).
- `courses/`: Danh mục khóa học (`index.html`), Chi tiết khóa học (`detail.html`), Khóa học của tôi (`my-courses.html`) và **Phòng học trực tuyến đa năng** (`learn.html`).
- `documents/`: Form upload/sửa tài liệu (`form.html`), Chi tiết tài liệu nộp (`detail.html`), Quản lý tài liệu đã nộp của tôi (`my-documents.html`).
- `public/`: Trang chủ giao diện hiện đại (`home.html`), Kho tài liệu học thuật (`repository.html`), Chi tiết tài liệu cho người đọc (`document-detail.html`).
- `reviews/` & `moderation/`: Giao diện danh sách chờ kiểm duyệt (`pending.html`), Màn hình chấm điểm tài liệu (`detail.html`), Danh sách báo cáo vi phạm (`reports.html`).
- `library/`: Thư viện cá nhân của người dùng (Tài liệu yêu thích, Bộ sưu tập cá nhân, Lịch sử đọc/tải, Đánh giá của tôi).
- `profile/`: Giao diện quản lý hồ sơ cá nhân (`index.html`).
- `notifications/`: Trung tâm thông báo (`index.html`, `detail.html`).
- `submitter-request/`: Biểu mẫu đăng ký quyền nộp học liệu.
- `fragments/`: Các khối thành phần tái sử dụng (`header.html`, `footer.html`, `sidebar.html`, `ui.html` và cửa sổ chat trợ lý AI `document-assistant.html`).
- `error/`: Các trang mã lỗi HTTP chuẩn hóa (`400.html`, `403.html`, `404.html`, `413.html`, `500.html`).

#### 4. Thư mục Tài nguyên tĩnh (`static/`)
- `css/` (28 files): Hệ thống thiết kế UI hiện đại, chuẩn hóa biến CSS, Dark/Light Mode, responsive, hiệu ứng chuyển động mượt mà (bao gồm `foundation.css`, `ui-system.css`, `document-assistant.css`, `courses.css`, `home.css`...).
- `js/` (16 modules): Mã JavaScript dạng module (ES6) phía Client:
  - `document-assistant.js`: Điều khiển toàn bộ logic cửa sổ chat AI, gọi API hỏi đáp, render tin nhắn, bôi màu trích dẫn và liên kết trực tiếp với trình xem PDF.
  - `realtime.js` & `realtime-regions.js`: Quản lý kết nối SSE, tự động kết nối lại khi mất mạng và cập nhật giao diện mà không cần reload trang.
  - `auth.js`, `forms.js`, `catalog.js`, `document-submission.js`, `review-queue.js`: Xử lý tương tác form, validate client-side và filter dữ liệu.
- `images/`: Avatar mặc định, logo và hình minh họa đồ họa Bento UI.

---

## 3. CÁC LUỒNG HOẠT ĐỘNG CHÍNH (END-TO-END WORKFLOWS)

---

### 3.1. Luồng Xác thực & Bảo mật Phiên

```mermaid
sequenceDiagram
    autonumber
    actor User as Người dùng
    participant AC as AuthController
    participant OS as OtpService
    participant ES as EmailService
    participant US as UserService
    participant SC as Spring Security

    User->>AC: 1. Điền Form Đăng ký (RegisterForm)
    AC->>US: 2. Kiểm tra tính hợp lệ & email trùng
    AC->>OS: 3. Sinh mã OTP 6 chữ số
    OS->>ES: 4. Gửi email chứa mã OTP đến người dùng
    AC-->>User: 5. Hiển thị trang nhập OTP (verify-register.html)
    User->>AC: 6. Nhập mã OTP
    AC->>OS: 7. Xác minh mã OTP hợp lệ
    AC->>US: 8. Kích hoạt tài khoản và lưu vào CSDL
    AC-->>User: 9. Chuyển hướng tới trang Đăng nhập thành công
    User->>SC: 10. Đăng nhập với Email & Password
    SC->>SC: 11. CustomUserDetailsService xác thực & BCrypt check
    SC-->>User: 12. Cấp Cookie Session an toàn (HttpOnly)
```

- **Đăng nhập thất bại**: Nếu người dùng nhập sai quá 5 lần, `LoginAttemptService` sẽ tạm thời khóa IP/Tài khoản trong 15 phút.
- **Kiểm tra phiên trực tiếp**: Trong mỗi yêu cầu tiếp theo, `AccountSessionFilter` kiểm tra xem tài khoản có bị admin khóa hay không, đảm bảo việc thu hồi quyền diễn ra ngay lập tức.

---

### 3.2. Luồng Nộp & Phê duyệt Tài liệu

```mermaid
sequenceDiagram
    autonumber
    actor Submitter as Người nộp (SUBMITTER)
    participant DC as DocumentController
    participant FV as FileValidationUtil
    participant FS as FileStorageService
    participant DS as DocumentService
    actor Reviewer as Kiểm duyệt viên (REVIEWER)
    participant RC as ReviewController
    participant RS as ReviewService
    participant DIS as DocumentIndexingService

    Submitter->>DC: 1. Upload tài liệu (DocumentForm + File PDF)
    DC->>FV: 2. Quét đuôi file, MIME type & Magic Bytes
    DC->>FS: 3. Lưu file vật lý vào thư mục uploads/
    DC->>DS: 4. Tạo bản ghi Document & DocumentVersion (Status: PENDING)
    DS-->>Reviewer: 5. Thông báo có tài liệu mới trong hàng đợi duyệt
    Reviewer->>RC: 6. Xem chi tiết & chấm điểm chất lượng (ReviewForm)
    Reviewer->>RC: 7. Chọn hành động APPROVE (Duyệt)
    RC->>RS: 8. Cập nhật Document sang APPROVED
    RS->>DIS: 9. Kích hoạt tiến trình lập chỉ mục AI RAG (Background)
    RS-->>Submitter: 10. Gửi thông báo & Email: Tài liệu của bạn đã được xuất bản
```

---

### 3.3. Pipeline Trợ lý AI RAG

```mermaid
sequenceDiagram
    autonumber
    actor Student as Học viên
    participant AC as DocumentAssistantController
    participant RL as RateLimiter
    participant DAS as DocumentAssistantService
    participant RS as RetrievalService
    participant CB as ContextBuilder
    participant TE as ToolExecutorService
    participant OA as OpenAIService

    Student->>AC: 1. Đặt câu hỏi trong cửa sổ Chat (DocumentAssistantQuery)
    AC->>RL: 2. Kiểm tra giới hạn tần suất (Rate Limit)
    AC->>DAS: 3. Tiếp nhận câu hỏi và phạm vi (Scope)
    DAS->>RS: 4. Tìm kiếm ngữ cảnh: Tính vector câu hỏi & Cosine Similarity trong DocumentChunk
    RS-->>DAS: 5. Trả về Top K đoạn trích dẫn phù hợp nhất kèm số trang
    DAS->>CB: 6. Xây dựng System Prompt kết hợp dữ liệu trích dẫn
    alt Câu hỏi cần dữ liệu ngoại vi (Thời tiết, thời gian)
        DAS->>TE: 7. Kích hoạt Tool Calling (OpenAI Function Calling)
        TE-->>DAS: 8. Trả kết quả công cụ
    end
    DAS->>OA: 9. Gửi Prompt đến OpenAI API (Model: gpt-4o-mini)
    OA-->>DAS: 10. Trả về câu trả lời hoàn chỉnh
    DAS-->>AC: 11. Đóng gói kết quả kèm thông tin số trang & tọa độ PDF
    AC-->>Student: 12. Hiển thị câu trả lời + Bấm vào trích dẫn sẽ nhảy tới trang PDF & tô sáng văn bản
```

---

### 3.4. Luồng Học tập Khóa học LMS

```mermaid
sequenceDiagram
    autonumber
    actor Learner as Học viên
    participant CC as CourseController
    participant CLC as CourseLearningController
    participant CES as CourseEnrollmentService
    participant CPS as CourseProgressService
    participant CAC as CourseApiController

    Learner->>CC: 1. Xem trang chi tiết khóa học (courses/detail.html)
    Learner->>CAC: 2. Bấm "Ghi danh học ngay" (POST /api/courses/{slug}/enroll)
    CAC->>CES: 3. Tạo bản ghi CourseEnrollment (Status: ACTIVE)
    CAC-->>Learner: 4. Điều hướng vào phòng học trực tuyến (courses/learn.html)
    Learner->>CLC: 5. Chọn bài học (Video bài giảng + Giáo trình PDF đính kèm)
    Learner->>CAC: 6. Bấm "Đánh dấu đã hoàn thành bài học"
    CAC->>CPS: 7. Cập nhật LessonProgress (Status: COMPLETED)
    CPS->>CPS: 8. Tính lại tỷ lệ % hoàn thành toàn khóa học
    CPS-->>Learner: 9. Cập nhật thanh tiến độ trực quan trên giao diện
```

---

### 3.5. Luồng Cập nhật Realtime qua SSE

```mermaid
sequenceDiagram
    autonumber
    actor Browser as Trình duyệt (realtime.js)
    participant RC as RealtimeController
    participant RS as RealtimeService
    participant DB as Database / ChangeTracker

    Browser->>RC: 1. Mở kết nối EventSource (/events/subscribe)
    RC->>RS: 2. Tạo đối tượng SseEmitter & lưu vào danh sách Active Connections
    RS-->>Browser: 3. Gửi Snapshot dữ liệu hiện tại ngay lập tức (RealtimeSnapshot)
    loop Lắng nghe sự kiện
        DB->>RS: 4. Phát hiện sự kiện (Có thông báo mới / Tài liệu được duyệt)
        RS->>Browser: 5. Đẩy sự kiện SSE (Event: NOTIFICATION_UPDATE / REGION_REFRESH)
        Browser->>Browser: 6. realtime-regions.js cập nhật trực tiếp khối HTML tương ứng (không cần tải lại trang)
    end
```

---

## 4. BẢNG TỔNG HỢP ÁNH XẠ NGUỒN (CODE MAP SUMMARY)

| Gói / Thư mục | Số File | Vai trò kiến trúc | Tương tác chính |
| :--- | :---: | :--- | :--- |
| **`config`** | 11 | Cấu hình hạ tầng, SecurityFilter, nạp dữ liệu Seed | Spring Boot Core, Security, CSDL |
| **`controller`** | 29 | Xử lý Request/Response, MVC Views & REST API | Client <-> Service, DTO, View Model |
| **`dto`** | 52 | Hợp đồng dữ liệu (Contracts), Validation, Payloads | Controller, Service, UI Forms |
| **`entity`** | 34 | Mô hình dữ liệu quan hệ ORM | Repository, CSDL MySQL |
| **`enums`** | 26 | Kiểu hằng số an toàn (Roles, Statuses, Actions) | Toàn bộ các tầng trong hệ thống |
| **`exception`** | 4 | Xử lý lỗi tập trung, Custom Business Errors | Controller, Service -> Error Templates |
| **`observability`** | 2 | Giám sát chỉ số vận hành & MDC Request Tracing | Servlet Filters, Micrometer, Prometheus |
| **`repository`** | 35 | Thao tác và truy vấn CSDL MySQL | Entity, Service |
| **`security`** | 8 | Xác thực Spring Security, Rate Limit, Brute-force | Filter, UserDetailsService, AuditLog |
| **`service`** | 81 | Logic nghiệp vụ cốt lõi, RAG AI, File Storage | Repository, OpenAI, Local Storage, Mail |
| **`util`** | 3 | Tiện ích kiểm tra an toàn file, chuẩn hóa văn bản | Service, Controller |
| **`resources`** | 76+ | Cấu hình properties, Flyway SQL, Thymeleaf, Assets | Spring Environment, Browser Client |

---
> **Tài liệu được biên soạn tự động và đồng bộ trực tiếp từ cấu trúc mã nguồn thực tế của dự án EduRepo.**
