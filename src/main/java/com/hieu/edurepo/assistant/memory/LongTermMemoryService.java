package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * EduRepo AI Memory 2.0 – Cross-Session Long-Term Personal Memory & Conversation Memory RAG (Layers 3 & 4).
 *
 * Uses HybridMemoryRetrievalEngine (BM25 + Named Entity Matching + Semantic Vector + Temporal Rerank via RRF)
 * and MemoryConsolidationService (per-user privacy toggles, profile extraction, episodic summaries).
 * Strictly isolated by user_id, never fabricates memories, and incurs 0 OpenAI calls on direct recall.
 */
@Service
public class LongTermMemoryService {

    private static final Logger log = LoggerFactory.getLogger(LongTermMemoryService.class);
    private static final DateTimeFormatter DISPLAY_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public record RecallOutcome(
            boolean found,
            AssistantData.GlobalAnswer answer,
            Long matchedMemoryId,
            String sourceConversationId,
            boolean crossSession,
            double score,
            long latencyMs,
            String executionSource
    ) {
        public RecallOutcome(boolean found, AssistantData.GlobalAnswer answer, Long matchedMemoryId,
                             String sourceConversationId, boolean crossSession, double score, long latencyMs) {
            this(found, answer, matchedMemoryId, sourceConversationId, crossSession, score, latencyMs,
                    found ? "HYBRID_MEMORY_RAG" : "NONE");
        }
    }

    private final AiMemoryIndexRepository memoryRepository;
    private final AiMemoryRetrievalMetricRepository metricRepository;
    private final JdbcTemplate jdbcTemplate;
    private final QuestionNormalizer normalizer;
    private final LocalEmbeddingService embeddingService;
    private final TemporalExpressionParser temporalParser;
    private final MemoryRetrievalRouter memoryRouter;
    private final SemanticConstraintValidator constraintValidator;

    private HybridMemoryRetrievalEngine hybridEngine;
    private MemoryConsolidationService consolidationService;
    private AdaptiveMemoryFeedbackService adaptiveFeedbackService;

    @Autowired
    public LongTermMemoryService(
            AiMemoryIndexRepository memoryRepository,
            AiMemoryRetrievalMetricRepository metricRepository,
            JdbcTemplate jdbcTemplate,
            QuestionNormalizer normalizer,
            LocalEmbeddingService embeddingService,
            TemporalExpressionParser temporalParser,
            MemoryRetrievalRouter memoryRouter,
            SemanticConstraintValidator constraintValidator
    ) {
        this.memoryRepository = memoryRepository;
        this.metricRepository = metricRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.normalizer = normalizer;
        this.embeddingService = embeddingService;
        this.temporalParser = temporalParser;
        this.memoryRouter = memoryRouter;
        this.constraintValidator = constraintValidator;
        this.hybridEngine = new HybridMemoryRetrievalEngine(normalizer, embeddingService, 60.0, 1.0, 1.35, 1.15);
    }

    @Autowired(required = false)
    public void setHybridEngine(HybridMemoryRetrievalEngine hybridEngine) {
        if (hybridEngine != null) this.hybridEngine = hybridEngine;
    }

    @Autowired(required = false)
    public void setConsolidationService(MemoryConsolidationService consolidationService) {
        this.consolidationService = consolidationService;
    }

    @Autowired(required = false)
    public void setAdaptiveFeedbackService(AdaptiveMemoryFeedbackService adaptiveFeedbackService) {
        this.adaptiveFeedbackService = adaptiveFeedbackService;
    }

    /**
     * Automatically index a newly completed exchange into Personal Long-Term Memory (non-blocking),
     * respecting per-user longTermMemoryEnabled setting.
     */
    public void indexExchangeAsync(
            long userId,
            String conversationId,
            String userMessageId,
            String assistantMessageId,
            String question,
            String answer,
            String code,
            LocalDateTime createdAt
    ) {
        if (userId <= 0 || conversationId == null || userMessageId == null || assistantMessageId == null) return;
        CompletableFuture.runAsync(() -> indexExchangeSync(
                userId, conversationId, userMessageId, assistantMessageId, question, answer, code, createdAt));
    }

