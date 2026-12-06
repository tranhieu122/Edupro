package com.hieu.edurepo.assistant.retrieval;

/** Safe provider code only; never contains a key, input text, or raw response. */
public final class EmbeddingProviderException extends RuntimeException {
    public final String code;
    public final int httpStatus;
    public EmbeddingProviderException(String code) { this(code, 0); }
    public EmbeddingProviderException(String code, int httpStatus) {
        super(code);
        this.code = code;
        this.httpStatus = httpStatus;
    }
}
