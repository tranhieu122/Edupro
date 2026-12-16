package com.hieu.edurepo.assistant.cache;

/**
 * Local zero-API-cost embedding engine for L3 Semantic Cache.
 * Must NEVER call OpenAI Embedding API, ChatApi, or Gemini.
 */
public interface LocalEmbeddingService {

    String modelName();

    int dimension();

    float[] embed(String text);

    double cosineSimilarity(float[] a, float[] b);

    String encodeVector(float[] vector);

    float[] decodeVector(String encoded);
}
