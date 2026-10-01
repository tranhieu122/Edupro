# BÁO CÁO DỰ ÁN HỆ THỐNG QUẢN LÝ VÀ LƯU TRỮ HỌC LIỆU TRỰC TUYẾN (EDUREPO)

---

## 1.5. CÔNG NGHỆ SỬ DỤNG

Hệ thống **EduRepo** được thiết kế và xây dựng theo tiêu chuẩn kiến trúc hiện đại, bền vững và có tính mở rộng cao, kết hợp giữa nền tảng phát triển ứng dụng doanh nghiệp chuẩn công nghiệp (**Java & Spring Boot**) với các công nghệ tiên tiến nhất hiện nay về **Trí tuệ nhân tạo (AI & RAG)**, **truyền thông thời gian thực (Real-time SSE)** và **kiến trúc Front-end hướng module (Modular Vanilla ES6)**.

---

### 1.5.1. Ngôn ngữ lập trình và Môi trường thực thi

1. **Ngôn ngữ lập trình Java (Java Development Kit - JDK 25):**
   - **Lý do lựa chọn:** Java là ngôn ngữ lập trình hướng đối tượng mạnh mẽ, có tính độc lập nền tảng cao ("Write Once, Run Anywhere"), hệ sinh thái thư viện học thuật và doanh nghiệp phong phú nhất thế giới.
   - **Tính năng hiện đại áp dụng:** Hệ thống tận dụng các tính năng mới nhất của Java hiện đại như *Pattern Matching for switch/instanceof*, *Record Classes* (dùng trong các Data Transfer Object - DTO bất biến, gọn nhẹ), *Sealed Classes*, và kiến trúc *Virtual Threads* giúp tối ưu hóa hiệu năng xử lý I/O đồng thời khi người dùng nạp file, gọi API AI hay tải tài liệu.
   - **Quản lý bộ nhớ và an toàn kiểu dữ liệu:** Sử dụng Garbage Collection thế hệ mới giúp tối ưu hóa độ trễ, kiểu dữ liệu tĩnh nghiêm ngặt (Strongly Typed) hạn chế tối đa lỗi thời gian chạy (Runtime Errors).

2. **Công cụ quản lý dự án và tự động hóa đóng gói (Apache Maven & Maven Wrapper - `mvnw`):**
   - Quản lý tập trung toàn bộ cây phụ thuộc (Dependencies), tự động tải thư viện đúng phiên bản xác định qua file [pom.xml](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/pom.xml).
   - Tích hợp công cụ **Maven Wrapper (`mvnw` / `mvnw.cmd`)** giúp mọi thành viên trong nhóm phát triển hoặc người chấm thi có thể biên dịch, chạy ứng dụng trên bất kỳ máy tính nào mà không cần cấu hình cài đặt Maven độc lập trước đó.

---

### 1.5.2. Nền tảng Backend và Frameworks

1. **Spring Boot (Phiên bản 3.5.16):**
   - Đóng vai trò là khung xương sống (Backbone Framework) của toàn bộ hệ thống.
   - Cơ chế *Auto-Configuration* và *Starter Dependencies* giúp giảm thiểu tối đa các cấu hình XML rườm rà, đẩy nhanh tốc độ triển khai ứng dụng.
   - Tích hợp máy chủ web nhúng **Apache Tomcat 10.x** hỗ trợ chuẩn Servlet 6.0 hiện đại, sẵn sàng phục vụ hàng ngàn kết nối đồng thời.

2. **Spring MVC (Model - View - Controller):**
   - Cung cấp mô hình kiến trúc phân tách rõ ràng giữa dữ liệu nghiệp vụ (Model), giao diện hiển thị người dùng (View) và tầng điều hướng logic (Controller).
   - Phục vụ đồng thời cả hai mô hình xử lý:
     - **Server-Side Rendering (SSR):** Trả về giao diện HTML hoàn chỉnh qua Thymeleaf, giúp tốc độ nạp trang ban đầu cực nhanh và tối ưu hóa SEO bài viết/tài liệu.
     - **RESTful Web Services:** Cung cấp các đầu cuối API JSON phục vụ cho trợ lý ảo EduBot, API khóa học, và cơ chế đẩy sự kiện thời gian thực (Server-Sent Events).

3. **Spring Data JPA & Hibernate ORM 6.x:**
   - Đơn giản hóa tầng truy xuất dữ liệu (Data Access Layer) bằng cách loại bỏ việc viết câu lệnh SQL thủ công dễ gây lỗi hoặc dính lỗ hổng SQL Injection.
   - Cung cấp giao diện `JpaRepository` với hàng loạt phương thức có sẵn: phân trang (`Pageable`), sắp xếp (`Sort`), truy vấn tự động qua tên hàm (Derived Query Methods) và tùy biến nâng cao qua `@Query` (JPQL/Native SQL).
   - Tối ưu hiệu năng truy vấn qua cấu hình `default_batch_fetch_size=30`, ngăn ngừa triệt để vấn đề truy vấn thừa $N+1$ thường gặp trong Hibernate.

4. **Spring Security 6.x:**
   - Hệ thống bảo mật toàn diện cấp doanh nghiệp, kiểm soát truy cập đa tầng dựa trên vai trò người dùng (Role-Based Access Control - RBAC).
   - Cơ chế bảo vệ phiên đăng nhập (Session Management) dựa trên Cookie với cờ bảo mật cao cấp: `HttpOnly=true` (chống đánh cắp Session qua tấn công XSS), `SameSite=Lax` (chống tấn công CSRF).
   - Hỗ trợ phân quyền linh hoạt cả ở tầng định tuyến URL (URL Authorization) và tầng phương thức nghiệp vụ thông qua chú thích `@PreAuthorize`.

5. **Spring Boot Starter Mail (JavaMailSender):**
   - Tích hợp giao thức SMTP bảo mật với TLS (Transport Layer Security) kết nối với máy chủ thư điện tử (Gmail SMTP / SendGrid).
   - Phục vụ cơ chế gửi mã xác thực dùng một lần (OTP) khi người dùng đăng ký tài khoản mới và khi thực hiện quy trình quên/đổi mật khẩu an toàn.

6. **Spring Boot Actuator & Micrometer Prometheus:**
   - Cung cấp tính năng giám sát hệ thống (Observability) chuẩn Production.
   - Phơi bày các endpoint kiểm tra trạng thái sức khỏe dịch vụ: Liveness Probe, Readiness Probe (kiểm tra kết nối Database MySQL và dung lượng ổ cứng lưu trữ file uploads).
   - Xuất số liệu đo lường (Metrics) hệ thống theo chuẩn định dạng Prometheus phục vụ tích hợp công cụ giám sát trực quan Grafana.

