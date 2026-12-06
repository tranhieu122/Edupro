# 🎓 EduRepo — Hệ Thống Quản Lý, Kiểm Duyệt & Trợ Lý AI Học Liệu Số

<p align="center">
  <b>Nền tảng quản lý, kiểm duyệt, tra cứu học liệu số tích hợp Chatbot RAG (Gemini / OpenAI), Hybrid Search 70/30, Nhận dạng giọng nói cục bộ & MCP chỉ đọc</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-25-orange?logo=openjdk&logoColor=white" alt="Java 25"/>
  <img src="https://img.shields.io/badge/Spring%20Boot-4.1.2-brightgreen?logo=springboot&logoColor=white" alt="Spring Boot 4.1.2"/>
  <img src="https://img.shields.io/badge/Spring%20Security-7.x-blue?logo=springsecurity&logoColor=white" alt="Spring Security 7"/>
  <img src="https://img.shields.io/badge/MySQL-8.0+-blue?logo=mysql&logoColor=white" alt="MySQL 8.0+"/>
  <img src="https://img.shields.io/badge/Flyway-Migration-red?logo=flyway&logoColor=white" alt="Flyway"/>
  <img src="https://img.shields.io/badge/AI-Gemini%20%7C%20OpenAI%20%7C%20MCP-purple" alt="Gemini, OpenAI & MCP"/>
  <img src="https://img.shields.io/badge/Realtime-SSE-blueviolet" alt="Realtime SSE"/>
  <img src="https://img.shields.io/badge/Testing-JUnit%205%20%7C%20Testcontainers-success" alt="Testing"/>
</p>

---

## 📌 Giới Thiệu Dự Án

**EduRepo** là ứng dụng quản lý, lưu trữ, kiểm duyệt và khai thác học liệu số dành cho các trường đại học, cơ sở giáo dục và tổ chức nghiên cứu. Hệ thống kết hợp **Spring Boot MVC, Spring Security, MySQL, Thymeleaf** cùng phân hệ **Trợ lý AI học liệu (EduRepo Assistant)** hỗ trợ hỏi đáp có trích dẫn nguồn, tìm kiếm lai ngữ nghĩa/từ khóa, AI hỗ trợ nhận xét theo Rubric, nhận dạng giọng nói tiếng Việt cục bộ và tích hợp **Model Context Protocol (MCP)** chỉ đọc.

### 🌟 Điểm Nhấn Nổi Bật
- 📚 **Kho lưu trữ & kiểm duyệt học liệu chuẩn hóa:** Quản lý giáo trình, bài giảng, đề thi, đề cương, tài liệu tham khảo (PDF, DOCX, TXT) với vòng đời kiểm duyệt chặt chẽ theo thang điểm Rubric và quản lý phiên bản tệp (SHA-256).
- 🤖 **Trợ lý AI học liệu (Multi-Provider Gemini + OpenAI & Hybrid Search 70/30):**
  - Hỗ trợ chế độ `auto`: ưu tiên **Gemini** (`gemini-3.5-flash-lite`, tự động xoay vòng nhiều API key) và tự động fallback sang **OpenAI** (`gpt-5-nano`) khi hết quota hoặc gặp lỗi; hỗ trợ tìm kiếm web chuyên sâu (`gpt-6-luna`).
  - Hỏi đáp theo 3 phạm vi rõ ràng: toàn bộ kho học liệu đã công bố (`GLOBAL`), riêng một tài liệu đang mở (`DOCUMENT`), hoặc tệp cá nhân tạm thời (`PRIVATE_FILE`, TTL 30 phút).
  - Tìm kiếm lai mặc định **70% ngữ nghĩa** (`text-embedding-3-small`, 768 chiều) + **30% từ khóa** (`assistant_terms`), tự động hạ cấp an toàn về `KEYWORD_FALLBACK` khi chưa có vector tương thích.
  - Kiểm định trích dẫn nghiêm ngặt (`CitationValidationService`): chỉ cho phép nguồn `[S1]..[Sn]` thực sự có trong ngữ cảnh, bấm `[1]`, `[2]` mở đúng trang PDF hoặc tô sáng đúng đoạn văn bản gốc.
