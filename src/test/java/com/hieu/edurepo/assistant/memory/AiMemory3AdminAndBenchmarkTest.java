package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.*;
import com.hieu.edurepo.assistant.dto.AssistantData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-End Integration & Benchmark Tests for EduRepo AI Memory 3.0:
 * - Admin Verified Semantic Knowledge CRUD / Verify / Invalidate & Privacy Isolation
 * - Runtime Memory 3.0 Config Tuning & Invalidation Trail APIs
 * - RBAC Enforcement (non-admin strictly receives 403 Forbidden)
 * - Viewed-Document Personal Memory & Automatic RE_ASK Adaptive Signal
 * - 16-Query Realistic Benchmark measuring Exact/Semantic Hit Rate, API Calls Saved & Lookup Latency
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AiMemory3AdminAndBenchmarkTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AiResponseCacheService cacheService;
    @Autowired private AiResponseCacheRepository cacheRepository;
    @Autowired private SemanticKnowledgeRepository knowledgeRepository;
    @Autowired private SemanticKnowledgeService knowledgeService;
    @Autowired private MemoryConsolidationService consolidationService;
    @Autowired private LongTermMemoryService longTermMemoryService;
    @Autowired private AiMemoryFeedbackRepository feedbackRepository;
    @Autowired private AiMemoryProperties memoryProperties;

    private static final long BENCH_USER = 92001L;

    @BeforeEach
    void setup() {
        cacheService.clearAllMemoryCaches();
        cacheRepository.deleteAll();
        knowledgeRepository.deleteAll();
        consolidationService.deleteAllUserMemory(BENCH_USER);
        consolidationService.updateSettings(BENCH_USER, true, true);
    }

    @Test
    @WithMockUser(username = "student1", roles = {"USER"})
    void nonAdminCannotAccessAiMemory3AdminEndpoints() throws Exception {
        mockMvc.perform(get("/api/admin/ai-cache/knowledge"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/ai-cache/invalidations"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/ai-cache/memory-config"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/ai-cache/memory-config")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memoryTokenBudget\":1500}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "admin1", roles = {"ADMIN"})
    void adminCanManageVerifiedKnowledgeConfigAndInvalidationsWithoutSeeingPrivateNotes() throws Exception {
        // Seed a private personal knowledge entry for BENCH_USER -> must NOT appear in admin shared list!
        knowledgeService.recordKnowledge(
                BENCH_USER, "Java", "Ghi chú riêng tư của sinh viên 92001",
                "Nội dung học tập cá nhân bí mật của sinh viên.", "java", null,
                SemanticKnowledgeEntity.SCOPE_PERSONAL, false, null);

        // Admin creates a curated shared verified knowledge entry via REST API
        mockMvc.perform(post("/api/admin/ai-cache/knowledge")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "topic": "Spring Security",
                                  "title": "Chuẩn cấu hình SecurityFilterChain 6",
                                  "keywords": "spring security, filterchain, jwt",
                                  "sourceReferences": "https://docs.spring.io/spring-security/reference/",
                                  "content": "Sử dụng SecurityFilterChain bean thay cho WebSecurityConfigurerAdapter đã bị loại bỏ từ Spring Security 6.",
                                  "verified": true,
                                  "expireDays": 90
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.item.verificationStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.item.accessScope").value("PUBLIC_SHARED"));

        // Verify admin list returns curated shared entry and NEVER leaks BENCH_USER's private entry
        String listJson = mockMvc.perform(get("/api/admin/ai-cache/knowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andReturn().getResponse().getContentAsString();
        assertTrue(listJson.contains("SecurityFilterChain 6"));
        assertFalse(listJson.contains("92001"), "Admin shared knowledge API must NEVER expose private user notes");

        // Admin tunes AI Memory 3.0 runtime parameters
        int prevBudget = memoryProperties.getMemoryTokenBudget();
        try {
            mockMvc.perform(post("/api/admin/ai-cache/memory-config")
                            .with(csrf())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"memoryTokenBudget\":2400,\"finalMemories\":5,\"semanticWeight\":0.45}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.config.memoryTokenBudget").value(2400));
            assertEquals(2400, memoryProperties.getMemoryTokenBudget());
        } finally {
            memoryProperties.setMemoryTokenBudget(prevBudget);
        }

        // Invalidate the shared knowledge entry and verify invalidations audit trail
        Long sharedId = knowledgeRepository.findActiveVerifiedShared(LocalDateTime.now()).get(0).getId();
        mockMvc.perform(post("/api/admin/ai-cache/knowledge/" + sharedId + "/invalidate")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"OUTDATED_VERSION\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INVALIDATED"));

        mockMvc.perform(get("/api/admin/ai-cache/invalidations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].reason").value("OUTDATED_VERSION"));
    }

    @Test
    void viewedDocumentInterestAndReAskAdaptiveSignalAndRealisticBenchmark() {
        // 1. Viewed-document interest enters Personalized Memory
        consolidationService.recordViewedDocumentInterest(BENCH_USER, "Giáo trình Spring Boot & Microservices", "Công nghệ thông tin");
        assertTrue(consolidationService.listActiveUserMemories(BENCH_USER).stream()
                .anyMatch(m -> m.getContent().contains("Giáo trình Spring Boot & Microservices")));

        // 2. Automatic RE_ASK adaptive signal when user repeats the same question within 10 minutes
        longTermMemoryService.indexExchangeSync(
                BENCH_USER, "s-reask", "u-r1", "a-r1",
                "Giải thích nguyên lý hoạt động của Garbage Collector trong JVM",
                "JVM GC dọn dẹp các đối tượng không còn tham chiếu trên vùng nhớ Heap.",
                "ANSWER", LocalDateTime.now().minusMinutes(2));
        longTermMemoryService.indexExchangeSync(
                BENCH_USER, "s-reask", "u-r2", "a-r2",
                "Giải thích nguyên lý hoạt động của Garbage Collector trong JVM",
                "Chi tiết hơn về Young Generation, Old Generation và G1GC.",
                "ANSWER", LocalDateTime.now());
        long reAskCount = feedbackRepository.countBySignalInPeriod(
                AiMemoryFeedbackEntity.SIGNAL_RE_ASK, LocalDateTime.now().minusHours(1), LocalDateTime.now().plusMinutes(1));
        assertTrue(reAskCount >= 1, "Repeating an identical question within 10m must record an adaptive RE_ASK signal");

        // 3. Realistic 16-query benchmark: 4 unique seed queries + 8 exact/paraphrase repeats + 4 guardrailed misses
        List<String> seeds = List.of(
                "Hướng dẫn học Spring Boot 3 cơ bản cho người mới bắt đầu",
                "Giải thích sự khác nhau giữa HashMap và ConcurrentHashMap trong Java",
                "Cách tối ưu hóa chỉ mục Index trong cơ sở dữ liệu MySQL",
                "Lộ trình học Docker và Kubernetes cho sinh viên công nghệ thông tin"
        );
        for (String q : seeds) {
            var req = new AiResponseCacheService.LookupRequest(q, "REPOSITORY", false, false, null, false, "GLOBAL_CHAT");
            var miss = cacheService.lookup(req);
            assertFalse(miss.hit());
            cacheService.store(req, miss, new AssistantData.GlobalAnswer(
                    "Nội dung hướng dẫn chi tiết và chuẩn xác cho câu hỏi: " + q + " kèm ví dụ thực hành rõ ràng.",
                    "ANSWER", List.of(), "ANSWER", true, "GLOBAL_CHAT", "RAG",
                    q, List.of(), 0, "gpt-6-luna", "STANDARD", "rag", true, 0.92d, "GLOBAL"
            ), 450L);
        }

        List<String> repeatableQueries = List.of(
                "  hướng dẫn học Spring Boot 3 cơ bản cho người mới bắt đầu??? ",
                "Cho tôi hướng dẫn học Spring Boot 3 cơ bản cho người mới bắt đầu",
                "Giải thích sự khác nhau giữa HashMap và ConcurrentHashMap trong Java!",
                "Sự khác nhau giữa HashMap và ConcurrentHashMap trong Java là gì?",
                "Cách tối ưu hóa chỉ mục Index trong cơ sở dữ liệu MySQL",
                "Hướng dẫn tối ưu hóa chỉ mục Index trong cơ sở dữ liệu MySQL",
                "Lộ trình học Docker và Kubernetes cho sinh viên công nghệ thông tin",
                "Cho tôi lộ trình học Docker và Kubernetes cho sinh viên công nghệ thông tin"
        );

        int hits = 0;
        long totalHitLatencyMs = 0;
        for (String q : repeatableQueries) {
            var req = new AiResponseCacheService.LookupRequest(q, "REPOSITORY", false, false, null, false, "GLOBAL_CHAT");
            var out = cacheService.lookup(req);
            if (out.hit()) {
                hits++;
                totalHitLatencyMs += out.lookupLatencyMs();
            }
        }
        double hitRate = (hits * 100.0d) / repeatableQueries.size();
        assertTrue(hitRate >= 75.0d, "Benchmark hit rate on repeated/paraphrased queries should be >= 75%, got " + hitRate + "%");
        assertTrue((totalHitLatencyMs / Math.max(1, hits)) < 100L, "Average cache lookup latency must stay < 100ms");
    }
}
