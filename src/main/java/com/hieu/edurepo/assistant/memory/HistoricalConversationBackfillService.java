package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Historical Conversation Backfill Service (P0):
 * Reads pre-existing Q&A pairs from assistant_sessions + assistant_messages in batches,
 * indexes them into Personal Long-Term Memory (ai_memory_index) with local embeddings (0 API cost),
 * and promotes eligible general-knowledge/research answers into Shared AI Response Cache (ai_response_cache)
 * with full v2 rich payload.
 *
 * Guarantees: idempotent (zero duplicates on repeated runs), checkpointed, pause/resume capable,
 * never calls OpenAI Chat/Embedding/WebSearch API, never modifies original messages, never slows startup.
 */
@Service
public class HistoricalConversationBackfillService {

    private static final Logger log = LoggerFactory.getLogger(HistoricalConversationBackfillService.class);
    private static final int DEFAULT_BATCH_SIZE = 50;

    public record HistoricalPair(
            long ownerId,
            String sessionId,
            String scopeType,
            String userMessageId,
            String assistantMessageId,
            String question,
            String answer,
            String code,
            LocalDateTime createdAt
    ) {}

    private final JdbcTemplate jdbcTemplate;
    private final AiMemoryIndexRepository memoryRepository;
    private final AiMemoryIndexingJobRepository jobRepository;
    private final AiResponseCacheService cacheService;
    private final AiResponseCacheRepository cacheRepository;
    private final QuestionNormalizer normalizer;
    private final AiCacheEligibilityPolicy eligibilityPolicy;
    private final LocalEmbeddingService embeddingService;
    private final UserRepository userRepository;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean pauseRequested = new AtomicBoolean(false);

    public HistoricalConversationBackfillService(
            JdbcTemplate jdbcTemplate,
            AiMemoryIndexRepository memoryRepository,
            AiMemoryIndexingJobRepository jobRepository,
            AiResponseCacheService cacheService,
            AiResponseCacheRepository cacheRepository,
            QuestionNormalizer normalizer,
            AiCacheEligibilityPolicy eligibilityPolicy,
            LocalEmbeddingService embeddingService,
            UserRepository userRepository
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.memoryRepository = memoryRepository;
        this.jobRepository = jobRepository;
        this.cacheService = cacheService;
        this.cacheRepository = cacheRepository;
        this.normalizer = normalizer;
        this.eligibilityPolicy = eligibilityPolicy;
        this.embeddingService = embeddingService;
        this.userRepository = userRepository;
    }

    public boolean isRunning() {
        return running.get();
    }

    public void requestPause() {
        pauseRequested.set(true);
    }

    public CompletableFuture<AiMemoryIndexingJobEntity> startAsync() {
        return CompletableFuture.supplyAsync(() -> runBackfill(DEFAULT_BATCH_SIZE, false));
    }

    public CompletableFuture<AiMemoryIndexingJobEntity> resumeAsync() {
        return CompletableFuture.supplyAsync(() -> runBackfill(DEFAULT_BATCH_SIZE, true));
    }

