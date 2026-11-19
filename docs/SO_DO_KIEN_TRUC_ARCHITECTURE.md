# SƠ ĐỒ KIẾN TRÚC TỔNG THỂ HỆ THỐNG EDUREPO
## (EduRepo System Architecture – N-Tier & AI RAG Integration)

Tài liệu đặc tả kiến trúc tổng thể của Hệ thống Quản lý và Khai thác Kho Học liệu Số **EduRepo**, kết hợp công nghệ **Spring Boot 3, Thymeleaf, MySQL** và phân hệ **Trợ lý AI RAG (Retrieval-Augmented Generation)** tích hợp **OpenAI / Google Gemini**.

> 💡 **File thiết kế Draw.io:** Đã được tạo tại file độc lập riêng biệt:  
> 👉 **[SO_DO_KIEN_TRUC_ARCHITECTURE.drawio](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/docs/SO_DO_KIEN_TRUC_ARCHITECTURE.drawio)**  
> *(Bản sao lưu: [docs/use-cases/SO_DO_KIEN_TRUC_ARCHITECTURE.drawio](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/docs/use-cases/SO_DO_KIEN_TRUC_ARCHITECTURE.drawio))*

---

## 1. Sơ đồ Kiến trúc Phân tầng (Mermaid Diagram)

```mermaid
flowchart TD
    %% TẦNG 1: PRESENTATION
    subgraph TANG_1["TẦNG 1: GIAO DIỆN & TRẢI NGHIỆM NGƯỜI DÙNG (PRESENTATION)"]
        UI_Browser["Trình duyệt Web (Web Clients)<br/>• PC, Laptop, Thiết bị di động"]
        UI_Thymeleaf["Giao diện Thymeleaf & Bootstrap 5<br/>• Trang chủ, Tìm kiếm, Bảng quản trị"]
        UI_Widget["Widget Trợ lý AI (Assistant Widget)<br/>• Hộp thoại chat nổi, Trích dẫn số trang"]
    end

    %% TẦNG 2: SECURITY & GATEWAY
    subgraph TANG_2["TẦNG 2: BẢO MẬT & ĐIỀU HƯỚNG REQUEST (SECURITY & ROUTING)"]
        SEC["Spring Security<br/>• Form Login, Remember-Me, CSRF<br/>• Phân quyền RBAC: Admin, Reviewer, Submitter, User"]
        MVC_CTRL["Bộ điều khiển Web MVC<br/>• DocumentController, AdminController, HomeController"]
        REST_CTRL["Bộ điều khiển RESTful API<br/>• AssistantApiController, SearchApiController"]
    end

    %% TẦNG 3: BUSINESS LOGIC & AI ENGINE
    subgraph TANG_3["TẦNG 3: NGHIỆP VỤ CỐT LÕI & PHÂN HỆ TRỢ LÝ AI (BUSINESS & AI ENGINE)"]
        subgraph LMS_CORE["Phân hệ Học liệu (LMS Core)"]
            DOC_SVC["DocumentService<br/>• Tải lên, Phiên bản, Băm SHA-256"]
            REV_SVC["ReviewService<br/>• Kiểm duyệt tài liệu, Duyệt quyền Submitter"]
            USER_SVC["UserService & CategoryService<br/>• Hồ sơ, Khoa viện, Danh mục"]
        end

        subgraph AI_RAG["Phân hệ Trợ lý AI (RAG Engine)"]
            ROUTER["AssistantQueryRouter & GlobalChatService<br/>• Phân loại ý định (QueryIntent), Quản lý phiên"]
            EXTRACT["DocumentTextExtractor & DocumentChunker<br/>• Bóc tách Tika/PDFBox, Phân đoạn theo trang"]
            RETRIEVE["DocumentRetrievalService (Hybrid Search)<br/>• Tìm kiếm Full-text + Vector Semantic"]
            VALIDATE["CitationValidationService<br/>• Kiểm định trích dẫn, Chống ảo giác (Anti-hallucination)"]
        end
    end

    %% TẦNG 4: DATA ACCESS & STORAGE
    subgraph TANG_4["TẦNG 4: TRUY XUẤT DỮ LIỆU & LƯU TRỮ (PERSISTENCE LAYER)"]
        JPA["Spring Data JPA & Hibernate Repositories"]
        DB[(Cơ sở dữ liệu MySQL 8.0<br/>• Users, Roles, Documents, Chunks, ChatSessions)]
        FILES[(Hệ thống tệp cục bộ - Local Storage<br/>• Thư mục uploads/: Tệp gốc PDF, Word, Ảnh)]
    end

    %% TẦNG 5: EXTERNAL AI SERVICES
    subgraph TANG_5["TẦNG 5: DỊCH VỤ NGOÀI (EXTERNAL AI CLOUD)"]
        OPENAI["OpenAI API (GPT-4o / GPT-4o-mini)<br/>• Sinh câu trả lời theo ngữ cảnh RAG"]
        GEMINI["Google Gemini API & Embedding Models<br/>• Vector nhúng ngữ nghĩa & Dự phòng"]
    end

    %% LUỒNG TƯƠNG TÁC
    UI_Browser -->|HTTP/HTTPS Request| SEC
    UI_Thymeleaf -->|Render HTML View| MVC_CTRL
    UI_Widget -->|Async JSON / REST| REST_CTRL

    SEC -->|Ủy quyền Request| DOC_SVC
    MVC_CTRL --> DOC_SVC
    REST_CTRL --> ROUTER

    DOC_SVC -->|Gửi tệp lập chỉ mục| EXTRACT
    ROUTER -->|Yêu cầu ngữ cảnh| RETRIEVE
    EXTRACT -->|Lưu phân đoạn| RETRIEVE
    ROUTER -->|Gọi prompt LLM| OPENAI
    EXTRACT -.->|Tạo Vector| GEMINI
    ROUTER -->|Đối chiếu câu trả lời| VALIDATE

    DOC_SVC --> JPA
    RETRIEVE --> JPA
    JPA --> DB
    JPA --> FILES
```

