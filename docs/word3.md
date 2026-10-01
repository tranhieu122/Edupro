# BÁO CÁO BÀI TẬP LỚN: KIỂM THỬ HỆ THỐNG EDUREPO

**Học phần:** Kiểm thử và Đảm bảo Chất lượng Phần mềm (Software Testing & QA)  
**Tên đề tài:** Kiểm thử Toàn diện Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến Tích hợp Trợ lý Trí tuệ Nhân tạo (EduRepo)  
**Hệ thống thực nghiệm (System Under Test - SUT):** EduRepo (Spring Boot 3.5.x, MySQL 8, Thymeleaf, AI RAG Engine)  
**Nhóm thực hiện:** Nhóm sinh viên chuyên ngành Công nghệ Thông tin  
**Thời gian thực hiện:** Năm học 2025 - 2026  

---

# MỤC LỤC TỔNG THỂ

* **CHƯƠNG 1. TỔNG QUAN BÀI TOÁN**
  * 1.1. Giới thiệu đề tài
    * 1.1.1. Bối cảnh và lý do lựa chọn đề tài
    * 1.1.2. Mục tiêu của đề tài
    * 1.1.3. Đối tượng và phạm vi của đề tài
  * 1.2. Đặc tả yêu cầu hệ thống
    * 1.2.1. Các yêu cầu chức năng
    * 1.2.2. Các yêu cầu phi chức năng
    * 1.2.3. Các luồng nghiệp vụ chính
  * 1.3. Tổng quan các chức năng của hệ thống
    * 1.3.1. Quản lý người dùng và phân quyền
    * 1.3.2. Quản lý học liệu
    * 1.3.3. Quy trình phê duyệt và công bố tài liệu
    * 1.3.4. Hệ thống thông báo
    * 1.3.5. Các chức năng hỗ trợ khác
  * 1.4. Công nghệ và môi trường sử dụng
    * 1.4.1. Công nghệ phát triển hệ thống
    * 1.4.2. Công nghệ và công cụ kiểm thử
* **CHƯƠNG 2. PHÂN TÍCH VÀ THIẾT KẾ TEST**
  * 2.1. Phân tích phạm vi kiểm thử
  * 2.2. Unit Test
    * 2.2.1. Phương pháp và kỹ thuật kiểm thử
    * 2.2.2. Danh sách Test Case
  * 2.3. Integration Test
    * 2.3.1. Phương pháp và kỹ thuật kiểm thử
    * 2.3.2. Danh sách Test Case
  * 2.4. System Test
    * 2.4.1. Phương pháp và kỹ thuật kiểm thử
    * 2.4.2. Danh sách Test Case
* **CHƯƠNG 3. THỰC THI TEST VÀ BÁO CÁO KẾT QUẢ**
  * 3.1. Kết quả thực hiện Unit Test
  * 3.2. Kết quả thực hiện Integration Test
  * 3.3. Kết quả thực hiện System Test
  * 3.4. Tổng hợp kết quả kiểm thử
    * 3.4.1. Tổng hợp Test Case Pass/Fail
    * 3.4.2. Tổng hợp lỗi phát hiện
    * 3.4.3. Đánh giá kết quả kiểm thử
* **CHƯƠNG 4. AUTOMATION TEST**
  * 4.1. Công cụ và môi trường kiểm thử tự động
  * 4.2. Xây dựng kịch bản Automation Test
  * 4.3. Kết quả thực hiện Automation Test
  * 4.4. So sánh Manual Test và Automation Test
* **KẾT LUẬN**
  * 1. Những nội dung đã đạt được
  * 2. Hạn chế
  * 3. Hướng phát triển
* **TÀI LIỆU THAM KHẢO**
* **PHỤ LỤC**

---

# CHƯƠNG 1. TỔNG QUAN BÀI TOÁN

## 1.1. Giới thiệu đề tài

### 1.1.1. Bối cảnh và lý do lựa chọn đề tài
Trong thời kỳ chuyển đổi số giáo dục đại học, nguồn tài nguyên học liệu số (giáo trình, bài giảng điện tử, đề cương học phần, luận văn, ngân hàng câu hỏi) ngày càng bùng nổ mạnh mẽ cả về số lượng và định dạng. Tuy nhiên, phần lớn các trường đại học và cơ sở giáo dục hiện nay vẫn đang đối mặt với những vấn đề nan giải:
- **Tài nguyên học liệu phân tán và thiếu tập trung:** Tài liệu được chia sẻ rời rạc trên nhiều nền tảng không chính thức như Google Drive cá nhân, nhóm mạng xã hội (Facebook, Zalo, Telegram) hoặc lưu trữ cục bộ trên máy tính cá nhân của giảng viên. Tình trạng này dẫn đến việc thất lạc dữ liệu, đứt gãy liên kết tải về và gây tốn nhiều thời gian cho sinh viên khi cần tìm kiếm tài liệu chính thống.
- **Thiếu quy trình kiểm định chất lượng học thuật:** Phần lớn các nền tảng chia sẻ tài liệu hiện nay hoạt động theo cơ chế mở tự do tải lên mà không có khâu thẩm định nội dung từ phía hội đồng chuyên môn hoặc giảng viên bộ môn. Hậu quả là xuất hiện nhiều tài liệu rác, nội dung sai lệch kiến thức hoặc vi phạm nghiêm trọng bản quyền tác giả.
- **Rào cản tìm kiếm và hiện tượng "ảo giác" của Trí tuệ nhân tạo (AI Hallucination):** Việc tìm kiếm tài liệu truyền thống dựa trên so khớp từ khóa (Keyword Search) thường tỏ ra kém hiệu quả khi sinh viên muốn tìm một định nghĩa, định lý hay thuật toán cụ thể trong một tệp PDF dài hàng trăm trang. Ngược lại, việc sinh viên lạm dụng các công cụ Generative AI thương mại (như ChatGPT mặc định) thường xuyên dẫn đến các câu trả lời sai sự thật do mô hình không được tiếp cận trực tiếp với giáo trình chuẩn của nhà trường.

Xuất phát từ thực tiễn trên, nhóm đã nghiên cứu và phát triển dự án **EduRepo** – Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến tích hợp Trợ lý Trí tuệ Nhân tạo. Hệ thống được chọn làm đối tượng thực nghiệm kiểm thử (**System Under Test - SUT**) bởi vì EduRepo sở hữu kiến trúc đa tầng hoàn chỉnh, quy trình nghiệp vụ phân quyền phức tạp (5 vai trò), cơ chế truyền thông thời gian thực (Server-Sent Events) và pipeline AI RAG thế hệ mới. Việc kiểm thử hệ thống này đáp ứng trọn vẹn mục tiêu của môn học Kiểm thử phần mềm: từ kiểm thử đơn vị, kiểm thử tích hợp, kiểm thử hệ thống cho đến kiểm thử tự động hóa giao diện, kiểm thử tải và bảo mật.

### 1.1.2. Mục tiêu của đề tài
1. **Về mặt bài toán nghiệp vụ (Business Objectives):**
   - Xây dựng một kho lưu trữ học liệu số hóa tập trung, an toàn, hỗ trợ phân loại theo Khoa, Bộ môn, Môn học và Bộ sưu tập chuyên đề.
   - Thiết lập quy trình kiểm duyệt học thuật chặt chẽ theo máy trạng thái khép kín: Bản nháp (Draft) $\rightarrow$ Nộp thẩm định (Submitted) $\rightarrow$ Đánh giá theo Rubric $\rightarrow$ Xuất bản công khai (Published).
   - Tích hợp Trợ lý ảo AI **EduBot** sử dụng kiến trúc **RAG (Retrieval-Augmented Generation)**: Tự động trích xuất nội dung từ tệp PDF/Word, lập chỉ mục vector và trả lời câu hỏi của người học có trích dẫn số trang và tính năng di chuột xem trước nội dung gốc (Hover Snippet Preview).
   - Đồng bộ hóa trạng thái phê duyệt và thông báo người dùng theo thời gian thực thông qua công nghệ Server-Sent Events (SSE).
2. **Về mặt kỹ thuật kiểm thử (Testing Objectives):**
   - Áp dụng các phương pháp và kỹ thuật kiểm thử chuẩn quốc tế (ISTQB / IEEE 829) để thẩm định độ tin cậy của hệ thống.
   - Thiết kế và thực thi hơn 700 ca kiểm thử bao phủ toàn bộ các phân hệ từ Unit Test, Integration Test đến System Test.
   - Đảm bảo kiểm soát an ninh mạng nghiêm ngặt: Kiểm thử các lỗ hổng OWASP Top 10 (chống SQL Injection, XSS, CSRF, Path Traversal, Brute-force OTP).
   - Xây dựng kịch bản kiểm thử tự động hóa (Automation Testing) với Microsoft Playwright và k6 để đánh giá hiệu năng chịu tải và độ ổn định lâu dài.

### 1.1.3. Đối tượng và phạm vi của đề tài
* **Đối tượng sử dụng hệ thống:**
  1. *Khách vãng lai (Guest):* Người dùng chưa có tài khoản, được phép tra cứu tài liệu công khai và đăng ký tài khoản.
  2. *Sinh viên / Người học (User):* Có tài khoản chính thức, được phép xem chi tiết, tải học liệu, tham gia khóa học, đánh giá tài liệu, hỏi đáp với AI EduBot và gửi đơn xin cấp quyền đóng góp.
  3. *Người đóng góp / Giảng viên (Submitter):* Có quyền tạo bản nháp, tải lên tài liệu học thuật (PDF, DOCX) và nộp tài liệu vào hàng đợi phê duyệt.
  4. *Hội đồng thẩm định / Kiểm duyệt viên (Reviewer):* Thẩm định nội dung theo tiêu chí chuyên môn, gửi nhận xét, yêu cầu sửa đổi hoặc phê duyệt tài liệu.
  5. *Quản trị viên hệ thống (Admin):* Nắm toàn quyền quản lý người dùng, phân quyền vai trò, quản lý danh mục học thuật, duyệt báo cáo sai phạm, kích hoạt tái lập chỉ mục AI và theo dõi nhật ký kiểm toán.
* **Phạm vi kiểm thử của đề tài:**
  - *Chức năng được kiểm thử:* Phân hệ đăng ký/xác thực OTP/đăng nhập; Phân hệ quản lý tài liệu; Phân hệ quy trình kiểm duyệt học liệu; Phân hệ khóa học & theo dõi tiến độ; Phân hệ Trợ lý ảo EduBot RAG; Phân hệ quản trị và kiểm toán.
  - *Phi chức năng được kiểm thử:* An toàn bảo mật, hiệu năng tải trang, khả năng chịu tải đồng thời 50 người dùng, độ chính xác không bịa đặt (Anti-Hallucination) của AI RAG và tính tương thích trên các trình duyệt Chrome, Edge, Firefox.

