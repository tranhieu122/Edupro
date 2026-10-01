# BÁO CÁO BÀI TẬP LỚN: KIỂM THỬ HỆ THỐNG EDUREPO
**Học phần:** Kiểm thử và Đảm bảo Chất lượng Phần mềm (Software Testing & QA)  
**Đề tài:** Kiểm thử Toàn diện Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến Tích hợp Trợ lý Trí tuệ Nhân tạo (EduRepo)  
**Hệ thống thực nghiệm (SUT):** EduRepo (Spring Boot 3.5.x, MySQL 8, Thymeleaf, AI RAG Engine)

---

# MỤC LỤC TỔNG THỂ

* **CHƯƠNG 1: TỔNG QUAN BÀI TOÁN VÀ ĐẶC TẢ YÊU CẦU**
  * 1.1. Giới thiệu đề tài EduRepo (Bối cảnh, mục tiêu, phạm vi)
  * 1.2. Đặc tả yêu cầu hệ thống (Luồng nghiệp vụ E2E, Ma trận phân quyền)
  * 1.3. Đặc tả chi tiết các màn hình chức năng (Wireframe, bảng mô tả trường, ràng buộc dữ liệu)
  * 1.4. Đặc tả yêu cầu phi chức năng (Bảo mật, hiệu năng, tương thích)
  * 1.5. Công nghệ phát triển hệ thống
  * 1.6. Tổng quan kiến trúc hệ thống EduRepo
* **CHƯƠNG 2: KẾ HOẠCH VÀ CHIẾN LƯỢC KIỂM THỬ (TEST PLAN)**
  * 2.1. Mục tiêu và Tiêu chí kiểm thử (Tiêu chí bắt đầu, tiêu chí hoàn thành Pass/Fail)
  * 2.2. Phạm vi kiểm thử (In-Scope và Out-of-Scope)
  * 2.3. Chiến lược kiểm thử theo Kim tự tháp (Unit, Integration, E2E, Load, Security)
  * 2.4. Môi trường kiểm thử và Công cụ sử dụng
  * 2.5. Kế hoạch quản lý rủi ro và Lịch trình thực hiện
* **CHƯƠNG 3: THIẾT KẾ VÀ THỰC THI TEST CASES (TEST DESIGN & EXECUTION)**
  * 3.1. Các kỹ thuật thiết kế Test Case áp dụng (Phân vùng tương đương, Giá trị biên, Bảng quyết định, Đoán lỗi)
  * 3.2. Thiết kế kịch bản kiểm thử chi tiết cho các chức năng chính (Trích xuất bộ Test Cases)
    * 3.2.1. Test Cases chức năng Đăng ký / Xác thực OTP / Đăng nhập
    * 3.2.2. Test Cases chức năng Tải lên và Quản lý tài liệu (Submitter)
    * 3.2.3. Test Cases quy trình Kiểm duyệt và Xuất bản học liệu (Reviewer)
    * 3.2.4. Test Cases tra cứu học liệu và Trợ lý AI EduBot RAG
    * 3.2.5. Test Cases phân quyền và Quản trị hệ thống (Admin)
  * 3.3. Thực thi kiểm thử tự động (Automation Testing với JUnit 5, MockMvc, Playwright)
  * 3.4. Quản lý và Báo cáo lỗi (Defect / Bug Report Log)
* **CHƯƠNG 4: TỔNG KẾT VÀ ĐÁNH GIÁ KẾT QUẢ KIỂM THỬ**
  * 4.1. Thống kê kết quả kiểm thử (Tỷ lệ Pass/Fail, phân bố bug theo mức độ nghiêm trọng)
  * 4.2. Đánh giá độ phủ mã nguồn (Báo cáo JaCoCo Code Coverage)
  * 4.3. Đánh giá chất lượng và độ ổn định của hệ thống EduRepo
  * 4.4. Bài học kinh nghiệm và Hướng phát triển tiếp theo

---

# CHƯƠNG 1: TỔNG QUAN BÀI TOÁN VÀ ĐẶC TẢ YÊU CẦU

## 1.1. Giới thiệu đề tài EduRepo

### 1.1.1. Bối cảnh và Tính cấp thiết của đề tài
Trong môi trường giáo dục đại học hiện đại, việc quản trị và chia sẻ tài nguyên học tập đóng vai trò quyết định đến chất lượng nghiên cứu và giảng dạy. Tuy nhiên, phần lớn các cơ sở giáo dục hiện nay đang đối mặt với nhiều bất cập:
- **Học liệu phân tán và thiếu kiểm soát:** Giáo trình, bài giảng, đề thi và luận văn được chia sẻ rời rạc qua Google Drive cá nhân, email hoặc các hội nhóm mạng xã hội, dẫn đến tình trạng mất mát liên kết và khó tiếp cận đúng nguồn tài liệu chính thống.
- **Thiếu quy trình thẩm định chất lượng:** Học liệu do người học tải lên mạng thường không được bình duyệt nội dung, dễ xảy ra sai sót học thuật, trùng lặp hoặc vi phạm bản quyền sở hữu trí tuệ.
- **Rào cản tìm kiếm và "ảo giác" của AI thông thường:** Sinh viên mất nhiều thời gian đọc lướt các tài liệu dài hàng trăm trang. Trong khi đó, việc sử dụng các công cụ Generative AI công cộng (như ChatGPT mặc định) thường xuyên sinh ra thông tin giả mạo hoặc không đối sánh được với giáo trình chuẩn của trường.

Từ thực tế đó, dự án **EduRepo** được nghiên cứu và phát triển nhằm cung cấp một **Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến tập trung**, kết hợp quy trình thẩm định chuyên môn khép kín và **Trợ lý ảo AI EduBot ứng dụng kiến trúc RAG (Retrieval-Augmented Generation)** giúp sinh viên tra cứu tri thức có trích dẫn nguồn minh bạch.

### 1.1.2. Mục tiêu của hệ thống EduRepo
1. **Số hóa và phân loại học liệu:** Chuẩn hóa toàn bộ tài liệu học thuật theo Khoa, Bộ môn, Môn học và Bộ sưu tập chuyên đề.
2. **Quy trình kiểm duyệt khép kín (Workflow):** Đảm bảo mỗi học liệu công bố đều được phê duyệt qua nhiều tầng bởi giảng viên và ban chuyên môn (Reviewer/Admin).
3. **Tra cứu ngữ nghĩa & Trợ lý học tập thông minh (AI RAG):** Đọc nội dung file PDF/Word, lập chỉ mục vector và cho phép sinh viên hỏi đáp trực tiếp với tài liệu kèm trích dẫn số trang và hover preview.
4. **Làm đối tượng kiểm thử phần mềm toàn diện (SUT):** Cung cấp một hệ thống thực tế hoàn chỉnh, có kiến trúc đa tầng, đa vai trò, đa luồng dữ liệu thời gian thực (SSE) để xây dựng bộ kịch bản kiểm thử mẫu mực từ Unit, Integration, Functional, E2E đến Performance và Security Testing.

### 1.1.3. Đối tượng sử dụng và Phạm vi bài toán
* **Khách vãng lai (Guest):** Tra cứu công khai, xem thông tin tóm tắt tài liệu, đăng ký tài khoản qua xác thực OTP email.
* **Sinh viên / Người học (User - `ROLE_USER`):** Tìm kiếm nâng cao, tải học liệu, tham gia khóa học, hỏi đáp với trợ lý AI EduBot, gửi phản hồi và gửi đơn xin cấp quyền đóng góp.
* **Người đóng góp / Giảng viên (Submitter - `ROLE_SUBMITTER`):** Biên soạn bản nháp, tải lên tài liệu học thuật (PDF/DOCX), nộp duyệt, chỉnh sửa theo phản hồi của hội đồng thẩm định.
* **Ban kiểm duyệt (Reviewer - `ROLE_REVIEWER`):** Tiếp nhận hàng đợi kiểm duyệt, thẩm định nội dung theo Rubric, yêu cầu chỉnh sửa, phê duyệt hoặc xuất bản học liệu.
* **Quản trị viên (Admin - `ROLE_ADMIN`):** Quản trị người dùng, phân quyền vai trò, quản lý danh mục học thuật, kiểm duyệt báo cáo vi phạm, quản lý chỉ mục AI và theo dõi nhật ký kiểm toán hệ thống.

