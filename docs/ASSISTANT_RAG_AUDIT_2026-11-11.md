# Báo cáo kiểm tra và sửa chatbot RAG EduRepo

Ngày kiểm tra: 11/11/2026  
Phạm vi: backend Spring Boot, Flyway/MySQL, worker indexing, retrieval, Gemini provider, API bảo mật, widget chatbot và test tự động.

## 1. Kết luận ngắn

Chatbot đã được sửa để hoạt động theo mô hình hỏi–đáp trực tiếp trên toàn bộ kho học liệu, không bắt người dùng chọn tài liệu. Lỗi 404 trên widget đã được xử lý bằng endpoint tuyệt đối `/api/assistant/chat`. Backend không còn trả lời kiến thức chung khi không có bằng chứng; câu hỏi ngoài kho trả `NO_EVIDENCE` và không gọi provider sinh câu trả lời.

Retrieval đã được nâng từ keyword-only lên weighted hybrid retrieval:

- Keyword/lexical weight: `0.45`.
- Semantic/cosine weight: `0.55`.
- Top-K: `8`.
- Minimum score: `0.35`.
- Kết quả được hợp nhất theo chunk ID, loại trùng, giữ nguyên document/index/page/section.
- Khi embedding không cấu hình hoặc lỗi, index và chatbot vẫn chạy bằng keyword và công bố đúng `KEYWORD_FALLBACK`.

Build cuối: **203 test, 0 failure, 0 error, 2 skipped**. Ba test JavaScript cho markdown/citation đều pass. Ứng dụng khởi động thành công với MySQL; Flyway V26 thành công; ba tài liệu thật đã được reindex và xác minh `READY` với chunk/term/page/section trong database.

## 2. Lệnh và kiểm tra đã chạy

Các lệnh chính:

```powershell
.\mvnw.cmd -DskipTests compile
.\mvnw.cmd test -Ddebug=false
node --test src/test/js/assistant-markdown.test.mjs
.\mvnw.cmd spring-boot:run --spring-boot.run.arguments="--app.assistant.embedding-enabled=false --debug=false"
.\tools\uv-local\bin\graphify.exe update .
```

Ngoài ra đã gọi API bằng phiên đăng nhập thật, truy vấn trực tiếp MySQL, POST reindex và theo dõi worker/log ứng dụng.

## 3. Kết quả indexing trên MySQL thật

| Document ID | Tài liệu | Status | Chunk khai báo/lưu | Term | Trang | Chunk có section | Embedding |
|---:|---|---|---:|---:|---|---:|---|
| 34 | Hướng dẫn bảo mật công nghệ ảo hóa hạ tầng máy chủ (NIST SP 800-125) | READY | 82/82 | 30.632 | 1–35 | 82 | FALLBACK |
| 44 | Quản lý và kiểm thử nhật ký kiểm toán hệ thống máy tính (NIST SP 800-92) | READY | 151/151 | 57.567 | 1–72 | 151 | FALLBACK |
| 60 | Hướng dẫn thực hành khung làm việc Scrum 2020 (bản tiếng Việt) | READY | 30/30 | 4.346 | 1–16 | 30 | FALLBACK |

API `/api/assistant/documents/{id}/index-status` trả `READY` cho cả ba tài liệu. Endpoint này gọi kiểm tra generation hiện hành/fingerprint trước khi trả trạng thái, nên kết quả không chỉ dựa vào HTTP 200. Flyway `V26` có `success=1`.

Document 60 ban đầu chuyển `FAILED/EXTRACTION_FAILED`. Log chi tiết cho thấy MySQL dùng collation không phân biệt dấu, vì vậy hai term như `hướng` và `huong` va vào cùng primary key. Sau khi chuẩn hóa term lưu trữ về dạng canonical không dấu, reindex tạo generation mới và tài liệu chuyển sang `READY` với 30 chunk. Generation thất bại cũ được giữ để audit, generation mới được dùng để retrieval.

