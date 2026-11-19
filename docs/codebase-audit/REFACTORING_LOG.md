# Nhật ký refactor của đợt audit 2026-11-06

Trước khi sửa, `main` đã có nhiều file sửa/xóa chưa commit từ công việc gỡ các tính năng cũ và các tài liệu/scripts khác. Audit không khôi phục, ghi đè hoặc xóa chúng. Không tạo branch vì các thay đổi sẵn có chưa được tách thành commit; toàn bộ phần audit mới có thể xem bằng Git diff và các file untracked.

| Nhóm | Thay đổi có kiểm chứng | Tác động | Kiểm chứng |
|---|---|---|---|
| Công cụ cục bộ | Cài Graphify 0.9.103 trong `tools/uv-local/`, đăng ký Codex trong `.codex/` và `AGENTS.md`; tạo `graphify-out/` | Chỉ thêm artifact/phân tích; không gửi mã nguồn ra dịch vụ index | CLI version, graph query và graph update chạy được; 3444 node/12841 edge sau update |
| Phân tích tĩnh | Cố định `maven-pmd-plugin` 3.28.0 trong `pom.xml` | Thêm goal PMD/CPD có thể tái chạy; không bật quality gate | `mvn pmd:pmd`, `mvn ...:cpd` chạy thành công |
| Import dư | Bỏ 7 import PMD xác nhận ở `DownloadController`, `CourseLearningObjectiveRepository`, `CourseServiceImpl`, `SampleDataServiceImpl` | Không đổi runtime | PMD cảnh báo `UnnecessaryImport`: 7 → 0; full test pass |
| Biến không dùng | `ReviewController.review` vẫn gọi `findReviewableDocument(id)` nhưng không giữ biến không dùng | Giữ kiểm tra trạng thái và 404 | Full test pass; PMD `UnusedLocalVariable`: 1 → 0 |
| So sánh null | `CourseServiceImpl.generateUniqueSlug` gọi `equals` trên `excludeCourseId` đã kiểm tra non-null | Tránh phụ thuộc vào `existing.id` luôn khác null | 31 targeted tests pass; PMD `UnusedNullCheckInEquals`: 1 → 0 |
| Mô tả đã cũ | Cập nhật comment trong `DownloadController` và `SecurityConfig` | Không đổi API hay quyền | Diff và compile/test |

PMD trước: 37 finding; sau: 28. Đây là số cảnh báo theo ruleset mặc định, không phải thước đo độ an toàn toàn hệ thống. Không sửa 5 cảnh báo `UselessPureMethodCall` vì `.size()` trên JPA collection có tác dụng khởi tạo lazy load. Không refactor 5 đoạn CPD chỉ vì giống cú pháp giữa DTO và entity.

Rollback riêng phần code của đợt audit: xem `git diff` cho các file nêu trên và hoàn tác đúng hunk audit; giữ nguyên hunk của công việc trước. Các artifact mới `docs/codebase-audit/`, `AGENTS.md`, `graphify-out/` có thể gỡ riêng nếu không cần. Không dùng `git reset --hard` trong worktree này.