- 🎙️ **Giọng nói cục bộ (EduRepo Live):** Nhận dạng tiếng Việt bằng **Vosk** / **Whisper.cpp** trên máy chủ theo thời gian thực trong trang Assistant và widget, đọc câu trả lời qua `SpeechSynthesis` của trình duyệt. Cài model một lần bằng `./scripts/install-vosk-model.ps1`; xem chi tiết tại [docs/VOICE_ENGINE.md](docs/VOICE_ENGINE.md).
- 🔌 **MCP chỉ đọc & Tool Calling an toàn:** Tách luồng câu hỏi nghiệp vụ (tìm tài liệu, metadata, trạng thái duyệt bài của tôi, hàng chờ duyệt, thống kê chỉ mục Admin) qua **MCP Streamable HTTP JSON-RPC 2.0** ký xác thực HMAC-SHA256 từ phiên đăng nhập — trả kết quả trực tiếp từ MySQL không tốn lượt gọi LLM.
- 📝 **AI hỗ trợ nhận xét sơ bộ theo Rubric:** Hỗ trợ Admin/Reviewer đánh giá sơ bộ tài liệu nộp dựa trên nội dung trích xuất và tiêu chí Rubric.
- 🌐 **Dịch đoạn trích nguồn tự lưu trữ (LibreTranslate):** Dịch trích dẫn tiếng nước ngoài (`en, zh, ja, ko` → `vi`) qua container loopback cục bộ (`compose.translate.yml`), không gửi nội dung sang dịch vụ dịch bên ngoài.
- ⚡ **Tương tác Thời gian thực (SSE):** Đồng bộ thông báo, trạng thái duyệt học liệu tức thời qua Server-Sent Events không cần tải lại trang.
- 🛡️ **Bảo mật đa lớp:** Xác thực OTP qua Gmail (Pepper Hashing), chống brute-force đăng nhập, quét kiểm tra tệp tải lên, phân quyền RBAC 4 cấp độ và ghi vết kiểm toán (Audit Logging).

---

## 🏛️ Kiến Trúc Hệ Thống

```mermaid
graph TD
    Client["Client (Browser: Desktop / Mobile)"]

    subgraph Presentation_Layer ["Tầng Giao Diện & Điều Phối (Presentation Layer)"]
        Controllers["Spring MVC Controllers<br/>(Thymeleaf SSR Views & REST API)"]
        AssistantApi["AssistantApiController & SourceViewer<br/>(Chat, Sessions, Citations, Private Files)"]
        SSE["Realtime SSE Controller<br/>(Thông báo & Trạng thái duyệt)"]
        SecFilter["Spring Security 7 Filter Chain<br/>(Session Auth, Brute-Force Lock, CSRF, RBAC)"]
    end

    subgraph Business_Layer ["Tầng Nghiệp Vụ & AI Engine (Service Layer)"]
        DocService["Document & Review Services<br/>(Vòng đời học liệu, Rubric, Phiên bản)"]
        AuthService["Auth, OTP & Audit Services<br/>(Gmail SMTP, Pepper Hash, Audit Log)"]
        RagEngine["RAG & Hybrid Retrieval Engine<br/>(PDFBox/POI Extractor, Chunker, Hybrid 70/30, CitationValidator)"]
        RubricAi["Rubric AI Review Services<br/>(AdminRubricReviewService, ReviewAssistService)"]
        McpLayer["Read-only MCP Client & Server<br/>(JSON-RPC 2.0 + HMAC-SHA256 + 10 Read-only Tools)"]
    end

    subgraph Data_Layer ["Tầng Dữ Liệu & Lưu Trữ (Data Layer)"]
        Repo["Spring Data JPA & AssistantStore (JDBC)"]
        MySQL[("MySQL 8.0+ Database<br/>(Flyway Migrations)")]
        DiskStorage[("Local File Storage<br/>(PDF, DOCX, TXT, Avatars)")]
    end

    subgraph External_Services ["Dịch Vụ Ngoài & Cục Bộ"]
        AI["Gemini & OpenAI API<br/>(gemini-3.5-flash-lite, gpt-5-nano, text-embedding-3-small)"]
        Translate["LibreTranslate (Loopback Docker)<br/>(http://127.0.0.1:5000)"]
        Voice["Vosk / Whisper.cpp<br/>(Nhận dạng giọng nói cục bộ)"]
        SMTP["Gmail SMTP Server<br/>(Gửi mã xác thực OTP)"]
    end

    Client --> SecFilter --> Controllers & AssistantApi
    Client -.-> SSE
    Controllers --> DocService & AuthService
    AssistantApi --> RagEngine & McpLayer & RubricAi & Voice
    RagEngine --> AI & Translate
    RubricAi --> AI
    McpLayer --> Repo
    DocService & AuthService & RagEngine --> Repo
    Repo --> MySQL
    DocService & RagEngine --> DiskStorage
    AuthService --> SMTP
```

