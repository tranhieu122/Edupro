# EduRepo chatbot với Ollama cục bộ

## Khởi động trên Windows

1. Cài Ollama và tải model: `ollama pull qwen3.5:4b`.
2. Chạy Ollama (ứng dụng nền hoặc `ollama serve`). Kiểm tra `http://127.0.0.1:11434/api/tags` thấy model.
3. Trong `.env` của EduRepo đặt:

```dotenv
ASSISTANT_PROVIDER=ollama
OLLAMA_BASE_URL=http://127.0.0.1:11434
OLLAMA_MODEL=qwen3.5:4b
ASSISTANT_EMBEDDING_ENABLED=false
ASSISTANT_RETRIEVAL_MODE=KEYWORD
ASSISTANT_WORKFLOW_TIMEOUT_SECONDS=120
```

4. Chạy `run-web.bat`, vào `/assistant` và hỏi một câu có bằng chứng trong tài liệu đã PUBLISHED, lập chỉ mục READY. Kiểm tra `/api/assistant/status` có `provider: ollama`, `chatModel: qwen3.5:4b`, `retrievalMode: KEYWORD_FALLBACK`.

Chế độ này gửi câu hỏi, lịch sử ngắn và các chunk RAG tới Ollama trên máy. Không cần `OPENAI_API_KEY` cho câu hỏi chatbot. RAG từ khóa không dùng embedding hay tính phí API. Những index đã tạo vẫn chứa chunk để tìm kiếm từ khóa. Các chức năng nhận xét theo rubric đang có provider OpenAI riêng; không gọi chúng nếu muốn tránh hoàn toàn API trả phí.

Ollama phải chạy trên cùng máy với Spring Boot vì URL chỉ được phép trỏ tới localhost. Nếu model chạy chậm trên RAM 16 GB, giảm `ASSISTANT_MAX_CONTEXT_TOKENS_BUDGET` hoặc chọn model nhỏ hơn, rồi cập nhật `OLLAMA_MODEL` tương ứng. Khi chưa có Ollama chạy, chatbot trả lỗi kết nối AI; `configured: true` chỉ có nghĩa cấu hình đủ, không phải kiểm tra trạng thái dịch vụ.