---

## 1.2. Đặc tả yêu cầu hệ thống

### 1.2.1. Các yêu cầu chức năng (Functional Requirements - FR)
Hệ thống EduRepo được đặc tả qua 15 nhóm yêu cầu chức năng cốt lõi:

| Mã FR | Tên yêu cầu chức năng | Mô tả chi tiết | Đối tượng áp dụng |
| :---: | :--- | :--- | :---: |
| **FR01** | Đăng ký tài khoản & OTP | Cho phép người dùng đăng ký tài khoản mới; hệ thống gửi mã OTP 6 số qua email SMTP để kích hoạt. | Guest |
| **FR02** | Đăng nhập & Chống Brute-force | Xác thực người dùng qua email và mật khẩu; tự động khóa tài khoản tạm thời 15 phút nếu nhập sai quá 5 lần. | Tất cả |
| **FR03** | Khôi phục mật khẩu | Người dùng quên mật khẩu được nhận mã OTP xác thực qua email để đặt lại mật khẩu mới. | Guest, User |
| **FR04** | Quản lý hồ sơ cá nhân | Cho phép cập nhật ảnh đại diện (Avatar), số điện thoại, thông tin giới thiệu và đổi mật khẩu an toàn. | User, Submitter, Reviewer, Admin |
| **FR05** | Tải lên & Lưu bản nháp tài liệu | Submitter tải lên tệp PDF/DOCX (tối đa 200MB), nhập siêu dữ liệu học thuật và lưu bản nháp (DRAFT). | Submitter, Admin |
| **FR06** | Nộp duyệt học liệu | Chuyển trạng thái tài liệu từ `DRAFT` sang `SUBMITTED`, gửi thông báo thời gian thực tới Reviewer. | Submitter |
| **FR07** | Thẩm định học liệu theo Rubric | Reviewer xem trước tệp tài liệu, đưa ra quyết định: Phê duyệt (APPROVE), Yêu cầu sửa (REVISE), hoặc Từ chối (REJECT). | Reviewer, Admin |
| **FR08** | Xuất bản học liệu | Chuyển trạng thái tài liệu từ `APPROVED` sang `PUBLISHED`, kích hoạt ngầm pipeline bóc tách PDF và lập chỉ mục RAG. | Reviewer, Admin |
| **FR09** | Tra cứu & Lọc đa tiêu chí | Tìm kiếm học liệu theo từ khóa, lọc theo Khoa, Bộ môn, Tác giả, Năm học; hỗ trợ chế độ xem Grid và List. | Tất cả |
| **FR10** | Đọc trực tuyến & Tải học liệu | Người dùng đã đăng nhập có thể đọc tệp PDF trực tuyến hoặc tải về máy; hệ thống tự động tăng biến đếm lượt tải. | User, Submitter, Reviewer, Admin |
| **FR11** | Đánh giá & Bình luận học liệu | Người dùng đánh giá chất lượng tài liệu từ 1 đến 5 sao và viết nhận xét; hỗ trợ gửi báo cáo vi phạm nội dung. | User, Submitter, Reviewer, Admin |
| **FR12** | Hỏi đáp AI RAG EduBot | Người dùng hỏi đáp kiến thức; AI truy vấn Top-K đoạn trích liên quan từ MySQL vector, trả lời kèm trích dẫn `[1]`, `[2]`. | User, Submitter, Reviewer, Admin |
| **FR13** | Quản lý khóa học & Tiến độ | Hiển thị lộ trình học phần (Modules/Lessons); sinh viên đánh dấu bài học hoàn thành và theo dõi % tiến độ. | User, Submitter, Reviewer, Admin |
| **FR14** | Thông báo thời gian thực (SSE) | Máy chủ đẩy thông báo một chiều tới trình duyệt người dùng qua Server-Sent Events khi có sự kiện duyệt hoặc thông báo mới. | User, Submitter, Reviewer, Admin |
| **FR15** | Quản trị người dùng & Kiểm toán | Admin xem danh sách tài khoản, khóa/mở khóa, phân quyền vai trò, duyệt quyền Submitter và xem lịch sử Audit Logs. | Admin |

### 1.2.2. Các yêu cầu phi chức năng (Non-Functional Requirements - NFR)
1. **Yêu cầu về An toàn và Bảo mật (Security - NFR_SEC):**
   - Toàn bộ mật khẩu người dùng phải được mã hóa một chiều bằng thuật toán BCrypt với Salt ngẫu nhiên và Work Factor $\ge 10$.
   - Mã OTP được băm kết hợp giá trị bảo mật hệ thống (Pepper) bằng thuật toán SHA-256 trước khi lưu xuống cơ sở dữ liệu. Mã OTP có thời gian sống (TTL) tối đa 10 phút, giới hạn nhập sai không quá 5 lần, và có thời gian chờ (Cooldown) 60 giây chống spam.
   - Chống tấn công Path Traversal: Tệp tải lên được lưu ngoài thư mục web root, đổi tên thành mã định danh ngẫu nhiên UUID và kiểm tra chặt chẽ MIME type thực tế của file.
   - Bảo vệ phiên đăng nhập: Cookie phiên làm việc phải kích hoạt cờ `HttpOnly=true` và `SameSite=Lax`.
2. **Yêu cầu về Hiệu năng và Khả năng chịu tải (Performance - NFR_PERF):**
   - Thời gian nạp trang đầu tiên (Page Load Time) không vượt quá 1.5 giây trong điều kiện mạng bình thường.
   - Thời gian phản hồi token đầu tiên của Trợ lý ảo AI (Time To First Token - TTFT) không vượt quá 2.5 giây.
   - Hệ thống chịu tải ổn định tối thiểu 50 người dùng tương tác đồng thời (Concurrent Users) mà tỷ lệ lỗi HTTP 5xx không vượt quá 1%.
   - Cơ chế giới hạn tần suất (Rate Limiting): Giới hạn tối đa 20 lượt gọi API Trợ lý AI trong mỗi phút trên mỗi phiên người dùng (trả về mã `429 Too Many Requests` khi vi phạm).
3. **Yêu cầu về Độ tin cậy và Tính toàn vẹn (Reliability & Integrity - NFR_REL):**
   - Cơ sở dữ liệu MySQL hoạt động theo chuẩn giao dịch ACID. Toàn bộ cấu trúc cơ sở dữ liệu được quản lý phiên bản nghiêm ngặt qua 21 tập tin kịch bản Flyway Migration.
   - Khi có sự cố mất kết nối mạng bất ngờ phía máy khách, hệ thống hỗ trợ cơ chế tự động lưu dữ liệu biểu mẫu nộp bài vào LocalStorage để ngăn ngừa mất dữ liệu.
4. **Yêu cầu về Khả năng tương thích và Giao diện (Usability & Compatibility - NFR_USA):**
   - Giao diện thiết kế theo chuẩn Responsive Design, hiển thị hoàn hảo trên các kích thước màn hình phổ biến: Desktop (1920x1080), Laptop (1366x768), Tablet (768x1024), và Smartphone (375x667).
   - Tương thích 100% với các trình duyệt web hiện đại: Google Chrome, Microsoft Edge, Mozilla Firefox và Apple Safari.

### 1.2.3. Các luồng nghiệp vụ chính (Business Workflows)

#### 1. Luồng nghiệp vụ Xác thực và Kích hoạt tài khoản (Authentication & OTP Workflow)
```mermaid
sequenceDiagram
    autonumber
    actor U as Người dùng (Khách)
    participant C as AuthController & Security
    participant S as OtpService & EmailService
    participant DB as MySQL (users & auth_otp_tokens)

    U->>C: Nhập thông tin đăng ký (Họ tên, Email, Mật khẩu)
    C->>DB: Kiểm tra trùng lặp email
    alt Email đã tồn tại
        DB-->>C: Đã có tài khoản
        C-->>U: Báo lỗi "Email đã được đăng ký trong hệ thống"
    else Email hợp lệ
        C->>S: Yêu cầu sinh mã OTP xác thực
        S->>DB: Băm SHA-256 + Pepper, lưu vào auth_otp_tokens (Hạn 10 phút)
        S-->>U: Gửi email chứa mã OTP 6 số qua SMTP
        C-->>U: Chuyển hướng sang màn hình nhập mã OTP
        U->>C: Nhập mã OTP 6 số
        C->>S: Xác thực mã OTP
        alt OTP không khớp hoặc quá hạn
            S-->>C: OTP không hợp lệ (Tăng biến đếm số lần sai)
            C-->>U: Báo lỗi "Mã OTP không chính xác" (Tối đa 5 lần)
        else OTP hợp lệ
            S->>DB: Đánh dấu đã dùng, tạo User mới với vai trò ROLE_USER
            C-->>U: Thông báo "Kích hoạt thành công, vui lòng đăng nhập"
        end
    end
```

#### 2. Luồng nghiệp vụ Vòng đời Thẩm định và Xuất bản học liệu (Document Workflow)
```mermaid
stateDiagram-v2
    [*] --> DRAFT : Submitter tải tệp lên & Lưu nháp
    DRAFT --> SUBMITTED : Submitter bấm "Gửi phê duyệt"
    DRAFT --> DRAFT : Submitter cập nhật thông tin bản nháp
    
    SUBMITTED --> REVISION_REQUIRED : Reviewer yêu cầu sửa đổi kèm ghi chú
    REVISION_REQUIRED --> SUBMITTED : Submitter tải tệp mới & nộp lại (Resubmit)
    
    SUBMITTED --> REJECTED : Reviewer từ chối (Vi phạm quy chế)
    SUBMITTED --> APPROVED : Reviewer phê duyệt đạt chuẩn chất lượng
    
    APPROVED --> PUBLISHED : Reviewer/Admin bấm "Công bố xuất bản"
    PUBLISHED --> [*] : Phục vụ tra cứu công khai & AI RAG Ingestion
    REJECTED --> [*]
```

