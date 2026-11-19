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

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService) {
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
    }

    public GlobalAnswer ask(long owner, Ask request) {
        String question = request.question().strip();
        String correlationId = Optional.ofNullable(MDC.get("requestId")).orElse("unavailable");

        // 1. Phân loại ý định câu hỏi bằng Intent Router
        RoutingResult routing = router.route(question, ChatScope.GLOBAL, null);
        log.info("Assistant routing: requestId={} clientMessageId={} scope={} intent={} rule={}",
                correlationId, request.clientMessageId(), ChatScope.GLOBAL, routing.intent(), routing.matchedRule());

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

        // 4. Nếu là câu hỏi RAG trên toàn bộ kho (Chỉ câu hỏi cần AI mới kiểm tra hạn mức & gọi Gemini)
        String stage = "internal_limit";
        try {
            conversations.consumeStandalone(owner);
            stage = "retrieval";
            var context = retrieval.retrieveAny(question, "");
            var retrievedDocumentIds = context.chunks().stream()
                    .map(chunk -> store.index(chunk.indexId()).documentId()).distinct().toList();
            log.info("Assistant retrieval: requestId={} clientMessageId={} chunks={} chunkIds={} documentIds={} mode={}",
                    correlationId, request.clientMessageId(), context.chunks().size(),
                    context.chunks().stream().map(Chunk::id).toList(), retrievedDocumentIds,
                    retrieval.runtimeMode());
            if (context.chunks().isEmpty()) {
                return new GlobalAnswer(
                        "Tôi chưa tìm thấy đủ thông tin về " + question + " trong các tài liệu hiện có.",
                        "NO_EVIDENCE", List.of(), "NO_EVIDENCE", true, routing.intent().name(),
                        "RETRIEVAL", "Chưa có đoạn tài liệu đủ liên quan để trả lời.", List.of(), 0);
            }

            stage = "provider";
            var generated = provider.generate(question, "", context.text());
            log.info("Assistant result status={} questionLanguage={} provider={}", generated.status(), TextLanguage.detect(question), generated.provider());
            if (!"ANSWER".equals(generated.status())) {
                String answer = "CLARIFY".equals(generated.status())
                        ? "Bạn hãy nêu rõ khái niệm hoặc chủ đề muốn tìm trong kho tài liệu."
                        : "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác. Bạn thử hỏi cụ thể hơn hoặc chọn một tài liệu để mình tìm kỹ hơn nhé.";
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
            var validated = citations.validate(generated.answer(), context.chunks());
            var sources = new ArrayList<Source>();
            for (int number : validated.sourceNumbers()) {
                Chunk chunk = context.chunks().get(number - 1);
                Index index = store.index(chunk.indexId());
                access.requireCurrent(index);
                var document = access.document(index.documentId());
                sources.add(new Source(number, document.title(), index.versionNumber(), chunk.pageNumber(), chunk.section(), chunk.content(),
                        "/view/" + index.documentId() + (chunk.pageNumber() == null ? "" : "#page=" + chunk.pageNumber())));
            }

            String answer = validated.answer();
            log.info("Assistant generation: requestId={} clientMessageId={} scope={} retrieval={} provider={} sourceDocumentIds={} grounded={} confidence={}",
                    correlationId, request.clientMessageId(), ChatScope.GLOBAL, retrieval.runtimeMode(),
                    generated.provider(), retrievedDocumentIds, generated.grounded(), generated.confidence());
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
            return new GlobalAnswer(answer, "ANSWER", List.copyOf(sources), context.partial() ? "PARTIAL_CONTEXT" : null,
                    true, routing.intent().name(), generated.provider(), answer, List.of(), 0,
                    generated.provider(), generated.difficulty(), generated.routeReason(), true, generated.confidence(),
                    ChatScope.GLOBAL.name());
        } catch (AssistantFailure e) {
            log.warn("Assistant failure: requestId={} clientMessageId={} stage={} code={} status={} causeType={} message={} fallback=none",
                    correlationId, request.clientMessageId(), stage, e.code, e.status,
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
            case "PROVIDER_NOT_CONFIGURED" -> "AI chưa được cấu hình để trả lời.";
            case "PROVIDER_AUTH" -> "AI từ chối xác thực hoặc quyền truy cập.";
            case "PROVIDER_NOT_FOUND" -> "Model hoặc endpoint AI không khả dụng.";
            case "PROVIDER_QUOTA" -> "AI đã đạt giới hạn tốc độ hoặc quota.";
            case "PROVIDER_TIMEOUT" -> "Kết nối AI đã quá thời gian chờ.";
            case "PROVIDER_SERVER_ERROR", "PROVIDER_UNAVAILABLE" -> "Nhà cung cấp AI đang tạm thời không khả dụng. Vui lòng thử lại sau.";
            case "PROVIDER_EMPTY", "PROVIDER_INVALID_RESPONSE", "PROVIDER_INCOMPLETE" -> "AI trả về nội dung chưa hợp lệ.";
            default -> "AI hiện chưa thể trả lời câu hỏi.";
        };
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
