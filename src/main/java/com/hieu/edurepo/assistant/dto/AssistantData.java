package com.hieu.edurepo.assistant.dto;

import com.hieu.edurepo.assistant.model.ChatScope;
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
                      Long documentId,
                      @Size(max=36) String sessionId,
                      @Pattern(regexp="REPOSITORY|WEB|HYBRID") String searchMode) {
        public Ask(String question, String clientMessageId, Long documentId, String sessionId) {
            this(question, clientMessageId, documentId, sessionId, "REPOSITORY");
        }
        public Ask(String question, String clientMessageId) {
            this(question, clientMessageId, null, null, "REPOSITORY");
        }
        public Ask(String question, String clientMessageId, Long documentId) {
            this(question, clientMessageId, documentId, null, "REPOSITORY");
        }
    }
    public record PinRequest(boolean pinned) {}
    public record SaveAnswerRequest(@Size(max=36) String sessionId,
                                    @Size(max=36) String messageId,
                                    Long documentId,
                                    @NotBlank @Size(max=200) String title,
                                    @Size(max=2000) String question,
                                    @NotBlank @Size(max=65000) String answer,
                                    List<Source> sources) {}
    public record SavedAnswerView(String id, String sessionId, String messageId, Long documentId,
                                  String title, String question, String answer, List<Source> sources,
                                  LocalDateTime createdAt) {}
    public record Feedback(@Pattern(regexp="HELPFUL|UNHELPFUL") @NotNull String rating) {}
    public record DocumentInfo(long id, Long versionId, int versionNumber, String title,
                               String filePath, String fileName, String fingerprint) {}
    public record Session(String id, long ownerId, long documentId, String title,
                          long nextSequence, String busyMessageId, LocalDateTime busyUntil, String scopeType,
                          boolean pinned, LocalDateTime updatedAt) {
        public Session(String id, long ownerId, long documentId, String title,
                       long nextSequence, String busyMessageId, LocalDateTime busyUntil, String scopeType) {
            this(id, ownerId, documentId, title, nextSequence, busyMessageId, busyUntil, scopeType, false, null);
        }
        public Session(String id, long ownerId, long documentId, String title,
                       long nextSequence, String busyMessageId, LocalDateTime busyUntil) {
            this(id, ownerId, documentId, title, nextSequence, busyMessageId, busyUntil, "SINGLE_DOCUMENT", false, null);
        }
    }
    public record SessionView(String id, long documentId, String title, String documentTitle,
                              boolean accessible, String scopeType, boolean pinned, LocalDateTime updatedAt) {
        public SessionView(String id, long documentId, String title, String documentTitle,
                           boolean accessible, String scopeType) {
            this(id, documentId, title, documentTitle, accessible, scopeType, false, null);
        }
    }
    public record Index(String id, long documentId, Long versionId, String fingerprint,
                        String filePath, String fileName, int versionNumber, String status,
                        int attempts, String claimToken, String errorCode, int chunkCount,
                        boolean partialContent, String embeddingStatus, String embeddingModel,
                        String embeddingErrorCode, String algorithm, String scopeType) {
        public Index(String id, long documentId, Long versionId, String fingerprint,
                     String filePath, String fileName, int versionNumber, String status,
                     int attempts, String claimToken, String errorCode, int chunkCount,
                     boolean partialContent, String embeddingStatus, String embeddingModel,
                     String embeddingErrorCode, String algorithm) {
            this(id, documentId, versionId, fingerprint, filePath, fileName, versionNumber, status,
                    attempts, claimToken, errorCode, chunkCount, partialContent, embeddingStatus,
                    embeddingModel, embeddingErrorCode, algorithm, "PUBLIC");
        }
        public Index(String id, long documentId, Long versionId, String fingerprint,
                     String filePath, String fileName, int versionNumber, String status,
                     int attempts, String claimToken, String errorCode, int chunkCount,
                     boolean partialContent, String embeddingStatus, String embeddingModel,
                     String embeddingErrorCode) {
            this(id, documentId, versionId, fingerprint, filePath, fileName, versionNumber, status,
                    attempts, claimToken, errorCode, chunkCount, partialContent, embeddingStatus,
                    embeddingModel, embeddingErrorCode, "", "PUBLIC");
        }
    }
    public record HighlightBox(int page, double x, double y, double width, double height,
                               double pageWidth, double pageHeight, int blockIndex, int lineIndex) {}
    public record Chunk(String id, String indexId, int ordinal, Integer pageNumber,
                        String section, String content, Long startOffset, Long endOffset,
                        Integer paragraphNumber, Integer tableIndex, Integer startLine, Integer endLine,
                        String locationType, String textHash,
                        Double pageWidth, Double pageHeight, String highlightBoxesJson) {
        public Chunk(String id, String indexId, int ordinal, Integer pageNumber,
                     String section, String content, Long startOffset, Long endOffset,
                     Integer paragraphNumber, Integer tableIndex, Integer startLine, Integer endLine,
                     String locationType, String textHash) {
            this(id, indexId, ordinal, pageNumber, section, content, startOffset, endOffset,
                    paragraphNumber, tableIndex, startLine, endLine, locationType, textHash, null, null, null);
        }
        public Chunk(String id,String indexId,int ordinal,Integer pageNumber,String section,String content) {
            this(id,indexId,ordinal,pageNumber,section,content,null,null,null,null,null,null,"UNKNOWN",null,null,null,null);
        }
    }
    public record Source(int number, String documentTitle, int version, Integer page,
                         String section, String quote, String url, Long documentId, String chunkId,
                         String indexId, String language, String documentLanguage,
                         Long startOffset, Long endOffset, Integer paragraphNumber, Integer tableIndex,
                         Integer startLine, Integer endLine, String locationType, String textHash,
                         String highlightStatus, Long versionId, Double pageWidth, Double pageHeight,
                         List<HighlightBox> highlightBoxes) {
        public Source(int number, String documentTitle, int version, Integer page,
                      String section, String quote, String url, Long documentId, String chunkId,
                      String indexId, String language, String documentLanguage,
                      Long startOffset, Long endOffset, Integer paragraphNumber, Integer tableIndex,
                      Integer startLine, Integer endLine, String locationType, String textHash,
                      String highlightStatus) {
            this(number, documentTitle, version, page, section, quote, url, documentId, chunkId, indexId,
                    language, documentLanguage, startOffset, endOffset, paragraphNumber, tableIndex,
                    startLine, endLine, locationType, textHash, highlightStatus, null, null, null, List.of());
        }
        public Source(int number,String documentTitle,int version,Integer page,String section,String quote,String url,
                      Long documentId,String chunkId,String indexId,String language,String documentLanguage) {
            this(number,documentTitle,version,page,section,quote,url,documentId,chunkId,indexId,language,documentLanguage,
                null,null,null,null,null,null,page==null?"UNKNOWN":"PAGE",null,"HIGHLIGHT_UNAVAILABLE",null,null,null,List.of());
        }
        public Source(int number, String documentTitle, int version, Integer page,
                      String section, String quote, String url) {
            this(number, documentTitle, version, page, section, quote, url, null, null, null, "und", "und",
                null,null,null,null,null,null,"UNKNOWN",null,"HIGHLIGHT_UNAVAILABLE",null,null,null,List.of());
        }
    }
    public record Message(String id, String sessionId, String clientMessageId, String role,
                          long sequenceNumber, String status, String content, String indexId, String code,
                          String feedback) {
        public Message(String id, String sessionId, String clientMessageId, String role,
                       long sequenceNumber, String status, String content, String indexId, String code) {
            this(id, sessionId, clientMessageId, role, sequenceNumber, status, content, indexId, code, null);
        }
    }
    public record MessageView(String id, String clientMessageId, String role, long sequenceNumber,
                              String status, String content, String code, List<Source> sources,
                              String scope, String feedback) {
        public MessageView(String id, String clientMessageId, String role, long sequenceNumber,
                           String status, String content, String code, List<Source> sources,
                           String scope) {
            this(id, clientMessageId, role, sequenceNumber, status, content, code, sources, scope, null);
        }
    }
    public record Answer(String sessionId, String messageId, String status, String answer,
                         List<Source> sources, String code, String requestId, String scope) {
        public Answer(String sessionId, String messageId, String status, String answer,
                      List<Source> sources, String code, String requestId) {
            this(sessionId, messageId, status, answer, sources, code, requestId, ChatScope.DOCUMENT.name());
        }
    }
    public record IndexStatus(String status, String code, int chunks, boolean partialContent,
                              String retrieval) {}
    public record ReindexBatchResult(String mode, int totalPublished, int enqueued, int alreadyActive,
                                     int skipped, String algorithm, List<Long> queuedDocumentIds) {}
    public record IndexCorpusSummary(String status, String algorithm, long publishedDocuments,
                                     long ready, long processing, long queued, long failed,
                                     long staleOrUnindexed, long hybridReady, long keywordFallback) {}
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
    public record CacheMetadata(
            String source,
            long latencyMs,
            boolean apiCalled,
            Double similarity,
            Long cacheId
    ) {}

    public record MemoryRecallMeta(
            String conversationId,
            String formattedDate,
            String sessionTitle,
            String matchedQuestion,
            boolean crossSession
    ) {}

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
            String scope,
            String sessionId,
            com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse inventory,
            CacheMetadata cacheMeta,
            MemoryRecallMeta memoryRecall,
            List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> structuredBlocks
    ) {
        public GlobalAnswer(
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
                String scope,
                String sessionId,
                com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse inventory,
                CacheMetadata cacheMeta,
                MemoryRecallMeta memoryRecall
        ) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, cacheMeta, memoryRecall, List.of());
        }

        public GlobalAnswer(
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
                String scope,
                String sessionId,
                com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse inventory,
                CacheMetadata cacheMeta
        ) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, cacheMeta, null, List.of());
        }

        public GlobalAnswer(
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
                String scope,
                String sessionId,
                com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse inventory
        ) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, null, null, List.of());
        }

        public GlobalAnswer(String answer, String status, List<Source> sources, String code) {
            this(answer, status, sources, code, true, "RAG_CONTENT_QUESTION", "RAG", answer, List.of(), 0,
                    "unknown", "UNKNOWN", "legacy route", false, 0.0, ChatScope.GLOBAL.name(), null, null, null, null, List.of());
        }

        public GlobalAnswer(String answer, String status, List<Source> sources, String code,
                            boolean success, String intent, String source, String message,
                            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents, int total) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    "unknown", "UNKNOWN", "legacy route", false, 0.0, ChatScope.GLOBAL.name(), null, null, null, null, List.of());
        }

        public GlobalAnswer(String answer, String status, List<Source> sources, String code,
                            boolean success, String intent, String source, String message,
                            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> documents, int total,
                            String provider, String difficulty, String routeReason,
                            boolean grounded, double confidence, String scope) {
            this(answer, status, sources, code, success, intent, source, message, documents, total,
                    provider, difficulty, routeReason, grounded, confidence, scope, null, null, null, null, List.of());
        }

        public GlobalAnswer withText(String text) {
            return new GlobalAnswer(text, status, sources, code, success, intent, source, text, documents, total,
                    provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, cacheMeta, memoryRecall, structuredBlocks);
        }

        public GlobalAnswer withSessionId(String id) {
            return new GlobalAnswer(answer, status, sources, code, success, intent, source, message,
                    documents, total, provider, difficulty, routeReason, grounded, confidence, scope, id, inventory, cacheMeta, memoryRecall, structuredBlocks);
        }

        public GlobalAnswer withCacheMeta(CacheMetadata meta) {
            return new GlobalAnswer(answer, status, sources, code, success, intent, source, message,
                    documents, total, provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, meta, memoryRecall, structuredBlocks);
        }

        public GlobalAnswer withMemoryRecall(MemoryRecallMeta recall) {
            return new GlobalAnswer(answer, status, sources, code, success, intent, source, message,
                    documents, total, provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, cacheMeta, recall, structuredBlocks);
        }

        public GlobalAnswer withStructuredBlocks(List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> blocks) {
            return new GlobalAnswer(answer, status, sources, code, success, intent, source, message,
                    documents, total, provider, difficulty, routeReason, grounded, confidence, scope, sessionId, inventory, cacheMeta, memoryRecall,
                    blocks == null ? List.of() : List.copyOf(blocks));
        }

        public static GlobalAnswer fromCatalog(String markdown, String intent, String message, List<com.hieu.edurepo.assistant.dto.DocumentCardDto> docs) {
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> list = docs != null ? docs : List.of();
            return new GlobalAnswer(markdown, "ANSWER", List.of(), "CATALOG_RESULT", true, intent, "DATABASE", message, list, list.size(),
                    "database", "SIMPLE", "catalog query", true, 1.0, ChatScope.GLOBAL.name(), null, null);
        }

        public static GlobalAnswer fromInventory(com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse inv, String sessionId) {
            var enriched = sessionId != null ? inv.withSessionId(sessionId) : inv;
            boolean allowed = !"ACCESS_DENIED".equals(inv.intent());
            return new GlobalAnswer(
                    inv.answer(),
                    "ANSWER",
                    List.of(),
                    allowed ? "ADMIN_INVENTORY_RESULT" : "ACCESS_DENIED",
                    allowed,
                    inv.intent(),
                    "DATABASE",
                    inv.answer(),
                    List.of(),
                    (int) Math.min(Integer.MAX_VALUE, inv.total()),
                    "database",
                    "SIMPLE",
                    "admin inventory query",
                    true,
                    1.0,
                    ChatScope.GLOBAL.name(),
                    sessionId,
                    enriched
            );
        }
    }
    public record PrivateFileView(String token, String fileName, int blocks, boolean partial,
                                  LocalDateTime expiresAt) {}
}