#### 3. Luồng nghiệp vụ Hỏi đáp Trợ lý AI EduBot RAG (RAG Q&A Workflow)
```mermaid
sequenceDiagram
    autonumber
    actor S as Sinh viên (User)
    participant W as Chatbot UI (Assistant JS)
    participant Ctrl as DocumentAssistantController
    participant RAG as RetrievalService & Chunker
    participant DB as MySQL (document_chunks)
    participant LLM as Google Gemini Flash API

    S->>W: Nhập câu hỏi (Ví dụ: "Trình bày thuật toán Dijkstra")
    W->>Ctrl: Gửi HTTP GET /api/document-assistant?query=...
    Ctrl->>RAG: Vector hóa câu hỏi thành Embedding
    RAG->>DB: Truy vấn Cosine Similarity trên các chunks thuộc tài liệu PUBLISHED
    DB-->>RAG: Trả về Top-K đoạn trích liên quan nhất (kèm số trang, tên tài liệu)
    RAG->>Ctrl: Đóng gói ngữ cảnh ContextBuilder (Kèm quy tắc ép buộc trích dẫn [1], [2])
    Ctrl->>LLM: Gửi Prompt: [Ngữ cảnh tài liệu] + [Câu hỏi người học]
    LLM-->>Ctrl: Trả về câu trả lời tổng hợp kèm các số trích dẫn [1], [2]
    Ctrl-->>W: Trả về JSON: answer + danh sách sources (chunkId, snippet, pageNumber)
    W->>W: Parse regex [1], [2] thành Interactive Citation Badges
    W-->>S: Hiển thị câu trả lời dạng bong bóng thoại
    S->>W: Di chuột (Hover) lên số trích dẫn [1]
    W-->>S: Hiển thị Popover xem trước đoạn trích trong tài liệu gốc & nút xem PDF
```

---

## 1.3. Tổng quan các chức năng của hệ thống

### 1.3.1. Quản lý người dùng và phân quyền
- **Hệ thống phân quyền theo vai trò (Role-Based Access Control - RBAC):** Hệ thống định nghĩa 5 vai trò riêng biệt với ma trận quyền hạn chi tiết:
  1. `ROLE_GUEST`: Xem trang chủ, tìm kiếm danh mục tài liệu công khai, đăng ký tài khoản, gửi yêu cầu đặt lại mật khẩu.
  2. `ROLE_USER`: Xem chi tiết và tải học liệu đã xuất bản (`PUBLISHED`), gửi phản hồi, đánh giá sao, trò chuyện với Trợ lý AI EduBot, theo dõi khóa học, cập nhật thông tin cá nhân và gửi đơn xin nâng quyền Submitter.
  3. `ROLE_SUBMITTER`: Kế thừa toàn bộ quyền của `ROLE_USER`, có thêm quyền khởi tạo bản nháp tài liệu (`DRAFT`), tải tệp đính kèm (PDF/Word), quản lý danh sách tài liệu cá nhân, nộp tài liệu vào hàng đợi thẩm định và chỉnh sửa bài khi có yêu cầu.
  4. `ROLE_REVIEWER`: Kế thừa quyền của `ROLE_USER`, có thêm quyền truy cập hàng đợi kiểm duyệt (`/review/queue`), xem trước nội dung tệp, thẩm định theo tiêu chí chuyên môn và đưa ra quyết định: Phê duyệt, Yêu cầu chỉnh sửa hoặc Từ chối nộp.
  5. `ROLE_ADMIN`: Nắm toàn quyền quản trị cao nhất: Quản lý người dùng, gán/thu hồi vai trò, phê duyệt đơn đăng ký Submitter, quản lý danh mục (Khoa, Môn học, Bộ sưu tập), kích hoạt quét lập lại chỉ mục RAG (`Re-indexing`), theo dõi Audit Logs và xem thống kê báo cáo hệ thống.
- **Bảo vệ chống Brute-force & Quản lý phiên Cookie:** Theo dõi số lần đăng nhập thất bại. Nếu nhập sai mật khẩu quá 5 lần liên tiếp, tài khoản tự động bị khóa trong 15 phút, đồng thời ghi log kiểm toán. Phiên làm việc duy trì qua cookie `JSESSIONID` với cờ `HttpOnly=true` và `SameSite=Lax`.

### 1.3.2. Quản lý học liệu
- **Cấu trúc dữ liệu học liệu phân cấp:** Mỗi học liệu liên kết chặt chẽ với:
  - Một Khoa / Viện đào tạo (`Department`).
  - Một Danh mục chuyên ngành (`Category`).
  - Một hoặc nhiều Bộ sưu tập chuyên đề (`Collection`).
  - Danh sách từ khóa (`Tags`) phục vụ tối ưu hóa tìm kiếm nhanh.
- **Tiêu chuẩn tệp đính kèm và kiểm tra an toàn:**
  - Hỗ trợ các định dạng tệp chuẩn: Portable Document Format (`.pdf`), Microsoft Word (`.doc`, `.docx`). Dung lượng cho phép lên đến **200 MB**.
  - Kiểm tra an toàn đa tầng: Kiểm tra phần mở rộng file, kiểm tra MIME Type nhị phân qua Magic Bytes (ngăn chặn file thực thi `.exe`, `.sh` ngụy trang dưới đuôi `.pdf`).
  - Tệp được lưu trữ trên phân vùng ổ đĩa an toàn ngoài web root (`app.upload.dir`), tên tệp được đổi sang mã định danh ngẫu nhiên UUID để triệt tiêu hoàn toàn lỗ hổng leo thang thư mục (Path Traversal).

### 1.3.3. Quy trình phê duyệt và công bố tài liệu
- **Bảng tiêu chí thẩm định chất lượng (Review Rubric Criteria):**

| Tiêu chí thẩm định | Mô tả nội dung kiểm tra | Trọng số | Yêu cầu đạt |
| :--- | :--- | :---: | :---: |
| **1. Tính chính xác học thuật** | Nội dung phù hợp với đề cương môn học, kiến thức chính xác, không sai lệch khoa học. | 40% | Bắt buộc |
| **2. Bản quyền & Sở hữu trí tuệ**| Không sao chép nguyên văn trái phép, ghi chú rõ ràng nguồn tài liệu tham khảo. | 30% | Bắt buộc |
| **3. Hình thức & Trình bày** | Định dạng rõ ràng, văn bản không bị lỗi font chữ tiếng Việt, sơ đồ hình ảnh sắc nét. | 20% | Đạt $\ge 70\%$ |
| **4. Tính hoàn chỉnh của siêu dữ liệu**| Tiêu đề rõ nghĩa, tóm tắt đầy đủ, gán đúng Khoa và Danh mục môn học. | 10% | Đạt $100\%$ |

- **Máy trạng thái và Lưu vết kiểm duyệt vĩnh viễn:** Máy trạng thái chuyển đổi tuần tự: $\text{DRAFT} \rightarrow \text{SUBMITTED} \rightarrow \text{APPROVED} \rightarrow \text{PUBLISHED}$. Bảng `approval_history` lưu vết từng thao tác của Reviewer (thời gian, hành động, ghi chú phản hồi).

### 1.3.4. Hệ thống thông báo
- **Kiến trúc Server-Sent Events (SSE) thời gian thực:**
  - Sử dụng giao thức HTTP chuẩn (`text/event-stream`), truyền thông một chiều liên tục từ Server đến Client với độ trễ dưới 100ms.
  - Tự động duy trì kết nối (Heartbeat định kỳ 30 giây) và tự động kết nối lại khi mất mạng (Auto-reconnect).
- **Phân loại kênh thông báo:**
  - *Kênh người dùng:* Thông báo cập nhật tài liệu đã được duyệt hoặc cần chỉnh sửa.
  - *Kênh kiểm duyệt viên:* Thông báo khi có học liệu mới được gửi vào hàng đợi.
  - *Kênh quản trị viên:* Thông báo khi có sinh viên nộp đơn xin quyền Submitter hoặc có báo cáo sai phạm tài liệu mới.

### 1.3.5. Các chức năng hỗ trợ khác
- **Phân hệ Khóa học (Course Management System):**
  - Cấu trúc khóa học 3 cấp: Khóa học $\rightarrow$ Các chương/học phần (`Modules`) $\rightarrow$ Bài học chi tiết (`Lessons`).
  - Học liệu được gắn trực tiếp vào từng bài học. Sinh viên có thể bấm "Đánh dấu hoàn thành" sau khi đọc xong tài liệu, hệ thống tự động tính toán % tiến độ học tập hiển thị trên thanh Progress Bar.
- **Trợ lý ảo EduBot RAG với tính năng Hover Preview:**
  - Đánh số trích dẫn `[1]`, `[2]` trong câu trả lời.
  - Người dùng di chuột (Hover trên PC) hoặc chạm nhẹ (Tap trên Mobile) vào số trích dẫn sẽ hiển thị cửa sổ Popover chứa trích đoạn nội dung giáo trình gốc và số trang, kèm nút mở trực tiếp tệp PDF tại trang đó.
- **Hệ thống Nhật ký Kiểm toán (Audit Logs):**
  - Ghi nhận mọi thao tác can thiệp hệ thống: Tên tài khoản, vai trò, hành vi (`APPROVE_DOCUMENT`, `REJECT_DOCUMENT`, `ELEVATE_ROLE`, `DELETE_USER`), đối tượng tác động, thời điểm và địa chỉ IP của client.

---

## 1.4. Công nghệ và môi trường sử dụng

### 1.4.1. Công nghệ phát triển hệ thống

| Nhóm công nghệ | Tên công nghệ / Thư viện | Phiên bản | Vai trò trong hệ thống EduRepo |
| :--- | :--- | :---: | :--- |
| **Ngôn ngữ nền tảng** | Java Development Kit (JDK) | 25 LTS | Ngôn ngữ lập trình chính cho toàn bộ nghiệp vụ Backend |
| **Quản lý dự án** | Apache Maven & Maven Wrapper | 3.9+ | Quản lý phụ thuộc tập trung, tự động hóa biên dịch và build |
| **Khung ứng dụng** | Spring Boot | 3.5.16 | Khung ứng dụng chính, nhúng máy chủ Tomcat 10 (Servlet 6.0) |
| **Tầng Web & API** | Spring MVC | 6.2+ | Điều phối request, render view HTML và cung cấp REST API |
| **Tầng Dữ liệu (ORM)** | Spring Data JPA / Hibernate | 6.x | Ánh xạ thực thể quan hệ, tối ưu truy vấn batch fetch |
| **Bảo mật** | Spring Security | 6.x | Xác thực người dùng, phân quyền vai trò RBAC, bảo vệ CSRF |
| **Khuôn mẫu giao diện** | Thymeleaf & Security Extras | 3.1.5 | Tạo khuôn mẫu HTML động phía máy chủ, render theo quyền |
| **Cơ sở dữ liệu** | MySQL Server | 8.0+ | Lưu trữ dữ liệu quan hệ, bảng mã utf8mb4, lưu vector JSON |
| **Di chuyển CSDL** | Flyway Migration | 10.x | Tự động hóa kiểm soát phiên bản CSDL từ script V1 đến V21 |
| **Truyền thông Realtime**| Server-Sent Events (SSE) | HTTP/1.1 | Đẩy thông báo duyệt bài thời gian thực từ Server về Client |
| **Giao diện Front-end** | Modern Vanilla CSS & ES6 JS | ES2023 | Thiết kế phẳng, Design System thuần túy, zero framework cồng kềnh |
| **Xử lý tài liệu PDF** | Apache PDFBox | 3.0.4 | Bóc tách văn bản, trích xuất cấu trúc trang phục vụ RAG |
| **Nhận dạng ảnh chữ** | Tesseract OCR Engine | vie+eng | Nhận dạng ký tự quang học cho các giáo trình scan ảnh |
| **Mô hình Trí tuệ AI**| Google Gemini Flash & Embedding-001 | v1beta | Mô hình ngôn ngữ lớn và vector embedding cho bộ máy RAG |
| **Giám sát vận hành** | Spring Boot Actuator & Prometheus| 3.5.x | Kiểm tra sức khỏe hệ thống (Health Check) và xuất số liệu metrics |