    /**
     * Execute checkpointed, idempotent batch backfill over all historical conversations.
     */
    public AiMemoryIndexingJobEntity runBackfill(int batchSize, boolean resumeFromCheckpoint) {
        int safeBatch = Math.max(10, Math.min(200, batchSize));
        if (!running.compareAndSet(false, true)) {
            return jobRepository.findTopByOrderByIdDesc().orElseGet(AiMemoryIndexingJobEntity::new);
        }
        pauseRequested.set(false);

        AiMemoryIndexingJobEntity job;
        if (resumeFromCheckpoint) {
            job = jobRepository.findTopByOrderByIdDesc()
                    .filter(j -> AiMemoryIndexingJobEntity.STATUS_PAUSED.equals(j.getStatus())
                            || AiMemoryIndexingJobEntity.STATUS_FAILED.equals(j.getStatus()))
                    .orElseGet(AiMemoryIndexingJobEntity::new);
            job.setAttempts(job.getAttempts() + 1);
        } else {
            job = new AiMemoryIndexingJobEntity();
        }
        job.setStatus(AiMemoryIndexingJobEntity.STATUS_RUNNING);
        job.setErrorMessage(null);
        job = jobRepository.save(job);

        Map<Long, Boolean> adminRoleCache = new HashMap<>();
        try {
            LocalDateTime cursorTime = resumeFromCheckpoint ? job.getLastProcessedCreatedAt() : null;
            String cursorMsgId = resumeFromCheckpoint ? job.getLastProcessedMessageId() : "";

            while (true) {
                if (pauseRequested.get()) {
                    job.setStatus(AiMemoryIndexingJobEntity.STATUS_PAUSED);
                    return jobRepository.save(job);
                }

                List<HistoricalPair> batch = fetchHistoricalBatch(cursorTime, cursorMsgId, safeBatch);
                if (batch.isEmpty()) {
                    break;
                }

                for (HistoricalPair pair : batch) {
                    job.setTotalScanned(job.getTotalScanned() + 1);
                    cursorTime = pair.createdAt();
                    cursorMsgId = pair.userMessageId();

                    try {
                        processPair(pair, job, adminRoleCache);
                    } catch (Exception ex) {
                        job.setErrorCount(job.getErrorCount() + 1);
                        log.warn("Historical backfill error for msgId={}: {}", pair.userMessageId(), ex.getMessage());
                    }
                }

                // Persist checkpoint after each batch
                job.setLastProcessedCreatedAt(cursorTime);
                job.setLastProcessedMessageId(cursorMsgId);
                job = jobRepository.save(job);

                if (batch.size() < safeBatch) {
                    break;
                }
            }

            job.setStatus(AiMemoryIndexingJobEntity.STATUS_COMPLETED);
            job.setFinishedAt(LocalDateTime.now());
            return jobRepository.save(job);
        } catch (Exception fatal) {
            job.setStatus(AiMemoryIndexingJobEntity.STATUS_FAILED);
            job.setErrorMessage(fatal.getMessage() != null ? fatal.getMessage().substring(0, Math.min(480, fatal.getMessage().length())) : "BACKFILL_ERROR");
            return jobRepository.save(job);
        } finally {
            running.set(false);
        }
    }

    /**
     * Retry any previously failed memory index rows.
     */
    public int retryFailedRecords() {
        List<AiMemoryIndexEntity> failed = memoryRepository.findByIndexingStatus(AiMemoryIndexEntity.STATUS_FAILED);
        int fixed = 0;
        for (AiMemoryIndexEntity item : failed) {
            try {
                float[] vec = embeddingService.embed(item.getOriginalQuestion());
                item.setEmbeddingModel(embeddingService.modelName());
                item.setEmbeddingDimension(embeddingService.dimension());
                item.setEmbeddingVector(embeddingService.encodeVector(vec));
                item.setIndexingStatus(AiMemoryIndexEntity.STATUS_INDEXED);
                item.setIndexedAt(LocalDateTime.now());
                memoryRepository.save(item);
                fixed++;
            } catch (Exception ex) {
                log.warn("Retry failed for memoryId={}: {}", item.getId(), ex.getMessage());
            }
        }
        return fixed;
    }