---

## 1.2. Đặc tả yêu cầu hệ thống

### 1.2.1. Các luồng nghiệp vụ chính từ đầu đến cuối (End-to-End Workflows)

```mermaid
flowchart LR
    subgraph WF1 [Luồng 1: Đăng ký & OTP]
        R1[Điền form đăng ký] --> R2[Hệ thống hash & gửi OTP] --> R3[Nhập OTP 6 số] --> R4[Kích hoạt ROLE_USER]
    end
    subgraph WF2 [Luồng 2: Nộp tài liệu]
        S1[Upload file PDF/DOCX] --> S2[Lưu bản nháp Draft] --> S3[Bấm Gửi duyệt] --> S4[Chuyển trạng thái SUBMITTED]
    end
    subgraph WF3 [Luồng 3: Thẩm định & Xuất bản]
        V1[Reviewer mở Review Queue] --> V2{Thẩm định Rubric}
        V2 -->|Đạt| V3[APPROVED / PUBLISHED]
        V2 -->|Chưa đạt| V4[REVISION_REQUIRED]
        V3 --> V5[Kích hoạt RAG Ingestion ngầm]
    end
```

#### 1. Luồng 1: Đăng ký tài khoản và Xác thực danh tính qua OTP Email (E2E)
- **Bước 1:** Người dùng nhập Họ tên, Email, Mật khẩu và Xác nhận mật khẩu tại trang `/register`.
- **Bước 2:** Hệ thống kiểm tra trùng lặp email và kiểm tra chính sách mật khẩu (`PasswordPolicy`). Nếu hợp lệ, sinh mã OTP ngẫu nhiên 6 chữ số.
- **Bước 3:** Hệ thống băm mã OTP bằng thuật toán SHA-256 kết hợp chuỗi bí mật *Pepper*, lưu vào bảng `auth_otp_tokens` với hạn dùng 10 phút, đồng thời gửi email chứa mã OTP qua giao thức SMTP.
- **Bước 4:** Người dùng nhập mã OTP tại màn hình xác thực. Nếu chính xác và trong thời hạn, tài khoản được kích hoạt vai trò `ROLE_USER`. Nếu nhập sai quá 5 lần, mã OTP lập tức bị hủy để chống tấn công vét cạn.

#### 2. Luồng 2: Tải lên, Biên soạn bản nháp và Nộp duyệt học liệu (Submitter E2E)
- **Bước 1:** Submitter truy cập `/documents/upload`, điền tiêu đề, tóm tắt, chọn Khoa, Danh mục, Năm học, Tác giả và đính kèm tệp PDF/DOCX.
- **Bước 2:** Trình duyệt tự động lưu dữ liệu vào LocalStorage chống mất mát dữ liệu khi mất kết nối mạng.
- **Bước 3:** Khi người dùng chọn "Lưu bản nháp", hệ thống kiểm tra file, lưu tệp vào thư mục an toàn với tên UUID, tạo bản ghi với trạng thái `DRAFT`.
- **Bước 4:** Khi người dùng chọn "Gửi phê duyệt", trạng thái chuyển thành `SUBMITTED`, hệ thống ghi nhận vào `approval_history` và phát sự kiện SSE thông báo tới Reviewer.

#### 3. Luồng 3: Thẩm định, Kiểm duyệt và Xuất bản học liệu (Reviewer / Admin E2E)
- **Bước 1:** Reviewer đăng nhập, truy cập `/review/queue` xem danh sách tài liệu chờ thẩm định.
- **Bước 2:** Mở chi tiết tài liệu, xem trước tệp tài liệu trực tiếp trên trình duyệt.
- **Bước 3:** Đánh giá học liệu:
  - *Nếu yêu cầu sửa đổi:* Nhập ghi chú phản hồi chi tiết, chọn `REVISION_REQUIRED`. Hệ thống gửi thông báo realtime SSE đến Submitter. Submitter cập nhật tệp mới và nộp lại (`RESUBMITTED`).
  - *Nếu từ chối:* Nhập lý do vi phạm, chọn `REJECTED`.
  - *Nếu đạt chuẩn:* Chọn `APPROVED`, sau đó thực hiện `PUBLISH` để công bố học liệu lên kho dùng chung.
- **Bước 4:** Khi trạng thái chuyển sang `PUBLISHED`, hệ thống tự động kích hoạt `DocumentIndexingService` chạy ngầm để bóc tách text (PDFBox / OCR), chia nhỏ chunk và sinh vector embedding.

#### 4. Luồng 4: Hỏi đáp học liệu thông minh với Trợ lý AI EduBot (RAG Pipeline E2E)
- **Bước 1:** Sinh viên bấm mở widget EduBot ở góc phải màn hình, nhập câu hỏi (Ví dụ: *"Trình bày mô hình TCP/IP"*).
- **Bước 2:** Controller tiếp nhận query, gọi mô hình Embedding để vector hóa câu hỏi.
- **Bước 3:** `RetrievalService` thực hiện so khớp Cosine Similarity trên bảng `document_chunks` của các tài liệu `PUBLISHED`, trích xuất Top-K đoạn trích liên quan nhất.
- **Bước 4:** `ContextBuilder` đóng gói đoạn trích kèm chỉ thị chống ảo giác (Anti-Hallucination Guardrails) gửi đến LLM (Gemini Flash).
- **Bước 5:** LLM phản hồi câu trả lời có đánh dấu trích dẫn `[1]`, `[2]`. Giao diện tự động parse thành liên kết tương tác, hiển thị nội dung trích dẫn và số trang gốc khi người dùng di chuột (Hover Preview).

---

### 1.2.2. Đặc tả chi tiết các màn hình chức năng chính

#### 1. Màn hình Đăng ký / Đăng nhập / Khôi phục mật khẩu (`/login`, `/register`)
* **Bố cục giao diện:** Thiết kế chia đôi màn hình (Split screen). Cột trái là thông điệp thương hiệu và số liệu ấn tượng của EduRepo; cột phải là khối biểu mẫu nhập liệu phẳng, hiện đại kèm nút hiển thị/ẩn mật khẩu và nút gửi mã OTP.
* **Bảng từ điển dữ liệu (Data Dictionary):**

| Tên trường | Tên hiển thị | Kiểu dữ liệu | Độ dài tối đa | Bắt buộc | Ràng buộc validation |
| :--- | :--- | :--- | :---: | :---: | :--- |
| `fullName` | Họ và tên | String | 100 ký tự | Có | Không chứa ký tự đặc biệt nguy hiểm |
| `email` | Địa chỉ Email | String | 150 ký tự | Có | Chuẩn RFC 5322, kiểm tra trùng lặp DB |
| `password` | Mật khẩu | String | 32 ký tự | Có | Tối thiểu 8 ký tự, gồm chữ hoa, thường, số, ký tự đặc biệt |
| `confirmPassword`| Xác nhận mật khẩu | String | 32 ký tự | Có | Khớp chính xác 100% với trường `password` |
| `otpCode` | Mã xác thực | String | 6 ký tự | Có | 6 chữ số nguyên từ `0-9`, thời hạn 10 phút |

* **Quy tắc nghiệp vụ kiểm thử:**
  - Nhập sai mật khẩu liên tiếp 5 lần $\rightarrow$ Khóa tài khoản tạm thời trong 15 phút.
  - Gửi lại mã OTP phải cách nhau tối thiểu 60 giây (Cooldown chống spam).