---

### 1.5.3. Hệ thống Cơ sở dữ liệu và Quản lý Lược đồ

1. **Hệ quản trị cơ sở dữ liệu quan hệ MySQL 8.x:**
   - **Lý do lựa chọn:** Khả năng lưu trữ bền vững, tuân thủ nguyên tắc ACID (Atomicity, Consistency, Isolation, Durability), tốc độ đọc ghi vượt trội, khả năng đánh chỉ mục (B-Tree, Full-Text Index) mạnh mẽ.
   - Hỗ trợ bảng mã ký tự `utf8mb4` toàn diện, đảm bảo lưu trữ chính xác tiếng Việt có dấu, các ký tự đặc biệt, công thức toán học và biểu tượng cảm xúc (Emoji).
   - Lưu trữ đa dạng kiểu dữ liệu: Quan hệ khóa ngoại (Foreign Keys), chuỗi JSON (`JSON` data type cho danh sách vector embedding, cấu hình, siêu dữ liệu chunk), và cờ kích hoạt trạng thái (Enum).

2. **Công cụ quản lý phiên bản cơ sở dữ liệu Flyway Migration:**
   - Quản lý toàn bộ vòng đời phát triển lược đồ cơ sở dữ liệu thông qua các tập tin kịch bản SQL có đánh số phiên bản tuần tự (từ `V1__initial_schema.sql` đến `V21__create_course_system.sql`).
   - Đảm bảo tính nhất quán tuyệt đối của cơ sở dữ liệu giữa tất cả môi trường (Development, Testing, Staging, Production). Khi ứng dụng khởi chạy, Flyway tự động phát hiện và áp dụng các kịch bản di chuyển mới mà không làm mất mát hay gián đoạn dữ liệu hiện có.
   - Cấu hình Hibernate `ddl-auto=validate`: Hibernate chỉ đóng vai trò kiểm tra tính tương thích giữa Entity Java và bảng trong MySQL, tuyệt đối không tự ý xóa bảng hay sửa đổi cấu trúc dữ liệu trái phép.

---

### 1.5.4. Công nghệ Frontend và Trải nghiệm Người dùng (UI/UX)

1. **Thymeleaf Template Engine 3.1.x:**
   - Công cụ tạo khuôn mẫu HTML phía máy chủ (Server-side HTML Template) hoạt động theo nguyên tắc *Natural Templates* (các file `.html` có thể mở trực tiếp trên trình duyệt mà vẫn giữ nguyên bố cục).
   - Tích hợp sâu rộng với Spring MVC và Spring Security (`thymeleaf-extras-springsecurity6`), cho phép ẩn/hiện nút bấm, menu quản trị, khối tính năng dựa trên vai trò đăng nhập thực tế của người dùng.
   - Sử dụng cơ chế phân mảnh giao diện (Layout Fragments) thông minh: chia nhỏ giao diện thành `header.html`, `sidebar.html`, `footer.html`, `document-assistant.html` giúp tái sử dụng mã nguồn và dễ bảo trì.

2. **Kiến trúc CSS thuần hiện đại (Modular Vanilla CSS & Design System):**
   - Hoàn toàn không phụ thuộc vào các thư viện bên thứ ba nặng nề (như Bootstrap hay Tailwind CDN), giúp trang web tải siêu nhanh (Zero Overhead, kích thước cực nhẹ).
   - Thiết kế theo quy chuẩn Design System với các biến CSS Tokens (CSS Variables) quản lý đồng bộ bảng màu (Primary, Success, Warning, Danger, Slate Gradients), khoảng cách (Spacing), bóng đổ (Box Shadows), và kiểu chữ hiện đại (Inter, SF Pro, sans-serif).
   - Phân cấp module CSS mạch lạc:
     - `foundation.css`: Thiết lập biến màu, reset CSS, typography cơ bản.
     - `app-shell.css`: Bố cục khung sườn, bảng điều khiển nội bộ, biểu mẫu, bảng dữ liệu.
     - `responsive.css`: Bộ quy tắc thích ứng màn hình (Desktop, Tablet, Mobile) và chế độ in ấn tài liệu.
     - Các thư mục `components/` và `pages/`: Quản lý style riêng biệt cho từng thành phần và từng trang màn hình.

3. **Vanilla JavaScript ES6+ Modules:**
   - Sử dụng chuẩn JavaScript ES Modules nguyên bản của trình duyệt (`type="module"`), nạp mã nguồn hướng module độc lập (`core.js`, `navigation.js`, `catalog.js`, `auth.js`, `document-actions.js`, `document-assistant.js`).
   - Tối ưu hóa hiệu năng nạp trang, không cần thông qua bước build phức tạp của Webpack hay Node.js.
   - Xử lý các tương tác thời gian thực: Tự động lưu bản nháp form vào LocalStorage, xử lý hiệu ứng xem trước trích dẫn khi di chuột (Citation Hover Preview), quản lý hộp thoại hội thoại AI, xác thực biểu mẫu phía client.

4. **Server-Sent Events (SSE - Real-time Communication):**
   - Công nghệ truyền thông một chiều liên tục từ Server về Client qua giao thức HTTP chuẩn (`text/event-stream`).
   - **Ưu điểm vượt trội so với WebSocket:** Nhẹ hơn đáng kể, không cần nâng cấp giao thức phức tạp, tự động kết nối lại khi mất mạng (Auto-reconnect), vượt qua mọi Proxy/Firewall của trường học và doanh nghiệp.
   - Ứng dụng trong EduRepo: Đẩy thông báo thời gian thực khi tài liệu được duyệt, khi có yêu cầu chỉnh sửa, hoặc khi hệ thống phát sinh hành động quản trị quan trọng.

---

### 1.5.5. Trí tuệ nhân tạo (AI) và Kiến trúc RAG (Retrieval-Augmented Generation)

EduRepo sở hữu phân hệ AI trợ lý học liệu **EduBot** được phát triển trên kiến trúc **RAG chuyên sâu**, giải quyết triệt để vấn đề "ảo giác thông tin" (Hallucination) thường gặp của các mô hình ngôn ngữ lớn (LLM):

