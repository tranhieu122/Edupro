package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.security.ChatInput;

import com.hieu.edurepo.assistant.service.AdminAssistantQueryService;
import com.hieu.edurepo.assistant.service.AdminWebResearchService;
import com.hieu.edurepo.assistant.service.AssistantVisionService;
import com.hieu.edurepo.assistant.service.AssistantRequestCancellation;
import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.service.GlobalChatService;
import com.hieu.edurepo.assistant.service.PrivateChatService;
import com.hieu.edurepo.assistant.service.WebSearchResilience;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.RoutingResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import com.hieu.edurepo.moderation.ModerationRejectedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import com.hieu.edurepo.security.CustomUserPrincipal;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.service.AuditLogService;
import com.hieu.edurepo.enums.*;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Các endpoint JSON của chatbot.
 * Owner luôn lấy từ CustomUserPrincipal, không lấy userId do client gửi lên.
 * Endpoint nguồn kiểm tra lại quyền sở hữu và phiên bản trước khi trả dữ liệu.
 */
@RestController
@Validated
public class AssistantApiController {
    private static final Logger log = LoggerFactory.getLogger(AssistantApiController.class);
    private final ConversationService conversations;
    private final AssistantIndexService indexes;
    private final AssistantProperties properties;
    private final AssistantStore store;
    private final FileStorageService storage;
    private final PrivateChatService privateChat;
    private final GlobalChatService globalChat;
    private final DocumentRetrievalService retrieval;
    private final CatalogSearchService catalogSearchService;
    private final AuditLogService auditLogs;
    private final AdminAssistantQueryService adminInventoryService;
    private final AssistantVisionService visionService;
    private final AssistantRequestCancellation cancellation = new AssistantRequestCancellation();
    private final java.util.concurrent.ScheduledExecutorService sseHeartbeatExecutor =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "edurepo-sse-heartbeat");
                t.setDaemon(true);
                return t;
            });

    @jakarta.annotation.PreDestroy
    public void shutdownSseHeartbeat() {
        sseHeartbeatExecutor.shutdownNow();
    }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private WebSearchResilience webSearchResilience;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.agent.BoundedAgentOrchestrator agentOrchestrator;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.agent.AgentToolRegistry agentToolRegistry;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.learning.FeedbackLearningService feedbackLearningService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.skydive.SkydiveCopilotService skydiveCopilotService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.skydive.SkydiveIntentReasoningService skydiveIntentReasoningService;
    private com.hieu.edurepo.assistant.retrieval.EmbeddingService embeddingService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEmbeddingService(com.hieu.edurepo.assistant.retrieval.EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    public AssistantApiController(ConversationService conversations, AssistantIndexService indexes,
            AssistantProperties properties, AssistantStore store, FileStorageService storage,
            PrivateChatService privateChat, GlobalChatService globalChat, DocumentRetrievalService retrieval,
            CatalogSearchService catalogSearchService, AuditLogService auditLogs,
            AdminAssistantQueryService adminInventoryService, AssistantVisionService visionService) {
        this.conversations = conversations;
        this.indexes = indexes;
        this.properties = properties;
        this.store = store;
        this.storage = storage;
        this.privateChat = privateChat;
        this.globalChat = globalChat;
        this.retrieval = retrieval;
        this.catalogSearchService = catalogSearchService;
        this.auditLogs = auditLogs;
        this.adminInventoryService = adminInventoryService;
        this.visionService = visionService;
    }

    private long owner(CustomUserPrincipal principal) {
        if (principal == null)
            throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập.");
        return principal.getId();
    }

    @GetMapping("/api/assistant/client-status")
    public Map<String, Object> clientStatus() {
        return Map.of("enabled", properties.isEnabled(), "configured", properties.ready(),
                "provider", properties.getActiveChatProviderName(), "mcpEnabled", properties.getMcp().isEnabled());
    }

    @GetMapping("/api/assistant/status")
    public Map<String, Object> status() {
        String rawModel = embeddingService != null ? embeddingService.activeModel() : properties.getEmbeddingModel();
        String activeEmbeddingModel = (rawModel != null && !rawModel.isBlank()) ? rawModel
                : properties.getEmbeddingModel();
        if (activeEmbeddingModel == null)
            activeEmbeddingModel = "";
        int rawDims = embeddingService != null ? embeddingService.activeDimensions()
                : properties.getEmbeddingDimensions();
        int activeEmbeddingDims = rawDims > 0 ? rawDims : properties.getEmbeddingDimensions();
        String rawProvider = embeddingService != null ? embeddingService.activeProviderType() : null;
        String activeEmbeddingProvider = (rawProvider != null && !rawProvider.isBlank())
                ? rawProvider
                : (properties.isLocalEmbeddingEnabled() ? "LOCAL" : "OPENAI");
        boolean localActive = "LOCAL".equalsIgnoreCase(activeEmbeddingProvider);
        boolean embeddingConfigured = properties.isEmbeddingEnabled()
                && (localActive || properties.ready())
                && !activeEmbeddingModel.isBlank()
                && activeEmbeddingDims > 0;
        String runtimeRetrieval = retrieval.runtimeMode();
        String embeddingStatus;
        if (!properties.isEmbeddingEnabled())
            embeddingStatus = "DISABLED";
        else if (!embeddingConfigured)
            embeddingStatus = "NOT_CONFIGURED";
        else if ("KEYWORD_FALLBACK".equals(runtimeRetrieval))
            embeddingStatus = "KEYWORD_FALLBACK";
        else
            embeddingStatus = "READY";
        AssistantIndexService.CorpusSnapshot snapshot = indexes.corpusSnapshot();
        IndexCorpusSummary indexSummary = snapshot != null ? snapshot.summary() : indexes.corpusSummary();
        Map<String, Object> indexDiagnostics = snapshot != null ? snapshot.diagnostics() : indexes.corpusDiagnostics();
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("enabled", properties.isEnabled());
        body.put("configured", properties.ready());
        body.put("provider", properties.getActiveChatProviderName());
        body.put("chatModel", properties.getActiveChatModel());
        body.put("scope", "DOCUMENT_CORPUS");
        body.put("retrievalMode", runtimeRetrieval);
        body.put("configuredRetrievalMode", properties.getRetrievalMode());
        body.put("keywordWeight", properties.getKeywordWeight());
        body.put("semanticWeight", properties.getSemanticWeight());
        body.put("embeddingEnabled", properties.isEmbeddingEnabled());
        body.put("embeddingConfigured", embeddingConfigured);
        body.put("embeddingProvider", activeEmbeddingProvider);
        body.put("embeddingModel", activeEmbeddingModel);
        body.put("embeddingDimensions", activeEmbeddingDims);
        body.put("configuredEmbeddingModel", properties.getEmbeddingModel());
        body.put("configuredEmbeddingDimensions", properties.getEmbeddingDimensions());
        body.put("embeddingStatus", embeddingStatus);
        body.put("compatibleHybridDocuments", indexSummary != null ? indexSummary.hybridReady() : 0L);
        body.put("keywordFallbackDocuments", indexSummary != null ? indexSummary.keywordFallback() : 0L);
        body.put("mcpEnabled", properties.getMcp().isEnabled());
        body.put("indexStatus", indexSummary != null ? indexSummary.status() : "UNKNOWN");
        body.put("indexAlgorithm", indexSummary != null ? indexSummary.algorithm() : "");
        body.put("indexSummary", indexSummary);
        body.put("indexDiagnostics", indexDiagnostics != null ? indexDiagnostics : Map.of());
        return body;
    }

    @GetMapping("/api/assistant/documents")
    public List<Map<String, Object>> documents(@RequestParam(defaultValue = "") @Size(max = 100) String q,
            @RequestParam(defaultValue = "false") boolean popular) {
        if (!properties.isEnabled())
            throw new AssistantFailure(503, "DISABLED", "Chatbot đang tắt.");
        String pattern = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        String order = popular ? "order by view_count desc, updated_at desc, id" : "order by title,id";
        return store.query(
                "select id,title,view_count from documents where status='PUBLISHED' and title like ? escape '!' "
                        + order + " limit " + (popular ? "6" : "20"),
                (r, n) -> Map.<String, Object>of("id", r.getLong("id"), "title", r.getString("title"), "viewCount",
                        r.getLong("view_count")),
                pattern);
    }

    @PostMapping("/api/assistant/sessions")
    /** Tạo session gắn cố định với một tài liệu PUBLISHED. */
    public SessionView create(@AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody @Valid CreateSession request) {
        store.update("update documents set view_count=view_count+1 where id=? and status='PUBLISHED'",
                request.documentId());
        return conversations.create(owner(p), request.documentId());
    }

    @GetMapping("/api/assistant/sessions")
    public Page<SessionView> sessions(@AuthenticationPrincipal CustomUserPrincipal p,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "") @Size(max = 100) String q) {
        return conversations.sessions(owner(p), page, q);
    }

    private com.hieu.edurepo.assistant.service.SavedAnswerService savedAnswers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSavedAnswers(com.hieu.edurepo.assistant.service.SavedAnswerService savedAnswers) {
        this.savedAnswers = savedAnswers;
    }

    @GetMapping("/api/assistant/sessions/{id}")
    public SessionView session(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id) {
        return conversations.session(owner(p), id);
    }

    @PatchMapping("/api/assistant/sessions/{id}")
    public void rename(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @RequestBody @Valid Rename request) {
        conversations.rename(owner(p), id, request.title());
    }

    @PatchMapping("/api/assistant/sessions/{id}/pin")
    public SessionView pinSession(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @RequestBody PinRequest request) {
        return conversations.setPinned(owner(p), id, request != null && request.pinned());
    }

    @DeleteMapping("/api/assistant/sessions/{id}")
    public void delete(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id) {
        conversations.delete(owner(p), id);
    }

    @PostMapping("/api/assistant/sessions/{id}/messages/{messageId}/regenerate")
    public Answer regenerate(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @PathVariable String messageId) {
        long userId = owner(p);
        return cancellation.run(userId, "regen-" + messageId,
                () -> conversations.regenerateAnswer(userId, id, messageId, globalChat));
    }

    @PostMapping("/api/assistant/requests/{requestId}/cancel")
    public Map<String, Boolean> cancelRequest(@AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable @Size(max = 64) String requestId) {
        return Map.of("cancelled", cancellation.cancel(owner(p), requestId));
    }

    @GetMapping("/api/assistant/sessions/{id}/messages/{messageId}/versions")
    public List<ConversationService.AnswerVersion> answerVersions(
            @AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @PathVariable String messageId) {
        return conversations.answerVersions(owner(p), id, messageId);
    }

    @PostMapping("/api/assistant/sessions/{id}/messages/{messageId}/versions/{versionId}/activate")
    public void activateAnswerVersion(@AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String id, @PathVariable String messageId, @PathVariable String versionId) {
        conversations.activateAnswerVersion(owner(p), id, messageId, versionId);
    }

    @GetMapping("/api/assistant/saved-answers")
    public List<SavedAnswerView> listSavedAnswers(@AuthenticationPrincipal CustomUserPrincipal p,
            @RequestParam(defaultValue = "") String q) {
        if (savedAnswers == null)
            return List.of();
        return savedAnswers.list(owner(p), q);
    }

    @PostMapping("/api/assistant/saved-answers")
    public SavedAnswerView saveAnswer(@AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody @Valid SaveAnswerRequest request) {
        if (savedAnswers == null)
            throw new AssistantFailure(503, "UNAVAILABLE", "Tính năng lưu câu trả lời chưa sẵn sàng.");
        return savedAnswers.save(owner(p), request);
    }

    @DeleteMapping("/api/assistant/saved-answers/{id}")
    public void deleteSavedAnswer(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id) {
        if (savedAnswers == null)
            throw new AssistantFailure(503, "UNAVAILABLE", "Tính năng lưu câu trả lời chưa sẵn sàng.");
        savedAnswers.delete(owner(p), id);
    }

    @GetMapping("/api/assistant/sessions/{id}/messages")
    public Page<MessageView> messages(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @RequestParam(defaultValue = "0") int page) {
        return conversations.messages(owner(p), id, page);
    }

    public record ChecklistUpdate(@NotNull Boolean checked) {
    }

    @PatchMapping("/api/assistant/sessions/{id}/messages/{messageId}/checklist/{taskIndex}")
    public Map<String, Object> updateChecklist(@AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String id, @PathVariable String messageId, @PathVariable int taskIndex,
            @RequestBody @Valid ChecklistUpdate request) {
        conversations.updateChecklist(owner(p), id, messageId, taskIndex, request.checked());
        return Map.of("checked", request.checked());
    }

    @PostMapping("/api/assistant/sessions/{id}/messages")
    public Answer ask(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @RequestBody @Valid Ask request) {
        var input = ChatInput.inspect(request);
        long userId = owner(p);
        var a = cancellation.run(userId, input.request().clientMessageId(),
                () -> conversations.ask(userId, id, input.request()));
        return input.partial()
                ? new Answer(a.sessionId(), a.messageId(), a.status(), input.display(a.answer()), a.sources(), a.code(),
                        a.requestId(), a.scope())
                : a;
    }

    @PostMapping(value = "/api/assistant/private-files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PrivateFileView privateFile(@AuthenticationPrincipal CustomUserPrincipal p,
            @RequestPart("file") MultipartFile file) {
        return privateChat.upload(owner(p), file);
    }

    @PostMapping("/api/assistant/private-files/{token}/messages")
    public Map<String, Object> privateAsk(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String token,
            @RequestBody @Valid Ask request) {
        long ownerId = owner(p);
        var input = ChatInput.inspect(request);
        return cancellation.run(ownerId, input.request().clientMessageId(), () -> {
            conversations.consumeStandalone(ownerId);
            var answer = privateChat.ask(ownerId, token, input.request());
            boolean autoPublished = "PRIVATE_FILE_AUTO_PUBLISH".equals(answer.routeReason());
            return Map.of("answer", input.display(answer.answer()), "status", answer.status(), "sources", List.of(),
                    "scope", ChatScope.PRIVATE_FILE.name(), "autoPublished", autoPublished);
        });
    }

    @PostMapping("/api/assistant/private-files/{token}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public PrivateChatService.PublishedDocumentResult publishPrivateFile(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String token,
            @RequestBody(required = false) Map<String, String> body) {
        long ownerId = owner(p);
        conversations.consumeStandalone(ownerId);
        String instruction = body != null ? body.getOrDefault("instruction", "") : "";
        return privateChat.publishToRepository(ownerId, token, instruction);
    }

    @PostMapping("/api/assistant/chat")
    public GlobalAnswer chat(@AuthenticationPrincipal CustomUserPrincipal p, @RequestBody @Valid Ask request) {
        long userId = owner(p);
        return cancellation.run(userId, request.clientMessageId(),
                () -> globalChat.ask(userId, request));
    }

    @PostMapping(value = "/api/assistant/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@AuthenticationPrincipal CustomUserPrincipal p, @RequestBody @Valid Ask request) {
        long userId = owner(p);
        SseEmitter emitter = new SseEmitter(180_000L);
        AtomicBoolean closed = new AtomicBoolean(false);
        Object emitterLock = new Object();
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.ScheduledFuture<?>> heartbeatRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        Runnable stopHeartbeat = () -> {
            var fut = heartbeatRef.getAndSet(null);
            if (fut != null) fut.cancel(false);
        };
        emitter.onCompletion(() -> {
            closed.set(true);
            stopHeartbeat.run();
        });
        emitter.onTimeout(() -> {
            stopHeartbeat.run();
            synchronized (emitterLock) {
                if (closed.compareAndSet(false, true)) {
                    try {
                        emitter.send(SseEmitter.event().name("error")
                                .data(Map.of("code", "STREAM_TIMEOUT",
                                        "message", "Phản hồi AI mất nhiều thời gian hơn dự kiến. Vui lòng thử lại.")));
                    } catch (IOException | IllegalStateException ignored) {
                    }
                    try {
                        emitter.complete();
                    } catch (IllegalStateException ignored) {
                    }
                }
            }
        });
        emitter.onError(ex -> {
            closed.set(true);
            stopHeartbeat.run();
        });

        heartbeatRef.set(sseHeartbeatExecutor.scheduleAtFixedRate(() -> {
            if (closed.get()) {
                stopHeartbeat.run();
                return;
            }
            synchronized (emitterLock) {
                if (closed.get()) return;
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (Exception e) {
                    closed.set(true);
                    stopHeartbeat.run();
                }
            }
        }, 10L, 10L, java.util.concurrent.TimeUnit.SECONDS));

        SecurityContext capturedContext = SecurityContextHolder.getContext();
        Authentication auth = capturedContext.getAuthentication();
        Runnable task = () -> {
            SecurityContext workerCtx = SecurityContextHolder.createEmptyContext();
            workerCtx.setAuthentication(auth);
            SecurityContextHolder.setContext(workerCtx);
            long streamStartedNanos = System.nanoTime();
            java.util.concurrent.atomic.AtomicLong firstDeltaNanos = new java.util.concurrent.atomic.AtomicLong(0L);
            try {
                synchronized (emitterLock) {
                    if (!closed.get()) {
                        try {
                            emitter.send(SseEmitter.event().name("started")
                                    .data(Map.of(
                                            "requestId", request.clientMessageId() != null ? request.clientMessageId() : "",
                                            "timestamp", java.time.Instant.now().toString())));
                        } catch (IOException | IllegalStateException e) {
                            closed.set(true);
                        }
                    }
                }
                AdminWebResearchService.StreamListener listener = new AdminWebResearchService.StreamListener() {
                    @Override
                    public void onStage(String stage, String message, int sourceCount) {
                        synchronized (emitterLock) {
                            if (closed.get()) return;
                            try {
                                emitter.send(SseEmitter.event().name("status")
                                        .data(Map.of("stage", stage, "message", message, "sourceCount", sourceCount)));
                            } catch (Exception e) {
                                closed.set(true);
                            }
                        }
                    }

                    @Override
                    public void onDelta(String textChunk) {
                        if (textChunk == null || textChunk.isEmpty()) return;
                        synchronized (emitterLock) {
                            if (closed.get()) return;
                            firstDeltaNanos.compareAndSet(0L, System.nanoTime());
                            try {
                                emitter.send(SseEmitter.event().name("delta")
                                        .data(Map.of("delta", textChunk)));
                            } catch (Exception e) {
                                closed.set(true);
                            }
                        }
                    }

                    @Override
                    public boolean isCancelled() {
                        return closed.get() || Thread.currentThread().isInterrupted();
                    }
                };
                GlobalAnswer answer = cancellation.run(userId, request.clientMessageId(),
                        () -> globalChat.askStreaming(userId, request, listener));
                stopHeartbeat.run();
                synchronized (emitterLock) {
                    if (!closed.get()) {
                        long totalLatencyMs = java.util.concurrent.TimeUnit.NANOSECONDS
                                .toMillis(System.nanoTime() - streamStartedNanos);
                        long firstNanos = firstDeltaNanos.get();
                        long ttftMs = firstNanos > 0L
                                ? java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(firstNanos - streamStartedNanos)
                                : totalLatencyMs;
                        if (answer.sources() != null && !answer.sources().isEmpty()) {
                            emitter.send(SseEmitter.event().name("citation").data(answer.sources()));
                        }
                        emitter.send(SseEmitter.event().name("metadata").data(Map.of(
                                "provider", answer.provider() != null ? answer.provider() : "",
                                "intent", answer.intent() != null ? answer.intent() : "",
                                "scope", answer.scope() != null ? answer.scope() : ChatScope.GLOBAL.name(),
                                "grounded", answer.grounded(),
                                "confidence", answer.confidence(),
                                "ttftMs", ttftMs,
                                "totalLatencyMs", totalLatencyMs)));
                        if (answer.structuredBlocks() != null && !answer.structuredBlocks().isEmpty()) {
                            emitter.send(SseEmitter.event().name("structured").data(answer.structuredBlocks()));
                        }
                        emitter.send(SseEmitter.event().name("done").data(answer));
                        closed.set(true);
                        emitter.complete();
                    }
                }
            } catch (ModerationRejectedException mre) {
                stopHeartbeat.run();
                synchronized (emitterLock) {
                    if (closed.compareAndSet(false, true)) {
                        try {
                            emitter.send(SseEmitter.event().name("error")
                                    .data(Map.of(
                                            "code",
                                            mre.getReasonCode() != null ? mre.getReasonCode() : "MODERATION_REJECTED",
                                            "message", mre.getMessage() != null ? mre.getMessage()
                                                    : "Nội dung không thể gửi lúc này.")));
                        } catch (IOException | IllegalStateException ignored) {
                        }
                        try { emitter.complete(); } catch (IllegalStateException ignored) {}
                    }
                }
            } catch (AssistantFailure failure) {
                stopHeartbeat.run();
                synchronized (emitterLock) {
                    if (closed.compareAndSet(false, true)) {
                        try {
                            String eventType = "CANCELLED".equals(failure.code) ? "cancelled" : "error";
                            emitter.send(SseEmitter.event().name(eventType)
                                    .data(Map.of("code", failure.code, "message", failure.getMessage())));
                        } catch (IOException | IllegalStateException ignored) {
                        }
                        try { emitter.complete(); } catch (IllegalStateException ignored) {}
                    }
                }
            } catch (Exception ex) {
                if (closed.get() || isSseClientDisconnect(ex)) {
                    log.debug("SSE chatStream disconnected by client for userId={}", userId);
                } else {
                    log.error("SSE chatStream failed for userId={}", userId, ex);
                }
                stopHeartbeat.run();
                synchronized (emitterLock) {
                    if (closed.compareAndSet(false, true)) {
                        try {
                            emitter.send(SseEmitter.event().name("error")
                                    .data(Map.of("code", "STREAM_ERROR", "message", "Không thể hoàn tất phản hồi AI.")));
                        } catch (Exception ignored) {
                        }
                        try { emitter.complete(); } catch (IllegalStateException ignored) {}
                    }
                }
            } finally {
                stopHeartbeat.run();
                SecurityContextHolder.clearContext();
            }
        };

        if (webSearchResilience != null) {
            webSearchResilience.executor().execute(task);
        } else {
            Thread.ofVirtual().start(task);
        }
        return emitter;
    }

    private static boolean isSseClientDisconnect(Throwable ex) {
        Throwable cur = ex;
        for (int depth = 0; cur != null && depth < 8; depth++, cur = cur.getCause()) {
            if (cur instanceof org.springframework.web.context.request.async.AsyncRequestNotUsableException
                    || cur instanceof InterruptedException) {
                return true;
            }
            String name = cur.getClass().getSimpleName();
            if ("ClientAbortException".equals(name) || "EOFException".equals(name)) return true;
            if (cur instanceof IOException && cur.getMessage() != null) {
                String msg = cur.getMessage().toLowerCase(java.util.Locale.ROOT);
                if (msg.contains("aborted by the software") || msg.contains("broken pipe")
                        || msg.contains("connection reset") || msg.contains("closed by interrupt")) {
                    return true;
                }
            }
        }
        return false;
    }

    @PostMapping(value = "/api/assistant/chat/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public GlobalAnswer chatWithImage(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestPart("image") MultipartFile image,
            @RequestParam(value = "question", defaultValue = "") String question,
            @RequestParam(value = "sessionId", required = false) String sessionId,
            @RequestParam(value = "clientMessageId", required = false) String clientMessageId) {
        long userId = owner(p);
        return cancellation.run(userId, clientMessageId,
                () -> visionService.askWithImage(userId, image, question, sessionId, clientMessageId));
    }

    @PostMapping("/api/assistant/ask")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse askGeneral(
            @AuthenticationPrincipal CustomUserPrincipal p, @RequestBody @Valid Ask request) {
        // This endpoint is authenticated by SecurityConfig just like /chat. Passing
        // owner=0
        // made RAG questions fail activeUser() even though the browser session was
        // valid.
        long userId = owner(p);
        var res = cancellation.run(userId, request.clientMessageId(), () -> globalChat.ask(userId, request));
        boolean llmCalled = "openai".equalsIgnoreCase(res.provider())
                || "openai".equalsIgnoreCase(res.source());
        String scope = res.scope() != null && !res.scope().isBlank() ? res.scope() : ChatScope.GLOBAL.name();
        return new com.hieu.edurepo.assistant.dto.DocumentSearchResponse(
                res.success(), res.intent(), scope, res.source(), llmCalled, "", res.message(), res.documents(),
                res.total());
    }

    @GetMapping("/api/documents/search")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse searchDocumentsApi(
            @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest(q,
                RoutingResult.CatalogSortType.SEARCH, limit, null, null), "CATALOG_SEARCH", null);
    }

    @GetMapping("/api/documents/latest")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse latestDocumentsApi(
            @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("",
                RoutingResult.CatalogSortType.LATEST, limit, null, null), "CATALOG_LATEST", null);
    }

    @GetMapping("/api/documents/most-viewed")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse mostViewedDocumentsApi(
            @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("",
                RoutingResult.CatalogSortType.MOST_VIEWED, limit, null, null), "CATALOG_MOST_VIEWED", null);
    }

    @GetMapping("/api/documents/most-downloaded")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse mostDownloadedDocumentsApi(
            @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(
                new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("",
                        RoutingResult.CatalogSortType.MOST_DOWNLOADED, limit, null, null),
                "CATALOG_MOST_DOWNLOADED", null);
    }

    @GetMapping("/api/documents/top-rated")
    public com.hieu.edurepo.assistant.dto.DocumentSearchResponse topRatedDocumentsApi(
            @RequestParam(defaultValue = "10") int limit) {
        return catalogSearchService.search(new com.hieu.edurepo.assistant.dto.DocumentSearchRequest("",
                RoutingResult.CatalogSortType.TOP_RATED, limit, null, null), "CATALOG_TOP_RATED", null);
    }

    @GetMapping("/api/assistant/messages/{id}/sources/{number}")
    public Source source(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @PathVariable int number) {
        return conversations.source(owner(p), id, number);
    }

    @GetMapping("/api/assistant/messages/{id}/sources/{number}/file")
    public ResponseEntity<Resource> sourceFile(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @PathVariable int number) {
        var index = conversations.sourceIndex(owner(p), id, number);
        return AssistantSourceViewerController.serveIndexFile(index, storage);
    }

    @PostMapping("/api/assistant/messages/{id}/sources/{number}/translation")
    public Map<String, String> sourceTranslation(@AuthenticationPrincipal CustomUserPrincipal p,
            @PathVariable String id, @PathVariable int number) {
        return Map.of("translation", conversations.translateSource(owner(p), id, number));
    }

    @PostMapping("/api/assistant/messages/{id}/feedback")
    public void feedback(@AuthenticationPrincipal CustomUserPrincipal p, @PathVariable String id,
            @RequestBody @Valid Feedback request) {
        long uid = owner(p);
        conversations.feedback(uid, id, request.rating());
        auditLogs.record(AuditAction.ASSISTANT_FEEDBACK_SUBMITTED, AuditTargetType.ASSISTANT_MESSAGE, null,
                "Đã ghi nhận feedback chatbot: " + request.rating(), AuditResult.SUCCESS);
        if (feedbackLearningService != null) {
            try {
                boolean isUp = request.rating() != null
                        && request.rating().toString().toUpperCase(java.util.Locale.ROOT).contains("UP");
                var sigType = isUp
                        ? com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.FeedbackSignalType.THUMBS_UP
                        : com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.FeedbackSignalType.THUMBS_DOWN;
                java.util.Set<RoleName> roles = p.getAuthorities().stream()
                        .map(a -> a.getAuthority().replace("ROLE_", ""))
                        .map(r -> {
                            try {
                                return RoleName.valueOf(r);
                            } catch (Exception e) {
                                return RoleName.USER;
                            }
                        })
                        .collect(java.util.stream.Collectors.toSet());
                feedbackLearningService.processFeedback(
                        new com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.FeedbackSubmission(
                                id, uid, roles, sigType, "", null, null, "CHAT_FEEDBACK", false, 0.5, "PUBLISHED"));
            } catch (Exception ignored) {
            }
        }
    }

    @GetMapping("/api/assistant/documents/{id}/index-status")
    public IndexStatus indexStatus(@PathVariable long id) {
        return indexes.status(id);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/documents/{id}/reindex")
    public IndexStatus reindex(@PathVariable long id) {
        var index = indexes.enqueue(id, true);
        return new IndexStatus(index.status(), index.errorCode(), index.chunkCount(), index.partialContent(),
                AssistantIndexService.retrievalMode(index));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/reindex/all")
    public ReindexBatchResult reindexAll() {
        return indexes.reindexAll();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/reindex/stale")
    public ReindexBatchResult reindexStaleOrFailed() {
        return indexes.reindexStaleOrFailed();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/admin/assistant/inventory/query")
    public com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse queryAdminInventory(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody(required = false) com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryApiRequest request) {
        long ownerId = owner(p);
        return appendInventorySessionIfPaged(ownerId, request, adminInventoryService.queryForAdmin(ownerId, request));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/api/assistant/inventory/my-documents")
    public com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse queryMyDocumentsInventory(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody(required = false) com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryApiRequest request) {
        long ownerId = owner(p);
        return appendInventorySessionIfPaged(ownerId, request,
                adminInventoryService.queryMyDocuments(ownerId, request));
    }

    public record AgentConfirmRequest(
            @NotBlank @Size(max = 120) String confirmationToken,
            @NotBlank @Size(max = 80) String toolId,
            Map<String, Object> arguments) {
    }

    /**
     * Role-filtered discovery of Agent 6.0 tools authorized for the currently
     * authenticated user.
     * Unauthorized tools (e.g. search_internet for non-Admin) are completely
     * omitted.
     */
    @GetMapping("/api/assistant/agent/tools")
    public Map<String, Object> listAuthorizedAgentTools(@AuthenticationPrincipal CustomUserPrincipal p) {
        long actorId = owner(p);
        Set<RoleName> roles = resolvePrincipalRoles();
        boolean isAdmin = roles.contains(RoleName.ADMIN);
        if (agentToolRegistry == null) {
            return Map.of("enabled", false, "tools", List.of());
        }
        var tools = agentToolRegistry.discoverToolsFor(roles, isAdmin).stream().map(m -> Map.<String, Object>of(
                "toolId", m.toolId(),
                "name", m.name(),
                "labelVi", m.friendlyLabelVi(),
                "category", m.category(),
                "riskLevel", m.riskLevel().name(),
                "readOnly", m.readOnly(),
                "requiresConfirmation", m.requiresConfirmation())).toList();
        return Map.of("enabled", properties.isAgentEnabled(), "actorRef",
                com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService.safeId(Long.toString(actorId)),
                "tools", tools);
    }

    /**
     * Human-in-the-loop confirmation endpoint for medium/high-risk Agent 6.0 tools.
     * Re-verifies Spring Security authentication, RBAC, token signature, expiry,
     * parameter digest, and single-use idempotency.
     */
    @PostMapping("/api/assistant/agent/confirm")
    public ResponseEntity<Map<String, Object>> confirmAgentAction(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody @Valid AgentConfirmRequest req) {
        long actorId = owner(p);
        if (agentOrchestrator == null || !properties.isAgentEnabled()) {
            throw new AssistantFailure(503, "AGENT_DISABLED", "AI Agent 6.0 hiện đang tắt.");
        }
        Set<RoleName> roles = resolvePrincipalRoles();
        boolean isAdmin = roles.contains(RoleName.ADMIN);
        var res = agentOrchestrator.confirmPendingAction(
                actorId, roles, isAdmin, req.confirmationToken(), req.toolId(), req.arguments());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("toolId", res.toolId());
        body.put("status", res.status().name());
        body.put("success", res.isSuccess());
        body.put("errorCode", res.errorCode());
        body.put("data", res.data());
        body.put("executionTimeMs", res.executionTimeMs());
        if (res.status() == com.hieu.edurepo.assistant.agent.AgentModels.ToolStatus.DENIED) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
        }
        if (!res.isSuccess()) {
            return ResponseEntity.badRequest().body(body);
        }
        return ResponseEntity.ok(body);
    }

    @PostMapping("/api/assistant/skydive/plan")
    public com.hieu.edurepo.assistant.skydive.SkydiveDtos.PlanResponse planSkydiveAction(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody @Valid com.hieu.edurepo.assistant.skydive.SkydiveDtos.PlanRequest request) {
        long actorId = owner(p);
        if (skydiveCopilotService == null) {
            throw new AssistantFailure(503, "SKYDIVE_UNAVAILABLE", "Tính năng EduRepo Skydive hiện chưa sẵn sàng.");
        }
        return skydiveCopilotService.plan(actorId, request);
    }

    @PostMapping("/api/assistant/skydive/understand")
    public com.hieu.edurepo.assistant.skydive.SkydiveDtos.UnderstandResponse understandSkydiveUtterance(
            @AuthenticationPrincipal CustomUserPrincipal p,
            @RequestBody @Valid com.hieu.edurepo.assistant.skydive.SkydiveDtos.UnderstandRequest request) {
        long actorId = owner(p);
        if (skydiveIntentReasoningService == null) {
            throw new AssistantFailure(503, "SKYDIVE_UNAVAILABLE", "Tính năng hiểu ngữ cảnh Skydive hiện chưa sẵn sàng.");
        }
        return skydiveIntentReasoningService.understand(actorId, request);
    }

    private Set<RoleName> resolvePrincipalRoles() {
        Set<RoleName> roles = EnumSet.noneOf(RoleName.class);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            for (var a : auth.getAuthorities()) {
                switch (a.getAuthority()) {
                    case "ROLE_ADMIN" -> roles.add(RoleName.ADMIN);
                    case "ROLE_REVIEWER" -> roles.add(RoleName.REVIEWER);
                    case "ROLE_SUBMITTER" -> roles.add(RoleName.SUBMITTER);
                    case "ROLE_USER" -> roles.add(RoleName.USER);
                    default -> {
                    }
                }
            }
        }
        if (roles.isEmpty())
            roles.add(RoleName.USER);
        return roles;
    }

    private com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse appendInventorySessionIfPaged(
            long ownerId,
            com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryApiRequest request,
            com.hieu.edurepo.assistant.dto.AdminInventoryDtos.InventoryQueryResponse response) {
        if (request != null && request.sessionId() != null && !request.sessionId().isBlank() && response.page() > 0) {
            try {
                conversations.appendGlobalAssistantPage(ownerId, request.sessionId(), response.answer());
                return response.withSessionId(request.sessionId());
            } catch (RuntimeException ignored) {
            }
        }
        return response;
    }
}