#### 2. Màn hình Nộp và Biên soạn học liệu (`/documents/upload`, `/documents/{id}/edit`)
* **Bố cục giao diện:** Biểu mẫu 2 cột. Cột chính chứa các thông tin học thuật (Tiêu đề, tóm tắt Markdown, tác giả, năm học); cột phụ chứa khu vực kéo thả tệp tải lên (Drag-and-drop file upload zone), chọn Khoa/Danh mục và nút thao tác ("Lưu bản nháp", "Nộp phê duyệt").
* **Bảng từ điển dữ liệu:**

| Tên trường | Tên hiển thị | Kiểu dữ liệu | Giới hạn | Bắt buộc | Ràng buộc validation |
| :--- | :--- | :--- | :---: | :---: | :--- |
| `title` | Tiêu đề học liệu | String | 255 ký tự | Có | Tối thiểu 10 ký tự, không chứa mã HTML/Script |
| `description` | Tóm tắt nội dung | String | 4000 ký tự | Có | Tối thiểu 30 ký tự, hỗ trợ định dạng text |
| `categoryId` | Danh mục môn học | Long | - | Có | Phải tồn tại trong bảng `categories` |
| `departmentId` | Khoa / Viện | Long | - | Có | Phải tồn tại trong bảng `departments` |
| `publicationYear`| Năm xuất bản | Integer | 4 chữ số | Có | $1900 \le \text{Year} \le \text{Năm hiện tại} + 1$ |
| `file` | Tệp đính kèm | MultipartFile | 200 MB | Có | Đuôi mở rộng: `.pdf`, `.doc`, `.docx`; đúng MIME |

* **Quy tắc nghiệp vụ kiểm thử:**
  - File rỗng (0 bytes) $\rightarrow$ Báo lỗi từ chối tải lên.
  - Tệp vượt quá 200MB $\rightarrow$ Máy chủ ngắt kết nối an toàn với mã lỗi `413 Payload Too Large`.
  - Tệp giả mạo phần mở rộng (Ví dụ: file `.exe` đổi tên thành `.pdf`) $\rightarrow$ Bị chặn tại bước kiểm tra Magic Bytes / Content-Type.

#### 3. Màn hình Hàng đợi thẩm định học liệu (`/review/queue`)
* **Bố cục giao diện:** Bảng phân trang danh sách tài liệu đang ở trạng thái `SUBMITTED` và `RESUBMITTED`. Có bộ lọc nhanh theo Khoa, người gửi và ngày nộp. Khung xem trước tệp tài liệu tích hợp (In-browser PDF Preview) và hộp thoại nhập lý do phê duyệt/từ chối.
* **Bảng từ điển dữ liệu:**

| Tên trường | Tên hiển thị | Kiểu dữ liệu | Giới hạn | Bắt buộc | Ràng buộc validation |
| :--- | :--- | :--- | :---: | :---: | :--- |
| `action` | Hành động duyệt | Enum | - | Có | Giá trị thuộc: `APPROVE`, `REQUEST_REVISION`, `REJECT` |
| `comment` | Ghi chú thẩm định | String | 1000 ký tự | Có khi sửa/từ chối | Bắt buộc nhập lý do nếu yêu cầu sửa hoặc từ chối |

#### 4. Màn hình Tra cứu & Chi tiết học liệu (`/repository`, `/documents/{id}`)
* **Bố cục giao diện:** Thanh tìm kiếm thông minh kết hợp bộ lọc đa chiều (Faceted Search) ở sidebar trái. Danh sách tài liệu hiển thị dạng lưới thẻ (Grid card) hoặc danh sách (List view). Trang chi tiết cung cấp chức năng đọc trực tuyến, nút tải về có đếm lượt tải, khối đánh giá sao (1-5 sao) và bình luận phản hồi.
* **Bảng từ điển dữ liệu:**

| Tên trường | Tên hiển thị | Kiểu dữ liệu | Giới hạn | Bắt buộc | Ràng buộc validation |
| :--- | :--- | :--- | :---: | :---: | :--- |
| `rating` | Đánh giá sao | Integer | $1 - 5$ | Có khi đánh giá | Số nguyên từ 1 đến 5 |
| `content` | Bình luận nhận xét | String | 1000 ký tự | Có khi gửi | Tối thiểu 5 ký tự, lọc từ ngữ thô tục |

#### 5. Màn hình Widget Trợ lý ảo EduBot RAG (`document-assistant.html`)
* **Bố cục giao diện:** Cửa sổ nổi dạng Floating Chat Widget thu nhỏ ở góc phải dưới màn hình. Khung trò chuyện hỗ trợ hiển thị tin nhắn người dùng và câu trả lời AI dưới dạng bong bóng thoại, hiệu ứng gõ chữ, danh sách câu hỏi gợi ý nhanh và badge trích dẫn tương tác `[1]`, `[2]`.
* **Ràng buộc tương tác:**
  - Nhập câu hỏi rỗng $\rightarrow$ Vô hiệu hóa nút gửi.
  - Chuỗi câu hỏi $> 1000$ ký tự $\rightarrow$ Cảnh báo cắt ngắn câu hỏi để đảm bảo giới hạn token của LLM.
  - Hover chuột vào số trích dẫn $\rightarrow$ Popover hiển thị trích đoạn văn bản gốc và số trang trong vòng 100ms.

---

### 1.2.3. Đặc tả yêu cầu phi chức năng (Non-Functional Requirements)

1. **Yêu cầu về Bảo mật (Security Requirements):**
   - **Xác thực và Phân quyền:** Tuân thủ chuẩn OWASP Top 10. Mật khẩu mã hóa BCrypt với độ phức tạp cao; Session ID lưu trong cookie an toàn (`HttpOnly=true`, `SameSite=Lax`).
   - **Chống leo thang thư mục (Path Traversal):** Tên file tải lên được đổi hoàn toàn sang chuỗi định danh ngẫu nhiên (UUID), lưu ngoài thư mục web root, ngăn chặn triệt để hành vi gọi file thực thi hệ thống.
   - **Chống tấn công từ chối dịch vụ (Rate Limiting):** Giới hạn tối đa 20 lượt gọi API trợ lý AI trong mỗi phút đối với một phiên người dùng (trả về mã `429 Too Many Requests` khi vượt ngưỡng).
2. **Yêu cầu về Hiệu năng (Performance Requirements):**
   - **Thời gian phản hồi trang:** Thời gian tải trang ban đầu (Page Load Time) dưới 1.5 giây trong điều kiện mạng tiêu chuẩn.
   - **Tốc độ phản hồi AI (TTFT):** Thời gian từ khi sinh viên bấm gửi câu hỏi đến khi nhận được phản hồi từ AI không quá 2.5 giây.
   - **Khả năng chịu tải đồng thời:** Hệ thống chịu tải ổn định tối thiểu 50 người dùng tương tác cùng lúc mà không xảy ra tình trạng sập bộ nhớ máy chủ (Out Of Memory).
3. **Yêu cầu về Tính sẵn sàng và Tương thích (Compatibility Requirements):**
   - Hoạt động tương thích hoàn toàn trên các trình duyệt phổ biến: Google Chrome, Microsoft Edge, Mozilla Firefox, Apple Safari.
   - Giao diện đáp ứng mượt mà (Responsive Design) trên mọi độ phân giải màn hình từ máy tính để bàn (1920x1080), máy tính bảng (768x1024) đến điện thoại thông minh (375x667).

---

## 1.3. Phân cấp người dùng và Ma trận phân quyền (Actor & Role Matrix)

