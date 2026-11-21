# Chatbot học liệu OpenAI, Hybrid 70/30 và MCP chỉ đọc

## 1. Kiến trúc và luồng runtime

- **Provider AI duy nhất là OpenAI** (dùng thống nhất cho chat và embedding):
  - Sinh câu trả lời RAG: `DelegatingChatProvider` → `OpenAiChatProvider` (mặc định `gpt-5-nano`).
  - Tạo vector embedding cho chunk và câu hỏi: `EmbeddingService` → `OpenAiEmbeddingProvider` (mặc định `text-embedding-3-small`, 768 chiều).
  - Nhận xét theo rubric cho Admin/Reviewer (`AdminRubricReviewService`, `ReviewAssistService`): dùng `OpenAiRubricAiProvider` độc lập với `DelegatingChatProvider`, chia sẻ cùng `OPENAI_API_KEY`, `OPENAI_MODEL`, `OPENAI_BASE_URL`, `ASSISTANT_ENABLED`, `timeoutSeconds`, `maxConcurrent`, `maxOutputTokens` và có thêm các thông số tùy chọn `app.assistant.rubric-*`.
  - Dịch đoạn trích nguồn: dùng LibreTranslate tự lưu trữ loopback (`compose.translate.yml`), không gọi OpenAI.
- **Tách rõ luồng nghiệp vụ và luồng RAG**:
  - Câu hỏi tra cứu nghiệp vụ rõ ràng (tìm tài liệu đã xuất bản, metadata tài liệu, tài liệu tôi gửi / trạng thái duyệt của tôi, hàng chờ kiểm duyệt, thống kê chỉ mục Admin) được xử lý từ dữ liệu MySQL qua **MCP chỉ đọc** (khi bật `ASSISTANT_MCP_ENABLED=true`) hoặc trực tiếp qua các service nội bộ (khi tắt MCP) mà **không cần gọi OpenAI**.
  - Câu hỏi RAG toàn kho, hỏi trong 1 tài liệu, hoặc hỏi trên tệp riêng (`/assistant` và widget trang tài liệu) vẫn đi qua pipeline retrieval + `OpenAiChatProvider` + `CitationValidationService`.

## 2. Cấu hình môi trường

Đặt biến trong `.env` (gitignored, mã hóa UTF-8 không BOM cho `run-web.bat`) hoặc biến môi trường hệ điều hành ở `prod`:

```properties
ASSISTANT_ENABLED=true
OPENAI_API_KEY=<secret>
OPENAI_MODEL=gpt-5-nano
OPENAI_BASE_URL=https://api.openai.com/v1

ASSISTANT_RETRIEVAL_MODE=HYBRID
ASSISTANT_EMBEDDING_ENABLED=true
OPENAI_EMBEDDING_MODEL=text-embedding-3-small
ASSISTANT_EMBEDDING_DIMENSIONS=768
ASSISTANT_SEMANTIC_WEIGHT=0.70
ASSISTANT_KEYWORD_WEIGHT=0.30

# Tích hợp MCP chỉ đọc
ASSISTANT_MCP_ENABLED=true
ASSISTANT_MCP_EMBEDDED_SERVER_ENABLED=true
ASSISTANT_MCP_PORT=0
ASSISTANT_MCP_TIMEOUT_SECONDS=8
# Khi tách MCP server sang tiến trình riêng:
# ASSISTANT_MCP_EMBEDDED_SERVER_ENABLED=false
# ASSISTANT_MCP_SERVER_URL=http://127.0.0.1:8091/mcp
# ASSISTANT_MCP_SHARED_SECRET=<shared-hmac-secret>
```

