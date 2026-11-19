# Bản đồ kiến trúc EduRepo

Kiểm tra ngày 2026-11-06 trên working tree hiện tại. Bản đồ này dựa trên mã nguồn, migration, test Spring context và Graphify 0.9.103. Graph là chỉ mục để tìm vị trí; mã nguồn hiện tại quyết định hành vi thực tế.

## Nền tảng và tầng xử lý

Java 25, Spring Boot 3.5.16, Spring MVC, Security, Data JPA/Hibernate, Thymeleaf, MySQL/Flyway, CSS và JavaScript truyền thống. Test dùng JUnit/Spring Boot Test và H2; một bài kiểm tra MySQL dùng Testcontainers. Không có `package.json` hay ứng dụng frontend bundler.

```text
Trình duyệt / HTTP
  → SecurityFilterChain + AccountSessionFilter
  → Controller MVC/REST/SSE
  → Service nghiệp vụ
  → Spring Data Repository → Entity → MySQL
  → FileStorageService → uploads (tài liệu); AvatarStorageService → avatar
```

Các controller trả Thymeleaf view, JSON API hoặc tài nguyên tải về. `GlobalExceptionHandler` ánh xạ ngoại lệ sang trang lỗi 400/403/404/413/500. `AuditLogService` ghi vết một số thao tác và `RealtimeController` cung cấp SSE. Bộ lọc bảo mật dùng phiên đăng nhập, BCrypt, kiểm tra trạng thái tài khoản mỗi request và quy tắc quyền theo URL.

## Phân hệ hiện diện

| Phân hệ | Điểm vào chính | Dữ liệu và phụ thuộc chính |
|---|---|---|
| Xác thực, tài khoản, OTP | `AuthController`, `ProfileController` | `UserService`, `OtpService`, `UserRepository`, mail |
| Học liệu, duyệt và phản hồi | `DocumentController`, `ReviewController`, `ModerationController`, `DocumentFeedbackController` | `DocumentService`, `ReviewService`, repository tài liệu/phiên bản/đánh giá, kho file |
| Kho công khai và thư viện cá nhân | `HomeController`, `LibraryController`, `DownloadController` | tìm kiếm có phân trang, bookmark/collection, lịch sử xem/tải |
| Khóa học và tiến độ | `CourseController`, `CourseLearningController`, `CourseApiController`, `admin/CourseAdminController` | course/module/lesson/enrollment/progress/review repositories |
| Thông báo và realtime | `NotificationController`, `RealtimeController` | notification repository, snapshot/change tracker, SSE |
| Quản trị và giám sát | các controller trong `controller/admin`, actuator | user/category/organization/audit/seed service |

## Luồng quan trọng đã đối chiếu

1. Upload: `POST /documents` → `DocumentController.create` xác thực form và tham chiếu danh mục/khoa → `FileStorageService.store` xác minh loại và nội dung tệp, tạo tên nội bộ và ghi file → `DocumentService.saveDraft` hoặc `submitNew` ghi metadata/phiên bản. Controller cố xóa file mới nếu ghi DB thất bại.
2. Xem/tải: `GET /view/{id}` và `/download/{id}` → `DownloadController` đọc `Document` → kiểm tra `PUBLISHED` → `FileStorageService.load` → response inline/attachment. Đường dẫn tải phiên bản của tác giả kiểm tra chủ sở hữu hoặc ADMIN; đường dẫn kiểm duyệt phụ thuộc quy tắc `/reviews/**`.
3. Khóa học: `/courses/{slug}` hoặc `/courses/{id}/learn` → controller → service khóa học/tiến độ → repository của course, module, lesson, enrollment, progress. API ghi tiến độ/đánh giá nằm dưới `/api/**`.
4. Đăng nhập: Spring Security form login → custom user details và success/failure handler → cookie session; `AccountSessionFilter` kiểm tra lại trạng thái tài khoản.
5. CSDL: các migration hiện có V1–V15, V21–V22. `spring.jpa.hibernate.ddl-auto=validate`; `spring.flyway.ignore-migration-patterns=*:missing` đang bỏ qua các migration đã áp dụng nhưng không còn tệp trong working tree.

## Giới hạn

Graphify đã index mã Java, JavaScript và phần lớn SQL. Nó không phân tích đầy đủ CSS, Thymeleaf, cấu hình runtime, reflection của Spring hay truy vấn SQL thực tế. Hai template xác thực bị Graphify loại do bộ lọc nhạy cảm; kiểm tra thủ công khi sửa chúng. Không chạy profiling, benchmark hoặc thử khởi động với MySQL production.