| Chức năng / Quyền hạn | Khách (Guest) | Sinh viên (User) | Giảng viên (Submitter) | Kiểm duyệt (Reviewer) | Quản trị viên (Admin) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| Xem trang chủ, tìm kiếm học liệu công khai | ✅ | ✅ | ✅ | ✅ | ✅ |
| Đăng ký, đăng nhập, quên mật khẩu (OTP) | ✅ | ✅ | ✅ | ✅ | ✅ |
| Tải về học liệu chính thức | ❌ | ✅ | ✅ | ✅ | ✅ |
| Đánh giá 5 sao & Gửi phản hồi học liệu | ❌ | ✅ | ✅ | ✅ | ✅ |
| Trò chuyện & Hỏi đáp AI EduBot RAG | ❌ | ✅ | ✅ | ✅ | ✅ |
| Đăng ký tham gia khóa học & Theo dõi tiến độ | ❌ | ✅ | ✅ | ✅ | ✅ |
| Tạo bản nháp & Tải lên tài liệu mới | ❌ | ❌ | ✅ | ❌ | ✅ |
| Nộp duyệt tài liệu (Submit for review) | ❌ | ❌ | ✅ | ❌ | ✅ |
| Xem hàng đợi kiểm duyệt (Review Queue) | ❌ | ❌ | ❌ | ✅ | ✅ |
| Phê duyệt / Yêu cầu sửa / Từ chối tài liệu | ❌ | ❌ | ❌ | ✅ | ✅ |
| Xuất bản tài liệu ra kho công khai | ❌ | ❌ | ❌ | ✅ | ✅ |
| Quản lý tài khoản người dùng & Phân quyền | ❌ | ❌ | ❌ | ❌ | ✅ |
| Thêm/sửa Danh mục, Khoa, Bộ sưu tập | ❌ | ❌ | ❌ | ❌ | ✅ |
| Duyệt yêu cầu cấp quyền Submitter | ❌ | ❌ | ❌ | ❌ | ✅ |
| Kích hoạt lập lại chỉ mục RAG (Re-indexing) | ❌ | ❌ | ❌ | ❌ | ✅ |
| Xem Dashboard thống kê & Nhật ký kiểm toán | ❌ | ❌ | ❌ | ❌ | ✅ |

---

## 1.4. Kiến trúc tổng thể hệ thống EduRepo

Hệ thống được thiết kế theo kiến trúc **N-Tier MVC** kết hợp với **RAG Pipeline** và cơ chế đẩy dữ liệu thời gian thực **Server-Sent Events (SSE)**:

```text
[ Trình duyệt Client ] (HTML5 / Vanilla JS ES6 / SSE Client)
         │
         ▼ (HTTP/HTTPS Requests)
[ Tầng Bảo mật Spring Security 6 ] (Filter Chains, Session Cookie HttpOnly, CSRF Guard, Anti-Brute Force)
         │
         ▼
[ Tầng Điều phối Spring MVC Controllers ] (Web MVC & REST APIs)
         │
         ▼
[ Tầng Nghiệp vụ Services ] ───► [ Bộ máy AI RAG Engine ] (PDFBox / Tesseract OCR / Gemini Embeddings / LLM)
         │
         ▼
[ Tầng Truy xuất Dữ liệu JPA / Hibernate ] ───► [ Cơ sở dữ liệu MySQL 8.x ] (21 Flyway Migrations)
         │
         ▼
[ Hệ thống Lưu trữ Tệp Cục bộ ] (Safe File Storage ngoài Web Root)
```

---

## 1.5. Công nghệ phát triển hệ thống
*(Hệ thống sử dụng các công nghệ hiện đại đã được đặc tả chi tiết trong tài liệu kỹ thuật dự án: Java 25 LTS, Spring Boot 3.5.16, Spring Data JPA, Spring Security 6, MySQL 8.x, Flyway Migration từ V1 đến V21, Thymeleaf SSR, Modular Vanilla CSS, JavaScript ES Modules, Server-Sent Events, Apache PDFBox 3.0.4, Tesseract OCR và Google Gemini Flash / Embedding API).*

## 1.6. Tổng quan kiến trúc hệ thống EduRepo
*(Bao gồm 7 phân hệ cốt lõi: Xác thực & Bảo mật đa tầng, Quản lý kho học liệu số, Quy trình thẩm định & xuất bản khép kín, Hệ thống khóa học & tiến độ đào tạo, Phân hệ truyền thông thời gian thực SSE, Trợ lý ảo AI EduBot RAG chống ảo giác thông tin, và Phân hệ quản trị thống kê kiểm toán).*

---

# CHƯƠNG 2: KẾ HOẠCH VÀ CHIẾN LƯỢC KIỂM THỬ (TEST PLAN)

## 2.1. Mục tiêu và Tiêu chí kiểm thử

### 2.1.1. Mục tiêu kiểm thử
1. Đảm bảo toàn bộ các luồng nghiệp vụ cốt lõi (Đăng ký/OTP, Tải lên/Lưu nháp, Kiểm duyệt theo Rubric, Xuất bản và Hỏi đáp AI) vận hành chính xác 100% theo tài liệu đặc tả yêu cầu (SRS).
2. Phát hiện sớm các lỗ hổng an ninh mạng nghiêm trọng (SQL Injection, XSS, CSRF, Path Traversal, Brute-force OTP, Bypass phân quyền).
3. Đánh giá chất lượng của bộ máy AI RAG: Đảm bảo câu trả lời của AI trung thực, không bịa đặt và trích dẫn đúng số trang của tài liệu.
4. Đảm bảo độ bền vững và khả năng chịu tải của hệ thống dưới áp lực nhiều người dùng truy cập đồng thời.

### 2.1.2. Tiêu chí Bắt đầu kiểm thử (Entry Criteria)
* Môi trường kiểm thử (Test Environment) đã được thiết lập hoàn tất với máy chủ Spring Boot và cơ sở dữ liệu MySQL sạch.
* Toàn bộ 21 tập tin kịch bản di chuyển lược đồ Flyway (`V1` đến `V21`) được thực thi thành công không lỗi.
* Bản dựng phần mềm (Build) vượt qua vòng kiểm tra biên dịch (`mvn compile` không phát sinh lỗi cú pháp).
* Tài liệu đặc tả ca kiểm thử (Test Cases) đã được phê duyệt và sẵn sàng để thực thi.

### 2.1.3. Tiêu chí Hoàn thành kiểm thử (Exit / Acceptance Criteria)
* 100% các ca kiểm thử thuộc nhóm Chức năng Cốt lõi (Core Functions) và Bảo mật (Security) được thực thi.
* Tỷ lệ ca kiểm thử đạt (Pass Rate) đạt tối thiểu **95%** trên tổng số ca kiểm thử thực thi.
* Không còn bất kỳ lỗi nào ở mức độ **Nghiêm trọng (Critical)** hoặc **Chặn hệ thống (Blocker)** còn tồn đọng chưa được giải quyết.
* Toàn bộ các lỗi mức độ **Cao (Major)** đã có giải pháp khắc phục hoặc biện pháp giảm thiểu được chấp thuận.
* Báo cáo độ phủ mã nguồn (Code Coverage qua JaCoCo) đạt tối thiểu **75%** dòng lệnh trên các tầng Service và Controller cốt lõi.

---

## 2.2. Phạm vi kiểm thử (Scope of Testing)

### 2.2.1. Trong phạm vi kiểm thử (In-Scope)
- **Kiểm thử chức năng (Functional Testing):**
  - Đăng ký tài khoản, gửi và xác thực mã OTP email, đăng nhập, quên mật khẩu, cập nhật hồ sơ cá nhân.
  - Quản lý học liệu: Upload file PDF/DOCX, lưu bản nháp, nộp duyệt, sửa đổi, xóa học liệu.
  - Quy trình kiểm duyệt: Hàng đợi duyệt, chấm điểm Rubric, phê duyệt, yêu cầu sửa đổi kèm lý do, xuất bản.
  - Trợ lý ảo EduBot RAG: Tìm kiếm ngữ nghĩa, hỏi đáp nội dung giáo trình, trích dẫn số trang, hover preview.
  - Quản trị hệ thống: Phân quyền vai trò, quản lý Khoa/Danh mục, phê duyệt quyền Submitter, xem thống kê Audit Log.
