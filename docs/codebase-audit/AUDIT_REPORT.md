# Báo cáo audit EduRepo

Thực hiện 2026-11-06 đến 2026-11-07 trên working tree tại `EduRepo`. Phạm vi là trạng thái hiện có sau công việc gỡ các tính năng cũ. Không xóa dữ liệu, bảng hay migration trong đợt audit này. Git ban đầu ở nhánh `main` với nhiều sửa/xóa chưa commit; không tạo commit hoặc PR và không đụng tới thay đổi ngoài phạm vi audit. Xem [bản đồ kiến trúc](ARCHITECTURE_MAP.md), [phụ thuộc](MODULE_DEPENDENCIES.md), [chỉ mục](CODEBASE_INDEX.md), [nhật ký sửa](REFACTORING_LOG.md).

## 1. Tổng quan hệ thống

- Stack xác minh qua `pom.xml`: Java 25, Spring Boot 3.5.16, Spring Security, Data JPA/Hibernate, Thymeleaf, Flyway/MySQL; JUnit/Spring Boot Test/H2 và Testcontainers trong test. Node.js 24.18.0 dùng để kiểm tra cú pháp JavaScript, không có `package.json`.
- Khảo sát 6 nhóm nghiệp vụ chính: xác thực/tài khoản, học liệu/duyệt, thư viện/tìm kiếm, khóa học, thông báo/realtime, quản trị/giám sát. Cấu trúc gồm 211 Java chính, 43 Java test, 30 entity, 30 repository, 17 migration, 50 template, 15 JS, 27 CSS. Spring test context báo 144 request mapping và 30 JPA repository.
- Đã kiểm tra luồng upload, xem/tải, review, khóa học, quyền URL/CSRF, cấu hình MySQL/Flyway và xử lý lỗi. Không chạy benchmark, profiling SQL, quét bảo mật chuyên sâu hoặc kiểm thử với MySQL thực vì Testcontainers không có Docker. Kiểm thử Spring/H2 không thay thế kiểm thử MySQL/Flyway production.
- Graphify index 290 file code trong lần quét đầy đủ đầu tiên; `target`, `.git`, `node_modules`, công cụ và cache được loại. Chế độ `--code-only` không đưa tài liệu/ảnh vào semantic extraction. CSS, một số tệp SQL không sinh symbol và hai trang xác thực bị bộ lọc nhạy cảm loại. Đây là giới hạn của graph, không phải file đã xóa.

## 2. Trạng thái công cụ