---

## ⚡ Các Tính Năng Chi Tiết Theo Phân Hệ

### 1. Phân Hệ Quản Lý & Xuất Bản Học Liệu (Document Management)
- **Vòng đời học liệu đầy đủ (`DocumentStatus`):**
  `DRAFT` → `SUBMITTED` → `UNDER_REVIEW` → (`REVISION_REQUIRED` ↔ `RESUBMITTED`) → `APPROVED` → `PUBLISHED` (hoặc `REJECTED` / `ARCHIVED`).
- **Quản lý phiên bản & toàn vẹn tệp:** Lưu `DocumentVersion` kèm mã băm SHA-256; khi tài liệu thay đổi phiên bản hoặc bị thu hồi, chỉ mục RAG cũ tự động vô hiệu hóa để tránh trả lời sai nguồn.
- **Phân loại đa cấp độ:** Khoa (`Faculty`), Bộ môn (`Department`), Danh mục (`Category`), Thư viện/Bộ sưu tập cá nhân (`Bookmark`, `DocumentCollection`).
- **Tương tác học liệu:** Đánh giá sao & nhận xét (`DocumentReview`), báo cáo vi phạm (`DocumentReport`), thống kê lượt xem và lượt tải thực tế.

### 2. Phân Hệ Trợ Lý AI Học Liệu, RAG & MCP (`com.hieu.edurepo.assistant`)
- **Phân luồng thông minh (giảm độ trễ và tiết kiệm token):**
  - Câu hỏi FAQ hệ thống, tìm kiếm/thống kê kho học liệu (`CATALOG_*`), metadata tài liệu đang mở (`DOCUMENT_METADATA`), trạng thái duyệt tài liệu & đơn đăng ký quyền của người dùng (`USER_WORKFLOW_STATUS_QUERY`) được truy vấn trực tiếp từ MySQL (qua MCP chỉ đọc hoặc service nội bộ), **0 lượt gọi LLM**.
  - Chỉ câu hỏi phân tích nội dung chuyên sâu mới chạy Hybrid Retrieval và gọi Gemini / OpenAI.
- **Kiểm soát ngân sách ngữ cảnh RAG & giới hạn cứng tại backend:**
  - Chọn tối đa `5` chunks liên quan nhất (`max-chunks-per-answer`) từ `topK=8`, khử trùng lặp theo `chunkId`/`textHash`, cắt mỗi đoạn gửi prompt ở `1.400` ký tự (`max-chunk-chars-sent`) mà vẫn bảo toàn nguyên văn đoạn gốc cho viewer/highlight.
  - Tổng ngữ cảnh nguồn giới hạn đồng thời `12.000` ký tự và `3.200` token ước lượng; lịch sử hội thoại giữ `3` lượt gần nhất (`4.000` ký tự).
  - Rate limit `30` request/phút/tài khoản (bảng `assistant_usage`) và tối đa `5` request đồng thời mỗi instance.
