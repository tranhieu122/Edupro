package com.hieu.edurepo.assistant;
import com.hieu.edurepo.assistant.AssistantData.ProviderAnswer;
/**
 * Hợp đồng sinh câu trả lời.
 * Production dùng GeminiChatProvider; test dùng provider giả lập,
 * nên test thông thường không phát sinh request hoặc chi phí thật.
 */
public interface ChatGenerationProvider {
    ProviderAnswer generate(String question,String history,String context);
}
