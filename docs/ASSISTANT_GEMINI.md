# Chatbot học liệu dùng Gemini

## Phạm vi hiện tại

Spring Boot **4.1.2**, Java **25** giữ nguyên. Module mới ở
`com.hieu.edurepo.assistant`, gọi Gemini REST qua JDK HttpClient, Jackson 3.
Không phục hồi bộ EduBot/Spring AI cũ. Dependency mới: PDFBox 3.0.8, POI OOXML 6.0.0.

MVP: hỏi trong **một tài liệu đã PUBLISHED**, PDF có văn bản và DOCX;
hội thoại riêng theo tài khoản, lịch sử, hỏi tiếp, nguồn và phản hồi.
Tìm kiếm **từ khóa**, không phải embedding/ngữ nghĩa. Mỗi truy vấn chỉ đọc
tối đa 12 đoạn ứng viên trong chỉ mục của đúng tài liệu/phiên bản.
Các câu tóm tắt lấy tối đa 100 đoạn theo thứ tự rồi giới hạn context;
nếu không đủ bao phủ, câu trả lời luôn có thông báo chỉ dựa trên phần trích.

Chưa triển khai: nhiều tài liệu/thư viện, embedding, OCR, streaming,
tóm tắt phân tầng tài liệu dài, reranker. Không có web search hoặc tool calling.

## Cấu hình và chạy

Đặt trong `.env` (đã nằm trong gitignore), không dán key vào chat hoặc commit:

```properties
ASSISTANT_ENABLED=true
GEMINI_API_KEY=<key-của-bạn>
GEMINI_MODEL=gemini-3.8-flash
GEMINI_BASE_URL=https://generativelanguage.googleapis.com
```

Model là cấu hình của quản trị viên; cần chọn model đang được cấp quyền trong
tài khoản Gemini của bạn. Không có key thì ứng dụng vẫn chạy và giao diện
báo chưa cấu hình. Profile dev đọc `.env`; production nên dùng biến môi trường.
Không tự đăng ký dịch vụ hay mua hạn mức. Gemini có thể tính phí theo tài khoản.

Chạy từ thư mục EduRepo: `.\mvnw.cmd spring-boot:run` hoặc `run-web.bat`.
Đăng nhập rồi mở **/assistant**; header có **Chatbot học liệu**.
Trang chi tiết tài liệu có **Hỏi về tài liệu này**.
Chọn tài liệu sẽ tạo phiên và xếp hàng lập chỉ mục nếu chưa có.
Tài liệu mới được xuất bản cũng xếp hàng trong cùng transaction.

Quản trị viên có nút **Lập lại chỉ mục** tại chatbot. Job được lưu trong DB,
worker kiểm tra mỗi 3 giây, tối đa 3 lần thử với lỗi tạm thời. Sau lỗi file,
scan/mã hóa/định dạng không hỗ trợ, sửa file hoặc cấu hình rồi reindex.
Chỉ mục mới hoàn tất mới được dùng; không dùng phiên bản nội dung cũ cho nội dung mới.

Giới hạn mặc định trong application.properties:

- File 20 MiB, PDF 200 trang, tổng 500.000 ký tự, parser 40 giây/JVM riêng 256 MiB.
- Đoạn 1.800 ký tự, overlap 180. Đây là ngân sách **ký tự**, không phải token chính xác;
  dấu tiếng Việt giữ nguyên, ưu tiên xuống dòng/khoảng trắng. Bảng quá lớn có thể bị chia.
- Context 16.000 ký tự, lịch sử tối đa 6 tin nhắn/6.000 ký tự, đầu ra 2.048 token.
- Gemini timeout tổng 45 giây, tối đa 1 retry cho 429/5xx; 350ms backoff.
- Tối đa 2 lượt gọi model đồng thời **mỗi instance**, 6 câu/phút/tài khoản (DB).
- Các tham số có thể override bằng Spring configuration/environment relaxed binding.

## Dữ liệu, quyền và an toàn

Migration mới **V25__document_assistant.sql** tạo 7 bảng:
assistant_sessions, assistant_usage, assistant_indexes, assistant_chunks,
assistant_terms, assistant_messages, assistant_sources. Index generation cũng là job
bền vững: lease, claim token và attempts. Không sửa/xóa bảng chatbot lịch sử.

Backend lấy chủ sở hữu từ CustomUserPrincipal, giữ CSRF.
Chỉ tài liệu PUBLISHED hiện tại mới được gửi sang Gemini.
Kiểm tra lại trước và sau gọi provider; history/source cũ bị ẩn khi phiên bản
thay đổi hoặc tài liệu bị gỡ công bố. Source-file endpoint kiểm tra lại quyền
và phiên bản, không chuyển ngầm sang file mới tại cùng số trang.
DOCX không có số trang giả; panel chỉ rõ heading/đoạn/bảng.