    private void processPair(HistoricalPair pair, AiMemoryIndexingJobEntity job, Map<Long, Boolean> adminRoleCache) {
        if (pair.question() == null || pair.question().isBlank()
                || pair.answer() == null || pair.answer().isBlank()) {
            return;
        }
        // Idempotent check: skip if already indexed for this user + message
        if (memoryRepository.existsByUserIdAndUserMessageId(pair.ownerId(), pair.userMessageId())) {
            return;
        }

        String norm = normalizer.normalize(pair.question());
        String qHash = normalizer.buildQuestionHash(norm);
        QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(pair.question());

        String encodedVec = null;
        try {
            float[] vec = embeddingService.embed(pair.question());
            encodedVec = embeddingService.encodeVector(vec);
        } catch (Exception embEx) {
            log.warn("Local embedding failed during backfill for msgId={}: {}", pair.userMessageId(), embEx.getMessage());
        }

        String safeCode = resolveHistoricalCode(pair.code(), pair.answer());
        boolean isErrorAnswer = isErrorOrIncompleteAnswer(safeCode, pair.answer());

        AiMemoryIndexEntity mem = new AiMemoryIndexEntity();
        mem.setUserId(pair.ownerId());
        mem.setConversationId(pair.sessionId());
        mem.setUserMessageId(pair.userMessageId());
        mem.setAssistantMessageId(pair.assistantMessageId());
        mem.setQuestionHash(qHash);
        mem.setOriginalQuestion(pair.question().trim());
        mem.setNormalizedQuestion(norm);
        mem.setAnswerPreview(buildPreview(pair.answer()));
        mem.setResponseCode(safeCode);
        mem.setMemoryType(detectMemoryType(constraints, pair.answer()));
        mem.setAccessScope("PERSONAL");
        mem.setTopic(constraints.topic());
        mem.setLanguage(constraints.language());
        mem.setEmbeddingModel(embeddingService.modelName());
        mem.setEmbeddingDimension(embeddingService.dimension());
        mem.setEmbeddingVector(encodedVec);
        mem.setIndexingStatus(isErrorAnswer ? AiMemoryIndexEntity.STATUS_INCOMPLETE : AiMemoryIndexEntity.STATUS_INDEXED);
        mem.setQualityStatus(isErrorAnswer ? "REJECTED" : "VALID");
        mem.setSourceCreatedAt(pair.createdAt() != null ? pair.createdAt() : LocalDateTime.now());
        mem.setIndexedAt(LocalDateTime.now());

        // Promote eligible historical Q&A into Shared AI Response Cache (with strict RBAC & privacy guard)
        if (!isErrorAnswer && !"SINGLE_DOCUMENT".equalsIgnoreCase(pair.scopeType())) {
            boolean isAdmin = adminRoleCache.computeIfAbsent(pair.ownerId(), this::isUserAdmin);
            boolean isWebCode = "WEB_RESEARCH".equals(safeCode) || "HYBRID_RESEARCH".equals(safeCode);
            String searchMode = "WEB_RESEARCH".equals(safeCode) ? "WEB" : (isWebCode ? "HYBRID" : "REPOSITORY");
            String intentHint = isWebCode ? "HYBRID" : "GLOBAL_CHAT";

            var lookupReq = new AiResponseCacheService.LookupRequest(
                    pair.question(), searchMode, isAdmin, false, null, false, intentHint);
            var eligibility = eligibilityPolicy.evaluateQuestion(
                    pair.question(), searchMode, isAdmin, false, null, false);

            if (!eligibility.eligible()) {
                job.setSkippedSecurityCount(job.getSkippedSecurityCount() + 1);
            } else {
                String source = "WEB_RESEARCH".equals(safeCode) ? "WEB"
                        : ("HYBRID_RESEARCH".equals(safeCode) ? "HYBRID" : "RAG");
                var webCards = CachedResponsePayload.extractWebResources(pair.answer());
                var reconstructed = new AssistantData.GlobalAnswer(
                        pair.answer(),
                        "ANSWER",
                        List.of(),
                        safeCode,
                        true,
                        intentHint,
                        source,
                        pair.answer(),
                        List.of(),
                        webCards.size(),
                        "gpt-6-luna",
                        "STANDARD",
                        "historical_backfill",
                        true,
                        0.95,
                        "GLOBAL"
                );
                var syntheticLookup = AiResponseCacheService.LookupOutcome.miss(
                        eligibility, null, norm, qHash, constraints, 0L);
                cacheService.store(lookupReq, syntheticLookup, reconstructed, 0L);
                job.setSharedPromotedCount(job.getSharedPromotedCount() + 1);
            }
        } else {
            job.setSkippedSecurityCount(job.getSkippedSecurityCount() + 1);
        }

        memoryRepository.save(mem);
        job.setIndexedCount(job.getIndexedCount() + 1);
    }

