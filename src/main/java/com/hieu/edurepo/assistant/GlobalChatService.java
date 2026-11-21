package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.*;
import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Hỏi nhanh trên toàn bộ kho tài liệu EduRepo.
 * Tự động phân loại: câu hỏi thống kê/danh mục/tìm kiếm xử lý 100% qua MySQL,
 * hoàn toàn không gọi LLM API.
 * Chỉ câu hỏi nội dung chuyên sâu mới chạy hybrid retrieval và LLM.
 */
@Service
public class GlobalChatService {

    private static final Logger log = LoggerFactory.getLogger(GlobalChatService.class);

    private final DocumentRetrievalService retrieval;
    private final ChatGenerationProvider provider;
    private final CitationValidationService citations;
    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final ConversationService conversations;
    private final AssistantQueryRouter router;
    private final CatalogQueryService catalogQueryService;
    private final CatalogSearchService catalogSearchService;
    private final SystemFaqService faqService;
    private final AssistantToolRegistry toolRegistry;
    private final AssistantIndexService indexes;
    private final AssistantMonitoringService monitoring;
    private final AdminAssistantQueryService adminInventoryService;

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService) {
        this(retrieval, provider, citations, store, access, conversations, router,
                catalogQueryService, catalogSearchService, faqService, null, null, AssistantMonitoringService.noop(), null);
    }

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService,
                            AssistantToolRegistry toolRegistry) {
        this(retrieval, provider, citations, store, access, conversations, router,
                catalogQueryService, catalogSearchService, faqService, toolRegistry, null, AssistantMonitoringService.noop(), null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantToolRegistry toolRegistry,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantIndexService indexes,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AdminAssistantQueryService adminInventoryService) {
        this.retrieval = retrieval;
        this.provider = provider;
        this.citations = citations;
        this.store = store;
        this.access = access;
        this.conversations = conversations;
        this.router = router;
        this.catalogQueryService = catalogQueryService;
        this.catalogSearchService = catalogSearchService;
        this.faqService = faqService;
        this.toolRegistry = toolRegistry;
        this.indexes = indexes;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
        this.adminInventoryService = adminInventoryService;
    }

    public GlobalAnswer ask(long owner, Ask request) {
        String question = request.question().strip();
        String correlationId = AssistantMonitoringService.safeId(MDC.get("requestId"));

        // 1. Phân loại ý định câu hỏi bằng Intent Router
        RoutingResult routing = router.route(question, ChatScope.GLOBAL, null);
        log.info("Assistant routing: requestId={} clientRef={} scope={} intent={} rule={}",
                correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), ChatScope.GLOBAL, routing.intent(), routing.matchedRule());

        // Operational questions need database access even when public RAG has no matching chunks.
        if (toolRegistry != null) {
            String operational = toolRegistry.formatDirectOperationalAnswer(owner, question);
            if (operational != null) return new GlobalAnswer(operational, "ANSWER", List.of(), "OPERATIONAL_STATUS",
                    true, routing.intent().name(), "DATABASE", operational, List.of(), 0);
        }

        // 1.2. Tra cứu & thống kê kho tài liệu bằng hội thoại (100% MySQL, không gọi OpenAI/embedding/RAG, không tiêu hao hạn mức AI)
        if (adminInventoryService != null && owner > 0) {
            var inventoryOpt = adminInventoryService.tryHandleChat(owner, question);
            if (inventoryOpt.isPresent()) {
                var inventory = inventoryOpt.get();
                String persistedSessionId = persistGlobalExchange(
                        owner, request, inventory.answer(),
                        "ACCESS_DENIED".equals(inventory.intent()) ? "ACCESS_DENIED" : "ADMIN_INVENTORY_RESULT");
                return GlobalAnswer.fromInventory(inventory, persistedSessionId);
            }
        }

        // 1.5. Nếu là câu hỏi trạng thái nghiệp vụ cá nhân (trạng thái duyệt tài liệu, đơn xin quyền đăng bài)
        if (routing.intent().isUserWorkflowStatus() && toolRegistry != null) {
            String answer = toolRegistry.formatDirectWorkflowAnswer(owner, routing.params());
            return new GlobalAnswer(answer, "ANSWER", List.of(), "USER_WORKFLOW_STATUS",
                    true, routing.intent().name(), "DATABASE", answer, List.of(), 0);
        }

        // 2. Nếu là FAQ hệ thống -> trả lời tức thì bằng database / static
        if (routing.intent().isGeneralSystem()) {
            String answer = faqService.handle(routing.params().faqTopic());
            return new GlobalAnswer(answer, "ANSWER", List.of(), "SYSTEM_FAQ");
        }

        // 3. Nếu là câu hỏi Catalog / Danh mục / Bảng xếp hạng / Tìm kiếm -> 100% Database MySQL
        if (routing.intent().isCatalog()) {
            // Trường hợp thống kê số lượng
            if (routing.params().sortType() == CatalogSortType.COUNT) {
                String countMsg = catalogQueryService.handle(routing.params());
                return new GlobalAnswer(countMsg, "ANSWER", List.of(), "CATALOG_COUNT",
                        true, routing.intent().name(), "DATABASE", countMsg, List.of(), 0);
            }

            // Các bộ lọc này cần tham số riêng (khoa, ngôn ngữ, cấp độ, số sao)
            // và được CatalogQueryService xử lý trực tiếp bằng truy vấn MySQL.
            if (EnumSet.of(CatalogSortType.BY_CATEGORY, CatalogSortType.BY_DEPARTMENT,
                    CatalogSortType.BY_RATING, CatalogSortType.BY_LANGUAGE,
                    CatalogSortType.BY_LEVEL).contains(routing.params().sortType())) {
                String answer = catalogQueryService.handle(routing.params());
                return new GlobalAnswer(answer, "ANSWER", List.of(), routing.intent().name());
            }

            var searchReq = new DocumentSearchRequest(
                    routing.params().keyword(),
                    routing.params().sortType(),
                    routing.params().limit(),
                    null,
                    routing.params().department()
            );

            DocumentSearchResponse res = catalogSearchService.search(searchReq, routing.intent().name(), request.clientMessageId());
            String markdown = AssistantResponseBuilder.buildMarkdownAnswer(res.message(), res.documents());
            return persistCatalog(owner, request, GlobalAnswer.fromCatalog(markdown, routing.intent().name(), res.message(), res.documents()));
        }

        // 4. Nếu là câu hỏi RAG trên toàn bộ kho (chỉ câu hỏi cần OpenAI mới tiêu thụ hạn mức)
        String stage = "internal_limit";
        long ragStartedNanos = System.nanoTime();
        long stageStartedNanos = ragStartedNanos;
        try {
            conversations.consumeStandalone(owner);
            stage = "retrieval";
            stageStartedNanos = System.nanoTime();
            var context = retrieval.retrieveAny(question, "");
            long retrievalMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            var retrievedDocumentIds = context.chunks().stream()
                    .map(chunk -> store.index(chunk.indexId()).documentId()).distinct().toList();
            log.info("Assistant retrieval: requestId={} clientRef={} chunks={} documentIds={} mode={} durationMs={}",
                    correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), context.chunks().size(),
                    retrievedDocumentIds, retrieval.runtimeMode(), retrievalMs);
            if (context.chunks().isEmpty()) {
                return new GlobalAnswer(
                        "Tôi chưa tìm thấy đủ thông tin về " + question + " trong các tài liệu hiện có.",
                        "NO_EVIDENCE", List.of(), "NO_EVIDENCE", true, routing.intent().name(),
                        "RETRIEVAL", "Chưa có đoạn tài liệu đủ liên quan để trả lời.", List.of(), 0);
            }

            stage = "provider";
            stageStartedNanos = System.nanoTime();
            var generated = AssistantToolRegistry.withOwner(owner,
                    () -> provider.generate(question, "", context.text()));
            // Small local models can conservatively return NO_EVIDENCE even when
            // keyword retrieval already supplied grounded chunks. Give Ollama one
            // explicit grounded retry instead of telling the user to select a file.
            if (!"ANSWER".equals(generated.status())
                    && "ollama".equalsIgnoreCase(generated.provider())
                    && context.text() != null && !context.text().isBlank()) {
                String groundedQuestion = question + "\n\nBẮT BUỘC: CONTEXT đã chứa các đoạn tài liệu liên quan."
                        + " Hãy trả lời trực tiếp bằng tiếng Việt chỉ từ CONTEXT và trả status ANSWER;"
                        + " không được yêu cầu chọn tài liệu, không được từ chối nếu có bằng chứng.";
                generated = AssistantToolRegistry.withOwner(owner,
                        () -> provider.generate(groundedQuestion, "", context.text()));
            }
            long providerMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            log.info("Assistant result status={} questionLanguage={} provider={} durationMs={}",
                    generated.status(), TextLanguage.detect(question), generated.provider(), providerMs);
            if (!"ANSWER".equals(generated.status())) {
                String answer = "CLARIFY".equals(generated.status())
                        ? "Bạn hãy nêu rõ khái niệm hoặc chủ đề muốn tìm trong kho tài liệu."
                        : "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác từ kho học liệu. Bạn hãy thử diễn đạt lại câu hỏi cụ thể hơn nhé.";
                if (owner > 0 && !context.chunks().isEmpty()) {
                    try {
                        long historyDocumentId = store.index(context.chunks().getFirst().indexId()).documentId();
                        conversations.saveStandalone(owner, request.clientMessageId(), question, answer,
                                context.chunks(), historyDocumentId, false);
                    } catch (RuntimeException historyError) {
                        log.warn("Unable to persist global assistant history: {}", historyError.getMessage());
                        log.debug("Global assistant history persistence failure", historyError);
                    }
                }
                return new GlobalAnswer(answer, generated.status(), List.of(), generated.status(), true,
                        routing.intent().name(), generated.provider(), answer, List.of(), 0,
                        generated.provider(), generated.difficulty(), generated.routeReason(),
                        generated.grounded(), generated.confidence(), ChatScope.GLOBAL.name());
            }

            stage = "citation_validation";
            stageStartedNanos = System.nanoTime();
            boolean usedTool = generated.routeReason() != null && generated.routeReason().contains("tool_calls=");
            if (usedTool && !generated.answer().contains("[S")) {
                String answer = citations.validateToolOnlyAnswer(generated.answer());
                return new GlobalAnswer(answer, "ANSWER", List.of(), "TOOL_RESULT",
                        true, routing.intent().name(), generated.provider(), answer, List.of(), 0,
                        generated.provider(), generated.difficulty(), generated.routeReason(), true, generated.confidence(),
                        ChatScope.GLOBAL.name());
            }
            var validated = citations.validate(generated.answer(), context.chunks());
            var sources = new ArrayList<Source>();
            for (int number : validated.sourceNumbers()) {
                Chunk chunk = context.chunks().get(number - 1);
                Index index = store.index(chunk.indexId());
                if (indexes != null && !indexes.isCurrentActive(index)) {
                    monitoring.recordCitation("STALE_SOURCE_REJECTED", request.clientMessageId(), number, chunk.locationType());
                    throw new AssistantFailure(409, "STALE_SOURCE", "Nguồn trích dẫn thuộc chỉ mục cũ và không còn khả dụng.");
                }
                access.requireCurrent(index);
                var document = access.document(index.documentId());
                String filename = index.fileName().toLowerCase(Locale.ROOT);
                Integer page = filename.endsWith(".txt") || filename.endsWith(".docx") ? null : chunk.pageNumber();
                boolean checksumOk = access.fileChecksumMatches(index.documentId());
                String highlight = CitationValidationService.resolveHighlightStatus(index, chunk, checksumOk);
                List<HighlightBox> highlightBoxes = CitationValidationService.resolvePdfHighlightBoxes(index, chunk, checksumOk);
                monitoring.recordCitation("AVAILABLE".equals(highlight) ? "HIGHLIGHT_AVAILABLE" : "HIGHLIGHT_UNAVAILABLE",
                        request.clientMessageId(), number, chunk.locationType());
                sources.add(new Source(number, document.title(), index.versionNumber(), page, chunk.section(), chunk.content(),
                        "/view/" + index.documentId() + (page == null ? "" : "#page=" + page),
                        index.documentId(),chunk.id(),index.id(),TextLanguage.detect(chunk.content()),"und",
                        chunk.startOffset(),chunk.endOffset(),chunk.paragraphNumber(),chunk.tableIndex(),chunk.startLine(),
                        chunk.endLine(),chunk.locationType(),chunk.textHash(),highlight,document.versionId(),
                        chunk.pageWidth(),chunk.pageHeight(),highlightBoxes));
            }

            String answer = validated.answer();
            long totalMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ragStartedNanos);
            log.info("Assistant generation: requestId={} clientRef={} scope={} retrieval={} provider={} sourceDocumentIds={} grounded={} confidence={} totalDurationMs={}",
                    correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), ChatScope.GLOBAL, retrieval.runtimeMode(),
                    generated.provider(), retrievedDocumentIds, generated.grounded(), generated.confidence(), totalMs);
            if (owner > 0 && !context.chunks().isEmpty()) {
                try {
                    long historyDocumentId = store.index(context.chunks().getFirst().indexId()).documentId();
                    conversations.saveStandalone(owner, request.clientMessageId(), question, answer,
                            context.chunks(), historyDocumentId);
                    sources.clear();
                    sources.addAll(conversations.standaloneSources(owner, request.clientMessageId()));
                } catch (RuntimeException historyError) {
                    // The answer and its in-memory sources were already validated against
                    // this retrieval context. A history persistence failure must not return
                    // clickable citation markers without their matching source objects.
                    log.warn("Unable to persist global assistant history: {}", historyError.getMessage());
                    log.debug("Global assistant history persistence failure", historyError);
                }
            }
            String retrievalCode="KEYWORD_FALLBACK".equals(retrieval.runtimeMode())
                ?"KEYWORD_FALLBACK":(context.partial()?"PARTIAL_CONTEXT":null);
            return new GlobalAnswer(answer, "ANSWER", List.copyOf(sources), retrievalCode,
                    true, routing.intent().name(), generated.provider(), answer, List.of(), 0,
                    generated.provider(), generated.difficulty(), generated.routeReason(), true, generated.confidence(),
                    ChatScope.GLOBAL.name());
        } catch (AssistantFailure e) {
            long stageDurationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            long totalDurationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ragStartedNanos);
            log.warn("Assistant failure: requestId={} clientMessageId={} stage={} code={} status={} stageDurationMs={} totalDurationMs={} causeType={} message={} fallback=none",
                    correlationId, request.clientMessageId(), stage, e.code, e.status, stageDurationMs, totalDurationMs,
                    e.getCause() == null ? e.getClass().getSimpleName() : e.getCause().getClass().getSimpleName(),
                    e.getMessage());
            log.debug("Assistant failure diagnostic", e);
            return new GlobalAnswer(
                    failureMessage(stage, e), "ERROR", List.of(), e.code,
                    false, routing.intent().name(), "RAG", failureMessage(stage, e), List.of(), 0
            );
        }
    }

    private static String failureMessage(String stage, AssistantFailure e) {
        if ("internal_limit".equals(stage)) return "EduRepo đã đạt hạn mức hỏi nội bộ.";
        if ("retrieval".equals(stage)) return "Không thể truy xuất nội dung tài liệu để trả lời.";
        if ("citation_validation".equals(stage)) return "Câu trả lời AI chưa vượt qua kiểm tra trích dẫn.";
        return switch (e.code) {
            case "PROVIDER_NOT_CONFIGURED" -> "OpenAI chưa được cấu hình. Vui lòng liên hệ quản trị viên.";
            case "PROVIDER_AUTH" -> "Khóa OpenAI không hợp lệ hoặc không có quyền dùng model.";
            case "PROVIDER_NOT_FOUND" -> "Model hoặc endpoint OpenAI không khả dụng.";
            case "PROVIDER_QUOTA" -> "Tài khoản OpenAI đã hết quota.";
            case "PROVIDER_RATE_LIMIT", "PROVIDER_BUSY" -> "OpenAI đang giới hạn tốc độ. Vui lòng thử lại sau.";
            case "QUESTION_TOO_LONG" -> "Câu hỏi quá dài. Vui lòng rút gọn trước khi gửi.";
            case "HISTORY_TOO_LONG", "CONTEXT_TOO_LONG" -> "Dữ liệu gửi tới OpenAI vượt giới hạn an toàn.";
            case "PROVIDER_CONNECT_TIMEOUT" -> "Không thể thiết lập kết nối đến dịch vụ AI đúng hạn.";
            case "PROVIDER_TIMEOUT" -> "Kết nối AI đã quá thời gian chờ.";
            case "PROVIDER_NETWORK_ERROR" -> "Lỗi kết nối mạng đến dịch vụ AI. Vui lòng thử lại sau.";
            case "PROVIDER_SERVER_ERROR", "PROVIDER_UNAVAILABLE" -> "Nhà cung cấp AI đang tạm thời không khả dụng. Vui lòng thử lại sau.";
            case "PROVIDER_EMPTY", "PROVIDER_INVALID_RESPONSE", "PROVIDER_INCOMPLETE" -> "AI trả về nội dung chưa hợp lệ.";
            default -> "AI hiện chưa thể trả lời câu hỏi.";
        };
    }

    private String persistGlobalExchange(long owner, Ask request, String answer, String code) {
        if (owner <= 0) return request.sessionId();
        try {
            return conversations.saveStandaloneGlobal(owner, request.sessionId(), request.clientMessageId(),
                    request.question(), answer, code);
        } catch (RuntimeException e) {
            log.warn("Unable to persist global assistant exchange: {}", e.getMessage());
            log.debug("Global assistant exchange persistence failure", e);
            return request.sessionId();
        }
    }

    private GlobalAnswer persistCatalog(long owner, Ask request, GlobalAnswer answer) {
        if (owner > 0 && answer.documents() != null && !answer.documents().isEmpty()) {
            try {
                conversations.saveStandaloneCatalog(owner, request.clientMessageId(), request.question(), answer.answer(), answer.documents().getFirst().id());
            } catch (RuntimeException e) {
                log.warn("Unable to persist catalog assistant history: {}", e.getMessage());
                log.debug("Catalog assistant history persistence failure", e);
            }
        }
        return answer;
    }
}