1. **Mô hình Ngôn ngữ Lớn (Large Language Model - LLM):**
   - Tích hợp đa dạng nhà cung cấp thông qua giao diện tương thích OpenAI API chuẩn: **Google Gemini 1.5/2.0 Flash** (hoặc **OpenAI GPT-4o / GPT-3.5-Turbo**).
   - Đảm nhận vai trò suy luận học thuật (Academic Reasoning), tổng hợp thông tin và định dạng câu trả lời bằng tiếng Việt văn phong mạch lạc, tự nhiên.
   - Cơ chế *System Prompt Guardrails*: Bắt buộc mô hình chỉ được trả lời dựa trên tài liệu cung cấp, từ chối võ đoán khi tài liệu không chứa dữ liệu.

2. **Mô hình Vector Hóa Văn Bản (Text Embedding Model):**
   - Sử dụng **Gemini Embedding-001** (hoặc **OpenAI text-embedding-3-small / text-embedding-ada-002**).
   - Chuyển đổi các đoạn văn bản học liệu và câu hỏi của người dùng thành các vector số học đa chiều (High-dimensional Vector Space), cho phép nắm bắt trọn vẹn ngữ nghĩa thay vì chỉ so khớp từ khóa rời rạc.

3. **Công cụ Trích xuất Văn bản Tài liệu (Apache PDFBox 3.0.4 & Tesseract OCR):**
   - **Apache PDFBox:** Thư viện Java mã nguồn mở hàng đầu dùng để phân tích cấu trúc cây tập tin PDF, bóc tách toàn bộ chuỗi ký tự, tiêu đề, và phân trang tài liệu tự động.
   - **Tesseract OCR (Optical Character Recognition):** Tích hợp engine OCR nhận dạng chữ quang học cho tiếng Việt và tiếng Anh (`vie+eng`), giúp số hóa và đọc được nội dung của các tài liệu giáo trình scan dạng hình ảnh.
   - **Tiền xử lý văn bản chuyên sâu:** Xóa dấu gạch nối ngắt dòng (*Hyphenation Cleaning*), chuẩn hóa khoảng trắng, và bảo toàn nguyên vẹn các khối mã nguồn (*Code Blocks Preservation*) trong tài liệu kỹ thuật CNTT.

4. **Bộ máy Tách khối Ngữ nghĩa (Smart Semantic Chunking Engine):**
   - Thuật toán tự phát triển `DocumentChunker`: Chia văn bản tài liệu thành các khối nhỏ có kích thước tối ưu ($500 \sim 800$ ký tự).
   - Cơ chế trượt gối đầu (*Chunk Overlap* $100$ ký tự): Đảm bảo ranh giới giữa các câu và các đoạn văn không bị ngắt quãng, giữ trọn ngữ cảnh ý nghĩa cho mỗi chunk.

5. **Bộ máy Truy xuất Ngữ nghĩa (Vector Retrieval Engine & Cosine Similarity):**
   - Triển khai thuật toán tính toán độ tương đồng Cosine (Cosine Similarity) trên không gian vector, kết hợp bộ nhớ đệm (In-Memory Embedding Cache) giúp thời gian tìm kiếm Top-$K$ tài liệu tương quan đạt tốc độ miligiây.
   - Cơ chế dự phòng (*Fallback Lexical Search*): Khi dịch vụ AI bên ngoài gặp sự cố mạng hoặc hết hạn ngạch API, hệ thống tự động kích hoạt chế độ tìm kiếm văn bản truyền thống để không bao giờ làm gián đoạn trải nghiệm người dùng.

6. **OpenAI Function / Tool Calling:**
   - Trang bị cho trợ lý ảo khả năng tự động phân tích ý định và gọi các hàm nghiệp vụ thực tế trong ứng dụng: Tra cứu danh sách tài liệu hiện có trong kho theo môn học/tác giả, tra cứu thời gian thực và điều kiện thời tiết thực tế.

7. **Trích dẫn Tương tác & Xem trước đoạn trích (Interactive Citation & Snippet Preview):**
   - Thuật toán Regex nhận diện trích dẫn `[1]`, `[2]` trong câu trả lời AI, liên kết trực tiếp với metadata của chunk gốc (Tên tài liệu, trang số, đoạn trích thực tế).
   - Phía Front-end hiển thị popover xem trước sinh động ngay khi di chuột (Hover trên máy tính) hoặc chạm nhẹ (Tap trên điện thoại), kèm nút bấm mở thẳng tập tin PDF gốc.

---

### 1.5.6. An ninh mạng và Cơ chế Phòng vệ Đa lớp

1. **Mã hóa Mật khẩu Chuẩn BCrypt:**
   - Mật khẩu người dùng được băm (hash) bằng thuật toán BCrypt với Salt ngẫu nhiên và Work Factor đạt chuẩn khuyến nghị của OWASP, ngăn chặn hoàn toàn nguy cơ tấn công Rainbow Table.

2. **Xác thực OTP Email bảo mật cao:**
   - Mã OTP được băm kết hợp giá trị bí mật hệ thống (*Pepper*) qua thuật toán SHA-256 trước khi lưu vào bảng `auth_otp_tokens`. Kẻ tấn công dù chiếm được cơ sở dữ liệu cũng không thể giải mã được mã OTP đang có hiệu lực.
   - Áp dụng cơ chế thời gian sống ngắn (TTL 10 phút), giới hạn số lần nhập sai tối đa (5 lần) và thời gian chờ chống gửi lại liên tục (Cooldown 60 giây).

3. **Chống tấn công vét cạn (Anti-Brute Force Login Lockout):**
   - Theo dõi số lần đăng nhập thất bại liên tiếp của từng tài khoản. Nếu nhập sai mật khẩu quá 5 lần, tài khoản sẽ tự động bị khóa tạm thời trong 15 phút, đồng thời ghi nhận vào hệ thống nhật ký kiểm toán (Audit Log).

4. **Bảo mật Tải lên File (Safe File Upload Architecture):**
   - Kiểm tra nghiêm ngặt: Dung lượng tối đa (200MB), danh sách định dạng cho phép (PDF, DOC, DOCX), kiểm tra MIME-Type thực tế của file để chống giả mạo đuôi mở rộng.
   - Lưu trữ file trên hệ thống tệp tin ngoài thư mục web gốc (`app.upload.dir`), đổi tên file theo định danh duy nhất (UUID) để triệt tiêu hoàn toàn lỗ hổng leo thang thư mục (Path Traversal Vulnerability) và tấn công thực thi file trái phép.

---

### 1.5.7. Bảng Tổng Hợp Công Nghệ và Thư Viện

