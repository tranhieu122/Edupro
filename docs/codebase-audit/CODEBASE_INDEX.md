# Chỉ mục mã nguồn

Đếm trực tiếp từ working tree ngày 2026-11-06: 211 tệp Java chính, 43 tệp Java test, 30 entity, 30 repository, 32 DTO, 17 migration, 50 template, 15 JavaScript và 27 CSS. Một số thư mục con nằm trong nhóm lớn hơn; không cộng các số đó để suy ra tổng file.

| Nhu cầu tìm hiểu | Vị trí bắt đầu |
|---|---|
| Quy tắc truy cập, phiên đăng nhập | `src/main/java/com/hieu/edurepo/config/SecurityConfig.java`, `security/` |
| API và trang | `src/main/java/com/hieu/edurepo/controller/` (17 controller chính và 9 admin) |
| Nghiệp vụ | `src/main/java/com/hieu/edurepo/service/` (interface và `impl/`) |
| Mô hình dữ liệu | `src/main/java/com/hieu/edurepo/entity/`, `repository/` |
| Schema | `src/main/resources/db/migration/`, `src/main/resources/application*.properties` |
| Giao diện | `src/main/resources/templates/`, `static/js/`, `static/css/` |
| Xử lý lỗi và kiểm toán | `exception/`, `service/impl/AuditLogServiceImpl.java`, `observability/` |
| Test | `src/test/java/`, `src/test/resources/application.properties` |

## Graphify cục bộ

- Chạy từ project root: `tools/uv-local/bin/graphify.exe query "DocumentService" --budget 500`.
- Quan hệ cụ thể: `.../graphify.exe explain "<node id>"`, `path "<A>" "<B>" --undirected`.
- Sau khi đổi mã: `tools/uv-local/bin/graphify.exe update .` rồi kiểm tra `graphify-out/GRAPH_REPORT.md` và mã nguồn thật.
- Graph mới nhất: `graphify-out/graph.json`, HTML tương tác: `graphify-out/graph.html`. CLI 0.9.103 được cài cục bộ tại `tools/uv-local/` (Git bỏ qua thư mục này).
- Phạm vi scan ban đầu: 290 tệp code; loại `target`, `.git`, `node_modules`, `tools`, `.codex`, `graphify-out`. Tài liệu và ảnh không dùng semantic extraction; hai template xác thực bị bộ lọc nhạy cảm loại. CSS và một số tệp không có parser hỗ trợ.

## Thứ tự tra cứu lần sau

Đọc `AGENTS.md` và chỉ mục này → truy vấn graph theo tên symbol → mở mã nguồn được chỉ ra → kiểm tra template, CSS, cấu hình và test liên quan → đánh giá tác động → sửa nhỏ → chạy test tương ứng → `graphify update .`. Graph có thể cũ nếu người dùng đổi file ngoài quy trình này.
