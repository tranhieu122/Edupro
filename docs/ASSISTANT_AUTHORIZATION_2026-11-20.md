# Phân quyền chatbot EduRepo — 20/11/2026

## Phạm vi và quyền cuối cùng

| Vai trò | RAG, hội thoại, nguồn | Tool/dữ liệu riêng | Tool/dữ liệu nghiệp vụ |
| --- | --- | --- | --- |
| USER | RAG chỉ từ tài liệu PUBLISHED và chỉ mục hiện hành; phiên chat và tệp riêng của mình | `get_my_submitter_request_status` | `get_document_metadata` và `search_published_documents` chỉ trên tài liệu PUBLISHED |
| SUBMITTER | Như USER; chưa bật RAG nội dung bản nháp | `list_my_documents`, `get_my_document_review_status` chỉ với tài liệu mình sở hữu; metadata bản nháp của mình | Trạng thái và nhận xét duyệt được phép trả cho người nộp |
| REVIEWER | RAG công khai như USER; nguồn công khai như USER | Không đọc chat/tệp riêng của người khác | `list_assigned_review_documents`, `get_assigned_review_document`, metadata chỉ trong hàng chờ SUBMITTED, RESUBMITTED, UNDER_REVIEW, APPROVED theo quy trình `/reviews/**` hiện có |
| ADMIN | RAG công khai như USER; không tự mở toàn bộ tệp riêng | Chỉ xem tài liệu của mình nếu mình là người nộp | Tool hàng chờ, `get_admin_index_summary`, `list_pending_submitter_requests`; nút lập lại chỉ mục cần xem trước và xác nhận một lần |

Quyền của tài khoản nhiều vai trò được hợp lại. Điều kiện sở hữu và trạng thái hàng chờ vẫn áp dụng trên từng tài liệu. Tool đọc lại vai trò từ database lúc thực thi và ngay trước khi trả kết quả. API chat lấy ID tài khoản từ `CustomUserPrincipal`; tham số `ownerId`, `userId`, `role`, `reviewerId` do mô hình tạo bị từ chối.

## Điểm thiếu kiểm tra đã xác nhận

| Đường truy cập | Trước sửa | Sau sửa |
| --- | --- | --- |
| `get_document_metadata(documentId)` | REVIEWER hoặc ADMIN xem được mọi tài liệu chưa PUBLISHED theo ID | Chỉ tài liệu công khai, tài liệu của SUBMITTER/ADMIN là chủ sở hữu, hoặc bản ghi thuộc hàng chờ hiện hành |
| `get_my_document_review_status(documentId)` và trả lời nghiệp vụ trực tiếp | REVIEWER/ADMIN có thể hỏi trạng thái của tài liệu chưa công bố bất kỳ | Chỉ chủ sở hữu có quyền SUBMITTER/ADMIN; không trả tiêu đề khi ID ngoài quyền |
| Danh sách tool gửi OpenAI | Cùng bốn tool cho mọi tài khoản | Chỉ gửi định nghĩa tool hợp vai trò mới nhất; backend kiểm tra lại khi thực thi |
| Trạng thái tài khoản đổi giữa lúc chạy tool | Chỉ kiểm tra ở đầu tool | Kiểm tra lại vai trò và quyền theo `documentId` trước khi xuất JSON |
| Lập lại chỉ mục từ chatbot | Chưa có bước xác nhận trong chatbot | Xem trước phạm vi và số lượng, xác nhận từ UI, token dùng một lần 5 phút, kiểm tra lại vai trò và ghi audit |

Trước khi sửa, `AssistantAccessPolicy` và `ConversationService` đã chặn RAG/trích dẫn công khai ngoài PUBLISHED, kiểm tra phiên chat theo chủ sở hữu và kiểm tra lại chỉ mục khi mở nguồn. Các kiểm tra này được giữ nguyên.

## File sửa

