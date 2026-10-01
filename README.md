# 🎓 EduRepo — Hệ Thống Quản Lý & Lưu Trữ Học Liệu Trực Tuyến



<p align="center">
  <b>Nền tảng học liệu số hiện đại tích hợp Khóa học trực tuyến (LMS) & Trợ lý Trí tuệ Nhân tạo EduBot (RAG Pipeline)</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white" alt="Java 25"/>
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5.16-brightgreen?logo=springboot&logoColor=white" alt="Spring Boot 3.5.16"/>
  <img src="https://img.shields.io/badge/Spring%20Security-6.x-blue?logo=springsecurity&logoColor=white" alt="Spring Security 6"/>
  <img src="https://img.shields.io/badge/MySQL-8.0+-blue?logo=mysql&logoColor=white" alt="MySQL 8.0+"/>
  <img src="https://img.shields.io/badge/Flyway-V1_đến_V21-red?logo=flyway&logoColor=white" alt="Flyway"/>
  <img src="https://img.shields.io/badge/AI%20RAG-Gemini%20%7C%20OpenAI-purple?logo=openai&logoColor=white" alt="AI RAG"/>
  <img src="https://img.shields.io/badge/Realtime-SSE-blueviolet" alt="Realtime SSE"/>
  <img src="https://img.shields.io/badge/Testing-JUnit%205%20%7C%20Testcontainers-success" alt="Testing"/>
</p>

---

## 📌 Giới Thiệu Dự Án

**EduRepo** là giải pháp phần mềm quản lý, lưu trữ, kiểm duyệt và khai thác học liệu số toàn diện dành cho các trường đại học, cơ sở giáo dục và tổ chức nghiên cứu. Dự án được xây dựng theo kiến trúc **Spring Boot MVC chuẩn Enterprise**, kết hợp công nghệ **AI RAG (Retrieval-Augmented Generation)** tiên tiến, mang đến trải nghiệm học tập và tra cứu tri thức học thuật chính xác, bảo mật và hiện đại.

### 🌟 Điểm Nhấn Nổi Bật:
- 📚 **Kho lưu trữ học liệu số đa phân hệ:** Quản lý giáo trình, bài giảng, đề thi, đề cương, tài liệu tham khảo với quy trình nộp và duyệt chặt chẽ theo tiêu chuẩn rubric.
- 🎓 **Phân hệ Khóa học (LMS Subsystem - V21):** Tổ chức chương trình học, bài giảng đa phương tiện, ghi danh học viên và theo dõi tiến độ học tập trực quan.
- 🤖 **Trợ lý ảo EduBot & RAG Engine:** Tìm kiếm ngữ nghĩa (Semantic Search), hỏi đáp học liệu dựa trên nội dung tài liệu thực tế với cơ chế **Chống ảo giác (Anti-Hallucination)**, trích dẫn minh bạch **[1], [2] kèm xem trước (Snippet Hover Preview)** và **OpenAI Tool Calling** (thời tiết, thời gian thực, tra cứu học liệu).
- ⚡ **Tương tác Thời gian thực (SSE):** Đồng bộ thông báo, trạng thái duyệt học liệu tức thời qua Server-Sent Events không cần reload trang.
- 🛡️ **Bảo mật đa lớp:** Xác thực OTP qua Gmail (Pepper Hashing), khóa chống brute-force đăng nhập, quét mã độc tệp tải lên, phân quyền RBAC 4 cấp độ và ghi vết kiểm toán (Audit Logging).

---

## 🏛️ Kiến Trúc Hệ Thống

### 1. Mô Hình Kiến Trúc Đa Tầng (Enterprise Layered Architecture)

