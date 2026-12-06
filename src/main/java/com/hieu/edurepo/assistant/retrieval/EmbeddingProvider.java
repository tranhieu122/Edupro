package com.hieu.edurepo.assistant.retrieval;

import java.util.List;

/** Adapter embedding tách khỏi retrieval để có thể kiểm thử và fallback an toàn. */
public interface EmbeddingProvider {
    record Input(String title, String text) {}
    boolean configured();
    List<float[]> embedDocuments(List<Input> inputs);
    float[] embedQuery(String query);

    /** Logical provider identifier ("LOCAL" or "OPENAI"). */
    default String providerType() { return "CUSTOM"; }
    /** Embedding model identifier (used to prevent mixing vectors across models). */
    default String modelId() { return ""; }
    /** Vector dimensionality (>0 when provider specifies its own dimension, 0 = use AssistantProperties). */
    default int dimensions() { return 0; }
    /** Health status for monitoring & circuit-breaking. */
    default boolean healthy() { return configured(); }
}
