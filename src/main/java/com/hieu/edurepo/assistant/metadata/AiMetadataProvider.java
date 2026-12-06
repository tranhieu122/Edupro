package com.hieu.edurepo.assistant.metadata;

/**
 * Interface trừu tượng cho nhà cung cấp AI sinh metadata có cấu trúc từ các chunk đại diện.
 */
public interface AiMetadataProvider {

    record ProviderResult(
            String rawJson,
            String model,
            Integer inputTokens,
            Integer outputTokens,
            Integer totalTokens,
            long latencyMs,
            double estimatedCostUsd
    ) {
    }

    ProviderResult generateMetadata(String systemPrompt, String userPayloadJson);
}