```mermaid
graph TD
    Client["Client (Browser / Mobile / Desktop)"]
    
    subgraph Presentation_Layer ["Tầng Giao Diện & Điều Phối (Presentation Layer)"]
        Controllers["Spring MVC Controllers<br/>(Thymeleaf Server-Rendered Views & REST API)"]
        SSE["Realtime SSE Controller<br/>(Notification & Status Stream)"]
        SecFilter["Spring Security Filter Chain<br/>(Authentication, Brute-Force Lock, CSRF)"]
    end

    subgraph Business_Layer ["Tầng Nghiệp Vụ (Service Layer)"]
        DocService["Document & Review Service<br/>(Phê duyệt, Công bố, Đánh giá)"]
        CourseService["Course & Learning Service<br/>(Khóa học, Bài học, Tiến độ)"]
        RAGService["EduBot AI & RAG Engine<br/>(Chunking, Embedding, ContextBuilder)"]
        ToolService["OpenAI Tool Calling Executor<br/>(WeatherAPI, Time, Document Lookup)"]
        AuthService["Auth & OTP Service<br/>(Gmail SMTP, Pepper Hash)"]
        AuditService["Audit Log & Security Scanner"]
    end

    subgraph Data_Layer ["Tầng Dữ Liệu & Lưu Trữ (Data Layer)"]
        Repo["Spring Data JPA Repositories"]
        MySQL[("MySQL Database<br/>(Flyway Migrations V1 -> V21)")]
        DiskStorage[("File Storage<br/>(Học liệu PDF/DOCX, Avatar)")]
    end

    subgraph External_Services ["Dịch Vụ Bên Ngoài (External APIs)"]
        LLM["Google Gemini / OpenAI API<br/>(Chat Completion & Vector Embedding)"]
        SMTP["Gmail SMTP Server<br/>(Gửi mã xác thực OTP)"]
        WeatherAPI["WeatherAPI / Open-Meteo"]
    end

    Client --> SecFilter --> Controllers
    Client -.-> SSE
    Controllers --> DocService & CourseService & RAGService & AuthService
    DocService & CourseService & AuthService & AuditService --> Repo
    RAGService --> Repo
    RAGService --> ToolService
    Repo --> MySQL
    DocService --> DiskStorage
    AuthService --> SMTP
    RAGService --> LLM
    ToolService --> WeatherAPI & Repo
```

---

### 2. Quy Trình RAG Pipeline & EduBot Trí Tuệ Nhân Tạo

```mermaid
sequenceDiagram
    autonumber
    actor User as Người dùng / Sinh viên
    participant UI as Giao diện EduBot (Chat Module)
    participant Ctrl as DocumentAssistantController
    participant RAG as RetrievalService & ContextBuilder
    participant DB as MySQL (Vector Embeddings & Chunks)
    participant LLM as OpenAI / Gemini API
    participant Tools as ToolExecutor (Weather, Time, DB)

    User->>UI: Đặt câu hỏi (VD: "Nội dung chương 3 giải thuật đồ thị?")
    UI->>Ctrl: POST /api/chat/ask (question, sessionId)
    Ctrl->>RAG: Truy vấn ngữ nghĩa (Vector Embedding câu hỏi)
    RAG->>DB: Cosine Similarity Matching Top-K Chunks
    DB-->>RAG: Trả về các đoạn trích có liên quan cao nhất
    RAG->>Ctrl: Xây dựng Context + Nguyên tắc chống ảo giác
    Ctrl->>LLM: Gửi Prompt (Context + Tools Definition)
    
    alt LLM yêu cầu gọi Tool (Function Calling)
        LLM-->>Ctrl: Tool Call (VD: search_documents, get_current_weather)
        Ctrl->>Tools: Thực thi Tool
        Tools-->>Ctrl: Dữ liệu thực tế từ hệ thống / API bên ngoài
        Ctrl->>LLM: Trả kết quả Tool và nhận câu trả lời cuối cùng
    end

    LLM-->>Ctrl: Câu trả lời kèm số trích dẫn [1], [2]
    Ctrl-->>UI: Response (Answer, Sources, Citations)
    UI-->>User: Hiển thị câu trả lời (Hover chuột vào [1] xem đoạn trích gốc)
```

---

## ⚡ Các Tính Năng Chi Tiết Theo Phân Hệ