| Công cụ | Installed | Executed | Kết quả thực tế |
|---|---|---|---|
| Graphify | Có, CLI 0.9.103 cục bộ | Có | `extract --code-only`, `cluster-only --no-label`, `query`, `god-nodes`, `update .` thành công. Sau update: 3444 node, 12841 edge, 127 community; JSON/HTML/report có thật. |
| SonarQube | Không thấy server/scanner cục bộ | Không | Port 9000 không mở; không có token/server hoặc Quality Gate. Scanner Maven theo [tài liệu Sonar](https://docs.sonarsource.com/sonarqube-community-build/analyzing-source-code/scanners/sonarscanner-for-maven) cần server/token để xuất findings. Không kết luận Sonar PASS. |
| PMD | Có, Maven plugin 3.28.0 / PMD 7.17.0 | Có | PMD: 37 → 28 warning. CPD: 5 nhóm duplication. Plugin đã cố định phiên bản trong `pom.xml` theo [hướng dẫn PMD](https://pmd.github.io/pmd/pmd_userdocs_tools_maven.html); PMD 7.17 hỗ trợ Java 25 theo [bảng hỗ trợ](https://pmd.github.io/pmd/pmd_languages_java.html). |
| Knip | Không | Không | Không có npm package/workspace; JS được gọi từ Thymeleaf và import động. Knip cần khai báo entry point chính xác, nên không coi unreferenced file là dead code. Kiểm tra cú pháp 15/15 JS bằng Node và tra reference thủ công. [Tài liệu Knip](https://knip.dev/overview/getting-started). |
| CodeRabbit | Chưa xác minh quyền GitHub App | Không | Có Git remote, nhưng chưa kết nối/gửi mã ra dịch vụ ngoài và chưa tạo PR. Nếu được phép, cài [GitHub App](https://github.com/apps/coderabbitai) cho repo rồi review PR; [quy trình chính thức](https://docs.coderabbit.ai/getting-started/quickstart). |

Graphify được cài qua uv 0.13.7 tại `tools/uv-local/` (ignored bởi Git), SHA-256 của bản uv đã đối chiếu với digest bản phát hành. Gói Graphify `graphifyy[sql]` bổ sung parser SQL. Lệnh Graphify chạy cục bộ và không gọi mô hình/API. `AGENTS.md` và `.codex/skills/graphify/` đăng ký cách dùng cho Codex; `.codex/` đang bị `.gitignore` loại, nên nếu muốn chia sẻ cho đồng đội cần quyết định đưa skill này vào version control hoặc hướng dẫn cài lại.

## 3. Kết quả phân tích và tác động

| Mức / trạng thái | Vị trí, bằng chứng, độ tin cậy | Vị trí dùng và tác động | Xử lý / cách kiểm chứng |
|---|---|---|---|
| P2 đã sửa | `CourseServiceImpl.java:483`: PMD `UnusedNullCheckInEquals`; `existing.get().getId().equals(excludeCourseId)` phụ thuộc ID khác null. Cao. | Sinh slug khi tạo/sửa khóa học; chuyển vế `.equals` không đổi giá trị so sánh khi ID có giá trị. | Dùng `excludeCourseId.equals(existing.get().getId())` sau guard non-null; 31 targeted test pass, warning hết. |
| P3 đã sửa | `ReviewController.java:139`: PMD `UnusedLocalVariable`. Cao. | Lời gọi `findReviewableDocument` vẫn bắt lỗi trạng thái; bỏ hẳn call sẽ thay đổi hành vi. | Chỉ bỏ biến gán; giữ lời gọi. Full test pass, warning hết. |
| P3 đã sửa | 7 import ở `DownloadController`, `CourseLearningObjectiveRepository`, `CourseServiceImpl`, `SampleDataServiceImpl`: PMD `UnnecessaryImport`. Cao. | Không có reference trong các file tương ứng. | Bỏ import, giữ API và logic. Compile, test và PMD pass với rule này. |
| P1 nghi vấn | `SecurityConfig.java:110–111` miễn CSRF cho `/api/courses/**`, `/api/lessons/**`, `/api/reviews/**`, trong khi POST/DELETE dùng session. Đọc mã, tin cậy trung bình về rủi ro; chưa chứng minh exploit (cookie SameSite=Lax, yêu cầu JSON và quyền endpoint có thể giảm khả năng khai thác). | Thay đổi CSRF có thể làm hỏng client/API và test bảo mật. | Chưa sửa. Cần test request giả từ nguồn ngoài, kiểm tra client gửi token và xác định contract trước khi thu hẹp exemption. |
| P2 đã xác minh | `application.properties:22` dùng `spring.flyway.ignore-migration-patterns=*:missing`; tệp V16–V20 không có trong working tree hiện tại do công việc trước. Cao về cấu hình, tác động triển khai chưa kiểm chứng. | Startup DB đã có lịch sử migration và DB mới có đường đi khác; H2 test tắt Flyway nên không bao phủ. | Chưa sửa migration/dữ liệu theo yêu cầu. Kiểm tra bản sao MySQL có lịch sử V16–V20 và schema mới trước khi đổi chính sách Flyway. |
| P2 kiến trúc | `DocumentController.java` có khoảng 600 dòng, tự điều phối validation tham chiếu, lưu file, audit và cleanup; đối chiếu luồng tại `:179–253` và graph. Trung bình: đây là dấu hiệu nhiều trách nhiệm, chưa chứng minh bug. | Refactor tác động upload và rollback file/DB. | Chưa tách service trong audit này. Cần test upload/permission/transaction trước khi chia nhỏ. |
| False positive | PMD `UselessPureMethodCall` 5 vị trí ở `CourseCurriculumServiceImpl.java:45`, `CourseServiceImpl.java:206–209`. Cao. | `.size()` trên collection JPA kích hoạt lazy loading khi transaction còn mở. | Giữ nguyên; nếu thay bằng fetch join/entity graph phải đo query và test serialization. |
| Chưa kết luận | CPD có 5 nhóm tại form/entity và review/report; đây chủ yếu là getter/setter/metadata có hình dạng giống nhau. Trung bình. | Hợp nhất DTO/entity có nguy cơ trộn validation với persistence. | Không xóa hoặc gộp máy móc; xem `target/cpd.xml` để đánh giá từng đoạn. |

Không tìm thấy import cycle trong phạm vi graph; không thể kết luận không có dependency runtime vòng. Không có lỗ hổng đã khai thác được xác nhận từ lần review này. Tìm kiếm `innerHTML` cho thấy `home.js` escape phần chữ gợi ý và parser bài học escape HTML trước khi định dạng; đây không phải chứng nhận XSS cho toàn bộ giao diện. Không có số liệu query log/benchmark để kết luận N+1 hay cải thiện hiệu năng.

## 4. Các thay đổi đã thực hiện

Chi tiết từng nhóm, lý do, ảnh hưởng và test ở [REFACTORING_LOG.md](REFACTORING_LOG.md). Ngoài các sửa code nhỏ: thêm Graphify project artifacts, hướng dẫn Codex `AGENTS.md`, plugin PMD đã khóa phiên bản, bản đồ và báo cáo trong `docs/codebase-audit/`. Không đổi API contract, phân quyền, bảng dữ liệu hoặc migration trong đợt audit.

## 5. So sánh thực đo

| Thước đo | Trước sửa audit | Sau sửa audit | Giới hạn |
|---|---:|---:|---|
| PMD warning | 37 | 28 | Ruleset mặc định, không đại diện tổng lỗi |
| PMD unused import | 7 | 0 | Đo bằng `target/pmd.xml` |
| PMD unused local variable | 1 | 0 | Giữ lời gọi kiểm tra nghiệp vụ |
| PMD unused null check in equals | 1 | 0 | Đổi vế equals |
| CPD duplicate group | — | 5 | Chỉ chạy trên mã hiện tại; không có baseline CPD trước sửa |
| Test lần chạy đầy đủ | Chưa có baseline trong đợt audit | 191 tổng, 0 fail/error, 1 skip | 190 test thực chạy; skip MySQL/Testcontainers do thiếu Docker |
| Test mục tiêu sau thay đổi cuối | — | 31 pass, 0 skip | CourseSystem, DownloadController, BackendRegression |
| JavaScript syntax | — | 15/15 pass | `node --check`, không kiểm tra tương tác trong browser |

Lệnh `mvn test -q` và `mvn package -DskipTests -q` kết thúc mã 0. `git diff --check` kết thúc mã 0. Spring context/H2 và nhiều endpoint được test tích hợp; MySQL thật, Flyway, browser UI và Sonar Quality Gate chưa kiểm chứng.

## 6. Vấn đề chưa sửa

Ưu tiên tiếp theo: kiểm thử CSRF trên các API ghi dữ liệu và test MySQL/Flyway trên bản sao DB; rà soát README cũ; tách bớt trách nhiệm `DocumentController` sau khi bổ sung test phù hợp. 28 cảnh báo PMD còn lại chủ yếu là tên đầy đủ không cần thiết và dấu ngoặc thừa; 5 cảnh báo lazy collection nên giữ. Không xóa class/endpoint/template chỉ vì graph hoặc PMD chưa thấy reference.

SonarQube cần một server/token hoặc IDE analyzer được cấu hình; CodeRabbit cần quyền GitHub App và PR. Việc kết nối các dịch vụ này sẽ gửi mã nguồn tới bên ngoài, nên chưa thực hiện. Knip chỉ có ích nếu thiết lập entry point cho JS tải từ Thymeleaf; không cài máy móc vào project Maven hiện tại.

## 7. Trạng thái Knowledge Graph

- Artifact: `graphify-out/graph.json`, `graphify-out/graph.html`, `graphify-out/GRAPH_REPORT.md`.
- Cập nhật sau refactor lúc 2026-11-06 23:57 (Asia/Ho_Chi_Minh), Graphify 0.9.103. Graph update trả 3444 node, 12841 edge và 127 community; query sau update tìm thấy `ReviewController` và `findReviewableDocument`.
- Phạm vi: mã Java, JS và SQL được parser hỗ trợ; công cụ tự loại file nhạy cảm và bỏ qua docs/ảnh ở `--code-only`. CSS, template binding động, reflection/DI, SQL runtime và dữ liệu live không được thể hiện đầy đủ. Graph report có 0 token LLM cho lần quét code-only đầu; không đưa source ra dịch vụ Graphify hosted.
- Cập nhật lần sau từ project root: `tools/uv-local/bin/graphify.exe update .`, rồi đối chiếu source trước khi kết luận. Không cài Git hook tự động gây chậm workflow.

## 8. Kết luận

Project **build thành công** và **190 test thực chạy PASS** trong đợt kiểm thử đầy đủ; 1 test MySQL bị skip do thiếu Docker. Nhóm sửa code an toàn đã giảm 9 warning PMD, giữ nguyên lời gọi xác minh trạng thái review và không đổi hành vi dự kiến. Các nghi vấn về CSRF và triển khai Flyway chưa được xác nhận bằng môi trường tương ứng. Người dùng chỉ cần thực hiện thêm khi muốn kiểm chứng MySQL/Flyway hoặc cấp quyền tích hợp SonarQube/CodeRabbit; không có thao tác bắt buộc để dùng bản đồ Graphify cục bộ hiện tại.
