# Kết quả tích hợp Gemini — 10/11/2026

## Trạng thái

Đã triển khai module mới và chạy JAR trên http://localhost:8080 với profile dev/MySQL.
Chatbot: http://localhost:8080/assistant (cần đăng nhập).
**Đã cấu hình GEMINI_API_KEY trong .env (Git ignored), nhưng chưa nghiệm thu hỏi đáp Gemini thật do timeout.**
Google trả HTTP 200 khi liệt kê model và sử dụng model `gemini-3.8-flash`.
Đã đặt GEMINI_MODEL=gemini-3.8-flash trong .env và khởi động lại ứng dụng.
Test Lumen với model mới timeout ở cả 45 và 90 giây; kiểm tra tạo nội dung trực tiếp
bên ngoài Java cũng chưa nhận được phản hồi thành công. Chưa kết luận nguyên nhân gốc.
Không tăng timeout mặc định chỉ để làm test pass. Readiness localhost vẫn HTTP 200 / UP.
Không gọi mock là kết quả AI thực tế. Không commit hoặc push.

Công nghệ giữ nguyên: Spring Boot 4.1.2, Java 25, Spring Framework 7.0.10,
Spring Security 7.1.2, Hibernate 7.4.13, Tomcat 11.0.27.
Gemini REST trực tiếp, PDFBox 3.0.8 và POI OOXML 6.0.0.

## Kiểm tra đã thực hiện

| Lệnh / kiểm tra | Kết quả |
| --- | --- |
| mvnw.cmd clean test | BUILD SUCCESS; 194 test, 0 failures, 0 errors, 1 skipped (MySQL Testcontainers, thiếu Docker) |
| mvnw.cmd -Dtest=GeminiLiveAcceptanceTest test (opt-in đã bật) | FAIL: model 2.5 bị từ chối; đổi 3.8 thì PROVIDER_TIMEOUT cả 45s và override 90s; chưa có câu trả lời được nghiệm thu |
| mvnw.cmd package -DskipTests | BUILD SUCCESS; target/EduRepo-1.0-SNAPSHOT.jar |
| node --test src/test/js/assistant-markdown.test.mjs | 3/3 pass: HTML/script không thực thi, citation click đúng, bảng/list/code |
| node --check src/main/resources/static/js/assistant.js | Pass |
| Flyway trên MySQL 8.0 | Validate 26 migration; áp dụng V25 thành công; schema hiện tại 25 |
| JAR + profile dev | Started EduRepoApplication, Tomcat 8080; readiness HTTP 200 / UP |
| GET /assistant khi chưa đăng nhập | Chuyển đến /login |
| GET /js/assistant.js | HTTP 200 |
| Trang /assistant đã đăng nhập (MockMvc) | HTTP 200, template và script render đúng |
| Graphify update . | Thành công: 2.953 nodes, 10.852 edges, 110 communities |

Lần khởi động JAR đầu gặp cổng 8080 đã dùng. Xác minh bằng PID và user.dir rồi
dừng đúng hai bản EduRepo cũ (8080/8081), chạy lại bản mới thành công.
Đây là lỗi trùng tiến trình, không phải compile/migration/database.

Computer Use kết thúc do không xác định chắc chắn URL trình duyệt trên Windows.
Chưa xác minh trực quan desktop/mobile hoặc thao tác end-to-end bằng trình duyệt.
Không thay đổi cài đặt bảo mật để vượt giới hạn công cụ.

## Thay đổi chính

- Trang chatbot, danh sách/tìm/đổi tên/xóa hội thoại, chọn tài liệu, lịch sử phân trang,
  gửi/hỏi tiếp, sao chép, đánh giá, retry, panel nguồn. Nút mở tại header và chi tiết tài liệu.
- Đọc PDF theo trang thật, DOCX theo heading/đoạn/bảng; parser JVM riêng có giới hạn.
- Job index bền vững với lease/claim/retry; chỉ mục theo phiên bản, inverted keyword index.
- Gemini timeout, retry hữu hạn, giới hạn đồng thời và rate limit trong DB.
- Nguồn cấp bởi backend, kiểm tra citation, chặn truy cập chéo tài khoản/nguồn cũ.
- Giữ CSRF, trả ProblemDetail, không giữ DB transaction trong lúc gọi model.
- Không sửa chức năng tìm kiếm kho học liệu, phản hồi/báo cáo, lượt xem/tải.
- V25 tạo bảng mới; không xóa dữ liệu hoặc chỉnh migration lịch sử đã áp dụng.

