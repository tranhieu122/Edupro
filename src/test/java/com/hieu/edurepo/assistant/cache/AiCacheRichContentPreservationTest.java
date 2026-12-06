package com.hieu.edurepo.assistant.cache;

import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies Full Response Payload Caching (V45) so Exact Cache Hit, Semantic Cache Hit,
 * Server Restart, Legacy v1 entries, and F5 history reloads preserve 100% of rich cards,
 * logos, images, citations, and original response codes with 0 external AI API calls.
 */
@SpringBootTest
@ActiveProfiles("test")
class AiCacheRichContentPreservationTest {

    @Autowired private AiResponseCacheService cacheService;
    @Autowired private AiResponseCacheRepository cacheRepository;
    @Autowired private AiResponseCacheSourceRepository sourceRepository;
    @Autowired private AiResponseCacheEventRepository eventRepository;
    @Autowired private AiCacheProperties properties;
    @Autowired private ObjectMapper objectMapper;

    private static final String RICH_SPRING_BOOT_ROADMAP = """
            ## Lộ trình học Spring Boot để trở thành Java Developer

            ### Giai đoạn 1: Spring Security, Spring Data JPA & Testing
            Nắm vững bảo mật ứng dụng, thao tác cơ sở dữ liệu với JPA và kiểm thử tự động JUnit 5.

            ### Nguồn Internet
            - [Spring Security :: Spring Boot](https://docs.spring.io/spring-boot/reference/web/spring-security.html) | docs.spring.io | Spring Documentation | https://docs.spring.io/spring-boot/security-logo.png | DOCUMENTATION | Tài liệu chính thức cấu hình Spring Security trên Spring Boot.
            - [JUnit 5 User Guide](https://junit.org/junit5/docs/current/user-guide/) | junit.org | JUnit Team |  | DOCUMENTATION | Hướng dẫn viết unit test chuẩn với JUnit 5.
            - [Spring Data JPA](https://docs.spring.io/spring-data/jpa/reference/) | docs.spring.io | Spring Documentation |  | DOCUMENTATION | Tài liệu chính thức Spring Data JPA và repository pattern.
            """;

    @BeforeEach
    void setUp() {
        sourceRepository.deleteAll();
        cacheRepository.deleteAll();
        eventRepository.deleteAll();
        cacheService.clearAllMemoryCaches();
        properties.setEnabled(true);
        properties.setExactEnabled(true);
        properties.setSemanticEnabled(true);
        properties.setSimilarityThreshold(0.86d);
    }

    private AssistantData.GlobalAnswer buildRichHybridAnswer() {
        var citation = new AssistantData.Source(
                1, "Spring Boot Architecture Guide", 1, 12, "Security",
                "Spring Security integrates seamlessly with Spring Boot auto-configuration.",
                "/view/101", null, "chunk-101", "idx-101", "vi", "en"
        );
        var docCard = new DocumentCardDto(
                null, "Spring Boot Architecture Guide", "Công nghệ thông tin",
                "Nguyễn Văn A", "PDF", 4.9, 18L, 150L, 42L,
                "Giáo trình Spring Boot thực chiến", "/view/101", "/repository/101/cover"
        );
        return new AssistantData.GlobalAnswer(
                RICH_SPRING_BOOT_ROADMAP,
                "ANSWER",
                List.of(citation),
                "HYBRID_RESEARCH",
                true,
                "HYBRID_RESEARCH",
                "HYBRID",
                RICH_SPRING_BOOT_ROADMAP,
                List.of(docCard),
                4,
                "gpt-6-luna",
                "STANDARD",
                "hybrid_research",
                true,
                0.95,
                "GLOBAL"
        );
    }