### 1. Phân Hệ Quản Lý & Xuất Bản Học Liệu (Document Management)
- **Quy trình nộp & duyệt 4 bước (Document Lifecycle):**
  1. `DRAFT`: Tác giả tạo bản nháp học liệu, đính kèm tệp PDF/Word, lưu thông tin chưa gửi duyệt.
  2. `SUBMITTED`: Tác giả gửi yêu cầu kiểm duyệt tới hội đồng/giảng viên.
  3. `REVIEWING`: Người kiểm duyệt (Reviewer) xem xét, đánh giá theo tiêu chí:
     - **Phê duyệt (Approve):** Đưa học liệu vào trạng thái sẵn sàng xuất bản.
     - **Yêu cầu chỉnh sửa (Request Revision):** Phản hồi lý do và các mục cần hoàn thiện.
     - **Từ chối (Reject):** Từ chối xuất bản kèm lý do chi tiết.
  4. `PUBLISHED`: Xuất bản công khai cho sinh viên, giảng viên tra cứu và tải về.
- **Trích xuất nội dung & OCR tự động:**
  - Tự động trích xuất nội dung văn bản học liệu bằng **Apache PDFBox 3.0.4**.
  - Tích hợp **Tesseract OCR (vie + eng)** tự động nhận diện chữ tiếng Việt cho tài liệu scan dạng ảnh.
- **Phân loại đa cấp độ:** Quản lý theo Khoa (Faculty), Bộ môn (Department), Danh mục (Category), Bộ sưu tập cá nhân (Collection).
- **Tương tác học liệu:** Đánh giá phản hồi (Document Feedback), báo cáo vi phạm (Report Abuse), đếm lượt xem và lượt tải thực tế.

### 2. Phân Hệ Khóa Học & Đào Tạo Trực Tuyến (Course & LMS Subsystem)
- **Quản lý khóa học (Course Management):** Phân chia chương trình học theo modules, bài giảng (lessons) kết nối trực tiếp với tài liệu học liệu liên quan.
- **Ghi danh & Tiến độ học tập:** Sinh viên ghi danh tham gia khóa học, đánh dấu hoàn thành bài học, theo dõi tỷ lệ phần trăm tiến độ học tập trực quan.
- **Hệ thống đánh giá & phản hồi:** Học viên gửi nhận xét, chấm điểm sao cho khóa học sau khi tham gia.

### 3. Phân Hệ Trợ Lý AI EduBot & RAG Chuyên Sâu
- **Phân đoạn văn bản thông minh (Intelligent Chunking):**
  - Tự động phân đoạn theo cấu trúc chương mục, tiêu đề (Heading-aware).
  - Áp dụng kỹ thuật Overlap (100 tokens) nhằm bảo toàn ngữ cảnh liền mạch giữa các chunk.
  - Làm sạch dấu ngắt dòng gạch nối (Clean hyphenation), bảo toàn khối mã nguồn (Preserve code blocks).
- **Vector Embeddings & Hybrid Search:**
  - Hỗ trợ mô hình Embedding thế hệ mới: Google Gemini (`gemini-embedding-001`) hoặc OpenAI (`text-embedding-3-small`).
  - Tìm kiếm tương đồng Cosine kết hợp Fallback Lexical Search, đảm bảo luôn có kết quả ngay cả khi câu hỏi ngắn.
- **Interactive Citation & Snippet Hover Preview:**
  - Mỗi kết luận của AI đều được đánh số trích dẫn minh bạch `[1]`, `[2]`.
  - Di chuột (Desktop) hoặc Chạm (Mobile) vào số trích dẫn hiển thị ngay thẻ xem trước nội dung gốc kèm nút bấm dẫn tới trang tài liệu.
- **OpenAI Tool / Function Calling:**
  - `search_documents`: Tra cứu thông tin học liệu theo tên môn, tác giả, năm học.
  - `get_current_weather`: Tra cứu thời tiết thời gian thực qua WeatherAPI / Open-Meteo.
  - `get_current_time`: Lấy thời gian thực của hệ thống.
- **Quản lý phiên hội thoại:** Lưu trữ lịch sử chat nhiều phiên (Chat Sessions), tiếp tục cuộc trò chuyện cũ và đánh giá phản hồi (Like/Dislike).

