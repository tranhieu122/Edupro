package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.GroundedAnswerValidator;
import com.hieu.edurepo.assistant.retrieval.ScopedRetrievalService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.model.TextLanguage;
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
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Điều phối luồng hỏi đáp: owner, idempotency, rate limit, intent routing,
 * ưu tiên database MySQL trực tiếp, retrieval nội bộ và gọi OpenAI khi cần thiết.
 * Transaction không được giữ trong thời gian gọi provider.
 */
@Service
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);
    private static final tools.jackson.databind.ObjectMapper HISTORY_JSON = tools.jackson.databind.json.JsonMapper.builder().build();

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
    private com.hieu.edurepo.assistant.memory.LongTermMemoryService longTermMemoryService;
    private com.hieu.edurepo.assistant.memory.AdaptiveMemoryFeedbackService adaptiveFeedbackService;
    private com.hieu.edurepo.assistant.cache.AiResponseCacheService aiResponseCache;
    private com.hieu.edurepo.moderation.ContentModerationService contentModerationService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setContentModerationService(com.hieu.edurepo.moderation.ContentModerationService contentModerationService) {
        this.contentModerationService = contentModerationService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAiResponseCache(com.hieu.edurepo.assistant.cache.AiResponseCacheService aiResponseCache) {
        this.aiResponseCache = aiResponseCache;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLongTermMemoryService(com.hieu.edurepo.assistant.memory.LongTermMemoryService longTermMemoryService) {
        this.longTermMemoryService = longTermMemoryService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAdaptiveFeedbackService(com.hieu.edurepo.assistant.memory.AdaptiveMemoryFeedbackService adaptiveFeedbackService) {
        this.adaptiveFeedbackService = adaptiveFeedbackService;
    }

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
        String q = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        List<Session> rows;
        if (q.isEmpty()) {
            rows = store.query("""
                    select s.* from assistant_sessions s where s.owner_id=?
                    and exists (select 1 from assistant_messages m where m.session_id=s.id)
                    order by coalesce(s.is_pinned, false) desc, s.updated_at desc, s.id limit 21 offset ?
                    """, AssistantStore.SESSION, owner, page * 20);
        } else {
            String pattern = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            rows = store.query("""
                    select s.* from assistant_sessions s where s.owner_id=?
                    and exists (select 1 from assistant_messages m where m.session_id=s.id)
                    and (
                        lower(s.title) like ? escape '!'
                        or exists (
                            select 1 from assistant_messages m2
                            where m2.session_id=s.id and lower(m2.content) like ? escape '!'
                        )
                    )
                    order by coalesce(s.is_pinned, false) desc, s.updated_at desc, s.id limit 21 offset ?
                    """, AssistantStore.SESSION, owner, pattern, pattern, page * 20);
        }
        return new Page<>(rows.stream().limit(20).map(this::view).toList(), page, rows.size() > 20);
    }

    public SessionView session(long owner, String id) {
        enabled();
        return view(store.session(id, owner, false));
    }

    /** Owner and scope are checked even for independent questions and before routing. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.MemoryConsolidationService contextMemories;

    private String currentHistoricalContext(long owner, String text) {
        return contextMemories == null ? text : contextMemories.filterHistoricalContext(owner, text);
    }

    public List<String> globalQuestions(long owner, String id, String clientMessageId) {
        validateGlobalSession(owner, id);
        var questions = store.query("""
                select u.* from assistant_messages u
                where u.session_id=? and u.role='USER' and u.status='COMPLETED'
                and exists (select 1 from assistant_messages a where a.session_id=u.session_id
                    and a.sequence_number=u.sequence_number+1 and a.role='ASSISTANT' and a.status='COMPLETED'
                    and coalesce(a.code,'ANSWER') not in ('NO_EVIDENCE','PROCESSING_FAILED','DATABASE_ERROR'))
                and (u.client_message_id is null or ? is null or u.client_message_id<>?)
                order by u.sequence_number desc limit ?
                """, AssistantStore.MESSAGE, id, clientMessageId, clientMessageId, properties.getConversationalHistoryTurns());
        List<String> bounded = new ArrayList<>();
        int remaining = properties.getConversationalHistoryChars();
        for (var message : questions) {
            if (remaining <= 0) break;
            String q = currentHistoricalContext(owner, message.content());
            if (q.isBlank()) continue;
            int length = Math.min(Math.min(2000, q.length()), remaining);
            bounded.add(q.substring(0, length));
            remaining -= length;
        }
        return bounded;
    }

    /** The immediately preceding answer only, never an older research result from another topic. */
    public String latestGlobalResearchAnswer(long owner, String id) {
        validateGlobalSession(owner, id);
        var answers = store.query("""
                select m.* from assistant_messages m
                left join assistant_messages root on root.id=m.parent_message_id and root.session_id=m.session_id
                where m.session_id=? and m.role='ASSISTANT' and m.status='COMPLETED'
                    and coalesce(m.is_active_version,true)=true
                order by coalesce(root.sequence_number,m.sequence_number) desc limit 1
                """, AssistantStore.MESSAGE, id);
        if (answers.isEmpty()) return null;
        var latest = answers.getFirst();
        boolean internalAdvice = "INTERNAL_ADVICE".equals(latest.code())
                || "INTERNAL_ADVICE_FALLBACK".equals(latest.code())
                || "GENERAL_ADVICE_FALLBACK".equals(latest.code());
        if (!internalAdvice && !"WEB_RESEARCH".equals(latest.code())
                && !"HYBRID_RESEARCH".equals(latest.code())) return null;
        if (!internalAdvice && users.findById(owner).filter(u -> u.isEnabled() && u.getDeletedAt() == null
                && AssistantDataAuthorization.hasRole(u, com.hieu.edurepo.enums.RoleName.ADMIN)).isEmpty()) return null;
        String content = latest.content();
        return content.length() > 24000
                ? content.substring(0, 14998) + "\n\n" + content.substring(content.length() - 9000)
                : content;
    }

    // Queries arrive newest first. Reserve the budget for recent turns, then restore reading order.
    static String documentHistory(List<String> questions, int budget) {
        StringBuilder history = new StringBuilder();
        for (String q : questions) {
            if (history.length() >= budget) break;
            String entry = HISTORY_JSON.writeValueAsString(Map.of("speaker", "USER", "text", q)) + "\n";
            if (entry.length() + history.length() <= budget) history.insert(0, entry);
        }
        return history.toString();
    }

    static String documentTopic(String question, List<String> questions) {
        if (!ConversationalQueryResolver.refersToHistory(question) || questions.isEmpty()) return "";
        return questions.stream().filter(q -> !ConversationalQueryResolver.refersToHistory(q))
                .findFirst().orElse(questions.getFirst());
    }

    public record GlobalTurn(String userQuestion, String assistantAnswer, String assistantCode) {}

    /**
     * Lấy tối đa {@code maxTurns} cặp (câu hỏi USER, phản hồi ASSISTANT) gần nhất trong phiên global hiện tại
     * (theo thứ tự thời gian từ cũ đến mới) để phục vụ Context Awareness, Coreference Resolution và AI Tutor Mode.
     */
    public List<GlobalTurn> recentGlobalTurns(long owner, String id, int maxTurns) {
        if (owner <= 0 || id == null || id.isBlank() || maxTurns <= 0) return List.of();
        validateGlobalSession(owner, id);
        int msgLimit = Math.min(20, maxTurns * 2 + 2);
        var messages = store.query("""
                select m.* from assistant_messages m
                left join assistant_messages root on root.id=m.parent_message_id and root.session_id=m.session_id
                where m.session_id=? and m.status='COMPLETED'
                    and coalesce(m.is_active_version,true)=true
                order by coalesce(root.sequence_number,m.sequence_number) desc limit ?
                """, AssistantStore.MESSAGE, id, msgLimit);
        if (messages.isEmpty()) return List.of();
        List<Message> chronological = new ArrayList<>(messages);
        java.util.Collections.reverse(chronological);

        List<GlobalTurn> turns = new ArrayList<>();
        String pendingUser = null;
        for (Message m : chronological) {
            if ("USER".equalsIgnoreCase(m.role())) {
                pendingUser = m.content();
            } else if ("ASSISTANT".equalsIgnoreCase(m.role())) {
                String ans = m.content() != null ? m.content() : "";
                if (ans.length() > 6000) {
                    ans = ans.substring(0, 4200) + "\n...\n" + ans.substring(ans.length() - 1500);
                }
                if (com.hieu.edurepo.assistant.memory.MemoryConsolidationService.isControlExchange(m.code())) {
                    pendingUser = null;
                    continue;
                }
                String safeQuestion = currentHistoricalContext(owner, pendingUser != null ? pendingUser : "");
                String safeAnswer = currentHistoricalContext(owner, ans);
                if (!safeQuestion.isBlank() && !safeAnswer.isBlank()) turns.add(new GlobalTurn(safeQuestion, safeAnswer, m.code()));
                pendingUser = null;
            }
        }
        if (turns.size() > maxTurns) {
            return List.copyOf(turns.subList(turns.size() - maxTurns, turns.size()));
        }
        return List.copyOf(turns);
    }

    public void validateGlobalSession(long owner, String id) {
        activeUser(owner);
        if (sessionScope(store.session(id, owner, false)) != ChatScope.GLOBAL) throw AssistantFailure.missing();
    }

    /** Store checklist state in the assistant message itself, so it survives reloads and session changes. */
    public void updateChecklist(long owner, String sessionId, String messageId, int taskIndex, boolean checked) {
        enabled();
        activeUser(owner);
        if (taskIndex < 0 || taskIndex >= 100) throw AssistantFailure.missing();
        tx.executeWithoutResult(status -> {
            var session = store.session(sessionId, owner, true);
            if (sessionScope(session) == ChatScope.DOCUMENT) access.document(session.documentId());
            var messages = store.query("""
                    select * from assistant_messages where id=? and session_id=?
                    and role='ASSISTANT' and status='COMPLETED' for update
                    """, AssistantStore.MESSAGE, messageId, sessionId);
            if (messages.isEmpty()) throw AssistantFailure.missing();
            var message = messages.getFirst();
            if (("WEB_RESEARCH".equals(message.code()) || "HYBRID_RESEARCH".equals(message.code()))
                    && users.findById(owner).filter(u -> u.isEnabled() && u.getDeletedAt() == null
                    && AssistantDataAuthorization.hasRole(u, com.hieu.edurepo.enums.RoleName.ADMIN)).isEmpty())
                throw AssistantFailure.missing();
            String updated = toggleChecklistItem(message.content(), taskIndex, checked);
            if (updated == null) throw AssistantFailure.missing();
            store.update("update assistant_messages set content=? where id=?", updated, messageId);
        });
    }

    static String toggleChecklistItem(String content, int taskIndex, boolean checked) {
        if (content == null || content.length() > 100_000) return null;
        String[] lines = content.split("(?<=\\n)", -1);
        boolean fenced = false;
        String fence = "";
        int seen = 0;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].stripLeading();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                String marker = trimmed.substring(0, 3);
                if (!fenced) { fenced = true; fence = marker; }
                else if (fence.equals(marker)) fenced = false;
                continue;
            }
            if (fenced) continue;
            var item = java.util.regex.Pattern.compile("(?s)^(\\s*(?:[-*+]|\\d+[.)])\\s+\\[)[ xX](\\]\\s+.+)$")
                    .matcher(lines[i]);
            if (!item.matches()) continue;
            if (seen++ != taskIndex) continue;
            lines[i] = item.group(1) + (checked ? "x" : " ") + item.group(2);
            return String.join("", lines);
        }
        return null;
    }

    private SessionView view(Session s) {
        if ("GLOBAL_CORPUS".equalsIgnoreCase(s.scopeType())) {
            return new SessionView(s.id(), s.documentId(), s.title(), "Kho học liệu EduRepo", true, "GLOBAL_CORPUS", s.pinned(), s.updatedAt());
        }
        try {
            var d = access.document(s.documentId());
            return new SessionView(s.id(), s.documentId(), s.title(), d.title(), true, "SINGLE_DOCUMENT", s.pinned(), s.updatedAt());
        } catch (AssistantFailure e) {
            return new SessionView(s.id(), s.documentId(), "Tài liệu không còn khả dụng", "Không còn quyền truy cập", false, "SINGLE_DOCUMENT", s.pinned(), s.updatedAt());
        }
    }

    public SessionView setPinned(long owner, String id, boolean pinned) {
        enabled();
        activeUser(owner);
        return tx.execute(status -> {
            store.session(id, owner, true);
            store.update("update assistant_sessions set is_pinned=?, pinned_at=? where id=? and owner_id=?",
                    pinned, pinned ? LocalDateTime.now() : null, id, owner);
            return view(store.session(id, owner, false));
        });
    }

    public Answer regenerateAnswer(long owner, String sessionId, String messageId, GlobalChatService globalChat) {
        enabled();
        activeUser(owner);
        String requestId = UUID.randomUUID().toString();
        Session session = store.session(sessionId, owner, false);
        Message target = store.query(
                "select * from assistant_messages where id=? and session_id=? and role='ASSISTANT'",
                AssistantStore.MESSAGE, messageId, sessionId).stream().findFirst().orElseThrow(AssistantFailure::missing);
        Message rootAnswer = store.query(
                "select * from assistant_messages where id=? and session_id=? and role='ASSISTANT'",
                AssistantStore.MESSAGE, answerRoot(sessionId, target.id()), sessionId).stream()
                .findFirst().orElseThrow(AssistantFailure::missing);
        Message userPrompt = store.query(
                "select * from assistant_messages where session_id=? and role='USER' and sequence_number<? order by sequence_number desc limit 1",
                AssistantStore.MESSAGE, sessionId, rootAnswer.sequenceNumber()).stream().findFirst().orElseThrow(AssistantFailure::missing);

        String question = userPrompt.content();
        if (question == null || question.isBlank()) {
            throw new AssistantFailure(400, "INVALID_QUESTION", "Không tìm thấy câu hỏi gốc để tạo lại.");
        }

        ChatScope scope = sessionScope(session);

        if (scope == ChatScope.DOCUMENT) {
            long docId = session.documentId();
            access.document(docId);
            int maxHistoryMessages = Math.max(0, properties.getMaxHistoryTurns());
            var previous = maxHistoryMessages == 0 ? List.<Message>of() : store.query("""
                    select m.* from assistant_messages m
                    where m.session_id=? and m.sequence_number<? and m.status='COMPLETED' and m.role='USER'
                    order by m.sequence_number desc limit ?
                    """, AssistantStore.MESSAGE, sessionId, userPrompt.sequenceNumber(), maxHistoryMessages);
            String normalized = question.strip();
            var questions = previous.stream().map(Message::content).toList();
            String history = documentHistory(questions, properties.getMaxHistoryChars());
            var scopedRes = scopedRetrieval.retrieveForDocument(docId, normalized, documentTopic(normalized, questions));
            if (!scopedRes.isUsable()) {
                return saveRegeneratedVersion(sessionId, target, scopedRes.message(), scopedRes.state().name(), null, List.of(), scope, requestId);
            }
            var context = scopedRes.context();
            Index index = scopedRes.index();
            if (index == null || index.documentId() != docId) {
                throw new AssistantFailure(403, "DOCUMENT_SCOPE_VIOLATION", "Chỉ mục không thuộc tài liệu đang hỏi.");
            }
            if (!properties.ready()) {
                throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED", "Chưa cấu hình OpenAI. Quản trị viên cần đặt OPENAI_API_KEY.");
            }
            access.requireCurrent(index);
            ProviderAnswer generated = provider.generate(question.strip(), history, context.text());
            access.requireCurrent(index);

            String finalAnswer = generated.answer();
            List<Source> validatedSources = List.of();
            if ("ANSWER".equals(generated.status())) {
                var validated = new GroundedAnswerValidator(citations).validate(generated, context.chunks());
                finalAnswer = validated.answer();
                validatedSources = buildValidatedDocumentSources(index, context.chunks(), validated.sourceNumbers());
            }
            return saveRegeneratedVersion(sessionId, target, finalAnswer, generated.status(), index.id(), validatedSources, scope, requestId);
        }

        // GLOBAL_CORPUS regeneration without duplicating the USER question in session history
        // Reuse the original request identity so existing idempotent persistence
        // does not create a second USER turn or a separate conversation.
        Ask regenAsk = new Ask(question.strip(), userPrompt.clientMessageId(),
                null, sessionId, "REPOSITORY");
        GlobalAnswer globalAnswer = globalChat.ask(owner, regenAsk);
        return saveRegeneratedVersion(sessionId, target, globalAnswer.answer(),
                globalAnswer.code() != null ? globalAnswer.code() : globalAnswer.status(),
                null, globalAnswer.sources() != null ? globalAnswer.sources() : List.of(), scope, requestId);
    }

    public record AnswerVersion(String id, int number, boolean active) {}

    public List<AnswerVersion> answerVersions(long owner, String sessionId, String messageId) {
        enabled();
        activeUser(owner);
        Session session = store.session(sessionId, owner, false);
        if (sessionScope(session) == ChatScope.DOCUMENT) access.document(session.documentId());
        String rootId = answerRoot(sessionId, messageId);
        return store.query("""
                select id, version_number, is_active_version from assistant_messages
                where session_id=? and role='ASSISTANT' and (id=? or parent_message_id=?)
                order by version_number, sequence_number
                """, (row, n) -> new AnswerVersion(row.getString("id"),
                        row.getInt("version_number"), row.getBoolean("is_active_version")),
                sessionId, rootId, rootId);
    }

    public void activateAnswerVersion(long owner, String sessionId, String messageId, String versionId) {
        enabled();
        activeUser(owner);
        tx.executeWithoutResult(status -> {
            Session session = store.session(sessionId, owner, true);
            if (sessionScope(session) == ChatScope.DOCUMENT) access.document(session.documentId());
            String rootId = answerRoot(sessionId, messageId);
            var selected = store.query("""
                    select * from assistant_messages where id=? and session_id=? and role='ASSISTANT'
                    and (id=? or parent_message_id=?)
                    """, AssistantStore.MESSAGE, versionId, sessionId, rootId, rootId);
            if (selected.isEmpty()) throw AssistantFailure.missing();
            Message version = selected.getFirst();
            if (version.indexId() != null) access.requireCurrent(store.index(version.indexId()));
            store.update("""
                    update assistant_messages set is_active_version=false
                    where session_id=? and role='ASSISTANT' and (id=? or parent_message_id=?)
                    """, sessionId, rootId, rootId);
            store.update("update assistant_messages set is_active_version=true where id=? and session_id=?",
                    versionId, sessionId);
            store.update("update assistant_sessions set updated_at=? where id=?",
                    LocalDateTime.now(), sessionId);
        });
    }

    private String answerRoot(String sessionId, String messageId) {
        return store.query("""
                select coalesce(parent_message_id,id) as root_id from assistant_messages
                where id=? and session_id=? and role='ASSISTANT'
                """, (row, n) -> row.getString("root_id"), messageId, sessionId)
                .stream().findFirst().orElseThrow(AssistantFailure::missing);
    }

    private List<Source> buildValidatedDocumentSources(Index index, List<Chunk> chunks, List<Integer> numbers) {
        List<Source> list = new ArrayList<>();
        var doc = access.document(index.documentId());
        String filename = index.fileName().toLowerCase(Locale.ROOT);
        boolean checksumOk = access.fileChecksumMatches(index.documentId());
        for (int num : numbers) {
            if (num < 1 || num > chunks.size()) continue;
            Chunk chunk = chunks.get(num - 1);
            Integer page = filename.endsWith(".txt") || filename.endsWith(".docx") ? null : chunk.pageNumber();
            String highlight = CitationValidationService.resolveHighlightStatus(index, chunk, checksumOk);
            List<HighlightBox> boxes = CitationValidationService.resolvePdfHighlightBoxes(index, chunk, checksumOk);
            list.add(new Source(num, doc.title(), index.versionNumber(), page, chunk.section(), chunk.content(),
                    "/view/" + index.documentId() + (page == null ? "" : "#page=" + page),
                    index.documentId(), chunk.id(), index.id(), TextLanguage.detect(chunk.content()), "und",
                    chunk.startOffset(), chunk.endOffset(), chunk.paragraphNumber(), chunk.tableIndex(),
                    chunk.startLine(), chunk.endLine(), chunk.locationType(), chunk.textHash(),
                    highlight, doc.versionId(), chunk.pageWidth(), chunk.pageHeight(), boxes));
        }
        return list;
    }

    private Answer saveRegeneratedVersion(String sessionId, Message previousTarget, String newContent, String code,
                                          String indexId, List<Source> sources, ChatScope scope, String requestId) {
        String newId = UUID.randomUUID().toString();
        String newClientId = "regen_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        tx.executeWithoutResult(status -> {
            String rootId = previousTarget.id();
            List<String> parents = store.query("select parent_message_id from assistant_messages where id=?",
                    (rs, n) -> rs.getString("parent_message_id"), previousTarget.id());
            if (!parents.isEmpty() && parents.getFirst() != null && !parents.getFirst().isBlank()) {
                rootId = parents.getFirst();
            }
            int maxVer = 1;
            List<Integer> vers = store.query(
                    "select coalesce(max(version_number), 1) as v from assistant_messages where session_id=? and (id=? or parent_message_id=?)",
                    (rs, n) -> rs.getInt("v"), sessionId, rootId, rootId);
            if (!vers.isEmpty() && vers.getFirst() != null) maxVer = vers.getFirst();

            store.update("update assistant_messages set is_active_version=false where session_id=? and (id=? or parent_message_id=?)",
                    sessionId, rootId, rootId);

            long nextSeq = store.count("select coalesce(max(sequence_number), 0) + 1 from assistant_messages where session_id=?", sessionId);
            LocalDateTime now = LocalDateTime.now();
            store.update("""
                    insert into assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, code, created_at, parent_message_id, version_number, is_active_version)
                    values (?,?,?,?,?,'COMPLETED',?,?,?,?,?,?,true)
                    """, newId, sessionId, newClientId, "ASSISTANT", nextSeq, newContent, indexId, code, now, rootId, maxVer + 1);
            for (Source source : sources) {
                if (source.chunkId() != null && source.number() > 0) {
                    store.update("insert into assistant_sources(message_id,source_number,chunk_id) values (?,?,?)",
                            newId, source.number(), source.chunkId());
                }
            }
            store.update("update assistant_sessions set next_sequence=?, updated_at=? where id=?", nextSeq + 1, now, sessionId);
        });
        return new Answer(sessionId, newId, "COMPLETED", newContent, sources, code, requestId, scope.name());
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
            store.update("delete from assistant_session_task_states where owner_id=? and session_id=?", owner, id);
            store.update("delete from assistant_sessions where id=?", id);
        });
        if (longTermMemoryService != null) {
            longTermMemoryService.deleteConversationMemory(owner, id);
        }
    }

    public Page<MessageView> messages(long owner, String id, int page) {
        enabled();
        var session = store.session(id, owner, false);
        if (sessionScope(session) == ChatScope.DOCUMENT) access.document(session.documentId());
        String scope = sessionScope(session).name();
        page = boundedPage(page);
        var rows = store.query("""
                select m.* from assistant_messages m
                left join assistant_messages root on root.id=m.parent_message_id and root.session_id=m.session_id
                where m.session_id=? and coalesce(m.is_active_version, true)=true
                order by coalesce(root.sequence_number,m.sequence_number) desc limit 21 offset ?
                """,
                AssistantStore.MESSAGE, id, page * 20);
        boolean webVisible = users.findById(owner).filter(u -> u.isEnabled() && u.getDeletedAt() == null
                && AssistantDataAuthorization.hasRole(u, com.hieu.edurepo.enums.RoleName.ADMIN)).isPresent();
        var visible = new ArrayList<MessageView>();
        for (var m : rows.stream().limit(20).toList()) {
            boolean accessible = !("WEB_RESEARCH".equals(m.code()) || "HYBRID_RESEARCH".equals(m.code())) || webVisible;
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

    /** Append a grounded global exchange to its actual conversation. */
    public String saveGlobalEvidence(long owner, String existingSessionId, String clientMessageId,
                                     String question, String answer, List<Chunk> evidence, boolean includeSources) {
        return saveGlobalEvidenceWithContext(owner, existingSessionId, clientMessageId, question, answer, evidence, includeSources, null);
    }

    public String saveGlobalEvidenceWithContext(long owner, String existingSessionId, String clientMessageId,
                                     String question, String answer, List<Chunk> evidence, boolean includeSources,
                                     java.util.function.Consumer<String> contextWriter) {
        if (owner <= 0 || evidence == null || evidence.isEmpty()) return existingSessionId;
        activeUser(owner);
        return tx.execute(status -> {
            store.jdbc().queryForObject("select id from users where id=? for update", Long.class, owner);
            var firstIndex = store.index(evidence.getFirst().indexId());
            access.document(firstIndex.documentId());
            LocalDateTime now = LocalDateTime.now();
            String id = existingSessionId;
            long sequence = 1;
            if (id != null && !id.isBlank()) {
                var session = store.session(id, owner, true);
                if (sessionScope(session) != ChatScope.GLOBAL) throw AssistantFailure.missing();
                sequence = Math.max(1, session.nextSequence());
            } else {
                id = UUID.randomUUID().toString();
                String title = question.strip().substring(0, Math.min(160, question.strip().length()));
                store.update("insert into assistant_sessions(id,owner_id,document_id,title,scope_type,next_sequence,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                        id, owner, null, title, "GLOBAL_CORPUS", 1, now, now);
            }
            if (!store.query("select * from assistant_messages where session_id=? and client_message_id=? and role='USER'",
                    AssistantStore.MESSAGE, id, clientMessageId).isEmpty()) return id;
            String assistantId = UUID.randomUUID().toString();
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), id, clientMessageId, "USER", sequence, "COMPLETED", question, null, now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at) values (?,?,?,?,?,?,?,?,?)",
                    assistantId, id, UUID.randomUUID().toString(), "ASSISTANT", sequence + 1, "COMPLETED", answer, firstIndex.id(), now);
            if (includeSources) {
                for (int i = 0; i < evidence.size(); i++) {
                    if (answer.contains("[" + (i + 1) + "]"))
                        store.update("insert into assistant_sources(message_id,source_number,chunk_id) values (?,?,?)",
                                assistantId, i + 1, evidence.get(i).id());
                }
            }
            store.update("update assistant_sessions set next_sequence=?,updated_at=? where id=?", sequence + 2, now, id);
            if (contextWriter != null) contextWriter.accept(id);
            return id;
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
        return saveStandaloneGlobalWithContext(owner, existingSessionId, clientMessageId, question, answer, code, null);
    }

    /** Context callback executes only for a new exchange, under the same transaction and row locks. */
    public String saveStandaloneGlobalWithContext(long owner, String existingSessionId, String clientMessageId,
                                       String question, String answer, String code, java.util.function.Consumer<String> contextWriter) {
        if (owner <= 0) return existingSessionId;
        activeUser(owner);
        String safeClientId = (clientMessageId == null || clientMessageId.isBlank())
                ? UUID.randomUUID().toString() : clientMessageId;
        String safeQuestion = question == null || question.isBlank() ? "Tra cứu kho tài liệu" : question.strip();
        String safeAnswer = answer == null ? "" : answer;
        String safeCode = code == null || code.isBlank() ? "ADMIN_INVENTORY_RESULT" : code;
        record SavedExchange(String sessionId, String userMsgId, String assistantMsgId, LocalDateTime savedAt) {}
        SavedExchange saved = tx.execute(status -> {
            store.jdbc().queryForObject("select id from users where id=? for update", Long.class, owner);
            LocalDateTime now = LocalDateTime.now();
            if (existingSessionId != null && !existingSessionId.isBlank()) {
                var existing = store.query(
                        "select * from assistant_sessions where id=? and owner_id=? and scope_type='GLOBAL_CORPUS' for update",
                        AssistantStore.SESSION, existingSessionId, owner);
                if (!existing.isEmpty()) {
                    Session s = existing.getFirst();
                    if (!store.query("select * from assistant_messages where session_id=? and client_message_id=? and role='USER'",
                            AssistantStore.MESSAGE, s.id(), safeClientId).isEmpty()) {
                        return new SavedExchange(s.id(), null, null, now);
                    }
                    long seq = s.nextSequence() <= 0 ? 1 : s.nextSequence();
                    String uId = UUID.randomUUID().toString();
                    String aId = UUID.randomUUID().toString();
                    store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                            uId, s.id(), safeClientId, "USER", seq, "COMPLETED", safeQuestion, null, now, "DIRECT");
                    store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                            aId, s.id(), UUID.randomUUID().toString(), "ASSISTANT", seq + 1, "COMPLETED", safeAnswer, null, now, safeCode);
                    store.update("update assistant_sessions set next_sequence=?,updated_at=? where id=?",
                            seq + 2, now, s.id());
                    if (contextWriter != null) contextWriter.accept(s.id());
                    return new SavedExchange(s.id(), uId, aId, now);
                }
                throw AssistantFailure.missing();
            }
            String sessionId = UUID.randomUUID().toString();
            String title = safeQuestion.substring(0, Math.min(160, safeQuestion.length()));
            String uId = UUID.randomUUID().toString();
            String aId = UUID.randomUUID().toString();
            store.update("insert into assistant_sessions(id,owner_id,document_id,title,scope_type,next_sequence,created_at,updated_at) values (?,?,?,?,?,?,?,?)",
                    sessionId, owner, null, title, "GLOBAL_CORPUS", 3, now, now);
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                    uId, sessionId, safeClientId, "USER", 1, "COMPLETED", safeQuestion, null, now, "DIRECT");
            store.update("insert into assistant_messages(id,session_id,client_message_id,role,sequence_number,status,content,index_id,created_at,code) values (?,?,?,?,?,?,?,?,?,?)",
                    aId, sessionId, UUID.randomUUID().toString(), "ASSISTANT", 2, "COMPLETED", safeAnswer, null, now, safeCode);
            if (contextWriter != null) contextWriter.accept(sessionId);
            return new SavedExchange(sessionId, uId, aId, now);
        });
        if (saved != null && saved.userMsgId() != null && longTermMemoryService != null
                && !"MEMORY_NOT_FOUND".equals(safeCode) && !"CLARIFY".equals(safeCode)) {
            longTermMemoryService.indexExchangeAsync(
                    owner, saved.sessionId(), saved.userMsgId(), saved.assistantMsgId(),
                    safeQuestion, safeAnswer, safeCode, saved.savedAt());
        }
        return saved != null ? saved.sessionId() : existingSessionId;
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
        long started = System.nanoTime();
        try {
            Answer answer = askMeasured(owner, id, request);
            monitoring.recordResponse("DOCUMENT", "NO_EVIDENCE".equals(answer.code()) ? "NO_EVIDENCE" : answer.status(),
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return answer;
        } catch (RuntimeException failure) {
            monitoring.recordResponse("DOCUMENT", "ERROR",
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            throw failure;
        }
    }

    private Answer askMeasured(long owner, String id, Ask request) {
        enabled();
        activeUser(owner);
        if (contentModerationService != null && request != null && request.question() != null) {
            String roleName = "USER";
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getAuthorities() != null) {
                for (var a : auth.getAuthorities()) {
                    if ("ROLE_ADMIN".equals(a.getAuthority())) { roleName = "ADMIN"; break; }
                    if ("ROLE_REVIEWER".equals(a.getAuthority())) roleName = "REVIEWER";
                    else if ("ROLE_SUBMITTER".equals(a.getAuthority()) && !"REVIEWER".equals(roleName)) roleName = "SUBMITTER";
                }
            }
            contentModerationService.moderateChatbotInput(owner > 0 ? owner : null, roleName, "CHATBOT_DOCUMENT", request.question());
        }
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
        if (routing.intent() == QueryIntent.ADMIN_SYSTEM_QUERY) {
            throw new AssistantFailure(403, "ADMIN_GLOBAL_REQUIRED",
                    "Hãy dùng chatbot toàn kho với tài khoản Admin để tra cứu dữ liệu quản trị.");
        }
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
            // Only prior user questions are needed to resolve references. Earlier database answers
            // can contain fields obtained with permissions the account no longer has.
            int maxHistoryMessages = Math.max(0, properties.getMaxHistoryTurns());
            var previous = maxHistoryMessages == 0 ? List.<Message>of() : store.query("""
                select m.* from assistant_messages m where m.session_id=? and m.sequence_number<? and m.status='COMPLETED' and m.role='USER'
                order by m.sequence_number desc limit ?
                """, AssistantStore.MESSAGE, id, message.sequenceNumber() - 1, maxHistoryMessages);
            String normalized = request.question().strip();
            var questions = previous.stream().map(Message::content).toList();
            String history = documentHistory(questions, properties.getMaxHistoryChars());
            boolean followup = ConversationalQueryResolver.refersToHistory(normalized);
            if (followup && questions.isEmpty()) {
                finish(message, index, "Bạn hãy nói rõ khái niệm hoặc phần tài liệu muốn hỏi.", "CLARIFY", List.of(), List.of());
                return answer(store.message(message.id()), requestId);
            }
            String queryForRetrieval = documentTopic(normalized, questions);

            // ---- Document-Scoped Multi-Layer AI Response Cache (L1/L2/L3) ----
            com.hieu.edurepo.assistant.cache.AiResponseCacheService.LookupRequest docCacheReq = null;
            com.hieu.edurepo.assistant.cache.AiResponseCacheService.LookupOutcome docCacheOutcome = null;
            long docGenStartNs = System.nanoTime();
            if (!followup && aiResponseCache != null && index != null && access.current(index)) {
                docCacheReq = new com.hieu.edurepo.assistant.cache.AiResponseCacheService.LookupRequest(
                        normalized, "REPOSITORY", false, false, docId, false, "DOC_" + docId);
                docCacheOutcome = aiResponseCache.lookup(docCacheReq);
                if (docCacheOutcome.hit() && docCacheOutcome.answer() != null) {
                    var cached = docCacheOutcome.answer();
                    finishWithCachedSources(message, index, cached.answer(),
                            "ANSWER".equals(cached.code()) ? null : cached.code(),
                            cached.sources() != null ? cached.sources() : List.of());
                    return answer(store.message(message.id()), requestId);
                }
            }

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
                generated = provider.generate(normalized, history, context.text());
            } catch (AssistantFailure e) {
                log.warn("LLM invocation failed: code={}", e.code);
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
                CitationValidationService.Validated validated;
                try {
                    validated = new GroundedAnswerValidator(citations).validate(generated, context.chunks());
                } catch (AssistantFailure citationFailure) {
                    if (!"INVALID_CITATION".equals(citationFailure.code)) throw citationFailure;
                    log.warn("Assistant citation format rejected; retrying once: sessionRef={} messageRef={}",
                            AssistantMonitoringService.safeId(id), AssistantMonitoringService.safeId(message.id()));
                    access.requireCurrent(index);
                    ProviderAnswer repaired = provider.generate(normalized, citations.repairInstruction(), context.text());
                    access.requireCurrent(index);
                    validated = new GroundedAnswerValidator(citations).validate(repaired, context.chunks());
                }
                String content = validated.answer();
                String retrievalCode = "KEYWORD_FALLBACK".equals(context.retrievalMode())
                        ? "KEYWORD_FALLBACK" : context.partial() ? "PARTIAL_CONTEXT" : null;
                finish(message, index, content, retrievalCode, context.chunks(), validated.sourceNumbers());

                // Store verified document-scoped answer + citations into L1/L2/L3 AI Response Cache
                if (docCacheReq != null && docCacheOutcome != null && aiResponseCache != null) {
                    Message completedMsg = store.message(message.id());
                    List<Source> savedSources = sources(completedMsg);
                    long genMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - docGenStartNs);
                    var cacheable = new GlobalAnswer(
                            content,
                            "ANSWER",
                            savedSources,
                            retrievalCode != null ? retrievalCode : "ANSWER",
                            true,
                            "DOC_" + docId,
                            "DOCUMENT_RAG",
                            content,
                            List.of(),
                            savedSources.size(),
                            generated.provider(),
                            "DOCUMENT",
                            "document_rag",
                            true,
                            1.0d,
                            ChatScope.DOCUMENT.name()
                    );
                    aiResponseCache.store(docCacheReq, docCacheOutcome, cacheable, genMs);
                    aiResponseCache.recordMissEvent(docCacheOutcome, genMs, true);
                }
            }
        } catch (AssistantFailure e) {
            log.error("AssistantFailure in ask: code={}", e.code);
            fail(message, e.code, e.getMessage());
            throw e;
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("Database error in ask: {}", e.getClass().getSimpleName());
            try { fail(message, "DATABASE_ERROR", "Hệ thống cơ sở dữ liệu đang bận. Vui lòng thử lại sau."); }
            catch (RuntimeException ignored) {}
            throw e;
        } catch (Exception e) {
            log.error("Unexpected error in ask: {}", e.getClass().getSimpleName());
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
                        : res.isError() ? res.errorCode() : "USER_WORKFLOW_STATUS";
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
            return createDirectAnswer(s, request, index, mcpDirect.answer(), mcpDirect.code());
        }

        // 0.2. Chào hỏi / xã giao thông thường -> trả lời tức thì, không tìm tài liệu hay gọi LLM
        var smallTalk = AssistantUtilityService.matchSmallTalk(request.question(), ChatScope.DOCUMENT);
        if (smallTalk.isPresent()) {
            return createDirectAnswer(s, request, index, smallTalk.get().text(), smallTalk.get().code());
        }

        // 0.5. Nếu là câu hỏi trạng thái nghiệp vụ cá nhân (trạng thái duyệt tài liệu, đơn xin quyền đăng bài)
        if (routing.intent().isUserWorkflowStatus() && toolRegistry != null) {
            String answer = toolRegistry.formatDirectWorkflowAnswer(owner, routing.params());
            return createDirectAnswer(s, request, index, answer, "USER_WORKFLOW_STATUS");
        }

        // 1. Nếu là FAQ hệ thống -> trả lời tức thì
        if (routing.intent().isGeneralSystem()) {
            String answer = faqService.handle(routing.params().faqTopic());
            return createDirectAnswer(s, request, index, answer, "SYSTEM_FAQ");
        }

        // 2. Nếu là câu hỏi Catalog / Thống kê / Danh mục kho -> truy vấn MySQL trả lời ngay (No LLM)
        if (routing.intent().isCatalog()) {
            String answer = catalogQueryService.handle(routing.params());
            return createDirectAnswer(s, request, index, answer, "CATALOG_RESULT");
        }

        // 3. Nếu là câu hỏi Metadata của tài liệu -> truy vấn MySQL trả lời ngay
        if (routing.intent().isDocumentMetadata()) {
            String answer = metadataService.handle(routing.params());
            return createDirectAnswer(s, request, index, answer, "DOCUMENT_METADATA");
        }

        // 4. Nếu là tóm tắt tài liệu và hệ thống đã có summary/description sẵn có trong DB
        if (routing.intent() == QueryIntent.DOCUMENT_SCOPED_QUESTION
                && routing.params().metadataField() == RoutingResult.MetadataField.SUMMARY) {
            String answer = metadataService.handle(routing.params());
            if (!answer.contains("chưa có phần tóm tắt sẵn có")) {
                return createDirectAnswer(s, request, index, answer, "DOCUMENT_SUMMARY");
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

    private Prepared createDirectAnswer(Session s, Ask request, Index index, String answer, String code) {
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
        boolean admin = AssistantDataAuthorization.hasRole(actor, com.hieu.edurepo.enums.RoleName.ADMIN);
        int limit = admin ? properties.getAdminRequestsPerMinute() : properties.getRequestsPerMinute();
        if (admin && limit == 0) return;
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

    private void finishWithCachedSources(Message message, Index index, String content, String code, List<Source> cachedSources) {
        tx.executeWithoutResult(status -> {
            var sessions = store.query("select * from assistant_sessions where id=? for update", AssistantStore.SESSION, message.sessionId());
            if (sessions.isEmpty() || !message.id().equals(sessions.getFirst().busyMessageId()))
                throw new AssistantFailure(409, "REQUEST_INTERRUPTED", "Lượt hỏi đã hết hạn.");
            if (index != null && access.current(index) && cachedSources != null) {
                for (Source src : cachedSources) {
                    if (src != null && src.chunkId() != null && !src.chunkId().isBlank() && src.number() > 0) {
                        try {
                            store.update("insert into assistant_sources(message_id,source_number,chunk_id) values (?,?,?)",
                                    message.id(), src.number(), src.chunkId());
                        } catch (RuntimeException ignored) {
                            // Skip stale chunk reference if index was rebuilt
                        }
                    }
                }
            }
            store.update("update assistant_messages set content=?,status='COMPLETED',code=? where id=? and status='PENDING'",
                    content, code, message.id());
            release(message);
        });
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
                and m.sequence_number=u.sequence_number+1
            where s.owner_id=? and u.client_message_id=? and m.role='ASSISTANT'
            order by m.sequence_number desc limit 1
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
        if (adaptiveFeedbackService != null) {
            try {
                adaptiveFeedbackService.onAssistantMessageFeedback(owner, messageId, rating);
            } catch (Exception ignored) {
                // Adaptive feedback propagation never fails the user's feedback submission
            }
        }
    }

    private static int boundedPage(int page) {
        if (page < 0 || page > 10000) throw new AssistantFailure(400, "INVALID_PAGE", "Trang không hợp lệ.");
        return page;
    }

    private static ChatScope sessionScope(Session session) {
        return "GLOBAL_CORPUS".equalsIgnoreCase(session.scopeType()) ? ChatScope.GLOBAL : ChatScope.DOCUMENT;
    }
}