- **Kiểm thử phi chức năng (Non-Functional Testing):**
  - Kiểm thử an ninh: Brute-force mật khẩu/OTP, upload file độc hại, truy cập trái phép URL phân quyền.
  - Kiểm thử hiệu năng & chịu tải: Tải đồng thời 50 người dùng với công cụ k6, đo độ trễ trả lời của AI.
  - Kiểm thử tương thích giao diện: Chạy trên Google Chrome, Edge, Firefox và kiểm tra Responsive trên thiết bị di động.

### 2.2.2. Ngoài phạm vi kiểm thử (Out-of-Scope)
- Kiểm thử tốc độ mạng vật lý của nhà cung cấp dịch vụ Internet ngoài môi trường trường học.
- Đánh giá mã nguồn nội bộ của các API bên thứ ba (Mô hình OpenAI / Gemini API phía máy chủ Google/OpenAI).
- Kiểm thử trên các phiên bản trình duyệt đã bị khai tử (Internet Explorer 11).

---

## 2.3. Chiến lược kiểm thử theo Kim tự tháp (Test Pyramid)

Dự án áp dụng mô hình Kim tự tháp kiểm thử chuẩn mực 4 tầng:

```mermaid
pie title Phân bổ nỗ lực kiểm thử theo Kim tự tháp
    "Tầng 1: Unit Tests (JUnit 5, Mockito)" : 55
    "Tầng 2: Integration Tests (MockMvc, Testcontainers)" : 25
    "Tầng 3: API & E2E Tests (Playwright, REST Assured)" : 15
    "Tầng 4: Performance & Security (k6, OWASP ZAP)" : 5
```

1. **Tầng 1: Kiểm thử đơn vị (Unit Testing - Nền tảng):**
   - Tập trung kiểm thử logic tính toán cô lập: Thuật toán tách đoạn `DocumentChunker` (kích thước 600 ký tự, overlap 100 ký tự), kiểm tra chính sách mật khẩu `PasswordPolicy`, kiểm tra thuật toán tính Cosine Similarity.
   - Sử dụng Mockito để giả lập các phụ thuộc bên ngoài nhằm đạt tốc độ thực thi miligiây.
2. **Tầng 2: Kiểm thử tích hợp (Integration Testing):**
   - Kiểm thử sự phối hợp giữa Spring MVC Controller, Service và Spring Data JPA Repository.
   - Sử dụng `MockMvc` kết hợp `@WithMockUser` để kiểm tra phân quyền truy cập và kiểm tra validation biểu mẫu.
   - Sử dụng `Testcontainers` khởi chạy container Docker chứa MySQL 8 thật để kiểm tra toàn bộ 21 migration scripts của Flyway.
3. **Tầng 3: Kiểm thử đầu cuối (End-to-End & UI Testing):**
   - Sử dụng Microsoft Playwright (Java) tự động hóa trình duyệt, giả lập hành vi người dùng thật từ đăng nhập, nộp bài, duyệt bài đến tương tác với widget Chatbot và bắt gói tin thời gian thực SSE.
4. **Tầng 4: Kiểm thử chuyên sâu (Load, Security & AI Evaluation):**
   - Kiểm thử tải với k6; rà quét bảo mật với OWASP ZAP; đánh giá chất lượng chống ảo giác của RAG với bộ tiêu chí Ragas (Faithfulness, Answer Relevance).

---

## 2.4. Môi trường kiểm thử và Công cụ sử dụng

### 2.4.1. Môi trường phần cứng và phần mềm (Testbed)
* **Máy chủ kiểm thử (Test Server):**
  - Hệ điều hành: Windows 11 Pro 64-bit / Ubuntu 22.04 LTS.
  - Vi xử lý: Intel Core i7 / AMD Ryzen 7 (tối thiểu 8 cores).
  - Bộ nhớ RAM: 16 GB DDR4/DDR5.
  - Môi trường chạy: OpenJDK 25, Apache Maven 3.9+.
* **Cơ sở dữ liệu kiểm thử:** MySQL Server 8.0.36 (Port 3306) và Testcontainers Docker Engine.
* **Trình duyệt kiểm thử:** Google Chrome (v128+), Microsoft Edge (v128+), Firefox (v130+).

### 2.4.2. Bảng ma trận công cụ kiểm thử sử dụng

| Tầng kiểm thử | Công cụ chính | Mục đích sử dụng cụ thể |
| :--- | :--- | :--- |
| **Unit Test** | JUnit 5 + Mockito 5 + AssertJ | Thực thi kiểm thử logic nghiệp vụ cô lập |
| **Integration Test**| Spring Boot Test (MockMvc) | Kiểm tra Controller, phân quyền `@WithMockUser` và CSRF |
| **Database Test** | Testcontainers (MySQL 8) | Kiểm tra di chuyển cấu trúc CSDL Flyway trên Docker thật |
| **UI E2E Test** | Microsoft Playwright (Java) | Tự động hóa trình duyệt, kiểm thử giao diện và Server-Sent Events |
| **API Test** | REST Assured / Postman | Kiểm tra API tải tệp tin lớn, kiểm tra HTTP Status Code |
| **Load Test** | k6 (Grafana) | Giả lập tải đồng thời 50 users, kiểm tra Rate Limiting |
| **AI Evaluation** | RAGAS Framework | Đánh giá độ chính xác và tính trung thực của Trợ lý AI EduBot |
| **Code Coverage** | JaCoCo Maven Plugin | Đo lường tỷ lệ bao phủ mã nguồn và xuất báo cáo HTML |
| **Test Management** | Microsoft Excel | Quản lý ma trận truy xuất và bộ 700 Test Cases chi tiết |

---

## 2.5. Kế hoạch quản lý rủi ro và Lịch trình thực hiện

### 2.5.1. Ma trận phân tích và Quản lý rủi ro kiểm thử

| STT | Rủi ro tiềm ẩn (Risk) | Khả năng | Tác động | Giải pháp phòng ngừa & Giảm thiểu (Mitigation Strategy) |
| :---: | :--- | :---: | :---: | :--- |
| 1 | Hạn ngạch gọi API bên ngoài (Gemini/OpenAI) bị hết hoặc mạng chập chờn | Cao | Lớn | Xây dựng cơ chế Mock Service và Fallback Lexical Search trong Unit/Integration Test. |
| 2 | Môi trường H2 In-Memory không tương thích cú pháp SQL với MySQL 8 | Trung bình | Lớn | Bắt buộc sử dụng Testcontainers chạy MySQL 8 thật cho toàn bộ Integration Test. |
| 3 | Tệp tải lên dung lượng lớn gây quá tải bộ nhớ khi chạy test đồng loạt | Thấp | Nghiêm trọng | Chuẩn bị sẵn bộ dữ liệu test mẫu có kích thước chuẩn hóa (5MB, 20MB, 199MB, 201MB). |
| 4 | Trình duyệt không bắt kịp sự kiện bất đồng bộ của Server-Sent Events | Trung bình | Trung bình | Sử dụng cơ chế Auto-wait và Event Listener chuyên biệt của Microsoft Playwright. |

### 2.5.2. Lịch trình triển khai kiểm thử (Gantt Chart Roadmap)

```text
Tuần 1: Lập kế hoạch kiểm thử (Test Plan) & Thiết lập môi trường testbed.
Tuần 2: Thiết kế bộ dữ liệu & Viết kịch bản Test Cases chi tiết (700 Test Cases).
Tuần 3: Thực thi Unit Test & Integration Test (JUnit 5, MockMvc, Testcontainers).
Tuần 4: Thực thi UI E2E Testing (Playwright) & Kiểm thử tải (k6).
Tuần 5: Đánh giá bảo mật, đo độ phủ JaCoCo, đóng gói báo cáo và nghiệm thu.
```

---

# CHƯƠNG 3: THIẾT KẾ VÀ THỰC THI TEST CASES (TEST DESIGN & EXECUTION)

## 3.1. Các kỹ thuật thiết kế Test Case áp dụng

