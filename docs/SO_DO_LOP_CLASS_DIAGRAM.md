# SƠ ĐỒ LỚP (UML CLASS DIAGRAM) – HỆ THỐNG EDUREPO
## (Bản tiếng Việt rút gọn - Chỉ giữ các ý chính theo thiết kế 5 phân hệ)

Tài liệu thiết kế sơ đồ lớp cô đọng cho Hệ thống Quản lý và Khai thác Kho Học liệu Số **EduRepo**, được tinh giản giữ lại các thuộc tính và phương thức cốt lõi nhất nhằm phục vụ báo cáo bài tập lớn và đồ án.

> 💡 **File thiết kế Draw.io:** Đã cập nhật 100% tiếng Việt, chia 2 trang rõ ràng:
> - **Trang 1:** Sơ đồ lớp chính (Thuần Việt & Rút gọn) - Đúng theo mẫu kiến trúc 5 phân hệ.
> - **Trang 2:** Sơ đồ thực thể dữ liệu (Data Entities - Rút gọn).
> 
> 👉 Xem và mở trực tiếp tại: **[SO_DO_LOP_CLASS_DIAGRAM.drawio](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/docs/SO_DO_LOP_CLASS_DIAGRAM.drawio)**  
> *(Bản sao lưu: [docs/use-cases/SO_DO_LOP_CLASS_DIAGRAM.drawio](file:///c:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/docs/use-cases/SO_DO_LOP_CLASS_DIAGRAM.drawio))*

---

## 1. Sơ đồ lớp Mermaid (Tiếng Việt & Rút gọn ý chính)

```mermaid
classDiagram
    direction LR

    %% Cột 1: Quản lý Người dùng & Phân quyền
    class NguoiDung["Người dùng (User)"] {
        -id: Long
        -tenDangNhap: String
        -email: String
        -trangThai: TrangThai
        +kiemTraQuyen(): boolean
    }
    class VaiTro["Vai trò (Role)"] {
        -id: Long
        -tenVaiTro: String
        <<ADMIN, KIEM_DUYET, DANG_TAI, NGUOI_DUNG>>
    }

    %% Cột 2: Quản lý Học liệu & Phê duyệt
    class TaiLieu["Tài liệu (Document)"] {
        -id: Long
        -tieuDe: String
        -trangThai: TrangThaiDuyet
        -chuSoHuu: NguoiDung
        -danhMuc: DanhMuc
        +xuatBan(): void
    }
    class PhienBanTaiLieu["Phiên bản tài liệu (DocumentVersion)"] {
        -id: Long
        -soPhienBan: int
        -duongDanTep: String
        -maKiemTraSHA256: String
    }
    class LichSuDuyet["Lịch sử duyệt (ReviewHistory)"] {
        -id: Long
        -hanhDong: HanhDongDuyet
        -yKienNhanXet: String
        -nguoiKiemDuyet: NguoiDung
    }
    class DanhMuc["Danh mục (Category)"] {
        -id: Long
        -tenDanhMuc: String
        -khoaVien: String
    }

    %% Cột 3: Trợ lý AI & Truy xuất Ngữ nghĩa
    class DichVuTroLy["Dịch vụ Trợ lý AI (AssistantService)"] {
        +taoPhienChat(idTaiLieu)
        +datCauHoi(cauHoi)
        +xayDungNguCanh(idTaiLieu)
    }
    class DichVuTimKiem["Dịch vụ Tìm kiếm (RetrievalService)"] {
        +timKiemLaiHybrid()
        +layDoanTrichTopK()
        +locBangChungLienQuan()
    }
    class DoanTrichHocLieu["Đoạn trích học liệu (DocumentChunk)"] {
        -id: String
        -noiDungTrich: String
        -soTrang: int
        -vectorNhung: Vector
    }

    %% Cột 4: Mô hình LLM & Kiểm định Trích dẫn
    class KetNoiOpenAI["Kết nối OpenAI (OpenAIClient)"] {
        -moHinh: String
        -apiKey: String
        +sinhCauTraLoi(prompt): String
    }
    class KiemDinhTrichDan["Kiểm định trích dẫn (CitationValidator)"] {
        +kiemDinhCoSo(traLoi, nguon)
        +xacThucDoiChieu()
        +tuChoiNeuKhongCoNguon()
    }
    class PhanHoiChat["Phản hồi Chat (ChatResponse)"] {
        -cauTraLoi: String
        -coTrangChungMinh: boolean
        -doTinCay: double
        -danhSachTrichDan: List
    }
    class TrichDan["Trích dẫn nguồn (Citation)"] {
        -idTaiLieu: Long
        -soTrang: int
        -maDoan: String
        -doanTrichDan: String
    }

    %% Cột 5: Quản trị viên & Phiên hội thoại
    class QuanTriKiemDuyet["Quản trị & Kiểm duyệt (Admin / Reviewer)"] {
        +pheDuyetTaiLieu(id): void
        +tuChoiTaiLieu(id, lyDo): void
        +quanLyNguoiDung(): void
    }
    class PhienHoiThoai["Phiên hội thoại (ChatSession)"] {
        -id: String
        -idTaiLieu: Long
        -idNguoiDung: Long
    }
    class TinNhanChat["Tin nhắn Chat (ChatMessage)"] {
        -id: Long
        -cauHoi: String
        -cauTraLoi: String
        -thoiGianTao: DateTime
    }

    %% Các mối quan hệ (Bằng tiếng Việt)
    NguoiDung --> VaiTro : có vai trò
    NguoiDung --> TaiLieu : sở hữu
    TaiLieu --> PhienBanTaiLieu : có phiên bản
    PhienBanTaiLieu --> LichSuDuyet : được duyệt bởi
    LichSuDuyet --> DanhMuc : phân loại

    DichVuTroLy --> TaiLieu : tham chiếu
    DichVuTroLy --> DichVuTimKiem : sử dụng
    DichVuTimKiem --> DoanTrichHocLieu : truy xuất đoạn

    DichVuTroLy --> KetNoiOpenAI : gọi mô hình
    KetNoiOpenAI --> KiemDinhTrichDan : trả kết quả
    KiemDinhTrichDan --> PhanHoiChat : kiểm định
    PhanHoiChat --> TrichDan : chứa trích dẫn

    DichVuTroLy --> PhienHoiThoai : quản lý phiên
    QuanTriKiemDuyet --> TaiLieu : xét duyệt
    PhienHoiThoai --> TinNhanChat : chứa tin nhắn
```

---

## 2. Bảng tóm lược các ý chính của từng phân hệ

| Phân hệ (Cột màu) | Lớp đại diện | Ý chính (Thuộc tính & Hành vi cốt lõi) |
|---|---|---|
| **1. Người dùng & Quyền** *(Xanh dương)* | `Người dùng (User)`<br>`Vai trò (Role)` | • Lưu thông tin tài khoản: mã số, tên đăng nhập, email, trạng thái.<br>• Phân cấp 4 quyền: Admin, Kiểm duyệt, Đăng tải, Người dùng. |
| **2. Học liệu & Phê duyệt** *(Xanh lá)* | `Tài liệu (Document)`<br>`Phiên bản (DocumentVersion)`<br>`Lịch sử duyệt (ReviewHistory)`<br>`Danh mục (Category)` | • Quản lý tiêu đề, trạng thái xuất bản và chủ sở hữu.<br>• Lưu đường dẫn tệp thực tế và mã băm kiểm tra (SHA-256).<br>• Ghi lại quyết định phê duyệt/từ chối kèm phản hồi của kiểm duyệt viên.<br>• Phân loại tài liệu theo khoa viện, ngành học. |
| **3. Trợ lý AI & Truy xuất** *(Vàng)* | `Dịch vụ Trợ lý AI (AssistantService)`<br>`Dịch vụ Tìm kiếm (RetrievalService)`<br>`Đoạn trích (DocumentChunk)` | • Điều phối toàn bộ luồng hỏi đáp RAG trên học liệu.<br>• Tìm kiếm kết hợp (Hybrid Search) lấy Top-K đoạn trích phù hợp.<br>• Cắt nhỏ tài liệu thành từng đoạn, lưu số trang và vector nhúng. |
| **4. Mô hình AI & Kiểm định** *(Đỏ/Hồng)* | `Kết nối OpenAI (OpenAIClient)`<br>`Kiểm định (CitationValidator)`<br>`Phản hồi (ChatResponse)`<br>`Trích dẫn (Citation)` | • Gửi truy vấn và prompt ngữ cảnh đến mô hình AI (OpenAI/Gemini).<br>• Kiểm định câu trả lời có bằng chứng từ tài liệu không; từ chối bịa đặt.<br>• Đóng gói câu trả lời kèm độ tin cậy và danh sách trích dẫn (số trang, đoạn văn). |
| **5. Quản trị & Phiên chat** *(Tím)* | `Kiểm duyệt (Admin/Reviewer)`<br>`Phiên hội thoại (ChatSession)`<br>`Tin nhắn (ChatMessage)` | • Kiểm duyệt viên thao tác duyệt hoặc từ chối tài liệu.<br>• Quản lý từng phiên hội thoại giữa người dùng và tài liệu cụ thể.<br>• Lưu trữ lịch sử câu hỏi - đáp theo thời gian thực. |