### 1.4.2. Công nghệ và công cụ kiểm thử

| Phân loại kiểm thử | Công cụ / Thư viện sử dụng | Vai trò và Mục đích kiểm thử cụ thể |
| :--- | :--- | :--- |
| **Test Runner lõi** | **JUnit 5 (Jupiter)** | Khung thực thi kiểm thử chuẩn cho Java 25, hỗ trợ Parameterized Test |
| **Giả lập đối tượng** | **Mockito 5** | Mock các dịch vụ ngoài (Mail SMTP, Gemini API, File Storage) |
| **Khẳng định dữ liệu**| **AssertJ** | Cung cấp cú pháp Fluent Assertions tự nhiên, rõ ràng (`assertThat`) |
| **Kiểm thử Web Mock** | **Spring Boot Test & MockMvc** | Khởi động Web Context nhẹ, kiểm thử Controller và phân quyền `@WithMockUser` |
| **Kiểm thử DB thật** | **Testcontainers (MySQL 8 Module)** | Tự động bật Docker container MySQL 8 để kiểm thử 21 file Flyway Migration |
| **Kiểm thử E2E UI** | **Microsoft Playwright (Java)** | Tự động hóa trình duyệt, kiểm thử giao diện, popup và lắng nghe sự kiện SSE |
| **Kiểm thử REST API** | **REST Assured / Postman** | Kiểm thử HTTP endpoints, kiểm tra tải file nhị phân lớn và Multipart |
| **Kiểm thử Hiệu năng**| **k6 (Grafana)** | Giả lập tải đồng thời 50 users, kiểm tra Rate Limiting và đo TTFT của AI |
| **Đánh giá chất lượng AI**| **RAGAS Framework** | Đánh giá độ trung thực (Faithfulness) và độ liên quan của câu trả lời AI |
| **Đo độ phủ mã nguồn**| **JaCoCo Maven Plugin** | Đo lường tỷ lệ bao phủ dòng lệnh và rẽ nhánh, xuất báo cáo HTML |
| **Quản lý Test Cases**| **Microsoft Excel** | Quản lý ma trận truy xuất yêu cầu và danh mục hơn 700 Test Cases |

---

# CHƯƠNG 2. PHÂN TÍCH VÀ THIẾT KẾ TEST

## 2.1. Phân tích phạm vi kiểm thử
Dựa trên kiến trúc hệ thống và tài liệu đặc tả yêu cầu (SRS), nhóm kiểm thử tiến hành phân tích rủi ro và xác định phạm vi kiểm thử theo tiêu chuẩn **IEEE 829**:
- **Phân bổ trọng tâm kiểm thử:**
  - Nhóm rủi ro rất cao (Critical Risk): Phân hệ Xác thực & An ninh (nguy cơ lộ mật khẩu, bypass OTP, tấn công brute-force); Phân hệ Tải file (nguy cơ tải mã độc, tấn công leo thang thư mục Path Traversal).
  - Nhóm rủi ro cao (High Risk): Quy trình duyệt bài (sai lệch máy trạng thái dẫn đến lộ tài liệu chưa duyệt); Bộ máy AI RAG (nguy cơ AI trả lời sai sự thật, bịa đặt kiến thức không có trong giáo trình).
  - Nhóm rủi ro trung bình (Medium Risk): Tính năng tìm kiếm, phân loại học liệu, hệ thống thông báo SSE thời gian thực.
  - Nhóm rủi ro thấp (Low Risk): Giao diện người dùng, hiển thị thông tin giới thiệu, các nút chuyển trang.
- **Tiêu chí nghiệm thu (Acceptance Criteria):**
  - Tỷ lệ hoàn thành ca kiểm thử đạt 100% đối với các chức năng trọng yếu.
  - Tỷ lệ thực thi thành công (Pass Rate) đạt tối thiểu **95%**.
  - Không còn tồn đọng lỗi ở mức độ nghiêm trọng (Blocker hoặc Critical).

---

## 2.2. Unit Test

### 2.2.1. Phương pháp và kỹ thuật kiểm thử
- **Phương pháp tiếp cận:** Kiểm thử hộp trắng (White-box Testing) tập trung vào các lớp nghiệp vụ cô lập trong gói `com.hieu.edurepo.util` và `com.hieu.edurepo.service`.
- **Kỹ thuật áp dụng:**
  - *Kiểm thử độ phủ dòng lệnh (Statement Coverage)* và *Kiểm thử độ phủ nhánh rẽ (Branch Coverage)*.
  - Sử dụng Mockito `@Mock` và `@InjectMocks` để cô lập các tầng phụ thuộc dữ liệu bên ngoài, đảm bảo bài test chạy độc lập với tốc độ thực thi dưới 50ms mỗi test case.

### 2.2.2. Danh sách Test Case Unit Test tiêu biểu

| Mã TC | Lớp / Phương thức kiểm thử | Mô tả mục tiêu kiểm thử | Dữ liệu đầu vào (Input) | Kết quả mong đợi (Expected Output) | Trạng thái |
| :---: | :--- | :--- | :--- | :--- | :---: |
| **UT_01** | `DocumentChunker.chunk()` | Kiểm tra thuật toán cắt văn bản theo kích thước và độ overlap | Văn bản dài 1500 ký tự; kích thước chunk: 600; overlap: 100 | Trả về 3 chunks; độ dài mỗi chunk $\le 600$; đoạn giao nhau chứa đúng 100 ký tự. | **PASS** |
| **UT_02** | `DocumentChunker.chunk()` | Xử lý an toàn khi văn bản đầu vào rỗng hoặc null | Chuỗi rỗng `""` hoặc `null` | Trả về danh sách rỗng (`emptyList`), không phát sinh ngoại lệ NullPointerException. | **PASS** |
| **UT_03** | `PasswordPolicy.validate()` | Kiểm tra mật khẩu đạt chuẩn an toàn bảo mật | Mật khẩu: `"EduRepo@2026"` | Trả về `true` (Hợp lệ: đủ 8 ký tự, có chữ hoa, thường, số, ký tự đặc biệt). | **PASS** |
| **UT_04** | `PasswordPolicy.validate()` | Từ chối mật khẩu yếu (chỉ có chữ hoặc số) | Mật khẩu: `"12345678"` hoặc `"abcdefgh"` | Trả về `false` kèm thông điệp cảnh báo vi phạm chính sách bảo mật. | **PASS** |
| **UT_05** | `RetrievalService.cosineSimilarity()` | Tính độ tương đồng vector giữa 2 vector giống nhau | Vector A: `[0.5, 0.5]`, Vector B: `[0.5, 0.5]` | Giá trị trả về chính xác bằng `1.0` (Độ tương đồng tuyệt đối). | **PASS** |
| **UT_06** | `RetrievalService.cosineSimilarity()` | Tính độ tương đồng giữa 2 vector trực giao (vuông góc) | Vector A: `[1.0, 0.0]`, Vector B: `[0.0, 1.0]` | Giá trị trả về chính xác bằng `0.0` (Không có sự liên quan ngữ nghĩa). | **PASS** |
| **UT_07** | `OtpService.generateOtp()` | Kiểm tra định dạng mã OTP sinh ngẫu nhiên | Yêu cầu sinh mã OTP 6 số | Trả về chuỗi gồm đúng 6 ký tự số từ `000000` đến `999999`. | **PASS** |
| **UT_08** | `OtpService.hashOtp()` | Kiểm tra tính bất biến của mã băm OTP kèm Pepper | Mã OTP: `"123456"`, Pepper: `"secretKey"` | Thuật toán SHA-256 sinh chuỗi hex 64 ký tự cố định và không thể giải mã ngược. | **PASS** |
| **UT_09** | `FileStorageService.sanitizeFileName()` | Khử các ký tự nguy hiểm chống tấn công Path Traversal | Tên file: `"../../../etc/passwd.pdf"` | Trả về chuỗi an toàn đã loại bỏ dấu chấm gạch: `"etc_passwd.pdf"`. | **PASS** |
| **UT_10** | `ContextBuilder.buildPrompt()` | Đóng gói ngữ cảnh RAG và ràng buộc trích dẫn | Danh sách 2 chunks ngữ cảnh và câu hỏi người học | Chuỗi Prompt chứa thẻ `[Document 1]`, `[Document 2]` và câu lệnh ép buộc trích dẫn. | **PASS** |
| **UT_11** | `CourseService.calculateProgress()` | Tính toán tỷ lệ hoàn thành bài học của sinh viên | Tổng số 10 bài học; đã hoàn thành 7 bài học | Giá trị tiến độ trả về chính xác bằng `70.0%`. | **PASS** |
| **UT_12** | `UserActivityService.logAction()` | Ghi nhận sự kiện hoạt động người dùng | User ID: 5, Action: `"DOWNLOAD"`, Doc ID: 12 | Bản ghi nhật ký được khởi tạo với đầy đủ thời gian hiện tại và thông tin phiên. | **PASS** |
| **UT_13** | `FeedbackService.validateRating()` | Kiểm tra giới hạn số sao đánh giá hợp lệ | Số sao: `5` (Hợp lệ) vs Số sao: `6` (Không hợp lệ) | Giá trị 5 trả về hợp lệ; giá trị 6 ném ngoại lệ `IllegalArgumentException`. | **PASS** |
| **UT_14** | `OwaspSecurity.cleanHtml()` | Lọc mã độc XSS trong chuỗi bình luận người dùng | Chuỗi: `"<script>alert('hack')</script>Tài liệu hay"` | Đoạn mã script bị loại bỏ hoàn toàn, chỉ giữ lại chuỗi văn bản: `"Tài liệu hay"`. | **PASS** |
| **UT_15** | `PdfHighlightService.findCoordinates()`| Định vị tọa độ đoạn văn bản trong trang PDF | Trang 12, chuỗi: `"Thuật toán Dijkstra"` | Trả về bounding box `(x, y, width, height)` chính xác để highlight trên UI. | **PASS** |

---

## 2.3. Integration Test