- **Tích hợp MCP chỉ đọc (10 công cụ):**
  1. `search_published_documents` — Tìm tài liệu đã công bố theo từ khóa/bộ môn.
  2. `get_document_metadata` — Tra cứu metadata & trạng thái chỉ mục tài liệu.
  3. `list_my_documents` — Liệt kê tài liệu do người dùng hiện tại nộp (Submitter/Admin).
  4. `get_my_document_review_status` — Tra cứu trạng thái duyệt và nhận xét Rubric gần nhất (Submitter/Admin).
  5. `list_assigned_review_documents` — Danh sách tài liệu trong hàng chờ kiểm duyệt (Reviewer/Admin).
  6. `get_admin_index_summary` — Thống kê trạng thái chỉ mục RAG toàn kho (Admin).
  7. `get_admin_user_summary` — Thống kê tài khoản và vai trò (Admin).
  8. `get_role_catalog` — Mô tả vai trò và quyền hiện hành (Admin).
  9. `search_users` — Tìm tài khoản và lọc có phân trang (Admin).
  10. `get_user_access_status` — Tra cứu trạng thái và vai trò theo username hoặc ID (Admin).
- **Trích dẫn nguồn & Dịch tự lưu trữ:**
  - Mọi câu trả lời RAG đều qua `CitationValidationService` (chống bịa trích dẫn, cấm URL tự tạo).
  - Bấm vào `[1]`, `[2]` mở trình xem nguồn trực tiếp đúng số trang PDF (hỗ trợ highlight bounding box) hoặc tô sáng đoạn trích TXT/DOCX, kèm nút dịch tiếng Việt qua **LibreTranslate** chạy cục bộ.

### 3. Phân Hệ Bảo Mật & Xác Thực (Security & Identity)
- **Phân quyền RBAC 4 cấp độ:**
  - `ROLE_ADMIN`: Toàn quyền quản trị hệ thống, người dùng, danh mục, duyệt yêu cầu nâng quyền, xem Audit Logs, quản lý reindex RAG và dùng AI nhận xét sơ bộ Rubric.
  - `ROLE_REVIEWER`: Thẩm định học liệu theo Rubric, phê duyệt/yêu cầu chỉnh sửa/từ chối học liệu.
  - `ROLE_SUBMITTER`: Nộp học liệu, quản lý bản nháp, cập nhật phiên bản khi có yêu cầu sửa đổi.
  - `ROLE_USER`: Tra cứu, xem trực tuyến, tải học liệu, đánh giá, lưu bộ sưu tập và sử dụng trợ lý AI trong phạm vi tài liệu đã xuất bản.
- **Phòng thủ Brute-Force & OTP Email:** Khóa tạm 15 phút sau 5 lần đăng nhập sai liên tiếp; mã OTP đăng ký/đặt lại mật khẩu qua Gmail SMTP được băm bảo mật (Pepper Hash), thời hạn 10 phút, cooldown 60 giây.

### 4. Thời Gian Thực, Giám Sát & Vận Hành
- **Server-Sent Events (SSE):** Đẩy thông báo kiểm duyệt và cập nhật trạng thái tức thời theo từng phiên đăng nhập.
- **Spring Boot Actuator & Prometheus:** Cung cấp `/actuator/health`, `/actuator/prometheus`, gắn `requestId` qua MDC Request Tracing và lưu toàn bộ hành động quan trọng vào `audit_logs`.

---

## 📂 Cấu Trúc Mã Nguồn