### 4. Phân Hệ Bảo Mật & Xác Thực (Security & Identity)
- **Phân quyền RBAC (Role-Based Access Control):**
  - `ROLE_ADMIN`: Toàn quyền quản trị hệ thống, quản lý người dùng, duyệt yêu cầu nâng cấp quyền, cấu hình hệ thống, xem nhật ký kiểm toán (Audit Logs).
  - `ROLE_REVIEWER`: Kiểm duyệt học liệu, chấm điểm rubric, duyệt hoặc yêu cầu sửa đổi học liệu.
  - `ROLE_SUBMITTER`: Giảng viên/sinh viên được cấp quyền nộp học liệu số lên hệ thống.
  - `ROLE_USER`: Người dùng cơ bản tra cứu, đọc trực tuyến, tải học liệu, tham gia khóa học và sử dụng EduBot.
- **Phòng thủ Brute-Force Đăng Nhập:**
  - Tự động đếm số lần đăng nhập thất bại liên tiếp.
  - Vượt quá 5 lần sai sẽ tạm khóa tài khoản trong 15 phút, ngăn chặn tấn công dò mật khẩu tự động.
- **Xác thực OTP qua Email (Gmail SMTP):**
  - Áp dụng khi Đăng ký tài khoản mới và Đặt lại mật khẩu bị quên.
  - Mã OTP được băm bảo mật với chuỗi bí mật (Pepper Hash) trong database.
  - Cơ chế chống spam: Thời hạn OTP (10 phút), giới hạn gửi lại (Cooldown 60 giây), giới hạn số lần nhập sai (tối đa 5 lần).
- **Hồ sơ cá nhân toàn diện:** Cập nhật thông tin cá nhân, tải ảnh đại diện (avatar upload) với kiểm tra kích thước và loại tệp an toàn, đổi mật khẩu và chức năng tự xóa tài khoản.

### 5. Phân Hệ Thời Gian Thực & Trải Nghiệm Người Dùng (Real-Time & UX)
- **Server-Sent Events (SSE):** Duy trì kết nối realtime bảo mật, đẩy thông báo kiểm duyệt, tin nhắn hệ thống tức thời đến từng tài khoản.
- **Auto-Save Form (Tự lưu trình duyệt):** Cơ chế tự động lưu dữ liệu form nộp học liệu vào `localStorage` của trình duyệt theo từng tài khoản, đảm bảo không bị mất nội dung khi mất kết nối đột ngột hoặc tải lại trang.
- **Giao diện hiện đại (Modern Responsive UI):** Tương thích hoàn hảo mọi kích thước màn hình từ Desktop, Tablet đến Smartphone.

### 6. Quản Trị & Giám Sát Hệ Thống (Observability & Administration)
- **Spring Boot Actuator & Prometheus:** Cung cấp endpoint giám sát sức khỏe (`/actuator/health`, `/actuator/prometheus`).
- **MDC Request Tracing:** Tự động gán mã `requestId` vào từng HTTP Request và log hệ thống, hỗ trợ truy vết lỗi và giám sát hiệu năng tức thời.
- **System Audit Logs:** Ghi nhận toàn bộ thao tác trọng yếu (đăng nhập, đổi mật khẩu, duyệt bài, xóa tài khoản, sửa danh mục...).

---

## 📂 Cấu Trúc Mã Nguồn

