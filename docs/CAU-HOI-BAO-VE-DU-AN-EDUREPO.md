# 🎓 BỘ CÂU HỎI VÀ ĐÁP ÁN BẢO VỆ DỰ ÁN EDUREPO
> **Chủ đề:** Kiến trúc hệ thống, Công nghệ, Cơ sở dữ liệu, Trí tuệ nhân tạo (AI RAG), Nghiệp vụ & Bảo mật  
> *(Tài liệu tập trung 100% vào phát triển phần mềm & kỹ thuật hệ thống, không bao gồm các câu hỏi về Kiểm thử / Software Testing)*

---

## 📑 MỤC LỤC
1. [Nhóm 1: Kiến Trúc Hệ Thống & Thiết Kế Phần Mềm](#nhóm-1-kiến-trúc-hệ-thống--thiết-kế-phần-mềm)
2. [Nhóm 2: Công Nghệ Nền Tảng (Java 25, Spring Boot 3.5.x, Hibernate)](#nhóm-2-công-nghệ-nền-tảng-java-25-spring-boot-35x-hibernate)
3. [Nhóm 3: Cơ Sở Dữ Liệu & Quản Trị Lược Đồ (MySQL, Flyway V1–V21)](#nhóm-3-cơ-sở-dữ-liệu--quản-trị-lược-đồ-mysql-flyway-v1v21)
4. [Nhóm 4: Phân Hệ Trí Tuệ Nhân Tạo & RAG Pipeline (EduBot Engine)](#nhóm-4-phân-hệ-trí-tuệ-nhân-tạo--rag-pipeline-edubot-engine)
5. [Nhóm 5: Quy Trình Nghiệp Vụ & Phân Hệ Khóa Học (LMS)](#nhóm-5-quy-trình-nghiệp-vụ--phân-hệ-khóa-học-lms)
6. [Nhóm 6: Bảo Mật, Xác Thực & Phòng Vệ (Spring Security 6.x)](#nhóm-6-bảo-mật-xác-thực--phòng-vệ-spring-security-6x)
7. [Nhóm 7: Xử Lý Tệp Tin, Đa Phương Tiện & OCR (PDFBox, Tesseract)](#nhóm-7-xử-lý-tệp-tin-đa-phương-tiện--ocr-pdfbox-tesseract)
8. [Nhóm 8: Giao Tiếp Thời Gian Thực (SSE) & Giao Diện Người Dùng (Frontend)](#nhóm-8-giao-tiếp-thời-gian-thực-sse--giao-diện-người-dùng-frontend)
9. [Nhóm 9: Giám Sát, Hiệu Năng & Khả Năng Mở Rộng (Scalability & DevOps)](#nhóm-9-giám-sát-hiệu-năng--khả-năng-mở-rộng-scalability--devops)
10. [Nhóm 10: Các Câu Hỏi Tình Huống Hóc Búa Từ Hội Đồng (Tricky Scenarios)](#nhóm-10-các-câu-hỏi-tình-huống-hóc-búa-từ-hội-đồng-tricky-scenarios)

---

## NHÓM 1: KIẾN TRÚC HỆ THỐNG & THIẾT KẾ PHẦN MỀM

### Câu 1: Em hãy trình bày kiến trúc tổng thể của hệ thống EduRepo?
- **Mục đích hỏi:** Đánh giá khả năng bao quát hệ thống và tư duy thiết kế kiến trúc (System Architecture).
- **Gợi ý trả lời:**
  - Hệ thống áp dụng mô hình **Enterprise Layered Architecture (Kiến trúc phân tầng chuẩn doanh nghiệp)** kết hợp **Modular Monolith**:
    1. **Presentation Layer (Tầng hiển thị & điều phối):** Sử dụng Spring MVC với mô hình lai:
       - *Server-Side Rendering (SSR)* bằng **Thymeleaf** cho các trang chính (trang chủ, đọc tài liệu, trang học tập) giúp tải trang ban đầu nhanh và tối ưu SEO.
       - *REST API Controllers* phục vụ EduBot Chat, Khóa học và *Real-time SSE Controller* đẩy thông báo tức thời.
    2. **Business Service Layer (Tầng nghiệp vụ):** Gồm các service độc lập theo domain (`DocumentService`, `CourseService`, `DocumentAssistantService`, `RetrievalService`, `OtpService`, `AuditService`).
    3. **Data Access Layer (Tầng dữ liệu):** Sử dụng Spring Data JPA / Hibernate kết nối MySQL 8.x, quản lý schema tự động bằng Flyway từ migration `V1` đến `V21`.
    4. **External Services (Tầng dịch vụ ngoài):** Tích hợp Google Gemini/OpenAI API (Vector Embedding & Chat Completion), WeatherAPI/Open-Meteo (Tool Calling) và Gmail SMTP (xác thực OTP).
- **Minh chứng code:** File [README.md](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/README.md) (mô hình Mermaid), thư mục `com.hieu.edurepo.controller`, `service`, `repository`.

---

### Câu 2: Tại sao nhóm lại lựa chọn kiến trúc Monolith thay vì Microservices cho bài toán này?
- **Mục đích hỏi:** Kiểm tra nhận thức về Trade-off (được và mất) trong việc chọn kiến trúc phần mềm.
- **Gợi ý trả lời:**
  - **Lý do chọn Monolith:**
    1. **Phù hợp quy mô & bài toán:** EduRepo là hệ thống quản lý học liệu và khóa học cho trường học/cơ sở đào tạo. Phạm vi bài toán đòi hỏi tính toàn vẹn giao dịch (ACID) cao giữa người dùng, tài liệu, duyệt bài và tiến độ khóa học. Monolith giúp quản lý transaction dễ dàng thông qua `@Transactional` cục bộ thay vì phải giải quyết bài toán phức tạp như Distributed Transaction (Saga/2PC) trong Microservices.
    2. **Tối ưu chi phí và độ trễ:** Giao tiếp nội bộ giữa Document Service và RAG Service diễn ra trực tiếp trong In-Process Memory, không mất chi phí overhead tuần tự hóa dữ liệu mạng (Network latency, serialization/deserialization qua gRPC/HTTP).
    3. **Đơn giản hóa hạ tầng:** Dễ dàng triển khai (Deploy 1 file JAR duy nhất), dễ theo dõi nhật ký (Logging tập trung với `requestId`), bảo trì và sao lưu cơ sở dữ liệu.
  - Tuy nhiên, mã nguồn được tổ chức theo **Modular Monolith** (tách rõ packages theo DTO, Entity, Service, Repository) nên khi cần mở rộng quy mô (Scale), ta hoàn toàn có thể tách riêng phân hệ RAG Service hoặc LMS Subsystem thành các microservice độc lập.

---

### Câu 3: DTO (Data Transfer Object) trong dự án được sử dụng với mục đích gì? Tại sao không dùng trực tiếp Entity ở Controller?
- **Mục đích hỏi:** Kiểm tra hiểu biết về nguyên lý bảo mật, tính đóng gói và thiết kế API.
- **Gợi ý trả lời:**
  - **Mục đích của DTO:**
    1. **Bảo mật (Chống tấn công Over-Posting / Mass Assignment):** Nếu dùng Entity trực tiếp làm `@ModelAttribute` hoặc `@RequestBody`, kẻ tấn công có thể chèn các tham số độc hại (ví dụ: `role=ROLE_ADMIN`, `isLocked=false`, `downloadCount=9999`) vào request và vô tình ghi đè vào database.
    2. **Ẩn giấu cấu trúc cơ sở dữ liệu:** Không để lộ các trường nhạy cảm ra ngoài client (như `password_hash`, `otp_secret_pepper`, `system_notes`).
    3. **Tránh lỗi tuần tự hóa (Serialization Cycles):** Các Entity JPA thường có quan hệ `@ManyToOne`, `@OneToMany`. Nếu chuyển trực tiếp Entity sang JSON sẽ rất dễ bị vòng lặp vô tận (`StackOverflowError` do Circular Reference) hoặc `LazyInitializationException`.
    4. **Tùy biến hiển thị theo từng View/API:** DTO chỉ chứa đúng những trường mà màn hình đó cần (ví dụ: `CourseLearningViewDto`, `RagSearchResult`).

---

## NHÓM 2: CÔNG NGHỆ NỀN TẢNG (JAVA 25, SPRING BOOT 3.5.X, HIBERNATE)

### Câu 4: Dự án sử dụng Java 25. Nhóm đã tận dụng những tính năng mới nào của Java hiện đại trong mã nguồn?
- **Mục đích hỏi:** Kiểm tra xem sinh viên thực sự dùng các tính năng mới của Java hay chỉ nâng version trong file pom.xml.
- **Gợi ý trả lời:**
  - **Record Classes:** Dùng cho các DTO bất biến (Immutable), các object trung gian chứa kết quả tính toán vector/thông báo giúp code ngắn gọn, tự động sinh `equals()`, `hashCode()`, `toString()` mà không cần boilerplate code.
  - **Pattern Matching cho `instanceof` và `switch`:** Giúp xử lý các sự kiện kiểm duyệt, phân loại lỗi, và xử lý kết quả Tool Calling của OpenAI/Gemini rõ ràng, tường minh.
  - **Virtual Threads (Project Loom):** Với Java 25 và Spring Boot 3.x, hệ thống tối ưu hóa khả năng xử lý đồng thời (High Concurrency) cho các tác vụ I/O blocking như: đọc tệp PDF dung lượng lớn, gọi REST API bên ngoài (Gemini API, Open-Meteo API), và gửi mail SMTP mà không làm cạn kiệt luồng của hệ điều hành (Platform Threads).
  - **Text Blocks (`"""`):** Sử dụng để viết System Prompt cho RAG, câu lệnh JPQL/SQL phức tạp mà giữ nguyên định dạng dễ đọc.
- **Minh chứng code:** File [pom.xml](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/pom.xml#L19), các class trong `dto`, `util`.

---

### Câu 5: Trình bày cơ chế Dependency Injection (DI) và Inversion of Control (IoC) trong Spring Boot. Dự án ưu tiên dùng loại Injection nào?
- **Mục đích hỏi:** Kiểm tra kiến thức nền tảng bắt buộc về Spring Framework.
- **Gợi ý trả lời:**
  - **IoC (Đảo ngược điều khiển):** Thay vì lập trình viên tự khởi tạo đối tượng bằng từ khóa `new`, Spring IoC Container chịu trách nhiệm quản lý vòng đời, khởi tạo và liên kết các Bean.
  - **DI (Tiêm phụ thuộc):** Là cơ chế để IoC Container cung cấp các phụ thuộc cần thiết cho một đối tượng.
  - **Cách tiếp cận trong dự án EduRepo:** Nhóm ưu tiên tuyệt đối **Constructor Injection** (Tiêm qua hàm khởi tạo) thay vì Field Injection (`@Autowired` trên thuộc tính).
  - **Lý do:**
    1. Đảm bảo tính bất biến (thuộc tính khai báo `final`).
    2. Đảm bảo đối tượng không bao giờ ở trạng thái khởi tạo dở dang (`NullPointerException`).
    3. Dễ dàng viết Unit Test (có thể tự truyền Mock object qua constructor mà không cần khởi động Spring Container).
- **Minh chứng code:** Xem [RetrievalServiceImpl.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/RetrievalServiceImpl.java#L63-L71), [DocumentAssistantServiceImpl.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/DocumentAssistantServiceImpl.java).

---

### Câu 6: Trong Hibernate, vấn đề truy vấn thừa N+1 (N+1 Query Problem) là gì? Dự án đã xử lý vấn đề này bằng cách nào?
- **Mục đích hỏi:** Kiểm tra hiểu biết chuyên sâu về tối ưu ORM và hiệu năng Database.
- **Gợi ý trả lời:**
  - **Vấn đề N+1:** Xảy ra khi truy vấn 1 danh sách gồm $N$ bản ghi cha (ví dụ: lấy danh sách $N$ Document), sau đó trong lúc duyệt danh sách, Hibernate lại thực hiện thêm $N$ câu lệnh truy vấn riêng lẻ để lấy các đối tượng liên kết con (ví dụ: Category, User tải lên, Department) do cơ chế `FetchType.LAZY`. Kết quả phát sinh $1 + N$ câu lệnh truy vấn xuống MySQL, làm suy giảm nghiêm trọng hiệu năng.
  - **Giải pháp trong EduRepo:**
    1. Cấu hình `spring.jpa.properties.hibernate.default_batch_fetch_size=30` trong [application.properties](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/application.properties): Khi cần load các quan hệ Lazy, Hibernate sẽ gộp các ID lại thành câu lệnh `WHERE id IN (?, ?, ...)` theo lô (batch 30 phần tử), giảm từ $N$ truy vấn xuống còn $N/30$ truy vấn.
    2. Sử dụng `JOIN FETCH` trong các câu truy vấn `@Query` (JPQL) cho các màn hình cần load sẵn dữ liệu liên quan (ví dụ: lấy Khóa học kèm danh sách Modules và Lessons).
    3. Đặt `FetchType.LAZY` cho tất cả các quan hệ `@ManyToOne`, `@OneToMany` thay vì để `EAGER` mặc định.

---

## NHÓM 3: CƠ SỞ DỮ LIỆU & QUẢN TRỊ LƯỢC ĐỒ (MYSQL, FLYWAY V1–V21)

### Câu 7: Tại sao dự án lại dùng Flyway Migration mà không dùng tính năng tự tạo bảng `spring.jpa.hibernate.ddl-auto=update` của Spring Boot?
- **Mục đích hỏi:** Đánh giá tính chuẩn mực trong quản trị cơ sở dữ liệu môi trường Production.
- **Gợi ý trả lời:**
  - **Nhược điểm của `ddl-auto=update`:**
    - Hibernate chỉ thêm cột/bảng mới, không thể đổi tên cột, không xóa cột cũ, không quản lý được dữ liệu di chuyển (data migration), không quản lý được index phức tạp và dễ gây khóa bảng hoặc sai lệch schema giữa các máy tính khác nhau trong nhóm.
    - Trong môi trường thực tế (Production), dùng `ddl-auto=update` cực kỳ nguy hiểm, có thể làm hỏng hoặc mất dữ liệu.
  - **Ưu điểm của Flyway trong EduRepo:**
    - Hệ thống cấu hình `ddl-auto=validate` để Hibernate chỉ đối chiếu tính khớp nối giữa Entity và DB.
    - Toàn bộ thay đổi DB được phân rã thành **21 file script SQL tuần tự từ V1 đến V21** (`V1__initial_schema.sql` -> `V21__create_course_system.sql`).
    - Có bảng `flyway_schema_history` lưu mã băm (checksum) của từng script, đảm bảo tính nhất quán 100% trên mọi môi trường phát triển, test và server thật. Dễ dàng Rollback hoặc truy vết lịch sử thay đổi schema.
- **Minh chứng code:** Thư mục [src/main/resources/db/migration](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/db/migration).

---

### Câu 8: Hãy giải thích thiết kế bảng `document_chunks` và các index được tạo để phục vụ cho RAG?
- **Mục đích hỏi:** Kiểm tra kiến thức thiết kế CSDL cho bài toán Trí tuệ nhân tạo.
- **Gợi ý trả lời:**
  - Bảng `document_chunks` (được tạo ở `V16` và nâng cấp ở `V18`) lưu trữ các đoạn văn bản được băm nhỏ từ học liệu gốc:
    - `document_id`: Khóa ngoại trỏ đến tài liệu gốc trong bảng `documents`.
    - `chunk_index`: Vị trí thứ tự của đoạn văn bản trong tài liệu.
    - `content`: Lưu nội dung đoạn văn bản dưới dạng `MEDIUMTEXT`.
    - `embedding_json`: Mảng vector số thực (ví dụ 1536 chiều hoặc 768 chiều) lưu dạng chuỗi JSON `MEDIUMTEXT`.
    - `token_count`: Số lượng token ước lượng của đoạn.
    - `page_number`, `section_title`, `subsection_title`: Metadata ngữ cảnh để trích dẫn chính xác trang và tiêu đề mục khi hiển thị nguồn tham khảo.
  - **Index tối ưu:**
    - Composite index `(document_id, chunk_index)` giúp việc truy xuất toàn bộ chunks của một tài liệu cực nhanh theo đúng thứ tự văn bản gốc.
    - Index trên `document_id` phục vụ việc xóa cascade và thu hồi chunks khi tài liệu bị cập nhật hoặc gỡ bỏ.

---

### Câu 9: Tính chất ACID trong các giao dịch của EduRepo được đảm bảo như thế nào? Nêu ví dụ cụ thể trong code?
- **Mục đích hỏi:** Kiểm tra kiến thức nền tảng cơ sở dữ liệu quan hệ và Transaction Management.
- **Gợi ý trả lời:**
  - Hệ thống sử dụng chú thích `@Transactional` của Spring quản lý giao dịch theo ACID (Atomicity, Consistency, Isolation, Durability) trên engine MySQL InnoDB:
  - **Ví dụ điển hình trong quy trình nộp duyệt tài liệu:**
    - Khi một tài liệu được gửi duyệt: Hệ thống phải (1) Cập nhật trạng thái `Document` thành `SUBMITTED`, (2) Ghi nhận một dòng lịch sử vào bảng `approval_history`, (3) Tạo một bản ghi thông báo `notification` gửi cho các Reviewer.
    - Cả 3 thao tác này bắt buộc phải nằm chung trong 1 Transaction. Nếu việc gửi thông báo gặp lỗi, toàn bộ giao dịch sẽ bị Rollback về trạng thái ban đầu (Atomicity), ngăn chặn tình trạng tài liệu đã chuyển trạng thái nhưng không có lịch sử duyệt hay người duyệt không nhận được thông báo.
  - **Tối ưu với `@Transactional(readOnly = true)`:** Áp dụng cho các hàm tìm kiếm, xem học liệu, retrieve RAG để Hibernate tắt tính năng Dirty Checking, giảm tải RAM và tối ưu tốc độ đọc dữ liệu.

---

## NHÓM 4: PHÂN HỆ TRÍ TUỆ NHÂN TẠO & RAG PIPELINE (EDUBOT ENGINE)

### Câu 10: RAG (Retrieval-Augmented Generation) là gì? Tại sao hệ thống cần RAG thay vì hỏi trực tiếp ChatGPT/Gemini?
- **Mục đích hỏi:** Kiểm tra khả năng hiểu bản chất bài toán AI trong môi trường học thuật.
- **Gợi ý trả lời:**
  - **Khái niệm:** RAG là kỹ thuật tăng cường khả năng sinh văn bản của mô hình ngôn ngữ lớn (LLM) bằng cách kết hợp thêm thông tin truy xuất từ kho dữ liệu riêng biệt bên ngoài.
  - **Tại sao không hỏi trực tiếp LLM:**
    1. **LLM không có dữ liệu nội bộ của trường:** Mô hình như GPT-4 hay Gemini không thể biết giáo trình nội bộ, đề cương bài giảng hay tài liệu lưu hành nội bộ năm 2025-2026 của trường EduRepo.
    2. **Hiện tượng ảo giác (Hallucination):** Khi LLM không biết câu trả lời, nó thường có xu hướng "bịa đặt" thông tin với giọng văn rất tự tin. Điều này cực kỳ nguy hiểm trong môi trường học thuật.
    3. **Tính minh bạch và kiểm chứng:** RAG cho phép hệ thống trích dẫn chính xác: *"Nội dung này được lấy từ Giáo trình X, Chương Y, Trang Z"* kèm số trích dẫn `[1]`, `[2]`. Sinh viên có thể click vào xem trực tiếp đoạn văn bản gốc.

---

### Câu 11: Em hãy trình bày chi tiết thuật toán Chunking (phân đoạn tài liệu) của EduRepo?
- **Mục đích hỏi:** Kiểm tra hiểu biết về giai đoạn tiền xử lý dữ liệu (Preprocessing) trong AI.
- **Gợi ý trả lời:**
  - Thuật toán được cài đặt trong [DocumentChunker.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/DocumentChunker.java):
    1. **Làm sạch văn bản (Text Sanitization):** Xóa các ký tự điều khiển lạ, chuẩn hóa dấu xuống dòng, xử lý hiện tượng ngắt từ bằng dấu gạch nối cuối dòng thường gặp trong file PDF (ví dụ: `khoa- \n học` -> `khoa học`).
    2. **Phân đoạn theo tiêu đề (Heading-Aware Chunking):** Sử dụng Regular Expression nhận diện các tiêu đề chương mục (Chương 1, Mục 1.1, I, II, III). Chunk không bao giờ bị cắt vụn ngang xương giữa một đề mục lớn.
    3. **Cửa sổ trượt có độ gối đầu (Sliding Window with Overlap):**
       - Kích thước mỗi chunk mục tiêu: khoảng 500 – 800 tokens.
       - Độ gối đầu (Chunk Overlap): 100 tokens giữa 2 chunk liền kề.
       - *Mục đích của Overlap:* Giữ liền mạch ngữ cảnh cho những câu văn hoặc ý tưởng nằm ở ranh giới giữa 2 đoạn cắt.
    4. **Bảo toàn khối mã nguồn (Code Block Preservation):** Nếu tài liệu là giáo trình lập trình có chứa đoạn mã, thuật toán giữ nguyên vẹn khối mã, không cắt đôi hàm hay khối lệnh.

---

### Câu 12: Hệ thống tính toán độ tương đồng giữa câu hỏi và tài liệu như thế nào? Vector Embedding được lưu trữ và truy vấn ra sao?
- **Mục đích hỏi:** Kiểm tra kiến thức toán học và kỹ thuật Vector Search.
- **Gợi ý trả lời:**
  - **Sinh Vector:** Sử dụng API của Gemini (`gemini-embedding-001`) hoặc OpenAI (`text-embedding-3-small`) để chuyển đổi văn bản thành một mảng vector số thực nhiều chiều đại diện cho ngữ nghĩa.
  - **Lưu trữ:** Lưu mảng vector dưới dạng JSON trong cột `embedding_json` bảng `document_chunks`.
  - **Tính toán Cosine Similarity:**
    $$\text{Cosine Similarity}(A, B) = \frac{A \cdot B}{\|A\| \|B\|} = \frac{\sum_{i=1}^n A_i B_i}{\sqrt{\sum_{i=1}^n A_i^2} \sqrt{\sum_{i=1}^n B_i^2}}$$
    - Giá trị từ $-1$ đến $1$ (thực tế từ $0$ đến $1$). Giá trị càng gần $1$ thể hiện 2 đoạn văn càng đồng nghĩa.
  - **Tối ưu hóa hiệu năng trong EduRepo:**
    - Trong [RetrievalServiceImpl.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/RetrievalServiceImpl.java), nhóm áp dụng:
      1. *LRU Embedding Query Cache:* Lưu trữ 100 câu hỏi gần nhất cùng vector tương ứng (TTL 5 phút), không cần gọi lại API Embedding tốn chi phí và thời gian.
      2. *Published Chunks In-Memory Cache:* Sử dụng `AtomicReference<CachedChunkIndex>` để cache trước các vector của tài liệu đã xuất bản trong RAM, không cần query DB và parse JSON mỗi lần người dùng hỏi.
      3. *Hybrid Fallback:* Nếu điểm Cosine Similarity dưới ngưỡng (`similarityThreshold = 0.55`) hoặc câu hỏi chứa mã số cụ thể, hệ thống tự động kết hợp tìm kiếm từ khóa ngữ pháp (Lexical Search) để không bỏ sót kết quả.

---

### Câu 13: Cơ chế OpenAI / Gemini Tool Calling (Function Calling) trong EduBot hoạt động như thế nào?
- **Mục đích hỏi:** Kiểm tra sự am hiểu về các kỹ thuật AI Agentic hiện đại.
- **Gợi ý trả lời:**
  - Tool Calling cho phép mô hình AI chủ động quyết định gọi hàm trong ứng dụng Java khi cần lấy dữ liệu thực tế:
  - **Hệ thống định nghĩa 3 công cụ (Tools) cung cấp cho AI:**
    1. `search_documents`: Tra cứu thông tin học liệu theo từ khóa, môn học, khoa.
    2. `get_current_weather`: Tra cứu thời tiết hiện tại qua WeatherAPI / Open-Meteo.
    3. `get_current_time`: Lấy thời gian hệ thống chính xác.
  - **Quy trình hoạt động:**
    1. Khi người dùng hỏi: *"Bây giờ mấy giờ và thời tiết Hà Nội ra sao?"*, LLM nhận thấy nó không có dữ liệu realtime.
    2. Thay vì trả về văn bản, LLM trả về một đối tượng `ToolCall` yêu cầu ứng dụng thực thi hàm `get_current_time()` và `get_current_weather(location="Hanoi")`.
    3. [DocumentAssistantServiceImpl.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/DocumentAssistantServiceImpl.java) nhận tín hiệu, chạy code Java gọi API thời tiết và lấy đồng hồ hệ thống.
    4. Trả kết quả dữ liệu JSON ngược lại cho LLM.
    5. LLM dựa trên kết quả thực tế đó để tổng hợp câu trả lời tự nhiên và chính xác 100% gửi về cho người dùng.

---

### Câu 14: Hệ thống ngăn chặn hiện tượng "AI bịa đặt" (Anti-Hallucination) bằng cách nào?
- **Mục đích hỏi:** Đánh giá kỹ năng thiết kế System Prompt và kiểm soát chất lượng đầu ra của AI.
- **Gợi ý trả lời:**
  - Nhóm cài đặt nguyên tắc chống ảo giác đa tầng trong [ContextBuilder.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/ContextBuilder.java):
    1. **System Prompt ranh giới nghiêm ngặt (Strict Grounding Prompt):** Ép buộc mô hình tuân thủ quy tắc: *"Bạn là trợ lý học thuật EduBot. Chỉ được trả lời dựa trên các đoạn trích dẫn [Context] được cung cấp dưới đây. Nếu thông tin không có trong đoạn trích, hãy trả lời thẳng thắn: 'Xin lỗi, tài liệu trong hệ thống hiện không có thông tin về vấn đề này', tuyệt đối không tự suy diễn hoặc bịa đặt kiến thức bên ngoài"*.
    2. **Đánh số trích dẫn bắt buộc (Mandatory Citation):** Mỗi câu khẳng định của AI bắt buộc phải kèm theo số nguồn `[1]`, `[2]`.
    3. **Lọc ngưỡng tương đồng (Similarity Threshold Filtering):** Chỉ nạp vào Prompt các chunk có điểm Cosine Similarity $\ge 0.55$. Nếu không có chunk nào đạt ngưỡng, hệ thống từ chối gọi LLM ngay từ đầu để tiết kiệm chi phí và tránh trả lời sai.

---

## NHÓM 5: QUY TRÌNH NGHIỆP VỤ & PHÂN HỆ KHÓA HỌC (LMS)

### Câu 15: Trình bày vòng đời của một tài liệu (Document Lifecycle) từ lúc tải lên đến khi xuất bản?
- **Mục đích hỏi:** Kiểm tra kiến thức luồng nghiệp vụ cốt lõi (Workflow) của dự án.
- **Gợi ý trả lời:**
  - Vòng đời gồm 4 trạng thái chính được quản lý qua `DocumentStatus`:
    1. `DRAFT` (Bản nháp): Tác giả (Submitter) tải tài liệu lên, lưu thông tin cơ bản. Lúc này chỉ tác giả xem được, có thể sửa/xóa thoải mái.
    2. `SUBMITTED` (Đã nộp): Tác giả bấm "Gửi duyệt". Hệ thống khóa quyền chỉnh sửa nội dung của tác giả, ghi nhận lịch sử nộp và phát thông báo SSE tới các Reviewer.
    3. `REVIEWING` (Đang kiểm duyệt): Hội đồng/Giảng viên (Reviewer) tiếp nhận, đọc nội dung, chấm điểm theo tiêu chí Rubric (Tính chính xác, Tính bản quyền, Định dạng):
       - *Trường hợp 1 - Approve (Phê duyệt):* Chuyển trạng thái sang `PUBLISHED`.
       - *Trường hợp 2 - Request Revision (Yêu cầu chỉnh sửa):* Reviewer ghi chú các điểm cần sửa, tài liệu quay về cho Submitter cập nhật.
       - *Trường hợp 3 - Reject (Từ chối):* Từ chối xuất bản kèm lý do giải thích.
    4. `PUBLISHED` (Đã xuất bản): Tài liệu hiển thị công khai trên thư viện, sinh viên có thể đọc, tải về và AI tự động lập chỉ mục Vector RAG để phục vụ tra cứu.
- **Minh chứng code:** [DocumentController.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/controller/DocumentController.java), [ReviewController.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/controller/ReviewController.java).

---

### Câu 16: Phân hệ Khóa học (LMS Subsystem) được thiết kế như thế nào? Cách hệ thống tính toán tiến độ học tập của sinh viên?
- **Mục đích hỏi:** Kiểm tra kiến thức về tính năng mở rộng ở bản nâng cấp `V21`.
- **Gợi ý trả lời:**
  - **Mô hình thực thể LMS:**
    - `Course` (Khóa học) -> Chứa nhiều `CourseModule` (Chương học) -> Mỗi Module chứa nhiều `CourseLesson` (Bài học).
    - Mỗi bài học có thể gắn kèm tài liệu đọc trực tiếp từ bảng `Document`.
  - **Ghi danh và tính tiến độ:**
    - Khi sinh viên ghi danh, một bản ghi `CourseEnrollment` được tạo với trạng thái `ACTIVE`, `progressPercentage = 0`.
    - Khi sinh viên học xong một bài học và bấm "Hoàn thành", hệ thống ghi nhận vào bảng `lesson_progress` (gồm `user_id`, `lesson_id`, `completed_at`).
    - **Công thức tính tiến độ:**
      $$\text{Progress} (\%) = \left(\frac{\text{Số bài học đã hoàn thành}}{\text{Tổng số bài học trong khóa}}\right) \times 100$$
    - Khi tỷ lệ đạt $100\%$, bản ghi `CourseEnrollment` tự động chuyển trạng thái sang `COMPLETED` và lưu thời điểm hoàn thành `completed_at`.
- **Minh chứng code:** [CourseLearningController.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/controller/CourseLearningController.java), migration `V21__create_course_system.sql`.

---

## NHÓM 6: BẢO MẬT, XÁC THỰC & PHÒNG VỆ (SPRING SECURITY 6.X)

### Câu 17: Hệ thống phân quyền (RBAC) được cấu hình như thế nào? Có những vai trò nào trong hệ thống?
- **Mục đích hỏi:** Kiểm tra kiến thức về cơ chế phân quyền bảo mật.
- **Gợi ý trả lời:**
  - Hệ thống định nghĩa 4 vai trò rõ ràng:
    1. `ROLE_ADMIN`: Toàn quyền quản trị tài khoản, duyệt yêu cầu nâng cấp quyền Submitter, xem nhật ký kiểm toán (Audit Logs), cấu hình chỉ mục RAG, xem số liệu Prometheus.
    2. `ROLE_REVIEWER`: Kiểm duyệt tài liệu học liệu, chấm điểm rubric, phê duyệt hoặc từ chối bài nộp.
    3. `ROLE_SUBMITTER`: Giảng viên/Sinh viên được cấp quyền tải lên và nộp học liệu.
    4. `ROLE_USER`: Người dùng cơ bản tra cứu, đọc sách, tải tài liệu, ghi danh học khóa học và chat với EduBot.
  - **Cài đặt trong code:**
    - Cấu hình tại [SecurityConfig.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/config/SecurityConfig.java#L27-L37) qua `authorizeHttpRequests`.
    - Sử dụng `@EnableMethodSecurity` và `@PreAuthorize("hasRole('ADMIN')")` trực tiếp trên các phương thức service/controller nhạy cảm để bảo vệ 2 lớp (Layered Security).

---

### Câu 18: Hệ thống phòng chống tấn công dò mật khẩu (Brute-Force Attack) bằng cách nào?
- **Mục đích hỏi:** Kiểm tra kiến thức an toàn thông tin thực chiến.
- **Gợi ý trả lời:**
  - Hệ thống sử dụng dịch vụ `LoginAttemptService` lắng nghe sự kiện đăng nhập từ Spring Security:
    1. **Ghi nhận đăng nhập sai:** Mỗi lần người dùng nhập sai mật khẩu, sự kiện `AuthenticationFailureBadCredentialsEvent` được kích hoạt, số lần thử sai của Username/IP đó tăng thêm 1.
    2. **Khóa tài khoản tự động:** Nếu số lần đăng nhập thất bại liên tiếp đạt ngưỡng **5 lần**, tài khoản lập tức bị khóa tạm thời trong **15 phút** (`lockout_until = now() + 15 minutes`).
    3. **Chặn đăng nhập ngay tại Filter:** Khi người dùng cố đăng nhập lại trong thời gian khóa, hệ thống từ chối ngay lập tức và hiển thị thông báo còn bao nhiêu phút nữa mới được thử lại mà không thực hiện so khớp mật khẩu trong DB (tránh tốn CPU do thuật toán băm BCrypt).
    4. **Reset bộ đếm:** Nếu đăng nhập thành công (`AuthenticationSuccessEvent`), bộ đếm lỗi lập tức được reset về 0.
- **Minh chứng code:** `LoginAttemptService.java`, migration `V5__login_attempt_lock.sql`.

---

### Câu 19: Quy trình xác thực OTP qua Email được thiết kế như thế nào để chống tấn công nghe lén hoặc giả mạo?
- **Mục đích hỏi:** Kiểm tra hiểu biết về mật mã học ứng dụng và bảo mật xác thực 2 lớp.
- **Gợi ý trả lời:**
  - Cài đặt trong [OtpService.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/OtpService.java) và bảng `auth_otp_tokens` (`V11`):
    1. **Mã hóa Pepper Hashing:** Mã OTP 6 chữ số gửi qua email cho người dùng KHÔNG BAO GIỜ lưu dạng văn bản rõ (plaintext) trong database. Trước khi lưu vào DB, mã OTP được băm kết hợp với một chuỗi bí mật hệ thống (`Pepper Key`) bằng thuật toán SHA-256. Dù kẻ tấn công có trích xuất được database cũng không thể biết mã OTP gốc.
    2. **Thời hạn hiệu lực ngắn (TTL):** Mỗi mã OTP chỉ có giá trị trong đúng **10 phút**.
    3. **Chống spam (Rate Limiting / Cooldown):** Người dùng chỉ được phép yêu cầu gửi lại mã sau tối thiểu **60 giây**.
    4. **Giới hạn số lần thử (Max Attempts):** Nếu nhập sai OTP quá **5 lần**, token lập tức bị hủy bỏ, bắt buộc phải yêu cầu mã mới.
    5. **Dùng một lần (Single Use):** Ngay sau khi nhập đúng, token bị đánh dấu `consumed_at` và vô hiệu hóa vĩnh viễn.

---

### Câu 20: Hệ thống phòng chống các lỗ hổng bảo mật phổ biến như SQL Injection, XSS và CSRF như thế nào?
- **Mục đích hỏi:** Đánh giá kiến thức về OWASP Top 10 vulnerabilities.
- **Gợi ý trả lời:**
  - **SQL Injection:**
    - Sử dụng Spring Data JPA / Hibernate, toàn bộ truy vấn đều dùng `PreparedStatement` với Parameter Binding (`:param`). Các tham số đầu vào được escape tự động, không bao giờ nối chuỗi SQL thủ công.
  - **Cross-Site Scripting (XSS):**
    - Sử dụng Thymeleaf làm Template Engine với cơ chế mặc định `th:text` tự động mã hóa HTML Entities (escape các ký tự `<`, `>`, `&`, `"`, `'`).
    - Cookie Session được bật cờ `HttpOnly=true`, ngăn chặn mã JavaScript độc hại từ client đánh cắp mã phiên đăng nhập.
  - **Cross-Site Request Forgery (CSRF):**
    - Spring Security kích hoạt cơ chế sinh mã `_csrf` token trên mọi form HTTP POST/PUT/DELETE. Request không có token hợp lệ sẽ bị trả về mã lỗi 403 Forbidden.
    - Cấu hình Cookie `SameSite=Lax` hạn chế gửi cookie phiên từ các trang web thứ ba.

---

## NHÓM 7: XỬ LÝ TỆP TIN, ĐA PHƯƠNG TIỆN & OCR (PDFBOX, TESSERACT)

### Câu 21: Làm thế nào hệ thống trích xuất được nội dung từ file PDF đã scan dưới dạng hình ảnh?
- **Mục đích hỏi:** Đánh giá khả năng xử lý bài toán OCR (Optical Character Recognition) thực tế.
- **Gợi ý trả lời:**
  - Quy trình xử lý hybrid trong [OcrService.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/OcrService.java):
    1. **Bước 1 - Trích xuất text thông thường (Fast Track):** Sử dụng thư viện **Apache PDFBox 3.0.4** để đọc các luồng văn bản (Text Streams) có sẵn trong PDF. Nếu tài liệu là PDF dạng text chuẩn, việc đọc diễn ra cực nhanh trong vài miligiây.
    2. **Bước 2 - Kiểm tra độ phủ văn bản (Heuristic Detection):** Nếu số lượng ký tự trích xuất được từ PDFBox quá ít so với số lượng trang (ví dụ trung bình < 50 từ/trang), hệ thống phát hiện đây là tài liệu PDF dạng scan ảnh.
    3. **Bước 3 - Kích hoạt Tesseract OCR:**
       - Chuyển đổi từng trang PDF thành hình ảnh độ phân giải cao bằng PDFBox `PDFRenderer`.
       - Đưa ảnh qua engine **Tesseract OCR** đã nạp gói dữ liệu ngôn ngữ tiếng Việt (`vie`) và tiếng Anh (`eng`).
       - Nhận dạng ký tự, làm sạch khoảng trắng và lưu nội dung văn bản hoàn chỉnh vào cơ sở dữ liệu để phục vụ băm chunk cho RAG.

---

### Câu 22: Việc tải tệp lên (File Upload) được bảo vệ an toàn như thế nào để tránh bị tấn công Path Traversal hoặc tải lên mã độc WebShell?
- **Mục đích hỏi:** Kiểm tra kiến thức an toàn thông tin đối với chức năng tải file.
- **Gợi ý trả lời:**
  - Nhóm áp dụng quy tắc phòng vệ tệp tin nghiêm ngặt trong `FileStorageService`:
    1. **Kiểm tra loại tệp (MIME Type & Extension Whitelisting):** Chỉ cho phép các định dạng tài liệu học thuật hợp lệ: `.pdf`, `.docx`, `.pptx`, `.txt` và ảnh avatar `.jpg`, `.png`, `.webp`. Từ chối tuyệt đối các file thực thi nguy hiểm (`.exe`, `.sh`, `.php`, `.jsp`, `.jar`).
    2. **Chống Path Traversal (`../`):** Tên file gốc từ người dùng không được dùng làm đường dẫn lưu trữ. Hệ thống loại bỏ toàn bộ dấu phân cách đường dẫn và sinh tên file mới bằng mã ngẫu nhiên UUID (`UUID.randomUUID().toString() + extension`).
    3. **Kiểm tra dung lượng tối đa:** Giới hạn kích thước file tải lên ở cả cấu hình `spring.servlet.multipart.max-file-size=50MB` và validation ở tầng Controller.
    4. **Lưu trữ ngoài thư mục web root:** Thư mục `uploads/` nằm tách biệt hoàn toàn bên ngoài thư mục chứa mã nguồn và tài nguyên tĩnh, ngăn chặn việc client gọi trực tiếp URL để thực thi file vừa tải lên.

---

## NHÓM 8: GIAO TIẾP THỜI GIAN THỰC (SSE) & GIAO DIỆN NGƯỜI DÙNG (FRONTEND)

### Câu 23: Tại sao nhóm chọn Server-Sent Events (SSE) để truyền thông tin thời gian thực mà không dùng WebSocket?
- **Mục đích hỏi:** Kiểm tra nhận thức về lựa chọn công nghệ mạng và giao thức.
- **Gợi ý trả lời:**
  - **Lý do chọn SSE:**
    1. **Phù hợp bản chất nghiệp vụ:** Trong EduRepo, nhu cầu realtime chủ yếu là **một chiều từ Server đẩy xuống Client** (thông báo tài liệu được duyệt, thông báo có bài nộp mới, cập nhật tiến độ học tập). SSE được sinh ra chính xác cho bài toán Server-to-Client Unidirectional Streaming này.
    2. **Chạy trực tiếp trên giao thức HTTP tiêu chuẩn:** SSE hoạt động trên HTTP/1.1 hoặc HTTP/2 tiêu chuẩn với `text/event-stream`. Không cần chuyển đổi bắt tay giao thức (Handshake upgrade) như WebSocket.
    3. **Tương thích hoàn hảo với hạ tầng mạng:** SSE dễ dàng đi qua các Corporate Firewalls, Proxy và Load Balancer mà không bị chặn port như WebSocket.
    4. **Tự động kết nối lại (Auto-Reconnect):** Trình duyệt hỗ trợ sẵn đối tượng `EventSource` trong JavaScript, tự động thử kết nối lại khi mất mạng và tự mang theo ID sự kiện cuối cùng (`Last-Event-ID`).
    5. **Nhẹ nhàng, ít tốn tài nguyên:** Cài đặt bằng `SseEmitter` trong Spring MVC cực kỳ gọn nhẹ, không cần kéo thêm thư viện Message Broker phức tạp (như STOMP/RabbitMQ).
- **Minh chứng code:** [RealtimeController.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/controller/RealtimeController.java), [RealtimeService.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/RealtimeService.java).

---

### Câu 24: Tính năng Auto-Save (Tự động lưu form nộp tài liệu) trên giao diện hoạt động ra sao?
- **Mục đích hỏi:** Đánh giá mức độ quan tâm đến trải nghiệm người dùng (UX) và kỹ năng Frontend.
- **Gợi ý trả lời:**
  - Được cài đặt trong file JavaScript `document-upload-autosave.js`:
    - Khi tác giả đang soạn thảo thông tin tài liệu (Tiêu đề, Mô tả, Danh mục, Từ khóa), nếu máy tính mất điện đột ngột hoặc người dùng lỡ tay F5/tắt trình duyệt, dữ liệu sẽ không bị mất.
    - Script lắng nghe sự kiện `input` trên các trường của Form, sử dụng kỹ thuật **Debounce (500ms)** để gom các thao tác gõ phím.
    - Dữ liệu được lưu an toàn vào `localStorage` của trình duyệt theo khóa định danh duy nhất gắn với ID người dùng: `edurepo_draft_form_{userId}`.
    - Khi người dùng mở lại trang nộp tài liệu, hệ thống tự động kiểm tra `localStorage`. Nếu thấy bản nháp chưa nộp, nó sẽ hiển thị thanh thông báo: *"Bạn có bản nháp chưa gửi, bạn có muốn khôi phục không?"* kèm nút "Khôi phục" hoặc "Hủy bản nháp".
    - Khi form được nộp thành công (`submit`), khóa này trong `localStorage` tự động được dọn dẹp sạch sẽ.

---

### Câu 25: Giao diện EduBot hỗ trợ hiển thị trích dẫn tương tác (Interactive Citations) và Hover Preview như thế nào?
- **Mục đích hỏi:** Kiểm tra kỹ thuật xử lý dữ liệu Markdown và trải nghiệm giao diện người dùng.
- **Gợi ý trả lời:**
  - Khi LLM trả về câu trả lời, các ký hiệu `[1]`, `[2]` được trả kèm danh sách đối tượng `sources` (gồm ID tài liệu, tên tài liệu, trang số, đoạn trích ngắn snippet).
  - Phía Client (JavaScript):
    - Dùng Regex quét chuỗi Markdown để biến các ký tự `[1]`, `[2]` thành các thẻ HTML `<span class="rag-citation-badge" data-index="1">`.
    - Khi người dùng **di chuột (Hover)** trên Desktop hoặc **chạm (Tap)** trên điện thoại vào số trích dẫn, một popup Tooltip bóng mượt (Card Preview) lập tức xuất hiện.
    - Card hiển thị: Tên tài liệu, Trang số, Đoạn văn bản trích xuất gốc từ PDF, và 1 nút bấm *"Xem tài liệu gốc"* dẫn thẳng đến trang chi tiết của tài liệu đó.

---

## NHÓM 9: GIÁM SÁT, HIỆU NĂNG & KHẢ NĂNG MỞ RỘNG (SCALABILITY & DEVOPS)

### Câu 26: Hệ thống giám sát sức khỏe và đo lường chỉ số (Observability & Monitoring) bằng công cụ nào?
- **Mục đích hỏi:** Đánh giá tính sẵn sàng triển khai môi trường vận hành thực tế (Production Readiness).
- **Gợi ý trả lời:**
  - Dự án tích hợp **Spring Boot Actuator** và **Micrometer Prometheus**:
    1. **Health Check Endpoints:** Cung cấp `/actuator/health` kiểm tra trạng thái hoạt động của cơ sở dữ liệu MySQL, dung lượng ổ đĩa lưu trữ (Disk Space) và kết nối tới dịch vụ AI.
    2. **Prometheus Metrics:** Endpoint `/actuator/prometheus` xuất ra toàn bộ số liệu đo lường theo thời gian thực: số lượng request HTTP theo mã trạng thái (200, 400, 500), thời gian phản hồi trung bình (Response Time Latency), số lượng kết nối Database trong HikariCP Pool, mức độ sử dụng CPU và bộ nhớ Heap JVM.
    3. **Bảo mật Endpoint Giám sát:** Chỉ cho phép tài khoản có quyền `ROLE_ADMIN` truy cập các endpoint này, người dùng thông thường bị chặn bằng Spring Security.
- **Minh chứng code:** [SecurityConfig.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/config/SecurityConfig.java#L31-L32), [application.properties](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/application.properties).

---

### Câu 27: Cơ chế MDC Request Tracing trong dự án có tác dụng gì khi xảy ra lỗi trên Production?
- **Mục đích hỏi:** Kiểm tra tư duy gỡ lỗi (Debugging & Troubleshooting) trong các hệ thống lớn.
- **Gợi ý trả lời:**
  - Trong [observability](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/observability):
    - Hệ thống sử dụng một Filter HTTP tự động sinh một mã định danh duy nhất `requestId = UUID.randomUUID().toString()` cho mỗi HTTP Request gửi đến và đưa vào `MDC (Mapped Diagnostic Context)` của thư viện Logback/SLF4J.
    - Toàn bộ các dòng log ghi ra từ Controller, Service đến Repository trong cùng một luồng request đó đều tự động đính kèm mã `[requestId=...]`.
    - Mã này cũng được trả về Header phản hồi cho client: `X-Request-Id`.
    - **Ý nghĩa khi xảy ra sự cố:** Khi người dùng báo lỗi kèm ảnh chụp màn hình hoặc mã request, lập trình viên chỉ cần lấy mã `requestId` đó grep trong file log là có thể thấy toàn bộ hành trình xử lý từ đầu đến cuối của request đó mà không bị lẫn lộn giữa hàng ngàn request của những người dùng khác đang truy cập đồng thời.

---

### Câu 28: Nếu hệ thống tăng trưởng từ 1.000 sinh viên lên 100.000 sinh viên truy cập đồng thời, nhóm sẽ đề xuất những giải pháp kiến trúc nào để mở rộng (Scale)?
- **Mục đích hỏi:** Đánh giá tầm nhìn và tư duy kiến trúc tương lai (Scalability & System Design).
- **Gợi ý trả lời:**
  - Nhóm sẽ mở rộng hệ thống theo 4 bước chiến lược:
    1. **Bộ đệm phân tán (Distributed Caching):** Bổ sung **Redis Cluster** để lưu trữ phiên đăng nhập (Spring Session Redis) và cache danh sách khóa học, tài liệu phổ biến, giảm 80% tải đọc xuống MySQL.
    2. **Chuyển đổi Vector Database chuyên dụng:** Di chuyển dữ liệu vector từ bảng MySQL sang các giải pháp chuyên dụng cho AI như **Milvus**, **Qdrant** hoặc **pgvector** để tìm kiếm tương đồng vector với chỉ mục HNSW tốc độ cao dưới 10ms trên tập dữ liệu hàng triệu chunks.
    3. **Lưu trữ đối tượng đám mây (Cloud Object Storage):** Di chuyển thư mục `uploads/` trên ổ đĩa cục bộ sang **Amazon S3** hoặc **Cloudflare R2** kết hợp mạng phân phối nội dung **CDN (Cloudflare)** để phân tán băng thông tải tài liệu PDF.
    4. **Mở rộng theo chiều ngang (Horizontal Scaling):** Đóng gói ứng dụng thành Docker Container và triển khai trên cụm **Kubernetes (K8s)** với Auto-Scaling (HPA) tự động tăng số lượng Pod khi CPU/RAM vượt quá 70%.

---

## NHÓM 10: CÁC CÂU HỎI TÌNH HUỐNG HÓC BÚA TỪ HỘI ĐỒNG (TRICKY SCENARIOS)

### Câu 29: Nếu người dùng tải lên một tài liệu PDF bị mã hóa đặt mật khẩu hoặc chứa nội dung rác, hệ thống phản ứng như thế nào?
- **Mục đích hỏi:** Kiểm tra tính bền bỉ và xử lý ngoại lệ (Fault Tolerance & Edge Cases).
- **Gợi ý trả lời:**
  - Hệ thống cài đặt xử lý ngoại lệ chặt chẽ trong `DocumentService` và `GlobalExceptionHandler`:
    - Với file có mật khẩu: `PDFBox` sẽ ném ngoại lệ `InvalidPasswordException`. Hệ thống bắt lấy ngoại lệ này, ghi log cảnh báo và thông báo lỗi rõ ràng cho người dùng: *"Tài liệu PDF này đã bị khóa bằng mật khẩu. Vui lòng mở khóa trước khi tải lên"*, đồng thời hủy bỏ transaction nộp bài.
    - Với file hỏng/rỗng: Nếu văn bản trích xuất được rỗng hoặc lỗi phân tích ngữ pháp, hệ thống từ chối chuyển trạng thái sang `SUBMITTED`, đánh dấu cờ `ocr_status = FAILED` kèm lý do chi tiết trong lịch sử kiểm duyệt.

---

### Câu 30: Một giảng viên nộp tài liệu, nhưng Reviewer A bấm Phê duyệt (Approve) cùng lúc với Reviewer B bấm Từ chối (Reject), hiện tượng gì xảy ra? Hệ thống giải quyết xung đột này như thế nào?
- **Mục đích hỏi:** Kiểm tra kiến thức về Xử lý tương tranh (Concurrency Control) và Race Conditions.
- **Gợi ý trả lời:**
  - Đây là bài toán **Race Condition (Tranh chấp điều kiện)** trong hệ thống đa người dùng.
  - **Giải pháp trong EduRepo:**
    1. **Kiểm tra trạng thái điều kiện tiên quyết (Precondition State Check):** Trước khi thực hiện thao tác duyệt, Service kiểm tra trạng thái hiện tại của tài liệu. Cả 2 thao tác chỉ hợp lệ khi tài liệu đang ở trạng thái `SUBMITTED` hoặc `REVIEWING`.
    2. **Cơ chế Khóa Lạc Quan (Optimistic Locking):** Áp dụng cột `@Version private Long version;` trên thực thể `Document`.
       - Reviewer nào gửi request trước sẽ cập nhật thành công và tăng `version` lên 1.
       - Reviewer gửi request sau một tích tắc sẽ phát hiện `version` trong DB đã bị thay đổi, Hibernate ném ra ngoại lệ `OptimisticLockException`.
       - Hệ thống bắt ngoại lệ này và trả về thông báo lịch sự cho Reviewer thứ hai: *"Tài liệu này vừa được xử lý bởi một người kiểm duyệt khác. Vui lòng làm mới trang để xem kết quả"*.

---

### Câu 31: Tại sao nhóm không tính toán Cosine Similarity trực tiếp bằng câu lệnh SQL trong MySQL mà lại tính toán trong mã Java?
- **Mục đích hỏi:** Kiểm tra hiểu biết sâu sắc về Trade-off giữa Database Compute vs Application Compute.
- **Gợi ý trả lời:**
  - **Lý do lựa chọn tính toán trên tầng Java:**
    1. **Giảm tải cho Database Server:** Phép toán nhân vô hướng và căn bậc hai trên mảng vector 1536 chiều tốn rất nhiều CPU. Nếu hàng chục sinh viên cùng chat với EduBot một lúc mà MySQL phải gánh toàn bộ phép tính này, Database Server sẽ bị nghẽn cổ chai (High CPU 100%), làm tê liệt toàn bộ các thao tác nghiệp vụ khác như đăng nhập, nộp bài, đọc sách.
    2. **Tận dụng bộ nhớ RAM và Cache của Java:** Java có thể cache trước danh sách vector vào RAM (`CachedChunkIndex`) và tính toán cực nhanh bằng luồng song song (Parallel Streams / Virtual Threads).
    3. **Tính độc lập với loại DB:** MySQL 8.0 bản chuẩn không có kiểu dữ liệu Vector Native (như PostgreSQL có extension `pgvector`). Việc xử lý trong Java giúp mã nguồn hoàn toàn độc lập, tương thích với bất kỳ RDBMS nào mà không cần cài thêm extension lạ vào hệ điều hành của máy chủ.

---

### Câu 32: Điểm tâm đắc nhất và hạn chế lớn nhất của dự án về mặt kỹ thuật là gì?
- **Mục đích hỏi:** Đánh giá tính trung thực, năng lực tự phản tỉnh và chiều sâu chuyên môn của nhóm sinh viên.
- **Gợi ý trả lời:**
  - **Điểm tâm đắc nhất:**
    - Sự hoàn thiện và tính thực chiến cao: Kết hợp mượt mà giữa ứng dụng quản trị chuẩn Enterprise (Spring Boot 3.5, Flyway 21 bản migration, RBAC 4 vai trò, phòng thủ brute-force, bảo vệ session) với công nghệ Trí tuệ nhân tạo hiện đại (RAG Pipeline chống ảo giác, Hover Citation Preview, Tool Calling realtime).
  - **Hạn chế lớn nhất & Hướng khắc phục:**
    - Hiện tại các vector embedding vẫn đang lưu dưới dạng JSON trong MySQL và tính toán tương đồng tuyến tính (Linear Scan). Với quy mô hiện tại (hàng ngàn chunks), hệ thống chạy mượt mà dưới 100ms nhờ cache. Nhưng nếu dữ liệu lên đến hàng triệu trang sách, việc quét tuyến tính sẽ chậm lại.
    - *Hướng khắc phục tiếp theo:* Tích hợp thêm Vector Database chuyên dụng (như Qdrant hoặc pgvector) kết hợp chỉ mục HNSW để tối ưu hóa thời gian tìm kiếm vector xuống $O(\log N)$.

---

## 💡 LỜI KHUYÊN DÀNH CHO BẠN KHI RA HỘI ĐỒNG
1. **Bình tĩnh, tự tin và lắng nghe hết câu hỏi:** Không ngắt lời thầy cô. Nếu câu hỏi dài, hãy xin phép tóm tắt lại ý chính trước khi trả lời.
2. **Luôn bám sát mã nguồn dự án:** Khi trả lời, hãy chỉ rõ: *"Phần này nhóm em đã cài đặt trong Service X, áp dụng Annotation Y và cấu hình trong file Z"*. Điều này chứng minh bạn là người trực tiếp viết code và hiểu sâu từng dòng code.
3. **Thành thật về hạn chế:** Nếu thầy cô hỏi vào điểm yếu của hệ thống, hãy thừa nhận thẳng thắn và trình bày ngay phương án giải quyết (như đã chuẩn bị ở Câu 28 & Câu 32). Thầy cô luôn đánh giá rất cao sinh viên nhìn thấy được giới hạn của sản phẩm và có lộ trình nâng cấp rõ ràng.