    private List<HistoricalPair> fetchHistoricalBatch(LocalDateTime cursorTime, String cursorMsgId, int limit) {
        String baseSql = """
                SELECT s.owner_id, s.id AS session_id, COALESCE(s.scope_type, 'GLOBAL_CORPUS') AS scope_type,
                       u.id AS user_msg_id, a.id AS assistant_msg_id,
                       u.content AS question, a.content AS answer, COALESCE(a.code, 'ANSWER') AS code,
                       u.created_at AS created_at
                FROM assistant_messages u
                JOIN assistant_sessions s ON s.id = u.session_id
                JOIN assistant_messages a ON a.session_id = u.session_id
                     AND a.sequence_number = u.sequence_number + 1
                     AND a.role = 'ASSISTANT'
                     AND a.status = 'COMPLETED'
                WHERE u.role = 'USER'
                  AND u.status = 'COMPLETED'
                """;
        if (cursorTime == null) {
            String sql = baseSql + " ORDER BY u.created_at ASC, u.id ASC LIMIT ?";
            return jdbcTemplate.query(sql, (rs, i) -> mapPair(rs), limit);
        }
        String sql = baseSql
                + " AND (u.created_at > ? OR (u.created_at = ? AND u.id > ?))"
                + " ORDER BY u.created_at ASC, u.id ASC LIMIT ?";
        Timestamp ts = Timestamp.valueOf(cursorTime);
        return jdbcTemplate.query(sql, (rs, i) -> mapPair(rs), ts, ts, cursorMsgId == null ? "" : cursorMsgId, limit);
    }

    private HistoricalPair mapPair(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp ts = rs.getTimestamp("created_at");
        return new HistoricalPair(
                rs.getLong("owner_id"),
                rs.getString("session_id"),
                rs.getString("scope_type"),
                rs.getString("user_msg_id"),
                rs.getString("assistant_msg_id"),
                rs.getString("question"),
                rs.getString("answer"),
                rs.getString("code"),
                ts != null ? ts.toLocalDateTime() : LocalDateTime.now()
        );
    }

    private boolean isUserAdmin(Long userId) {
        if (userId == null || userId <= 0) return false;
        return userRepository.findById(userId)
                .map(u -> u.getRoles() != null && u.getRoles().stream().anyMatch(r -> r.getName() == RoleName.ADMIN))
                .orElse(false);
    }

    private String resolveHistoricalCode(String rawCode, String answer) {
        if (rawCode != null && !rawCode.isBlank() && !"CACHE_HIT".equals(rawCode) && !"ANSWER".equals(rawCode)) {
            return rawCode;
        }
        return CachedResponsePayload.inferCodeForLegacyEntry("", "", answer);
    }

    private boolean isErrorOrIncompleteAnswer(String code, String answer) {
        if (answer == null || answer.trim().length() < 30) return true;
        String c = code == null ? "" : code.toUpperCase(Locale.ROOT);
        return c.contains("ERROR") || c.contains("NO_EVIDENCE") || c.contains("FAILED")
                || c.contains("DENIED") || c.contains("CLARIFY");
    }

    private String detectMemoryType(QuestionNormalizer.SemanticConstraints constraints, String answer) {
        if (constraints != null && "ROADMAP".equals(constraints.questionFrame())) {
            return AiMemoryIndexEntity.TYPE_ROADMAP;
        }
        if (answer != null && (answer.contains("Lộ trình") || answer.contains("Giai đoạn"))) {
            return AiMemoryIndexEntity.TYPE_ROADMAP;
        }
        return AiMemoryIndexEntity.TYPE_CONVERSATION_QA;
    }

    private String buildPreview(String answer) {
        if (answer == null) return "";
        String clean = answer.replaceAll("\\s+", " ").trim();
        return clean.length() > 560 ? clean.substring(0, 560) + "…" : clean;
    }
}