```text
EduRepo/
|-- src/
|   |-- main/
|   |   |-- java/com/hieu/edurepo/
|   |   |   |-- EduRepoApplication.java           # Điểm khởi động ứng dụng Spring Boot
|   |   |   |-- config/                           # Cấu hình Security, RAG, OpenAI, Data Initializers
|   |   |   |   |-- SecurityConfig.java           # Bộ lọc bảo mật Spring Security & phân quyền RBAC
|   |   |   |   |-- DataInitializer.java          # Khởi tạo vai trò và tài khoản quản trị mặc định
|   |   |   |   |-- CourseDataInitializer.java    # Khởi tạo dữ liệu mẫu khóa học và học liệu
|   |   |   |   `-- RagIndexInitializer.java      # Tự động lập chỉ mục Vector RAG khi khởi động
|   |   |   |-- controller/                       # Bộ điều hướng tiếp nhận request & trả về view/API
|   |   |   |   |-- AuthController.java           # Đăng nhập, đăng ký OTP, quên mật khẩu
|   |   |   |   |-- DocumentController.java       # Quản lý học liệu, xem chi tiết, upload, nộp duyệt
|   |   |   |   |-- DocumentAssistantController.java # API Chatbot EduBot RAG, Tool Calling
|   |   |   |   |-- CourseController.java         # Danh sách khóa học, chi tiết khóa học
|   |   |   |   |-- CourseLearningController.java # Giao diện học tập, bài học, tiến độ
|   |   |   |   |-- RealtimeController.java       # Endpoint Server-Sent Events (SSE)
|   |   |   |   |-- ProfileController.java        # Hồ sơ cá nhân, đổi avatar, đổi mật khẩu
|   |   |   |   `-- admin/                        # Các màn hình quản trị hệ thống
|   |   |   |       |-- AdminDashboardController.java
|   |   |   |       |-- UserManagementController.java
|   |   |   |       |-- CourseAdminController.java
|   |   |   |       `-- AdminAuditLogController.java
|   |   |   |-- dto/                              # Data Transfer Objects (Form request, API response)
|   |   |   |-- entity/                           # JPA Entities ánh xạ trực tiếp bảng cơ sở dữ liệu
|   |   |   |-- enums/                            # Enums định nghĩa trạng thái, vai trò, loại học liệu
|   |   |   |-- exception/                        # Xử lý ngoại lệ toàn cục (Global Exception Handler)
|   |   |   |-- observability/                    # RequestId Filter, Logging Decorator, Prometheus
|   |   |   |-- repository/                       # Tầng truy vấn dữ liệu Spring Data JPA
|   |   |   |-- security/                         # UserDetailsService, Brute-force Login Attempt Service
|   |   |   |-- service/                          # Interface định nghĩa nghiệp vụ hệ thống
|   |   |   |   |-- DocumentAssistantService.java # Trợ lý AI và điều phối RAG
|   |   |   |   |-- ContextBuilder.java           # Xây dựng Prompt và ghép nối nguồn trích dẫn
|   |   |   |   |-- DocumentChunker.java          # Thuật toán cắt đoạn văn bản thông minh
|   |   |   |   |-- EmbeddingService.java         # Gọi API sinh Vector Embedding
|   |   |   |   |-- RetrievalService.java         # Thuật toán tìm kiếm tương đồng Cosine
|   |   |   |   |-- OcrService.java               # Xử lý nhận dạng chữ qua Tesseract OCR
|   |   |   |   |-- OtpService.java               # Quản lý sinh mã, băm và xác thực OTP
|   |   |   |   |-- RealtimeService.java          # Quản lý kênh SSE và phát thông báo
|   |   |   |   `-- impl/                         # Triển khai chi tiết các dịch vụ nghiệp vụ
|   |   |   `-- util/                             # Tiện ích kiểm tra mật khẩu, định dạng file
|   |   `-- resources/
|   |       |-- application.properties            # Cấu hình chung của ứng dụng
|   |       |-- application-dev.properties        # Cấu hình môi trường phát triển
|   |       |-- application-prod.properties       # Cấu hình môi trường triển khai thực tế
|   |       |-- db/migration/                     # 21 file SQL Flyway Migration (V1 -> V21)
|   |       |-- static/                           # Tài nguyên tĩnh: CSS, JavaScript modules, hình ảnh
|   |       `-- templates/                        # Giao diện Thymeleaf HTML theo từng phân hệ
|   `-- test/                                     # Bộ kiểm thử Unit Test & Integration Test
|-- docs/                                         # Toàn bộ tài liệu kỹ thuật, vận hành, kiểm thử
|   |-- EDUBOT-RAG.md                             # Tài liệu kiến trúc chuyên sâu EduBot & RAG
|   |-- OPERATIONS.md                             # Hướng dẫn cấu hình, bảo mật, sao lưu và vận hành
|   |-- AUTOMATION-TESTING-GUIDE.md               # Hướng dẫn kiểm thử tự động
|   `-- EduRepo_700_Test_Cases_Chi_Tiet.xlsx      # Bảng 700+ kịch bản kiểm thử chi tiết
|-- .env.example                                  # Mẫu khai báo biến môi trường an toàn
|-- pom.xml                                       # Khai báo thư viện và cấu hình Maven
|-- run-web.bat                                   # Script tự động khởi chạy 1-click trên Windows
`-- README.md                                     # Tài liệu tổng quan dự án
```