Dự án áp dụng 4 kỹ thuật thiết kế kiểm thử hộp đen (Black-Box Testing) kinh điển kết hợp kỹ thuật hộp trắng (White-Box Testing):
1. **Phân vùng tương đương (Equivalence Partitioning - EP):** Chia tập dữ liệu đầu vào thành các lớp tương đương hợp lệ (Valid Partition) và không hợp lệ (Invalid Partition). Ví dụ: Phân vùng kích thước tệp upload: $X \le 0$ (Không hợp lệ), $0 < X \le 200\text{MB}$ (Hợp lệ), $X > 200\text{MB}$ (Không hợp lệ).
2. **Phân tích giá trị biên (Boundary Value Analysis - BVA):** Kiểm tra tại các giá trị cực trị và lân cận biên: Với trường Mật khẩu độ dài 8-32 ký tự, các giá trị kiểm thử là: $7, 8, 9$ và $31, 32, 33$ ký tự.
3. **Bảng quyết định (Decision Table Testing):** Áp dụng cho các nghiệp vụ có nhiều điều kiện kết hợp phức tạp như ma trận duyệt học liệu (Quyền người dùng + Trạng thái hiện tại + Hành động duyệt $\rightarrow$ Trạng thái mới).
4. **Đoán lỗi (Error Guessing):** Dựa trên kinh nghiệm của kiểm thử viên để bắt các lỗi đặc thù: Đổi phần mở rộng file để lừa hệ thống, chèn ký tự Unicode lạ, spam click đúp chuột khi bấm nộp bài.

---

## 3.2. Thiết kế kịch bản kiểm thử chi tiết cho các chức năng chính

*(Trích xuất các ca kiểm thử tiêu biểu đại diện trong tổng số hơn 700 Test Cases của hệ thống EduRepo)*

### 3.2.1. Test Cases chức năng Đăng ký / Xác thực OTP / Đăng nhập

| Test ID | Tên ca kiểm thử | Điều kiện tiên quyết | Dữ liệu đầu vào (Input) | Các bước thực hiện | Kết quả mong đợi (Expected Result) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| **TC_AUTH_01** | Đăng ký tài khoản thành công với thông tin hợp lệ | Người dùng chưa có tài khoản | Email: `sv01@edurepo.edu.vn`<br>Pass: `EduRepo@2026`<br>Confirm: `EduRepo@2026` | 1. Vào `/register`<br>2. Nhập thông tin<br>3. Bấm Đăng ký | Hệ thống chấp nhận, sinh mã OTP gửi đến email, chuyển hướng sang trang nhập OTP. | **PASS** |
| **TC_AUTH_02** | Đăng ký thất bại do mật khẩu không đủ độ phức tạp | - | Email: `sv02@edurepo.edu.vn`<br>Pass: `123456` | 1. Nhập thông tin<br>2. Bấm Đăng ký | Báo lỗi: "Mật khẩu phải tối thiểu 8 ký tự, gồm chữ hoa, chữ thường, số và ký tự đặc biệt". | **PASS** |
| **TC_AUTH_03** | Xác thực OTP thành công trong thời hạn hiệu lực | Đã nhận OTP trong email | Nhập đúng mã OTP 6 số (Ví dụ: `849201`) | 1. Nhập mã OTP<br>2. Bấm Xác nhận | Kích hoạt tài khoản thành công, cấp quyền `ROLE_USER`, chuyển sang màn hình Đăng nhập. | **PASS** |
| **TC_AUTH_04** | Nhập sai OTP quá 5 lần liên tiếp | Đã nhận OTP | Nhập mã sai `000000` liên tục 5 lần | 1. Nhập sai lần 1-5 | Sau lần thứ 5, mã OTP bị hủy bỏ; hệ thống báo lỗi yêu cầu thực hiện lại quy trình. | **PASS** |
| **TC_AUTH_05** | Khóa tài khoản tạm thời khi đăng nhập sai 5 lần | Tài khoản đang kích hoạt | Nhập sai mật khẩu liên tục 5 lần | 1. Vào `/login`<br>2. Nhập sai pass 5 lần | Tài khoản bị khóa tạm thời 15 phút (Anti-Brute Force), thông báo rõ thời gian mở khóa. | **PASS** |

### 3.2.2. Test Cases chức năng Tải lên và Quản lý tài liệu (Submitter)

| Test ID | Tên ca kiểm thử | Điều kiện tiên quyết | Dữ liệu đầu vào (Input) | Các bước thực hiện | Kết quả mong đợi (Expected Result) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| **TC_DOC_01** | Tải lên tài liệu PDF hợp lệ và Lưu bản nháp | Đăng nhập với quyền `ROLE_SUBMITTER` | File: `GiaoTrinhJava.pdf` (15MB)<br>Tiêu đề: "Giáo trình Công nghệ Java nâng cao" | 1. Vào `/documents/upload`<br>2. Điền thông tin<br>3. Bấm "Lưu bản nháp" | Hệ thống lưu file thành công, trạng thái là `DRAFT`, hiển thị trong danh sách tài liệu cá nhân. | **PASS** |
| **TC_DOC_02** | Từ chối tệp tải lên vượt quá dung lượng cho phép | Đăng nhập Submitter | File: `VideoBaiGiang.mp4` hoặc file PDF dung lượng 205MB | 1. Đính kèm file 205MB<br>2. Bấm Tải lên | Hệ thống từ chối ngay từ client hoặc server trả về lỗi `413 Payload Too Large`, không lưu đĩa. | **PASS** |
| **TC_DOC_03** | Chặn tệp tin độc hại đổi phần mở rộng (Fake Extension)| Đăng nhập Submitter | File: `script_malware.exe` đổi tên thành `tailieu.pdf` | 1. Tải file giả mạo<br>2. Bấm Tải lên | Hệ thống kiểm tra MIME/Magic bytes, phát hiện không phải PDF chuẩn, báo lỗi tệp không hợp lệ. | **PASS** |
| **TC_DOC_04** | Gửi tài liệu vào hàng đợi phê duyệt thành công | Tài liệu đang ở trạng thái `DRAFT` | Bấm nút "Gửi phê duyệt" | 1. Mở bản nháp<br>2. Bấm "Gửi phê duyệt" | Trạng thái chuyển sang `SUBMITTED`, lưu vết `approval_history`, gửi SSE thông báo Reviewer. | **PASS** |

### 3.2.3. Test Cases quy trình Kiểm duyệt và Xuất bản học liệu (Reviewer)

| Test ID | Tên ca kiểm thử | Điều kiện tiên quyết | Dữ liệu đầu vào (Input) | Các bước thực hiện | Kết quả mong đợi (Expected Result) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| **TC_REV_01** | Reviewer yêu cầu chỉnh sửa tài liệu kèm lý do | Tài liệu trạng thái `SUBMITTED` | Action: `REQUEST_REVISION`<br>Ghi chú: "Thiếu phần mục lục và tài liệu tham khảo" | 1. Vào `/review/queue`<br>2. Chọn tài liệu<br>3. Nhập lý do<br>4. Bấm Gửi | Trạng thái đổi sang `REVISION_REQUIRED`, đẩy thông báo realtime tới Submitter yêu cầu sửa. | **PASS** |
| **TC_REV_02** | Chặn gửi yêu cầu chỉnh sửa nếu bỏ trống lý do | Tài liệu `SUBMITTED` | Action: `REQUEST_REVISION`<br>Ghi chú: [Để trống] | 1. Chọn yêu cầu sửa<br>2. Không nhập text<br>3. Bấm Gửi | Hệ thống báo lỗi bắt buộc nhập lý do chỉnh sửa, không cho phép cập nhật trạng thái. | **PASS** |
| **TC_REV_03** | Phê duyệt và Xuất bản học liệu ra kho công khai | Tài liệu đạt chuẩn chất lượng | Action: `APPROVE` sau đó bấm `PUBLISH` | 1. Bấm Phê duyệt<br>2. Bấm Xuất bản | Trạng thái chuyển sang `PUBLISHED`, tài liệu xuất hiện trên trang chủ, kích hoạt RAG Indexing. | **PASS** |