Một số tài liệu khác được thử có lỗi hợp lệ như `TOO_MANY_PAGES` hoặc `EXTRACTION_FAILED`; worker lưu safe error code và cho phép tạo generation retry thay vì tái sử dụng vĩnh viễn bản `FAILED`.

## 4. Endpoint đã kiểm tra

Kiểm tra trực tiếp trên ứng dụng/MySQL thật:

- `GET /api/assistant/status`: HTTP 200, scope `DOCUMENT_CORPUS`, provider Gemini, retrieval hiện hành `KEYWORD_FALLBACK`.
- `GET /api/assistant/documents/{id}/index-status`: HTTP 200, `READY`, chunk count đúng cho ID 34, 44, 60.
- `POST /api/admin/assistant/documents/{id}/reindex`: tạo job, worker claim và hoàn thành generation mới.
- `POST /api/assistant/chat`: HTTP 200; câu không có term phù hợp trả `NO_EVIDENCE`, `sources=[]`, không gọi Gemini.

Kiểm tra bằng MockMvc/integration test:

- Status và danh sách tài liệu.
- Tạo/list/detail/rename/delete session.
- List/post message.
- Chat toàn kho.
- Feedback.
- Lấy metadata nguồn và file nguồn.
- Authentication, ownership, authorization admin và CSRF.
- Session/document không tồn tại, tài liệu chưa index và fingerprint thay đổi.
- Idempotency `clientMessageId`, rate limit, concurrent request/session lock.
- Provider chưa cấu hình, timeout/error mapping và fallback embedding.

## 5. Bộ câu hỏi và hành vi

Các trường hợp tự động đã chạy gồm:

- Có dấu: `Đa hình là gì?`.
- Không dấu: `da hinh co nhieu cach trien khai`.
- Semantic-only: `Làm sao phối hợp hiệu quả với đồng nghiệp?` tìm được đoạn có “lắng nghe chủ động” dù không trùng từ khóa chính.
- Follow-up: `Khái niệm đó có ví dụ không?` dùng câu trước khi có lịch sử, hoặc trả `CLARIFY` khi thiếu tiền đề.
- Ngoài phạm vi: `Ai là tổng thống Hoa Kỳ?`, chuỗi ngẫu nhiên không có trong kho → `NO_EVIDENCE`.
- Citation không hợp lệ do provider sinh → validation từ chối, không lưu citation giả.
- Prompt/provider tests xác nhận prompt yêu cầu chỉ dùng context, không tiết lộ system prompt/API key và phải có citation.

Việc gọi Gemini thật bằng nội dung các tài liệu hiện có chưa được thực hiện trong đợt này để tránh gửi dữ liệu tài liệu ra dịch vụ ngoài khi chưa có chấp thuận rõ ràng. Semantic/hybrid đã được kiểm bằng embedding provider giả lập có vector xác định; fallback keyword đã được kiểm cả bằng test và MySQL/app thật.

## 6. Citation và nguồn

- Provider chỉ được nhận context có nhãn `[S1]`, `[S2]`, ... và được yêu cầu trả citation tương ứng.
- `CitationValidationService` chỉ chấp nhận số nguồn nằm trong tập chunk đã cấp.
- Nguồn global chat giữ document title, version, page, section và quote.
- URL nguồn dùng dạng `/view/{documentId}#page={page}` thay vì page cố định.
- Widget render nguồn bằng link cùng origin và giữ escaping an toàn.
- Test xác nhận citation source/page/url, citation sai và nội dung markdown độc hại.

## 7. Các lỗi đã phát hiện và cách sửa

### Lỗi 404 trên widget — nghiêm trọng

- Triệu chứng: tại trang `/repository/{id}`, widget gọi `api/assistant/chat`, trình duyệt ghép thành `/repository/api/assistant/chat` và nhận 404.
- Sửa: dùng URL tuyệt đối `/api/assistant/chat` trong `assistant-widget.js`.
- Kết quả: gọi API thật trả HTTP 200.