---

## 🛠️ Công Nghệ & Thư Viện Sử Dụng

| Hạng mục | Công nghệ / Thư viện | Phiên bản / Chi tiết |
|:---|:---|:---|
| **Ngôn ngữ** | Java (JDK) | 25 |
| **Framework chính** | Spring Boot | 3.5.16 |
| **Bảo mật** | Spring Security | 6.x (BCrypt, Session Cookie, RBAC) |
| **Cơ sở dữ liệu** | MySQL Server | 8.0+ |
| **ORM & Truy vấn** | Spring Data JPA / Hibernate | 6.x (`ddl-auto=validate`) |
| **Quản lý Schema** | Flyway Migration | V1 đến V21 (21 bước migration bền vững) |
| **Giao diện (Frontend)**| Thymeleaf Template Engine | Server-Side Rendering (SSR) |
| **Kiểu dáng & Tương tác**| Vanilla Modern CSS & JavaScript | CSS Custom Properties, Modules ES6 |
| **Thời gian thực** | Server-Sent Events (SSE) | Cập nhật thông báo và trạng thái bài nộp |
| **Xử lý tài liệu** | Apache PDFBox | 3.0.4 (Trích xuất văn bản PDF) |
| **Nhận diện ký tự OCR**| Tesseract OCR | vie + eng (Xử lý tài liệu scan) |
| **Trí tuệ nhân tạo (AI)**| Google Gemini / OpenAI REST API | `gemini-3.5-flash-lite`, `gemini-embedding-001` |
| **Email SMTP** | Spring Boot Starter Mail | Gmail SMTP qua App Password |
| **Giám sát** | Spring Boot Actuator, Micrometer | Prometheus Metrics Export |
| **Công cụ Build** | Maven Wrapper (`mvnw`) | Đi kèm dự án |
| **Kiểm thử** | JUnit 5, Mockito, Testcontainers | Testcontainers MySQL cô lập |

---

## 🚀 Hướng Dẫn Cài Đặt & Chạy Ứng Dụng

### 1. Yêu Cầu Tiên Quyết
- Máy tính đã cài đặt **JDK 25** (có đầy đủ `java.exe` và `javac.exe`).
- Đã cài đặt dịch vụ **MySQL Server 8.0+** đang chạy cổng `3306`.
- Kết nối Internet (để tải thư viện Maven và kết nối AI API / Gmail SMTP).

---

### 2. Chuẩn Bị Cơ Sở Dữ Liệu
Mở công cụ dòng lệnh MySQL hoặc MySQL Workbench và chạy câu lệnh tạo cơ sở dữ liệu (chỉ cần thực hiện 1 lần duy nhất):

```sql
CREATE DATABASE document_management CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

> **Lưu ý:** Hệ thống áp dụng nguyên tắc quản lý schema bền vững với **Flyway Migration**. Bạn không cần tạo bảng bằng tay; toàn bộ 21 bản migration từ `V1` đến `V21` sẽ tự động khởi chạy khi ứng dụng start lần đầu!

---

### 3. Cấu Hình Biến Môi Trường (`.env`)
Tạo một file `.env` tại thư mục dự án (hoặc copy từ `.env.example`) và điền các thông tin của bạn:

```env
# Mật khẩu tài khoản root MySQL trên máy của bạn
DB_PASSWORD=your_mysql_password

# Cấu hình AI EduBot (Google Gemini hoặc OpenAI)
OPENAI_API_KEY=your_gemini_or_openai_api_key
OPENAI_BASE_URL=https://generativelanguage.googleapis.com/v1beta/openai/
OPENAI_MODEL=gemini-3.5-flash-lite
OPENAI_EMBEDDING_MODEL=gemini-embedding-001
OPENAI_TIMEOUT_SECONDS=90

