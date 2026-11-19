package com.hieu.edurepo.assistant;

import java.util.List;

/** Adapter embedding tách khỏi retrieval để có thể kiểm thử và fallback an toàn. */
public interface EmbeddingProvider {
    record Input(String title, String text) {}
    boolean configured();
    List<float[]> embedDocuments(List<Input> inputs);
    float[] embedQuery(String query);
}
