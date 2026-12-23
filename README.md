# 🎓 EduRepo — Hệ Thống Quản Lý, Kiểm Duyệt & Trợ Lý AI Học Liệu Số

<p align="center">
  <b>Nền tảng quản lý, kiểm duyệt, tra cứu học liệu số tích hợp Chatbot RAG (Gemini / OpenAI), Hybrid Search, Nhận dạng giọng nói cục bộ & MCP chỉ đọc</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white" alt="Java 25"/>
  <img src="https://img.shields.io/badge/Spring%20Boot-4.1.2-brightgreen?logo=springboot&logoColor=white" alt="Spring Boot 4.1.2"/>
  <img src="https://img.shields.io/badge/Spring%20Security-7.x-blue?logo=springsecurity&logoColor=white" alt="Spring Security 7"/>
  <img src="https://img.shields.io/badge/MySQL-8.0+-blue?logo=mysql&logoColor=white" alt="MySQL 8.0+"/>
  <img src="https://img.shields.io/badge/Flyway-Migration-red?logo=flyway&logoColor=white" alt="Flyway"/>
  <img src="https://img.shields.io/badge/AI-Gemini%20%7C%20OpenAI%20%7C%20MCP-purple" alt="Gemini, OpenAI & MCP"/>
</p>

---

## 📌 Giới Thiệu

**EduRepo** là ứng dụng web quản lý, lưu trữ, kiểm duyệt và khai thác học liệu số (PDF, DOCX, TXT) dành cho trường đại học và cơ sở giáo dục. Hệ thống kết hợp **Spring Boot MVC, Spring Security, MySQL, Thymeleaf** cùng phân hệ **Trợ lý AI học liệu** hỗ trợ hỏi đáp có trích dẫn nguồn, tìm kiếm lai ngữ nghĩa/từ khóa và hỗ trợ kiểm duyệt theo Rubric.

## 🛠️ Công Nghệ Sử Dụng

- **Backend:** Java 25, Spring Boot 4.1.2, Spring Security 7, Spring Data JPA, Flyway
- **Frontend:** Thymeleaf SSR, Vanilla JS (ES Modules), CSS
- **Database:** MySQL 8.0+
- **AI & Search:** Gemini (`gemini-3.5-flash-lite`, hỗ trợ xoay vòng nhiều API key) / OpenAI fallback, Hybrid Search (Vector + Keyword), Python `ai-service` (FastAPI)
- **Realtime & Voice:** Server-Sent Events (SSE), Vosk / Whisper.cpp (nhận dạng giọng nói tiếng Việt cục bộ)

## ✨ Tính Năng Chính

### 1. Quản Lý & Kiểm Duyệt Học Liệu
- Quản lý giáo trình, bài giảng, đề thi, đề cương theo vòng đời (`DRAFT` → `SUBMITTED` → `UNDER_REVIEW` → `APPROVED` → `PUBLISHED`).
- Kiểm duyệt theo thang điểm **Rubric**, quản lý phiên bản tệp bằng mã băm **SHA-256** (tự động vô hiệu hóa chỉ mục RAG cũ khi tài liệu thay đổi).
- Phân loại đa cấp (Khoa, Bộ môn, Danh mục), bộ sưu tập cá nhân, đánh giá sao/nhận xét và thống kê lượt xem, lượt tải thực tế.

### 2. Trợ Lý AI Học Liệu (RAG & Multi-Provider)
- **Multi-Provider (`auto`):** Ưu tiên **Gemini** (`gemini-3.5-flash-lite`, tự động xoay vòng nhiều API key khi gặp `429`/`401`/`403`) và fallback sang **OpenAI** khi cần.
- **3 phạm vi hỏi đáp:** Toàn bộ kho đã công bố (`GLOBAL`), tài liệu đang mở (`DOCUMENT`), hoặc tệp cá nhân tạm thời (`PRIVATE_FILE`).
- **Hybrid Search & Kiểm định trích dẫn:** Kết hợp tìm kiếm ngữ nghĩa + từ khóa (tự hạ cấp về `KEYWORD_FALLBACK` nếu chưa có vector). Mọi câu trả lời đều qua kiểm tra trích dẫn `[1]`, `[2]` để mở đúng trang PDF hoặc tô sáng đoạn gốc.

### 3. MCP Chỉ Đọc & Tiện Ích Khác
- **MCP chỉ đọc (JSON-RPC 2.0 + HMAC-SHA256):** Truy vấn danh sách tài liệu, metadata, trạng thái duyệt bài và thống kê hệ thống trực tiếp từ MySQL mà không tốn lượt gọi LLM.
- **AI hỗ trợ nhận xét Rubric:** Gợi ý đánh giá sơ bộ cho Admin/Reviewer.
- **Bảo mật & Realtime:** Xác thực OTP qua Gmail, chống brute-force đăng nhập, phân quyền RBAC 4 cấp độ, ghi vết kiểm toán (Audit Log) và thông báo tức thời qua SSE.

