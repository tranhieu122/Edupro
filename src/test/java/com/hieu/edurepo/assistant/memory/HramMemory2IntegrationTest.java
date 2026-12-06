package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * EduRepo AI Memory 2.0 – Hybrid Retrieval-Augmented Memory (HRAM) Full Integration Test Suite.
 * Verifies RRF Hybrid Retrieval (BM25 + Entity Matching + Semantic + Temporal),
 * Memory Consolidation (Deduplication, Conflict Versioning, Episodic Summaries),
 * Per-User Memory Settings & Synchronized Deletion, Semantic False Positive Guardrails,
 * Graceful Degradation to KEYWORD_FALLBACK, and Strict User/RBAC Isolation.
 */
@SpringBootTest
@ActiveProfiles("test")
class HramMemory2IntegrationTest {

    @Autowired private HybridMemoryRetrievalEngine hybridEngine;
    @Autowired private MemoryConsolidationService consolidationService;
    @Autowired private LongTermMemoryService longTermMemoryService;
    @Autowired private HistoricalConversationBackfillService backfillService;
    @Autowired private AiResponseCacheService cacheService;
    @Autowired private AiResponseCacheRepository cacheRepository;
    @Autowired private AiResponseCacheSourceRepository sourceRepository;
    @Autowired private AiResponseCacheEventRepository eventRepository;
    @Autowired private AiMemoryIndexRepository memoryIndexRepository;
    @Autowired private UserMemorySettingsRepository settingsRepository;
    @Autowired private UserMemoryItemRepository userMemoryRepository;
    @Autowired private MemorySummaryRepository summaryRepository;
    @Autowired private QuestionNormalizer normalizer;
    @Autowired private TemporalExpressionParser temporalParser;
    @Autowired private MemoryRetrievalRouter memoryRouter;
    @Autowired private SemanticConstraintValidator constraintValidator;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final long userA = 5001L;
    private final long userB = 5002L;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS assistant_sessions (
                    id VARCHAR(36) PRIMARY KEY,
                    owner_id BIGINT NOT NULL,
                    document_id BIGINT,
                    title VARCHAR(160) NOT NULL,
                    scope_type VARCHAR(32) NOT NULL DEFAULT 'GLOBAL_CORPUS',
                    next_sequence BIGINT NOT NULL DEFAULT 0,
                    created_at TIMESTAMP NOT NULL,
                    updated_at TIMESTAMP NOT NULL
                )
                """);
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS assistant_messages (
                    id VARCHAR(36) PRIMARY KEY,
                    session_id VARCHAR(36) NOT NULL,
                    client_message_id VARCHAR(64) NOT NULL,
                    role VARCHAR(16) NOT NULL,
                    sequence_number BIGINT NOT NULL,
                    status VARCHAR(24) NOT NULL,
                    content CLOB NOT NULL,
                    index_id VARCHAR(36),
                    code VARCHAR(60),
                    created_at TIMESTAMP NOT NULL
                )
                """);
        userMemoryRepository.deleteAll();
        summaryRepository.deleteAll();
        settingsRepository.deleteAll();
        memoryIndexRepository.deleteAll();
        sourceRepository.deleteAll();
        cacheRepository.deleteAll();
        eventRepository.deleteAll();
        cacheService.clearAllMemoryCaches();
        jdbcTemplate.update("DELETE FROM assistant_messages");
        jdbcTemplate.update("DELETE FROM assistant_sessions");
    }

    private String seedSession(long ownerId, String question, String answer, String code, LocalDateTime createdAt) {
        String sId = UUID.randomUUID().toString();
        String uId = UUID.randomUUID().toString();
        String aId = UUID.randomUUID().toString();
        Timestamp ts = Timestamp.valueOf(createdAt);
        jdbcTemplate.update(
                "INSERT INTO assistant_sessions(id, owner_id, document_id, title, scope_type, next_sequence, created_at, updated_at) VALUES (?, ?, NULL, ?, 'GLOBAL_CORPUS', 3, ?, ?)",
                sId, ownerId, question.substring(0, Math.min(120, question.length())), ts, ts);
        jdbcTemplate.update(
                "INSERT INTO assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at, code) VALUES (?, ?, ?, 'USER', 1, 'COMPLETED', ?, NULL, ?, 'DIRECT')",
                uId, sId, UUID.randomUUID().toString(), question, ts);
        jdbcTemplate.update(
                "INSERT INTO assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at, code) VALUES (?, ?, ?, 'ASSISTANT', 2, 'COMPLETED', ?, NULL, ?, ?)",
                aId, sId, UUID.randomUUID().toString(), answer, ts, code);
        return sId;
    }

    @Test
    @DisplayName("Test 3, 4, 8, 9: RRF Entity Matching ('Spring Academy') + Graceful KEYWORD_FALLBACK when embedding fails")
    void rrfEntityMatchingAndGracefulKeywordFallback() {
        String springAcademyAnswer = """
                ## Khóa học Spring Boot đề xuất
                ### Nguồn Internet
                - [Spring Academy](https://spring.academy/courses) | spring.academy | VMware Spring |  | COURSE | Khóa học chính thức Building a REST API with Spring Boot trên Spring Academy.
                """;
        String sessionSpring = seedSession(userA,
                "Giới thiệu khóa học Spring Boot chính thức tốt nhất cho Java Dev",
                springAcademyAnswer, "HYBRID_RESEARCH", LocalDateTime.now().minusDays(4));
        seedSession(userA,
                "Docker Compose là gì và dùng khi nào?",
                "Docker Compose là công cụ định nghĩa và chạy ứng dụng Docker nhiều container.",
                "INTERNAL_ADVICE", LocalDateTime.now().minusDays(1));

        backfillService.runBackfill(50, false);

        // Test 3 & 4: Cross-session entity matching for "Spring Academy" (present in answer, not question!)
        String recallQuery = "Hôm trước bạn giới thiệu khóa học Spring Academy nào cho tôi?";
        assertThat(memoryRouter.isMemoryQuery(recallQuery)).isTrue();
        var outcome = longTermMemoryService.recall(userA, "new-session-123", recallQuery, false);
        assertThat(outcome.found()).isTrue();
        assertThat(outcome.crossSession()).isTrue();
        assertThat(outcome.sourceConversationId()).isEqualTo(sessionSpring);
        assertThat(outcome.executionSource()).isEqualTo("HYBRID_MEMORY_RAG");
        assertThat(outcome.answer().answer()).contains("Spring Academy").contains("https://spring.academy/courses");

        // Test 9: Simulate Embedding failure -> degrades cleanly to KEYWORD_FALLBACK using BM25 + Entity Matching!
        LocalEmbeddingService brokenEmbedding = mock(LocalEmbeddingService.class);
        when(brokenEmbedding.embed(any())).thenThrow(new RuntimeException("Simulated embedding outage"));
        var degradedEngine = new HybridMemoryRetrievalEngine(normalizer, brokenEmbedding, 60.0, 1.0, 1.35, 1.15);
        var degradedBundle = degradedEngine.retrieve(
                "Spring Academy",
                memoryIndexRepository.findByUserIdAndIndexingStatusOrderBySourceCreatedAtDesc(userA, AiMemoryIndexEntity.STATUS_INDEXED),
                null,
                false
        );
        assertThat(degradedBundle.embeddingDegraded()).isTrue();
        assertThat(degradedBundle.executionSource()).isEqualTo("KEYWORD_FALLBACK");
        assertThat(degradedBundle.results()).isNotEmpty();
        assertThat(degradedBundle.results().get(0).entity().getConversationId()).isEqualTo(sessionSpring);
    }

    @Test
    @DisplayName("Test 1, 2, 10, 13: Exact/Semantic Cache Hit + Strict False Positive Guards + Dynamic Data Never Cached")
    void semanticCacheHitFalsePositiveGuardsAndDynamicData() {
        var reqSpringBoot = new AiResponseCacheService.LookupRequest("Spring Boot là gì?", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT");
        cacheService.store(reqSpringBoot, cacheService.lookup(reqSpringBoot),
                new AssistantData.GlobalAnswer("Spring Boot là framework giúp xây dựng ứng dụng Java Spring nhanh chóng và sẵn sàng production.",
                        "ANSWER", List.of(), "ANSWER"), 800L);

        // Test 2: Equivalent paraphrase -> HIT
        var reqPara = new AiResponseCacheService.LookupRequest("Giải thích cho tôi về Spring Boot.", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT");
        assertThat(cacheService.lookup(reqPara).hit()).isTrue();

        // Test 10: False positives MUST MISS!
        assertThat(cacheService.lookup(new AiResponseCacheService.LookupRequest("Spring Security là gì?", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT")).hit()).isFalse();
        assertThat(cacheService.lookup(new AiResponseCacheService.LookupRequest("Spring Boot 2 khác Spring Boot 3 như thế nào?", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT")).hit()).isFalse();
        assertThat(cacheService.lookup(new AiResponseCacheService.LookupRequest("Spring Boot có nhược điểm gì?", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT")).hit()).isFalse();

        // Test 13: Dynamic / real-time statistics query MUST NOT be cached
        var dynReq = new AiResponseCacheService.LookupRequest("Thống kê lượt xem hôm nay của hệ thống là bao nhiêu?", "REPOSITORY", false, false, null, false, "GLOBAL_CHAT");
        assertThat(cacheService.lookup(dynReq).eligibility().eligible()).isFalse();
    }

    @Test
    @DisplayName("Test 6, 12, Section 15: Personalized User Memory, Conflict Versioning, Consolidation, Toggle Off & Full Synchronized Wipe")
    void personalizedMemoryConsolidationConflictVersioningToggleAndWipe() {
        // Auto-extract profile + conflict versioning (beginner -> advanced)
        consolidationService.extractPersonalProfileFromExchange(userA, "sess-1",
                "Tôi muốn trở thành Java Developer, tôi là người mới bắt đầu học Spring Boot", "Roadmap...");
        consolidationService.extractPersonalProfileFromExchange(userA, "sess-2",
                "Tôi đã lên trình độ nâng cao microservices Spring Boot", "Advanced guide...");

        List<UserMemoryItemEntity> activeItems = consolidationService.listActiveUserMemories(userA);
        assertThat(activeItems).isNotEmpty();
        assertThat(activeItems).anyMatch(i -> UserMemoryItemEntity.CAT_SKILL_LEVEL.equals(i.getCategory())
                && i.getVersion() == 2 && i.isConflictFlag());

        // Sensitive secret rejection (password / API key)
        assertThatThrownBy(() -> consolidationService.upsertUserMemory(
                userA, "secret", UserMemoryItemEntity.CAT_PREFERENCE, "My api_key is sk-1234567890abcdef", null, 1.0))
                .isInstanceOf(IllegalArgumentException.class);

        // User B CANNOT edit or delete User A's memory item
        long itemAId = activeItems.get(0).getId();
        assertThat(consolidationService.editUserMemory(userB, itemAId, "Hacked", null)).isEmpty();
        assertThat(consolidationService.deleteUserMemoryItem(userB, itemAId)).isFalse();

        // Episodic consolidation across multiple conversations
        seedSession(userA, "Spring Boot là gì?", "Spring Boot là Java framework.", "ANSWER", LocalDateTime.now().minusDays(3));
        seedSession(userA, "Spring Security hoạt động như thế nào?", "Spring Security bảo vệ REST API.", "ANSWER", LocalDateTime.now().minusDays(2));
        backfillService.runBackfill(50, false);

        int summariesCreated = consolidationService.consolidateUserMemories(userA);
        assertThat(summariesCreated).isGreaterThanOrEqualTo(1);
        assertThat(consolidationService.listUserSummaries(userA)).isNotEmpty();

        // Personalized recommendation based on real history
        var rec = longTermMemoryService.recall(userA, "sess-new",
                "Dựa trên những gì tôi đã hỏi trong tháng này, hãy đề xuất kiến thức tiếp theo.", false);
        assertThat(rec.found()).isTrue();
        assertThat(rec.answer().answer()).contains("Đề xuất bước học tiếp theo");

        // Turning OFF Long-Term Memory blocks cross-session recall and stops new indexing
        consolidationService.updateSettings(userA, false, false);
        var blockedRecall = longTermMemoryService.recall(userA, "sess-new", "Hôm trước tôi hỏi Spring Security như thế nào?", false);
        assertThat(blockedRecall.found()).isFalse();
        assertThat(blockedRecall.answer().code()).isEqualTo("MEMORY_DISABLED");

        // Re-enable and verify synchronized full personal memory wipe (Test 12)
        consolidationService.updateSettings(userA, true, true);
        consolidationService.deleteAllUserMemory(userA);
        assertThat(consolidationService.listActiveUserMemories(userA)).isEmpty();
        assertThat(consolidationService.listUserSummaries(userA)).isEmpty();
        assertThat(memoryIndexRepository.countByUserIdAndIndexingStatus(userA, AiMemoryIndexEntity.STATUS_INDEXED)).isZero();
    }
}