# Cấu hình gửi OTP qua Gmail (Bắt buộc dùng App Password)
MAIL_USERNAME=your_gmail@gmail.com
MAIL_PASSWORD=your_gmail_app_password

# Tùy chọn khởi tạo dữ liệu mẫu học thuật
SEED_SAMPLE_DATA=true
```

---

### 4. Khởi Chạy Ứng Dụng

#### Cách 1: Khởi Chạy Nhanh 1-Click trên Windows (Khuyên dùng)
Dự án được trang bị sẵn script thông minh [run-web.bat](run-web.bat). File này sẽ:
1. Tự động đọc cấu hình từ `.env`.
2. Kiểm tra và giải phóng cổng `8080` nếu đang có tiến trình cũ chiếm dụng.
3. Tự động tìm kiếm thư mục cài đặt JDK 25 trên hệ thống.
4. Kiểm tra kết nối MySQL, biên dịch mã nguồn và tự động mở trình duyệt tới địa chỉ `http://localhost:8080`.

👉 **Thao tác:** Click đúp chuột vào file `run-web.bat` (hoặc chạy `.\run-web.bat` trong terminal PowerShell/CMD).

---

#### Cách 2: Khởi Chạy Bằng Lệnh Maven Wrapper
Mở cửa sổ PowerShell tại thư mục dự án và chạy:

```powershell
# Thiết lập biến môi trường (nếu chưa có trong file .env)
$env:DB_PASSWORD="your_mysql_password"
$env:OPENAI_API_KEY="your_api_key"

# Khởi động ứng dụng
.\mvnw.cmd spring-boot:run
```