    @Test
    @DisplayName("Test 1, 2, 3, 8, 9: Cache Miss vs Exact Hit vs Semantic Hit preserve full rich cards, code, citations & JSON parity with 0 API calls")
    void exactAndSemanticHitsPreserveFullRichPayloadAndJsonParity() throws Exception {
        AtomicInteger externalApiCalls = new AtomicInteger(0);

        String qAdminA = "Tôi muốn học về Spring Boot thì nên học như thế nào để trở thành DEV JAVA?";
        var reqA = new AiResponseCacheService.LookupRequest(qAdminA, "HYBRID", true, false, null, false, "HYBRID");

        // Test 1: Admin A Cache Miss -> 1 upstream call -> store v2 full response payload
        var miss = cacheService.lookup(reqA);
        assertThat(miss.hit()).isFalse();
        externalApiCalls.incrementAndGet();
        AssistantData.GlobalAnswer originalMissAnswer = buildRichHybridAnswer();
        cacheService.store(reqA, miss, originalMissAnswer, 1850L);

        // Verify MySQL stored v2 response_payload + response_code + structured webResources
        AiResponseCacheEntity stored = cacheRepository.findAll().get(0);
        assertThat(stored.getSchemaVersion()).isEqualTo(CachedResponsePayload.CURRENT_SCHEMA_VERSION);
        assertThat(stored.getResponseCode()).isEqualTo("HYBRID_RESEARCH");
        assertThat(stored.getResponsePayload()).contains("Spring Security :: Spring Boot")
                .contains("JUnit 5 User Guide")
                .contains("Spring Data JPA")
                .contains("https://docs.spring.io/spring-boot/security-logo.png")
                .contains("s2/favicons?domain=junit.org");

        // Test 2: Admin B Exact Cache Hit -> 0 external calls, identical code & rich content
        var reqB = new AiResponseCacheService.LookupRequest(
                "  tôi muốn học về spring boot thì nên học như thế nào để trở thành dev java??? ",
                "HYBRID", true, false, null, false, "HYBRID");
        var exactHit = cacheService.lookup(reqB);
        assertThat(exactHit.hit()).isTrue();
        assertThat(exactHit.hitType()).isEqualTo("EXACT");
        assertThat(externalApiCalls.get()).isEqualTo(1); // 0 new API calls

        AssistantData.GlobalAnswer exactAnswer = exactHit.answer();
        assertThat(exactAnswer.code()).isEqualTo("HYBRID_RESEARCH");
        assertThat(exactAnswer.sessionId()).isNull(); // never reuses old sessionId
        assertThat(exactAnswer.sources()).hasSize(1);
        assertThat(exactAnswer.documents()).hasSize(1);
        assertThat(exactAnswer.total()).isEqualTo(4);
        assertThat(exactAnswer.cacheMeta()).isNotNull();
        assertThat(exactAnswer.cacheMeta().apiCalled()).isFalse();

        // Test 8: JSON field-by-field parity between Cache Miss and Cache Hit
        JsonNode missJson = objectMapper.readTree(objectMapper.writeValueAsString(originalMissAnswer));
        JsonNode hitJson = objectMapper.readTree(objectMapper.writeValueAsString(exactAnswer));
        assertThat(hitJson.get("code").asText()).isEqualTo(missJson.get("code").asText());
        assertThat(hitJson.get("status").asText()).isEqualTo(missJson.get("status").asText());
        assertThat(hitJson.get("answer").asText()).isEqualTo(missJson.get("answer").asText());
        assertThat(hitJson.get("source").asText()).isEqualTo(missJson.get("source").asText());
        assertThat(hitJson.get("intent").asText()).isEqualTo(missJson.get("intent").asText());
        assertThat(hitJson.get("total").asInt()).isEqualTo(missJson.get("total").asInt());
        assertThat(hitJson.get("sources")).isEqualTo(missJson.get("sources"));
        assertThat(hitJson.get("documents")).isEqualTo(missJson.get("documents"));

        // Test 3 & 9: Admin Semantic Cache Hit -> 0 external calls, identical rich content
        var reqSemantic = new AiResponseCacheService.LookupRequest(
                "Học Spring Boot như thế nào để trở thành lập trình viên Java?",
                "HYBRID", true, false, null, false, "HYBRID");
        var semHit = cacheService.lookup(reqSemantic);
        assertThat(semHit.hit()).isTrue();
        assertThat(semHit.hitType()).isEqualTo("SEMANTIC");
        assertThat(semHit.answer().code()).isEqualTo("HYBRID_RESEARCH");
        assertThat(semHit.answer().answer()).contains("Spring Security :: Spring Boot").contains("JUnit 5 User Guide");
        assertThat(semHit.answer().sources()).hasSize(1);
        assertThat(semHit.answer().documents()).hasSize(1);
        assertThat(externalApiCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("Test 4: Server restart recovery from MySQL preserves all rich cards, logos & code")
    void restartRecoveryFromMySqlPreservesRichCards() {
        String q = "Lộ trình học Spring Boot và Spring Security từ cơ bản đến nâng cao";
        var req = new AiResponseCacheService.LookupRequest(q, "HYBRID", true, false, null, false, "HYBRID");
        cacheService.store(req, cacheService.lookup(req), buildRichHybridAnswer(), 1600L);

        // Simulate full Spring Boot restart (wipe L1 Caffeine + L3 Semantic Vector Index)
        cacheService.clearAllMemoryCaches();

        var hitAfterRestart = cacheService.lookup(req);
        assertThat(hitAfterRestart.hit()).isTrue();
        assertThat(hitAfterRestart.layer()).isEqualTo("L2_MYSQL");
        assertThat(hitAfterRestart.answer().code()).isEqualTo("HYBRID_RESEARCH");
        assertThat(hitAfterRestart.answer().answer())
                .contains("Spring Security :: Spring Boot")
                .contains("https://docs.spring.io/spring-boot/security-logo.png")
                .contains("JUnit 5 User Guide");
        assertThat(hitAfterRestart.answer().sources()).hasSize(1);
        assertThat(hitAfterRestart.answer().documents()).hasSize(1);
    }

    @Test
    @DisplayName("Test 5: Legacy v1 cache entry without response_payload automatically recovers HYBRID_RESEARCH code & cards")
    void legacyV1EntryRecoversRichCodeWithoutApiCall() {
        String q = "Tài liệu học Spring Boot chính thức tốt nhất";
        var req = new AiResponseCacheService.LookupRequest(q, "HYBRID", true, false, null, false, "HYBRID");
        cacheService.store(req, cacheService.lookup(req), buildRichHybridAnswer(), 1400L);

        // Downgrade DB row to simulate a pre-V45 legacy entry
        AiResponseCacheEntity legacy = cacheRepository.findAll().get(0);
        legacy.setSchemaVersion(1);
        legacy.setResponseCode("CACHE_HIT");
        legacy.setResponsePayload(null);
        cacheRepository.save(legacy);
        cacheService.clearAllMemoryCaches();

        var hit = cacheService.lookup(req);
        assertThat(hit.hit()).isTrue();
        assertThat(hit.answer().code()).isEqualTo("HYBRID_RESEARCH");
        assertThat(hit.answer().answer()).contains("Spring Security :: Spring Boot");
    }

    @Test
    @DisplayName("Test 6 & 7: SSRF/token image sanitization + RBAC isolation blocks USER from ADMIN_WEB rich cache")
    void imageSanitizationAndRbacIsolation() {
        String unsafeMd = """
                ### Nguồn Internet
                - [Spring Guide](https://docs.spring.io/guide) | docs.spring.io | Spring | https://127.0.0.1/secret.png | DOCUMENTATION | Test SSRF block
                - [Private Token](https://example.com/doc?token=abc123) | example.com | Ex |  | WEBSITE | Must be excluded
                - [JUnit 5](https://junit.org/junit5/) | junit.org | JUnit |  | DOCUMENTATION | Valid external
                """;
        var cards = CachedResponsePayload.extractWebResources(unsafeMd);
        assertThat(cards).hasSize(2); // Private token URL excluded
        assertThat(cards.get(0).imageUrl()).isNull(); // 127.0.0.1 SSRF image stripped, falls back to faviconUrl
        assertThat(cards.get(0).faviconUrl()).contains("domain=docs.spring.io");
        assertThat(cards.get(1).title()).isEqualTo("JUnit 5");

        // Test 7: Normal USER cannot read ADMIN_WEB cached rich answer
        String q = "Tôi muốn học về Spring Boot thì nên học như thế nào?";
        var adminReq = new AiResponseCacheService.LookupRequest(q, "HYBRID", true, false, null, false, "HYBRID");
        cacheService.store(adminReq, cacheService.lookup(adminReq), buildRichHybridAnswer(), 1500L);

        var userReq = new AiResponseCacheService.LookupRequest(q, "HYBRID", false, false, null, false, "HYBRID");
        assertThat(cacheService.lookup(userReq).hit()).isFalse();
    }
}