## 🚀 Hướng Dẫn Chạy Nhanh (Local)

### Yêu Cầu Hệ Thống
- **Java 25**
- **MySQL 8.0+**
- **Node.js** (nếu cần build CSS hoặc chạy test JS)
- **Python 3.10+** (tùy chọn, nếu chạy kèm `ai-service`)

### Các Bước Khởi Chạy
1. **Tạo database MySQL** (ví dụ `edurepo`).
2. **Tạo file `.env`** ở thư mục gốc `EduRepo/` với các biến cơ bản:
   ```env
   DB_URL=jdbc:mysql://localhost:3306/edurepo?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Ho_Chi_Minh
   DB_USERNAME=root
   DB_PASSWORD=your_password

   GEMINI_API_KEYS=your_gemini_key_1,your_gemini_key_2
   OPENAI_API_KEY=your_openai_key_if_needed

   MAIL_USERNAME=your_gmail@gmail.com
   MAIL_PASSWORD=your_app_password
   ```
3. **Chạy ứng dụng Spring Boot:**
   ```powershell
   .\mvnw.cmd -Pweb-run spring-boot:run
   ```
   Sau khi khởi động thành công, truy cập: `http://localhost:8080`
4. **Build CSS / Chạy test JS (tùy chọn):**
   ```powershell
   npm install
   npm run build:css
   npm test
   ```

## 📁 Cấu Trúc Dự Án

```text
EduRepo/
├── pom.xml · package.json · mvnw.cmd · run-web.bat · .env.example
├── README.md · readme5.md · CODE_AUDIT_REPORT.md
├── src/
│   ├── main/
│   │   ├── java/com/hieu/edurepo/               # Backend Spring Boot (641 files)
│   │   │   ├── EduRepoApplication.java          # Điểm khởi chạy ứng dụng
│   │   │   ├── config/ & security/       (20)   # Bảo mật RBAC, OTP, Rate Limit, Flyway
│   │   │   ├── controller/ (+ admin/)    (33)   # 22 MVC/REST + 11 Admin Controller
│   │   │   ├── service/ (+ impl/)        (42)   # Document, Review, Library, SSE, AuditLog
│   │   │   ├── repository/ & entity/     (42)   # 21 JPA Repository & 21 thực thể MySQL
│   │   │   ├── dto/ & enums/             (66)   # 45 Request/Response DTO & 21 Enum
│   │   │   ├── moderation/ & upload/     (31)   # Kiểm duyệt tự động & Smart Upload (SHA-256)
│   │   │   ├── recommendation/ · governance/ · observability/ · exception/ · util/ (19)
│   │   │   └── assistant/                (387)  # Phân hệ Trợ lý AI (29 gói con)
│   │   │       ├── controller/ · service/ · orchestration/   # Chat SSE, Web Research, Routing
│   │   │       ├── retrieval/ · provider/ · cache/ · python/ # Hybrid RAG, LLM, Cache 3 tầng
│   │   │       ├── agent/ · mcp/ · collaboration/ · skydive/ # Agent 6.0, MCP, Co-Pilot UI
│   │   │       ├── memory/ · mentor/ · metadata/ · rubric/   # Bộ nhớ, Gia sư, Rubric AI
│   │   │       ├── automation/ · maintenance/ · selfhealing/ # Night Agent & Tự phục hồi RAG
│   │   │       ├── reflection/ · knowledge/ · learning/      # Kiểm chứng & Học thích ứng
│   │   │       └── voice/ · security/ · governance/ · scheduler/ # Giọng nói, Bảo mật & GPU
│   │   └── resources/                           # Tài nguyên & Giao diện (485 files)
│   │       ├── application*.properties   (4)    # Cấu hình mặc định, dev, local, prod
│   │       ├── db/migration/             (61)   # Flyway SQL (V1__initial_schema → V66)
│   │       ├── templates/                (58)   # Thymeleaf SSR (public, admin, assistant...)
│   │       └── static/                   (362)  # css/ (112), js/ (226), images/ (23)
│   └── test/                                    # Kiểm thử tự động (232 files)
│       ├── java/com/hieu/edurepo/        (196)  # Unit & Integration Tests (JUnit 5, H2)
│       └── js/ & resources/              (36)   # 32 Frontend JS tests + 4 cấu hình test
├── ai-service/                                  # Python FastAPI (chunking, embedding, rerank)
├── scripts/                                     # build-css, sync-vendor, install-vosk-model
├── deploy/                                      # Cấu hình Reverse Proxy Nginx (edurepo.conf)
├── docs/                                        # Sơ đồ kiến trúc (.drawio) & tài liệu dự án
└── models/ · tools/ · uploads/                  # Model Vosk/Whisper, OCR & kho tệp tải lên
```
