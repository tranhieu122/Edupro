# 🎓 EduRepo — Hệ Thống Quản Lý, Kiểm Duyệt & Trợ Lý AI Học Liệu Số

Nền tảng quản lý, kiểm duyệt và khai thác học liệu số (PDF, DOCX, TXT) dành cho trường đại học/tổ chức giáo dục, tích hợp **Trợ lý AI RAG** (Gemini / OpenAI), **Hybrid Search**, **MCP chỉ đọc**, và **nhận dạng giọng nói cục bộ**.

## 🛠️ Công Nghệ Sử Dụng
- **Backend:** Java 25, Spring Boot 4.1.2, Spring Security 7, Spring Data JPA, Flyway
- **Frontend:** Thymeleaf SSR, Vanilla JS, CSS
- **Database:** MySQL 8.0+
- **AI & Search:** Gemini (`gemini-3.5-flash-lite`, hỗ trợ xoay vòng nhiều API key) / OpenAI fallback, Hybrid Search (Vector + Keyword), Python `ai-service` (FastAPI)

## ✨ Tính Năng Chính
- **Quản lý & kiểm duyệt học liệu:** Vòng đời duyệt bài theo Rubric, quản lý phiên bản tệp (SHA-256), phân loại theo Khoa / Bộ môn / Danh mục, thống kê lượt xem/tải.
- **Trợ lý AI học liệu (RAG):** Hỏi đáp theo toàn kho (`GLOBAL`), theo tài liệu đang mở (`DOCUMENT`), hoặc tệp tạm (`PRIVATE_FILE`) kèm trích dẫn nguồn `[1]`, `[2]` trỏ thẳng tới trang/đoạn gốc.
- **MCP chỉ đọc:** Truy vấn metadata, trạng thái duyệt bài, thống kê kho trực tiếp từ MySQL không tốn token LLM.
- **Bảo mật & Thời gian thực:** Xác thực OTP qua Gmail, chống brute-force, phân quyền RBAC 4 cấp độ, thông báo realtime qua SSE.

## 🚀 Chạy Nhanh (Local)
1. **Yêu cầu:** Java 25, MySQL 8.0+, Node.js (nếu build CSS/chạy test JS).
2. **Cấu hình biến môi trường (`.env`):**
   - `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`
   - `GEMINI_API_KEYS` (hoặc `GEMINI_API_KEY`) / `OPENAI_API_KEY`
   - `MAIL_USERNAME`, `MAIL_PASSWORD` (nếu dùng OTP Gmail)
3. **Khởi chạy ứng dụng:**
   ```powershell
   .\mvnw.cmd -Pweb-run spring-boot:run
   ```
   Truy cập: `http://localhost:8080`

## 📁 Cấu Trúc Chính
- `src/` — Mã nguồn Spring Boot, Thymeleaf templates, CSS/JS và test.
- `ai-service/` — Dịch vụ AI phụ trợ (Python FastAPI).
- `scripts/` — Script hỗ trợ build CSS, đồng bộ vendor và cài model giọng nói Vosk.
