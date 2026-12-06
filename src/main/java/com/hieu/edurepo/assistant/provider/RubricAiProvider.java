package com.hieu.edurepo.assistant.provider;

/**
 * Cổng gọi mô hình AI duy nhất một lượt cho chức năng "AI nhận xét sơ bộ theo rubric".
 * Không có vòng lặp agent/tool-calling; trả về JSON thô và số token thực tế để backend kiểm định.
 */
public interface RubricAiProvider {

    record RubricModelResult(
            String rawJson,
            String model,
            Integer inputTokens,
            Integer outputTokens,
            Integer totalTokens,
            int httpStatus,
            long durationMs
    ) {}

    RubricModelResult evaluate(String systemPrompt, String userPayloadJson);
}