| Nhóm chức năng | Tên công nghệ / Thư viện | Phiên bản | Vai trò & Mục đích sử dụng |
| :--- | :--- | :--- | :--- |
| **Ngôn ngữ cốt lõi** | Java (JDK) | 25 | Ngôn ngữ lập trình chính cho toàn bộ nghiệp vụ Backend |
| **Build Tool** | Apache Maven Wrapper | 3.9+ | Quản lý vòng đời dự án, build và tải phụ thuộc tự động |
| **Web Framework** | Spring Boot | 3.5.16 | Khung xương ứng dụng, tự động cấu hình và nhúng Tomcat |
| **Web Layer** | Spring MVC | 6.2+ | Xử lý yêu cầu HTTP, điều phối Controller, View và REST API |
| **ORM / Data Access** | Spring Data JPA / Hibernate | 6.x | Quản lý ánh xạ quan hệ - thực thể, tự động sinh mã DAO/Repository |
| **Bảo mật** | Spring Security | 6.x | Xác thực, phân quyền đa vai trò (RBAC), phòng vệ CSRF/XSS |
| **Template Engine** | Thymeleaf & Security Extras | 3.1.5 | Tạo khuôn mẫu giao diện máy chủ, render HTML động theo quyền |
| **Cơ sở dữ liệu** | MySQL Server | 8.x | Hệ quản trị CSDL quan hệ lưu trữ dữ liệu bền vững |
| **DB Migration** | Flyway Migration | 10.x | Quản lý phiên bản và tự động di chuyển cấu trúc CSDL từ V1 đến V21 |
| **Gửi Mail** | Spring Boot Starter Mail | 3.5.x | Gửi mã xác thực OTP qua giao thức SMTP Gmail |
| **Giao diện (CSS/JS)** | Modern Vanilla CSS & ES6 JS | ES2023 | Thiết kế giao diện phẳng, chuẩn Design System, zero third-party framework |
| **Truyền thông Realtime**| Server-Sent Events (SSE) | HTTP/1.1 | Đẩy thông báo duyệt tài liệu và cập nhật hệ thống thời gian thực |
| **AI LLM API** | Gemini / OpenAI REST Client | v1beta | Mô hình ngôn ngữ lớn xử lý hội thoại thông minh và suy luận RAG |
| **Vector Embedding** | Gemini Embedding-001 | v1 | Chuyển đổi văn bản thành không gian vector ngữ nghĩa đa chiều |
| **Xử lý tài liệu** | Apache PDFBox | 3.0.4 | Trích xuất văn bản, cấu trúc trang, phục vụ bộ máy RAG |
| **Nhận dạng ảnh chữ** | Tesseract OCR | vie+eng | Nhận dạng chữ viết quang học cho tài liệu scan tiếng Việt/Anh |
| **Giám sát hệ thống** | Spring Boot Actuator | 3.5.x | Kiểm tra sức khỏe hệ thống (Health Check, Liveness, Readiness) |
| **Metrics** | Micrometer Prometheus | 1.14+ | Xuất số liệu giám sát vận hành chuẩn Prometheus |
| **Tiện ích mã nguồn** | Project Lombok | Latest | Tự động sinh Getter, Setter, Builder, Constructor giảm mã thừa |
| **Kiểm thử** | JUnit 5 & Mockito | 5.11+ | Viết kiểm thử đơn vị (Unit Test) và kiểm thử tích hợp (Integration Test) |
| **Container Testing** | Testcontainers MySQL | 1.20+ | Chạy thử nghiệm tự động với môi trường MySQL container độc lập |

---

## 1.6. TỔNG QUAN VỀ HỆ THỐNG EDUREPO

---

### 1.6.1. Bối cảnh và Lý do phát triển hệ thống

Trong kỷ nguyên chuyển đổi số giáo dục (Digital Education Transformation), khối lượng tài liệu học thuật, giáo trình, bài giảng điện tử, đề cương chi tiết và tài liệu nghiên cứu tại các trường đại học và cơ sở đào tạo ngày càng bùng nổ nhanh chóng. Tuy nhiên, thực trạng quản lý và chia sẻ học liệu tại nhiều đơn vị đào tạo hiện nay vẫn gặp phải những rào cản lớn:

1. **Phân tán và thiếu tập trung:** Tài liệu học tập nằm rải rác trên nhiều nền tảng không đồng bộ (Google Drive cá nhân, nhóm mạng xã hội, email, ổ cứng giảng viên), dẫn đến khó khăn trong việc tìm kiếm, nguy cơ mất mát dữ liệu cao.
2. **Thiếu quy trình kiểm soát chất lượng học thuật:** Nhiều tài liệu được sinh viên tải lên mạng thiếu kiểm chứng, sai lệch kiến thức hoặc vi phạm bản quyền do không có một quy trình thẩm định, bình duyệt (Peer-review/Moderation) chặt chẽ từ phía giảng viên chuyên môn.
3. **Trải nghiệm tìm kiếm kém hiệu quả:** Tìm kiếm tài liệu truyền thống phụ thuộc hoàn toàn vào việc khớp đúng từ khóa chính xác trong tên tệp (Keyword Matching). Sinh viên thường xuyên mất hàng giờ đồng hồ đọc lướt hàng chục file PDF dài hàng trăm trang chỉ để tìm kiếm một định nghĩa hoặc một phần kiến thức nhỏ.
4. **Khoảng cách giữa tài liệu tĩnh và trợ lý học tập:** Mặc dù công nghệ Trí tuệ nhân tạo (Generative AI) đã rất phổ biến, việc sử dụng các mô hình thương mại công cộng (như ChatGPT mặc định) thường xuyên dẫn đến hiện tượng "ảo giác kiến thức" (trả lời sai lệch hoặc tự bịa ra thông tin) do mô hình không được tiếp cận trực tiếp với giáo trình chuẩn của trường.

Từ thực tiễn trên, dự án **EduRepo** ra đời như một giải pháp toàn diện và đột phá. EduRepo là **Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến thế hệ mới**, đóng vai trò là một kho tri thức số trung tâm (Centralized Digital Repository), kết hợp hoàn hảo giữa **quy trình kiểm duyệt học thuật chặt chẽ** và **trợ lý học tập thông minh AI (EduBot) ứng dụng kiến trúc RAG**.

---

### 1.6.2. Mục tiêu và Phạm vi dự án

#### Mục tiêu tổng quát:
Xây dựng một nền tảng web hiện đại, an toàn và tin cậy cho phép số hóa, phân loại, kiểm duyệt, công bố và khai thác toàn bộ nguồn tài nguyên học liệu của nhà trường, đồng thời ứng dụng AI hỗ trợ sinh viên học tập, tra cứu nội dung tài liệu tức thì và minh bạch.

