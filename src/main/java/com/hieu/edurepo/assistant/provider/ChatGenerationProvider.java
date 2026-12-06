package com.hieu.edurepo.assistant.provider;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
/**
 * Hợp đồng sinh câu trả lời.
 * Production dùng OpenAI qua DelegatingChatProvider; test dùng provider giả lập,
 * nên test thông thường không phát sinh request hoặc chi phí thật.
 */
public interface ChatGenerationProvider {
    /** Optional tool-free recovery operation; implementations without it fail closed. */
    default String rewriteQuery(String question) {
        return "{\"decision\":\"STOP\",\"rewrittenQuery\":null,\"clarificationQuestion\":null}";
    }
    ProviderAnswer generate(String question,String history,String context);

    default ProviderAnswer generate(String question,String history,String context,Long ownerId) {
        return generate(question,history,context);
    }

    /**
     * Sinh câu trả lời có hỗ trợ truyền phát token theo thời gian thực (SSE).
     * Các provider giả lập mặc định dùng lại {@link #generate} rồi đẩy 1 delta duy nhất khi thành công.
     */
    default ProviderAnswer generateStreaming(String question, String history, String context, Long ownerId,
                                             java.util.function.Consumer<String> deltaConsumer,
                                             java.util.function.BooleanSupplier cancelled) {
        if (cancelled != null && cancelled.getAsBoolean()) {
            throw new com.hieu.edurepo.assistant.model.AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
        }
        ProviderAnswer answer = ownerId != null
                ? generate(question, history, context, ownerId)
                : generate(question, history, context);
        if (deltaConsumer != null && answer != null && "ANSWER".equals(answer.status())
                && answer.answer() != null && !answer.answer().isEmpty()
                && (cancelled == null || !cancelled.getAsBoolean())) {
            deltaConsumer.accept(answer.answer());
        }
        return answer;
    }
}
