# 📊 TÀI LIỆU THIẾT KẾ: 5 BIỂU ĐỒ HOẠT ĐỘNG (ACTIVITY DIAGRAMS) CỐT LÕI
## HỆ THỐNG QUẢN LÝ & LƯU TRỮ HỌC LIỆU TRỰC TUYẾN (EDUREPO)

> **Dự án**: EduRepo — Hệ thống Quản lý và Lưu trữ Học liệu Trực tuyến
> **Nền tảng**: Spring Boot 4.1.2 | Java 25 | Spring Security 7 | MySQL & Flyway
> **Mục đích**: Tài liệu hóa chi tiết luồng xử lý động (Dynamic Workflow) của 7 Use Case cốt lõi phục vụ viết Báo cáo Kỹ thuật, Khóa luận Tốt nghiệp và Thuyết trình Bảo vệ Đồ án môn học.

---

## 📑 MỤC LỤC
1. [TỔNG QUAN & MA TRẬN ÁNH XẠ USE CASE - ACTIVITY DIAGRAM](#1-tổng-quan--ma-trận-ánh-xạ)
2. [BIỂU ĐỒ 01 (AD-01): ĐĂNG KÝ, ĐĂNG NHẬP & QUÊN MẬT KHẨU (UC01)](#biểu-đồ-01-ad-01-đăng-ký-đăng-nhập--quên-mật-khẩu-uc01)
3. [BIỂU ĐỒ 02 (AD-02): ĐĂNG TẢI TÀI LIỆU HỌC TẬP MỚI (UC02)](#biểu-đồ-02-ad-02-đăng-tải-tài-liệu-học-tập-mới-uc02)
4. [BIỂU ĐỒ 03 (AD-03): TÌM KIẾM & PHÂN LOẠI TÀI LIỆU (UC03)](#biểu-đồ-03-ad-03-tìm-kiếm--phân-loại-tài-liệu-uc03)
5. [BIỂU ĐỒ 04 (AD-04): XEM TRỰC TUYẾN & TẢI TÀI LIỆU HỌC TẬP (UC04)](#biểu-đồ-04-ad-04-xem-trực-tuyến--tải-tài-liệu-học-tập-uc04)
8. [BIỂU ĐỒ 07 (AD-07): QUẢN LÝ & KIỂM DUYỆT TÀI LIỆU (UC07)](#biểu-đồ-07-ad-07-quản-lý--kiểm-duyệt-tài-liệu-uc07)
9. [HƯỚNG DẪN THUYẾT MINH TRƯỚC HỘI ĐỒNG BẢO VỆ](#9-hướng-dẫn-thuyết-minh-trước-hội-đồng-bảo-vệ)

---

## 1. TỔNG QUAN & MA TRẬN ÁNH XẠ

Trong phân tích và thiết kế hệ thống theo chuẩn UML 2.0, **Biểu đồ Hoạt động (Activity Diagram)** đóng vai trò mô hình hóa khía cạnh động (behavioral view) của hệ thống: diễn tả tuần tự các bước công việc, luồng điều khiển, các điểm rẽ nhánh điều kiện (Decision Points), các luồng chạy song song (Forks/Joins) và phân định rõ trách nhiệm giữa các bên tham gia thông qua các **Làn bơi (Swimlanes)**.

### Bảng ma trận truy xuất nguồn gốc (Traceability Matrix):

| Mã AD | Tên Biểu đồ Hoạt động | Ánh xạ Use Case | Làn bơi (Swimlanes) | Lớp điều khiển & Nghiệp vụ phụ trách |
| :---: | :--- | :---: | :--- | :--- |
| **AD-01** | Xác thực tài khoản đa phương thức | `UC01` | Người dùng / Khách <br> Spring Security Filter <br> AuthController & SMTP | `AuthController.java`<br>`SecurityConfig.java`<br>`EmailService.java` |
| **AD-02** | Đăng tải & tự lưu học liệu | `UC02` | Submitter <br> Browser (Auto-Save) <br> DocumentController <br> Storage & DB | `DocumentController.java`<br>`FileStorageService.java`<br>`FileThreatScanner.java` |
| **AD-03** | Tìm kiếm đa tiêu chí & duyệt danh mục | `UC03` | Người dùng <br> Presentation Layer <br> Search & Filter Service <br> MySQL JPA | `HomeController.java`<br>`DocumentService.java`<br>`CategoryRepository.java` |
| **AD-04** | Đọc PDF trực tuyến & tương tác học liệu | `UC04` | Người dùng / Khách <br> Trình đọc PDF.js <br> Download & Feedback Controller | `DocumentController.java`<br>`DownloadController.java`<br>`DocumentFeedbackController.java` |

---

## BIỂU ĐỒ 01 (AD-01): ĐĂNG KÝ, ĐĂNG NHẬP & QUÊN MẬT KHẨU (UC01)

### 1. Ý nghĩa nghiệp vụ
Biểu đồ này mô tả toàn bộ chu trình xác thực người dùng trong EduRepo bao gồm 3 phân luồng trọng yếu:
1. **Đăng ký tài khoản mới**: Kiểm tra tính hợp lệ dữ liệu, gửi mã OTP xác thực qua Gmail SMTP được băm bảo mật (Pepper Hash) để kích hoạt tài khoản.
2. **Đăng nhập hệ thống**: Cơ chế bảo vệ chống tấn công dò mật khẩu (Brute-Force Attack) bằng cách khóa tài khoản 15 phút nếu nhập sai quá 5 lần liên tiếp.
3. **Quên & Đặt lại mật khẩu**: Xác thực danh tính qua email để cập nhật mật khẩu mới và vô hiệu hóa toàn bộ phiên đăng nhập cũ.

### 2. Sơ đồ Hoạt động (Activity Diagram with Swimlanes)

```mermaid
flowchart TD
    %% Định nghĩa các làn bơi (Swimlanes)
    subgraph Swim_Actor ["Làn 1: Người dùng / Khách"]
        Start(["● Bắt đầu"]):::startNode
        A1["Truy cập trang Đăng nhập / Đăng ký"]
        Choice{"Người dùng chọn thao tác?"}:::decision
        
        %% Phân luồng Đăng ký
        A_Reg["Nhập Họ tên, Email, Mật khẩu, Xác nhận MK"]
        A_OTP["Nhận mã OTP qua Email và nhập mã vào hệ thống"]
        
        %% Phân luồng Đăng nhập
        A_Login["Nhập Email và Mật khẩu"]
        
        %% Phân luồng Quên mật khẩu
        A_Forgot["Nhập Email yêu cầu đặt lại mật khẩu"]
        A_Reset["Nhập mã xác thực và Mật khẩu mới"]
        
        End_Success(["◉ Đăng nhập thành công (Vào hệ thống)"]):::endNode
        End_Fail(["◉ Kết thúc luồng thất bại"]):::endNode
    end

    subgraph Swim_Security ["Làn 2: Hệ thống EduRepo (Spring Security & Controller)"]
        S_ValReg{"Dữ liệu form hợp lệ & Email chưa tồn tại?"}:::decision
        S_GenOTP["Sinh mã OTP 6 số, băm Pepper Hash, lưu hạn 10 phút"]
        S_ValOTP{"Mã OTP chính xác và còn hạn?"}:::decision
        
        S_CheckLock{"Tài khoản có đang bị khóa 15 phút?"}:::decision
        S_ShowLocked["Hiển thị cảnh báo: 'Tài khoản tạm khóa do nhập sai 5 lần'"]
        S_Auth{"Mật khẩu khớp với BCrypt hash?"}:::decision
        S_IncrFail["Tăng bộ đếm failed_attempts (+1)"]
        S_Check5{"Đã sai đủ 5 lần?"}:::decision
        S_LockAcc["Khóa tài khoản 15 phút (lockout_until = now + 15m)"]
        S_ResetFail["Reset failed_attempts = 0, Cấp Security Session & Cookie"]
        
        S_SendResetLink["Tạo Token / OTP đặt lại mật khẩu"]
        S_ValReset{"Mã xác thực hợp lệ?"}:::decision
        S_UpdatePass["Mã hóa mật khẩu mới (BCrypt), xóa phiên cũ"]
    end

    subgraph Swim_Data ["Làn 3: Dịch vụ & CSDL (MySQL & Gmail SMTP)"]
        D_CheckMail[("Kiểm tra bảng 'users' theo email")]
        D_SaveOTP[("Lưu mã OTP băm vào bảng 'otp_verifications'")]
        D_SendMail["Gọi Gmail SMTP gửi email OTP"]
        D_CreateUser[("Thêm User mới (status=ACTIVE, role=ROLE_USER)")]
        
        D_FetchUser[("Truy vấn thông tin tài khoản & failed_attempts")]
        D_UpdateLock[("Cập nhật lockout_until và failed_attempts")]
        D_AuditLogin[("Ghi nhật ký đăng nhập vào 'audit_logs'")]
        
        D_SendResetMail["Gọi Gmail SMTP gửi hướng dẫn khôi phục"]
        D_SaveNewPass[("Cập nhật password_hash vào bảng 'users'")]
    end

    %% Luồng liên kết Đăng ký
    Start --> A1 --> Choice
    Choice -- "Đăng ký mới" --> A_Reg
    A_Reg --> S_ValReg
    S_ValReg -- "Không hợp lệ / Trùng email" --> A1
    S_ValReg -- "Hợp lệ" --> S_GenOTP
    S_GenOTP --> D_SaveOTP --> D_SendMail --> A_OTP
    A_OTP --> S_ValOTP
    S_ValOTP -- "Sai quá 5 lần / Hết hạn" --> End_Fail
    S_ValOTP -- "Hợp lệ" --> D_CreateUser --> A_Login

    %% Luồng liên kết Đăng nhập
    Choice -- "Đăng nhập" --> A_Login
    A_Login --> D_FetchUser --> S_CheckLock
    S_CheckLock -- "Đang bị khóa" --> S_ShowLocked --> End_Fail
    S_CheckLock -- "Không bị khóa" --> S_Auth
    S_Auth -- "Sai mật khẩu" --> S_IncrFail --> S_Check5
    S_Check5 -- "Chưa đủ 5 lần" --> D_UpdateLock --> A1
    S_Check5 -- "Đủ 5 lần" --> S_LockAcc --> D_UpdateLock --> S_ShowLocked
    S_Auth -- "Đúng mật khẩu" --> S_ResetFail --> D_AuditLogin --> End_Success

    %% Luồng liên kết Quên mật khẩu
    Choice -- "Quên mật khẩu" --> A_Forgot
    A_Forgot --> D_CheckMail --> S_SendResetLink --> D_SendResetMail --> A_Reset
    A_Reset --> S_ValReset
    S_ValReset -- "Không hợp lệ" --> A_Forgot
    S_ValReset -- "Hợp lệ" --> S_UpdatePass --> D_SaveNewPass --> A_Login

    classDef startNode fill:#4CAF50,stroke:#2E7D32,stroke-width:2px,color:#fff,font-weight:bold;
    classDef endNode fill:#E53935,stroke:#B71C1C,stroke-width:2px,color:#fff,font-weight:bold;
    classDef decision fill:#FFF9C4,stroke:#FBC02D,stroke-width:2px,color:#333;
```

---

## BIỂU ĐỒ 02 (AD-02): ĐĂNG TẢI TÀI LIỆU HỌC TẬP MỚI (UC02)

### 1. Ý nghĩa nghiệp vụ
Biểu đồ này mô tả quy trình nộp học liệu của giảng viên/người dùng có quyền `ROLE_SUBMITTER`. Quy trình tích hợp các kỹ thuật hiện đại:
- **Tự động lưu tạm (Auto-Save)**: Trình duyệt định kỳ lưu dữ liệu form vào `localStorage` chống mất bài khi mất mạng hoặc reload trang.
- **Quét kiểm tra an toàn tệp (File Threat Scanning)**: Rà soát định dạng MIME, kích thước tối đa (50MB) và chữ ký tệp.
- **Trích xuất thông số tự động**: Sử dụng thư viện `Apache PDFBox` trích xuất số trang, ngôn ngữ để điền sẵn vào siêu dữ liệu (metadata).

### 2. Sơ đồ Hoạt động (Activity Diagram with Swimlanes)

```mermaid
flowchart TD
    subgraph Swim_Sub ["Làn 1: Submitter (Người nộp)"]
        Start(["● Bắt đầu"]):::startNode
        S1["Truy cập trang nộp tài liệu (/documents/new)"]
        S2["Tải lên tệp tài liệu (PDF, Word)"]
        S3["Nhập Tiêu đề, Mô tả, chọn Khoa, Môn học, Thẻ từ khóa"]
        S_Dec{"Chọn hành động?"}:::decision
        S_Draft["Nhấn nút 'Lưu bản nháp' (DRAFT)"]
        S_Preview["Nhấn nút 'Xem trước tài liệu' (Preview)"]
        S_Submit["Nhấn nút 'Nộp bài để kiểm duyệt' (Submit)"]
        S_ClosePreview["Đóng cửa sổ xem trước"]
        End_Doc(["◉ Hoàn thành nộp bài (Trạng thái SUBMITTED)"]):::endNode
        End_Draft(["◉ Đã lưu bản nháp (Trạng thái DRAFT)"]):::endNode
    end

    subgraph Swim_Client ["Làn 2: Trình duyệt & Client Script"]
        C_Auto["Định kỳ 15s tự động lưu Form State vào LocalStorage"]
        C_RenderPreview["Khởi tạo trình xem nhanh PDF Canvas"]
        C_ClearStorage["Xóa cache dữ liệu Auto-Save khỏi LocalStorage"]
    end

    subgraph Swim_Backend ["Làn 3: Hệ thống EduRepo (DocumentController & Service)"]
        B_ScanFile{"Kiểm tra tệp tin (FileThreatScanner)?"}:::decision
        B_ErrFile["Báo lỗi: Dung lượng vượt 50MB hoặc định dạng không hỗ trợ"]
        B_Extract["Gọi Apache PDFBox trích xuất số trang, độ dài văn bản"]
        B_SaveDraftState["Tạo bản ghi Document với status = DRAFT"]
        B_SaveSubmitState["Tạo bản ghi Document với status = SUBMITTED"]
        B_PushNoti["Đẩy thông báo Realtime SSE đến hàng đợi Kiểm duyệt viên"]
    end

    subgraph Swim_Storage ["Làn 4: Hệ thống Lưu trữ & MySQL"]
        ST_WriteFile[("Lưu tệp vật lý vào thư mục /uploads/documents/")]
        ST_InsertDoc[("Ghi bản ghi vào bảng 'documents'")]
        ST_InsertAudit[("Ghi lịch sử vào bảng 'approval_history' (action=SUBMIT)")]
    end

    Start --> S1 --> S2 --> S3
    S3 -.-> C_Auto
    S3 --> S_Dec
    
    %% Nhánh Xem trước
    S_Dec -- "Xem trước" --> S_Preview --> C_RenderPreview --> S_ClosePreview --> S3
    
    %% Nhánh Lưu nháp
    S_Dec -- "Lưu nháp" --> S_Draft --> B_SaveDraftState --> ST_InsertDoc --> End_Draft
    
    %% Nhánh Nộp kiểm duyệt
    S_Dec -- "Nộp kiểm duyệt" --> S_Submit --> B_ScanFile
    B_ScanFile -- "Không hợp lệ / Nhiễm độc" --> B_ErrFile --> S3
    B_ScanFile -- "Hợp lệ" --> ST_WriteFile --> B_Extract
    B_Extract --> B_SaveSubmitState --> ST_InsertDoc --> ST_InsertAudit
    ST_InsertAudit --> B_PushNoti --> C_ClearStorage --> End_Doc

    classDef startNode fill:#4CAF50,stroke:#2E7D32,stroke-width:2px,color:#fff,font-weight:bold;
    classDef endNode fill:#E53935,stroke:#B71C1C,stroke-width:2px,color:#fff,font-weight:bold;
    classDef decision fill:#FFF9C4,stroke:#FBC02D,stroke-width:2px,color:#333;
```

---

## BIỂU ĐỒ 03 (AD-03): TÌM KIẾM & PHÂN LOẠI TÀI LIỆU (UC03)

### 1. Ý nghĩa nghiệp vụ
Biểu đồ này mô tả cơ chế khám phá và tra cứu học liệu số thông minh của EduRepo, cung cấp cho sinh viên và giảng viên hai phương thức tiếp cận tài liệu song song:
1. **Tìm kiếm thông minh (Smart Search)**: Tìm kiếm theo từ khóa kết hợp bộ lọc đa chiều (Khoa, Môn học, Tác giả, Năm học, Định dạng) và sắp xếp linh hoạt (Mới nhất, Lượt tải nhiều nhất, Lượt xem nhiều nhất).
2. **Duyệt theo Cấu trúc danh mục học thuật**: Đi theo cây phân cấp Khoa $\rightarrow$ Bộ môn $\rightarrow$ Môn học hoặc duyệt theo các Bộ sưu tập chuyên đề nổi bật.
3. **Cơ chế gợi ý khi không có kết quả**: Tự động mở rộng từ khóa tương đương khi kết quả rỗng.

### 2. Sơ đồ Hoạt động (Activity Diagram with Swimlanes)

```mermaid
flowchart TD
    subgraph Swim_User ["Làn 1: Người dùng / Sinh viên"]
        Start(["● Bắt đầu"]):::startNode
        U_Nav["Truy cập Thư viện học liệu (/repository)"]
        U_Mode{"Chọn cách tiếp cận?"}:::decision
        
        %% Nhánh Duyệt cây danh mục
        U_Browse["Chọn Khoa / Viện đào tạo trên menu cây"]
        U_SelectSub["Chọn Bộ môn / Chuyên ngành học cụ thể"]
        
        %% Nhánh Tìm kiếm từ khóa
        U_InputKey["Nhập từ khóa tìm kiếm trên thanh Search Bar"]
        U_ApplyFilter["Chọn tiêu chí lọc (Môn học, Năm, Tác giả, Tệp)"]
        U_Sort["Chọn sắp xếp: Mới nhất / Lượt xem / Lượt tải"]
        
        U_ViewResults["Xem danh sách học liệu kết quả (dạng thẻ lưới)"]
        U_ClickDoc["Nhấp chọn 1 tài liệu để xem chi tiết"]
        End_Found(["◉ Chuyển sang xem tài liệu (UC04)"]):::endNode
    end

    subgraph Swim_UI ["Làn 2: Tầng Giao diện & Điều khiển (Controller)"]
        UI_Tree["Hiển thị danh mục phân cấp (Faculty -> Department)"]
        UI_ParseParam["Đóng gói tham số tìm kiếm (keyword, categoryId, sort)"]
        UI_CheckEmpty{"Kết quả tìm kiếm có rỗng không?"}:::decision
        UI_ShowEmpty["Hiển thị thông báo rỗng & Đưa ra gợi ý từ khóa mở rộng"]
        UI_RenderPage["Render danh sách tài liệu phân trang (Pagination 12 items/page)"]
    end

    subgraph Swim_Service ["Làn 3: Nghiệp vụ & CSDL (DocumentService & MySQL)"]
        SV_QueryCat[("Truy vấn cây danh mục từ bảng 'categories'")]
        SV_BuildSpec["Xây dựng JPA Specification truy vấn động"]
        SV_ExecQuery[("SELECT * FROM documents WHERE status='PUBLISHED' AND ...")]
        SV_Count[("Đếm tổng số kết quả phù hợp để phân trang")]
        SV_Suggest[("Truy vấn từ khóa gợi ý liên quan")]
    end

    Start --> U_Nav --> U_Mode
    
    %% Luồng Duyệt danh mục
    U_Mode -- "Duyệt cây danh mục" --> U_Browse --> SV_QueryCat --> UI_Tree --> U_SelectSub
    U_SelectSub --> UI_ParseParam
    
    %% Luồng Tìm kiếm từ khóa
    U_Mode -- "Tìm kiếm từ khóa" --> U_InputKey --> U_ApplyFilter --> U_Sort --> UI_ParseParam
    
    %% Xử lý Backend
    UI_ParseParam --> SV_BuildSpec --> SV_ExecQuery --> SV_Count --> UI_CheckEmpty
    UI_CheckEmpty -- "Có kết quả" --> UI_RenderPage --> U_ViewResults --> U_ClickDoc --> End_Found
    UI_CheckEmpty -- "Không có kết quả" --> SV_Suggest --> UI_ShowEmpty --> U_InputKey

    classDef startNode fill:#4CAF50,stroke:#2E7D32,stroke-width:2px,color:#fff,font-weight:bold;
    classDef endNode fill:#E53935,stroke:#B71C1C,stroke-width:2px,color:#fff,font-weight:bold;
    classDef decision fill:#FFF9C4,stroke:#FBC02D,stroke-width:2px,color:#333;
```

---

## BIỂU ĐỒ 04 (AD-04): XEM TRỰC TUYẾN & TẢI TÀI LIỆU HỌC TẬP (UC04)

### 1. Ý nghĩa nghiệp vụ
Biểu đồ này mô tả trải nghiệm học tập và tương tác chuyên sâu với học liệu:
- **Đọc trực tuyến với trình đọc tích hợp (PDF.js Engine)**: Không cần cài phần mềm ngoài; hỗ trợ zoom, xoay trang, nhảy trang và đánh dấu trang đang đọc.
- **Tải tệp an toàn**: Đếm lượt tải thực tế và lưu vết vào `document_download_history`.
- **Tương tác cộng đồng**: Đánh giá 1-5 sao, viết nhận xét phản biện, thêm vào Bộ sưu tập cá nhân hoặc Báo cáo vi phạm bản quyền.

### 2. Sơ đồ Hoạt động (Activity Diagram with Swimlanes)

```mermaid
flowchart TD
    subgraph Swim_Reader ["Làn 1: Người dùng / Khách"]
        Start(["● Bắt đầu"]):::startNode
        R_Open["Truy cập trang chi tiết tài liệu (/documents/{id})"]
        R_Action{"Chọn hành động tương tác?"}:::decision
        
        %% Nhánh đọc PDF
        R_Read["Đọc PDF: Lật trang, Thu phóng (Zoom), Xoay, Toàn màn hình"]
        R_Bookmark["Đánh dấu trang đang đọc dở (Bookmark)"]
        
        %% Nhánh tải file
        R_Download["Bấm nút 'Tải tài liệu' (Download)"]
        
        %% Nhánh tương tác cộng đồng
        R_AuthCheck{"Đã đăng nhập tài khoản?"}:::decision
        R_RequireLogin["Chuyển hướng đến trang Đăng nhập (UC01)"]
        R_Feedback["Chấm sao đánh giá (1-5★) & Viết nhận xét"]
        R_Collect["Thêm tài liệu vào Bộ sưu tập cá nhân"]
        R_Report["Gửi khiếu nại / Báo cáo tài liệu vi phạm"]
        
        End_View(["◉ Kết thúc phiên đọc"]):::endNode
    end

    subgraph Swim_Viewer ["Làn 2: Trình đọc nhúng (PDF.js Engine & UI)"]
        V_Init["Nạp PDF.js Worker và tải luồng tệp nhị phân"]
        V_RenderPage["Render trang tài liệu lên HTML5 Canvas"]
        V_SaveProgress["Lưu số trang hiện tại vào LocalStorage người dùng"]
        V_Modal["Hiển thị Form đánh giá / Form báo cáo vi phạm"]
    end

    subgraph Swim_Server ["Làn 3: Hệ thống EduRepo (Controllers & Services)"]
        S_CheckAccess{"Tài liệu có ở trạng thái PUBLISHED?"}:::decision
        S_IncrView["Tăng bộ đếm lượt xem (view_count + 1)"]
        S_StreamFile["Chuẩn bị HTTP Header: Content-Disposition, Stream byte"]
        S_SaveFeedback["Tính điểm đánh giá trung bình & lưu bình luận"]
        S_AddCollection["Tạo liên kết trong bảng user_collection_items"]
        S_CreateReport["Ghi nhận báo cáo vào hàng đợi kiểm duyệt (Moderation)"]
    end

    subgraph Swim_DB ["Làn 4: Cơ sở dữ liệu & File Storage"]
        DB_FetchDoc[("Truy vấn thông tin tài liệu & file_path")]
        DB_UpdateStats[("Cập nhật view_count trong bảng 'documents'")]
        DB_LogDownload[("Lưu vào bảng 'document_download_history' & tăng download_count")]
        FS_ReadFile[("Đọc luồng byte từ Local Disk Storage")]
        DB_SaveReview[("Lưu đánh giá vào 'document_feedback'")]
        DB_SaveRep[("Lưu khiếu nại vào 'content_reports'")]
    end

    Start --> R_Open --> DB_FetchDoc --> S_CheckAccess
    S_CheckAccess -- "Không có quyền" --> End_View
    S_CheckAccess -- "Hợp lệ" --> S_IncrView --> DB_UpdateStats --> V_Init --> V_RenderPage --> R_Action
    
    %% Luồng Đọc
    R_Action -- "Đọc trực tuyến" --> R_Read --> R_Bookmark --> V_SaveProgress --> End_View
    
    %% Luồng Tải về
    R_Action -- "Tải tài liệu" --> R_Download --> S_StreamFile --> FS_ReadFile --> DB_LogDownload --> End_View
    
    %% Luồng Tương tác
    R_Action -- "Tương tác / Đánh giá" --> R_AuthCheck
    R_AuthCheck -- "Chưa đăng nhập" --> R_RequireLogin
    R_AuthCheck -- "Đã đăng nhập" --> V_Modal
    
    V_Modal -- "Gửi Đánh giá" --> R_Feedback --> S_SaveFeedback --> DB_SaveReview --> End_View
    V_Modal -- "Lưu bộ sưu tập" --> R_Collect --> S_AddCollection --> End_View
    V_Modal -- "Báo cáo vi phạm" --> R_Report --> S_CreateReport --> DB_SaveRep --> End_View

    classDef startNode fill:#4CAF50,stroke:#2E7D32,stroke-width:2px,color:#fff,font-weight:bold;
    classDef endNode fill:#E53935,stroke:#B71C1C,stroke-width:2px,color:#fff,font-weight:bold;
    classDef decision fill:#FFF9C4,stroke:#FBC02D,stroke-width:2px,color:#333;
```

---

## BIỂU ĐỒ 07 (AD-07): QUẢN LÝ & KIỂM DUYỆT TÀI LIỆU (UC07)

### 1. Ý nghĩa nghiệp vụ
Biểu đồ này mô tả quy trình thẩm định chất lượng học thuật nghiêm ngặt trước khi một tài liệu được công bố rộng rãi trong toàn trường:
- **Hàng đợi kiểm duyệt (Review Queue)**: Phân quyền cho `ROLE_REVIEWER` và `ROLE_ADMIN`, cho phép lọc theo Khoa, Môn học, Thời gian nộp.
- **Thẩm định & Chấm điểm Rubric**: Đánh giá dựa trên 3 tiêu chí học thuật cốt lõi (Tính chính xác kiến thức, Độ hoàn thiện cấu trúc, Tuân thủ bản quyền).
- **Ba quyết định thẩm định**:
  2. `REVISE` (Yêu cầu sửa đổi): Gửi thông báo kèm phản hồi chi tiết tới Submitter để bổ sung nội dung.
  3. `REJECT` (Từ chối): Hủy bài nộp kèm lý do chính thức.
- **Xử lý khiếu nại (Moderation)**: Tiếp nhận các báo cáo vi phạm từ người học và xử lý thu hồi/gỡ tài liệu.

### 2. Sơ đồ Hoạt động (Activity Diagram with Swimlanes)

```mermaid
flowchart TD
    subgraph Swim_Reviewer ["Làn 1: Kiểm duyệt viên / Quản trị viên (Reviewer / Admin)"]
        Start(["● Bắt đầu"]):::startNode
        Rev_Access["Truy cập Hàng đợi kiểm duyệt (/reviews/queue)"]
        Rev_Filter["Lọc hàng đợi theo Khoa / Bộ môn / Ngày nộp"]
        Rev_Pick["Chọn 1 tài liệu để mở màn hình Thẩm định"]
        
        Rev_Inspect["Đọc tài liệu PDF, kiểm tra thông tin tác giả & mô tả"]
        Rev_Rubric["Chấm điểm tiêu chí Rubric (Chính xác, Cấu trúc, Bản quyền)"]
        Rev_Decision{"Quyết định kiểm duyệt?"}:::decision
        
        Rev_Approve["Bấm 'Phê duyệt xuất bản' (Approve)"]
        Rev_RequestRev["Bấm 'Yêu cầu sửa đổi' & Nhập nhận xét góp ý (Revise)"]
        Rev_Reject["Bấm 'Từ chối xuất bản' & Nhập lý do từ chối (Reject)"]
        
        End_Review(["◉ Hoàn thành phiên kiểm duyệt"]):::endNode
    end

    subgraph Swim_ReviewSystem ["Làn 2: Hệ thống EduRepo (ReviewController & Service)"]
        Sys_Lock["Đổi trạng thái tài liệu: REVIEWING (đang xem xét)"]
        Sys_SaveApproval["Ghi nhận lịch sử duyệt vào bảng 'approval_history'"]
        
        %% Nhánh Phê duyệt
        Sys_SetPublish["Cập nhật trạng thái: status = 'PUBLISHED'"]
        Sys_NotiApprove["Đẩy thông báo Realtime SSE chúc mừng tới Submitter"]
        
        %% Nhánh Sửa đổi
        Sys_SetRevise["Cập nhật trạng thái: status = 'REVISION_REQUIRED'"]
        Sys_NotiRevise["Gửi thông báo & Email danh sách yêu cầu cần sửa"]
        
        %% Nhánh Từ chối
        Sys_SetReject["Cập nhật trạng thái: status = 'REJECTED'"]
        Sys_NotiReject["Gửi thông báo từ chối kèm lý do chính thức"]
    end

    subgraph Swim_Database ["Làn 3: Cơ sở dữ liệu MySQL"]
        DB_QueueDocs[("Truy vấn tài liệu status='SUBMITTED'")]
        DB_UpdateDoc[("UPDATE documents SET status=?, updated_at=NOW()")]
        DB_InsertHist[("INSERT INTO approval_history (document_id, reviewer_id, action, notes)")]
        
    end

    subgraph Swim_Submitter ["Làn 4: Tác giả (Submitter)"]
        Sub_GetNoti["Nhận thông báo Realtime qua biểu tượng chuông (SSE)"]
        Sub_CheckFeedback{"Trạng thái bài nộp?"}:::decision
        Sub_Published["Tài liệu đã được công khai trên thư viện toàn trường"]
        Sub_EditResubmit["Chỉnh sửa nội dung tệp/metadata theo góp ý và Nộp lại (UC02)"]
        Sub_Rejected["Nhận thông báo kết quả từ chối"]
    end

    Start --> Rev_Access --> DB_QueueDocs --> Rev_Filter --> Rev_Pick
    Rev_Pick --> Sys_Lock --> DB_UpdateDoc --> Rev_Inspect --> Rev_Rubric --> Rev_Decision
    
    %% Quyết định 1: Phê duyệt
    Rev_Decision -- "Phê duyệt (Approve)" --> Rev_Approve --> Sys_SetPublish --> DB_UpdateDoc
    DB_UpdateDoc --> Sys_SaveApproval --> DB_InsertHist
    Sys_SaveApproval --> Sys_NotiApprove --> Sub_GetNoti
    
    %% Quyết định 2: Yêu cầu sửa đổi
    Rev_Decision -- "Yêu cầu sửa đổi (Revise)" --> Rev_RequestRev --> Sys_SetRevise --> DB_UpdateDoc
    DB_UpdateDoc --> Sys_SaveApproval --> Sys_NotiRevise --> Sub_GetNoti
    
    %% Quyết định 3: Từ chối
    Rev_Decision -- "Từ chối (Reject)" --> Rev_Reject --> Sys_SetReject --> DB_UpdateDoc
    DB_UpdateDoc --> Sys_SaveApproval --> Sys_NotiReject --> Sub_GetNoti
    
    %% Submitter phản hồi
    Sub_GetNoti --> Sub_CheckFeedback
    Sub_CheckFeedback -- "PUBLISHED" --> Sub_Published --> End_Review
    Sub_CheckFeedback -- "REVISION_REQUIRED" --> Sub_EditResubmit --> End_Review
    Sub_CheckFeedback -- "REJECTED" --> Sub_Rejected --> End_Review

    classDef startNode fill:#4CAF50,stroke:#2E7D32,stroke-width:2px,color:#fff,font-weight:bold;
    classDef endNode fill:#E53935,stroke:#B71C1C,stroke-width:2px,color:#fff,font-weight:bold;
    classDef decision fill:#FFF9C4,stroke:#FBC02D,stroke-width:2px,color:#333;
```

---

## 9. HƯỚNG DẪN THUYẾT MINH TRƯỚC HỘI ĐỒNG BẢO VỆ

Khi thuyết trình đồ án hoặc trả lời câu hỏi của Giảng viên phản biện về phần Thiết kế Động (Dynamic Behavioral Modeling), sinh viên có thể tự tin trình bày theo các gợi ý chiến lược sau:

### 1. Tại sao phải có Biểu đồ Hoạt động trong khi đã có Biểu đồ Use Case?
> *"Thưa Thầy/Cô, Biểu đồ Use Case chỉ đóng vai trò là 'Mục lục tổng quan' cho biết hệ thống có những tác nhân nào và chức năng gì ở mức khái quát tĩnh. Trong khi đó, **Biểu đồ Hoạt động (Activity Diagram)** giải thích chi tiết **'Bên trong chức năng đó chạy như thế nào'**: từ thao tác khởi đầu của người dùng, qua tầng lọc bảo mật Spring Security, tới việc kiểm tra điều kiện dữ liệu, xử lý nghiệp vụ tại Service, và kết thúc bằng việc cập nhật trạng thái trong CSDL. Việc phân chia Swimlanes giúp hội đồng thấy rõ ranh giới trách nhiệm giữa Client, Backend Server và các dịch vụ ngoại vi."*

### 2. Điểm đặc sắc nhất trong thiết kế luồng hoạt động của hệ thống là gì?
> *"Hệ thống của nhóm có 3 luồng hoạt động có tính kỹ thuật cao và hiện đại bậc nhất:*
> 1. *Tại **AD-01 (Xác thực)**: Tích hợp phòng thủ brute-force lockout 15 phút sau 5 lần nhập sai và OTP Gmail băm Pepper Hash.*

---
*Tài liệu được biên soạn tự động và đồng bộ trực tiếp với mã nguồn dự án EduRepo Spring Boot 3 & MySQL.*

