# EduRepo · QA_VERIFY_maintenance · 18/12/2026

**PARTIALLY_COMPLETED** — Đóng gói thành công. Chưa xác minh trình duyệt và môi trường thật. Phạm vi hồi quy chọn lọc. Không kết luận toàn bộ website an toàn.

## Lỗi và bằng chứng

Dòng theo mã sau sửa. Các lỗi Java 1–5 đều thất bại trước sửa rồi qua với cùng assertion. Nhóm sửa nhỏ SAFE_TO_OPTIMIZE. Phần chưa kiểm chứng REQUIRES_VERIFICATION.

| Lỗi và tác động | Mức độ | Nguyên nhân và file:dòng | Cách sửa | Bằng chứng | Trạng thái |
|---|---|---|---|---|---|
| 1. Trả sai tệp nếu thiếu bản cấu hình nhưng trùng tên ở thư mục làm việc | Cao | FileStorageServiceImpl.java:211 từng thử thêm uploads | Chỉ đọc trong app.upload.dir. Bản thiếu trả lỗi không tìm thấy | FileStorageServiceTest:48, missingFileCannotFallBackToAnotherStorageRoot, hai thư mục giả lập | PASS |
| 2. Xóa nhầm thư mục rỗng khi metadata trỏ sai | Trung bình | FileStorageServiceImpl.java:257–265 gọi deleteIfExists cả với thư mục | Chỉ xóa tệp thường, thiếu tệp vẫn idempotent | FileStorageServiceTest:56, deleteCannotRemoveDirectory | PASS |
| 3. Có thể đọc tệp đang ghi nếu biết tên staging và gọi service | Trung bình | FileStorageServiceImpl.java:211,228,271 chỉ kiểm tra đọc được | Chặn staging và liên kết tượng trưng ở lần kiểm tra tệp khi đọc, băm và xóa | FileStorageServiceTest:65, stagingFilesCannotBeServed | PASS với staging. Chưa test symlink hoặc thay đổi đồng thời trên đĩa |
| 4. Xem bản cũ khi thay tệp cùng cỡ, cùng mốc thời gian hoặc thiếu mốc | Trung bình | DownloadController.java:350–353 ETag thiếu định danh bản lưu | Thêm UUID dẫn xuất từ tên lưu, giữ Range và 304 của cùng bản | DownloadRangeStreamingTest:44, trước 304 sau 200 | PASS với tệp mới có tên lưu mới |
| 5. Log cache có thể chứa dữ liệu từ ngoại lệ DB hoặc embedding | Cao | AiResponseCacheService.java:227–938 chuyển getMessage vào log và metrics | Dùng tên lớp ngoại lệ tại 17 vị trí | AiResponseCacheAndSemanticTest:316–337 thu log, hai thông báo giả xuất hiện trước sửa, không còn sau sửa | PASS đường lỗi giả lập |
| 6. Mất từ đang nhập khi API từ chối hoặc phản hồi cũ về trễ | Trung bình | admin-moderation.js:483–564 bỏ qua kết quả ghi | Kiểm tra HTTP, chuyển hướng và JSON ok cho 5 thao tác. Chỉ xóa khi giá trị vẫn khớp. Hiện trạng thái lỗi | moderation.mjs, HTTP 400 từng xóa QA_VERIFY_word. Kiểm tra thêm redirect, lỗi mạng, ok=false, thành công, gõ tiếp | PASS Node, chưa kiểm tra DOM thật |
| 7. Test MCP phụ thuộc web sau khi tài liệu chuyển thành nháp | Trung bình | AssistantMcpIntegrationTest.java:239, LocalAcademicWebSearchService.java:159 và GlobalChatService.java:1414–1426 | src/test/resources/application.properties:8–9 tắt web học thuật mặc định giống application-test.properties:25, chỉ trong test | Bản trước sửa và lần mở rộng đầu đều nhận ANSWER từ LOCAL_ACADEMIC_WEB_FALLBACK thay vì NO_EVIDENCE. Sau cô lập 17/17 MCP qua | PASS test kho nội bộ. Web production giữ nguyên, không có bằng chứng trả nội dung nháp |

## Tệp