## File đã sửa trong phần Gemini

- pom.xml
- .env.example
- src/main/resources/application.properties
- src/main/resources/application-dev.properties
- src/test/resources/application.properties
- src/main/java/com/hieu/edurepo/config/SecurityConfig.java
- src/main/java/com/hieu/edurepo/security/AccountSessionFilter.java
- src/main/java/com/hieu/edurepo/service/impl/ReviewServiceImpl.java
- src/main/resources/templates/fragments/header.html
- src/main/resources/templates/public/document-detail.html

File mới:

- src/main/java/com/hieu/edurepo/assistant/AssistantAccessPolicy.java
- src/main/java/com/hieu/edurepo/assistant/AssistantApiController.java
- src/main/java/com/hieu/edurepo/assistant/AssistantData.java
- src/main/java/com/hieu/edurepo/assistant/AssistantExceptionHandler.java
- src/main/java/com/hieu/edurepo/assistant/AssistantFailure.java
- src/main/java/com/hieu/edurepo/assistant/AssistantIndexService.java
- src/main/java/com/hieu/edurepo/assistant/AssistantIndexWorker.java
- src/main/java/com/hieu/edurepo/assistant/AssistantPageController.java
- src/main/java/com/hieu/edurepo/assistant/AssistantProperties.java
- src/main/java/com/hieu/edurepo/assistant/AssistantSecurity.java
- src/main/java/com/hieu/edurepo/assistant/AssistantStore.java
- src/main/java/com/hieu/edurepo/assistant/ChatGenerationProvider.java
- src/main/java/com/hieu/edurepo/assistant/CitationValidationService.java
- src/main/java/com/hieu/edurepo/assistant/ConversationService.java
- src/main/java/com/hieu/edurepo/assistant/DocumentChunker.java
- src/main/java/com/hieu/edurepo/assistant/DocumentRetrievalService.java
- src/main/java/com/hieu/edurepo/assistant/DocumentTextExtractor.java
- src/main/java/com/hieu/edurepo/assistant/GeminiChatProvider.java
- src/main/java/com/hieu/edurepo/assistant/IsolatedDocumentExtractor.java
- src/main/resources/db/migration/V25__document_assistant.sql
- src/main/resources/templates/assistant/workspace.html
- src/main/resources/static/css/assistant.css
- src/main/resources/static/js/assistant.js
- src/main/resources/static/js/assistant-markdown.js
- src/test/java/com/hieu/edurepo/assistant/AssistantIntegrationTest.java
- src/test/java/com/hieu/edurepo/assistant/DocumentTextExtractorTest.java
- src/test/java/com/hieu/edurepo/assistant/GeminiChatProviderTest.java
- src/test/java/com/hieu/edurepo/assistant/GeminiLiveAcceptanceTest.java
- src/test/js/assistant-markdown.test.mjs
- docs/ASSISTANT_GEMINI.md
- docs/ASSISTANT_ROLLBACK.md
- docs/ASSISTANT_RESULTS.md

Graphify cập nhật graph.json, graph.html, GRAPH_REPORT.md và cache liên quan.
Working tree/staging có nhiều thay đổi từ trước; danh sách trên không nhận các thay đổi đó
là do phần Gemini tạo ra.

## Còn lại và vận hành

Bản này chỉ SINGLE_DOCUMENT, retrieval từ khóa. Chưa có embedding, nhiều tài liệu,
OCR, streaming, tóm tắt phân tầng. Chưa đo chất lượng model thật trên bộ đánh giá.
Chưa có tác vụ retention cho index generations và hội thoại.
Đọc ASSISTANT_GEMINI.md để cấu hình key, giới hạn, API, cách lập chỉ mục và test opt-in.

Sao lưu trước sửa:
C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111.
Ánh xạ từng file trong ASSISTANT_ROLLBACK.md. Không reset/checkout.
V25 đã áp dụng trên MySQL: không chỉnh/xóa migration để rollback.
Có thể tắt ASSISTANT_ENABLED; rollback code theo bản sao sau khi so sánh sửa đổi mới hơn.