### Widget vẫn phụ thuộc chọn tài liệu — cao

- Triệu chứng: luồng UI cũ bắt chọn tài liệu/session trước khi hỏi.
- Sửa: bỏ phần chọn tài liệu khỏi popover; composer gọi global corpus chat; gợi ý câu hỏi đổi sang phạm vi kho học liệu.
- Kết quả: giao diện chỉ còn phần hỏi–đáp và nguồn trích dẫn.

### `/api/assistant/chat` trả lời kiến thức chung — cao

- Nguyên nhân: endpoint cũ đi theo general-answer path, không retrieval/citation.
- Sửa: thêm `GlobalChatService`, retrieval trên các generation `READY` hiện hành của tài liệu `PUBLISHED`; không có chunk thì trả `NO_EVIDENCE` trước khi gọi provider.

### Retrieval chỉ keyword — cao

- Sửa: thêm Gemini embedding provider, lưu vector binary trong MySQL, cosine similarity và weighted fusion. Có cấu hình, threshold, Top-K, dedupe và fallback rõ ràng.

### Trùng primary key term tiếng Việt — cao

- Nguyên nhân: MySQL collation accent-insensitive xem term có dấu và bản fold không dấu là cùng giá trị.
- Sửa: index/query dùng một biểu diễn canonical không dấu; vẫn hỗ trợ cả câu hỏi có dấu và không dấu.
- Kết quả: document 60 từ `FAILED` sang `READY`.

### Retry generation thất bại — trung bình

- Nguyên nhân: enqueue có thể tái dùng index `FAILED`, làm retry không tạo job hợp lệ.
- Sửa: generation `FAILED` không được coi là generation có thể tái sử dụng; reindex tạo job mới.

### Status retrieval khai báo không đúng thực tế — trung bình

- Sửa: `/api/assistant/status` và index-status trả `HYBRID` chỉ khi semantic thực sự sẵn sàng; nếu không trả `KEYWORD_FALLBACK`.

### `ReviewServiceImpl` thiếu transition và chưa enqueue sau publish — trung bình

- Sửa transition `START_REVIEW: SUBMITTED/RESUBMITTED → UNDER_REVIEW`.
- Khi tài liệu chuyển sang `PUBLISHED` và assistant bật, service flush tài liệu rồi enqueue index.
- `ReviewServiceTest` gồm 7 test đều pass.

## 8. Kiến trúc hybrid search

Trong lúc indexing:

1. Extractor đọc file trong tiến trình giới hạn tài nguyên.
2. Chunker giữ page/section, chia chunk có overlap và tạo term canonical.
3. Lexical terms được lưu vào `assistant_terms`.
4. Nếu embedding khả dụng, các chunk được gửi theo batch tới model cấu hình và vector chuẩn hóa được lưu ở `assistant_chunk_embeddings` dạng BLOB float32.
5. Nếu embedding lỗi, index vẫn `READY`, `embedding_status=FALLBACK` và có safe error code.

Trong lúc truy vấn:

1. Chuẩn hóa câu hỏi (bao gồm tiếng Việt không dấu), lấy lexical candidates và boost section.
2. Nếu index/model embedding tương thích, tạo query embedding và tính cosine similarity.
3. Hợp nhất theo công thức `0.45 * lexical + 0.55 * semantic`.
4. Bỏ kết quả dưới `0.35`, loại trùng theo chunk ID và lấy tối đa 8 chunk.
5. Context truyền sang generator chỉ gồm các chunk đã chọn; citation được validate lần nữa ở đầu ra.

Migration `V26__assistant_hybrid_retrieval.sql` bổ sung trạng thái/model/error embedding và bảng vector có khóa ngoại theo index/chunk.

## 9. File chính đã sửa/thêm