    public void indexExchangeSync(
            long userId,
            String conversationId,
            String userMessageId,
            String assistantMessageId,
            String question,
            String answer,
            String code,
            LocalDateTime createdAt
    ) {
        if (MemoryConsolidationService.isControlExchange(code)) return;
        if (userId <= 0 || question == null || question.isBlank() || answer == null || answer.isBlank()) return;
        if (consolidationService != null
                && "".equals(consolidationService.filterHistoricalContext(userId, question + " " + answer))) return;
        if (consolidationService != null && !consolidationService.isLongTermMemoryEnabled(userId)) {
            return; // User opted out of Long-Term Memory
        }
        try {
            if (memoryRepository.existsByUserIdAndUserMessageId(userId, userMessageId)) return;
            String norm = normalizer.normalize(question);
            String qHash = normalizer.buildQuestionHash(norm);
            if (adaptiveFeedbackService != null) {
                adaptiveFeedbackService.detectAndRecordReAsk(userId, conversationId, qHash);
            }
            QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(question);

            String encodedVec = null;
            try {
                encodedVec = embeddingService.encodeVector(embeddingService.embed(question));
            } catch (Exception embEx) {
                log.debug("Personal memory embedding skipped gracefully: {}", embEx.getMessage());
            }

            AiMemoryIndexEntity e = new AiMemoryIndexEntity();
            e.setUserId(userId);
            e.setConversationId(conversationId);
            e.setUserMessageId(userMessageId);
            e.setAssistantMessageId(assistantMessageId);
            e.setQuestionHash(qHash);
            e.setOriginalQuestion(question.trim());
            e.setNormalizedQuestion(norm);
            e.setAnswerPreview(answer.length() > 560 ? answer.substring(0, 560) + "…" : answer);
            e.setResponseCode(code != null && !code.isBlank() ? code : "ANSWER");
            e.setMemoryType("ROADMAP".equals(constraints.questionFrame())
                    ? AiMemoryIndexEntity.TYPE_ROADMAP : AiMemoryIndexEntity.TYPE_CONVERSATION_QA);
            e.setAccessScope("PERSONAL");
            e.setTopic(constraints.topic());
            e.setLanguage(constraints.language());
            e.setEmbeddingModel(embeddingService.modelName());
            e.setEmbeddingDimension(embeddingService.dimension());
            e.setEmbeddingVector(encodedVec);
            e.setIndexingStatus(AiMemoryIndexEntity.STATUS_INDEXED);
            e.setQualityStatus("VALID");
            e.setSourceCreatedAt(createdAt != null ? createdAt : LocalDateTime.now());
            e.setIndexedAt(LocalDateTime.now());
            memoryRepository.save(e);

            if (consolidationService != null) {
                consolidationService.extractPersonalProfileFromExchange(userId, conversationId, question, answer);
            }
        } catch (Exception ex) {
            log.warn("Auto memory indexing failed gracefully: {}", ex.getClass().getSimpleName());
        }
    }

    /**
     * Immediately remove Personal Memory entries when a user deletes a conversation.
     */
    @Transactional
    public void deleteConversationMemory(long userId, String conversationId) {
        if (conversationId == null || conversationId.isBlank()) return;
        try {
            if (userId > 0) {
                memoryRepository.deleteByUserIdAndConversationId(userId, conversationId);
            } else {
                memoryRepository.deleteByConversationId(conversationId);
            }
        } catch (Exception ex) {
            log.warn("Failed to remove personal memory for conversationId={}: {}", conversationId, ex.getClass().getSimpleName());
        }
    }