```text
EduRepo/
|-- src/
|   |-- main/
|   |   |-- java/com/hieu/edurepo/
|   |   |   |-- EduRepoApplication.java           # Điểm khởi động ứng dụng Spring Boot
|   |   |   |-- assistant/                        # Phân hệ Trợ lý AI học liệu (RAG, Gemini/OpenAI, Rubric, Translation)
|   |   |   |   |-- config/                       # Binding app.assistant.* & web-search
|   |   |   |   |-- controller/                   # REST API, workspace, nguồn trích dẫn và Rubric
|   |   |   |   |-- dto/                          # Request/response của Assistant
|   |   |   |   |-- exception/                    # Ánh xạ lỗi HTTP cho API
|   |   |   |   |-- mcp/                          # Client/server MCP và tool registry chỉ đọc
|   |   |   |   |-- model/                        # Scope, intent và kiểu dữ liệu nội bộ
|   |   |   |   |-- provider/                     # Gemini/OpenAI, LibreTranslate và ngân sách gọi provider
|   |   |   |   |-- retrieval/                    # Trích xuất, chỉ mục, Hybrid Search 70/30 và citation
|   |   |   |   |-- rubric/                       # Chọn bằng chứng và điều phối đánh giá Rubric
|   |   |   |   |-- security/                     # Chính sách truy cập và phản hồi 401/403
|   |   |   |   `-- service/                      # Hội thoại, catalog, web search và định tuyến câu hỏi
|   |   |   |-- config/                           # SecurityConfig, DataInitializer, cấu hình ứng dụng
|   |   |   |-- controller/                       # MVC Controllers (Auth, Document, Profile, Realtime, Admin...)
|   |   |   |-- dto/                              # Data Transfer Objects
|   |   |   |-- entity/                           # JPA Entities ánh xạ bảng MySQL
|   |   |   |-- enums/                            # DocumentStatus, RoleName, ReviewAction, AuditAction...
|   |   |   |-- exception/                        # GlobalExceptionHandler & ngoại lệ nghiệp vụ
|   |   |   |-- observability/                    # RequestCorrelationFilter (MDC), OperationalMetrics
|   |   |   |-- repository/                       # Spring Data JPA Repositories
|   |   |   |-- security/                         # CustomUserDetailsService, LoginAttemptService, Filters
|   |   |   |-- service/                          # Nghiệp vụ Document, Review, OTP, Realtime, Audit, Storage...
|   |   |   `-- util/                             # Kiểm tra định dạng file, mật khẩu, chuẩn hóa tìm kiếm
|   |   `-- resources/
|   |       |-- application.properties            # Cấu hình chung (bao gồm app.assistant.* & MCP)
|   |       |-- application-dev.properties        # Cấu hình môi trường phát triển
|   |       |-- application-prod.properties       # Cấu hình môi trường triển khai thực tế
|   |       |-- db/migration/                     # Flyway Migrations
|   |       |-- static/                           # CSS, JavaScript ES6 modules (assistant, widget, realtime...)
|   |       `-- templates/                        # Giao diện Thymeleaf HTML theo từng phân hệ
|   `-- test/                                     # Unit Tests, Integration Tests (Java) & JS Navigation Tests
|-- docs/                                         # Tài liệu kiến trúc, AI/MCP, vận hành & kiểm thử
|-- compose.translate.yml                         # Docker Compose chạy LibreTranslate cục bộ (port 5000)
|-- .env.example                                  # Mẫu khai báo biến môi trường an toàn
|-- pom.xml                                       # Cấu hình Maven & dependencies
|-- run-web.bat                                   # Script khởi chạy nhanh 1-click trên Windows
`-- README.md                                     # Tài liệu tổng quan dự án
```

---

## 🛠️ Công Nghệ & Thư Viện Sử Dụng

| Hạng mục | Công nghệ / Thư viện | Phiên bản / Chi tiết |
|:---|:---|:---|
| **Ngôn ngữ** | Java (JDK) | 25 |
| **Framework chính** | Spring Boot | 4.1.2 |
| **Bảo mật** | Spring Security | 7.x (BCrypt, Session Cookie, CSRF, RBAC) |
| **Cơ sở dữ liệu** | MySQL Server | 8.0+ |
| **ORM & Truy vấn** | Spring Data JPA / Hibernate & JDBC | `ddl-auto=validate`, `JdbcTemplate` cho bảng RAG |
| **Quản lý Schema** | Flyway Migration | Tự động migrate khi khởi động |
| **Trợ lý AI & RAG** | Gemini & OpenAI API | Chat (`gemini-3.5-flash-lite`, `gpt-5-nano`), Web Search (`gpt-6-luna`), Embedding (`text-embedding-3-small`, 768 chiều) |
| **Tích hợp công cụ** | Read-only MCP & Tool Calling | Streamable HTTP JSON-RPC 2.0 (`2025-03-26`) + HMAC-SHA256 |
| **Trích xuất học liệu** | Apache PDFBox & Apache POI | PDFBox `3.0.8` (PDF), POI OOXML `6.0.0` (DOCX), TXT |
| **Giọng nói cục bộ** | Vosk / Whisper.cpp | Nhận dạng tiếng Việt trên máy chủ |
| **Dịch trích dẫn** | LibreTranslate (Self-hosted) | Docker loopback `127.0.0.1:5000` (`en, vi, zh, ja, ko`) |
| **Giao diện (Frontend)** | Thymeleaf, Modern CSS & ES6 Modules | Server-Side Rendering + Floating Chat Widget & Workspace |
| **Thời gian thực** | Server-Sent Events (SSE) | Thông báo & trạng thái duyệt học liệu tức thời |
| **Email SMTP** | Spring Boot Starter Mail | Gmail SMTP qua App Password |
| **Giám sát** | Spring Boot Actuator, Micrometer | Prometheus Metrics Export, MDC `requestId` |
| **Kiểm thử** | JUnit 5, Mockito, Testcontainers, Node Test | H2 MySQL-mode, Testcontainers MySQL, `node --test` |