#### Mục tiêu cụ thể:
- **Chuẩn hóa quy trình xuất bản học liệu:** Thiết lập vòng đời tài liệu khép kín: Soạn thảo bản nháp $\rightarrow$ Nộp duyệt $\rightarrow$ Giảng viên/Ban chuyên môn thẩm định $\rightarrow$ Xuất bản chính thức.
- **Phân quyền người dùng chặt chẽ:** Quản lý rõ ràng 4 nhóm đối tượng: Quản trị viên (Admin), Người kiểm duyệt (Reviewer), Người đóng góp (Submitter), và Sinh viên/Độc giả (User).
- **Trợ lý ảo học tập thông minh (EduBot RAG):** Tự động bóc tách nội dung tập tin PDF/Scan, cho phép sinh viên hỏi đáp trực tiếp với tài liệu. Câu trả lời của AI luôn đi kèm trích dẫn số trang chính xác và tính năng di chuột xem trước nội dung gốc.
- **Tương tác thời gian thực:** Cập nhật tức thì các quyết định phê duyệt tài liệu và thông báo hệ thống qua công nghệ Server-Sent Events (SSE).
- **Hệ thống khóa học (Course Management):** Cho phép gắn kết học liệu vào các bài học trong từng khóa học cụ thể, hỗ trợ người học theo dõi tiến độ học tập bài bản.

---

### 1.6.3. Các đối tượng người dùng (Actors & Role Matrix)

Hệ thống EduRepo phân cấp người dùng thành 5 đối tượng với các quyền hạn và trách nhiệm rõ ràng:

```mermaid
graph TD
    UserAll((Người dùng))
    UserAll --> Guest[Khách vãng lai]
    UserAll --> UserRole[Sinh viên / Học viên<br>ROLE_USER]
    UserAll --> SubmitterRole[Người đóng góp / Giảng viên<br>ROLE_SUBMITTER]
    UserAll --> ReviewerRole[Ban kiểm duyệt / Chuyên viên<br>ROLE_REVIEWER]
    UserAll --> AdminRole[Quản trị viên hệ thống<br>ROLE_ADMIN]

    Guest -.->|Đăng ký / Xác thực OTP| UserRole
    UserRole -.->|Gửi đơn đăng ký đóng góp| SubmitterRole
    SubmitterRole -.->|Được phân quyền bởi Admin| ReviewerRole
```

1. **Khách vãng lai (Guest - Chưa đăng nhập):**
   - Truy cập trang chủ, xem thông tin giới thiệu hệ thống, danh mục khoa/chuyên ngành.
   - Tìm kiếm và xem thông tin tóm tắt các tài liệu học tập đã được công bố công khai.
   - Thực hiện đăng ký tài khoản mới qua xác thực mã OTP email, hoặc gửi yêu cầu đặt lại mật khẩu khi quên.

2. **Sinh viên / Người học (User - Vai trò `ROLE_USER`):**
   - Đăng nhập hệ thống, quản lý hồ sơ cá nhân (Avatar, thông tin liên lạc, đổi mật khẩu).
   - Tìm kiếm nâng cao theo khoa, môn học, bộ sưu tập, năm xuất bản.
   - Xem chi tiết và tải về các tài liệu học tập chính thống.
   - Sử dụng trợ lý ảo **EduBot** để đặt câu hỏi về nội dung giáo trình, tra cứu trích dẫn thông minh.
   - Đăng ký tham gia các khóa học, đánh dấu hoàn thành bài học và theo dõi tiến độ học tập.
   - Đánh giá (Rating), viết phản hồi (Feedback) hoặc gửi báo cáo sai phạm tài liệu tới ban quản trị.
   - Gửi yêu cầu nâng cấp tài khoản lên quyền Người đóng góp (Submitter).

3. **Người đóng góp / Giảng viên (Submitter - Vai trò `ROLE_SUBMITTER`):**
   - Sở hữu toàn bộ quyền hạn của `ROLE_USER`.
   - Tạo mới học liệu, tải lên tệp đính kèm (PDF, DOC, DOCX).
   - Cơ chế lưu bản nháp (Draft) tiện lợi, cho phép sửa đổi nhiều lần trước khi nộp chính thức.
   - Nộp tài liệu vào hàng đợi phê duyệt (Submit for Review).
   - Theo dõi trạng thái tài liệu của bản thân, nhận phản hồi góp ý từ Reviewer và thực hiện chỉnh sửa, nộp lại khi có yêu cầu (Revision Required).

4. **Ban kiểm duyệt / Chuyên môn (Reviewer - Vai trò `ROLE_REVIEWER`):**
   - Sở hữu toàn bộ quyền hạn của `ROLE_USER`.
   - Truy cập không gian làm việc chuyên biệt (Review Workspace) và hàng đợi thẩm định học liệu.
   - Xem trước nội dung tệp tài liệu trực tiếp trên trình duyệt.
   - Thực hiện các nghiệp vụ thẩm định: Phê duyệt (Approve), Yêu cầu chỉnh sửa kèm lý do chi tiết (Request Revision), hoặc Từ chối nộp (Reject).
   - Thực hiện thao tác xuất bản (Publish) tài liệu đã đạt chuẩn lên kho dữ liệu chung.

5. **Quản trị viên hệ thống (Administrator - Vai trò `ROLE_ADMIN`):**
   - Nắm toàn quyền quản trị cao nhất trên toàn bộ hệ thống.
   - Quản lý người dùng: Xem danh sách, tạo mới, khóa tài khoản, phân chia vai trò, duyệt các đơn xin cấp quyền Submitter.
   - Quản lý danh mục học thuật: Tạo mới và chỉnh sửa Khoa (Department), Danh mục môn học (Category), Bộ sưu tập tài liệu (Collection).
   - Thẩm định và xử lý các báo cáo vi phạm tài liệu (Moderation & Reports).
   - Quản lý phân hệ RAG AI: Kích hoạt quét và lập chỉ mục lại (Re-indexing) toàn bộ tài liệu PDF sang vector embedding.
   - Xem bảng điều khiển thống kê (Admin Dashboard): Tổng số tài liệu theo trạng thái, biểu đồ lượt xem/lượt tải, phân bố học liệu theo khoa, và nhật ký kiểm toán hệ thống (Audit Logs).

---

### 1.6.4. Kiến trúc Tổng thể Hệ thống (System Architecture)

EduRepo được xây dựng theo mô hình **Kiến trúc N-Tầng (Multi-Tier Architecture)** kết hợp với kiến trúc điều phối thông minh giữa cơ sở dữ liệu quan hệ, kho lưu trữ tệp tin cục bộ, công cụ AI RAG và cơ chế đẩy sự kiện thời gian thực:

```mermaid
flowchart TB
    subgraph ClientLayer ["1. TẦNG KHÁCH (CLIENT BROWSER)"]
        UI["Giao diện người dùng<br>(HTML5 + Thymeleaf SSR)"]
        JSModules["Vanilla ES6 Modules<br>(catalog.js, auth.js, assistant.js)"]
        SSEClient["SSE EventSource Client<br>(Real-time Notifications)"]
        UI --- JSModules
        UI --- SSEClient
    end

    subgraph SecurityLayer ["2. TẦNG BẢO MẬT & ĐỊNH TUYẾN (SPRING SECURITY 6)"]
        AuthFilter["UsernamePasswordFilter & Session Filter"]
        RBAC["Role-Based Access Control (@PreAuthorize)"]
        BruteForce["Anti-Brute Force Lockout & CSRF Guard"]
        AuthFilter --> RBAC --> BruteForce
    end

    subgraph ControllerLayer ["3. TẦNG ĐIỀU PHỐI (SPRING MVC CONTROLLERS)"]
        WebCtrl["Web Controllers<br>(Home, Document, Course, Review)"]
        AdminCtrl["Admin Controllers<br>(Users, Categories, Audit)"]
        ApiCtrl["REST API Controllers<br>(DocumentAssistant, Realtime SSE)"]
    end

    subgraph ServiceLayer ["4. TẦNG DỊCH VỤ NGHIỆP VỤ (BUSINESS LOGIC LAYER)"]
        DocService["DocumentService & WorkflowEngine"]
        UserService["UserService & OtpEmailService"]
        CourseService["CourseService & ProgressTracker"]
        RealtimeService["RealtimeEmitterService (SSE)"]
        
        subgraph AISubsystem ["Phân hệ AI RAG Engine"]
            Ingestion["Doc Ingestion & PDFBox / OCR"]
            Chunker["DocumentChunker (Overlap 100)"]
            Retriever["RetrievalService (Cosine Similarity)"]
            ContextBld["ContextBuilder & Prompt Rules"]
            LLMClient["OpenAIService (Gemini / GPT)"]
            Ingestion --> Chunker --> Retriever --> ContextBld --> LLMClient
        end
    end

    subgraph DataLayer ["5. TẦNG TRUY XUẤT DỮ LIỆU & LƯU TRỮ (DATA PERSISTENCE)"]
        JPARepo["Spring Data JPA Repositories"]
        MySQL[("MySQL 8.x Database<br>(Tables, Chunks, Embeddings, Logs)")]
        Flyway["Flyway Migration (V1 - V21)"]
        FileStorage[("Hệ thống Tệp cục bộ<br>(Safe Uploads Storage)")]
        
        JPARepo --> MySQL
        Flyway -.->|Kiểm soát lược đồ| MySQL
        DocService -.->|Lưu tệp an toàn| FileStorage
    end

    ClientLayer ==> SecurityLayer
    SecurityLayer ==> ControllerLayer
    ControllerLayer ==> ServiceLayer
    ServiceLayer ==> DataLayer
```

#### Phân tích luồng dữ liệu 5 tầng:
1. **Tầng Khách (Client Layer):** Gửi yêu cầu thông qua giao thức HTTP/HTTPS. Trình duyệt nhận về mã HTML đã được dựng sẵn kèm mã CSS và JavaScript module tối ưu. Kết nối một đường dẫn SSE liên tục tới server để nhận thông báo mới nhất.
2. **Tầng Bảo mật (Security Layer):** Spring Security 6 đánh chặn toàn bộ request. Xác định phiên đăng nhập thông qua Cookie an toàn, kiểm tra số lần đăng nhập sai, đối chiếu quyền hạn (Role) với đường dẫn được yêu cầu.
3. **Tầng Điều phối (Controller Layer):** Tiếp nhận dữ liệu biểu mẫu (Form submission) hoặc yêu cầu JSON, thực hiện xác thực tính hợp lệ của dữ liệu đầu vào qua `@Valid`, sau đó gọi các Service nghiệp vụ tương ứng.
4. **Tầng Nghiệp vụ (Service Layer):** Trái tim của hệ thống, hiện thực hóa các quy tắc: Kiểm duyệt học liệu theo máy trạng thái, mã hóa mật khẩu, sinh OTP, đóng gói ngữ cảnh cho AI, tính toán độ tương đồng vector, và phân phát sự kiện realtime.
5. **Tầng Dữ liệu & Lưu trữ (Data Persistence Layer):** Sử dụng JPA Repository để đọc/ghi vào MySQL; lưu trữ các tập tin tải lên vào phân vùng đĩa cứng an toàn ngoài web root; Flyway đảm bảo tính toàn vẹn của lược đồ dữ liệu.

---

### 1.6.5. Các Phân hệ Chức năng Chính của EduRepo

Hệ thống EduRepo được cấu thành từ 7 phân hệ chức năng hoàn chỉnh:

```
EduRepo System
├── 1. Phân hệ Xác thực & An ninh (Auth & Security)
├── 2. Phân hệ Quản lý Học liệu số (Document Repository)
├── 3. Phân hệ Quy trình Thẩm định & Xuất bản (Review Workflow)
├── 4. Phân hệ Khóa học & Lộ trình Đào tạo (Course System)
├── 5. Phân hệ Tương tác Thời gian thực (Real-time SSE & Notifications)
├── 6. Phân hệ Trợ lý Học tập Thông minh (AI EduBot & RAG Engine)
└── 7. Phân hệ Quản trị Hệ thống & Giám sát (Admin & Observability)
```

#### 1. Phân hệ Xác thực và An ninh (Auth & Security Module):
- Đăng nhập, đăng xuất, tự động ghi nhớ phiên an toàn.
- Đăng ký tài khoản sinh viên với bước xác minh mã OTP 6 số gửi qua hộp thư Gmail cá nhân.
- Khôi phục mật khẩu bảo mật qua liên kết email OTP có thời hạn và mã hóa SHA-256 + Pepper.
- Tự động khóa tài khoản tạm thời 15 phút nếu phát hiện hành vi tấn công vét cạn (nhập sai mật khẩu liên tiếp 5 lần).
- Quản lý hồ sơ người dùng: Thay đổi ảnh đại diện (Avatar), cập nhật thông tin cá nhân, đổi mật khẩu và chức năng yêu cầu xóa tài khoản theo chuẩn bảo mật GDPR.