    /**
     * Cross-session Long-Term Personal Memory recall strictly scoped to ownerId using RRF Hybrid Retrieval.
     */
    public RecallOutcome recall(long ownerId, String currentSessionId, String rawQuestion, boolean isAdmin) {
        long startNs = System.nanoTime();
        MemoryRetrievalRouter.MemoryIntent intent = memoryRouter.classify(rawQuestion);

        // Respect per-user Long-Term Memory toggle
        if (consolidationService != null && !consolidationService.isLongTermMemoryEnabled(ownerId)) {
            long ms = elapsedMs(startNs);
            String disabledMsg = "Bộ nhớ dài hạn cá nhân hiện đang tắt trong cài đặt chatbot của bạn. Bạn có thể bật lại trong mục **Bộ nhớ cá nhân** để EduRepo AI truy xuất lịch sử hội thoại xuyên phiên.";
            var ans = new AssistantData.GlobalAnswer(
                    disabledMsg, "ANSWER", List.of(), "MEMORY_DISABLED", true,
                    intent.name(), "PERSONAL_MEMORY", disabledMsg, List.of(), 0,
                    "long-term-memory", "MEMORY", "memory_disabled", false, 0.0d, "GLOBAL");
            return new RecallOutcome(false, ans, null, null, false, 0.0d, ms, "NONE");
        }

        TemporalExpressionParser.TimeFilter timeFilter = temporalParser.parse(rawQuestion);

        LocalDateTime now = LocalDateTime.now();
        List<AiMemoryIndexEntity> rawCandidates = timeFilter.hasDateBounds()
                ? memoryRepository.findByUserIdInRange(ownerId, timeFilter.from(), timeFilter.to())
                : memoryRepository.findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(
                        ownerId, AiMemoryIndexEntity.STATUS_INDEXED);
        List<AiMemoryIndexEntity> candidates = rawCandidates.stream()
                .filter(m -> !MemoryConsolidationService.isControlExchange(m.getResponseCode()))
                .filter(m -> consolidationService == null || !"".equals(consolidationService.filterHistoricalContext(
                        ownerId, Objects.toString(m.getOriginalQuestion(), "") + " " + Objects.toString(m.getAnswerPreview(), ""))))
                .filter(m -> m.isValidAt(now) && m.getQualityScore() >= 0.25d)
                .toList();

        if (candidates.isEmpty()) {
            long ms = elapsedMs(startNs);
            recordMetricSafely(ownerId, intent.name(), false, false, null, null, ms);
            return new RecallOutcome(false, buildNotFoundAnswer(timeFilter), null, null, false, 0.0d, ms, "NONE");
        }

        // Handle Personalized Next-Step Recommendation based on real retrieved history & user profile
        if (intent == MemoryRetrievalRouter.MemoryIntent.PERSONALIZED_RECOMMENDATION) {
            return buildPersonalizedRecommendation(ownerId, currentSessionId, candidates, isAdmin, startNs);
        }

        String queryFocus = stripRecallBoilerplate(rawQuestion);
        boolean isPureTimeQuery = queryFocus.length() < 3 && timeFilter.hasDateBounds();

        // Execute Layer 3 RRF Hybrid Memory Retrieval (BM25 + Entity + Semantic + Temporal)
        HybridMemoryRetrievalEngine.RetrievalBundle bundle = hybridEngine.retrieve(
                queryFocus, candidates, timeFilter, isPureTimeQuery);

        if (bundle.results().isEmpty()) {
            long ms = elapsedMs(startNs);
            recordMetricSafely(ownerId, intent.name(), false, false, null, null, ms);
            return new RecallOutcome(false, buildNotFoundAnswer(timeFilter), null, null, false, 0.0d, ms, "NONE");
        }

        List<HybridMemoryRetrievalEngine.RankedMemory> ranked = bundle.results();
        HybridMemoryRetrievalEngine.RankedMemory best = ranked.get(0);
        AiMemoryIndexEntity topMem = best.entity();
        boolean crossSession = currentSessionId == null || !currentSessionId.equals(topMem.getConversationId());
        String execSource = bundle.executionSource();

        // Multi-item History Search / Summary
        if ((intent == MemoryRetrievalRouter.MemoryIntent.HISTORY_SEARCH
                || intent == MemoryRetrievalRouter.MemoryIntent.HISTORY_SUMMARY)
                && ranked.size() > 1
                && (isPureTimeQuery || rawQuestion.toLowerCase(Locale.ROOT).contains("những câu")
                    || rawQuestion.toLowerCase(Locale.ROOT).contains("tổng hợp")
                    || rawQuestion.toLowerCase(Locale.ROOT).contains("tóm tắt"))) {
            StringBuilder listMd = new StringBuilder();
            listMd.append("### Lịch sử hội thoại của bạn\n\n");
            int limit = Math.min(8, ranked.size());
            for (int i = 0; i < limit; i++) {
                AiMemoryIndexEntity m = ranked.get(i).entity();
                listMd.append(i + 1).append(". **").append(m.getSourceCreatedAt().format(DISPLAY_DATE))
                        .append("** — *").append(m.getOriginalQuestion()).append("*\n");
                if (m.getAnswerPreview() != null && !m.getAnswerPreview().isBlank()) {
                    String snip = m.getAnswerPreview().length() > 180
                            ? m.getAnswerPreview().substring(0, 180) + "…" : m.getAnswerPreview();
                    listMd.append("   ").append(snip).append("\n");
                }
            }
            long ms = elapsedMs(startNs);
            memoryRepository.incrementRetrievalCount(topMem.getId(), LocalDateTime.now());
            recordMetricSafely(ownerId, intent.name(), true, crossSession, topMem.getId(), best.rrfScore(), ms);
            var recallMeta = new AssistantData.MemoryRecallMeta(
                    topMem.getConversationId(),
                    topMem.getSourceCreatedAt().format(DISPLAY_DATE),
                    fetchSessionTitle(ownerId, topMem.getConversationId()),
                    topMem.getOriginalQuestion(),
                    crossSession
            );
            var ans = buildMemoryAnswer(listMd.toString(), "ANSWER", intent.name(), execSource, recallMeta, isAdmin, ms, best.rrfScore());
            return new RecallOutcome(true, ans, topMem.getId(), topMem.getConversationId(), crossSession, best.rrfScore(), ms, execSource);
        }

        // Direct rich recall from original assistant_messages (preserves 100% of cards, logos, images, citations!)
        String originalAnswer = fetchOriginalAnswer(ownerId, topMem.getConversationId(), topMem.getAssistantMessageId());
        if (originalAnswer == null || originalAnswer.isBlank()) {
            originalAnswer = topMem.getAnswerPreview() != null ? topMem.getAnswerPreview() : "";
        }
        String preservedCode = topMem.getResponseCode() != null && !topMem.getResponseCode().isBlank()
                ? topMem.getResponseCode()
                : CachedResponsePayload.inferCodeForLegacyEntry("", "", originalAnswer);

        long ms = elapsedMs(startNs);
        memoryRepository.incrementRetrievalCount(topMem.getId(), LocalDateTime.now());
        recordMetricSafely(ownerId, intent.name(), true, crossSession, topMem.getId(), best.rrfScore(), ms);

        var recallMeta = new AssistantData.MemoryRecallMeta(
                topMem.getConversationId(),
                topMem.getSourceCreatedAt().format(DISPLAY_DATE),
                fetchSessionTitle(ownerId, topMem.getConversationId()),
                topMem.getOriginalQuestion(),
                crossSession
        );
        var ans = buildMemoryAnswer(originalAnswer, preservedCode, intent.name(), execSource, recallMeta, isAdmin, ms, best.rrfScore());
        return new RecallOutcome(true, ans, topMem.getId(), topMem.getConversationId(), crossSession, best.rrfScore(), ms, execSource);
    }