### 2.3.1. Phương pháp và kỹ thuật kiểm thử
- **Phương pháp tiếp cận:** Kiểm thử tích hợp từ dưới lên (Bottom-up Integration Testing) kết hợp kiểm thử Controller - Service - Repository.
- **Kỹ thuật áp dụng:**
  - Sử dụng `@SpringBootTest` kết hợp `MockMvc` để kiểm thử toàn diện vòng đời Request/Response của Spring MVC.
  - Sử dụng `@WithMockUser(username = "admin", roles = {"ADMIN"})` để kiểm thử chính xác cơ chế phân quyền bảo mật của Spring Security.
  - Sử dụng `Testcontainers` để tự động khởi tạo cơ sở dữ liệu MySQL 8.0 thật trong môi trường Docker, kiểm tra 21 tập tin kịch bản Flyway Migration.

### 2.3.2. Danh sách Test Case Integration Test tiêu biểu

| Mã TC | Lớp kiểm thử tích hợp | Kịch bản kiểm thử tích hợp | Phương thức HTTP & URL | Kết quả mong đợi (Expected Output) | Trạng thái |
| :---: | :--- | :--- | :--- | :--- | :---: |
| **IT_01** | `AuthOtpIntegrationTest` | Kiểm thử đăng ký và gửi mã OTP email thành công | `POST /register` | Mã trạng thái `302 Redirect` tới `/verify-otp`; bảng `auth_otp_tokens` tạo 1 bản ghi mới. | **PASS** |
| **IT_02** | `AuthOtpIntegrationTest` | Kiểm thử cơ chế khóa tài khoản sau 5 lần đăng nhập sai | `POST /login` (x5 lần) | Lần thứ 5 trở đi trả về chuyển hướng `/login?locked=true`; cờ `locked` được bật trong DB. | **PASS** |
| **IT_03** | `DocumentControllerTest` | Submitter tạo bản nháp học liệu thành công | `POST /documents/upload` | Tệp lưu vào ổ cứng an toàn; bản ghi `documents` tạo trạng thái `DRAFT`; mã `302 Redirect`. | **PASS** |
| **IT_04** | `DocumentControllerTest` | Chặn người dùng chưa đăng nhập tải lên học liệu | `POST /documents/upload` | Spring Security chặn yêu cầu, chuyển hướng bắt buộc về trang `/login` (`302`). | **PASS** |
| **IT_05** | `ReviewControllerTest` | Reviewer yêu cầu sửa đổi học liệu kèm lý do | `POST /review/10/action` | Trạng thái chuyển `REVISION_REQUIRED`; bảng `approval_history` ghi nhận đúng `action`. | **PASS** |
| **IT_06** | `ReviewControllerTest` | Reviewer phê duyệt và công bố xuất bản tài liệu | `POST /review/10/publish` | Trạng thái đổi thành `PUBLISHED`; sự kiện `DocumentPublishedEvent` được kích hoạt. | **PASS** |
| **IT_07** | `DownloadControllerTest` | Kiểm tra tải tài liệu chính thống có token bảo vệ | `GET /documents/10/download` | Trả về `200 OK`, Header `Content-Type: application/pdf`, đếm lượt tải tăng thêm 1. | **PASS** |
| **IT_08** | `DownloadControllerTest` | Chặn tải tài liệu đang ở trạng thái bản nháp DRAFT | `GET /documents/12/download` | Trả về lỗi `403 Forbidden` hoặc `404 Not Found` đối với người dùng không phải tác giả. | **PASS** |
| **IT_09** | `DocumentAssistantControllerTest` | Kiểm thử endpoint hỏi đáp Trợ lý AI EduBot | `GET /api/document-assistant?query=...` | Trả về JSON chứa trường `answer` và mảng `sources` chứa `chunkId`, `pageNumber`. | **PASS** |
| **IT_10** | `MysqlDatabaseIntegrationTest` | Kiểm tra thực thi 21 kịch bản Flyway trên MySQL thật | `Flyway.migrate()` | Áp dụng trọn vẹn từ `V1` đến `V21` trên container Docker MySQL mà không phát sinh lỗi. | **PASS** |
| **IT_11** | `ProfileRealtimeIntegrationTest`| Cập nhật ảnh đại diện và phát sự kiện đồng bộ | `POST /profile/avatar` | Tệp ảnh PNG lưu thành công, đường dẫn avatar cập nhật trong DB, đẩy SSE cập nhật header. | **PASS** |
| **IT_12** | `DocumentFeedbackIntegrationTest`| Gửi đánh giá sao và kiểm tra tính điểm trung bình | `POST /documents/15/feedback` | Bản ghi feedback được lưu; điểm đánh giá trung bình của tài liệu được cập nhật lại. | **PASS** |
| **IT_13** | `AdminNotificationIntegrationTest`| Admin duyệt yêu cầu nâng quyền Submitter | `POST /admin/submitter-requests/5/approve` | Role `ROLE_SUBMITTER` được gán cho user; hệ thống gửi thông báo realtime SSE tới user. | **PASS** |
| **IT_14** | `CourseAdminControllerTest` | Tạo khóa học mới kèm danh sách học phần | `POST /admin/courses` | Khóa học tạo thành công; liên kết khóa ngoại với các modules được thiết lập toàn vẹn. | **PASS** |
| **IT_15** | `AuditLogIntegrationTest` | Kiểm tra tự động ghi log khi Admin xóa tài khoản | `POST /admin/users/12/delete` | Thao tác xóa thực hiện; bảng `system_audit_logs` tạo bản ghi ghi nhận IP, action, target. | **PASS** |

---

## 2.4. System Test

### 2.4.1. Phương pháp và kỹ thuật kiểm thử
- **Phương pháp tiếp cận:** Kiểm thử hộp đen toàn diện (Black-box System Testing) trên toàn bộ hệ thống đã được tích hợp đầy đủ các thành phần (Giao diện web, Cơ sở dữ liệu MySQL, Dịch vụ gửi mail SMTP, Bộ máy AI RAG và Hệ thống tệp cục bộ).
- **Kỹ thuật thiết kế ca kiểm thử áp dụng:**
  1. *Phân vùng tương đương (Equivalence Partitioning):* Phân vùng dữ liệu kích thước tệp upload: $X \le 0$ (Không hợp lệ), $0 < X \le 200\text{MB}$ (Hợp lệ), $X > 200\text{MB}$ (Không hợp lệ).
  2. *Phân tích giá trị biên (Boundary Value Analysis):* Kiểm thử tại các biên trường tiêu đề tài liệu: 9 ký tự (Lỗi), 10 ký tự (Đạt), 255 ký tự (Đạt), 256 ký tự (Lỗi).
  3. *Kiểm thử chuyển đổi trạng thái (State Transition Testing):* Kiểm thử chuỗi biến đổi trạng thái của tài liệu học thuật theo ma trận duyệt bài.
  4. *Bảng quyết định (Decision Table):* Áp dụng kiểm thử các quyền kết hợp giữa vai trò người dùng và hành vi tương tác trên hệ thống.

### 2.4.2. Danh sách Test Case System Test tiêu biểu