Bốn tệp runtime nằm dưới src/main/java/com/hieu/edurepo/{service/impl/FileStorageServiceImpl.java,controller/DownloadController.java,assistant/cache/AiResponseCacheService.java} và src/main/resources/static/js/modules/admin-moderation.js. Ba test Java dưới src/test/java/com/hieu/edurepo/{service/FileStorageServiceTest.java,controller/DownloadRangeStreamingTest.java,assistant/cache/AiResponseCacheAndSemanticTest.java}. Mục đích từng tệp ở bảng trên. Tệp thứ tám chỉ cấu hình test. Không đổi dependency, migration, cấu hình bảo mật production, model, timeout, retry hay ngân sách. Không sửa 17 tệp đang thay đổi. Thư mục báo cáo chứa test Node, mốc Git, tổng hợp Maven và báo cáo này.

Lưu ý triển khai. Những tệp chỉ có ở uploads bên ngoài app.upload.dir sẽ không còn được phục vụ. Cần đối chiếu kho cấu hình trước triển khai. Không tự di chuyển dữ liệu. Khi cần hoàn tác, tách riêng các hunk của 8 tệp trên, giữ các sửa đổi khác và dùng bản build đã xác minh trước đó.

## Lệnh và số liệu

Windows, Java 25.0.4, Maven Wrapper, Spring Boot 4.1.2. Thời gian tường theo bộ đếm tiến trình, đơn vị giây. Không cộng các lần chạy lặp. Dùng MAVEN_USER_HOME=C:\Users\thesh\.m2 và tiền tố .\mvnw.cmd -o "-Dmaven.repo.local=C:\Users\thesh\.m2\repository". Thay A/B/C bằng danh sách dưới đây trong tham số "-Dtest=...".

- A = FileStorageServiceTest,DownloadControllerTest,DownloadRangeStreamingTest
- B = FileStorageServiceTest,DownloadControllerTest,DownloadRangeStreamingTest,AiResponseCacheAndSemanticTest#gracefulDegradationWhenEmbeddingOrDbFails
- C = FileStorageServiceTest,DownloadControllerTest,DownloadRangeStreamingTest,AiResponseCacheAndSemanticTest,AssistantRoleAuthorizationTest,AssistantMcpIntegrationTest,SessionReferenceDatabaseTest,SessionReferenceRegressionTest,ConversationContextAtomicityTest,GlobalChatSessionDocumentContextTest,DocumentReferenceRulesTest,PrivateChatServiceTest,AssistantToolAndBudgetTest,AiOrchestrationAndCostV2Test,DownloadCheckAndToastIntegrationTest,UserModulePagesIntegrationTest,AdminDashboardIntegrationTest,LoginAttemptIntegrationTest,ExploreDiscoveryIntegrationTest,ContentModerationUpgradeTest,ContentModerationAndAntiSpamTest,SmartDocumentUploadV3Test,ProductionHardeningSecurityTest,OpenAiChatProviderTest

| Tham số sau tiền tố hoặc lệnh | Giây | Pass / fail / error / skip |
|---|---:|---|
| compile "-Dtest=A" test, baseline | 26.18 | 14 / 0 / 0 / 0 |
| "-Dtest=A" test sau thêm test, javac fork thiếu lớp dự án | 33.35 | testCompile lỗi, chưa chạy |
| "-Dmaven.compiler.fork=false" "-Dtest=A" test | 20.10 | compiler lỗi đường dẫn Hibernate JAR, chưa chạy |
| "-Dtest=B" test bằng tài khoản chủ dự án, trước sửa | 32.49 | 14 / 5 / 0 / 0 |
| "-Dtest=B" test sau sửa | 26.01 | 19 / 0 / 0 / 0 |
| "-Dtest=C" package lần đầu | 89.53 | 150 / 1 / 0 / 0 |
| "-Dtest=AssistantMcpIntegrationTest#embeddedServerAnswerCitesPublishedEvidenceAndRequiresIt" test trên bản sao trước sửa | 66.97 | 0 / 1 / 0 / 0 |
| "-Dtest=C" package cuối | 81.02 | 151 / 0 / 0 / 0 |
| node --test --test-concurrency=2 "src/test/js/*.test.mjs" | 5.38 | 202 / 0 / 0 / 0 |
| node reports/QA_VERIFY_maintenance/moderation.mjs | 0.38 | 6 tình huống qua, trước sửa lỗi ngay tình huống đầu |