- `src/main/java/com/hieu/edurepo/assistant/DocumentRetrievalService.java`
- `src/main/java/com/hieu/edurepo/assistant/DocumentChunker.java`
- `src/main/java/com/hieu/edurepo/assistant/AssistantIndexService.java`
- `src/main/java/com/hieu/edurepo/assistant/AssistantIndexWorker.java`
- `src/main/java/com/hieu/edurepo/assistant/AssistantApiController.java`
- `src/main/java/com/hieu/edurepo/assistant/AssistantData.java`
- `src/main/java/com/hieu/edurepo/assistant/AssistantStore.java`
- `src/main/java/com/hieu/edurepo/assistant/GeminiChatProvider.java`
- `src/main/java/com/hieu/edurepo/assistant/GlobalChatService.java`
- `src/main/java/com/hieu/edurepo/assistant/EmbeddingProvider.java`
- `src/main/java/com/hieu/edurepo/assistant/EmbeddingService.java`
- `src/main/java/com/hieu/edurepo/assistant/GeminiEmbeddingProvider.java`
- `src/main/resources/db/migration/V26__assistant_hybrid_retrieval.sql`
- `src/main/resources/templates/fragments/header.html`
- `src/main/resources/static/js/assistant-widget.js`
- `src/main/resources/application.properties`, `.env.example`
- Các test assistant/provider/extractor và `ReviewServiceTest`.

## 10. Kết quả test cuối

```text
Java/Spring: Tests run: 203, Failures: 0, Errors: 0, Skipped: 2
JavaScript:  tests 3, pass 3, fail 0
Flyway MySQL: V26, success=1
Graphify: 3115 nodes, 11323 edges, 128 communities
```

Hai test skipped là acceptance tùy chọn cần môi trường ngoài: Gemini live và MySQL Testcontainers/Docker. Đây không phải test bị vô hiệu hóa để che lỗi; phần MySQL đã được kiểm riêng trên database thật đang chạy.

## 11. Cách chạy và kiểm tra

Chạy test:

```powershell
.\mvnw.cmd test -Ddebug=false
node --test src/test/js/assistant-markdown.test.mjs
```

Chạy an toàn ở keyword fallback (không gửi chunk để tạo embedding):

```powershell
.\mvnw.cmd spring-boot:run --spring-boot.run.arguments="--app.assistant.embedding-enabled=false --debug=false"
```

Chạy hybrid sau khi đã cấu hình `GEMINI_API_KEY` và được phép gửi nội dung chunk tới Gemini:

```powershell
.\mvnw.cmd spring-boot:run
```

Kiểm tra runtime:

1. Đăng nhập.
2. Gọi `GET /api/assistant/status` và xem `retrieval` là `HYBRID` hoặc `KEYWORD_FALLBACK` đúng thực tế.
3. Admin gọi `POST /api/admin/assistant/documents/{id}/reindex` kèm CSRF.
4. Poll `GET /api/assistant/documents/{id}/index-status` tới `READY`.
5. Xác minh `chunks > 0`, sau đó hỏi bằng widget hoặc `POST /api/assistant/chat`.
6. Kiểm tra mỗi source có document/page/section/url và URL mở đúng `/view/{id}#page=N`.

## 12. Phần còn lại và giới hạn xác minh

- Chưa chạy embedding/Gemini live trên tài liệu thật vì đây là hành động gửi nội dung tài liệu tới bên thứ ba; cần chủ sở hữu xác nhận trước.
- Không chạy được browser automation trong môi trường hiện tại; UI được xác minh bằng source/template, API thật và ba test renderer JavaScript. Nên thực hiện một vòng smoke test thủ công trên desktop/mobile sau khi refresh cache.
- Highlight chính xác theo tọa độ trong PDF chưa tồn tại; hiện source mở đúng document và page bằng fragment `#page=N`.
- Một số PDF có giới hạn trang hoặc lỗi extraction vẫn sẽ `FAILED` với safe error code theo thiết kế; cần xử lý từng file nếu muốn index toàn bộ kho.

