package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.cache.AiCacheSingleFlight;
import com.hieu.edurepo.assistant.cache.AiResponseCacheService;
import com.hieu.edurepo.assistant.memory.LongTermMemoryService;
import com.hieu.edurepo.assistant.memory.MemoryRetrievalRouter;
import com.hieu.edurepo.assistant.security.ChatInput;

import com.hieu.edurepo.assistant.mcp.AssistantResponseBuilder;
import com.hieu.edurepo.assistant.mcp.AssistantToolRegistry;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.GroundedAnswerValidator;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.QueryIntent;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.model.TextLanguage;
import com.hieu.edurepo.assistant.model.RoutingResult.CatalogSortType;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.mcp.EduRepoMcpClient;
import com.hieu.edurepo.assistant.mcp.McpAnswerFormatter;
import com.hieu.edurepo.assistant.mcp.McpBusinessToolExecutor;
import com.hieu.edurepo.assistant.mcp.McpModels.McpException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.util.*;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/**
 * Hỏi nhanh trên toàn bộ kho tài liệu EduRepo.
 * Tự động phân loại: câu hỏi thống kê/danh mục/tìm kiếm xử lý 100% qua MySQL,
 * hoàn toàn không gọi LLM API.
 * Chỉ câu hỏi nội dung chuyên sâu mới chạy hybrid retrieval và LLM.
 */
@Service
public class GlobalChatService {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.hieu.edurepo.assistant.collaboration.CollaborationSupervisor collaborationSupervisor;