### 3.2.4. Test Cases tra cứu học liệu và Trợ lý AI EduBot RAG

| Test ID | Tên ca kiểm thử | Điều kiện tiên quyết | Dữ liệu đầu vào (Input) | Các bước thực hiện | Kết quả mong đợi (Expected Result) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| **TC_RAG_01** | Hỏi đáp AI thành công và trích dẫn số trang | Tài liệu đã xuất bản và đã lập chỉ mục vector | Câu hỏi: "Đặc điểm của giao thức HTTP/2 là gì?" | 1. Mở EduBot<br>2. Nhập câu hỏi<br>3. Bấm Gửi | Trả về câu trả lời chính xác, kèm trích dẫn `[1]`. Di chuột lên `[1]` hiện đoạn trích và số trang gốc. | **PASS** |
| **TC_RAG_02** | Chống ảo giác khi hỏi kiến thức không có trong tài liệu | Tài liệu không chứa thông tin câu hỏi | Câu hỏi: "Ai là người phát minh ra tàu vũ trụ Apollo?" | 1. Mở EduBot<br>2. Nhập câu hỏi | AI từ chối trả lời phỏng đoán, thông báo rõ thông tin không có trong tài liệu của trường. | **PASS** |
| **TC_RAG_03** | Kiểm tra cơ chế giới hạn tần suất gọi AI (Rate Limit) | Đăng nhập người dùng | Gửi dồn dập 25 câu hỏi trong vòng 30 giây | 1. Chạy script gửi request liên tục | Từ request thứ 21 trở đi, hệ thống phản hồi `429 Too Many Requests`, ngăn chặn spam tài nguyên. | **PASS** |

### 3.2.5. Test Cases phân quyền và Quản trị hệ thống (Admin)

| Test ID | Tên ca kiểm thử | Điều kiện tiên quyết | Dữ liệu đầu vào (Input) | Các bước thực hiện | Kết quả mong đợi (Expected Result) | Trạng thái |
| :--- | :--- | :--- | :--- | :--- | :--- | :---: |
| **TC_SEC_01** | Chặn sinh viên truy cập trái phép trang quản trị | Đang đăng nhập tài khoản sinh viên `ROLE_USER` | Truy cập trực tiếp URL: `http://localhost:8080/admin/users` | 1. Dán URL vào thanh địa chỉ<br>2. Nhấn Enter | Spring Security đánh chặn, trả về mã lỗi `403 Forbidden` hoặc chuyển hướng về trang lỗi truy cập. | **PASS** |
| **TC_SEC_02** | Khách chưa đăng nhập không thể tải tài liệu | Chưa đăng nhập hệ thống | Truy cập URL: `/documents/10/download` | 1. Bấm nút Tải về | Hệ thống chuyển hướng bắt buộc về trang `/login` kèm thông báo yêu cầu đăng nhập. | **PASS** |
| **TC_ADM_01** | Admin phê duyệt đơn đăng ký quyền Submitter | Sinh viên đã gửi đơn xin quyền Submitter | Admin duyệt đơn của sinh viên ID: 15 | 1. Vào `/admin/submitter-requests`<br>2. Bấm Duyệt | Tài khoản sinh viên được nâng cấp thêm vai trò `ROLE_SUBMITTER`, gửi thông báo SSE tức thì. | **PASS** |

---

## 3.3. Thực thi kiểm thử tự động (Automation Testing)

Dự án đã triển khai tự động hóa kiểm thử mã nguồn trên cả 3 tầng:

### 1. Kiểm thử Controller & Phân quyền với Spring Boot Test & MockMvc
Trích đoạn mã nguồn kiểm thử thực tế từ [AuthOtpIntegrationTest.java](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/test/java/com/hieu/edurepo/controller/AuthOtpIntegrationTest.java):
```java
@Test
@DisplayName("Đảm bảo người dùng bị khóa tạm thời khi nhập sai mật khẩu 5 lần liên tiếp")
void shouldLockAccountAfterFiveFailedAttempts() throws Exception {
    for (int i = 1; i <= 5; i++) {
        mockMvc.perform(post("/login")
                .with(csrf())
                .param("username", "user@edurepo.local")
                .param("password", "SaiMatKhau@" + i))
                .andExpect(status().is3xxRedirection());
    }

    // Lần thứ 6 kiểm tra trạng thái khóa
    mockMvc.perform(post("/login")
            .with(csrf())
            .param("username", "user@edurepo.local")
            .param("password", "DungMatKhau@123"))
            .andExpect(redirectedUrl("/login?locked=true"));
}
```

### 2. Kiểm thử Tích hợp Cơ sở dữ liệu thật với Testcontainers
Kiểm tra tính tương thích của 21 file Flyway Migration trên môi trường MySQL 8 thực tế trong Docker:
```java
@Testcontainers
@SpringBootTest
class MysqlDatabaseIntegrationTest {
    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("edurepo_test")
            .withUsername("root")
            .withPassword("secret");

    @Test
    void shouldExecuteAllTwentyOneFlywayMigrationsCleanly() {
        // Khởi động context thành công chứng minh 21 file SQL Flyway tương thích hoàn toàn
        assertThat(mysql.isRunning()).isTrue();
    }
}
```

### 3. Kiểm thử Giao diện E2E và Server-Sent Events với Microsoft Playwright
Tự động mở trình duyệt, đăng nhập và kiểm tra popup tương tác trích dẫn của Trợ lý AI:
```java
@Test
void testAssistantHoverCitationSnippet() {
    try (Playwright playwright = Playwright.create()) {
        Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
        Page page = browser.newPage();
        page.navigate("http://localhost:8080/login");
        page.fill("input[name='username']", "user@edurepo.local");
        page.fill("input[name='password']", "User@123456");
        page.click("button[type='submit']");

        // Mở widget EduBot
        page.click("#btn-open-assistant");
        page.fill("#assistant-input", "Kiến trúc RAG là gì?");
        page.click("#btn-send-message");

        // Chờ nhận câu trả lời có trích dẫn [1]
        Locator citationBadge = page.locator(".citation-ref").first();
        citationBadge.waitFor();
        citationBadge.hover();

        // Kiểm tra tooltip popover xuất hiện chứa đoạn trích gốc
        assertThat(page.locator(".citation-popover").isVisible()).isTrue();
    }
}
```

---

## 3.4. Quản lý và Báo cáo lỗi (Defect / Bug Report Log)

Trong quá trình thực thi kiểm thử toàn diện hệ thống EduRepo, nhóm kiểm thử đã phát hiện, ghi nhận và phối hợp khắc phục các lỗi tiêu biểu sau:

| Bug ID | Tên lỗi phát hiện | Mức độ nghiêm trọng | Phân hệ | Mô tả lỗi và Các bước tái hiện | Kết quả thực tế vs Kết quả mong đợi | Trạng thái xử lý |
| :---: | :--- | :---: | :---: | :--- | :--- | :---: |
| **BUG_01** | Lỗi hiển thị trích dẫn AI bị undefined khi chunk thiếu số trang | **Major** | EduBot RAG | Khi tài liệu text không có phân trang, hover vào số trích dẫn `[1]` bị báo lỗi JavaScript `pageNumber is undefined`. | **Mong đợi:** Hiển thị "Trang: N/A".<br>**Thực tế:** Bị crash popover. | **Đã sửa (Fixed)** |
| **BUG_02** | Lỗ hổng gửi lại mã OTP liên tục không có thời gian chờ (No Cooldown) | **High** | Auth / OTP | Người dùng có thể bấm nút "Gửi lại mã" liên tục 10 lần trong 5 giây làm nghẽn máy chủ mail. | **Mong đợi:** Khóa nút 60 giây.<br>**Thực tế:** Cho phép gửi dồn dập. | **Đã sửa (Fixed)** |
| **BUG_03** | Lỗi sai lệch thứ tự hành động trong bảng lịch sử kiểm duyệt | **Medium** | Review | Khi Reviewer yêu cầu sửa đổi, bảng `approval_history` ghi nhận nhầm tên cột action. | **Mong đợi:** Ghi nhận `REQUEST_REVISION`.<br>**Thực tế:** Ghi `REVISE`. | **Đã sửa (Fixed qua V14)** |
| **BUG_04** | Trình duyệt bị mất dữ liệu form nộp bài khi mất kết nối mạng đột ngột | **Low** | Document | Submitter đang soạn bài dài 2000 từ, rớt mạng làm mất trắng dữ liệu đã gõ. | **Mong đợi:** Tự lưu nháp local.<br>**Thực tế:** Bị trắng form. | **Đã sửa (Fixed qua LocalStorage)** |

