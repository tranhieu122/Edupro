# Phụ thuộc giữa các phân hệ

Đối chiếu Graphify `graphify-out/graph.json` với import, constructor injection, request mapping và mã service ngày 2026-11-06. Các mũi tên dưới đây mô tả luồng chính, không khẳng định mọi method đều có đường gọi tĩnh trong graph (Spring dùng annotation và reflection).

```mermaid
flowchart LR
  Browser --> Security[SecurityConfig và filter]
  Security --> Web[Controller MVC / API / SSE]
  Web --> Auth[Auth, OTP, User]
  Web --> Docs[Document, Review, Library]
  Web --> Courses[Course, Curriculum, Progress]
  Web --> Notify[Notification, Realtime]
  Web --> Admin[Admin, Audit]
  Auth --> Repo[Spring Data repositories]
  Docs --> Repo
  Courses --> Repo
  Notify --> Repo
  Admin --> Repo
  Repo --> MySQL[(MySQL / Flyway)]
  Docs --> Files[FileStorageService]
  Files --> Disk[(uploads)]
```

| Nguồn → đích | Bằng chứng và tác động thay đổi |
|---|---|
| `DocumentController` → `FileStorageService`, `DocumentService`, danh mục/khoa | `create` tại `DocumentController.java:179` lưu file rồi ghi metadata. Thay đổi thứ tự hoặc xử lý lỗi có nguy cơ tạo file rác hoặc mất metadata. |
| `DownloadController` → `DocumentService`, `FileStorageService` | `/view/{id}` tại `DownloadController.java:110` kiểm tra trạng thái xuất bản trước khi đọc file; đường dẫn phiên bản kiểm tra quyền chủ sở hữu. |
| `ReviewController` → `DocumentService`, `ReviewService`, `UserService` | `review` tại `ReviewController.java:134` kiểm tra trạng thái tài liệu, sau đó chuyển quyết định cho service. Bỏ lời gọi kiểm tra sẽ thay đổi nghiệp vụ. |
| `CourseApiController` → course/progress/enrollment/review service | Các API POST/DELETE dưới `/api/**`; việc sửa CSRF cần kiểm tra client và test bảo mật trước. |
| `SecurityConfig` → tất cả endpoint | `SecurityConfig.java:110` cấu hình CSRF; `:139–179` đặt thứ tự matcher và quyền truy cập. Thứ tự là một phần hành vi. |
| `FileStorageServiceImpl` → `FileValidationUtil`, disk | `store` ở `FileStorageServiceImpl.java:97`; `safeResolve` ở `:249`. Thay đổi cần test upload, path traversal và cleanup. |
| `CourseCurriculumServiceImpl`/`CourseServiceImpl` → JPA collections | Các lời gọi `.size()` PMD đánh dấu “pure” được dùng để khởi tạo lazy collection trong transaction, cần giữ nếu chưa đổi cách fetch. |

Graphify báo không có import cycle trong phạm vi nó index. Điều đó không loại trừ vòng phụ thuộc runtime qua Spring injection hoặc liên kết template/JavaScript; cần xác minh khi thay đổi các cạnh này.