    private RecallOutcome buildPersonalizedRecommendation(
            long ownerId, String currentSessionId, List<AiMemoryIndexEntity> history, boolean isAdmin, long startNs
    ) {
        Map<String, Long> topicCounts = new LinkedHashMap<>();
        for (AiMemoryIndexEntity m : history) {
            String topic = m.getTopic() != null ? m.getTopic() : "Kiến thức chung";
            topicCounts.merge(topic, 1L, Long::sum);
        }
        List<UserMemoryItemEntity> profile = consolidationService != null
                ? consolidationService.listActiveUserMemories(ownerId) : List.of();

        StringBuilder sb = new StringBuilder();
        sb.append("### Đề xuất bước học tiếp theo dựa trên lịch sử của bạn\n\n");
        sb.append("**Các chủ đề bạn đã quan tâm gần đây:**\n");
        topicCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(5)
                .forEach(e -> sb.append("- **").append(e.getKey()).append("** (").append(e.getValue()).append(" lần trao đổi)\n"));

        if (!profile.isEmpty()) {
            sb.append("\n**Hồ sơ học tập cá nhân đang ghi nhớ:**\n");
            for (int i = 0; i < Math.min(4, profile.size()); i++) {
                sb.append("- ").append(profile.get(i).getContent()).append("\n");
            }
        }

        sb.append("\n**Hội thoại gần nhất làm căn cứ:**\n");
        for (int i = 0; i < Math.min(3, history.size()); i++) {
            AiMemoryIndexEntity m = history.get(i);
            sb.append(i + 1).append(". [").append(m.getSourceCreatedAt().format(DISPLAY_DATE))
                    .append("] ").append(m.getOriginalQuestion()).append("\n");
        }
        sb.append("\nBạn có thể yêu cầu mình đi sâu vào bài tập thực hành, tối ưu kiến trúc, hoặc kiểm thử tự động cho chủ đề chính ở trên.");

        AiMemoryIndexEntity latest = history.get(0);
        boolean crossSession = currentSessionId == null || !currentSessionId.equals(latest.getConversationId());
        long ms = elapsedMs(startNs);
        recordMetricSafely(ownerId, "PERSONALIZED_RECOMMENDATION", true, crossSession, latest.getId(), 1.0d, ms);

        var recallMeta = new AssistantData.MemoryRecallMeta(
                latest.getConversationId(),
                latest.getSourceCreatedAt().format(DISPLAY_DATE),
                fetchSessionTitle(ownerId, latest.getConversationId()),
                latest.getOriginalQuestion(),
                crossSession
        );
        var ans = buildMemoryAnswer(sb.toString(), "ANSWER", "PERSONALIZED_RECOMMENDATION",
                "CONVERSATION_MEMORY_RAG", recallMeta, isAdmin, ms, 1.0d);
        return new RecallOutcome(true, ans, latest.getId(), latest.getConversationId(), crossSession, 1.0d, ms, "CONVERSATION_MEMORY_RAG");
    }

