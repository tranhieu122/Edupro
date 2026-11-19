package com.hieu.edurepo.assistant;

/**
 * Abstraction cho nhà cung cấp dịch đoạn trích nguồn tài liệu.
 * Tách biệt hoàn toàn khỏi ChatGenerationProvider (Gemini/OpenAI) của chatbot RAG.
 */
public interface TranslationProvider {

    record TranslationResult(String translatedText, String detectedSourceLanguage, String targetLanguage) {}

    /** Kiểm tra dịch vụ dịch đã được bật và cấu hình hợp lệ hay chưa. */
    boolean configured();

    /**
     * Dịch một đoạn trích ngắn sang ngôn ngữ đích.
     *
     * @param text           nội dung đoạn trích cần dịch
     * @param sourceLanguage mã ngôn ngữ nguồn BCP-47 đã biết (hoặc {@code null} để API tự nhận diện)
     * @param targetLanguage mã ngôn ngữ đích BCP-47 (mặc định {@code "vi"})
     */
    TranslationResult translate(String text, String sourceLanguage, String targetLanguage);
}