- Không commit hoặc log `OPENAI_API_KEY` hay `ASSISTANT_MCP_SHARED_SECRET`.
- Lỗi thiếu key, xác thực (401/403), hết quota, vượt rate limit (429), timeout hoặc 5xx được ánh xạ thành thông báo tiếng Việt an toàn; không trả nguyên văn phản hồi lỗi từ OpenAI ra giao diện.
- Rate limit 30 request/phút/người dùng lưu tại bảng MySQL `assistant_usage`; tối đa 5 request đồng thời trên mỗi instance.

## 3. Hybrid Search 70% ngữ nghĩa / 30% từ khóa và tương thích vector

- **Trọng số mặc định**: `semanticWeight = 0.70`, `keywordWeight = 0.30` (có thể ghi đè qua `ASSISTANT_SEMANTIC_WEIGHT`, `ASSISTANT_KEYWORD_WEIGHT`).
- **Thứ tự tính điểm thực tế (`DocumentRetrievalService`)**:
  1. Tìm nhánh từ khóa qua `assistant_terms` → chuẩn hóa `lexicalScore ∈ [0, 1]`.
  2. Nếu tài liệu có vector **tương thích** và tạo được vector câu hỏi → tính cosine similarity `semanticScore ∈ [0, 1]`.
  3. Trộn nhánh (`combineRetrievalScores`):
     - Có cả 2 nhánh: `retrievalScore = (0.30 * lexicalScore + 0.70 * semanticScore) / (0.30 + 0.70) = 0.70 * semanticScore + 0.30 * lexicalScore`.
     - Chỉ có 1 nhánh: `retrievalScore` giữ nguyên điểm của nhánh có mặt.
  4. Rerank (`calculateFinalScore` + `explanationBonus`):
     - `finalScore = 0.40 * retrievalScore + 0.30 * titleScore + 0.20 * contentScore + 0.10 * metadataScore + explanationBonus` (`explanationBonus ∈ {0.0, 0.10, 0.18}` cho câu hỏi định nghĩa/giải thích).
  5. Loại chunk mục lục, áp ngưỡng tối thiểu (`finalScore >= 0.35` hoặc khớp tiêu đề mạnh `titleScore >= 0.80` hoặc khớp ngữ nghĩa mạnh `semanticScore >= 0.55`), sắp xếp giảm dần theo `finalScore`, giới hạn `topK` rồi đóng gói tối đa `maxChunksPerAnswer` (5) chunk thành `[S1]..[Sn]`.
- **Tương thích vector theo provider + model + số chiều**:
  - Generation hiện hành gắn định danh `hybrid-v4-pdfbox-openai-emb-<sha256("openai:"+model+":"+dims)>`.
  - Hai vector cùng 768 chiều nhưng khác provider/model hoặc thiếu nguồn gốc xác thực **không được dùng cho semantic**; tài liệu vẫn tra cứu được bằng `KEYWORD_FALLBACK` và được gắn cờ cần reindex (`EMBEDDING_REINDEX_REQUIRED` / `staleOrUnindexed`).
- **Phân biệt 3 trạng thái độc lập**:
  1. Cấu hình hệ thống (`configuredRetrievalMode = HYBRID`).
  2. Trạng thái vector của tài liệu (`indexStatus = READY` vẫn có thể đi kèm `retrieval = KEYWORD_FALLBACK` nếu vector cũ/thiếu).
  3. Chế độ truy xuất thực tế của từng lượt hỏi (`retrievalMode` trong response & log chỉ là `HYBRID` khi lượt hỏi đó thực sự dùng nhánh vector tương thích).

## 4. Quy trình Admin reindex an toàn (thử 1 tài liệu trước)

Không tự động reindex hàng loạt khi chưa xác nhận key, quota và kết quả trên 1 tài liệu mẫu:

1. Chọn **1 tài liệu đã xuất bản** (`docId`), kiểm tra trạng thái hiện tại:
   - `GET /api/assistant/documents/{docId}/index-status` (kiểm tra `status`, `code`, `retrieval`, `chunks`).