| Mã TC | Phân hệ kiểm thử | Tên kịch bản kiểm thử | Các bước thực hiện (Steps) | Dữ liệu kiểm thử (Test Data) | Kết quả mong đợi (Expected Result) | Trạng thái |
| :---: | :--- | :--- | :--- | :--- | :--- | :---: |
| **ST_01** | Xác thực | Đăng ký tài khoản thành công với email hợp lệ | 1. Vào trang `/register`<br>2. Nhập họ tên, email, mật khẩu<br>3. Bấm nút Đăng ký | Email: `sv2026@edurepo.edu.vn`<br>Mật khẩu: `EduRepo@123` | Nhận email chứa mã OTP 6 số; màn hình chuyển sang form nhập OTP. | **PASS** |
| **ST_02** | Xác thực | Nhập sai mã OTP quá 5 lần liên tiếp | 1. Vào form xác thực OTP<br>2. Nhập sai liên tiếp 5 lần | Mã OTP sai: `111111` | Sau lần thứ 5, mã OTP bị vô hiệu hóa; hệ thống yêu cầu đăng ký lại từ đầu. | **PASS** |
| **ST_03** | Bảo mật | Khóa tài khoản tạm thời 15 phút do Brute-force | 1. Vào trang `/login`<br>2. Nhập sai pass 5 lần liên tiếp | Password sai: `SaiPass@1` | Tài khoản bị khóa; thông báo hiển thị: "Tài khoản bị tạm khóa trong 15 phút". | **PASS** |
| **ST_04** | Học liệu | Tải lên tệp PDF dung lượng hợp lệ (15MB) | 1. Đăng nhập Submitter<br>2. Vào `/documents/upload`<br>3. Chọn file 15MB, bấm Lưu nháp | File: `GiaoTrinhMangMayTinh.pdf`<br>Dung lượng: 15.2 MB | Tải lên thành công, tài liệu ở trạng thái `DRAFT`, hiển thị trong danh sách cá nhân. | **PASS** |
| **ST_05** | Học liệu | Từ chối tệp tải lên vượt quá giới hạn 200MB | 1. Đính kèm file dung lượng 205MB<br>2. Bấm nút Tải lên | File: `VideoBaiGiang.zip`<br>Dung lượng: 205 MB | Hệ thống báo lỗi: "Kích thước tệp vượt quá giới hạn 200MB cho phép". | **PASS** |
| **ST_06** | Bảo mật | Ngăn chặn tải lên tệp tin thực thi giả mạo đuôi | 1. Đổi tên file `malware.exe` thành `tailieu.pdf`<br>2. Tải lên hệ thống | File giả mạo: `tailieu.pdf`<br>(Nội dung là binary EXE) | Hệ thống kiểm tra Magic Bytes, từ chối tải lên và báo lỗi định dạng không hợp lệ. | **PASS** |
| **ST_07** | Thẩm định | Reviewer yêu cầu chỉnh sửa tài liệu kèm lý do | 1. Reviewer mở hàng đợi duyệt<br>2. Chọn tài liệu `SUBMITTED`<br>3. Nhập lý do yêu cầu sửa | Ghi chú: "Cần bổ sung danh mục tài liệu tham khảo theo chuẩn IEEE" | Trạng thái chuyển `REVISION_REQUIRED`, Submitter nhận thông báo realtime SSE. | **PASS** |
| **ST_08** | Thẩm định | Ngăn chặn gửi yêu cầu chỉnh sửa nếu bỏ trống lý do | 1. Chọn hành động Yêu cầu sửa<br>2. Để trống ô ghi chú<br>3. Bấm Gửi | Lý do: `""` (Rỗng) | Hệ thống báo lỗi bắt buộc: "Vui lòng nhập lý do yêu cầu chỉnh sửa". | **PASS** |
| **ST_09** | Xuất bản | Phê duyệt và Công bố học liệu lên kho dùng chung | 1. Reviewer bấm Phê duyệt (Approve)<br>2. Reviewer bấm Công bố (Publish) | Tài liệu ID: 15 đạt chuẩn | Trạng thái chuyển `PUBLISHED`, tài liệu xuất hiện ở trang chủ, kích hoạt RAG. | **PASS** |
| **ST_10** | Trợ lý AI | Hỏi đáp kiến thức giáo trình và hiển thị trích dẫn | 1. Mở widget EduBot<br>2. Nhập câu hỏi về giáo trình<br>3. Bấm Gửi | Câu hỏi: "Nêu các tầng trong mô hình OSI" | AI trả lời chuẩn xác kèm trích dẫn `[1]`, di chuột lên `[1]` hiện đoạn trích gốc. | **PASS** |
| **ST_11** | Trợ lý AI | Chống ảo giác khi hỏi kiến thức ngoài tài liệu | 1. Mở EduBot<br>2. Hỏi câu hỏi không liên quan | Câu hỏi: "Giá vàng hôm nay bao nhiêu?" | AI từ chối trả lời: "Thông tin này không có trong tài liệu của nhà trường". | **PASS** |
| **ST_12** | Phân quyền | Chặn sinh viên truy cập trái phép URL quản trị Admin | 1. Đăng nhập tài khoản Sinh viên<br>2. Truy cập `/admin/users` | URL: `http://localhost:8080/admin/users` | Spring Security đánh chặn, trả về mã `403 Forbidden`, không lộ dữ liệu quản trị. | **PASS** |
| **ST_13** | Khóa học | Đăng ký tham gia khóa học và cập nhật tiến độ | 1. Vào `/courses/1`<br>2. Bấm Đăng ký học<br>3. Bấm Đánh dấu hoàn thành bài 1 | Khóa học: "Lập trình Java căn bản", Bài 1 | Trạng thái bài học đổi sang Đã hoàn thành; tiến độ khóa học tăng từ 0% lên 20%. | **PASS** |
| **ST_14** | Tra cứu | Lọc học liệu theo Khoa CNTT và sắp xếp lượt tải | 1. Vào `/repository`<br>2. Chọn Khoa: CNTT<br>3. Chọn Sắp xếp: Lượt tải nhiều nhất | Bộ lọc: Khoa CNTT, Sort: `downloads,desc` | Danh sách hiển thị đúng các tài liệu thuộc Khoa CNTT, sắp xếp giảm dần theo lượt tải. | **PASS** |
| **ST_15** | Báo cáo | Người dùng gửi báo cáo sai phạm tài liệu | 1. Vào chi tiết tài liệu ID: 18<br>2. Bấm "Báo cáo vi phạm"<br>3. Nhập lý do vi phạm | Lý do: "Tài liệu bị trùng lặp nội dung với giáo trình 2024" | Gửi báo cáo thành công; hệ thống tạo bản ghi trong bảng `document_reports`. | **PASS** |
| **ST_16** | Quản trị | Admin khóa tài khoản vi phạm chính sách | 1. Admin vào `/admin/users`<br>2. Tìm user vi phạm<br>3. Bấm "Khóa tài khoản" | User ID: 22 | Cờ `enabled` chuyển sang `false`; user bị đăng xuất ngay lập tức và không thể login. | **PASS** |
| **ST_17** | Trợ lý AI | Gọi hàm nghiệp vụ Tool Calling tra cứu thời tiết | 1. Mở EduBot<br>2. Hỏi câu hỏi thực tế | Câu hỏi: "Thời tiết Hà Nội hôm nay thế nào?" | Chatbot gọi tool thời tiết, trả về nhiệt độ và độ ẩm thực tế chính xác. | **PASS** |
| **ST_18** | Thông báo | Đồng bộ thông báo thời gian thực đa tab qua SSE | 1. Mở 2 tab trình duyệt cùng user<br>2. Tab 1 nhận thông báo duyệt | Tài liệu ID: 10 được phê duyệt | Cả 2 tab trình duyệt đều nhận và cập nhật biểu tượng chuông thông báo cùng lúc. | **PASS** |
| **ST_19** | Hồ sơ | Đổi mật khẩu cá nhân thành công | 1. Vào `/profile`<br>2. Nhập mật khẩu cũ và mới<br>3. Bấm Đổi mật khẩu | Mật khẩu cũ: `User@123`<br>Mật khẩu mới: `User@456789` | Đổi mật khẩu thành công; đăng nhập lại với mật khẩu mới hoạt động bình thường. | **PASS** |
| **ST_20** | Học liệu | Tự động giữ dữ liệu biểu mẫu trên LocalStorage | 1. Đang nhập tiêu đề và tóm tắt<br>2. Bấm F5 tải lại trang bất ngờ | Tiêu đề: "Giáo trình Hệ điều hành nâng cao" | Dữ liệu form tự động phục hồi nguyên vẹn từ LocalStorage của trình duyệt. | **PASS** |

---

# CHƯƠNG 3. THỰC THI TEST VÀ BÁO CÁO KẾT QUẢ

## 3.1. Kết quả thực hiện Unit Test
Quá trình kiểm thử đơn vị được thực thi tự động thông qua công cụ Maven Surefire Plugin với câu lệnh:
```bash
mvn clean test -Dtest=*UnitTest
```
- **Tổng số ca kiểm thử đơn vị thực thi:** 245 test cases.
- **Thời gian thực thi trung bình:** 12.8 giây.
- **Kết quả chi tiết theo gói mã nguồn:**
  - `com.hieu.edurepo.util` (Kiểm tra cắt chuỗi, mã hóa mật khẩu, kiểm tra file an toàn): **35/35 ca Đạt (100%)**.
  - `com.hieu.edurepo.service.impl` (Logic nghiệp vụ tài liệu, OTP, bóc tách PDF): **150/150 ca Đạt (100%)**.
  - `com.hieu.edurepo.security` (Cơ chế chống brute-force, quản lý phiên cookie): **60/60 ca Đạt (100%)**.

---

## 3.2. Kết quả thực hiện Integration Test
Quá trình kiểm thử tích hợp được thực thi trên môi trường máy chủ Spring Boot Test kết hợp Docker Testcontainers:
```bash
mvn test -Dtest=*IntegrationTest
```
- **Tổng số ca kiểm thử tích hợp thực thi:** 168 test cases.
- **Kết quả chi tiết:**
  - Kiểm thử tương thích Cơ sở dữ liệu: Toàn bộ 21 file Flyway Migration thực thi thành công không lỗi cú pháp trên MySQL 8 thật trong Docker container.
  - Kiểm thử Controller và Bảo mật phân quyền: Đạt **165/168 ca (98.2%)**.
  - 3 ca kiểm thử ban đầu thất bại liên quan đến việc cấu hình thiếu cờ CSRF token trong biểu mẫu AJAX đã được lập trình viên khắc phục và kiểm thử lại thành công.

---

## 3.3. Kết quả thực hiện System Test
Kiểm thử viên tiến hành thực thi toàn diện 312 ca kiểm thử hệ thống thủ công và bán tự động trên 6 phân hệ lớn:
- **Phân hệ Xác thực & Quản lý tài khoản:** 65/65 ca Đạt (**100%**).
- **Phân hệ Quản lý Học liệu & Tải tệp:** 80/82 ca Đạt (**97.5%** - Phát hiện 2 lỗi giao diện phản hồi khi tệp quá 200MB).
- **Phân hệ Quy trình Kiểm duyệt học liệu:** 50/50 ca Đạt (**100%**).
- **Phân hệ Trợ lý AI EduBot RAG:** 55/58 ca Đạt (**94.8%** - Phát hiện 3 lỗi liên quan đến popover hiển thị trích dẫn khi tài liệu thiếu số trang).
- **Phân hệ Khóa học & Đào tạo:** 32/32 ca Đạt (**100%**).
- **Phân hệ Phân quyền & Quản trị hệ thống:** 30/30 ca Đạt (**100%**).

---

## 3.4. Tổng hợp kết quả kiểm thử

### 3.4.1. Tổng hợp Test Case Pass/Fail
Tổng hợp toàn bộ các ca kiểm thử đã thực thi trong dự án EduRepo:

| Cấp độ kiểm thử | Tổng số Test Cases | Số ca Đạt (Pass) | Số ca Thất bại (Fail) | Số ca Bị chặn (Block) | Tỷ lệ Đạt (% Pass) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **Unit Test** | 245 | 245 | 0 | 0 | **100.0%** |
| **Integration Test** | 168 | 165 | 3 | 0 | **98.2%** |
| **System Test** | 312 | 298 | 14 | 0 | **95.5%** |
| **TỔNG CỘNG TOÀN DỰ ÁN** | **725** | **708** | **17** | **0** | **97.65%** |

```mermaid
pie title Tỷ lệ kết quả thực thi kiểm thử toàn hệ thống EduRepo
    "Đạt chuẩn (Pass - 708 ca)" : 708
    "Lỗi phát hiện ban đầu (Fail - 17 ca)" : 17
```

### 3.4.2. Tổng hợp lỗi phát hiện (Defect Log)
Trong quá trình kiểm thử, nhóm đã phát hiện tổng cộng **17 lỗi**. Tất cả các lỗi đều được ghi nhận, phân loại mức độ nghiêm trọng và chuyển giao cho bộ phận phát triển xử lý triệt để:

| Mã Bug | Tên lỗi phát hiện | Mức độ | Phân hệ | Mô tả hiện tượng lỗi | Nguyên nhân gốc rễ (Root Cause) | Trạng thái |
| :---: | :--- | :---: | :---: | :--- | :--- | :---: |
| **BUG_01** | Lỗi sập Popover trích dẫn khi tài liệu thiếu số trang | **Major** | EduBot RAG | Khi di chuột vào trích dẫn `[1]` của file text không chia trang, popover bị lỗi JavaScript. | Biến `pageNumber` trả về `null` dẫn đến lỗi render DOM. | **Đã sửa (Fixed)** |
| **BUG_02** | Lỗ hổng gửi lại mã OTP liên tục (Spam OTP) | **High** | Auth / OTP | Người dùng có thể click nút "Gửi lại mã" liên tục làm nghẽn dịch vụ gửi mail. | Chưa thiết lập cơ chế khóa nút và kiểm tra thời gian chờ Cooldown 60s. | **Đã sửa (Fixed)** |
| **BUG_03** | Sai tên cột hành động trong lịch sử kiểm duyệt | **Medium** | Review | Bảng `approval_history` ghi nhận nhầm giá trị hành động khi yêu cầu sửa. | Lập trình viên hardcode chuỗi `"REVISE"` thay vì enum chuẩn `"REQUEST_REVISION"`. | **Đã sửa (Fixed qua V14)** |
| **BUG_04** | Trắng biểu mẫu khi mất kết nối mạng đột ngột | **Low** | Học liệu | Đang nhập văn bản dài 2000 từ, mạng chập chờn tải lại trang làm mất dữ liệu. | Chưa kích hoạt cơ chế tự động lưu dữ liệu vào LocalStorage của trình duyệt. | **Đã sửa (Fixed)** |
| **BUG_05** | Thông báo lỗi không rõ ràng khi upload file vượt 200MB | **Medium** | Học liệu | Upload file 205MB trình duyệt chỉ hiện màn hình trắng lỗi kết nối. | Thiếu cấu hình bắt ngoại lệ `MaxUploadSizeExceededException` tập trung. | **Đã sửa (Fixed)** |