---

## 🚀 Hướng Dẫn Cài Đặt & Chạy Ứng Dụng

### 1. Yêu Cầu Tiên Quyết
- **JDK 25** (có đầy đủ `java.exe` và `javac.exe`).
- **MySQL Server 8.0+** đang chạy ở cổng `3306`.
- *(Tùy chọn)* **Gemini API Key** và/hoặc **OpenAI API Key** để sử dụng tính năng Chatbot RAG, Embedding ngữ nghĩa, Web Search và AI nhận xét Rubric.
- *(Tùy chọn)* **Docker Desktop** nếu muốn bật dịch đoạn trích nguồn tự lưu trữ qua LibreTranslate (`compose.translate.yml`).

### 2. Chuẩn Bị Cơ Sở Dữ Liệu
Chạy câu lệnh sau trong MySQL (1 lần duy nhất):

```sql
CREATE DATABASE document_management CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

> **Lưu ý:** Khi ứng dụng khởi động, **Flyway** tự động chạy toàn bộ các migration để tạo bảng học liệu, kiểm duyệt, audit logs, bảng chỉ mục RAG, vector embedding, tọa độ highlight PDF, phiên hội thoại và nhận xét Rubric.

### 3. Cấu Hình Biến Môi Trường (`.env`)
Sao chép `.env.example` thành `.env` (UTF-8 không BOM) tại thư mục gốc `EduRepo/` và điền các giá trị thực tế *(tuyệt đối không commit file `.env` lên Git)*:

```env
# Cơ sở dữ liệu MySQL
DB_PASSWORD=your_mysql_password

# Gửi OTP qua Gmail (dùng Gmail App Password)
MAIL_USERNAME=your_gmail@gmail.com
MAIL_PASSWORD=your_gmail_app_password

# Dữ liệu mẫu học thuật (môi trường dev/local)
SEED_SAMPLE_DATA=true

# Trợ lý AI (Gemini ưu tiên + OpenAI fallback)
ASSISTANT_ENABLED=true
ASSISTANT_CHAT_PROVIDER=auto
GEMINI_API_KEY=your_gemini_primary_key
GEMINI_API_KEYS=your_gemini_key_2,your_gemini_key_3
GEMINI_MODEL=gemini-3.5-flash-lite
GEMINI_BASE_URL=https://generativelanguage.googleapis.com/v1beta/openai

OPENAI_API_KEY=your_openai_api_key
OPENAI_MODEL=gpt-5-nano
WEB_SEARCH_MODEL=gpt-6-luna
OPENAI_BASE_URL=https://api.openai.com/v1

# Hybrid Search 70% ngữ nghĩa / 30% từ khóa
ASSISTANT_RETRIEVAL_MODE=HYBRID
ASSISTANT_SEMANTIC_WEIGHT=0.70
ASSISTANT_KEYWORD_WEIGHT=0.30
ASSISTANT_EMBEDDING_ENABLED=true
OPENAI_EMBEDDING_MODEL=text-embedding-3-small
ASSISTANT_EMBEDDING_DIMENSIONS=768