2. Kích hoạt reindex riêng tài liệu đó (hoặc dùng nút Reindex của Admin trên giao diện):
   - `POST /api/admin/assistant/documents/{docId}/reindex`
3. Chờ worker hoàn tất và kiểm tra:
   - Log ứng dụng có dòng `Assistant index completed: ... validVectors=<N> chunks=<M> embeddingStatus=READY embeddingModel=text-embedding-3-small`.
   - Gọi lại `GET /api/assistant/documents/{docId}/index-status` xác nhận `status = READY`, `retrieval = HYBRID`, `code = null`, `chunks > 0` (và `GET /api/assistant/status` tăng `compatibleHybridDocuments`).
4. Kiểm thử 1 câu hỏi ngữ nghĩa trong tài liệu đó, xác nhận `retrievalMode = HYBRID` trong response/log.
5. Chỉ sau khi 1 tài liệu mẫu đạt yêu cầu và đã kiểm soát hạn mức OpenAI, mới cân nhắc chạy reindex hàng loạt cho các tài liệu cũ/lỗi qua `POST /api/admin/assistant/reindex/stale` (hoặc toàn bộ qua `POST /api/admin/assistant/reindex/all`).

## 5. Tích hợp MCP chỉ đọc

- **Giao thức & kiến trúc**: Spring Boot đóng vai trò MCP Client (`EduRepoMcpClient`) gọi MCP Server (`EduRepoMcpServer`, nhúng loopback `http://127.0.0.1:<port>/mcp` hoặc tách tiến trình) qua giao thức **MCP Streamable HTTP JSON-RPC 2.0** (`protocolVersion: 2025-03-26`: `initialize` → `notifications/initialized` → `tools/list` → `tools/call`).
- **Xác thực & phân quyền**:
  - Danh tính người dùng được server lấy từ `CustomUserPrincipal` của phiên Spring Security và ký bằng HMAC-SHA256 (`X-EduRepo-Mcp-Auth`); MCP Server từ chối mọi tham số giả mạo `ownerId`, `userId`, `role`, `actorId`, `reviewerId`.
  - Kiểm tra quyền theo vai trò và quyền truy cập từng tài liệu thực hiện trên DB qua `AssistantDataAuthorization` trước và sau khi chạy công cụ.
- **6 công cụ chỉ đọc (read-only)**:
  1. `search_published_documents` (`keyword`, `department`, `page`, `limit`)
  2. `get_document_metadata` (`documentId`, `titleKeyword`)
  3. `list_my_documents` (`status`, `page`, `limit`) — Submitter/Admin
  4. `get_my_document_review_status` (`documentId`, `titleKeyword`, `limit`) — Submitter/Admin
  5. `list_assigned_review_documents` (`page`, `limit`) — Reviewer/Admin
  6. `get_admin_index_summary` — chỉ Admin
- **Độc lập với RAG**: Khi `ASSISTANT_MCP_ENABLED=false`, chatbot vận hành theo luồng trực tiếp trước khi tích hợp MCP. Khi MCP đang bật nhưng server MCP lỗi/không phản hồi, hệ thống trả thông báo lỗi rõ ràng cho yêu cầu cần MCP (không suy đoán số liệu) trong khi các câu hỏi RAG trên kho/tài liệu vẫn hoạt động bình thường.

## 6. Kiểm thử tự động

Test chạy offline bằng H2, Mockito, MockMvc và loopback HTTP server (không gọi OpenAI thật):

```powershell
.\mvnw.cmd -Dtest=HybridCompatibilityAndWeightsTest,AssistantMcpIntegrationTest,RetrievalScoringTest,DelegatingChatProviderTest,OpenAiChatProviderTest,OpenAiEmbeddingProviderTest test
node --test src/test/js/*.test.mjs
```

`OpenAiLiveAcceptanceTest` chỉ chạy khi đặt tường minh `$env:ASSISTANT_LIVE_TEST='true'` (có thể phát sinh chi phí OpenAI).