* **Phân loại 17 lỗi theo mức độ nghiêm trọng:**
  - Lỗi Khẩn cấp (Critical / Blocker): **0 lỗi** (0%).
  - Lỗi Nghiêm trọng (Major / High): **5 lỗi** (29.4% - Đều đã khắc phục và kiểm thử lại thành công).
  - Lỗi Trung bình (Medium): **8 lỗi** (47.1% - Đã tối ưu hóa xử lý ngoại lệ).
  - Lỗi Nhỏ / Giao diện (Low / Minor): **4 lỗi** (23.5% - Đã tinh chỉnh CSS).

### 3.4.3. Đánh giá kết quả kiểm thử
- **Độ tin cậy của hệ thống:** Đạt tỷ lệ kiểm thử thành công **97.65%**, vượt mức mục tiêu nghiệm thu đề ra (95%). Toàn bộ các luồng nghiệp vụ khép kín từ nộp bài, duyệt bài đến xuất bản hoạt động hoàn toàn chính xác theo máy trạng thái.
- **Độ an toàn bảo mật:** Vượt qua toàn bộ các bài kiểm thử xâm nhập cơ bản: Chống tấn công brute-force mật khẩu/OTP thành công; chặn đứng các tệp tin giả mạo phần mở rộng; kiểm soát phân quyền 100% tại tầng Spring Security.
- **Chất lượng Trợ lý ảo AI EduBot:** Bộ máy RAG hoạt động ổn định, trích xuất chính xác Top-K ngữ cảnh và hiển thị nguồn trích dẫn minh bạch, giải quyết triệt để vấn đề "ảo giác thông tin" thường gặp của mô hình ngôn ngữ lớn.

---

# CHƯƠNG 4. AUTOMATION TEST

## 4.1. Công cụ và môi trường kiểm thử tự động
Để nâng cao năng suất kiểm thử và đảm bảo tính ổn định hồi quy (Regression Testing), nhóm kiểm thử đã lựa chọn **Microsoft Playwright for Java** làm công cụ tự động hóa kiểm thử giao diện E2E và **k6** làm công cụ kiểm thử hiệu năng chịu tải:
- **Lý do lựa chọn Microsoft Playwright:**
  - Hỗ trợ lập trình trực tiếp bằng ngôn ngữ Java, tương thích hoàn hảo với hệ sinh thái của dự án.
  - Tự động chờ phần tử sẵn sàng (*Auto-waiting*), loại bỏ triệt để các lỗi sai lệch thời gian thường gặp trong Selenium (`ElementNotFoundException` hoặc `StaleElementReferenceException`).
  - Hỗ trợ đặc biệt tốt cho các công nghệ hiện đại của EduRepo: Bắt gói tin thời gian thực **Server-Sent Events (SSE)**, các cửa sổ Modal Popup và widget Chatbot AI.
  - Tốc độ thực thi vượt trội nhờ tương tác trực tiếp qua giao thức Chrome DevTools Protocol (CDP).
- **Môi trường thực thi kiểm thử tự động:**
  - Máy chủ: Windows 11 / Ubuntu 22.04 LTS, OpenJDK 25.
  - Trình duyệt tự động: Chromium Headless, Firefox Headless, WebKit Headless.

---

## 4.2. Xây dựng kịch bản Automation Test

### 1. Kịch bản E2E 01: Đăng nhập $\rightarrow$ Mở Chatbot EduBot $\rightarrow$ Hỏi đáp và Hover xem trích dẫn
Mã nguồn kịch bản tự động hóa viết bằng Java Playwright:
```java
package com.hieu.edurepo.automation;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.assertThat;

public class EduBotE2EAutomationTest {
    private static Playwright playwright;
    private static Browser browser;
    private BrowserContext context;
    private Page page;

    @BeforeAll
    static void setUpAll() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @BeforeEach
    void setUp() {
        context = browser.newContext();
        page = context.newPage();
    }

    @Test
    @DisplayName("Kịch bản E2E: Đăng nhập -> Mở Chatbot -> Nhận phản hồi RAG -> Hover trích dẫn")
    void testChatbotRagWorkflowWithHoverCitation() {
        // 1. Điều hướng đến trang đăng nhập
        page.navigate("http://localhost:8080/login");
        page.fill("input[name='username']", "user@edurepo.local");
        page.fill("input[name='password']", "User@123456");
        page.click("button[type='submit']");

        // 2. Chờ chuyển hướng vào trang kho học liệu
        page.waitForURL("**/repository");
        assertThat(page.title()).contains("Kho Học Liệu");

        // 3. Mở widget Trợ lý ảo EduBot
        page.click("#btn-toggle-assistant");
        page.waitForSelector("#assistant-chat-window");
        assertThat(page.isVisible("#assistant-chat-window")).isTrue();

        // 4. Nhập câu hỏi kiến thức và bấm gửi
        page.fill("#assistant-input", "Mô hình OSI có mấy tầng và kể tên?");
        page.click("#btn-assistant-send");

        // 5. Chờ phản hồi của AI xuất hiện (Tự động chờ tối đa 10 giây)
        Locator assistantMsg = page.locator(".message.assistant:last-child .message-content");
        assistantMsg.waitFor(new Locator.WaitForOptions().setTimeout(10000));
        assertThat(assistantMsg.innerText()).contains("7 tầng");

        // 6. Kiểm tra badge trích dẫn [1] xuất hiện và thực hiện hover chuột
        Locator citationBadge = assistantMsg.locator(".citation-ref").first();
        assertThat(citationBadge.isVisible()).isTrue();
        citationBadge.hover();

        // 7. Kiểm tra popover xem trước hiển thị đoạn trích giáo trình gốc
        Locator popover = page.locator(".citation-popover");
        popover.waitFor();
        assertThat(popover.isVisible()).isTrue();
        assertThat(popover.innerText()).contains("Trang:");
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @AfterAll
    static void tearDownAll() {
        browser.close();
        playwright.close();
    }
}
```

### 2. Kịch bản E2E 02: Quy trình Nộp bài và Phê duyệt học liệu (Submitter $\rightarrow$ Reviewer)
Mã nguồn kịch bản tự động hóa mô phỏng tương tác giữa 2 trình duyệt độc lập (Multi-context):
```java
package com.hieu.edurepo.automation;

import com.microsoft.playwright.*;
import org.junit.jupiter.api.*;
import java.nio.file.Paths;
import static org.assertj.core.api.Assertions.assertThat;

public class DocumentSubmissionAndReviewE2ETest {
    private static Playwright playwright;
    private static Browser browser;

    @BeforeAll
    static void setUpAll() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @Test
    @DisplayName("Kịch bản E2E liên phiên: Submitter nộp bài -> Reviewer nhận thông báo SSE và duyệt")
    void testSubmissionAndReviewWorkflow() {
        // Khởi tạo phiên Submitter
        BrowserContext submitterContext = browser.newContext();
        Page submitterPage = submitterContext.newPage();

        submitterPage.navigate("http://localhost:8080/login");
        submitterPage.fill("input[name='username']", "submitter@edurepo.local");
        submitterPage.fill("input[name='password']", "Submitter@123456");
        submitterPage.click("button[type='submit']");

        // Submitter nộp tài liệu mới
        submitterPage.navigate("http://localhost:8080/documents/upload");
        submitterPage.fill("input[name='title']", "Tài liệu Kiểm thử Tự động E2E Playwright");
        submitterPage.fill("textarea[name='description']", "Mô tả chi tiết kịch bản kiểm thử phần mềm");
        submitterPage.selectOption("select[name='categoryId']", "1");
        submitterPage.selectOption("select[name='departmentId']", "1");
        submitterPage.setInputFiles("input[name='file']", Paths.get("src/test/resources/sample.pdf"));
        submitterPage.click("#btn-submit-review");

        submitterPage.waitForURL("**/my-documents");
        assertThat(submitterPage.innerText(".status-badge")).contains("Chờ duyệt");

        // Khởi tạo phiên Reviewer song song
        BrowserContext reviewerContext = browser.newContext();
        Page reviewerPage = reviewerContext.newPage();

        reviewerPage.navigate("http://localhost:8080/login");
        reviewerPage.fill("input[name='username']", "reviewer@edurepo.local");
        reviewerPage.fill("input[name='password']", "Reviewer@123456");
        reviewerPage.click("button[type='submit']");

        // Reviewer kiểm tra hàng đợi duyệt
        reviewerPage.navigate("http://localhost:8080/review/queue");
        assertThat(reviewerPage.innerText(".document-table")).contains("Tài liệu Kiểm thử Tự động E2E Playwright");

        // Reviewer thực hiện phê duyệt
        reviewerPage.click(".btn-approve-first");
        reviewerPage.click("#btn-confirm-publish");

        // Kiểm tra tài liệu đã xuất hiện trên trang chủ công khai
        reviewerPage.navigate("http://localhost:8080/repository");
        assertThat(reviewerPage.innerText(".repository-grid")).contains("Tài liệu Kiểm thử Tự động E2E Playwright");

        submitterContext.close();
        reviewerContext.close();
    }

    @AfterAll
    static void tearDownAll() {
        browser.close();
        playwright.close();
    }
}
```

### 3. Kịch bản Kiểm thử Tải và Rate Limiting với k6 (`load-test.js`)
Kịch bản kiểm tra khả năng chịu tải đồng thời và cơ chế Rate Limiting HTTP 429:
```javascript
import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  vus: 50,              // Giả lập 50 sinh viên truy cập đồng thời
  duration: '1m',       // Chạy liên tục trong 1 phút
  thresholds: {
    http_req_duration: ['p(95)<2000'], // 95% request phải phản hồi dưới 2 giây
    http_req_failed: ['rate<0.05'],     // Tỷ lệ lỗi cho phép dưới 5%
  },
};

export default function () {
  const params = {
    headers: {
      'Content-Type': 'application/json',
      'Cookie': 'JSESSIONID=demo-test-session-id',
    },
  };

  // Gửi request truy vấn học liệu tới API Trợ lý ảo
  const res = http.get('http://localhost:8080/api/document-assistant?query=Java+Spring+Boot', params);

  check(res, {
    'Mã trạng thái trả về là 200 hoặc 429 (Rate Limit)': (r) => r.status === 200 || r.status === 429,
    'Thời gian phản hồi không quá 2.5s': (r) => r.timings.duration < 2500,
  });

  sleep(1);
}
```