    private static final Logger log = LoggerFactory.getLogger(GlobalChatService.class);
    private final AssistantInFlight<GlobalAnswer> inFlight = new AssistantInFlight<>(256, 180);
    private record RequestKey(long owner, String authorities, Ask request) {}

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
    private final EduRepoMcpClient mcpClient;
    private AssistantUtilityService utilities;
    private AdminUserChatService adminUserChat;
    private AdaptiveQueryRecovery queryRecovery;
    private ConversationalQueryResolver conversationalResolver = new ConversationalQueryResolver();
    private SavedLibraryQueryService savedLibraryQueries;
    private AdminWebResearchService webResearch;
    private AiResponseCacheService aiResponseCache;
    private AiCacheSingleFlight aiCacheSingleFlight;
    private MemoryRetrievalRouter memoryRetrievalRouter;
    private LongTermMemoryService longTermMemoryService;
    private com.hieu.edurepo.assistant.memory.ContextBudgetManager contextBudgetManager;
    private com.hieu.edurepo.assistant.memory.AiMemoryRetrievalMetricRepository memoryMetricRepository;
    private com.hieu.edurepo.assistant.mentor.MentorChatOrchestrator mentorChatOrchestrator;
    private com.hieu.edurepo.moderation.ContentModerationService contentModerationService;
    private com.hieu.edurepo.assistant.orchestration.MultiIntentClassifier multiIntentClassifier =
            new com.hieu.edurepo.assistant.orchestration.MultiIntentClassifier();
    private com.hieu.edurepo.assistant.agent.BoundedAgentOrchestrator agentOrchestrator;
    private com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator selfRagEvaluator =
            new com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator();
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.reflection.ReflectionAgentService reflectionAgent;
    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgentService;
    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService selfHealingAgentService;
    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService adaptiveLearningService;
    private final com.github.benmanes.caffeine.cache.Cache<String, List<com.hieu.edurepo.assistant.dto.DocumentCardDto>> recentSessionDocuments =
            com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
                    .maximumSize(500)
                    .expireAfterWrite(java.time.Duration.ofMinutes(30))
                    .build();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSelfRagEvaluator(com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator selfRagEvaluator) {
        if (selfRagEvaluator != null) this.selfRagEvaluator = selfRagEvaluator;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAgentOrchestrator(com.hieu.edurepo.assistant.agent.BoundedAgentOrchestrator agentOrchestrator) {
        this.agentOrchestrator = agentOrchestrator;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMultiIntentClassifier(com.hieu.edurepo.assistant.orchestration.MultiIntentClassifier classifier) {
        if (classifier != null) this.multiIntentClassifier = classifier;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMentorChatOrchestrator(com.hieu.edurepo.assistant.mentor.MentorChatOrchestrator mentorChatOrchestrator) {
        this.mentorChatOrchestrator = mentorChatOrchestrator;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setContentModerationService(com.hieu.edurepo.moderation.ContentModerationService contentModerationService) {
        this.contentModerationService = contentModerationService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMemoryRetrievalRouter(MemoryRetrievalRouter memoryRetrievalRouter) {
        this.memoryRetrievalRouter = memoryRetrievalRouter;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLongTermMemoryService(LongTermMemoryService longTermMemoryService) {
        this.longTermMemoryService = longTermMemoryService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setContextBudgetManager(com.hieu.edurepo.assistant.memory.ContextBudgetManager contextBudgetManager) {
        this.contextBudgetManager = contextBudgetManager;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setMemoryMetricRepository(com.hieu.edurepo.assistant.memory.AiMemoryRetrievalMetricRepository memoryMetricRepository) {
        this.memoryMetricRepository = memoryMetricRepository;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAiResponseCache(AiResponseCacheService aiResponseCache) {
        this.aiResponseCache = aiResponseCache;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAiCacheSingleFlight(AiCacheSingleFlight aiCacheSingleFlight) {
        this.aiCacheSingleFlight = aiCacheSingleFlight;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setWebResearch(AdminWebResearchService webResearch) {
        this.webResearch = webResearch;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setSavedLibraryQueries(SavedLibraryQueryService savedLibraryQueries) {
        this.savedLibraryQueries = savedLibraryQueries;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setConversationalResolver(ConversationalQueryResolver resolver) {
        this.conversationalResolver = resolver;
    }

    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setKnowledgeAgentService(com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgentService) {
        this.knowledgeAgentService = knowledgeAgentService;
    }

    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setSelfHealingAgentService(com.hieu.edurepo.assistant.selfhealing.SelfHealingAgentService selfHealingAgentService) {
        this.selfHealingAgentService = selfHealingAgentService;
    }

    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAdaptiveLearningService(com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService adaptiveLearningService) {
        this.adaptiveLearningService = adaptiveLearningService;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setQueryRecovery(AdaptiveQueryRecovery queryRecovery) {
        this.queryRecovery = queryRecovery;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setAdminUserChat(AdminUserChatService adminUserChat) {
        this.adminUserChat = adminUserChat;
    }

    @org.springframework.beans.factory.annotation.Autowired
    void setUtilities(AssistantUtilityService utilities) {
        this.utilities = utilities;
    }

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService) {
        this(retrieval, provider, citations, store, access, conversations, router,
                catalogQueryService, catalogSearchService, faqService, null, null, AssistantMonitoringService.noop(), null, null);
    }

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService,
                            AssistantToolRegistry toolRegistry) {
        this(retrieval, provider, citations, store, access, conversations, router,
                catalogQueryService, catalogSearchService, faqService, toolRegistry, null, AssistantMonitoringService.noop(), null, null);
    }

    public GlobalChatService(DocumentRetrievalService retrieval, ChatGenerationProvider provider,
                            CitationValidationService citations, AssistantStore store,
                            AssistantAccessPolicy access, ConversationService conversations,
                            AssistantQueryRouter router, CatalogQueryService catalogQueryService,
                            CatalogSearchService catalogSearchService,
                            SystemFaqService faqService,
                            AssistantToolRegistry toolRegistry,
                            AssistantIndexService indexes,
                            AssistantMonitoringService monitoring,
                            AdminAssistantQueryService adminInventoryService) {
        this(retrieval, provider, citations, store, access, conversations, router,
                catalogQueryService, catalogSearchService, faqService, toolRegistry, indexes, monitoring, adminInventoryService, null);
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
                            @org.springframework.beans.factory.annotation.Autowired(required = false) AdminAssistantQueryService adminInventoryService,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) EduRepoMcpClient mcpClient) {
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
        this.mcpClient = mcpClient;
    }

    public GlobalAnswer ask(long owner, Ask request) {
        return askStreaming(owner, request, AdminWebResearchService.StreamListener.noop());
    }

    public GlobalAnswer askStreaming(long owner, Ask request, AdminWebResearchService.StreamListener listener) {
        long started = System.nanoTime();
        AdminWebResearchService.StreamListener safeListener = listener != null
                ? listener : AdminWebResearchService.StreamListener.noop();
        try {
            GlobalAnswer answer = askMeasured(owner, request, safeListener);
            monitoring.recordResponse("GLOBAL", answer.status(),
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return answer;
        } catch (RuntimeException failure) {
            monitoring.recordResponse("GLOBAL", "ERROR",
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            throw failure;
        }
    }

    private GlobalAnswer askMeasured(long owner, Ask request, AdminWebResearchService.StreamListener listener) {
        var input = ChatInput.inspect(request);
        GlobalAnswer result;
        if (owner <= 0 || input.request().clientMessageId() == null) {
            result = askValidated(owner, input.request(), listener);
        } else {
            var authentication = org.springframework.security.core.context.SecurityContextHolder
                    .getContext().getAuthentication();
            String authorities = authentication == null ? "" : authentication.getAuthorities().stream()
                    .map(a -> a.getAuthority()).sorted().reduce((left, right) -> left + "," + right).orElse("");
            result = inFlight.run(new RequestKey(owner, authorities, input.request()),
                    () -> askValidated(owner, input.request(), listener));
        }
        return input.partial() ? result.withText(input.display(result.answer())) : result;
    }

    private GlobalAnswer askValidated(long owner, Ask request, AdminWebResearchService.StreamListener listener) {
        String original = request.question().strip();
        // ---- Global Content Moderation & Anti-Spam BEFORE Memory, Cache, RAG, Web Search, or OpenAI ----
        if (contentModerationService != null) {
            try {
                contentModerationService.moderateChatbotInput(owner > 0 ? owner : null, resolveCurrentRoleName(owner), "CHATBOT_GLOBAL", original);
            } catch (com.hieu.edurepo.moderation.ModerationRejectedException ex) {
                if (com.hieu.edurepo.moderation.ContentModerationService.DECISION_RESTRICTED.equals(ex.getDecision())) {
                    String reply = contentModerationService.buildChatbotRestrictedReply(ex.getRetryAfterSeconds());
                    listener.onStage("DONE", "Tài khoản đang trong thời gian tạm khóa chatbot", 100);
                    GlobalAnswer restrictedAnswer = new GlobalAnswer(
                            reply, "ANSWER", List.of(), "CHATBOT_BANNED_5H",
                            true, "MODERATION_WARNING", "MODERATION", reply,
                            List.of(), 0, "moderation", "SIMPLE", "chatbot_restricted", true, 1.0, ChatScope.GLOBAL.name()
                    );
                    return persistDirect(owner, request, restrictedAnswer);
                }
                if (contentModerationService.isChatbotAbuseRejection(ex)) {
                    var warn = contentModerationService.buildChatbotAbuseReplyForUser(owner > 0 ? owner : null);
                    String code = warn.banned5Hours() ? "CHATBOT_BANNED_5H" : "CHATBOT_INSULT_WARNING";
                    listener.onStage("DONE", "Đã phản hồi cảnh báo quy tắc ứng xử", 100);
                    GlobalAnswer warningAnswer = new GlobalAnswer(
                            warn.replyMessage(), "ANSWER", List.of(), code,
                            true, "MODERATION_WARNING", "MODERATION", warn.replyMessage(),
                            List.of(), 0, "moderation", "SIMPLE", "chatbot_insult_guard", true, 1.0, ChatScope.GLOBAL.name()
                    );
                    return persistDirect(owner, request, warningAnswer);
                }
                throw ex;
            }
            var insult = contentModerationService.inspectChatbotInsult(owner > 0 ? owner : null, original);
            if (insult.isPresent()) {
                String reply = insult.get().replyMessage();
                String code = insult.get().banned5Hours() ? "CHATBOT_BANNED_5H" : "CHATBOT_INSULT_WARNING";
                listener.onStage("DONE", "Đã phản hồi cảnh báo quy tắc ứng xử", 100);
                GlobalAnswer warningAnswer = new GlobalAnswer(
                        reply, "ANSWER", List.of(), code,
                        true, "MODERATION_WARNING", "MODERATION", reply,
                        List.of(), 0, "moderation", "SIMPLE", "chatbot_insult_guard", true, 1.0, ChatScope.GLOBAL.name()
                );
                return persistDirect(owner, request, warningAnswer);
            }
        }
        if (owner > 0 && request.sessionId() != null && !request.sessionId().isBlank())
            conversations.validateGlobalSession(owner, request.sessionId());

        // ---- Context-Aware AI Learning Mentor & Tutor Mode (runs BEFORE premature clarification, shared cache, or blind RAG) ----
        List<ConversationService.GlobalTurn> recentTurns = List.of();
        if (owner > 0 && request.sessionId() != null && !request.sessionId().isBlank()) {
            try {
                recentTurns = conversations.recentGlobalTurns(owner, request.sessionId(), 4);
            } catch (Exception ignored) {}
        }
        if (mentorChatOrchestrator != null) {
            try {
                var mentorResult = mentorChatOrchestrator.tryHandleContextualTurn(owner, request.sessionId(), original, recentTurns);
                if (mentorResult.handled()) {
                    listener.onStage("DONE", "Hoàn tất hướng dẫn từ AI Learning Mentor", 100);
                    String code = mentorResult.intent() != null && mentorResult.intent().startsWith("AI_TUTOR_")
                            ? "AI_TUTOR" : "MENTOR_RESULT";
                    GlobalAnswer mentorAnswer = new GlobalAnswer(
                            mentorResult.answerMarkdown(), "ANSWER", mentorResult.sources(), code,
                            true, mentorResult.intent(), "MENTOR", mentorResult.answerMarkdown(),
                            List.of(), 0, "mentor", "MEDIUM", "learning_mentor_tutor", true, 0.95, ChatScope.GLOBAL.name()
                    ).withStructuredBlocks(mentorResult.structuredBlocks());
                    return persistDirect(owner, request, mentorAnswer);
                }
            } catch (Exception mentorEx) {
                log.warn("Learning Mentor/Tutor contextual handling fell back to standard pipeline: {}", mentorEx.getMessage(), mentorEx);
            }
        }

        // ---- Direct Conversational Greeting / Small-Talk Fast Path (Zero RAG, Zero Cache, Zero LLM) ----
        var smallTalk = AssistantUtilityService.matchSmallTalk(original, ChatScope.GLOBAL);
        if (smallTalk.isPresent()) {
            var reply = smallTalk.get();
            listener.onStage("DONE", "Hoàn tất", 100);
            GlobalAnswer greetingAnswer = new GlobalAnswer(
                    reply.text(), "ANSWER", List.of(), reply.code(),
                    true, "SMALL_TALK", reply.source(), reply.text(),
                    List.of(), 0, "local-conversational", "SIMPLE", "small_talk", true, 1.0, ChatScope.GLOBAL.name()
            );
            return persistDirect(owner, request, greetingAnswer);
        }

        // ---- Bounded, Permission-Aware AI Agent & Intelligent Tool Calling 6.0 ----
        boolean isAdminPrecheck = isCurrentUserAdmin(owner);
        if (agentOrchestrator != null) {
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> priorDocs = recallSessionDocuments(owner, request.sessionId());
            var agentOutcome = agentOrchestrator.execute(
                    owner,
                    resolveCurrentRoles(owner, isAdminPrecheck),
                    isAdminPrecheck,
                    request.sessionId(),
                    MDC.get("requestId"),
                    request.clientMessageId(),
                    original,
                    request.documentId(),
                    priorDocs,
                    listener
            );
            if (agentOutcome.handled()) {
                String ansStatus = switch (agentOutcome.finalState()) {
                    case FAILED, TIMED_OUT -> "ERROR";
                    case CANCELLED -> "CANCELLED";
                    default -> "ANSWER";
                };
                boolean success = agentOutcome.finalState() != com.hieu.edurepo.assistant.agent.AgentModels.AgentState.FAILED
                        && agentOutcome.finalState() != com.hieu.edurepo.assistant.agent.AgentModels.AgentState.TIMED_OUT
                        && agentOutcome.finalState() != com.hieu.edurepo.assistant.agent.AgentModels.AgentState.CANCELLED;
                GlobalAnswer agentAnswer = new GlobalAnswer(
                        agentOutcome.answerMarkdown(),
                        ansStatus,
                        List.of(),
                        agentOutcome.code(),
                        success,
                        agentOutcome.intent(),
                        agentOutcome.source(),
                        agentOutcome.answerMarkdown(),
                        agentOutcome.documents(),
                        agentOutcome.documents().size(),
                        "agent6:" + agentOutcome.mode().name(),
                        "AGENTIC",
                        "agent6:" + agentOutcome.finalState().name(),
                        true,
                        agentOutcome.finalState() == com.hieu.edurepo.assistant.agent.AgentModels.AgentState.COMPLETED ? 0.98 : 0.85,
                        ChatScope.GLOBAL.name()
                );
                GlobalAnswer persisted = persistDirect(owner, request, agentAnswer);
                if (agentOutcome.documents() != null && !agentOutcome.documents().isEmpty()) {
                    rememberSessionDocuments(owner, persisted.sessionId() != null ? persisted.sessionId() : request.sessionId(),
                            agentOutcome.documents());
                }
                return persisted;
            }
        }

        List<String> recentQuestionTexts = List.of();
        if (owner > 0 && request.sessionId() != null && !request.sessionId().isBlank()) {
            if (conversationalResolver.isFollowUp(original)) {
                recentQuestionTexts = conversations.globalQuestions(owner, request.sessionId(), request.clientMessageId());
            } else if (!recentTurns.isEmpty()) {
                recentQuestionTexts = recentTurns.stream()
                        .map(ConversationService.GlobalTurn::userQuestion)
                        .filter(q -> q != null && !q.isBlank())
                        .toList();
            }
        }
        var resolution = conversationalResolver.resolve(original, recentQuestionTexts);
        if (resolution.clarification() != null) {
            String id = owner > 0 ? conversations.saveStandaloneGlobal(owner, request.sessionId(),
                    request.clientMessageId(), original, resolution.clarification(), "CLARIFY") : null;
            return new GlobalAnswer(resolution.clarification(), "CLARIFY", List.of(), "CLARIFY")
                    .withSessionId(id);
        }
        final String question = resolution.question();
        final boolean topicSwitched = resolution.topicSwitched();
        if (resolution.followUp() && owner > 0 && request.sessionId() != null
                && webResearch != null && webResearch.availableInternalTo(owner)) {
            String previousResearch = conversations.latestGlobalResearchAnswer(owner, request.sessionId());
            if (previousResearch != null) {
                boolean canWeb = webResearch.availableTo(owner);
                AdminWebResearchService.Result reused;
                boolean usedWeb = canWeb;
                if (canWeb) {
                    try {
                        reused = webResearch.followUp(owner, original, previousResearch);
                    } catch (AssistantFailure followUpFailure) {
                        log.warn("Web research follow-up unavailable; falling back to internal history: code={}", followUpFailure.code);
                        webResearch.recordFallback(followUpFailure.code);
                        usedWeb = false;
                        reused = webResearch.followUpInternal(owner, original, previousResearch);
                    }
                } else {
                    reused = webResearch.followUpInternal(owner, original, previousResearch);
                }
                boolean found = !reused.resources().isEmpty() || reused.answer().contains("/view/")
                        || reused.answer().contains("/repository/");
                return persistDirect(owner, request, new GlobalAnswer(reused.answer(),
                        found ? "ANSWER" : "NO_EVIDENCE", List.of(),
                        usedWeb ? "HYBRID_RESEARCH" : "INTERNAL_ADVICE", found,
                        "RESEARCH_FOLLOW_UP", "HISTORY", reused.answer(), List.of(), reused.resources().size()));
            }
        }
        var researchIntent = ResearchIntent.classify(question, request.searchMode());
        boolean explicitWebOnly = "WEB".equals(request.searchMode());
        boolean explicitHybrid = "HYBRID".equals(request.searchMode());
        boolean explicitResearch = explicitWebOnly || explicitHybrid;
        boolean automaticResearch = !explicitResearch && webResearch != null
                && (researchIntent.scope() == ResearchIntent.Scope.WEB
                    || researchIntent.scope() == ResearchIntent.Scope.HYBRID)
                && webResearch.availableTo(owner);

        // ---- Long-Term Cross-Session Personal Memory Recall (Zero OpenAI API Calls) ----
        boolean isAdmin = isCurrentUserAdmin(owner);
        if (owner > 0 && memoryRetrievalRouter != null && longTermMemoryService != null
                && memoryRetrievalRouter.isMemoryQuery(question)) {
            var recall = longTermMemoryService.recall(owner, request.sessionId(), question, isAdmin);
            if (recall.answer() != null) {
                listener.onStage("DONE", "Đã truy xuất từ bộ nhớ lịch sử", 100);
                return persistDirect(owner, request, recall.answer());
            }
        }

        // ---- AI Learning Mentor Personalized Flows (Never shared via public response cache) ----
        if (owner > 0 && mentorChatOrchestrator != null && mentorChatOrchestrator.isPersonalizedMentorQuery(question)) {
            try {
                var mentorResult = mentorChatOrchestrator.tryHandleMentorIntent(owner, request.sessionId(), question);
                if (mentorResult.handled()) {
                    listener.onStage("DONE", "Hoàn tất phân tích Learning Mentor", 100);
                    GlobalAnswer mentorAnswer = new GlobalAnswer(
                            mentorResult.answerMarkdown(), "ANSWER", mentorResult.sources(), "MENTOR_RESULT",
                            true, mentorResult.intent(), "MENTOR", mentorResult.answerMarkdown(),
                            List.of(), 0, "mentor", "MEDIUM", "learning_mentor", true, 0.95, ChatScope.GLOBAL.name()
                    ).withStructuredBlocks(mentorResult.structuredBlocks());
                    return persistDirect(owner, request, mentorAnswer);
                }
            } catch (Exception mentorEx) {
                log.warn("Learning Mentor intent handling fell back to standard pipeline: {}", mentorEx.getMessage(), mentorEx);
            }
        }

        // ---- Multi-Layer Shared AI Response Cache (L1 Caffeine -> L2 MySQL -> L3 Local Semantic) ----
        String effectiveSearchMode = explicitWebOnly ? "WEB"
                : ((explicitHybrid || automaticResearch) ? "HYBRID" : "REPOSITORY");
        boolean hasFollowUpContext = resolution.followUp()
                || (owner > 0 && request.sessionId() != null && !request.sessionId().isBlank()
                    && conversationalResolver.isFollowUp(original));

        if (aiResponseCache != null) {
            var lookupReq = new AiResponseCacheService.LookupRequest(
                    question,
                    effectiveSearchMode,
                    isAdmin,
                    hasFollowUpContext,
                    request.documentId(),
                    false,
                    researchIntent.scope() != ResearchIntent.Scope.NONE ? researchIntent.scope().name() : "GLOBAL_CHAT"
            );
            var cacheOutcome = aiResponseCache.lookup(lookupReq);
            if (cacheOutcome.hit() && cacheOutcome.answer() != null) {
                listener.onStage("DONE", "Đã truy xuất từ bộ nhớ AI", 100);
                return persistDirect(owner, request, cacheOutcome.answer());
            }

            if (cacheOutcome.eligibility() != null
                    && cacheOutcome.eligibility().eligible()
                    && cacheOutcome.compositeCacheKey() != null
                    && aiCacheSingleFlight != null) {
                String flightKey = cacheOutcome.compositeCacheKey() + ":" + cacheOutcome.eligibility().accessScope();
                long genStartNs = System.nanoTime();
                var flight = aiCacheSingleFlight.execute(flightKey, () -> {
                    // Re-check cache inside leader in case a previous leader just populated it
                    var recheck = aiResponseCache.lookup(lookupReq);
                    if (recheck.hit() && recheck.answer() != null) {
                        return recheck.answer();
                    }
                    GlobalAnswer generated = executeUncachedPipeline(
                            owner, request, original, question, researchIntent,
                            explicitWebOnly, explicitHybrid, explicitResearch, automaticResearch, topicSwitched, listener);
                    long genMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - genStartNs);
                    aiResponseCache.store(lookupReq, cacheOutcome, generated, genMs);
                    aiResponseCache.recordMissEvent(cacheOutcome, genMs, !"DATABASE".equals(generated.source()));
                    return generated;
                });
                if (flight.coalesced()) {
                    aiResponseCache.recordSingleFlightEvent(cacheOutcome, flight.waitMs());
                    GlobalAnswer shared = flight.value().withSessionId(null);
                    if (isAdmin) {
                        shared = shared.withCacheMeta(new CacheMetadata(
                                "Single-Flight Cache", flight.waitMs(), false, 1.0d, null));
                    } else {
                        shared = shared.withCacheMeta(null);
                    }
                    listener.onStage("DONE", "Hoàn tất", 100);
                    return persistDirect(owner, request, shared);
                }
                GlobalAnswer leaderAns = flight.value();
                long totalMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - genStartNs);
                if (isAdmin && leaderAns.cacheMeta() == null) {
                    boolean apiCalled = !"DATABASE".equals(leaderAns.source()) && !"ai-cache".equals(leaderAns.provider());
                    leaderAns = leaderAns.withCacheMeta(new CacheMetadata(
                            leaderAns.source() != null ? leaderAns.source() : "RAG", totalMs, apiCalled, null, null));
                }
                return leaderAns;
            }
        }

        return executeUncachedPipeline(
                owner, request, original, question, researchIntent,
                explicitWebOnly, explicitHybrid, explicitResearch, automaticResearch, topicSwitched, listener);
    }

    private String assembleBudgetedMemoryForRag(
            long owner,
            Ask request,
            String question,
            String shortTermHistory,
            String ragDocumentContext,
            AdminWebResearchService.StreamListener listener
    ) {
        if (contextBudgetManager == null || owner <= 0) {
            return shortTermHistory;
        }
        long memStartNs = System.nanoTime();
        try {
            listener.onStage("MEMORY", "Đang tìm kiếm trong bộ nhớ…", 30);
            AiResponseCacheService.SemanticReferenceMatch refMatch = null;
            if (aiResponseCache != null) {
                boolean isAdmin = isCurrentUserAdmin(owner);
                var refReq = new AiResponseCacheService.LookupRequest(
                        question, "REPOSITORY", isAdmin, !shortTermHistory.isBlank(),
                        request.documentId(), false, "GLOBAL_CHAT");
                refMatch = aiResponseCache.lookupSemanticReference(refReq).orElse(null);
            }
            var assembled = contextBudgetManager.assembleForTurn(
                    owner, request.sessionId(), question, shortTermHistory, ragDocumentContext, "", refMatch);
            if (assembled.selectedMemoryCount() > 0 || assembled.usedSemanticReference()) {
                listener.onStage("MEMORY", "Đang tổng hợp thông tin từ bộ nhớ…", 45);
                recordHybridMemoryMetricSafely(owner, assembled, System.nanoTime() - memStartNs);
            }
            return assembled.combinedHistoryAndMemory();
        } catch (Exception ex) {
            log.warn("Memory 3.0 assembly degraded cleanly to short-term history: {}", ex.getMessage());
            recordMemoryErrorMetricSafely(owner, System.nanoTime() - memStartNs);
            return shortTermHistory;
        }
    }

    private void recordHybridMemoryMetricSafely(
            long owner,
            com.hieu.edurepo.assistant.memory.ContextBudgetManager.AssembledContext assembled,
            long elapsedNs
    ) {
        if (memoryMetricRepository == null) return;
        try {
            var m = new com.hieu.edurepo.assistant.memory.AiMemoryRetrievalMetricEntity();
            m.setUserId(owner);
            m.setIntent("HYBRID_MEMORY_SYNTHESIS");
            m.setHit(true);
            m.setCrossSession(true);
            m.setLatencyMs(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(elapsedNs));
            m.setApiCalled(true);
            m.setRetrievalType(assembled.usedSemanticReference() ? "SEMANTIC_REFERENCE" : "HYBRID_SYNTHESIS");
            m.setTokensUsed(assembled.actualMemoryTokens());
            m.setTokensSaved(0);
            memoryMetricRepository.save(m);
        } catch (Exception ignored) {
        }
    }

    private void recordMemoryErrorMetricSafely(long owner, long elapsedNs) {
        if (memoryMetricRepository == null) return;
        try {
            var m = new com.hieu.edurepo.assistant.memory.AiMemoryRetrievalMetricEntity();
            m.setUserId(owner);
            m.setIntent("HYBRID_MEMORY_SYNTHESIS");
            m.setHit(false);
            m.setCrossSession(false);
            m.setLatencyMs(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(elapsedNs));
            m.setApiCalled(true);
            m.setRetrievalType("ERROR");
            memoryMetricRepository.save(m);
        } catch (Exception ignored) {
        }
    }

    private String buildCompactHistoryForRag(long owner, String sessionId) {
        if (owner <= 0 || sessionId == null || sessionId.isBlank()) return "";
        try {
            var turns = conversations.recentGlobalTurns(owner, sessionId, 2);
            if (turns.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (var t : turns) {
                if (t.userQuestion() != null && !t.userQuestion().isBlank()) {
                    sb.append("User: ").append(t.userQuestion().trim()).append("\n");
                }
                if (t.assistantAnswer() != null && !t.assistantAnswer().isBlank()) {
                    String a = t.assistantAnswer().trim();
                    if (a.length() > 320) a = a.substring(0, 320) + "...";
                    sb.append("Assistant: ").append(a).append("\n");
                }
                if (sb.length() >= 800) break;
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return "";
        }
    }

    private String resolveCurrentRoleName(long owner) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            for (var a : auth.getAuthorities()) {
                String g = a.getAuthority();
                if ("ROLE_ADMIN".equals(g)) return "ADMIN";
                if ("ROLE_REVIEWER".equals(g)) return "REVIEWER";
                if ("ROLE_SUBMITTER".equals(g)) return "SUBMITTER";
            }
        }
        return (webResearch != null && webResearch.availableTo(owner)) ? "ADMIN" : "USER";
    }

    private Set<com.hieu.edurepo.enums.RoleName> resolveCurrentRoles(long owner, boolean isAdmin) {
        Set<com.hieu.edurepo.enums.RoleName> roles = EnumSet.noneOf(com.hieu.edurepo.enums.RoleName.class);
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            for (var a : auth.getAuthorities()) {
                switch (a.getAuthority()) {
                    case "ROLE_ADMIN" -> roles.add(com.hieu.edurepo.enums.RoleName.ADMIN);
                    case "ROLE_REVIEWER" -> roles.add(com.hieu.edurepo.enums.RoleName.REVIEWER);
                    case "ROLE_SUBMITTER" -> roles.add(com.hieu.edurepo.enums.RoleName.SUBMITTER);
                    case "ROLE_USER" -> roles.add(com.hieu.edurepo.enums.RoleName.USER);
                    default -> {}
                }
            }
        }
        if (isAdmin) roles.add(com.hieu.edurepo.enums.RoleName.ADMIN);
        if (roles.isEmpty() && owner > 0) roles.add(com.hieu.edurepo.enums.RoleName.USER);
        return roles;
    }

    private void rememberSessionDocuments(long owner, String sessionId, List<com.hieu.edurepo.assistant.dto.DocumentCardDto> docs) {
        if (owner <= 0 || docs == null || docs.isEmpty()) return;
        String sid = (sessionId == null || sessionId.isBlank()) ? "_default" : sessionId.strip();
        List<com.hieu.edurepo.assistant.dto.DocumentCardDto> copy = List.copyOf(docs.stream().limit(20).toList());
        recentSessionDocuments.put(owner + ":" + sid, copy);
        if (!"_default".equals(sid)) {
            recentSessionDocuments.put(owner + ":_default", copy);
        }
    }

    private List<com.hieu.edurepo.assistant.dto.DocumentCardDto> recallSessionDocuments(long owner, String sessionId) {
        if (owner <= 0) return List.of();
        String sid = (sessionId == null || sessionId.isBlank()) ? "_default" : sessionId.strip();
        List<com.hieu.edurepo.assistant.dto.DocumentCardDto> found = recentSessionDocuments.getIfPresent(owner + ":" + sid);
        return found != null ? found : List.of();
    }

    private boolean isCurrentUserAdmin(long owner) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            boolean hasAdminRole = auth.getAuthorities().stream()
                    .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
            if (hasAdminRole) return true;
        }
        return webResearch != null && webResearch.availableTo(owner);
    }

    private GlobalAnswer executeUncachedPipeline(
            long owner,
            Ask request,
            String original,
            String question,
            ResearchIntent.Decision researchIntent,
            boolean explicitWebOnly,
            boolean explicitHybrid,
            boolean explicitResearch,
            boolean automaticResearch,
            boolean topicSwitched,
            AdminWebResearchService.StreamListener listener
    ) {
        if (collaborationSupervisor != null && !explicitResearch && !automaticResearch) {
            var collaborative = collaborationSupervisor.tryChat(owner,question,request.sessionId(),request.clientMessageId(),listener::isCancelled);
            if (collaborative.isPresent()) {
                var outcome = collaborative.get();
                boolean found = !outcome.sources().isEmpty();
                listener.onStage("DONE", "Đã kiểm tra kết quả phối hợp Agent", outcome.sources().size());
                var answer = new GlobalAnswer(outcome.answer(),found ? "ANSWER" : "NO_EVIDENCE",outcome.sources(),
                        "AGENT9_"+outcome.verdict().name(),found,"COLLABORATION","REPOSITORY",outcome.answer(),List.of(),outcome.sources().size(),
                        outcome.provider(),"DEEP","agent9:"+outcome.workflowId(),found,found ? 0.5 : 0.0,ChatScope.GLOBAL.name());
                String savedSession = found ? conversations.saveGlobalEvidence(owner,request.sessionId(),request.clientMessageId(),
                        original,outcome.answer(),collaborationSupervisor.currentEvidence(outcome),true)
                        : persistGlobalExchange(owner,request,outcome.answer(),answer.code());
                return answer.withSessionId(savedSession);
            }
        }
        AssistantFailure webResearchFailure = null;
        if (explicitResearch || automaticResearch) {
            if (webResearch == null) throw new AssistantFailure(503, "WEB_SEARCH_DISABLED", "Tìm kiếm Internet chưa khả dụng.");
            try {
                return research(owner, request, question, researchIntent, listener);
            } catch (AssistantFailure failure) {
                boolean nonFallbackExplicit = explicitResearch
                        && (explicitWebOnly || failure.status == 403
                            || "ACCESS_DENIED".equals(failure.code)
                            || "WEB_QUERY_UNSAFE".equals(failure.code));
                if (nonFallbackExplicit) throw failure;
                webResearchFailure = failure;
                webResearch.recordFallback(failure.code);
                log.warn("Web research unavailable; falling back to repository advice: model={} scope={} depth={} fallbackReason={} status={}",
                        webResearch.activeModel(), researchIntent.scope(), researchIntent.depth(), failure.code, failure.status);
            }
        }
        boolean shouldTryRepositoryAdvice = webResearch != null
                && webResearch.availableInternalTo(owner)
                && ((webResearchFailure != null && researchIntent.scope() != ResearchIntent.Scope.NONE)
                    || (!explicitResearch
                        && researchIntent.depth() != ResearchIntent.Depth.QUICK
                        && (researchIntent.scope() == ResearchIntent.Scope.HYBRID
                            || researchIntent.scope() == ResearchIntent.Scope.INTERNAL)));
        if (shouldTryRepositoryAdvice) {
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> internalDocuments = new java.util.ArrayList<>();
            try {
                if (webResearchFailure != null) {
                    var fallback = webResearch.adviseFallback(owner, question, topics -> {
                        var found = searchLearningCatalog(question, topics, researchIntent.depth());
                        internalDocuments.addAll(found);
                        return found;
                    }, researchIntent.depth(), webResearchFailure.code, listener);
                    String withNotice = describeWebSearchFallbackNotice(webResearchFailure) + "\n\n" + fallback.answer();
                    String code = fallback.usedInternal() ? "INTERNAL_ADVICE_FALLBACK" : "GENERAL_ADVICE_FALLBACK";
                    String source = fallback.usedInternal() ? "REPOSITORY" : "GENERAL_KNOWLEDGE";
                    return persistDirect(owner, request, new GlobalAnswer(withNotice,
                            "ANSWER", List.of(), code, true,
                            "LEARNING_ADVICE", source, withNotice, List.of(), internalDocuments.size(),
                            fallback.model(), researchIntent.depth().name(), "web_fallback:" + webResearchFailure.code,
                            fallback.usedInternal(), fallback.usedInternal() ? 0.85 : 0.65, ChatScope.GLOBAL.name()));
                }
                listener.onStage("RETRIEVING", "Đang tìm kiếm trong kho EduRepo…", 0);
                String answer = webResearch.adviseFromRepository(owner, question, topics -> {
                    var found = searchLearningCatalog(question, topics, researchIntent.depth());
                    internalDocuments.addAll(found);
                    return found;
                }, researchIntent.depth());
                boolean found = !internalDocuments.isEmpty();
                log.info("Learning repository advice: model={} queryIntent={} researchMode=INTERNAL webSearchAllowed={} webSearchEnabled={} webSearchAttempted=false webSearchCompleted=false webSearchCalls=0 webSourcesCount=0 internalDocsCount={} fallbackReason=none",
                        webResearch.activeModel(), researchIntent.depth(), webResearch.availableTo(owner),
                        webResearch.isWebSearchEnabled(), internalDocuments.size());
                return persistDirect(owner, request, new GlobalAnswer(answer,
                        found ? "ANSWER" : "NO_EVIDENCE", List.of(), "INTERNAL_ADVICE", found,
                        "LEARNING_ADVICE", "REPOSITORY", answer, List.of(), internalDocuments.size(),
                        webResearch.activeModel(), researchIntent.depth().name(), "repository_advice",
                        found, found ? 0.9 : 0.0, ChatScope.GLOBAL.name()));
            } catch (AssistantFailure failure) {
                log.warn("Repository learning advice unavailable: model={} code={} webFallbackReason={}",
                        webResearch.activeModel(), failure.code,
                        webResearchFailure == null ? "none" : webResearchFailure.code);
                if (webResearchFailure != null) {
                    return fallbackToCatalogOrServiceError(owner, request, question, researchIntent,
                            internalDocuments, webResearchFailure);
                }
            }
        } else if (webResearchFailure != null) {
            return fallbackToCatalogOrServiceError(owner, request, question, researchIntent,
                    List.of(), webResearchFailure);
        }
        boolean study = ChatInput.isStudy(question);
        if (!study && savedLibraryQueries != null && savedLibraryQueries.matches(question)) {
            if (owner <= 0) throw new AssistantFailure(403, "ACCESS_DENIED", "Bạn cần đăng nhập để xem tài liệu đã lưu.");
            String answer = savedLibraryQueries.answer(owner);
            return persistDirect(owner, request, new GlobalAnswer(answer, "ANSWER", List.of(), "SAVED_LIBRARY",
                    true, "SAVED_LIBRARY", "DATABASE", answer, List.of(), 0));
        }
        if (!study && utilities != null) {
            var utility = utilities.answer(question);
            if (utility.isPresent()) {
                var answer = utility.get();
                return persistDirect(owner, request, new GlobalAnswer(answer.text(), "ANSWER", List.of(), answer.code(),
                        true, answer.code(), answer.source(), answer.text(), List.of(), 0));
            }
        }
        String correlationId = AssistantMonitoringService.safeId(MDC.get("requestId"));

        // 1. Phân loại ý định câu hỏi bằng Intent Router
        RoutingResult routing = router.route(question, ChatScope.GLOBAL, null);
        log.info("Assistant routing: requestId={} clientRef={} scope={} intent={} rule={}",
                correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), ChatScope.GLOBAL, routing.intent(), routing.matchedRule());

        boolean mcpActive = mcpClient != null && mcpClient.isEnabled() && owner > 0;
        if (routing.intent() == QueryIntent.ADMIN_SYSTEM_QUERY) {
            if (adminUserChat == null) throw new AssistantFailure(503, "ADMIN_LOOKUP_UNAVAILABLE",
                    "Dữ liệu quản trị hiện chưa truy xuất được.");
            var answer = adminUserChat.ask(owner, question);
            return answer.withSessionId(persistGlobalExchange(owner, request, answer.answer(), answer.code()));
        }

        // 1.1. Câu hỏi vận hành (chỉ mục RAG, hàng chờ kiểm duyệt, yêu cầu Submitter)
        GlobalAnswer operationalMcp = study ? null : tryOperationalViaMcp(owner, question, routing, mcpActive);
        if (operationalMcp != null) return persistDirect(owner, request, operationalMcp);
        if (!study && toolRegistry != null) {
            String operational = toolRegistry.formatDirectOperationalAnswer(owner, question);
            if (operational != null) return persistDirect(owner, request,
                    new GlobalAnswer(operational, "ANSWER", List.of(), "OPERATIONAL_STATUS",
                            true, routing.intent().name(), "DATABASE", operational, List.of(), 0));
        }

        // 1.2. Tra cứu & thống kê kho tài liệu bằng hội thoại (100% MySQL, không gọi OpenAI/embedding/RAG, không tiêu hao hạn mức AI)
        if (!study && adminInventoryService != null && owner > 0) {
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
        if (routing.intent().isUserWorkflowStatus()) {
            if (mcpActive && (routing.params().workflowTopic() == null
                    || routing.params().workflowTopic() == RoutingResult.WorkflowTopic.MY_DOCUMENT_REVIEWS)) {
                return persistDirect(owner, request, handleMyDocumentReviewStatusViaMcp(owner, routing));
            }
            if (toolRegistry != null) {
                String answer = toolRegistry.formatDirectWorkflowAnswer(owner, routing.params());
                return persistDirect(owner, request, new GlobalAnswer(answer, "ANSWER", List.of(), "USER_WORKFLOW_STATUS",
                        true, routing.intent().name(), "DATABASE", answer, List.of(), 0));
            }
        }

        // 2. Nếu là FAQ hệ thống -> trả lời tức thì bằng database / static
        if (routing.intent().isGeneralSystem()) {
            String answer = faqService.handle(routing.params().faqTopic());
            return persistDirect(owner, request, new GlobalAnswer(answer, "ANSWER", List.of(), "SYSTEM_FAQ",
                    true, routing.intent().name(), "DATABASE", answer, List.of(), 0));
        }

        // 3. Nếu là câu hỏi Catalog / Danh mục / Bảng xếp hạng / Tìm kiếm -> MCP hoặc Database MySQL (không gọi OpenAI)
        if (routing.intent().isCatalog()) {
            // Trường hợp thống kê số lượng
            if (routing.params().sortType() == CatalogSortType.COUNT) {
                String countMsg = catalogQueryService.handle(routing.params());
                return persistDirect(owner, request, new GlobalAnswer(countMsg, "ANSWER", List.of(), "CATALOG_COUNT",
                        true, routing.intent().name(), "DATABASE", countMsg, List.of(), 0));
            }

            // Tìm kiếm tài liệu đã xuất bản qua MCP khi MCP đang bật
            if (mcpActive && (routing.intent() == QueryIntent.CATALOG_SEARCH
                    || routing.params().sortType() == CatalogSortType.BY_DEPARTMENT)) {
                return handleSearchPublishedViaMcp(owner, request, routing);
            }

            // Các bộ lọc này cần tham số riêng (khoa, ngôn ngữ, cấp độ, số sao)
            // và được CatalogQueryService xử lý trực tiếp bằng truy vấn MySQL.
            if (EnumSet.of(CatalogSortType.BY_CATEGORY, CatalogSortType.BY_DEPARTMENT,
                    CatalogSortType.BY_RATING, CatalogSortType.BY_LANGUAGE,
                    CatalogSortType.BY_LEVEL).contains(routing.params().sortType())) {
                String answer = catalogQueryService.handle(routing.params());
                return persistDirect(owner, request, new GlobalAnswer(answer, "ANSWER", List.of(), routing.intent().name(),
                        true, routing.intent().name(), "DATABASE", answer, List.of(), 0));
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

        // 4. Nếu là câu hỏi RAG trên toàn bộ kho (hoạt động độc lập kể cả khi MCP tắt hoặc mất kết nối)
        String stage = "internal_limit";
        long ragStartedNanos = System.nanoTime();
        long stageStartedNanos = ragStartedNanos;
        final var actorRolesForRag = resolveCurrentRoles(owner, false);
        final var adaptiveComplexity = classifyAdaptiveComplexity(question);
        final String adaptiveLang = "en".equals(TextLanguage.detect(question)) ? "en" : "vi";
        com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService.SyncTurnGuidance adaptiveGuidance = null;
        if (adaptiveLearningService != null) {
            try {
                adaptiveGuidance = adaptiveLearningService.prepareSyncGuidance(
                        question, routing.intent().name(), adaptiveComplexity, adaptiveLang,
                        owner, actorRolesForRag, List.of("rag.retrieve"), correlationId);
            } catch (RuntimeException ex) {
                log.debug("Adaptive sync guidance skipped: {}", ex.getMessage());
            }
        }
        try (var _ = queryRecovery != null ? queryRecovery.openBudget()
                : com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.inactiveScope()) {
            conversations.consumeStandalone(owner);
            stage = "retrieval";
            listener.onStage("RETRIEVAL_STARTED", "Đang tìm kiếm đoạn tài liệu liên quan trong kho EduRepo…", 0);
            stageStartedNanos = System.nanoTime();
            var initialContext = retrieval.retrieveAny(question, "");
            long retrievalMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            listener.onStage("RETRIEVAL_COMPLETED",
                    "Đã truy xuất " + initialContext.chunks().size() + " đoạn học liệu liên quan",
                    initialContext.chunks().size());
            if (listener.isCancelled()) {
                throw new AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
            }
            stage = "query_recovery";
            stageStartedNanos = System.nanoTime();
            var recovery = queryRecovery == null ? new AdaptiveQueryRecovery.Outcome(initialContext, null, "FEATURE_DISABLED")
                    : queryRecovery.recover(question, initialContext);
            if (recovery.clarification() != null) {
                log.info("Assistant adaptive final: requestId={} status=CLARIFY reason={}", correlationId, recovery.reason());
                return new GlobalAnswer(recovery.clarification(), "CLARIFY", List.of(), "CLARIFY", true,
                        routing.intent().name(), "RETRIEVAL", recovery.clarification(), List.of(), 0)
                        .withSessionId(persistGlobalExchange(owner, request, recovery.clarification(), "CLARIFY"));
            }
            stage = "evidence_validation";
            stageStartedNanos = System.nanoTime();
            final var firstContext = queryRecovery == null ? recovery.context() : queryRecovery.validate(recovery.context());
            log.info("Assistant retrieval: requestId={} clientRef={} initialChunks={} initialMode={} initialDurationMs={} finalChunks={} finalMode={}",
                    correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), initialContext.chunks().size(),
                    initialContext.retrievalMode(), retrievalMs, firstContext.chunks().size(), firstContext.retrievalMode());
            if (firstContext.chunks().isEmpty()) {
                log.info("Assistant adaptive final: requestId={} status=NO_EVIDENCE reason={}", correlationId, recovery.reason());
                reportNoEvidenceSignals(owner, question, adaptiveLang, adaptiveComplexity, adaptiveGuidance, retrievalMs);
                String noEvidence = "Tôi chưa tìm thấy đủ thông tin về " + original + " trong các tài liệu hiện có.";
                return new GlobalAnswer(
                        noEvidence,
                        "NO_EVIDENCE", List.of(), "NO_EVIDENCE", true, routing.intent().name(),
                        "RETRIEVAL", "Chưa có đoạn tài liệu đủ liên quan để trả lời.", List.of(), 0)
                        .withSessionId(persistGlobalExchange(owner, request, noEvidence, "NO_EVIDENCE"));
            }

            stage = "provider";
            com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
            stageStartedNanos = System.nanoTime();
            // Do not pull unrelated prior conversation history when the user switched topics
            final String shortTermHistory = topicSwitched ? "" : buildCompactHistoryForRag(owner, request.sessionId());
            final var multiIntent = multiIntentClassifier != null
                    ? multiIntentClassifier.classify(question, false) : null;
            final String memoryEnhancedHistory = topicSwitched
                    ? shortTermHistory
                    : assembleBudgetedMemoryForRag(owner, request, question, shortTermHistory, firstContext.text(), listener);
            listener.onStage("MEMORY_LOADED", "Đã nạp ngữ cảnh hội thoại và bộ nhớ học tập", firstContext.chunks().size());
            listener.onStage("GENERATING", "Đang tổng hợp và truyền phát câu trả lời…", firstContext.chunks().size());
            var generated = AssistantToolRegistry.withOwner(owner, () -> {
                if (listener != null && listener.supportsDeltaStreaming()) {
                    var streamed = provider.generateStreaming(question, memoryEnhancedHistory, firstContext.text(),
                            owner, listener::onDelta, listener::isCancelled);
                    if (streamed != null) {
                        return streamed;
                    }
                }
                return provider.generate(question, memoryEnhancedHistory, firstContext.text());
            });
            if (listener != null && listener.isCancelled()) {
                throw new AssistantFailure(499, "CANCELLED", "Đã dừng tạo câu trả lời.");
            }
            long providerMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            log.info("Assistant result status={} questionLanguage={} provider={} durationMs={}",
                    generated.status(), TextLanguage.detect(question), generated.provider(), providerMs);

            var selectedContext = firstContext;
            // A nonempty initial retrieval skipped pre-generation recovery, so the one retry is still available.
            if ("NO_EVIDENCE".equals(generated.status()) && queryRecovery != null && !initialContext.chunks().isEmpty()) {
                stage = "query_recovery";
                stageStartedNanos = System.nanoTime();
                var retry = queryRecovery.recoverAfterNoEvidence(question, firstContext);
                if (retry.clarification() != null) {
                    return new GlobalAnswer(retry.clarification(), "CLARIFY", List.of(), "CLARIFY", true,
                            routing.intent().name(), "RETRIEVAL", retry.clarification(), List.of(), 0)
                            .withSessionId(persistGlobalExchange(owner, request, retry.clarification(), "CLARIFY"));
                }
                if (retry.context() != firstContext && !retry.context().chunks().isEmpty()) {
                    var retryContext = queryRecovery.validate(retry.context());
                    stage = "provider";
                    stageStartedNanos = System.nanoTime();
                    com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget.checkActive();
                    generated = AssistantToolRegistry.withOwner(owner,
                            () -> provider.generate(question, shortTermHistory, retryContext.text()));
                    selectedContext = retryContext;
                    log.info("Assistant result after evidence recovery: requestId={} status={} mode={} chunks={}",
                            correlationId, generated.status(), retryContext.retrievalMode(), retryContext.chunks().size());
                }
            }
            final var context = selectedContext;
            if (!"ANSWER".equals(generated.status())) {
                String answer = "CLARIFY".equals(generated.status())
                        ? "Bạn hãy nêu rõ khái niệm hoặc chủ đề muốn tìm trong kho tài liệu."
                        : "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác từ kho học liệu. Bạn hãy thử diễn đạt lại câu hỏi cụ thể hơn nhé.";
                String savedSessionId = request.sessionId();
                if (owner > 0 && !context.chunks().isEmpty()) {
                    try {
                        savedSessionId = conversations.saveGlobalEvidence(owner, request.sessionId(),
                                request.clientMessageId(), original, answer, context.chunks(), false);
                    } catch (RuntimeException historyError) {
                        log.warn("Unable to persist global assistant history: {}", historyError.getClass().getSimpleName());
                    }
                }
                return new GlobalAnswer(answer, generated.status(), List.of(), generated.status(), true,
                        routing.intent().name(), generated.provider(), answer, List.of(), 0,
                        generated.provider(), generated.difficulty(), generated.routeReason(),
                        generated.grounded(), generated.confidence(), ChatScope.GLOBAL.name()).withSessionId(savedSessionId);
            }

            stage = "citation_validation";
            stageStartedNanos = System.nanoTime();
            var answerValidator = new GroundedAnswerValidator(citations);
            List<String> traceSubQueries = context.trace() != null ? context.trace().subQueries() : List.of();
            GroundedAnswerValidator.VerificationReport verification;
            try {
                verification = answerValidator.verify(question, generated, context.chunks(), traceSubQueries);
            } catch (AssistantFailure citationFailure) {
                monitoring.recordAnswerVerification(false, false, 1);
                if (!"INVALID_CITATION".equals(citationFailure.code)) throw citationFailure;
                log.warn("Assistant citation format rejected; retrying once: requestId={} clientRef={}",
                        correlationId, AssistantMonitoringService.safeId(request.clientMessageId()));
                if (queryRecovery != null) queryRecovery.validate(context);
                generated = AssistantToolRegistry.withOwner(owner,
                        () -> provider.generate(question, citations.repairInstruction(), context.text()));
                verification = answerValidator.verify(question, generated, context.chunks(), traceSubQueries);
            }
            monitoring.recordAnswerVerification(verification.passed(), verification.citationValid(), verification.warnings().size());
            if (!verification.warnings().isEmpty()) {
                log.info("Assistant answer verification diagnostics: requestId={} passed={} grounding={} numericOk={} subQueryCov={} warnings={}",
                        correlationId, verification.passed(), verification.lexicalGroundedness(),
                        verification.numericConsistent(), verification.subQueryCoverage(), verification.warnings().size());
            }
            CitationValidationService.Validated validated = verification.validated();
            List<Source> sources = new ArrayList<>();
            if (queryRecovery != null) queryRecovery.validate(context);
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
            var retrievedDocumentIds = context.chunks().stream()
                    .map(chunk -> store.index(chunk.indexId()).documentId()).distinct().toList();
            long totalMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ragStartedNanos);
            log.info("Assistant generation: requestId={} clientRef={} scope={} retrieval={} provider={} sourceDocumentIds={} grounded={} confidence={} totalDurationMs={}",
                    correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), ChatScope.GLOBAL, context.retrievalMode(),
                    generated.provider(), retrievedDocumentIds, generated.grounded(), generated.confidence(), totalMs);
            String persistedSessionId = request.sessionId();
            if (owner > 0 && !context.chunks().isEmpty()) {
                List<Source> persisted = List.of();
                String savedSessionId = request.sessionId();
                try {
                    savedSessionId = conversations.saveGlobalEvidence(owner, request.sessionId(),
                            request.clientMessageId(), original, answer, context.chunks(), true);
                    persisted = conversations.standaloneSources(owner, request.clientMessageId());
                } catch (AssistantFailure rejectedSource) {
                    throw rejectedSource;
                } catch (RuntimeException historyError) {
                    // The answer and its in-memory sources were already validated against
                    // this retrieval context. A history persistence failure must not return
                    // clickable citation markers without their matching source objects.
                    log.warn("Unable to load or persist global assistant history: requestId={}", correlationId);
                }
                if (sameCitationTargets(sources, persisted)) {
                    sources = persisted;
                } else {
                    retrieval.revalidateGlobal(context);
                }
                persistedSessionId = savedSessionId;
            }
            String retrievalCode="KEYWORD_FALLBACK".equals(context.retrievalMode())
                ?"KEYWORD_FALLBACK":context.partial()?"PARTIAL_CONTEXT":null;
            // Self-RAG bounded post-generation reflection check (0 extra LLM calls; never loops).
            // Prevents unsupported / insufficient / contradictory outputs from entering Shared Semantic Cache.
            if (selfRagEvaluator != null) {
                var reflection = selfRagEvaluator.evaluate(question, context.chunks(), answer);
                log.info("Assistant self_rag: requestId={} verdict={} isRel={} isSup={} isUse={} citations={} contradiction={}",
                        correlationId, reflection.verdict(), reflection.isRelScore(), reflection.isSupScore(),
                        reflection.isUseScore(), reflection.citationMarkersFound(), reflection.contradictionDetected());
                if (reflection.verdict() == com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator.ReflectionVerdict.UNSUPPORTED) {
                    retrievalCode = "SELF_RAG_UNSUPPORTED";
                } else if (reflection.verdict() == com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator.ReflectionVerdict.INSUFFICIENT_CONTEXT) {
                    retrievalCode = "SELF_RAG_INSUFFICIENT";
                } else if (reflection.verdict() == com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator.ReflectionVerdict.CONTRADICTORY) {
                    retrievalCode = "SELF_RAG_CONTRADICTORY";
                }
            }
            // Agent 7.0 – Phase 01: Intelligent Reflection Agent post-generation audit & bounded self-revision
            boolean reflectionSecurityBlocked = false;
            if (reflectionAgent != null) {
                var actorRoles = actorRolesForRag;
                boolean actorIsAdmin = actorRoles != null && actorRoles.contains(com.hieu.edurepo.enums.RoleName.ADMIN);
                var refInput = com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionInput
                        .builder(question, answer, com.hieu.edurepo.assistant.reflection.ReflectionResult.ReflectionFlowType.RAG_QA)
                        .evidenceChunks(context.chunks())
                        .validDocumentIds(retrievedDocumentIds == null ? Set.of() : Set.copyOf(retrievedDocumentIds))
                        .actor(actorRoles, actorIsAdmin)
                        .modelVersion(generated.provider())
                        .build();
                var refOut = reflectionAgent.reflect(refInput);
                answer = refOut.finalAnswer();
                if (refOut.securityBlocked()) {
                    reflectionSecurityBlocked = true;
                    retrievalCode = "REFLECTION_SECURITY_BLOCK";
                }
                if (knowledgeAgentService != null) {
                    try {
                        knowledgeAgentService.ingestReflectionSignal(refInput, refOut);
                    } catch (RuntimeException ex) {
                        log.debug("Knowledge reflection signal skipped: {}", ex.getMessage());
                    }
                }
            }
            // Agent 8.0 – Phase 08: Async non-blocking Experience & Adaptive RAG feedback loop
            recordAdaptiveRagTurnAsync(owner, actorRolesForRag, question, routing.intent().name(),
                    adaptiveLang, adaptiveComplexity, adaptiveGuidance, context.chunks().size(),
                    sources.size(), generated.confidence(), generated.provider(),
                    retrievalCode, reflectionSecurityBlocked,
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ragStartedNanos));
            List<com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock> proactiveBlocks =
                    (owner > 0 && mentorChatOrchestrator != null)
                            ? mentorChatOrchestrator.observeAndSuggestProactively(owner, persistedSessionId, original)
                            : List.of();
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> multiIntentDocs = List.of();
            if (multiIntent != null && catalogSearchService != null
                    && multiIntent.allIntents().contains(com.hieu.edurepo.assistant.orchestration.EnhancedIntent.DOCUMENT_SEARCH)
                    && !multiIntent.secondaryIntents().isEmpty()) {
                try {
                    String kw = publicStudyKeyword(question, routing.params().keyword());
                    var docRes = catalogSearchService.search(
                            new DocumentSearchRequest(kw, CatalogSortType.BEST, 4, null, null),
                            "MULTI_INTENT_RECOMMEND", request.clientMessageId());
                    if (docRes != null && docRes.documents() != null && !docRes.documents().isEmpty()) {
                        multiIntentDocs = docRes.documents();
                    }
                } catch (RuntimeException ignored) {
                    // Best-effort secondary intent enrichment; never fail grounded RAG answer
                }
            }
            return new GlobalAnswer(answer, "ANSWER", List.copyOf(sources), retrievalCode,
                    true, routing.intent().name(), generated.provider(), answer, multiIntentDocs, multiIntentDocs.size(),
                    generated.provider(), generated.difficulty(), generated.routeReason(), true, generated.confidence(),
                    ChatScope.GLOBAL.name()).withSessionId(persistedSessionId).withStructuredBlocks(proactiveBlocks);
        } catch (AssistantFailure e) {
            long stageDurationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStartedNanos);
            long totalDurationMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ragStartedNanos);
            log.warn("Assistant failure: requestId={} clientMessageId={} stage={} code={} status={} stageDurationMs={} totalDurationMs={} causeType={} fallback=none",
                    correlationId, AssistantMonitoringService.safeId(request.clientMessageId()), stage, e.code, e.status, stageDurationMs, totalDurationMs,
                    e.getCause() == null ? e.getClass().getSimpleName() : e.getCause().getClass().getSimpleName());
            reportChatFailureToSelfHealing(stage, e, correlationId, owner);
            return new GlobalAnswer(
                    failureMessage(stage, e), "ERROR", List.of(), e.code,
                    false, routing.intent().name(), "RAG", failureMessage(stage, e), List.of(), 0
            );
        }
    }

    private static com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity classifyAdaptiveComplexity(String question) {
        if (question == null || question.isBlank()) {
            return com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity.SIMPLE;
        }
        int len = question.strip().length();
        String lower = question.toLowerCase(Locale.ROOT);
        boolean multiHop = lower.contains("so sánh") || lower.contains("compare")
                || lower.contains("khác nhau") || lower.contains("phân tích")
                || lower.contains("kiến trúc") || len > 140;
        if (multiHop) return com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity.COMPLEX_MULTI_HOP;
        return len > 55
                ? com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity.MODERATE
                : com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity.SIMPLE;
    }

    private void reportNoEvidenceSignals(
            long owner,
            String question,
            String lang,
            com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity complexity,
            com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService.SyncTurnGuidance guidance,
            long latencyMs
    ) {
        if (knowledgeAgentService != null) {
            try {
                var sig = new com.hieu.edurepo.assistant.knowledge.KnowledgeModels.KnowledgeSignal(
                        "chat_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        "RAG_EMPTY",
                        owner,
                        question,
                        lang,
                        com.hieu.edurepo.assistant.knowledge.KnowledgeModels.SkillLevel.GENERAL,
                        false, null, null,
                        0, 0, 0.0,
                        false, true, true, true,
                        false, true, true, false, false, false,
                        java.time.Instant.now().toString());
                knowledgeAgentService.ingestSignal(sig);
            } catch (RuntimeException ex) {
                log.debug("Knowledge no-evidence signal skipped: {}", ex.getMessage());
            }
        }
        if (adaptiveLearningService != null) {
            try {
                String strategyId = (guidance != null && guidance.ragStrategy() != null && guidance.ragStrategy().activeProfile() != null)
                        ? guidance.ragStrategy().activeProfile().strategyVersionId() : "baseline-v1";
                var ragOutcome = new com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.RagRetrievalOutcome(
                        strategyId, complexity, lang, 0.0, false, false, latencyMs, 0,
                        java.time.Instant.now().toString());
                adaptiveLearningService.recordTurnOutcomeAsync(null, ragOutcome);
            } catch (RuntimeException ex) {
                log.debug("Adaptive no-evidence outcome skipped: {}", ex.getMessage());
            }
        }
    }

    private void recordAdaptiveRagTurnAsync(
            long owner,
            Set<com.hieu.edurepo.enums.RoleName> actorRoles,
            String question,
            String intent,
            String lang,
            com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.QueryComplexity complexity,
            com.hieu.edurepo.assistant.learning.AdaptiveLearningOrchestratorService.SyncTurnGuidance guidance,
            int chunksReturned,
            int citationCount,
            double confidence,
            String modelVersion,
            String retrievalCode,
            boolean securityBlocked,
            long totalDurationMs
    ) {
        if (adaptiveLearningService == null || securityBlocked) return;
        try {
            boolean grounded = !"SELF_RAG_UNSUPPORTED".equals(retrievalCode)
                    && !"SELF_RAG_CONTRADICTORY".equals(retrievalCode);
            boolean citationValid = citationCount > 0;
            double evidenceScore = Math.max(0.0, Math.min(1.0,
                    confidence > 0.0 ? confidence : (chunksReturned > 0 ? 0.72 : 0.0)));
            String strategyId = (guidance != null && guidance.ragStrategy() != null && guidance.ragStrategy().activeProfile() != null)
                    ? guidance.ragStrategy().activeProfile().strategyVersionId() : "baseline-v1";
            var expReq = new com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.ExperienceWriteRequest(
                    "GLOBAL_RAG_QA",
                    intent,
                    com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.ExperienceScope.USER_PRIVATE,
                    com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.ExperienceTier.SHORT_TERM,
                    owner,
                    actorRoles,
                    question,
                    strategyId,
                    List.of("rag.retrieve", "ollama.generate"),
                    grounded ? "GROUNDED_ANSWER" : ("WEAK_GROUNDING:" + retrievalCode),
                    grounded && citationValid,
                    evidenceScore,
                    totalDurationMs,
                    null,
                    modelVersion == null ? "edurepo-qwen35:2b" : modelVersion
            );
            var ragOutcome = new com.hieu.edurepo.assistant.learning.AdaptiveLearningModels.RagRetrievalOutcome(
                    strategyId, complexity, lang, evidenceScore, citationValid, grounded,
                    totalDurationMs, chunksReturned, java.time.Instant.now().toString());
            adaptiveLearningService.recordTurnOutcomeAsync(expReq, ragOutcome);
        } catch (RuntimeException ex) {
            log.debug("Adaptive learning async recording skipped: {}", ex.getMessage());
        }
    }

    private void reportChatFailureToSelfHealing(String stage, AssistantFailure failure, String correlationId, long owner) {
        if (selfHealingAgentService == null || failure == null) return;
        if ("CANCELLED".equals(failure.code) || failure.status < 500) return;
        final String sourceComponent = "provider".equals(stage) ? "OLLAMA" : "RAG";
        final String affectedResource = "provider".equals(stage) ? "ollama:chat" : "rag:global";
        final String errorCode = failure.code == null || failure.code.isBlank() ? "CHAT_FAILURE" : failure.code;
        final String msg = failure.getMessage() == null ? "Lỗi luồng hỏi đáp RAG" : failure.getMessage();
        var signal = new com.hieu.edurepo.assistant.selfhealing.SelfHealingModels.IncidentSignal(
                sourceComponent,
                errorCode,
                msg,
                affectedResource,
                null, null, null, null,
                "chat-user-" + owner,
                Set.of(com.hieu.edurepo.enums.RoleName.USER),
                true,
                2,
                1.0,
                1.0,
                Map.of("stage", stage == null ? "unknown" : stage, "requestId", correlationId == null ? "" : correlationId),
                java.time.Instant.now().toString()
        );
        // Dispatch off the user-facing HTTP thread so Self-Healing never adds latency to error responses
        Thread.ofVirtual().name("self-heal-chat-signal").start(() -> {
            try {
                selfHealingAgentService.reportAndHandle(signal, false, false);
            } catch (RuntimeException ex) {
                log.debug("Self-Healing chat failure signal ignored: {}", ex.getMessage());
            }
        });
    }

    private static String formatRemainingRestriction(long totalSeconds) {
        long sec = Math.max(1L, totalSeconds);
        long hours = sec / 3600;
        long minutes = (sec % 3600) / 60;
        long seconds = sec % 60;
        if (hours > 0 && minutes > 0) return hours + " giờ " + minutes + " phút";
        if (hours > 0) return hours + " giờ";
        if (minutes > 0 && seconds > 0) return minutes + " phút " + seconds + " giây";
        if (minutes > 0) return minutes + " phút";
        return seconds + " giây";
    }

    private static boolean sameCitationTargets(List<Source> expected, List<Source> persisted) {
        return persisted.size() == expected.size() && expected.stream().allMatch(source ->
                persisted.stream().anyMatch(saved -> saved.number() == source.number()
                        && Objects.equals(saved.documentId(), source.documentId())
                        && Objects.equals(saved.indexId(), source.indexId())
                        && Objects.equals(saved.chunkId(), source.chunkId())));
    }

    private static final java.util.regex.Pattern EXPLICIT_DOC_ID_PATTERN = java.util.regex.Pattern.compile(
            "(?:tai lieu|hoc lieu|van ban|ho so)?\\s*(?:co\\s+)?(?:id|ma|so|#)\\s*[:#]?\\s*([1-9]\\d{0,10})\\b",
            java.util.regex.Pattern.CASE_INSENSITIVE
    );

    private GlobalAnswer tryOperationalViaMcp(long owner, String question, RoutingResult routing, boolean mcpActive) {
        if (!mcpActive || question == null) return null;
        String norm = AssistantQueryRouter.removeDiacritics(question.strip().toLowerCase(Locale.ROOT));
        var docIdMatcher = EXPLICIT_DOC_ID_PATTERN.matcher(norm);
        Long explicitDocId = null;
        if (docIdMatcher.find()) {
            try {
                explicitDocId = Long.parseLong(docIdMatcher.group(1));
            } catch (NumberFormatException ignored) {}
        }

        boolean singleDocMetadataQuestion = explicitDocId != null
                && (norm.contains("chi muc") || norm.contains("index") || norm.contains("metadata")
                || norm.contains("phien ban") || norm.contains("version"));
        if (singleDocMetadataQuestion) {
            try {
                var res = mcpClient.callTool(owner, McpBusinessToolExecutor.TOOL_GET_DOCUMENT_METADATA,
                        Map.of("documentId", explicitDocId));
                String answer = McpAnswerFormatter.formatDocumentMetadata(res);
                String status = (res.isError() && !res.isAccessDenied()) ? "ERROR" : "ANSWER";
                String code = res.isAccessDenied() ? "ACCESS_DENIED"
                        : res.isError() ? res.errorCode() : "DOCUMENT_METADATA";
                return new GlobalAnswer(answer, status, List.of(), code,
                        !res.isError(), QueryIntent.DOCUMENT_METADATA_QUERY.name(), "MCP", answer, List.of(), 0,
                        "mcp", "SIMPLE", "mcp:" + McpBusinessToolExecutor.TOOL_GET_DOCUMENT_METADATA,
                        true, 1.0, ChatScope.GLOBAL.name());
            } catch (McpException ex) {
                log.warn("MCP document metadata call failed: documentId={} code={}", explicitDocId, ex.code);
                String msg = McpAnswerFormatter.formatMcpFailure(ex);
                return new GlobalAnswer(msg, "ERROR", List.of(), ex.code,
                        false, QueryIntent.DOCUMENT_METADATA_QUERY.name(), "MCP", msg, List.of(), 0,
                        "mcp", "SIMPLE", "mcp_error:" + ex.code, false, 0.0, ChatScope.GLOBAL.name());
            }
        }

        boolean indexQuestion = (norm.contains("chi muc") || norm.contains("index rag")) && explicitDocId == null;
        boolean reviewQueueQuestion = (norm.contains("hang cho") && norm.contains("duyet"))
                || norm.contains("tai lieu can duyet")
                || norm.contains("tai lieu duoc giao duyet")
                || norm.contains("danh sach kiem duyet");
        if (!indexQuestion && !reviewQueueQuestion) return null;

        String toolName = indexQuestion
                ? McpBusinessToolExecutor.TOOL_GET_ADMIN_INDEX_SUMMARY
                : McpBusinessToolExecutor.TOOL_LIST_ASSIGNED_REVIEW_DOCUMENTS;
        Map<String, Object> args = indexQuestion
                ? Map.of()
                : Map.of("page", 1, "limit", routing.params().limit() != null ? routing.params().limit() : 5);
        try {
            var res = mcpClient.callTool(owner, toolName, args);
            String answer = indexQuestion
                    ? McpAnswerFormatter.formatAdminIndexSummary(res)
                    : McpAnswerFormatter.formatAssignedReviewDocuments(res);
            String status = (res.isError() && !res.isAccessDenied()) ? "ERROR" : "ANSWER";
            String code = res.isAccessDenied() ? "ACCESS_DENIED"
                    : res.isError() ? res.errorCode() : "MCP_RESULT";
            return new GlobalAnswer(answer, status, List.of(), code,
                    !res.isError(), routing.intent().name(), "MCP", answer, List.of(), 0,
                    "mcp", "SIMPLE", "mcp:" + toolName, true, 1.0, ChatScope.GLOBAL.name());
        } catch (McpException ex) {
            log.warn("MCP operational tool call failed: tool={} code={}", toolName, ex.code);
            String msg = McpAnswerFormatter.formatMcpFailure(ex);
            return new GlobalAnswer(msg, "ERROR", List.of(), ex.code,
                    false, routing.intent().name(), "MCP", msg, List.of(), 0,
                    "mcp", "SIMPLE", "mcp_error:" + ex.code, false, 0.0, ChatScope.GLOBAL.name());
        }
    }

    private GlobalAnswer handleMyDocumentReviewStatusViaMcp(long owner, RoutingResult routing) {
        Map<String, Object> args = new LinkedHashMap<>();
        if (routing.params().documentId() != null && routing.params().documentId() > 0) {
            args.put("documentId", routing.params().documentId());
        }
        if (routing.params().keyword() != null && !routing.params().keyword().isBlank()) {
            args.put("titleKeyword", routing.params().keyword());
        }
        args.put("limit", 5);
        try {
            var res = mcpClient.callTool(owner, McpBusinessToolExecutor.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS, args);
            String answer = McpAnswerFormatter.formatMyDocumentReviewStatus(res);
            String status = (res.isError() && !res.isAccessDenied()) ? "ERROR" : "ANSWER";
            String code = res.isAccessDenied() ? "ACCESS_DENIED"
                    : res.isError() ? res.errorCode() : "USER_WORKFLOW_STATUS";
            return new GlobalAnswer(answer, status, List.of(), code,
                    !res.isError(), routing.intent().name(), "MCP", answer, List.of(), 0,
                    "mcp", "SIMPLE", "mcp:" + McpBusinessToolExecutor.TOOL_GET_MY_DOCUMENT_REVIEW_STATUS,
                    true, 1.0, ChatScope.GLOBAL.name());
        } catch (McpException ex) {
            log.warn("MCP review status tool call failed: code={}", ex.code);
            String msg = McpAnswerFormatter.formatMcpFailure(ex);
            return new GlobalAnswer(msg, "ERROR", List.of(), ex.code,
                    false, routing.intent().name(), "MCP", msg, List.of(), 0,
                    "mcp", "SIMPLE", "mcp_error:" + ex.code, false, 0.0, ChatScope.GLOBAL.name());
        }
    }

    private GlobalAnswer handleSearchPublishedViaMcp(long owner, Ask request, RoutingResult routing) {
        Map<String, Object> args = new LinkedHashMap<>();
        String keyword = routing.params().keyword() != null ? routing.params().keyword() : "";
        String department = routing.params().department() != null ? routing.params().department() : "";
        int limit = routing.params().limit() != null && routing.params().limit() > 0
                ? Math.min(routing.params().limit(), 10) : 5;
        args.put("keyword", keyword);
        if (!department.isBlank()) args.put("department", department);
        args.put("page", 1);
        args.put("limit", limit);
        try {
            var res = mcpClient.callTool(owner, McpBusinessToolExecutor.TOOL_SEARCH_PUBLISHED_DOCUMENTS, args);
            if (res.isError()) {
                String errMsg = McpAnswerFormatter.formatToolError(res);
                return new GlobalAnswer(errMsg, "ERROR", List.of(), res.errorCode(),
                        false, routing.intent().name(), "MCP", errMsg, List.of(), 0,
                        "mcp", "SIMPLE", "mcp_error:" + res.errorCode(), false, 0.0, ChatScope.GLOBAL.name());
            }
            var presentation = McpAnswerFormatter.formatSearchPublishedDocuments(res, keyword);
            GlobalAnswer ans = new GlobalAnswer(
                    presentation.markdown(), "ANSWER", List.of(),
                    presentation.empty() ? "MCP_EMPTY_RESULT" : "CATALOG_RESULT",
                    true, routing.intent().name(), "MCP", presentation.heading(),
                    presentation.cards(), presentation.cards().size(),
                    "mcp", "SIMPLE", "mcp:" + McpBusinessToolExecutor.TOOL_SEARCH_PUBLISHED_DOCUMENTS,
                    true, 1.0, ChatScope.GLOBAL.name()
            );
            return persistCatalog(owner, request, ans);
        } catch (McpException ex) {
            log.warn("MCP published search failed: code={}", ex.code);
            String msg = McpAnswerFormatter.formatMcpFailure(ex);
            return new GlobalAnswer(msg, "ERROR", List.of(), ex.code,
                    false, routing.intent().name(), "MCP", msg, List.of(), 0,
                    "mcp", "SIMPLE", "mcp_error:" + ex.code, false, 0.0, ChatScope.GLOBAL.name());
        }
    }

    private static String failureMessage(String stage, AssistantFailure e) {
        if ("internal_limit".equals(stage) && "RATE_LIMIT".equals(e.code))
            return "Bạn hỏi quá nhanh. Vui lòng đợi một phút rồi thử lại.";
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

    static boolean shouldAutoResearch(String question) {
        var scope = ResearchIntent.classify(question, "REPOSITORY").scope();
        return scope == ResearchIntent.Scope.WEB || scope == ResearchIntent.Scope.HYBRID;
    }

    static String publicStudyKeyword(String question, String routedKeyword) {
        var subject = java.util.regex.Pattern.compile(
                "(?iuU)(?:muốn học tốt|học tốt|muốn học về|học về|muốn học|trở thành|liên quan đến|lộ trình|so sánh|cuốn sách|sách|khóa học|giáo trình|tài liệu|về)\\s+"
                + "(.{2,100}?)(?=\\s*(?:[,?.!]|\\s+(?:thì|nên|như thế nào|như nào|ra sao|ra làm sao|để|từ|trong\\s+\\d+|hãy|tốt|hay nhất)\\b|\\s+cho\\s+(?:tôi|người)\\b|$))")
                .matcher(question);
        while (subject.find()) {
            String keyword = subject.group(1)
                    .replaceFirst("(?iuU)^(?:học|về|các|những|một số|cuốn|lập trình\\s+với)\\s+", "")
                    .replaceFirst("(?iuU)\\s+(?:phù hợp|liên quan|tốt|cơ bản|nâng cao)$", "")
                    .strip();
            if (keyword.length() >= 2 && keyword.length() <= 80) return keyword;
        }
        return routedKeyword != null && !routedKeyword.isBlank() && routedKeyword.length() <= 100
                ? routedKeyword : question;
    }

    private GlobalAnswer fallbackToCatalogOrServiceError(
            long owner, Ask request, String question, ResearchIntent.Decision intent,
            List<com.hieu.edurepo.assistant.dto.DocumentCardDto> alreadyFound,
            AssistantFailure webFailure) {
        List<com.hieu.edurepo.assistant.dto.DocumentCardDto> found = alreadyFound != null && !alreadyFound.isEmpty()
                ? alreadyFound : searchLearningCatalog(question, List.of(), intent.depth());
        if (!found.isEmpty()) {
            String heading = describeWebSearchFallbackNotice(webFailure)
                    + "\n\nDưới đây là các học liệu liên quan hiện có trong kho EduRepo:";
            String markdown = AssistantResponseBuilder.buildMarkdownAnswer(heading, found);
            return persistDirect(owner, request, new GlobalAnswer(markdown, "ANSWER", List.of(),
                    "CATALOG_FALLBACK", true, "LEARNING_ADVICE", "DATABASE", heading, found, found.size()));
        }
        String msg = describeWebSearchFallbackEmpty(webFailure);
        return new GlobalAnswer(msg, "ERROR", List.of(), webFailure.code, false,
                "LEARNING_ADVICE", "REPOSITORY", msg, List.of(), 0);
    }

    private static String describeWebSearchFallbackNotice(AssistantFailure failure) {
        String reason = describeWebSearchFailureReason(failure);
        return "> *Tìm kiếm Internet hiện không khả dụng. Nội dung dưới đây được tổng hợp từ học liệu nội bộ hoặc kiến thức tổng quát.* (" + reason + ")";
    }

    private static String describeWebSearchFallbackEmpty(AssistantFailure failure) {
        String reason = describeWebSearchFailureReason(failure);
        return "Tìm kiếm Internet hiện không khả dụng (" + reason
                + "), và kho học liệu EduRepo hiện chưa có tài liệu đã công bố phù hợp trực tiếp cho câu hỏi này. "
                + "Bạn có thể thử lại sau ít phút hoặc tìm kiếm theo từ khóa hẹp hơn trong kho tài liệu.";
    }

    private static String describeWebSearchFailureReason(AssistantFailure failure) {
        if (failure == null || failure.code == null) return "lỗi dịch vụ tìm kiếm AI";
        return switch (failure.code) {
            case "WEB_SEARCH_MODEL_NOT_FOUND" -> "model tìm kiếm AI chưa khả dụng";
            case "WEB_SEARCH_UNSUPPORTED" -> "model chưa hỗ trợ tìm kiếm Internet";
            case "PROVIDER_AUTH", "PROVIDER_FORBIDDEN" -> "lỗi xác thực hoặc quyền truy cập nhà cung cấp AI";
            case "PROVIDER_QUOTA" -> "tài khoản AI đã hết hạn mức";
            case "PROVIDER_RATE_LIMIT", "WEB_SEARCH_BUSY" -> "dịch vụ AI đang quá tải hoặc giới hạn tốc độ";
            case "PROVIDER_TIMEOUT" -> "quá thời gian phản hồi từ dịch vụ AI";
            case "PROVIDER_NETWORK_ERROR" -> "lỗi kết nối mạng đến dịch vụ AI";
            case "WEB_SEARCH_CIRCUIT_OPEN" -> "hệ thống đang tạm ngắt tìm kiếm Internet do lỗi liên tiếp";
            default -> "dịch vụ tìm kiếm AI tạm thời gián đoạn";
        };
    }

    private GlobalAnswer research(long owner, Ask request, String question, ResearchIntent.Decision intent,
                                  AdminWebResearchService.StreamListener listener) {
        boolean webOnly = intent.scope() == ResearchIntent.Scope.WEB;
        java.util.List<com.hieu.edurepo.assistant.dto.DocumentCardDto> internalDocuments = new java.util.ArrayList<>();
        var result = webOnly
                ? webResearch.searchStreaming(owner, question, null, intent.depth(), listener)
                : webResearch.searchStreaming(owner, question, topics -> {
                    var found = searchLearningCatalog(question, topics, intent.depth());
                    internalDocuments.addAll(found);
                    return found;
                }, intent.depth(), listener);
        String answer = result.answer();
        if (webOnly) {
            boolean found = !result.resources().isEmpty();
            return persistDirect(owner, request, new GlobalAnswer(answer, found ? "ANSWER" : "NO_EVIDENCE",
                    List.of(), "WEB_RESEARCH", found, "WEB_RESEARCH", "WEB",
                    answer, List.of(), result.resources().size(),
                    webResearch.activeModel(), intent.depth().name(), "web_research",
                    found, found ? 0.95 : 0.0, ChatScope.GLOBAL.name()));
        }
        boolean found = !internalDocuments.isEmpty() || !result.resources().isEmpty();
        return persistDirect(owner, request, new GlobalAnswer(answer, found ? "ANSWER" : "NO_EVIDENCE",
                List.of(), "HYBRID_RESEARCH", found, "HYBRID_RESEARCH", "HYBRID", answer,
                List.of(), internalDocuments.size() + result.resources().size(),
                webResearch.activeModel(), intent.depth().name(), "hybrid_research",
                found, found ? 0.95 : 0.0, ChatScope.GLOBAL.name()));
    }

    private List<com.hieu.edurepo.assistant.dto.DocumentCardDto> searchLearningCatalog(
            String question, List<String> topics, ResearchIntent.Depth depth) {
        RoutingResult parsed = router.route(question, ChatScope.GLOBAL, null);
        String base = publicStudyKeyword(question, parsed.params().keyword());
        java.util.LinkedHashSet<String> queries = new java.util.LinkedHashSet<>();
        if (base != null && !base.isBlank()) queries.add(base.strip());
        int topicLimit = depth == ResearchIntent.Depth.DEEP ? 6 : depth == ResearchIntent.Depth.STANDARD ? 4 : 1;
        if (topics != null) for (String topic : topics) {
            if (topic == null || topic.isBlank()) continue;
            String clean = topic.strip();
            if (clean.length() >= 2 && clean.length() <= 80) queries.add(clean);
            if (queries.size() >= topicLimit) break;
        }
        java.util.LinkedHashMap<Long, com.hieu.edurepo.assistant.dto.DocumentCardDto> unique = new java.util.LinkedHashMap<>();
        int maxDocuments = depth == ResearchIntent.Depth.DEEP ? 30 : 16;
        for (String keyword : queries) {
            try {
                var page = catalogSearchService.search(new DocumentSearchRequest(keyword,
                        CatalogSortType.SEARCH, depth == ResearchIntent.Depth.DEEP ? 10 : 8,
                        null, null), "HYBRID_PUBLIC_CATALOG", null);
                for (var document : page.documents()) unique.putIfAbsent(document.id(), document);
            } catch (RuntimeException failed) {
                log.warn("Learning catalog subquery failed: type={}", failed.getClass().getSimpleName());
            }
            if (unique.size() >= maxDocuments) break;
        }
        return LearningResourceRanker.rank(new java.util.ArrayList<>(unique.values()),
                question, topics, maxDocuments);
    }

    private String persistGlobalExchange(long owner, Ask request, String answer, String code) {
        if (owner <= 0) return request.sessionId();
        try {
            return conversations.saveStandaloneGlobal(owner, request.sessionId(), request.clientMessageId(),
                    request.question(), answer, code);
        } catch (RuntimeException e) {
            log.warn("Unable to persist global assistant exchange: {}", e.getClass().getSimpleName());
            return request.sessionId();
        }
    }

    private GlobalAnswer persistCatalog(long owner, Ask request, GlobalAnswer answer) {
        String sid = persistGlobalExchange(owner, request, answer.answer(), answer.code());
        if (answer.documents() != null && !answer.documents().isEmpty()) {
            rememberSessionDocuments(owner, sid != null ? sid : request.sessionId(), answer.documents());
        }
        return answer.withSessionId(sid);
    }

    private GlobalAnswer persistDirect(long owner, Ask request, GlobalAnswer answer) {
        if (!answer.success()) return answer;
        String sid = persistGlobalExchange(owner, request, answer.answer(), answer.code());
        if (answer.documents() != null && !answer.documents().isEmpty()) {
            rememberSessionDocuments(owner, sid != null ? sid : request.sessionId(), answer.documents());
        }
        return answer.withSessionId(sid);
    }
}