#### 2. Phân hệ Quản lý Học liệu số (Document Management Module):
- Cho phép người dùng đóng góp tải lên tài liệu học tập kèm siêu dữ liệu phong phú: Tiêu đề, tóm tắt nội dung, khoa/bộ môn, danh mục học liệu, bộ sưu tập, năm xuất bản, tác giả và các từ khóa (Tags).
- Hỗ trợ lưu bản nháp tạm thời (Draft), tự động giữ dữ liệu biểu mẫu trên trình duyệt chống mất thông tin khi sự cố mạng xảy ra.
- Hệ thống tệp tải lên được kiểm tra định dạng (PDF/DOCX), dung lượng, quét mã độc và phân định đường dẫn lưu trữ an toàn.
- Tìm kiếm nâng cao kết hợp bộ lọc đa tiêu chí: Lọc theo danh mục, khoa, tác giả, sắp xếp theo ngày công bố, lượt tải nhiều nhất, lượt đánh giá cao nhất.
- Đánh giá chất lượng tài liệu (1 đến 5 sao), gửi bình luận phản hồi và tải về tài liệu kèm bộ đếm thống kê tự động.

#### 3. Phân hệ Quy trình Thẩm định & Xuất bản (Review & Workflow Module):
- Quản lý vòng đời tài liệu học thuật theo máy trạng thái hữu hạn (Finite State Machine):
  $$\text{DRAFT} \longrightarrow \text{SUBMITTED} \longrightarrow \begin{cases} \text{APPROVED} \longrightarrow \text{PUBLISHED} \\ \text{REVISION\_REQUIRED} \longrightarrow \text{RESUBMITTED} \\ \text{REJECTED} \end{cases}$$
- Hàng đợi thẩm định (Review Queue) dành riêng cho Reviewer và Admin, hiển thị danh sách tài liệu chờ duyệt kèm thứ tự ưu tiên.
- Cho phép xem trước tệp tài liệu ngay trên giao diện web trước khi đưa ra quyết định.
- Hộp thoại phản hồi thẩm định: Reviewer ghi chú rõ ràng các điểm cần chỉnh sửa (nếu yêu cầu sửa đổi) hoặc lý do từ chối (nếu không đạt chuẩn).
- Toàn bộ lịch sử duyệt được lưu trữ vĩnh viễn trong bảng `approval_history` để phục vụ công tác thanh tra, hậu kiểm.

#### 4. Phân hệ Khóa học & Lộ trình Đào tạo (Course System Module):
- Tổ chức học liệu thành các khóa học hoàn chỉnh (Courses) theo từng chuyên ngành.
- Khóa học được cấu trúc theo mô hình phân cấp: Khóa học $\rightarrow$ Các học phần/Chương (Modules) $\rightarrow$ Các bài học chi tiết (Lessons) $\rightarrow$ Học liệu đính kèm.
- Sinh viên có thể đăng ký tham gia khóa học, đánh dấu bài học đã hoàn thành và hệ thống tự động tính toán tỷ lệ phần trăm tiến độ học tập (Progress Tracking) trực quan.

#### 5. Phân hệ Tương tác Thời gian thực (Real-time SSE & Notification Module):
- Triển khai cơ chế Server-Sent Events (SSE) giúp máy chủ tự động đẩy thông báo xuống trình duyệt của người dùng mà không cần người dùng phải bấm F5 (tải lại trang).
- Thông báo tức thì khi:
  - Tài liệu của Submitter được phê duyệt hoặc bị yêu cầu sửa đổi.
  - Có tài liệu mới được xuất bản trong khoa/bộ môn của người dùng.
  - Admin nhận được yêu cầu nâng quyền Submitter từ sinh viên hoặc có báo cáo vi phạm nội dung mới.
- Hộp thư thông báo cá nhân lưu trữ lịch sử các thông báo, hỗ trợ đánh dấu đã đọc hoặc xóa thông báo.

#### 6. Phân hệ Trợ lý Học tập Thông minh (AI EduBot RAG Module):
- Tự động lập chỉ mục văn bản: Khi một tài liệu PDF được xuất bản (`PUBLISHED`), hệ thống chạy tiến trình trích xuất nội dung (PDFBox/Tesseract), cắt chunk ngữ nghĩa (500–800 ký tự có overlap 100), tính toán vector embedding và lưu vào cơ sở dữ liệu.
- Phân tích câu hỏi người dùng: Tự động phân loại câu hỏi (Tìm kiếm danh mục tài liệu hay Hỏi sâu nội dung kiến thức).
- Cơ chế RAG chính xác cao:
  1. Vector hóa câu hỏi của người học.
  2. Tìm kiếm Top-$K$ đoạn trích có độ tương đồng Cosine cao nhất trong kho học liệu.
  3. Xây dựng ngữ cảnh kèm chỉ dẫn chống ảo giác nghiêm ngặt gửi đến mô hình LLM (Gemini Flash).
  4. Trả về câu trả lời hoàn chỉnh kèm mã định danh trích dẫn `[1]`, `[2]`.
- Tính năng tương tác xem trước trích dẫn (Hover Citation Preview): Người học chỉ cần di chuột qua số trích dẫn, giao diện sẽ hiển thị ngay trích đoạn tài liệu gốc và số trang, bấm vào để mở ngay tệp gốc.
- Tích hợp Tool Calling: Chatbot có thể tự động tra cứu danh sách học liệu thực tế trong hệ thống, cập nhật thông tin thời gian thực.

#### 7. Phân hệ Quản trị Hệ thống và Giám sát (Admin & Observability Module):
- Quản lý tài khoản toàn hệ thống: Xem danh sách, phân quyền (Role Assignment), khóa/mở khóa tài khoản người dùng.
- Xét duyệt các đơn xin nâng cấp vai trò thành Submitter của sinh viên.
- Quản lý danh mục học thuật: Thêm, sửa, kích hoạt lại Khoa, Bộ môn, Danh mục học liệu, Bộ sưu tập.
- Xử lý các báo cáo vi phạm bản quyền hoặc nội dung không phù hợp do sinh viên gửi lên.
- Dashboard báo cáo trực quan: Biểu đồ số lượng học liệu theo trạng thái, bảng xếp hạng tài liệu được quan tâm nhiều nhất, thống kê lượt truy cập theo thời gian.
- Quản lý chỉ mục RAG: Cho phép Admin kích hoạt tiến trình tạo lại embedding cho toàn bộ kho tài liệu chỉ bằng một nút bấm.
- Nhật ký kiểm toán (Audit Logs): Lưu vết chi tiết từng hành động nhạy cảm trong hệ thống (Người thực hiện, vai trò, hành vi, đối tượng tác động, địa chỉ IP và thời điểm thực hiện).

---

