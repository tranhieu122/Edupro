# Chatbot học liệu OpenAI

## Luồng runtime

Mọi câu hỏi RAG được hỗ trợ đều qua `DelegatingChatProvider` rồi
`OpenAiChatProvider`. Không có routing hoặc fallback sang Gemini. Câu hỏi
catalog, metadata và FAQ vẫn được trả trực tiếp từ database, không tốn API.

Mã provider Gemini/Google cũ đã được loại bỏ. Runtime dùng OpenAI
`text-embedding-3-small` với 768 chiều. Model và số chiều là một phần của
định danh index; sau khi đổi cấu hình, tài liệu bắt buộc phải reindex.

Đoạn trích nguồn được dịch bằng LibreTranslate tự lưu trữ trên máy. Luồng này
không dùng API key, không gọi OpenAI/Gemini/Google và chỉ chấp nhận endpoint
loopback để nội dung tài liệu không bị gửi ra ngoài.

## Cấu hình

Đặt secret trong `.env` (gitignored) hoặc biến môi trường production:

```properties
ASSISTANT_ENABLED=true
OPENAI_API_KEY=<secret>
OPENAI_MODEL=gpt-5-nano
OPENAI_BASE_URL=https://api.openai.com/v1

ASSISTANT_RETRIEVAL_MODE=HYBRID
ASSISTANT_EMBEDDING_ENABLED=true
OPENAI_EMBEDDING_MODEL=text-embedding-3-small
ASSISTANT_EMBEDDING_DIMENSIONS=768
```

Không commit hoặc log API key. Runtime tối đa một retry, chỉ cho HTTP 5xx
và chỉ khi timeout budget còn đủ.
Không retry lỗi key, request, rate-limit hoặc hết quota.

Rate limit 30 request/phút/người dùng được lưu trong MySQL
`assistant_usage`, nên không mất khi restart và có hiệu lực với nhiều
instance dùng chung database. Giới hạn 5 request đồng thời là theo instance.
Response log chỉ ghi model, số token và thời gian; không ghi prompt/key.
Hệ thống chưa tính chi phí tiền tệ/ngày vì không hard-code bảng giá.

Embedding dùng cùng `OPENAI_API_KEY` và `OPENAI_BASE_URL` với chat. Mỗi
input giới hạn 8.000 ký tự, batch 16 chunk, tối đa 2 request embedding
đồng thời và timeout 10 giây. Lỗi embedding chỉ hạ generation xuống
`KEYWORD_FALLBACK`, không làm hỏng index hay luồng chat.

Không cần Flyway migration vì schema đã lưu model, dimensions và vector
theo từng generation. Để chuyển tài liệu cũ, admin dùng nút/lệnh
reindex từng tài liệu; thao tác này có thể phát sinh chi phí OpenAI.

Khởi động bộ dịch miễn phí một lần bằng:

```powershell
docker compose -f compose.translate.yml up -d
```

Lần đầu Docker tải image và model `en,vi,zh,ja,ko`; các lần sau dùng volume
`edurepo_translate_models`. Giao diện tải trước từng đoạn nguồn sau khi câu trả
lời xuất hiện, cache bản dịch 60 phút và dùng lại khi hover, focus hoặc mở chi tiết.

## An toàn RAG và quyền

- Owner lấy từ `CustomUserPrincipal`; CSRF và Spring Security được giữ nguyên.
- Chỉ context của tài liệu PUBLISHED/phiên bản hiện tại, đã qua access policy, được gửi ra ngoài.
- Backend xác thực citation `[S1]`, `[S2]`; model không được tự tạo URL, trang hoặc source ID.
- Không có bằng chứng thì trả `NO_EVIDENCE`, không biến thành lỗi xác thực.
- Lỗi key, quota, rate limit, timeout/network và 5xx có mã riêng; không trả raw provider body.

## Kiểm thử

Test thường dùng H2, Mockito và HTTP server local, không phát sinh chi phí:

```powershell
.\mvnw.cmd -Dtest=AiRouterServiceTest,DelegatingChatProviderTest,OpenAiChatProviderTest,OpenAiEmbeddingProviderTest,LibreTranslateTranslationProviderTest test
.\mvnw.cmd -Dtest=AssistantIntegrationTest,CatalogSearchFlowTest,AssistantPageControllerTest test
node --test src/test/js/*.test.mjs
```

`OpenAiLiveAcceptanceTest` là opt-in và có thể phát sinh chi phí. Không bật
trong CI hoặc khi chưa xác nhận key/quota:

```powershell
$env:ASSISTANT_LIVE_TEST='true'
.\mvnw.cmd -Dtest=OpenAiLiveAcceptanceTest test
Remove-Item Env:\ASSISTANT_LIVE_TEST
```

Test mock thành công không chứng minh OpenAI thật luôn sẵn sàng.
