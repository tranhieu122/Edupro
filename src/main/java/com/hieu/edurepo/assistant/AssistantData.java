package com.hieu.edurepo.assistant;

import java.time.LocalDateTime;
import java.util.List;
import jakarta.validation.constraints.*;

/**
 * Các DTO/record dùng chung của chatbot.
 * Tách API khỏi entity JPA để không lộ quan hệ lazy hoặc trường nội bộ.
 */
public final class AssistantData {
    private AssistantData() {}
    public record CreateSession(@NotNull @Positive Long documentId) {}
    public record Rename(@NotBlank @Size(max=160) String title) {}
    public record Ask(@NotBlank @Size(max=2000) String question,
                      @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{8,64}") String clientMessageId,
                      Long documentId) {
        public Ask(String question, String clientMessageId) {
            this(question, clientMessageId, null);
        }
    }
    public record Feedback(@Pattern(regexp="HELPFUL|UNHELPFUL") @NotNull String rating) {}
    public record DocumentInfo(long id, Long versionId, int versionNumber, String title,
                               String filePath, String fileName, String fingerprint) {}
    public record Session(String id, long ownerId, long documentId, String title,
                          long nextSequence, String busyMessageId, LocalDateTime busyUntil, String scopeType) {
        public Session(String id, long ownerId, long documentId, String title,
                       long nextSequence, String busyMessageId, LocalDateTime busyUntil) {
            this(id, ownerId, documentId, title, nextSequence, busyMessageId, busyUntil, "SINGLE_DOCUMENT");
        }
    }
    public record SessionView(String id, long documentId, String title, String documentTitle,
                              boolean accessible, String scopeType) {}
    public record Index(String id, long documentId, Long versionId, String fingerprint,
                        String filePath, String fileName, int versionNumber, String status,
                        int attempts, String claimToken, String errorCode, int chunkCount,
                        boolean partialContent, String embeddingStatus, String embeddingModel,
                        String embeddingErrorCode) {}
    public record Chunk(String id, String indexId, int ordinal, Integer pageNumber,
                        String section, String content) {}
    public record Source(int number, String documentTitle, int version, Integer page,
                         String section, String quote, String url, Long documentId, String chunkId,
                         String indexId, String language, String documentLanguage) {
        public Source(int number, String documentTitle, int version, Integer page,
                      String section, String quote, String url) {
            this(number, documentTitle, version, page, section, quote, url, null, null, null, "und", "und");
        }
    }
    public record Message(String id, String sessionId, String clientMessageId, String role,
                          long sequenceNumber, String status, String content, String indexId, String code) {}
    public record MessageView(String id, String clientMessageId, String role, long sequenceNumber,
                              String status, String content, String code, List<Source> sources,
                              String scope) {}
    public record Answer(String sessionId, String messageId, String status, String answer,
                         List<Source> sources, String code, String requestId, String scope) {
        public Answer(String sessionId, String messageId, String status, String answer,
                      List<Source> sources, String code, String requestId) {
            this(sessionId, messageId, status, answer, sources, code, requestId, ChatScope.DOCUMENT.name());
        }
    }
    public record IndexStatus(String status, String code, int chunks, boolean partialContent,
                              String retrieval) {}
    public record Page<T>(List<T> items, int page, boolean hasNext) {}
    public record ProviderAnswer(String answer, String status, String provider,
                                 String difficulty, String routeReason,
                                 boolean grounded, double confidence) {
        public ProviderAnswer(String answer, String status) {
            this(answer, status, "unknown", "UNKNOWN", "legacy provider", false, 0.0);
        }
        public ProviderAnswer withRoute(String provider, String difficulty, String routeReason,
                                        boolean grounded, double confidence) {
            return new ProviderAnswer(answer, status, provider, difficulty, routeReason, grounded, confidence);
        }
    }
    public record GlobalAnswer(
            String answer,
            String status,
            List<Source> sources,
            String code,
            boolean success,
            String intent,
            String source,
            String message,
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents,
            int total,
            String provider,
            String difficulty,
            String routeReason,
            boolean grounded,
            double confidence,
            String scope
    ) {
        public GlobalAnswer(String answer, String status, List<Source> sources, String code) {
            this(answer, status, sources, code, true, "RAG_CONTENT_QUESTION", "RAG", answer, List.of(), 0,
                    "unknown", "UNKNOWN", "legacy route", false, 0.0, ChatScope.GLOBAL.name());
        }

        public GlobalAnswer(String answer, String status, List<Source> sources, String code,
                            boolean success, String intent, String source, String message,
                            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents, int total) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    "unknown", "UNKNOWN", "legacy route", false, 0.0, ChatScope.GLOBAL.name());
        }

        public static GlobalAnswer fromCatalog(String markdown, String intent, String message, List<com.hieu.edurepo.assistant.dto.DocumentCardDto> docs) {
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> list = docs != null ? docs : List.of();
            return new GlobalAnswer(markdown, "ANSWER", List.of(), "CATALOG_RESULT", true, intent, "DATABASE", message, list, list.size(),
                    "database", "SIMPLE", "catalog query", true, 1.0, ChatScope.GLOBAL.name());
        }
    }
    public record PrivateFileView(String token, String fileName, int blocks, boolean partial) {}
}