---

## 2. Mô tả các Tầng Kiến trúc (Ý chính cốt lõi)

### 🔹 Tầng 1: Giao diện & Trải nghiệm Người dùng (Presentation Layer)
- **Trình duyệt Web (Web Clients):** Cung cấp khả năng truy cập responsive trên cả máy tính lẫn thiết bị di động.
- **Thymeleaf & Bootstrap 5:** Tạo giao diện Server-side Rendering hiện đại, trực quan cho các chức năng tìm kiếm, đọc tài liệu, kiểm duyệt và quản trị tài khoản.
- **Widget Trợ lý AI (Assistant Widget):** Nút chat nổi tích hợp góc màn hình, cho phép sinh viên/giảng viên đặt câu hỏi ngay khi đang xem tài liệu với khả năng nhảy đến số trang trích dẫn.

### 🔹 Tầng 2: Bảo mật & Điều hướng Request (Security & Routing Layer)
- **Spring Security:** Quản lý quy trình xác thực người dùng, bảo vệ phiên làm việc (Session), phòng chống tấn công CSRF và áp dụng phân quyền dựa trên vai trò (RBAC) gồm 4 cấp: `ROLE_ADMIN`, `ROLE_REVIEWER`, `ROLE_SUBMITTER`, `ROLE_USER`.
- **MVC & REST Controllers:** Phân tách rõ ràng giữa luồng render trang HTML (`DocumentController`, `AdminController`) và các API bất đồng bộ trả lời câu hỏi chat (`AssistantApiController`).

### 🔹 Tầng 3: Nghiệp vụ Cốt lõi & Phân hệ AI RAG (Business & AI Engine)
Được cấu trúc thành 2 khối song song, liên kết chặt chẽ:
1. **Khối Nghiệp vụ Học liệu (LMS Core):**
   - Quản lý vòng đời tài liệu từ khi người dùng tải lên, tạo phiên bản mới, tính mã băm SHA-256 để chống trùng lặp dữ liệu.
   - Luồng kiểm duyệt phê duyệt tài liệu và xét duyệt cấp quyền đăng bài (`SubmitterRequest`).
2. **Khối Phân hệ Trợ lý AI (RAG Engine):**
   - **Trích xuất & Cắt mảnh:** Sử dụng Apache Tika và PDFBox trích xuất văn bản từ PDF/Word, chia nhỏ thành các `DocumentChunk` kèm số trang chính xác.
   - **Tìm kiếm lai (Hybrid Search):** Kết hợp tìm kiếm từ khóa truyền thống và vector ngữ nghĩa để tìm đúng các đoạn tài liệu liên quan nhất.
   - **Định tuyến & Kiểm định trích dẫn:** Nhận diện ý định câu hỏi (`QueryIntent`), gửi prompt kèm bằng chứng sang mô hình AI, sau đó kiểm tra nghiêm ngặt tính xác thực (`CitationValidationService`) để loại trừ hiện tượng bịa đặt (Hallucination).

### 🔹 Tầng 4: Truy xuất Dữ liệu & Lưu trữ (Data Persistence Layer)
- **Spring Data JPA & Hibernate:** Trừu tượng hóa tầng cơ sở dữ liệu, quản lý kết nối và các giao dịch (Transactions).
- **Cơ sở dữ liệu MySQL 8.0:** Lưu trữ dữ liệu cấu trúc (tài khoản, tài liệu, phiên bản, phân đoạn chunk, lịch sử hội thoại).
- **Lưu trữ Tệp cục bộ (Local Storage):** Thư mục vật lý `uploads/documents/` lưu trữ an toàn các tệp gốc PDF, Word, PowerPoint.

### 🔹 Tầng 5: Dịch vụ Ngoài & Đám mây AI (External AI Cloud Services)
- **OpenAI API & Google Gemini API:** Cung cấp mô hình ngôn ngữ lớn (GPT-4o, Gemini Flash) và mô hình Text Embedding phục vụ chuyển đổi văn bản thành vector đặc trưng.
