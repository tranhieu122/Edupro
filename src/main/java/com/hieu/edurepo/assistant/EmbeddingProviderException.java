package com.hieu.edurepo.assistant;

/** Safe provider code only; never contains a key, input text, or raw response. */
final class EmbeddingProviderException extends RuntimeException {
    final String code;
    final int httpStatus;
    EmbeddingProviderException(String code) { this(code, 0); }
    EmbeddingProviderException(String code, int httpStatus) {
        super(code);
        this.code = code;
        this.httpStatus = httpStatus;
    }
}