# Tích hợp MCP chỉ đọc
ASSISTANT_MCP_ENABLED=true
ASSISTANT_MCP_EMBEDDED_SERVER_ENABLED=true
ASSISTANT_MCP_PORT=0
ASSISTANT_MCP_TIMEOUT_SECONDS=5
```

*(Tùy chọn)* Bật dịch vụ dịch đoạn trích nguồn cục bộ bằng Docker:

```powershell
docker compose -f compose.translate.yml up -d
```

### 4. Khởi Chạy Ứng Dụng

#### Cách 1: Khởi Chạy Nhanh 1-Click trên Windows (Khuyên dùng)
Click đúp vào [run-web.bat](run-web.bat) (hoặc chạy `.\run-web.bat` trong PowerShell/CMD). Script sẽ tự động nạp `.env`, kiểm tra JDK 25, giải phóng cổng `8080` nếu bị chiếm, khởi động ứng dụng và mở `http://localhost:8080`.

#### Cách 2: Khởi Chạy Bằng Maven Wrapper
```powershell
.\mvnw.cmd spring-boot:run
```

Sau khi thấy `Started EduRepoApplication in ... seconds`, truy cập:
👉 **[http://localhost:8080](http://localhost:8080)**

> **Mẹo sử dụng RAG lần đầu:** Sau khi đăng nhập bằng tài khoản Admin và đã cấu hình API key, hãy kiểm thử lập chỉ mục trên 1 tài liệu mẫu (`POST /api/admin/assistant/documents/{docId}/reindex`) trước khi lập chỉ mục hàng loạt. Xem chi tiết tại [docs/ASSISTANT_OPENAI.md](docs/ASSISTANT_OPENAI.md).

---

## 👥 Danh Sách Tài Khoản Mặc Định (Môi Trường Dev)

| Vai trò | Email đăng nhập | Mật khẩu mặc định | Quyền hạn chính |
|:---|:---|:---|:---|
| **Quản trị viên (Admin)** | `admin@edurepo.local` | `Admin@123456` | Quản trị hệ thống, người dùng, danh mục, audit logs, reindex RAG & AI Rubric |
| **Người duyệt bài (Reviewer)** | `reviewer@edurepo.local` | `Reviewer@123456` | Thẩm định học liệu theo Rubric, phê duyệt / yêu cầu chỉnh sửa / từ chối |
| **Người nộp bài (Submitter)** | `submitter@edurepo.local` | `Submitter@123456` | Tạo bản nháp, nộp học liệu, cập nhật phiên bản và theo dõi trạng thái duyệt |
| **Người dùng (User)** | `user@edurepo.local` | `User@123456` | Tra cứu, xem/tải học liệu, đánh giá, lưu bộ sưu tập & hỏi đáp Trợ lý AI |

> 🔒 **Ghi chú bảo mật:** Các tài khoản demo chỉ được khởi tạo ở profile `dev` / `local` và tự động tắt ở profile `prod`.

---

## 🧪 Kiểm Thử Tự Động (Automated Testing)

Toàn bộ kiểm thử mặc định chạy **offline** bằng H2, Mockito, MockMvc và loopback HTTP server (không gọi API thật nên không phát sinh chi phí):

```powershell
# Chạy toàn bộ test backend
.\mvnw.cmd test

# Chạy riêng bộ test Chatbot RAG, Hybrid Search, MCP và Tool Calling
.\mvnw.cmd -Dtest=com.hieu.edurepo.assistant.** test

# Chạy kiểm thử migration MySQL thực tế qua Testcontainers
.\mvnw.cmd -Dtest=MysqlProfileMigrationTest test

# Chạy kiểm thử JavaScript frontend (điều hướng & phạm vi chat)
node --test src/test/js/*.test.mjs
```

> Lưu ý: `OpenAiLiveAcceptanceTest` mặc định bị bỏ qua (`Skipped`) và chỉ chạy khi đặt tường minh `$env:ASSISTANT_LIVE_TEST='true'`.

---

## 📊 Bảng Tra Cứu Biến Môi Trường (Environment Reference)

| Tên biến | Mặc định | Giải thích |
|:---|:---|:---|
| `SPRING_PROFILES_ACTIVE` | `dev` | Profile hoạt động (`dev`, `local`, `prod`) |
| `DB_URL` | `jdbc:mysql://localhost:3306/document_management...` | Chuỗi kết nối JDBC MySQL |
| `DB_USERNAME` / `DB_PASSWORD` | `root` / *(trống)* | Thông tin đăng nhập MySQL |
| `UPLOAD_DIR` | `${user.home}/.edurepo/uploads` | Thư mục lưu tệp học liệu và avatar |
| `MAIL_USERNAME` / `MAIL_PASSWORD` | *(trống)* | Gmail & App Password để gửi mã OTP |
| `ASSISTANT_ENABLED` | `true` | Bật/tắt toàn bộ phân hệ Trợ lý AI |
| `ASSISTANT_CHAT_PROVIDER` | `auto` | Nhà cung cấp chat (`auto`, `gemini`, `openai`) |
| `GEMINI_API_KEY` / `GEMINI_API_KEYS` | *(trống)* | Khóa API Gemini chính và danh sách khóa dự phòng (cách nhau dấu phẩy) |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | Model Gemini dùng cho Chat RAG |
| `OPENAI_API_KEY` | *(trống)* | Khóa API OpenAI (chỉ đặt trong `.env`/env prod) |
| `OPENAI_MODEL` | `gpt-5-nano` | Model OpenAI dùng cho RAG & Tool Calling |
| `WEB_SEARCH_MODEL` | `gpt-6-luna` | Model OpenAI dùng cho tìm kiếm web |
| `OPENAI_EMBEDDING_MODEL` | `text-embedding-3-small` | Model tạo vector embedding (768 chiều) |
| `ASSISTANT_RETRIEVAL_MODE` | `HYBRID` | Chế độ truy xuất (`HYBRID` hoặc `KEYWORD`) |
| `ASSISTANT_SEMANTIC_WEIGHT` / `ASSISTANT_KEYWORD_WEIGHT` | `0.70` / `0.30` | Trọng số tìm kiếm lai ngữ nghĩa / từ khóa |
| `ASSISTANT_MAX_CHUNKS_PER_ANSWER` | `5` | Số chunks tối đa đưa vào prompt (trần cứng `10`) |
| `ASSISTANT_MAX_CONTEXT_TOKENS_BUDGET` | `3200` | Ngân sách token ước lượng cho ngữ cảnh tài liệu |
| `ASSISTANT_MCP_ENABLED` | `true` | Bật/tắt tích hợp MCP chỉ đọc |
| `ASSISTANT_MCP_EMBEDDED_SERVER_ENABLED` | `true` | Chạy MCP Server nhúng trên loopback hay tách riêng |

---

## 📚 Thư Mục Tài Liệu Kỹ Thuật Chi Tiết

- 🤖 [Chatbot OpenAI, Hybrid Search 70/30 & MCP chỉ đọc](docs/ASSISTANT_OPENAI.md) — Kiến trúc RAG, công thức tính điểm, quy trình Admin reindex an toàn và danh sách công cụ MCP.
- 🎙️ [Hướng Dẫn Voice Engine](docs/VOICE_ENGINE.md) — Cấu hình, bảo mật và kiểm thử nhận dạng giọng nói cục bộ.
- 🏗️ [Sơ Đồ Kiến Trúc Hệ Thống](docs/SO_DO_KIEN_TRUC_ARCHITECTURE.md) — Kiến trúc phân tầng tổng thể kèm file thiết kế Draw.io.
- 📐 [Sơ Đồ Lớp Hệ Thống (Class Diagram)](docs/SO_DO_LOP_CLASS_DIAGRAM.md) — Sơ đồ lớp 5 phân hệ rút gọn tiếng Việt kèm file Draw.io.
- ⚙️ [Hướng Dẫn Vận Hành & Bảo Mật](docs/OPERATIONS.md) — Triển khai Production, sao lưu MySQL, cấu hình bảo mật.
- 👤 [Hồ Sơ Cá Nhân & SSE Realtime](docs/PROFILE-REALTIME.md) — Luồng hồ sơ cá nhân, avatar và Server-Sent Events.
- 🧪 [Hướng Dẫn Kiểm Thử Tự Động](docs/AUTOMATION-TESTING-GUIDE.md) — Kịch bản kiểm thử toàn diện của hệ thống.

---

<p align="center">
  <b>EduRepo</b> — Kiến tạo nền tảng tri thức học thuật số thông minh, an toàn và bền vững.
</p>