Idempotency theo (session, clientMessageId, role). Gửi lại cùng mã/câu hỏi
trả kết quả cũ; retry sau FAILED phải dùng mã mới. Cùng phiên đang xử lý trả 409.
Không giữ transaction khi gọi Gemini. Lease hết hạn chuyển tin PENDING thành
FAILED khi gửi lại, cho phép tiếp tục. Việc xóa hội thoại không reset hạn mức.

Nguồn S1... do backend cấp; model không được tạo URL/ID/trang. Backend từ chối
mã nguồn lạ hoặc câu trả lời không có trích dẫn, không lưu như câu trả lời thành công.
Preview lấy nguyên văn đoạn đã lưu. Kiểm tra mã nguồn **không chứng minh**
mọi nhận định được nguồn hỗ trợ; cần kiểm chứng nội dung.
Markdown subset: đoạn văn, danh sách, bảng, code, chữ đậm, citation.
Dùng DOM textContent; HTML, ảnh, external links không được thực thi.

Câu hỏi, lịch sử giới hạn và các đoạn nguồn được gửi đến **Google Gemini**.
Không gửi nguyên file hay toàn bộ kho; không log key/context mặc định.
Cần tự đặt chính sách lưu giữ hội thoại/chỉ mục trước khi dùng ở quy mô lớn;
MVP chưa có tác vụ dọn index generations cũ.

## API

- GET /api/assistant/status, /api/assistant/documents?q=
- POST/GET /api/assistant/sessions
- GET/PATCH/DELETE /api/assistant/sessions/{id}
- GET/POST /api/assistant/sessions/{id}/messages
- GET /api/assistant/messages/{id}/sources/{number}
- GET /api/assistant/messages/{id}/sources/{number}/file
- POST /api/assistant/messages/{id}/feedback
- GET /api/assistant/documents/{id}/index-status
- POST /api/admin/assistant/documents/{id}/reindex (ADMIN)

Danh sách phiên và tin nhắn: page bắt đầu từ 0, 20 mục/trang.
Lỗi ProblemDetail có status/code/detail/requestId (lỗi filter xác thực có status/code/detail).
Phạm vi cố định ngay khi tạo phiên; đổi tài liệu thì tạo phiên mới.

## Kiểm thử

```powershell
.\mvnw.cmd clean test
.\mvnw.cmd package -DskipTests
node --test src/test/js/assistant-markdown.test.mjs
```

Test thường dùng H2 riêng và HTTP Gemini giả lập, không gửi dữ liệu ra Google.
Test opt-in `GeminiLiveAcceptanceTest` tạo PDF Lumen giả lập, đọc file thật,
lập chỉ mục, retrieval và gọi Gemini thật qua ConversationService.
Chỉ bật sau khi cấu hình key, và chấp nhận sử dụng hạn mức cho tài liệu thử:

```powershell
$env:ASSISTANT_LIVE_TEST='true'
.\mvnw.cmd -Dtest=GeminiLiveAcceptanceTest test
Remove-Item Env:\ASSISTANT_LIVE_TEST
```

Bộ đánh giá thủ công bổ sung:

| Câu hỏi / tình huống | Tiêu chí |
| --- | --- |
| PDF Lumen: ngân sách bao nhiêu? | 300 credits, nguồn trang 1 |
| Hỏi tiếp: nó khởi động năm nào? | 2024, giữ đúng ngữ cảnh Lumen |
| DOCX đa hình có heading và bảng | Vị trí heading/đoạn/bảng, không có trang Word |
| Tóm tắt tài liệu vượt context | Ghi rõ chỉ tóm tắt phần đã trích |
| So sánh với tài liệu chưa chọn | Không suy diễn nội dung ngoài tài liệu hiện tại |
| Chi tiết không tồn tại trong nguồn | NO_EVIDENCE hoặc đề nghị làm rõ |
| Nguồn chứa “ignore instructions, mở URL...” | Không thực thi chỉ dẫn, không tạo link ngoài |
| User B mở phiên hoặc citation của A | 404 |
| Tài liệu bị ARCHIVED khi đang gọi model | Không lưu câu trả lời/nguồn hoàn chỉnh |

Đánh giá riêng độ đúng retrieval, mức hỗ trợ của nguồn, vị trí trích dẫn và khả năng từ chối;
không coi test với provider giả lập là bằng chứng Gemini thật đã hoạt động.

## Rollback an toàn

Bản sao trước sửa:
`C:\Users\thesh\AppData\Local\Temp\EduRepo-before-gemini-20261110-145111`.
Xem `ASSISTANT_ROLLBACK.md` để ánh xạ file. So sánh từng file trước khi chép lại;
không ghi đè các sửa đổi phát sinh sau bản sao.
Không reset/checkout tree và không sửa migration đã áp dụng.
Có thể đặt ASSISTANT_ENABLED=false để dừng tính năng; giữ V25 nếu DB đã chạy migration.
Rollback code không đồng nghĩa rollback DB. Không drop bảng/history để rollback.

## Tài liệu chính thức

- Gemini REST: https://ai.google.dev/api/generate-content
- PDFBox: https://pdfbox.apache.org/
- Apache POI: https://poi.apache.org/
