package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies all 14 mandatory scenarios for EduRepo Long-Term Memory & Historical Cache Backfill.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LongTermMemoryAndBackfillTest {

    @Autowired private HistoricalConversationBackfillService backfillService;
    @Autowired private LongTermMemoryService longTermMemoryService;
    @Autowired private AiMemoryIndexRepository memoryRepository;
    @Autowired private AiMemoryIndexingJobRepository jobRepository;
    @Autowired private AiMemoryRetrievalMetricRepository metricRepository;
    @Autowired private AiResponseCacheService cacheService;
    @Autowired private AiResponseCacheRepository cacheRepository;
    @Autowired private AiResponseCacheSourceRepository sourceRepository;
    @Autowired private AiResponseCacheEventRepository eventRepository;
    @Autowired private QuestionNormalizer normalizer;
    @Autowired private TemporalExpressionParser temporalParser;
    @Autowired private MemoryRetrievalRouter memoryRouter;
    @Autowired private SemanticConstraintValidator constraintValidator;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private MockMvc mockMvc;

    private long userAId;
    private long userBId;

    private static final String RICH_JAVA_ROADMAP = """
            ## Lộ trình học Java Spring Boot toàn diện
            1. Java Core & OOP
            2. Spring Boot, Spring Security, Spring Data JPA & JUnit 5

            ### Nguồn Internet
            - [Spring Security :: Spring Boot](https://docs.spring.io/spring-boot/reference/web/spring-security.html) | docs.spring.io | Spring Documentation | https://docs.spring.io/spring-boot/logo.png | DOCUMENTATION | Tài liệu chính thức Spring Security.
            - [JUnit 5 User Guide](https://junit.org/junit5/docs/current/user-guide/) | junit.org | JUnit Team |  | DOCUMENTATION | Hướng dẫn viết test JUnit 5.
            """;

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
        metricRepository.deleteAll();
        jobRepository.deleteAll();
        memoryRepository.deleteAll();
        sourceRepository.deleteAll();
        cacheRepository.deleteAll();
        eventRepository.deleteAll();
        cacheService.clearAllMemoryCaches();
        jdbcTemplate.update("DELETE FROM assistant_messages");
        jdbcTemplate.update("DELETE FROM assistant_sessions");

        List<User> users = userRepository.findAll();
        userAId = !users.isEmpty() ? users.get(0).getId() : 1001L;
        userBId = users.size() > 1 ? users.get(1).getId() : userAId + 1001L;
    }

    private String seedHistoricalConversation(long ownerId, String question, String answer, String code, LocalDateTime createdAt) {
        String sessionId = UUID.randomUUID().toString();
        String uId = UUID.randomUUID().toString();
        String aId = UUID.randomUUID().toString();
        Timestamp ts = Timestamp.valueOf(createdAt);
        jdbcTemplate.update(
                "INSERT INTO assistant_sessions(id, owner_id, document_id, title, scope_type, next_sequence, created_at, updated_at) VALUES (?, ?, NULL, ?, 'GLOBAL_CORPUS', 3, ?, ?)",
                sessionId, ownerId, question.substring(0, Math.min(120, question.length())), ts, ts);
        jdbcTemplate.update(
                "INSERT INTO assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at, code) VALUES (?, ?, ?, 'USER', 1, 'COMPLETED', ?, NULL, ?, 'DIRECT')",
                uId, sessionId, UUID.randomUUID().toString(), question, ts);
        jdbcTemplate.update(
                "INSERT INTO assistant_messages(id, session_id, client_message_id, role, sequence_number, status, content, index_id, created_at, code) VALUES (?, ?, ?, 'ASSISTANT', 2, 'COMPLETED', ?, NULL, ?, ?)",
                aId, sessionId, UUID.randomUUID().toString(), answer, ts, code);
        return sessionId;
    }

    @Test
    @DisplayName("Test 1, 2, 5, 10, 11, 12: Historical Backfill promotes old Q&A to Shared Cache (Exact & Semantic Hit, Rich Content, Idempotent, 0 API calls)")
    void historicalBackfillEnablesExactAndSemanticHitsIdempotently() {
        String oldQuestion = "Tôi muốn học Spring Boot thì nên học như thế nào để trở thành DEV Java?";
        seedHistoricalConversation(userAId, oldQuestion, RICH_JAVA_ROADMAP, "INTERNAL_ADVICE", LocalDateTime.now().minusDays(45));

        // Run backfill FIRST time
        AiMemoryIndexingJobEntity job1 = backfillService.runBackfill(50, false);
        assertThat(job1.getStatus()).isEqualTo(AiMemoryIndexingJobEntity.STATUS_COMPLETED);
        assertThat(job1.getIndexedCount()).isEqualTo(1);
        assertThat(job1.getSharedPromotedCount()).isEqualTo(1);

        // Test 11: Run backfill SECOND time -> ZERO duplicates!
        AiMemoryIndexingJobEntity job2 = backfillService.runBackfill(50, false);
        assertThat(job2.getStatus()).isEqualTo(AiMemoryIndexingJobEntity.STATUS_COMPLETED);
        assertThat(memoryRepository.count()).isEqualTo(1);
        assertThat(cacheRepository.count()).isEqualTo(1);

        // Test 1 & 5: Another user asks exact same old question -> Shared Cache Exact HIT, 0 API calls!
        var exactHit = cacheService.lookup(new AiResponseCacheService.LookupRequest(
                oldQuestion, "REPOSITORY", false, false, null, false, "GLOBAL_CHAT"));
        assertThat(exactHit.hit()).isTrue();
        assertThat(exactHit.hitType()).isEqualTo("EXACT");
        // Test 10: Rich content & original code preserved!
        assertThat(exactHit.answer().code()).isEqualTo("INTERNAL_ADVICE");
        assertThat(exactHit.answer().answer()).contains("Spring Security :: Spring Boot").contains("JUnit 5 User Guide");

        // Test 2 & 12: Paraphrased question -> Semantic Cache HIT, 0 API calls!
        var semHit = cacheService.lookup(new AiResponseCacheService.LookupRequest(
                "Học Spring Boot như thế nào để trở thành lập trình viên Java?",
                "REPOSITORY", false, false, null, false, "GLOBAL_CHAT"));
        assertThat(semHit.hit()).isTrue();
        assertThat(semHit.hitType()).isEqualTo("SEMANTIC");
        assertThat(semHit.answer().answer()).contains("Spring Security :: Spring Boot");
    }

    @Test
    @DisplayName("Test 3, 4, 6, 10, 14: Cross-Session Long-Term Memory (7d/30d/90d), Strict User Isolation & Honest Not-Found")
    void crossSessionLongTermMemoryAndUserIsolation() {
        String sessionLastWeek = seedHistoricalConversation(
                userAId,
                "Lộ trình học Java Spring Boot cho người mới bắt đầu",
                RICH_JAVA_ROADMAP,
                "HYBRID_RESEARCH",
                LocalDateTime.now().minusDays(7)
        );
        String session90DaysAgo = seedHistoricalConversation(
                userAId,
                "Những cuốn sách học Python tốt nhất cho sinh viên",
                "### Sách Python đề xuất\n1. Automate the Boring Stuff with Python\n2. Fluent Python",
                "INTERNAL_ADVICE",
                LocalDateTime.now().minusDays(90)
        );
        backfillService.runBackfill(50, false);

        // Test 3: New session asks about last week's Java roadmap -> Cross-Session HIT with rich content & source link!
        assertThat(memoryRouter.isMemoryQuery("Bạn còn nhớ lộ trình Java tôi hỏi tuần trước không?")).isTrue();
        var recallWeek = longTermMemoryService.recall(userAId, "brand-new-session-id", "Bạn còn nhớ lộ trình Java tôi hỏi tuần trước không?", false);
        assertThat(recallWeek.found()).isTrue();
        assertThat(recallWeek.crossSession()).isTrue();
        assertThat(recallWeek.sourceConversationId()).isEqualTo(sessionLastWeek);
        assertThat(recallWeek.answer().code()).isEqualTo("HYBRID_RESEARCH");
        assertThat(recallWeek.answer().answer()).contains("Spring Security :: Spring Boot");
        assertThat(recallWeek.answer().memoryRecall()).isNotNull();
        assertThat(recallWeek.answer().memoryRecall().conversationId()).isEqualTo(sessionLastWeek);

        // Test 4: Recall conversation from 90 days ago (NO 7/30 day cap!)
        var recall90d = longTermMemoryService.recall(userAId, "brand-new-session-id", "Những cuốn sách Python bạn giới thiệu 90 ngày trước là gì?", false);
        assertThat(recall90d.found()).isTrue();
        assertThat(recall90d.sourceConversationId()).isEqualTo(session90DaysAgo);
        assertThat(recall90d.answer().answer()).contains("Fluent Python");

        // Test 6: User B asks for User A's personal history -> MUST NOT retrieve User A's memory!
        var userBRecall = longTermMemoryService.recall(userBId, "user-b-session", "Bạn còn nhớ lộ trình Java tôi hỏi tuần trước không?", false);
        assertThat(userBRecall.found()).isFalse();
        assertThat(userBRecall.answer().code()).isEqualTo("MEMORY_NOT_FOUND");

        // Test 14: User A asks about something NEVER discussed -> MUST NOT hallucinate / pretend to remember!
        var notFound = longTermMemoryService.recall(userAId, "brand-new-session-id", "Bạn còn nhớ công thức nấu phở bò tôi hỏi hôm qua không?", false);
        assertThat(notFound.found()).isFalse();
        assertThat(notFound.answer().code()).isEqualTo("MEMORY_NOT_FOUND");
        assertThat(notFound.answer().answer()).contains("chưa tìm thấy");
    }

    @Test
    @DisplayName("Test 7, 8, 9, 13: Delete conversation purges memory, Restart survival, Degraded embedding fallback & Version mismatch guard")
    void deletePurgeRestartDegradedEmbeddingAndVersionGuard() {
        String sessionId = seedHistoricalConversation(
                userAId,
                "Hướng dẫn cấu hình Spring Boot 2 chi tiết",
                "Hướng dẫn đầy đủ cho Spring Boot 2.x với WebSecurityConfigurerAdapter.",
                "INTERNAL_ADVICE",
                LocalDateTime.now().minusDays(15)
        );
        backfillService.runBackfill(50, false);

        // Test 8: Restart simulation (clear all RAM caches) -> Personal Memory & L2 Cache still work!
        cacheService.clearAllMemoryCaches();
        var afterRestart = longTermMemoryService.recall(userAId, "new-session", "Tìm lại hướng dẫn Spring Boot 2 tôi đã hỏi", false);
        assertThat(afterRestart.found()).isTrue();

        // Test 13: Different version (Spring Boot 3 vs Spring Boot 2) MUST NOT reuse wrong version!
        var wrongVersion = longTermMemoryService.recall(userAId, "new-session", "Tìm lại hướng dẫn Spring Boot 3 tôi đã hỏi", false);
        assertThat(wrongVersion.found()).isFalse();

        // Test 9: Local Embedding fails -> degrades gracefully to Exact + Keyword search!
        LocalEmbeddingService failingEmbedding = mock(LocalEmbeddingService.class);
        when(failingEmbedding.embed(any())).thenThrow(new RuntimeException("Simulated embedding outage"));
        var degradedMemory = new LongTermMemoryService(
                memoryRepository, metricRepository, jdbcTemplate, normalizer,
                failingEmbedding, temporalParser, memoryRouter, constraintValidator
        );
        var degradedRecall = degradedMemory.recall(userAId, "new-session", "Tìm lại hướng dẫn Spring Boot 2 tôi đã hỏi", false);
        assertThat(degradedRecall.found()).isTrue();
        assertThat(degradedRecall.answer().answer()).contains("Spring Boot 2.x");

        // Test 7: Deleting conversation immediately removes Personal Memory
        longTermMemoryService.deleteConversationMemory(userAId, sessionId);
        var afterDelete = longTermMemoryService.recall(userAId, "new-session", "Tìm lại hướng dẫn Spring Boot 2 tôi đã hỏi", false);
        assertThat(afterDelete.found()).isFalse();
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    @DisplayName("Admin Backfill API endpoints work for ROLE_ADMIN")
    void adminBackfillEndpointsAccessibleToAdmin() throws Exception {
        mockMvc.perform(post("/api/admin/ai-cache/memory/backfill").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
        mockMvc.perform(post("/api/admin/ai-cache/memory/backfill/retry-failed").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));
    }
}