- `AssistantDataAuthorization.java`: chính sách vai trò, sở hữu và hàng chờ theo bản ghi.
- `AssistantToolRegistry.java`: lọc định nghĩa tool, kiểm tra trước/sau thực thi, tool đọc có giới hạn 5 bản ghi, sửa rò metadata và trạng thái duyệt.
- `GlobalChatService.java`: trả lời câu hỏi vận hành từ database khi không có bằng chứng RAG công khai.
- `AssistantReindexConfirmationController.java`, `AuditAction.java`, `AssistantExceptionHandler.java`: xác nhận lập chỉ mục một lần, kiểm tra quyền Admin hiện hành, audit và lỗi JSON.
- `AssistantPageController.java`, `templates/assistant/workspace.html`, `static/js/assistant.js`: gợi ý theo vai trò và xác nhận lập chỉ mục.
- `DocumentRepository.java`, `SubmitterRequestRepository.java`: truy vấn danh sách có giới hạn.
- `OpenAiChatProvider.java`: gửi danh sách tool theo tài khoản; không gửi mảng tool rỗng.
- `AssistantIntegrationTest.java`, `AssistantRoleAuthorizationTest.java`, `AssistantReindexConfirmationControllerTest.java`, `AssistantToolAndBudgetTest.java`: kiểm tra quyền, đổi vai trò, thay đổi trạng thái tài liệu và xác nhận một lần.

## Xác minh

| Tình huống | Kết quả | Mức xác minh |
| --- | --- | --- |
| USER hỏi PUBLISHED; nguồn gắn với phiên và chỉ mục hiện hành | Cho phép | Spring Boot + MockMvc/H2 |
| USER đoán ID bản nháp, giả mạo `role`/`userId`, gọi tool reviewer/admin | Chặn, không trả tiêu đề | Unit test |
| SUBMITTER xem tài liệu của mình; người khác bị chặn | Chính sách chủ sở hữu được kiểm tra | Unit test + kiểm tra mã nguồn |
| REVIEWER xem hàng chờ, bản nháp/đã rút khỏi hàng chờ bị chặn | Đúng phạm vi quy trình hiện có | Unit test |
| ADMIN xem trạng thái index, đề xuất lập lại; USER gọi API Admin | ADMIN được phép, USER nhận 403 | MockMvc/H2 |
| Vai trò bị thu hồi trước khi xác nhận; token xác nhận dùng lại | Chặn | Unit test |
| Nguồn cũ khi tài liệu đổi trạng thái/chỉ mục | Chặn bởi kiểm tra sẵn có | Spring Boot + MockMvc/H2 |
| Giao diện lịch sử chat sau điều hướng | 12/12 bài kiểm tra Node qua | Automated JS |

Tổng cộng 37 bài kiểm tra Java liên quan qua, 12 bài kiểm tra JS qua. Chưa chạy luồng đăng nhập và chatbot trên MySQL/trình duyệt thật trong lượt này; kết quả runtime nêu trên là H2/MockMvc. Chưa gọi OpenAI thật.

## Giới hạn nghiệp vụ hiện có

- Không có bảng phân công reviewer riêng. Quyền reviewer của chatbot đi theo hàng chờ chung mà `/reviews/**` đang dùng, không suy rộng sang DRAFT, REVISION_REQUIRED, REJECTED hay ARCHIVED.
- Chưa lập chỉ mục RAG riêng cho bản nháp của SUBMITTER hoặc tài liệu hàng chờ REVIEWER. Tool reviewer chỉ trả metadata/tóm tắt lưu sẵn và liên kết đến trang duyệt. Chatbot chưa thể trích dẫn đoạn nội dung của tài liệu chưa công bố; luồng RAG toàn kho vẫn chỉ chứa PUBLISHED.
- Token xác nhận lập chỉ mục lưu trong bộ nhớ của một tiến trình ứng dụng và hết hạn sau 5 phút. Nếu triển khai nhiều instance, cần chuyển token sang kho lưu trữ dùng chung trước khi dùng luồng này qua bộ cân bằng tải.
- Chưa thay đổi chất lượng câu trả lời, logic nguồn PDF hoặc quyền tệp riêng để tạo quyền truy cập rộng hơn.