    private String stripRecallBoilerplate(String raw) {
        String folded = normalizer.stripDiacritics(normalizer.normalize(raw));
        return folded
                .replaceAll("\\b(ban con nho|ban co nho|co nho khong|nho khong|tim lai|xem lai|tiep tuc|tong hop lai|tom tat|toi da hoi|nhung cau nao|nhung cau|gi khong|nhu the nao|ma ban da tao cho toi|ma ban da lap cho toi|ban da tao cho toi|ban da lap cho toi|ban da gioi thieu|ban gioi thieu|ban da tra loi|cho toi|cua toi|hom nay|hom qua|hom kia|tuan truoc|thang truoc|hom truoc|lan truoc|lan gan nhat|lan dau tien|\\d+\\s*(ngay|tuan|thang)\\s*(truoc|qua)|ngay\\s*\\d{1,2}[/-]\\d{1,2}(?:[/-]\\d{4})?)\\b", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String fetchOriginalAnswer(long ownerId, String sessionId, String assistantMessageId) {
        try {
            List<String> rows = jdbcTemplate.query("""
                    SELECT m.content
                    FROM assistant_messages m
                    JOIN assistant_sessions s ON s.id = m.session_id
                    WHERE m.id = ? AND m.session_id = ? AND s.owner_id = ?
                    """, (rs, i) -> rs.getString("content"), assistantMessageId, sessionId, ownerId);
            return rows.isEmpty() ? null : rows.get(0);
        } catch (Exception ex) {
            return null;
        }
    }

    private String fetchSessionTitle(long ownerId, String sessionId) {
        try {
            List<String> rows = jdbcTemplate.query(
                    "SELECT title FROM assistant_sessions WHERE id = ? AND owner_id = ?",
                    (rs, i) -> rs.getString("title"), sessionId, ownerId);
            return rows.isEmpty() ? "Hội thoại trước" : rows.get(0);
        } catch (Exception ex) {
            return "Hội thoại trước";
        }
    }

    private AssistantData.GlobalAnswer buildMemoryAnswer(
            String markdown,
            String code,
            String intent,
            String executionSource,
            AssistantData.MemoryRecallMeta recallMeta,
            boolean isAdmin,
            long latencyMs,
            double score
    ) {
        AssistantData.CacheMetadata adminMeta = isAdmin
                ? new AssistantData.CacheMetadata(executionSource, latencyMs, false, score, null)
                : null;
        return new AssistantData.GlobalAnswer(
                markdown,
                "ANSWER",
                List.of(),
                code,
                true,
                intent,
                executionSource,
                markdown,
                List.of(),
                CachedResponsePayload.extractWebResources(markdown).size(),
                "hram-memory",
                "MEMORY",
                executionSource,
                true,
                score,
                "GLOBAL",
                null,
                null,
                adminMeta,
                recallMeta
        );
    }

    private AssistantData.GlobalAnswer buildNotFoundAnswer(TemporalExpressionParser.TimeFilter filter) {
        String periodNote = (filter != null && filter.matchedExpression() != null)
                ? " trong khoảng thời gian \"" + filter.matchedExpression() + "\"" : "";
        String msg = "Mình đã kiểm tra lịch sử hội thoại của bạn" + periodNote
                + " nhưng chưa tìm thấy cuộc trao đổi nào khớp với yêu cầu này. Bạn có thể nêu rõ chủ đề hoặc đặt lại câu hỏi mới để mình hỗ trợ ngay.";
        return new AssistantData.GlobalAnswer(
                msg, "ANSWER", List.of(), "MEMORY_NOT_FOUND", true,
                "MEMORY_RECALL", "NONE", msg, List.of(), 0,
                "hram-memory", "MEMORY", "memory_not_found", false, 0.0d, "GLOBAL"
        );
    }

    private void recordMetricSafely(
            long userId, String intent, boolean hit, boolean crossSession,
            Long matchedMemoryId, Double similarity, long latencyMs
    ) {
        try {
            AiMemoryRetrievalMetricEntity m = new AiMemoryRetrievalMetricEntity();
            m.setUserId(userId);
            m.setIntent(intent);
            m.setHit(hit);
            m.setCrossSession(crossSession);
            m.setMatchedMemoryId(matchedMemoryId);
            m.setSimilarityScore(similarity);
            m.setLatencyMs(Math.max(0L, latencyMs));
            m.setApiCalled(false);
            metricRepository.save(m);
        } catch (Exception ignored) {
        }
    }

    private long elapsedMs(long startNs) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
    }
}