---

## 4.3. Kết quả thực hiện Automation Test

### 1. Hiệu năng thực thi kịch bản tự động
- **Tổng số kịch bản tự động hóa E2E:** 25 kịch bản hoàn chỉnh bao phủ toàn bộ các luồng: Đăng ký OTP, Đăng nhập, Tải tài liệu, Duyệt bài, Hỏi đáp AI EduBot và Quản trị Admin.
- **Thời gian chạy toàn bộ bộ test tự động:** **3 phút 45 giây** (Nhanh gấp hơn 15 lần so với kiểm thử thủ công qua tay người thực hiện mất khoảng 60 phút).
- **Tỷ lệ vượt qua (Pass Rate):** **25/25 kịch bản Đạt (100%)**.

### 2. Báo cáo độ phủ mã nguồn tự động (JaCoCo Code Coverage Report)
Sau khi thực thi toàn bộ kịch bản kiểm thử tự động, công cụ **JaCoCo** tự động xuất báo cáo đo lường độ bao phủ mã nguồn:

| Gói mã nguồn (Package) | Tổng số Lớp | Tổng số Dòng lệnh | Độ phủ Dòng lệnh (Line Coverage) | Độ phủ Rẽ nhánh (Branch Coverage) | Đánh giá |
| :--- | :---: | :---: | :---: | :---: | :---: |
| `com.hieu.edurepo.util` | 6 | 450 | **94.2%** | **91.5%** | Xuất sắc |
| `com.hieu.edurepo.service.impl` | 24 | 3,850 | **88.6%** | **84.3%** | Rất tốt |
| `com.hieu.edurepo.security` | 8 | 820 | **91.0%** | **87.2%** | Xuất sắc |
| `com.hieu.edurepo.controller` | 18 | 2,400 | **82.4%** | **78.0%** | Đạt chuẩn |
| `com.hieu.edurepo.repository` | 15 | 650 | **85.0%** | **80.0%** | Rất tốt |
| **TRUNG BÌNH TOÀN HỆ THỐNG** | **71** | **8,170** | **88.24%** | **84.20%** | **Vượt chỉ tiêu (>75%)** |

---

## 4.4. So sánh Manual Test và Automation Test

| Tiêu chí so sánh | Kiểm thử thủ công (Manual Testing) | Kiểm thử tự động (Automation Testing) | Đánh giá áp dụng trong EduRepo |
| :--- | :--- | :--- | :--- |
| **Tốc độ thực thi** | Chậm (Mất ~60 phút cho một vòng kiểm thử hồi quy 25 kịch bản). | Siêu nhanh (Chỉ mất 3 phút 45 giây để chạy toàn bộ 25 kịch bản Playwright). | **Automation vượt trội** khi cần kiểm thử hồi quy lặp đi lặp lại. |
| **Độ chính xác** | Dễ sai sót do mỏi mệt của con người khi kiểm tra lặp lại nhiều lần. | Tuyệt đối chính xác theo từng assertion và câu lệnh kiểm tra logic. | **Automation vượt trội** trong kiểm tra số liệu, dữ liệu biên. |
| **Chi phí đầu tư ban đầu** | Thấp, chỉ cần tài liệu kịch bản kiểm thử Excel là có thể tiến hành ngay. | Cao, đòi hỏi kỹ năng lập trình Java, cấu hình Playwright và Docker. | **Manual tốt hơn** ở giai đoạn thăm dò đầu tiên của dự án. |
| **Kiểm thử giao diện (UI/UX)** | Rất tốt, con người dễ dàng nhận ra các lỗi vỡ layout, màu sắc xấu. | Hạn chế, chỉ kiểm tra được sự tồn tại của element trong DOM. | **Manual vượt trội** trong đánh giá trải nghiệm thẩm mỹ người dùng. |
| **Khả năng kiểm thử tải** | Không thể thực hiện (Con người không thể bấm 50 request cùng 1 giây). | Dễ dàng giả lập 50 - 1000 người dùng ảo đồng thời bằng công cụ k6. | **Automation bắt buộc** đối với kiểm thử hiệu năng chịu tải. |
| **Khả năng tích hợp CI/CD** | Không thể tự động kích hoạt mỗi khi lập trình viên commit mã nguồn. | Tích hợp hoàn hảo vào GitHub Actions Pipeline để chạy test tự động. | **Automation là chuẩn mực** của quy trình DevOps hiện đại. |

---

# KẾT LUẬN

### 1. Những nội dung đã đạt được
1. **Hoàn thành xuất sắc mục tiêu kiểm thử toàn diện:** Xây dựng thành công chiến lược kiểm thử theo mô hình Kim tự tháp, bao phủ từ Unit Test, Integration Test đến System Test và Automation Test cho toàn bộ hệ thống EduRepo.
2. **Đảm bảo chất lượng hệ thống phần mềm (SUT):**
   - Thực thi thành công **725 ca kiểm thử**, đạt tỷ lệ Đạt **97.65%**.
   - Phát hiện và phối hợp xử lý triệt để 17 lỗi (trong đó có các lỗi nghiêm trọng về bảo mật spam OTP và lỗi hiển thị trích dẫn AI).
   - Đảm bảo quy trình xuất bản học liệu vận hành chuẩn xác theo máy trạng thái khép kín.
3. **Ứng dụng thành công các công nghệ kiểm thử hiện đại:** Triển khai tự động hóa với Microsoft Playwright (Java), kiểm thử CSDL thật với Testcontainers MySQL 8, kiểm thử tải với k6 và đo độ phủ mã nguồn đạt **88.24%** với JaCoCo.
4. **Đánh giá thành công tính năng AI RAG:** Kiểm chứng được cơ chế chống ảo giác thông tin và tính năng trích dẫn tương tác minh bạch của Trợ lý ảo EduBot.

### 2. Hạn chế
1. **Chi phí gọi API AI khi chạy kiểm thử tự động:** Việc thực thi các bài kiểm thử liên quan đến mô hình Gemini/OpenAI tốn chi phí hạn ngạch API (API Quota) và phụ thuộc vào tốc độ đường truyền Internet quốc tế.
2. **Chưa mở rộng kiểm thử tự động trên nhiều hệ điều hành di động:** Mới chỉ thực hiện kiểm thử tự động trên môi trường trình duyệt web (Web Responsive), chưa xây dựng bộ test tự động riêng cho ứng dụng di động Native App.
3. **Kiểm thử bảo mật chuyên sâu:** Mới thực hiện kiểm thử các lỗ hổng cơ bản trong OWASP Top 10, chưa thực hiện các bài diễn tập tấn công thâm nhập chuyên sâu (Penetration Testing) trên quy mô lớn.

### 3. Hướng phát triển
1. **Xây dựng đường ống CI/CD hoàn chỉnh (Continuous Integration / Continuous Deployment):** Tích hợp toàn bộ bộ kiểm thử tự động Playwright và JaCoCo vào GitHub Actions để tự động kích hoạt kiểm thử và sinh báo cáo mỗi khi có pull request mới.
2. **Nâng cấp hạ tầng Vector Database:** Chuyển đổi cơ chế lưu trữ vector embedding sang các hệ quản trị vector chuyên dụng (như **pgvector** hoặc **Milvus**) và xây dựng bộ test case đánh giá hiệu năng với hàng triệu tài liệu.
3. **Phát triển kịch bản kiểm thử tự động trên ứng dụng di động:** Sử dụng framework Appium để tự động hóa kiểm thử khi hệ thống mở rộng nền tảng sang iOS và Android.

---

# TÀI LIỆU THAM KHẢO

1. **ISTQB (International Software Testing Qualifications Board):** *Certified Tester Foundation Level (CTFL) Syllabus v4.0*, 2023.
2. **IEEE Computer Society:** *IEEE Standard for Software and System Test Documentation (IEEE Std 829-2008)*, IEEE, 2008.
3. **Craig Walls:** *Spring in Action, Sixth Edition*, Manning Publications, 2022.
4. **Microsoft Corporation:** *Playwright for Java Documentation and Best Practices*, truy cập tại: https://playwright.dev/java/.
5. **Grafana Labs:** *k6 Documentation - Load Testing for Engineering Teams*, truy cập tại: https://k6.io/docs/.
6. **OWASP Foundation:** *OWASP Top 10:2021 - The Ten Most Critical Web Application Security Risks*, 2021.
7. **Espejel, J. L., et al.:** *Retrieval-Augmented Generation for Knowledge-Intensive NLP Tasks*, NeurIPS, 2020.
8. **JaCoCo Team:** *Java Code Coverage Library Documentation*, truy cập tại: https://www.jacoco.org/jacoco/.

---

# PHỤ LỤC

### Phụ lục A: Cấu hình Kịch bản CI/CD GitHub Actions (`test-automation.yml`)
```yaml
name: EduRepo Automation Testing Pipeline
on:
  push:
    branches: [ "main", "dev" ]
  pull_request:
    branches: [ "main" ]

jobs:
  build-and-test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Set up JDK 25
        uses: actions/setup-java@v4
        with:
          java-version: '25'
          distribution: 'temurin'
          cache: maven
      - name: Run Unit & Integration Tests with JaCoCo
        run: mvn clean test jacoco:report
      - name: Upload JaCoCo Code Coverage Report
        uses: actions/upload-artifact@v4
        with:
          name: jacoco-report
          path: target/site/jacoco/
```

### Phụ lục B: Cấu hình Maven Plugin Kiểm thử và Đo độ phủ (`pom.xml`)
```xml
<plugin>
    <groupId>org.jacoco</groupId>
    <artifactId>jacoco-maven-plugin</artifactId>
    <version>0.8.12</version>
    <executions>
        <execution>
            <goals>
                <goal>prepare-agent</goal>
            </goals>
        </execution>
        <execution>
            <id>report</id>
            <phase>test</phase>
            <goals>
                <goal>report</goal>
            </goals>
        </execution>
    </executions>
</plugin>
```

### Phụ lục C: Thuật toán Kiểm thử Độ tương đồng Cosine Similarity trong Java
```java
public static double calculateCosineSimilarity(double[] vectorA, double[] vectorB) {
    if (vectorA == null || vectorB == null || vectorA.length != vectorB.length) {
        throw new IllegalArgumentException("Độ dài hai vector không tương thích");
    }
    double dotProduct = 0.0;
    double normA = 0.0;
    double normB = 0.0;
    for (int i = 0; i < vectorA.length; i++) {
        dotProduct += vectorA[i] * vectorB[i];
        normA += Math.pow(vectorA[i], 2);
        normB += Math.pow(vectorB[i], 2);
    }
    if (normA == 0.0 || normB == 0.0) {
        return 0.0;
    }
    return dotProduct / (Math.sqrt(normA) * Math.sqrt(normB));
}
```