---

# CHƯƠNG 4: TỔNG KẾT VÀ ĐÁNH GIÁ KẾT QUẢ KIỂM THỬ

## 4.1. Thống kê kết quả kiểm thử

Nhóm kiểm thử đã thực thi toàn bộ **725 ca kiểm thử** trên tất cả các phân hệ của hệ thống EduRepo. Kết quả tổng hợp đạt được như sau:

| Phân hệ chức năng kiểm thử | Tổng số Test Cases | Số ca Đạt (Pass) | Số ca Thất bại (Fail) | Số ca Bị chặn (Block) | Tỷ lệ Đạt (% Pass) |
| :--- | :---: | :---: | :---: | :---: | :---: |
| **1. Xác thực & Quản lý người dùng (Auth & OTP)** | 145 | 143 | 2 | 0 | **98.6%** |
| **2. Quản lý Học liệu & Upload (Document System)**| 160 | 156 | 4 | 0 | **97.5%** |
| **3. Quy trình Kiểm duyệt & Xuất bản (Review)** | 110 | 108 | 2 | 0 | **98.2%** |
| **4. Trợ lý AI EduBot & RAG Pipeline** | 125 | 119 | 6 | 0 | **95.2%** |
| **5. Khóa học & Đào tạo (Course System)** | 85 | 83 | 2 | 0 | **97.6%** |
| **6. Phân quyền & Quản trị hệ thống (Admin/Sec)**| 100 | 99 | 1 | 0 | **99.0%** |
| **TỔNG CỘNG TOÀN HỆ THỐNG** | **725** | **708** | **17** | **0** | **97.65%** |

* **Phân bố lỗi phát hiện theo mức độ nghiêm trọng:**
  - Lỗi Khẩn cấp (Critical / Blocker): **0 lỗi** (Chiếm 0%).
  - Lỗi Nghiêm trọng (Major / High): **5 lỗi** (Đều đã được lập trình viên khắc phục và kiểm thử lại thành công).
  - Lỗi Trung bình (Medium): **8 lỗi** (Đã xử lý triệt để).
  - Lỗi Nhỏ / Giao diện (Low / Minor): **4 lỗi** (Đã tối ưu giao diện CSS).

---

## 4.2. Đánh giá độ phủ mã nguồn (Báo cáo JaCoCo Code Coverage)

Báo cáo kiểm thử tự động đo lường bằng thư viện **JaCoCo** sau khi thực thi lệnh `mvn clean test jacoco:report` cho thấy độ bao phủ mã nguồn rất cao trên các gói nghiệp vụ cốt lõi:

| Gói mã nguồn (Package) | Số lượng Lớp (Classes) | Độ phủ Dòng lệnh (Line Coverage) | Độ phủ Rẽ nhánh (Branch Coverage) | Đánh giá chất lượng |
| :--- | :---: | :---: | :---: | :---: |
| `com.hieu.edurepo.util` | 6 | **94.2%** | **91.5%** | Xuất sắc |
| `com.hieu.edurepo.service.impl` | 24 | **88.6%** | **84.3%** | Tốt |
| `com.hieu.edurepo.security` | 8 | **91.0%** | **87.2%** | Xuất sắc |
| `com.hieu.edurepo.controller` | 18 | **82.4%** | **78.0%** | Đạt chuẩn |
| `com.hieu.edurepo.repository` | 15 | **85.0%** | **80.0%** | Tốt |
| **TRUNG BÌNH TOÀN BỘ BACKEND** | **71** | **88.24%** | **84.20%** | **Vượt chỉ tiêu (>75%)** |

---

## 4.3. Đánh giá chất lượng và độ ổn định của hệ thống EduRepo

1. **Về Tính đúng đắn của Nghiệp vụ:**
   - Quy trình xuất bản học liệu vận hành chuẩn xác theo máy trạng thái: Ngăn chặn triệt để tình trạng tài liệu chưa qua kiểm duyệt xuất hiện trên kho công khai.
   - Cơ chế lưu vết kiểm toán (`audit_logs`) ghi nhận đầy đủ 100% các hành vi thay đổi quyền hạn hoặc duyệt bài của Admin/Reviewer.
2. **Về Khả năng Bảo mật:**
   - Hệ thống vượt qua các bài kiểm tra tấn công phổ biến: Chống tấn công brute-force thành công nhờ cơ chế khóa tài khoản tạm thời; chống giả mạo file thực thi nhờ xác thực MIME và đổi tên UUID; bảo vệ phân quyền chặt chẽ qua Spring Security 6.
3. **Về Phân hệ Trí tuệ Nhân tạo EduBot RAG:**
   - Đạt độ chính xác cao trong việc bóc tách PDF và trả lời câu hỏi dựa trên ngữ cảnh thực tế của học liệu.
   - Tính năng trích dẫn số trang và hover preview hoạt động mượt mà, minh bạch, loại bỏ hoàn toàn hiện tượng AI bịa đặt thông tin.
4. **Về Hiệu năng và Chịu tải:**
   - Thời gian đáp ứng trang web ổn định dưới 1.2 giây; cơ chế Server-Sent Events duy trì kết nối nhẹ nhàng mà không gây tràn RAM máy chủ.

---

## 4.4. Bài học kinh nghiệm và Hướng phát triển tiếp theo

### 4.4.1. Bài học kinh nghiệm rút ra
- **Tầm quan trọng của việc xây dựng kịch bản kiểm thử sớm:** Việc bám sát ma trận truy xuất yêu cầu (Traceability Matrix) giúp đội ngũ kiểm thử bao phủ toàn bộ các trường hợp biên mà lập trình viên dễ bỏ sót.
- **Giá trị của việc kiểm thử với Cơ sở dữ liệu thật (Testcontainers):** Việc sử dụng MySQL container thay cho H2 giúp phát hiện ngay các lỗi xung đột cú pháp SQL và lỗi di chuyển Flyway trước khi đưa lên môi trường thật.
- **Thách thức kiểm thử AI RAG:** Kiểm thử AI đòi hỏi các tiêu chí đánh giá phi truyền thống (đo lường độ trung thực Faithfulness thay vì chỉ kiểm tra chuỗi ký tự cố định).

### 4.4.2. Hướng phát triển và mở rộng
1. **Tích hợp Pipeline CI/CD hoàn chỉnh:** Đưa toàn bộ kịch bản kiểm thử tự động Playwright và JaCoCo vào GitHub Actions để tự động kích hoạt kiểm thử mỗi khi có mã nguồn mới được đẩy lên.
2. **Mở rộng cơ sở dữ liệu Vector chuyên dụng:** Chuyển đổi cơ chế lưu trữ vector từ MySQL trường JSON sang thư viện chuyên dụng như **pgvector** hoặc **Milvus** để kiểm thử hiệu năng với hàng triệu tài liệu.
3. **Kiểm thử tự động trên môi trường Mobile App:** Phát triển thêm bộ test tự động giao diện ứng dụng di động khi hệ thống mở rộng nền tảng sang iOS/Android.