Sau khi màn hình hiển thị `Started EduRepoApplication in ... seconds`, truy cập vào trình duyệt:
👉 **[http://localhost:8080](http://localhost:8080)**

---

## 👥 Danh Sách Tài Khoản Mặc Định (Môi Trường Dev)

Hệ thống tự động khởi tạo các tài khoản mẫu để bạn trải nghiệm đầy đủ các phân quyền trong hệ thống:

| Vai trò | Email đăng nhập | Mật khẩu mặc định | Quyền hạn chính |
|:---|:---|:---|:---|
| **Quản trị viên (Admin)** | `admin@edurepo.local` | `Admin@123456` | Quản trị toàn hệ thống, danh mục, người dùng, xem audit logs, cấu hình RAG |
| **Người duyệt bài (Reviewer)** | `reviewer@edurepo.local` | `Reviewer@123456` | Thẩm định, chấm điểm rubric, phê duyệt/yêu cầu sửa đổi học liệu |
| **Người nộp bài (Submitter)** | `submitter@edurepo.local` | `Submitter@123456` | Soạn thảo học liệu, lưu bản nháp, nộp hồ sơ xin xuất bản tài liệu |
| **Người dùng (User)** | `user@edurepo.local` | `User@123456` | Tìm kiếm, xem học liệu, hỏi đáp AI EduBot, đăng ký học khóa học |

> 🔒 **Ghi chú bảo mật:** Các tài khoản demo chỉ được kích hoạt ở profile `dev` hoặc `local`. Khi triển khai sang profile `prod`, hệ thống sẽ tắt tính năng tạo tài khoản demo để bảo mật tuyệt đối.

---

## 🧪 Kiểm Thử Tự Động (Automated Testing)

Dự án sở hữu bộ kiểm thử chất lượng cao, bao gồm Unit Tests, Integration Tests và Database Migration Tests:

```powershell
# Chạy toàn bộ các bài kiểm thử tự động
.\mvnw.cmd test

# Chạy riêng kiểm thử luồng di chuyển cơ sở dữ liệu MySQL
.\mvnw.cmd test -Dtest=MysqlProfileMigrationTest
```

- Hệ thống hỗ trợ **Testcontainers** giúp chạy kiểm thử tích hợp trên môi trường MySQL Docker thực tế.
- Bộ **700+ kịch bản kiểm thử chi tiết** được lưu trữ tại file: [docs/EduRepo_700_Test_Cases_Chi_Tiet.xlsx](docs/EduRepo_700_Test_Cases_Chi_Tiet.xlsx).
- Xem hướng dẫn chi tiết về tự động hóa kiểm thử tại: [docs/AUTOMATION-TESTING-GUIDE.md](docs/AUTOMATION-TESTING-GUIDE.md).

---

## 📊 Bảng Tra Cứu Biến Môi Trường (Environment Reference)

| Tên biến | Kiểu giá trị | Giá trị mặc định | Giải thích chi tiết |
|:---|:---:|:---|:---|
| `SPRING_PROFILES_ACTIVE` | String | `dev` | Profile hoạt động (`dev`, `local`, `prod`) |
| `DB_URL` | String | `jdbc:mysql://localhost:3306/document_management...` | Địa chỉ kết nối JDBC tới cơ sở dữ liệu MySQL |
| `DB_USERNAME` | String | `root` | Tên người dùng truy cập MySQL |
| `DB_PASSWORD` | String | *(Trống)* | Mật khẩu truy cập cơ sở dữ liệu MySQL |
| `UPLOAD_DIR` | Path | `${user.home}/.edurepo/uploads` | Thư mục lưu trữ vật lý các tệp học liệu tải lên |
| `OPENAI_API_KEY` | String | *(Trống)* | API Key của Google Gemini hoặc OpenAI |
| `OPENAI_BASE_URL` | URL | `https://generativelanguage.googleapis.com/...` | Endpoint tương thích OpenAI API |
| `OPENAI_MODEL` | String | `gemini-3.5-flash` | Tên mô hình LLM dùng cho câu trả lời |
| `OPENAI_EMBEDDING_MODEL`| String | `gemini-embedding-001` | Tên mô hình sinh Vector Embedding |
| `RAG_ENABLED` | Boolean | `true` | Bật/tắt tính năng trợ lý học liệu AI RAG |
| `RAG_TOP_K` | Integer | `5` | Số lượng đoạn trích phù hợp nhất đưa vào ngữ cảnh |
| `RAG_SIMILARITY_THRESHOLD`| Float | `0.45` | Ngưỡng tương đồng Cosine tối thiểu để trích xuất |
| `MAIL_HOST` | String | `smtp.gmail.com` | Máy chủ gửi thư SMTP |
| `MAIL_USERNAME` | String | *(Trống)* | Địa chỉ Gmail dùng để gửi mã xác thực OTP |
| `MAIL_PASSWORD` | String | *(Trống)* | Mật khẩu ứng dụng (App Password) của Gmail |
| `OTP_TTL_MINUTES` | Integer | `10` | Thời gian sống của mã OTP (phút) |
| `LOGIN_MAX_FAILURES` | Integer | `5` | Số lần đăng nhập sai tối đa trước khi khóa tài khoản |
| `LOGIN_LOCK_MINUTES` | Integer | `15` | Thời gian tạm khóa tài khoản sau khi nhập sai |

---

## 📚 Thư Mục Tài Liệu Kỹ Thuật Chi Tiết

Để tìm hiểu sâu hơn về từng phân hệ chuyên biệt trong dự án, vui lòng tham khảo các tài liệu chuyên đề:
- 📖 [Tài Liệu RAG & EduBot Chi Tiết](docs/EDUBOT-RAG.md) — Kiến trúc Chunking, Embedding, Interactive Citations, Tool Calling.
- ⚙️ [Hướng Dẫn Vận Hành & Bảo Mật](docs/OPERATIONS.md) — Triển khai Production, sao lưu MySQL, cấu hình bảo mật.
- 🧪 [Hướng Dẫn Kiểm Thử Tự Động](docs/AUTOMATION-TESTING-GUIDE.md) — Cấu hình MockMvc, Testcontainers, phân tích báo cáo test.
- 👤 [Hồ Sơ Cá Nhân & SSE Realtime](docs/PROFILE-REALTIME.md) — Luồng xác thực hồ sơ, avatar, Server-Sent Events.
- 🤖 [Phân Tích Cấp Độ Trưởng Thành RAG](chatbot/README.md) — Định vị và lộ trình nâng cấp 100% chuẩn Enterprise.

---

<p align="center">
  <b>EduRepo</b> — Kiến tạo nền tảng tri thức học thuật số thông minh và bền vững.
</p>