Xem java-results.txt theo từng lớp. Unit gồm lưu trữ, HTTP Range gọi controller trực tiếp, tham chiếu và chi phí. SessionReferenceDatabaseTest dùng H2/JPA. AssistantMcpIntegrationTest và DownloadCheckAndToastIntegrationTest dùng MockMvc. Các nhóm khác gồm login, khám phá, trang cá nhân, quản trị, phân quyền và upload. Không chạy toàn bộ Maven suite. Không gọi hàng loạt AI trả phí.

JAR target/EduRepo-1.0-SNAPSHOT.jar SHA-256 928C4A18B5EDBE3FD2F6B9A08078AA18AEBA8830216AF46A73ACF503F6914DAF.

## HTTP và trình duyệt

netstat -ano không có listener 8080. Chạy java.exe @java.args trong target/QA_VERIFY_live_27576 với classpath Surefire gồm target/test-classes và target/classes, EduRepoApplication, Tomcat 127.0.0.1:18087 PID 14968, H2 mem QA_VERIFY_live, khóa tạo tài khoản mẫu bằng email rỗng, worker/embedding tắt, thư mục QA_VERIFY_storage riêng. Giới hạn 240 giây. Đây là lớp sau sửa runtime trước lần đóng gói cuối, không phải JAR chạy trên 8080. Xác nhận PID rồi dùng curl.exe -s --max-time 6 -o NUL -w với từng URL.

| GET ẩn danh | HTTP |
|---|---|
| /, /login, /repository | 200 HTML |
| /api/search/suggestions?q=QA_VERIFY_none | 200 JSON |
| /admin/moderation | 302 |
| /view/9999999 | 404 |

Không xác nhận nội dung JSON chỉ bằng mã HTTP. Server thử đã dừng. Không tạo tài khoản thật, không ghi vào uploads hay DB thật, không có ID bản ghi live cần dọn. Còn kết quả test cục bộ trong target, log tạm QA_VERIFY và bản sao tệp graph cấp gốc trong thư mục tạm. Bản sao QA_VERIFY_baseline_19492 đã dọn. Trình duyệt BLOCKED do browser access host unavailable và phiên điều khiển Cốc Cốc hết hạn. NOT VERIFIED với F5, desktop/mobile, thao tác đăng nhập, thư viện, chatbot, quản trị thật, MySQL và AI live.

## Bảo toàn và giới hạn

Git dùng -c safe.directory=C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo cho từng lệnh. baseline.txt lưu branch --show-current, status --porcelain, diff --stat, diff --cached --stat, stash list và ls-files --others --exclude-standard. Nhánh main, 49 mục ban đầu, không staged hoặc stash. Git cảnh báo không đọc được .pytest_cache. So after.txt với baseline chỉ thêm 8 tệp tracked sửa. Kiểm lại diff --stat riêng 17 tệp ban đầu vẫn +673/-206, không mất mục cũ. git diff --check trả 0. Không commit hoặc push.

.\tools\uv-local\bin\graphify.exe query "DocumentDownloadController FileStorageService AssistantConversationService authorization" 6,15 giây, 53.874 node. update . TIMEOUT sau 120,13 giây ở 200/227 tệp AST, taskkill bị từ chối. Sau đó log ghi rebuild, query "isStoredFile FileStorageServiceImpl" trong 10,37 giây tìm đúng dòng 271 trên graph 93.279 node. Không có exit code thành công của update, không xác nhận toàn graph hoặc thay đổi test properties cuối. Công cụ cảnh báo thiếu extractor cho 1.642 tệp.

Không khẳng định toàn hệ thống sạch log. Còn các chỗ ghi thông báo ngoại lệ ngoài cache, gồm AutonomousNightAgentService.java:154–156,956 cần rà soát riêng. Chưa đánh giá hết N+1, tải đồng thời, quyền trên mọi API, lỗi JavaScript và luồng UI thật. Không thay đổi cơ chế fallback web production. Cần kiểm tra riêng hành vi này với yêu cầu chỉ dùng tài liệu nội bộ.