### 1.6.6. Quy trình Nghiệp vụ Cốt lõi (Core Business Workflows)

#### 1. Quy trình Vòng đời Học liệu (Document Lifecycle Workflow):

```mermaid
sequenceDiagram
    autonumber
    actor S as Người đóng góp (Submitter)
    participant C as Controller & UploadService
    participant DB as MySQL & Storage
    actor R as Ban kiểm duyệt (Reviewer)
    participant AI as AI Ingestion Pipeline
    actor U as Sinh viên (User)

    S->>C: Tải lên tệp (PDF/DOCX) + Nhập thông tin học liệu
    C->>DB: Lưu file vào ổ cứng & Tạo bản ghi DRAFT
    S->>C: Xác nhận "Gửi duyệt" (Submit for Review)
    C->>DB: Cập nhật trạng thái sang SUBMITTED
    C-->>R: Thông báo tài liệu mới trong Review Queue (qua SSE)
    
    R->>C: Mở xem trước tệp tài liệu & thẩm định nội dung
    alt Yêu cầu chỉnh sửa (Revision Required)
        R->>C: Gửi phản hồi yêu cầu sửa + Ghi chú chi tiết
        C->>DB: Cập nhật trạng thái REVISION_REQUIRED
        C-->>S: Thông báo SSE: Cần chỉnh sửa tài liệu
        S->>C: Cập nhật tệp mới / nội dung -> Nộp lại (SUBMITTED)
    else Từ chối (Rejected)
        R->>C: Đưa ra lý do từ chối
        C->>DB: Cập nhật trạng thái REJECTED
    else Phê duyệt (Approved)
        R->>C: Xác nhận phê duyệt (APPROVED)
        R->>C: Thực hiện "Công bố" (Publish)
        C->>DB: Cập nhật trạng thái PUBLISHED
        C-->>S: Thông báo SSE: Tài liệu đã được xuất bản!
        
        par Kích hoạt AI Indexing tự động
            C->>AI: Kích hoạt DocumentIndexingService
            AI->>DB: Đọc file PDF -> Tách Chunks -> Sinh Embeddings -> Lưu document_chunks
        and Phục vụ người học
            U->>C: Tìm kiếm, xem chi tiết & Tải tài liệu về máy
        end
    end
```

#### 2. Quy trình Hỏi đáp RAG Thông minh chống ảo giác (EduBot Q&A Workflow):

```mermaid
sequenceDiagram
    autonumber
    actor U as Sinh viên (User)
    participant F as Giao diện Web (Assistant JS)
    participant Ctrl as DocumentAssistantController
    participant RAG as RetrievalService & Chunker
    participant DB as MySQL (document_chunks)
    participant LLM as Mô hình LLM (Gemini Flash API)

    U->>F: Nhập câu hỏi (Ví dụ: "Mô hình OSI có mấy tầng?")
    F->>Ctrl: Gửi HTTP GET /api/document-assistant?query=...
    Ctrl->>RAG: Chuyển đổi câu hỏi thành Vector Embedding
    RAG->>DB: Truy vấn Cosine Similarity trên bảng document_chunks
    DB-->>RAG: Trả về Top-K đoạn trích liên quan nhất (kèm số trang, tên tài liệu)
    
    RAG->>Ctrl: Đóng gói ContextBuilder (Kèm quy tắc bắt buộc trích dẫn [1], [2])
    Ctrl->>LLM: Gửi Prompt: [Ngữ cảnh tài liệu] + [Câu hỏi của người học]
    LLM-->>Ctrl: Trả về câu trả lời đã tổng hợp kèm ký hiệu [1], [2]
    
    Ctrl-->>F: Trả về JSON: answer + danh sách sources (chunkId, snippet, pageNumber)
    F->>F: Regex chuyển [1], [2] thành Interactive Citation Badges
    F-->>U: Hiển thị câu trả lời trên khung chat
    
    U->>F: Di chuột (Hover) lên số [1]
    F-->>U: Hiển thị Tooltip Popover xem trước đoạn trích trong tài liệu gốc & Nút xem file
```

---

### 1.6.7. Điểm Nổi Bật và Giá Trị Thực Tiễn của EduRepo

So với các hệ sinh thái chia sẻ tài liệu trực tuyến thông thường, hệ thống **EduRepo** sở hữu những ưu thế vượt trội mang tính đột phá:

1. **Ứng dụng AI RAG Thực thụ và Minh bạch:**
   - Không đơn thuần là chatbot trả lời chung chung, EduBot trả lời dựa trên nội dung thực tế của chính các tài liệu được khoa công nhận, giải quyết triệt để vấn đề "ảo giác thông tin".
   - Tính năng **Interactive Hover Citation Preview** cho phép người học kiểm chứng nguồn gốc câu trả lời ngay lập tức mà không cần mở toàn bộ file, tạo dựng niềm tin học thuật cao nhất.

2. **Quy trình Kiểm duyệt Chuẩn mực:**
   - Ngăn chặn hoàn toàn việc rác hóa tài liệu học tập. Mọi học liệu xuất hiện trước mắt sinh viên đều đã trải qua khâu thẩm định nghiêm túc của đội ngũ chuyên môn, có lưu vết lịch sử phê duyệt minh bạch.

3. **Kiến trúc Tinh gọn, Hiệu năng Vượt trội:**
   - Hệ thống được tối ưu hóa sâu: Sử dụng Front-end Vanilla CSS/JS thuần túy không thư viện cồng kềnh, phân trang cơ sở dữ liệu thông minh, bộ nhớ đệm Vector Embedding và truyền thông thời gian thực Server-Sent Events cực nhẹ, giúp hệ thống hoạt động mượt mà ngay cả trên máy chủ có cấu hình khiêm tốn.

4. **Bảo mật và Độ bền vững Cấp Doanh nghiệp:**
   - Áp dụng đầy đủ các chuẩn mực bảo mật của OWASP: Mã hóa mật khẩu BCrypt, xác thực OTP email SHA-256 + Pepper, cơ chế chống tấn công vét cạn mật khẩu, kiểm tra file tải lên chống leo thang thư mục, và quản lý di chuyển cơ sở dữ liệu bền bỉ qua Flyway.

5. **Giá trị Ứng dụng Thực tiễn To lớn:**
   - EduRepo sẵn sàng đưa vào áp dụng thực tế tại các trường đại học, cao đẳng, viện nghiên cứu hoặc các trung tâm đào tạo để số hóa toàn diện kho học liệu, nâng cao chất lượng tự học của sinh viên và giảm tải áp lực hỗ trợ học tập cho giảng viên.
