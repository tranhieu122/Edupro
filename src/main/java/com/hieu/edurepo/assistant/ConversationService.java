package com.hieu.edurepo.assistant;

import java.time.LocalDateTime;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.hieu.edurepo.assistant.mcp.EduRepoMcpClient;
import com.hieu.edurepo.assistant.mcp.McpAnswerFormatter;
import com.hieu.edurepo.assistant.mcp.McpBusinessToolExecutor;
import com.hieu.edurepo.assistant.mcp.McpModels.McpException;
import com.hieu.edurepo.repository.UserRepository;
import static com.hieu.edurepo.assistant.AssistantData.*;

/**
 * Điều phối luồng hỏi đáp: owner, idempotency, rate limit, intent routing,
 * ưu tiên database MySQL trực tiếp, retrieval nội bộ và gọi OpenAI khi cần thiết.
 * Transaction không được giữ trong thời gian gọi provider.
 */
@Service
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    private final AssistantStore store;
    private final AssistantAccessPolicy access;
    private final AssistantIndexService indexes;
    private final ChatGenerationProvider provider;
    private final CitationValidationService citations;
    private final AssistantProperties properties;
    private final UserRepository users;
    private final TransactionTemplate tx;

    private final AssistantQueryRouter router;
    private final CatalogQueryService catalogQueryService;
    private final DocumentMetadataService metadataService;
    private final SystemFaqService faqService;
    private final ScopedRetrievalService scopedRetrieval;
    private final SourceTranslationService sourceTranslation;
    private final AssistantToolRegistry toolRegistry;
    private final AssistantMonitoringService monitoring;
    private final EduRepoMcpClient mcpClient;

    public ConversationService(AssistantStore store, AssistantAccessPolicy access, AssistantIndexService indexes,
                               ChatGenerationProvider provider,
                               CitationValidationService citations, AssistantProperties properties,
                               UserRepository users, PlatformTransactionManager manager,
                               AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                               DocumentMetadataService metadataService, SystemFaqService faqService,
                               ScopedRetrievalService scopedRetrieval,
                               SourceTranslationService sourceTranslation,
                               AssistantToolRegistry toolRegistry) {
        this(store, access, indexes, provider, citations, properties, users, manager, router,
                catalogQueryService, metadataService, faqService, scopedRetrieval, sourceTranslation,
                toolRegistry, AssistantMonitoringService.noop(), null);
    }

    public ConversationService(AssistantStore store, AssistantAccessPolicy access, AssistantIndexService indexes,
                               ChatGenerationProvider provider,
                               CitationValidationService citations, AssistantProperties properties,
                               UserRepository users, PlatformTransactionManager manager,
                               AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                               DocumentMetadataService metadataService, SystemFaqService faqService,
                               ScopedRetrievalService scopedRetrieval,
                               SourceTranslationService sourceTranslation,
                               AssistantToolRegistry toolRegistry,
                               AssistantMonitoringService monitoring) {
        this(store, access, indexes, provider, citations, properties, users, manager, router,
                catalogQueryService, metadataService, faqService, scopedRetrieval, sourceTranslation,
                toolRegistry, monitoring, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ConversationService(AssistantStore store, AssistantAccessPolicy access, AssistantIndexService indexes,
                               ChatGenerationProvider provider,
                               CitationValidationService citations, AssistantProperties properties,
                               UserRepository users, PlatformTransactionManager manager,
                               AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                               DocumentMetadataService metadataService, SystemFaqService faqService,
                               ScopedRetrievalService scopedRetrieval,
                               SourceTranslationService sourceTranslation,
                               @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantToolRegistry toolRegistry,
                               @org.springframework.beans.factory.annotation.Autowired(required = false) AssistantMonitoringService monitoring,
                               @org.springframework.beans.factory.annotation.Autowired(required = false) EduRepoMcpClient mcpClient) {
        this.store = store;
        this.access = access;
        this.indexes = indexes;
        this.provider = provider;
        this.citations = citations;
        this.properties = properties;
        this.users = users;
        this.tx = new TransactionTemplate(manager);
        this.router = router;
        this.catalogQueryService = catalogQueryService;
        this.metadataService = metadataService;
        this.faqService = faqService;
        this.scopedRetrieval = scopedRetrieval;
        this.sourceTranslation = sourceTranslation;
        this.toolRegistry = toolRegistry;
        this.monitoring = monitoring != null ? monitoring : AssistantMonitoringService.noop();
        this.mcpClient = mcpClient;
    }

    private void enabled() {
        if (!properties.isEnabled()) throw new AssistantFailure(503, "DISABLED", "Chatbot đang tắt.");
    }

    private void activeUser(long owner) {
        var user = users.findById(owner).orElseThrow(AssistantFailure::missing);
        if (!user.isEnabled() || user.getDeletedAt() != null)
            throw new AssistantFailure(401, "SESSION_EXPIRED", "Phiên đăng nhập không còn hiệu lực.");
    }

    public SessionView create(long owner, long documentId) {
        enabled();
        return tx.execute(status -> {
            var doc = access.document(documentId);
            indexes.enqueue(documentId, false);
            String id = UUID.randomUUID().toString();
            String title = doc.title().substring(0, Math.min(160, doc.title().length()));
            store.update("insert into assistant_sessions(id,owner_id,document_id,title,created_at,updated_at) values (?,?,?,?,?,?)",
                    id, owner, documentId, title, LocalDateTime.now(), LocalDateTime.now());
            return view(store.session(id, owner, false));
        });
    }

    public Page<SessionView> sessions(long owner, int page, String search) {
        enabled();
        page = boundedPage(page);
        String pattern = "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        var rows = store.query("""
                select s.* from assistant_sessions s where s.owner_id=? and s.title like ? escape '!'
                and exists (select 1 from assistant_messages m where m.session_id=s.id)
                order by s.updated_at desc, s.id limit 21 offset ?
                """, AssistantStore.SESSION, owner, pattern, page * 20);
        return new Page<>(rows.stream().limit(20).map(this::view).toList(), page, rows.size() > 20);
    }

    public SessionView session(long owner, String id) {
        enabled();
        return view(store.session(id, owner, false));
    }

    private SessionView view(Session s) {
        if ("GLOBAL_CORPUS".equalsIgnoreCase(s.scopeType())) {
            return new SessionView(s.id(), s.documentId(), s.title(), "Kho học liệu EduRepo", true, "GLOBAL_CORPUS");
        }
        try {
            var d = access.document(s.documentId());
            return new SessionView(s.id(), s.documentId(), s.title(), d.title(), true, "SINGLE_DOCUMENT");
        } catch (AssistantFailure e) {
            return new SessionView(s.id(), s.documentId(), "Tài liệu không còn khả dụng", "Không còn quyền truy cập", false, "SINGLE_DOCUMENT");
        }
    }

    public void rename(long owner, String id, String title) {
        tx.executeWithoutResult(status -> {
            var s = store.session(id, owner, true);
            if (sessionScope(s) == ChatScope.DOCUMENT) access.document(s.documentId());
            store.update("update assistant_sessions set title=?,updated_at=? where id=?", title.strip(), LocalDateTime.now(), id);
        });
    }

    public void delete(long owner, String id) {
        tx.executeWithoutResult(status -> {
            var s = store.session(id, owner, true);
            requireIdle(s);
            store.update("delete from assistant_sessions where id=?", id);
        });
    }

    public Page<MessageView> messages(long owner, String id, int page) {
        enabled();
        var session = store.session(id, owner, false);
        if (sessionScope(session) == ChatScope.DOCUMENT) access.document(session.documentId());
        String scope = sessionScope(session).name();
        page = boundedPage(page);
        var rows = store.query("select * from assistant_messages where session_id=? order by sequence_number desc limit 21 offset ?",
                AssistantStore.MESSAGE, id, page * 20);
        var visible = new ArrayList<MessageView>();
        for (var m : rows.stream().limit(20).toList()) {
            boolean accessible = true;
            List<Source> msgSources = List.of();
            try {
                if (m.indexId() != null && !indexes.isCurrentActive(store.index(m.indexId()))) {
                    accessible = false;
                } else if ("ASSISTANT".equals(m.role())) {
                    msgSources = sources(m);
                }
            } catch (AssistantFailure staleOrDenied) {
                accessible = false;
            }
            visible.add(new MessageView(m.id(), m.clientMessageId(), m.role(), m.sequenceNumber(), m.status(),
                    accessible ? m.content() : "Nội dung thuộc phiên bản cũ, không còn khả dụng.",
                    accessible ? m.code() : "SOURCE_UNAVAILABLE",
                    msgSources, scope,
                    accessible ? m.feedback() : null));
        }
        Collections.reverse(visible);
        return new Page<>(visible, page, rows.size() > 20);
    }

    /** Persist a global-corpus exchange so it appears in the user's conversation history. */
    public void saveStandalone(long owner, String clientMessageId, String question, String answer,
                               List<Chunk> evidence, long documentId) {
        saveStandalone(owner, clientMessageId, question, answer, evidence, documentId, true);
    }

    public void saveStandalone(long owner, String clientMessageId, String question, String answer,
                               List<Chunk> evidence, long documentId, boolean includeSources) {
        if (owner <= 0 || evidence == null || evidence.isEmpty()) return;
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            var doc = access.document(documentId);
            var firstIndex = store.index(evidence.getFirst().indexId());
            String sessionId = UUID.randomUUID().toString();
            LocalDateTime now = LocalDateTime.now();
            String title = question == null ? "Tra cứu kho học liệu" : question.strip();
            if (title.isBlank()) title = "Tra cứu kho học liệu";
            title = title.substring(0, Math.min(160, title.length()));
            store.update("insert into assistant_sessions(id,owner_id,document_id,title,scope_type,next_sequence,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                    sessionId, owner, doc.id(), title, "GLOBAL_CORPUS", 3, now, now);
            String userMessageId = UUID.randomUUID().toString();
            String assistantMessageId = UUID.randomUUID().toString();
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    userMessageId, sessionId, clientMessageId, "USER", 1, "COMPLETED", question, firstIndex.id(), now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    assistantMessageId, sessionId, UUID.randomUUID().toString(), "ASSISTANT", 2, "COMPLETED", answer,
                    firstIndex.id(), now);
            int sourceNumber = 1;
            if (includeSources) {
                for (Chunk chunk : evidence) {
                    if (answer.contains("[" + sourceNumber + "]")) {
                        store.update("insert into assistant_sources(message_id,source_number,chunk_id) values (?,?,?)",
                                assistantMessageId, sourceNumber, chunk.id());
                    }
                    sourceNumber++;
                }
            }
        });
    }

    public void saveStandaloneCatalog(long owner, String clientMessageId, String question, String answer, long documentId) {
        if (owner <= 0) return;
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            if (store.count("select count(*) from documents where id=? and status='PUBLISHED'", documentId) != 1)
                throw AssistantFailure.missing();
            String sessionId = UUID.randomUUID().toString();
            LocalDateTime now = LocalDateTime.now();
            String title = question == null || question.isBlank() ? "Tra cứu kho học liệu" : question.strip();
            title = title.substring(0, Math.min(160, title.length()));
            store.update("insert into assistant_sessions(id,owner_id,document_id,title,scope_type,next_sequence,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                    sessionId, owner, documentId, title, "GLOBAL_CORPUS", 3, now, now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), sessionId, clientMessageId, "USER", 1, "COMPLETED", question, null, now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), sessionId, UUID.randomUUID().toString(), "ASSISTANT", 2, "COMPLETED", answer, null, now);
        });
    }

    /**
     * Lưu hoặc nối tiếp lượt hỏi đáp tra cứu/thống kê kho (GLOBAL_CORPUS, không cần document_id)
     * để giữ nguyên phiên chat và nội dung khi người dùng F5.
     */
    public String saveStandaloneGlobal(long owner, String existingSessionId, String clientMessageId,
                                       String question, String answer, String code) {
        if (owner <= 0) return existingSessionId;
        activeUser(owner);
        String safeClientId = (clientMessageId == null || clientMessageId.isBlank())
                ? UUID.randomUUID().toString() : clientMessageId;
        String safeQuestion = question == null || question.isBlank() ? "Tra cứu kho tài liệu" : question.strip();
        String safeAnswer = answer == null ? "" : answer;
        String safeCode = code == null || code.isBlank() ? "ADMIN_INVENTORY_RESULT" : code;
        return tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            if (existingSessionId != null && !existingSessionId.isBlank()) {
                var existing = store.query(
                        "select * from assistant_sessions where id=? and owner_id=? and scope_type='GLOBAL_CORPUS' for update",
                        AssistantStore.SESSION, existingSessionId, owner);
                if (!existing.isEmpty()) {
                    Session s = existing.getFirst();
                    long seq = s.nextSequence() <= 0 ? 1 : s.nextSequence();
                    store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                            UUID.randomUUID().toString(), s.id(), safeClientId, "USER", seq, "COMPLETED", safeQuestion, null, now, "DIRECT");
                    store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                            UUID.randomUUID().toString(), s.id(), UUID.randomUUID().toString(), "ASSISTANT", seq + 1, "COMPLETED", safeAnswer, null, now, safeCode);
                    store.update("update assistant_sessions set next_sequence=?,updated_at=? where id=?",
                            seq + 2, now, s.id());
                    return s.id();
                }
            }
            String sessionId = UUID.randomUUID().toString();
            String title = safeQuestion.substring(0, Math.min(160, safeQuestion.length()));
            store.update("insert into assistant_sessions(id,owner_id,document_id,title,scope_type,next_sequence,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                    sessionId, owner, null, title, "GLOBAL_CORPUS", 3, now, now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), sessionId, safeClientId, "USER", 1, "COMPLETED", safeQuestion, null, now, "DIRECT");
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), sessionId, UUID.randomUUID().toString(), "ASSISTANT", 2, "COMPLETED", safeAnswer, null, now, safeCode);
            return sessionId;
        });
    }

    /**
     * Nối thêm trang kết quả ("Xem thêm") vào tin nhắn ASSISTANT gần nhất của phiên GLOBAL_CORPUS để F5 vẫn giữ đủ danh sách.
     */
    public void appendGlobalAssistantPage(long owner, String sessionId, String appendedMarkdown) {
        if (owner <= 0 || sessionId == null || sessionId.isBlank() || appendedMarkdown == null || appendedMarkdown.isBlank()) {
            return;
        }
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            var existing = store.query(
                    "select * from assistant_sessions where id=? and owner_id=? and scope_type='GLOBAL_CORPUS' for update",
                    AssistantStore.SESSION, sessionId, owner);
            if (existing.isEmpty()) return;
            var latestAssistant = store.query(
                    "select * from assistant_messages where session_id=? and role='ASSISTANT' order by sequence_number desc limit 1",
                    AssistantStore.MESSAGE, sessionId);
            if (latestAssistant.isEmpty()) return;
            Message last = latestAssistant.getFirst();
            String merged = (last.content() == null ? "" : last.content()) + "\n\n---\n\n" + appendedMarkdown;
            store.update("update assistant_messages set content=? where id=?", merged, last.id());
            store.update("update assistant_sessions set updated_at=? where id=?", LocalDateTime.now(), sessionId);
        });
    }

    private record Prepared(Message message, Index index, boolean existing, String directAnswer, String directCode) {}

    public Answer ask(long owner, String id, Ask request) {
        enabled();
        activeUser(owner);
        String requestId = UUID.randomUUID().toString();

        // 1. Phân loại ý định câu hỏi bằng Intent Router
        var sessionEntity = store.session(id, owner, false);
        if (sessionScope(sessionEntity) != ChatScope.DOCUMENT) {
            throw new AssistantFailure(409, "INVALID_CHAT_SCOPE",
                    "Hội thoại này thuộc phạm vi toàn kho. Hãy gửi câu hỏi qua chatbot chung.");
        }
        long docId = sessionEntity.documentId();
        if (request.documentId() != null && request.documentId() != docId) {
            log.warn("Rejected forged document context: scope={}, sessionRef={}, sessionDocumentId={}, requestedDocumentId={}",
                    ChatScope.DOCUMENT, AssistantMonitoringService.safeId(id), docId, request.documentId());
            throw new AssistantFailure(403, "DOCUMENT_SCOPE_VIOLATION",
                    "Phiên hỏi đáp không thuộc tài liệu được yêu cầu.");
        }
        // documentId is trusted because it came from the owner-scoped session,
        // never from the message body or a query parameter.
        RoutingResult routing = router.route(request.question(), ChatScope.DOCUMENT, docId);
        log.info("Assistant routing: scope={}, sessionRef={}, documentId={}, intent={}, rule={}",
                ChatScope.DOCUMENT, AssistantMonitoringService.safeId(id), docId, routing.intent(), routing.matchedRule());

        // 1.5. Xác minh tài liệu & kiểm tra idempotency trước khi gọi MCP ngoài transaction
        access.document(docId);
        var preExisting = store.query(
                "select * from assistant_messages where session_id=? and client_message_id=? order by sequence_number",
                AssistantStore.MESSAGE, id, request.clientMessageId());
        DirectMcpAnswer mcpDirect = preExisting.isEmpty() ? resolveDirectViaMcp(owner, docId, routing) : null;

        // 2. Chuẩn bị session và ghi nhận tin nhắn (xử lý trực tiếp nếu là MCP/DB query hoặc FAQ)
        var prepared = tx.execute(status -> prepare(owner, id, request, routing, mcpDirect));
        if (prepared.existing()) return answer(prepared.message(), requestId);

        Message message = prepared.message();

        // 3. Nếu là câu hỏi có thể giải quyết ngay bằng database/FAQ -> trả lời luôn, KHÔNG gọi LLM
        if (prepared.directAnswer() != null) {
            tx.executeWithoutResult(status -> {
                store.update("update assistant_messages set content=?, status='COMPLETED', code=? where id=?",
                        prepared.directAnswer(), prepared.directCode() != null ? prepared.directCode() : "DIRECT_DB_RESULT", message.id());
                release(message);
            });
            return answer(store.message(message.id()), requestId);
        }

        // 4. Nếu là câu hỏi RAG phân tích nội dung chuyên sâu trong tệp tin
        Index index = prepared.index();
        try {
            // Kiểm tra lịch sử trò chuyện gần nhất trong session theo giới hạn maxHistoryTurns
            int maxHistoryMessages = Math.max(0, properties.getMaxHistoryTurns()) * 2;
            var previous = maxHistoryMessages == 0 ? List.<Message>of() : store.query("""
                select m.* from assistant_messages m where m.session_id=? and m.sequence_number<? and m.status='COMPLETED'
                order by m.sequence_number desc limit ?
                """, AssistantStore.MESSAGE, id, message.sequenceNumber() - 1, maxHistoryMessages);
            var history = new StringBuilder();
            String lastQuestion = "";
            var chronological = new ArrayList<>(previous);
            Collections.reverse(chronological);
            for (var m : chronological) {
                if ("USER".equals(m.role())) lastQuestion = m.content();
                if (history.length() + m.content().length() < properties.getMaxHistoryChars())
                    history.append(m.role()).append(": ").append(m.content()).append('\n');
            }

            String normalized = request.question().strip();
            boolean followup = normalized.toLowerCase(Locale.ROOT).matches("(?s).*(khái niệm đó|nó |bước [0-9]+|phương pháp thứ|giải thích thêm|ví dụ nữa).*");
            if (followup && lastQuestion.isEmpty()) {
                finish(message, index, "Bạn hãy nói rõ khái niệm hoặc phần tài liệu muốn hỏi.", "CLARIFY", List.of(), List.of());
                return answer(store.message(message.id()), requestId);
            }
            String queryForRetrieval = followup ? lastQuestion : "";

            // Trích xuất nội dung CHỈ TRONG ĐÚNG TÀI LIỆU NÀY
            ScopedRetrievalService.ScopedRetrievalResult scopedRes = scopedRetrieval.retrieveForDocument(docId, normalized, queryForRetrieval);

            if (!scopedRes.isUsable()) {
                // Trả về thông báo rõ ràng cho từng trạng thái, không để phát sinh lỗi server
                String reasonCode = scopedRes.state().name();
                finish(message, index, scopedRes.message(), reasonCode, List.of(), List.of());
                return answer(store.message(message.id()), requestId);
            }

            var context = scopedRes.context();
            index = scopedRes.index();
            if (index == null || index.documentId() != docId) {
                throw new AssistantFailure(403, "DOCUMENT_SCOPE_VIOLATION",
                        "Chỉ mục không thuộc tài liệu đang hỏi.");
            }

            // Kiểm tra cấu hình OpenAI trước khi gọi LLM
            if (!properties.ready()) {
                throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED",
                        "Chưa cấu hình OpenAI. Quản trị viên cần đặt OPENAI_API_KEY.");
            }

            // Gọi LLM phân tích và sinh câu trả lời
            activeUser(owner);
            if (index != null) access.requireCurrent(index);
            store.update("update assistant_messages set code='GENERATING' where id=? and status='PENDING'", message.id());

            ProviderAnswer generated;
            try {
                generated = AssistantToolRegistry.withOwner(owner,
                        () -> provider.generate(normalized, history.toString(), context.text()));
            } catch (AssistantFailure e) {
                log.warn("LLM invocation failed: code={}, message={}", e.code, e.getMessage());
                fail(message, e.code, e.getMessage());
                throw e;
            }

            log.info("Assistant generation: scope={}, sessionRef={}, documentId={}, retrieval={}, provider={}, sourceDocumentIds={}",
                    ChatScope.DOCUMENT, AssistantMonitoringService.safeId(id), docId, context.retrievalMode(),
                    generated.provider(), List.of(docId));

            activeUser(owner);
            if (index != null) access.requireCurrent(index);

            log.info("Assistant result status={} messageRef={}", generated.status(), AssistantMonitoringService.safeId(message.id()));
            if (!"ANSWER".equals(generated.status())) {
                String safe = "CLARIFY".equals(generated.status())
                        ? "Bạn hãy nói rõ khái niệm hoặc phần tài liệu muốn hỏi."
                        : "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác. Bạn thử hỏi cụ thể hơn hoặc chọn một tài liệu để mình tìm kỹ hơn nhé.";
                finish(message, index, safe, generated.status(), List.of(), List.of());
            } else {
                boolean usedTool = generated.routeReason() != null && generated.routeReason().contains("tool_calls=");
                if (usedTool && !generated.answer().contains("[S")) {
                    String content = citations.validateToolOnlyAnswer(generated.answer());
                    finish(message, index, content, "TOOL_RESULT", List.of(), List.of());
                } else {
                    var validated = new GroundedAnswerValidator(citations).validate(generated, context.chunks());
                    String content = validated.answer();
                    String retrievalCode = "KEYWORD_FALLBACK".equals(context.retrievalMode())
                            ? "KEYWORD_FALLBACK" : (context.partial() ? "PARTIAL_CONTEXT" : null);
                    finish(message, index, content, retrievalCode, context.chunks(), validated.sourceNumbers());
                }
            }
        } catch (AssistantFailure e) {
            log.error("AssistantFailure in ask: code={}, msg={}", e.code, e.getMessage());
            fail(message, e.code, e.getMessage());
            throw e;
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("Database error in ask: ", e);
            try { fail(message, "DATABASE_ERROR", "Hệ thống cơ sở dữ liệu đang bận. Vui lòng thử lại sau."); }
            catch (RuntimeException ignored) {}
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error in ask: ", e);
            fail(message, "PROCESSING_FAILED", "Không xử lý được câu hỏi. Vui lòng thử lại.");
            throw new AssistantFailure(503, "PROCESSING_FAILED", "Không xử lý được câu hỏi. Vui lòng thử lại.");
        }

        return answer(store.message(message.id()), requestId);
    }

    private record DirectMcpAnswer(String answer, String code) {}

    private DirectMcpAnswer resolveDirectViaMcp(long owner, long docId, RoutingResult routing) {
        if (mcpClient == null || !mcpClient.isEnabled() || owner <= 0) return null;
        if (routing.intent().isUserWorkflowStatus()
                && (routing.params().workflowTopic() == null
                || routing.params().workflowTopic() == RoutingResult.WorkflowTopic.MY_DOCUMENT_REVIEWS)) {
            Map<String, Object> args = new LinkedHashMap<>();
            if (routing.params().documentId() != null && routing.params().documentId() > 0) {
                args.put("documentId", routing.params().documentId());
            }
            args.put("limit", 5);
            try {
                var res = mcpClient.callTool(owner, McpBusinessToolExecutor.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS, args);
                String code = res.isAccessDenied() ? "ACCESS_DENIED"
                        : (res.isError() ? res.errorCode() : "USER_WORKFLOW_STATUS");
                return new DirectMcpAnswer(McpAnswerFormatter.formatMyDocumentReviewStatus(res), code);
            } catch (McpException ex) {
                log.warn("MCP review status failed in document session: code={}", ex.code);
                return new DirectMcpAnswer(McpAnswerFormatter.formatMcpFailure(ex), ex.code);
            }
        }
        if (routing.intent().isDocumentMetadata()
                && EnumSet.of(RoutingResult.MetadataField.INDEX_STATUS,
                        RoutingResult.MetadataField.VERSIONS,
                        RoutingResult.MetadataField.ALL).contains(routing.params().metadataField())) {
            try {
                var res = mcpClient.callTool(owner, McpBusinessToolExecutor.TOOL_GET_DOCUMENT_METADATA,
                        Map.of("documentId", docId));
                return new DirectMcpAnswer(McpAnswerFormatter.formatDocumentMetadata(res),
                        res.isError() ? res.errorCode() : "DOCUMENT_METADATA");
            } catch (McpException ex) {
                log.warn("MCP metadata failed in document session: code={}", ex.code);
                return new DirectMcpAnswer(McpAnswerFormatter.formatMcpFailure(ex), ex.code);
            }
        }
        return null;
    }

    private Prepared prepare(long owner, String id, Ask request, RoutingResult routing, DirectMcpAnswer mcpDirect) {
        store.jdbc().queryForObject("select id from users where id=? for update", Long.class, owner);
        var s = store.session(id, owner, true);
        if (sessionScope(s) != ChatScope.DOCUMENT)
            throw new AssistantFailure(409, "INVALID_CHAT_SCOPE", "Hội thoại không thuộc phạm vi tài liệu.");
        access.document(s.documentId());

        if (s.busyMessageId() != null && (s.busyUntil() == null || s.busyUntil().isBefore(LocalDateTime.now()))) {
            store.update("update assistant_messages set status='FAILED',code='REQUEST_INTERRUPTED',content=? where id=? and status='PENDING'",
                    "Lượt hỏi bị gián đoạn. Bạn có thể gửi lại.", s.busyMessageId());
            store.update("update assistant_sessions set busy_message_id=null,busy_until=null where id=?", id);
            s = store.session(id, owner, true);
        }

        var existing = store.query("select * from assistant_messages where session_id=? and client_message_id=? order by sequence_number",
                AssistantStore.MESSAGE, id, request.clientMessageId());
        if (!existing.isEmpty()) {
            if (!existing.getFirst().content().equals(request.question().strip()))
                throw new AssistantFailure(409, "IDEMPOTENCY_CONFLICT", "Mã yêu cầu đã được dùng cho câu hỏi khác.");
            var reply = existing.getLast();
            if (reply.indexId() != null && !indexes.isCurrentActive(store.index(reply.indexId())))
                throw new AssistantFailure(409, "STALE_SOURCE", "Nguồn trích dẫn thuộc chỉ mục cũ và không còn khả dụng.");
            return new Prepared(reply, null, true, null, null);
        }

        requireIdle(s);

        // Lấy index mới nhất nếu có (có thể chưa READY hoặc null)
        var latestIndexes = store.query(
                "select * from assistant_indexes where document_id=? and scope_type='PUBLIC' order by created_at desc limit 1",
                AssistantStore.INDEX, s.documentId());
        Index index = latestIndexes.isEmpty() ? null : latestIndexes.getFirst();

        // 0. Nếu đã có kết quả trực tiếp từ MCP (được thực thi ngoài DB transaction)
        if (mcpDirect != null) {
            return createDirectAnswer(owner, s, request, index, mcpDirect.answer(), mcpDirect.code());
        }

        // 0.5. Nếu là câu hỏi trạng thái nghiệp vụ cá nhân (trạng thái duyệt tài liệu, đơn xin quyền đăng bài)
        if (routing.intent().isUserWorkflowStatus() && toolRegistry != null) {
            String answer = toolRegistry.formatDirectWorkflowAnswer(owner, routing.params());
            return createDirectAnswer(owner, s, request, index, answer, "USER_WORKFLOW_STATUS");
        }

        // 1. Nếu là FAQ hệ thống -> trả lời tức thì
        if (routing.intent().isGeneralSystem()) {
            String answer = faqService.handle(routing.params().faqTopic());
            return createDirectAnswer(owner, s, request, index, answer, "SYSTEM_FAQ");
        }

        // 2. Nếu là câu hỏi Catalog / Thống kê / Danh mục kho -> truy vấn MySQL trả lời ngay (No LLM)
        if (routing.intent().isCatalog()) {
            String answer = catalogQueryService.handle(routing.params());
            return createDirectAnswer(owner, s, request, index, answer, "CATALOG_RESULT");
        }

        // 3. Nếu là câu hỏi Metadata của tài liệu -> truy vấn MySQL trả lời ngay
        if (routing.intent().isDocumentMetadata()) {
            String answer = metadataService.handle(routing.params());
            return createDirectAnswer(owner, s, request, index, answer, "DOCUMENT_METADATA");
        }

        // 4. Nếu là tóm tắt tài liệu và hệ thống đã có summary/description sẵn có trong DB
        if (routing.intent() == QueryIntent.DOCUMENT_SCOPED_QUESTION
                && routing.params().metadataField() == RoutingResult.MetadataField.SUMMARY) {
            String answer = metadataService.handle(routing.params());
            if (!answer.contains("chưa có phần tóm tắt sẵn có")) {
                return createDirectAnswer(owner, s, request, index, answer, "DOCUMENT_SUMMARY");
            }
        }

        // 5. Nếu là câu hỏi RAG nội dung -> Chuẩn bị trạng thái PENDING
        if (!properties.ready()) {
            throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED",
                    "Chưa cấu hình OpenAI. Quản trị viên cần đặt OPENAI_API_KEY.");
        }
        consumeUsage(owner);
        String userId = UUID.randomUUID().toString(), assistantId = UUID.randomUUID().toString();
        String indexId = index != null ? index.id() : null;

        String insert = "insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)";
        store.update(insert, userId, id, request.clientMessageId(), "USER", s.nextSequence(), "COMPLETED", request.question().strip(), indexId, LocalDateTime.now());
        store.update(insert, assistantId, id, request.clientMessageId(), "ASSISTANT", s.nextSequence() + 1, "PENDING", "", indexId, LocalDateTime.now());
        store.update("update assistant_messages set code='RETRIEVING' where id=?", assistantId);
        store.update("update assistant_sessions set next_sequence=next_sequence+2,busy_message_id=?,busy_until=?,updated_at=? where id=?",
                assistantId, LocalDateTime.now().plusSeconds(properties.getTimeoutSeconds() + 60), LocalDateTime.now(), id);

        return new Prepared(store.message(assistantId), index, false, null, null);
    }

    private Prepared createDirectAnswer(long owner, Session s, Ask request, Index index, String answer, String code) {
        String userId = UUID.randomUUID().toString(), assistantId = UUID.randomUUID().toString();
        // FAQ/catalog/metadata lấy từ DB, không phụ thuộc vào một bản index RAG.
        // Để index_id null giúp lịch sử vẫn đọc được sau khi tài liệu được index lại.
        String indexId = null;

        String insert = "insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)";
        store.update(insert, userId, s.id(), request.clientMessageId(), "USER", s.nextSequence(), "COMPLETED", request.question().strip(), indexId, LocalDateTime.now(), "DIRECT");
        store.update(insert, assistantId, s.id(), request.clientMessageId(), "ASSISTANT", s.nextSequence() + 1, "COMPLETED", answer, indexId, LocalDateTime.now(), code);
        store.update("update assistant_sessions set next_sequence=next_sequence+2,updated_at=? where id=?",
                LocalDateTime.now(), s.id());

        return new Prepared(store.message(assistantId), index, false, answer, code);
    }

    public void consumeStandalone(long owner) {
        enabled();
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            store.jdbc().queryForObject("select id from users where id=? for update", Long.class, owner);
            consumeUsage(owner);
        });
    }

    private void consumeUsage(long owner) {
        var actor = users.findById(owner).orElseThrow(AssistantFailure::missing);
        int limit = properties.getRequestsPerMinute();
        if (AssistantDataAuthorization.hasRole(actor, com.hieu.edurepo.enums.RoleName.ADMIN))
            limit = Math.min(limit, properties.getAdminRequestsPerMinute());
        var usage = store.query("select request_count,window_start from assistant_usage where owner_id=?",
                (r, n) -> Map.entry(r.getInt("request_count"), r.getTimestamp("window_start").toLocalDateTime()), owner);
        boolean reset = usage.isEmpty() || usage.getFirst().getValue().isBefore(LocalDateTime.now().minusMinutes(1));
        if (!reset && usage.getFirst().getKey() >= limit)
            throw new AssistantFailure(429, "RATE_LIMIT", "Bạn hỏi quá nhanh. Vui lòng đợi một phút.");
        if (usage.isEmpty())
            store.update("insert into assistant_usage(owner_id,window_start,request_count) values (?,?,1)", owner, LocalDateTime.now());
        else if (reset)
            store.update("update assistant_usage set window_start=?,request_count=1 where owner_id=?", LocalDateTime.now(), owner);
        else
            store.update("update assistant_usage set request_count=request_count+1 where owner_id=?", owner);
    }

    private void finish(Message message, Index index, String content, String code, List<Chunk> chunks, List<Integer> used) {
        tx.executeWithoutResult(status -> {
            var sessions = store.query("select * from assistant_sessions where id=? for update", AssistantStore.SESSION, message.sessionId());
            if (sessions.isEmpty() || !message.id().equals(sessions.getFirst().busyMessageId()))
                throw new AssistantFailure(409, "REQUEST_INTERRUPTED", "Lượt hỏi đã hết hạn.");
            if (index != null && access.current(index)) {
                for (int number : used) {
                    if (number - 1 >= 0 && number - 1 < chunks.size()) {
                        store.update("insert into assistant_sources(message_id,source_number,chunk_id) values (?,?,?)",
                                message.id(), number, chunks.get(number - 1).id());
                    }
                }
            }
            store.update("update assistant_messages set content=?,status='COMPLETED',code=? where id=? and status='PENDING'",
                    content, code, message.id());
            release(message);
        });
    }

    private void fail(Message message, String code, String safeMessage) {
        tx.executeWithoutResult(status -> {
            store.update("update assistant_messages set status='FAILED',content=?,code=? where id=? and status='PENDING'",
                    safeMessage, code, message.id());
            release(message);
        });
    }

    private void release(Message m) {
        store.update("update assistant_sessions set busy_message_id=null,busy_until=null,updated_at=? where id=? and busy_message_id=?",
                LocalDateTime.now(), m.sessionId(), m.id());
    }

    private void requireIdle(Session s) {
        if (s.busyMessageId() != null && s.busyUntil() != null && s.busyUntil().isAfter(LocalDateTime.now()))
            throw new AssistantFailure(409, "SESSION_BUSY", "Hội thoại đang xử lý câu hỏi trước.");
    }

    private Answer answer(Message m, String requestId) {
        return new Answer(m.sessionId(), m.id(), m.status(), m.content(), sources(m), m.code(), requestId,
                ChatScope.DOCUMENT.name());
    }

    public List<Source> standaloneSources(long owner, String clientMessageId) {
        var messages = store.query("""
            select m.* from assistant_messages m join assistant_sessions s on s.id=m.session_id
            join assistant_messages u on u.session_id=s.id and u.role='USER'
            where s.owner_id=? and u.client_message_id=? and m.role='ASSISTANT'
            order by m.created_at desc limit 1
            """, AssistantStore.MESSAGE, owner, clientMessageId);
        return messages.isEmpty() ? List.of() : sources(messages.getFirst());
    }

    private List<Source> sources(Message message) {
        if (message.indexId() == null) return List.of();
        return store.query("""
            select c.*,s.source_number,i.document_id,i.version_number,d.language_code as document_language from assistant_sources s
            join assistant_chunks c on c.id=s.chunk_id
            join assistant_indexes i on i.id=c.index_id
            join documents d on d.id=i.document_id
            where s.message_id=? order by s.source_number
            """, (r, n) -> {
            var chunk = AssistantStore.CHUNK.mapRow(r, n);
            int number = r.getInt("source_number");
            Index sourceIndex = store.index(chunk.indexId());
            if (!indexes.isCurrentActive(sourceIndex)) {
                monitoring.recordCitation("STALE_SOURCE_REJECTED", message.id(), number, chunk.locationType());
                throw new AssistantFailure(409, "STALE_SOURCE", "Nguồn trích dẫn thuộc chỉ mục cũ và không còn khả dụng.");
            }
            var doc = access.document(r.getLong("document_id"));
            String filename = sourceIndex.fileName().toLowerCase(Locale.ROOT);
            Integer page = filename.endsWith(".txt") || filename.endsWith(".docx") ? null : chunk.pageNumber();
            boolean checksumOk = access.fileChecksumMatches(sourceIndex.documentId());
            String highlight = CitationValidationService.resolveHighlightStatus(sourceIndex, chunk, checksumOk);
            List<HighlightBox> highlightBoxes = CitationValidationService.resolvePdfHighlightBoxes(sourceIndex, chunk, checksumOk);
            monitoring.recordCitation("AVAILABLE".equals(highlight) ? "HIGHLIGHT_AVAILABLE" : "HIGHLIGHT_UNAVAILABLE",
                    message.id(), number, chunk.locationType());
            return new Source(number, doc.title(), r.getInt("version_number"), page, chunk.section(), chunk.content(),
                    "/api/assistant/messages/" + message.id() + "/sources/" + number + "/file" + (page == null ? "" : "#page=" + page),
                    sourceIndex.documentId(), chunk.id(), chunk.indexId(),
                    TextLanguage.resolve("und".equals(r.getString("language_code")) ? TextLanguage.detect(chunk.content()) : r.getString("language_code"), r.getString("document_language")),
                    TextLanguage.resolve("und", r.getString("document_language")),chunk.startOffset(),chunk.endOffset(),
                    chunk.paragraphNumber(),chunk.tableIndex(),chunk.startLine(),chunk.endLine(),chunk.locationType(),
                    chunk.textHash(),highlight,doc.versionId(),chunk.pageWidth(),chunk.pageHeight(),highlightBoxes);
        }, message.id());
    }

    public Source source(long owner, String messageId, int number) {
        Message m;
        Session s;
        try {
            m = store.message(messageId);
            s = store.session(m.sessionId(), owner, false);
            if (sessionScope(s) == ChatScope.DOCUMENT || s.documentId() > 0) {
                access.document(s.documentId());
            }
        } catch (AssistantFailure denied) {
            monitoring.recordCitation("SOURCE_ACCESS_DENIED", messageId, number, "UNKNOWN");
            throw denied;
        }
        return sources(m).stream().filter(source -> source.number() == number).findFirst()
                .orElseThrow(() -> {
                    monitoring.recordCitation("SOURCE_ACCESS_DENIED", messageId, number, "UNKNOWN");
                    return AssistantFailure.missing();
                });
    }

    public Index sourceIndex(long owner, String messageId, int number) {
        source(owner, messageId, number);
        return store.query("""
            select i.* from assistant_sources s
            join assistant_chunks c on c.id=s.chunk_id
            join assistant_indexes i on i.id=c.index_id
            where s.message_id=? and s.source_number=?
            """, AssistantStore.INDEX, messageId, number).stream().findFirst().orElseThrow(AssistantFailure::missing);
    }

    public String translateSource(long owner, String messageId, int number) {
        enabled();
        activeUser(owner);
        Source original = source(owner, messageId, number);
        return sourceTranslation.translate(
                original,
                () -> tx.executeWithoutResult(status -> {
                    store.jdbc().queryForObject("select id from users where id=? for update", Long.class, owner);
                    consumeUsage(owner);
                }),
                () -> source(owner, messageId, number) // Recheck publication/version after the remote call.
        );
    }

    public void feedback(long owner, String messageId, String rating) {
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            var locked = store.query("""
                select m.* from assistant_messages m join assistant_sessions s on s.id=m.session_id
                where m.id=? and s.owner_id=? for update
                """, AssistantStore.MESSAGE, messageId, owner);
            if(locked.isEmpty()) {
                monitoring.recordFeedback("UNAUTHORIZED", messageId, rating);
                throw AssistantFailure.missing();
            }
            var m = locked.getFirst();
            var s = store.session(m.sessionId(), owner, false);
            if (sessionScope(s) == ChatScope.DOCUMENT || s.documentId() > 0) {
                access.document(s.documentId());
            }
            if (!"ASSISTANT".equals(m.role()) || !"COMPLETED".equals(m.status())) {
                monitoring.recordFeedback("INVALID_STATUS", messageId, rating);
                throw new AssistantFailure(409, "FEEDBACK_INVALID_STATUS", "Chỉ có thể đánh giá câu trả lời đã hoàn tất.");
            }
            if (m.indexId() != null && !indexes.isCurrentActive(store.index(m.indexId()))) {
                monitoring.recordFeedback("INVALID_STATUS", messageId, rating);
                throw new AssistantFailure(409, "STALE_SOURCE", "Câu trả lời thuộc chỉ mục cũ, không thể đánh giá.");
            }
            if(m.feedback()!=null) {
                monitoring.recordFeedback("DUPLICATE_409", messageId, rating);
                throw new AssistantFailure(409,"FEEDBACK_ALREADY_SUBMITTED",
                        "Phản hồi cho câu trả lời này đã được ghi nhận.");
            }
            if(store.update("update assistant_messages set feedback=? where id=? and feedback is null", rating, messageId)!=1) {
                monitoring.recordFeedback("DUPLICATE_409", messageId, rating);
                throw new AssistantFailure(409,"FEEDBACK_ALREADY_SUBMITTED","Phản hồi cho câu trả lời này đã được ghi nhận.");
            }
            monitoring.recordFeedback("SUBMITTED", messageId, rating);
        });
    }

    private static int boundedPage(int page) {
        if (page < 0 || page > 10000) throw new AssistantFailure(400, "INVALID_PAGE", "Trang không hợp lệ.");
        return page;
    }

    private static ChatScope sessionScope(Session session) {
        return "GLOBAL_CORPUS".equalsIgnoreCase(session.scopeType()) ? ChatScope.GLOBAL : ChatScope.DOCUMENT;
    }
}
