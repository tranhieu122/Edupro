package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import tools.jackson.databind.json.JsonMapper;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminWebResearchServiceTest {
    @Test
    void webCacheSeparatesOwnerModelDepthAndFreshness() {
        String quick = AdminWebResearchService.cacheKey(7, "web-model", ResearchIntent.Depth.QUICK,
                "Spring Boot là gì?");
        assertEquals(quick, AdminWebResearchService.cacheKey(7, "web-model", ResearchIntent.Depth.QUICK,
                "  SPRING BOOT LÀ GÌ?  "));
        assertNotEquals(quick, AdminWebResearchService.cacheKey(8, "web-model", ResearchIntent.Depth.QUICK,
                "Spring Boot là gì?"));
        assertNotEquals(quick, AdminWebResearchService.cacheKey(7, "other-model", ResearchIntent.Depth.QUICK,
                "Spring Boot là gì?"));
        assertNotEquals(quick, AdminWebResearchService.cacheKey(7, "web-model", ResearchIntent.Depth.DEEP,
                "Spring Boot là gì?"));
        for (String question : java.util.List.of("Tài liệu Java mới nhất", "Khóa học cập nhật gần đây",
                "Thông tin hiện nay", "Courses published this week", "latest Spring Security release")) {
            assertTrue(AdminWebResearchService.isTimeSensitive(question), question);
        }
        assertFalse(AdminWebResearchService.isTimeSensitive("Spring Boot là gì?"));
        assertFalse(AdminWebResearchService.cacheable("Tìm khóa học Java mới nhất", "Java course"));
        assertFalse(AdminWebResearchService.cacheable("Tìm khóa học Java", "latest Java course"));
        assertTrue(AdminWebResearchService.cacheable("Spring Boot là gì?", "Spring Boot overview"));
    }

    @Test
    void deniesUnknownActorBeforeAnyProviderCall() {
        UserRepository users = mock(UserRepository.class);
        when(users.findById(42L)).thenReturn(Optional.empty());
        var service = new AdminWebResearchService(users, new AssistantProperties(), JsonMapper.builder().build());
        AssistantFailure error = assertThrows(AssistantFailure.class, () -> service.search(42, "Java docs"));
        assertEquals(403, error.status);
        verify(users).findById(42L);
    }

    @Test
    void acceptsOnlyCitationAnnotatedHttpsLinks() {
        String text = "Java có tài liệu chính thức [1]. [Trang giả](https://evil.example/claim)";
        int start = text.indexOf("[1]");
        String payload = """
                {"output":[{"type":"message","content":[{"type":"output_text","text":%s,
                "annotations":[{"type":"url_citation","start_index":%d,"end_index":%d,
                "title":"Java Documentation","url":"https://docs.oracle.com/en/java/"}]}]}]}
                """.formatted(JsonMapper.builder().build().writeValueAsString(text), start, start + 3);
        var result = AdminWebResearchService.parseResponse(JsonMapper.builder().build().readTree(payload));
        assertEquals(1, result.resources().size());
        assertTrue(result.answer().contains("[Nguồn](https://docs.oracle.com/en/java/)"));
        assertFalse(result.answer().contains("https://evil.example"));
    }

    @Test
    void rejectsUnsafeUrlsAndHasNoSourcesWithoutAnnotations() {
        assertFalse(AdminWebResearchService.safeUrl("http://example.org"));
        assertFalse(AdminWebResearchService.safeUrl("https://127.0.0.1/private"));
        assertFalse(AdminWebResearchService.safeUrl("https://foo.internal/private"));
        var result = AdminWebResearchService.parseResponse(JsonMapper.builder().build().readTree(
                "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Unverified\"}]}]}"));
        assertTrue(result.resources().isEmpty());
        assertFalse(result.answer().contains("Unverified"));
    }

    @Test
    void sourceImagesMustBePublicHttpsOnTheVerifiedSourceHost() {
        String source = "https://publisher.example/books/java";
        assertEquals("https://publisher.example/covers/java.jpg",
                AdminWebResearchService.verifiedSourceImage(source, "https://publisher.example/covers/java.jpg"));
        assertNull(AdminWebResearchService.verifiedSourceImage(source, "http://publisher.example/cover.jpg"));
        assertNull(AdminWebResearchService.verifiedSourceImage(source, "https://127.0.0.1/private.jpg"));
        assertNull(AdminWebResearchService.verifiedSourceImage(source, "https://other.example/cover.jpg"));
        assertNull(AdminWebResearchService.verifiedSourceImage(source, "https://publisher.example/cover.jpg?token=secret"));
    }

    @Test
    void enrichesOnlyAnnotatedSourcesWithProvidedThumbnailMetadata() {
        String payload = """
                {"output":[{"type":"web_search_call","action":{"sources":[
                  {"url":"https://publisher.example/books/java","image_url":"https://publisher.example/covers/java.jpg","resource_type":"BOOK"},
                  {"url":"https://other.example/invented","image_url":"https://other.example/fake.jpg"}]}},
                  {"type":"message","content":[{"type":"output_text","text":"See [1]",
                   "annotations":[{"type":"url_citation","start_index":4,"end_index":7,
                   "title":"Java book","url":"https://publisher.example/books/java"}]}]}]}
                """;
        var result = AdminWebResearchService.parseResponse(JsonMapper.builder().build().readTree(payload));
        assertEquals(1, result.resources().size());
        assertEquals("https://publisher.example/covers/java.jpg", result.resources().getFirst().imageUrl());
        assertEquals("BOOK", result.resources().getFirst().resourceType());
    }

    @Test
    void removesTrackingParametersFromCitationLinks() {
        assertEquals("https://cs50.harvard.edu/python/",
                AdminWebResearchService.cleanTrackingUrl(
                        "https://cs50.harvard.edu/python/?trk=feed&utm_source=openai"));
        assertEquals("https://example.org/course?id=10",
                AdminWebResearchService.cleanTrackingUrl(
                        "https://example.org/course?utm_medium=chat&id=10&fbclid=abc"));
    }

    @Test
    void ranksVietnameseTitlesByWholeSearchTermsWithOrWithoutAccents() {
        var relevant = new AdminWebResearchService.Resource(
                "Giáo trình lập trình Java cơ bản", "https://example.org/java");
        var unrelated = new AdminWebResearchService.Resource(
                "Tài nguyên về lập kế hoạch", "https://example.org/planning");
        int relevantScore = AdminWebResearchService.sourceScore(relevant, "học lap trinh Java");
        int unrelatedScore = AdminWebResearchService.sourceScore(unrelated, "học lap trinh Java");
        assertTrue(relevantScore > unrelatedScore);
        assertEquals(AdminWebResearchService.sourceScore(relevant, "học lập trình Java"), relevantScore);
    }

    @Test
    void ordinaryUserCanReceiveRepositoryOnlyAdviceWithoutWebSearch() {
        UserRepository users = mock(UserRepository.class);
        var user = new com.hieu.edurepo.entity.User();
        when(users.findById(7L)).thenReturn(Optional.of(user));
        AssistantProperties properties = new AssistantProperties();
        properties.setOpenAiApiKey("local-test-key");
        var service = new AdminWebResearchService(users, properties, JsonMapper.builder().build());
        assertTrue(service.availableInternalTo(7L));
        String answer = service.adviseFromRepository(7L, "Tôi muốn học lập trình",
                topics -> java.util.List.of(), ResearchIntent.Depth.QUICK);
        assertTrue(answer.contains("EduRepo"));
        assertThrows(AssistantFailure.class, () -> service.search(7L, "Tìm web Java"));
    }

    @Test
    void synthesisLinksOnlyIssuedSourcesAndRemovesInventedUrls() {
        var web = java.util.List.of(new AdminWebResearchService.Resource(
                "Official guide", "https://docs.example.org/guide"));
        var internal = java.util.List.of(new DocumentCardDto(12L, "Giáo trình Java", "Tổng quan Java",
                "Lập trình", "Giảng viên", null, null, 0L, 0L, "2026-01-01", "/view/12", "/download/12"));
        String safe = AdminWebResearchService.citeOnlyKnownSources(
                "Đọc [W1] rồi [D1]. Bỏ [W99] và [giả](https://evil.example/claim).", web, internal);
        assertTrue(safe.contains("[W1](https://docs.example.org/guide)"));
        assertTrue(safe.contains("[D1](/view/12)"));
        assertFalse(safe.contains("https://evil.example"));
        assertFalse(safe.contains("[W99]"));
        String answer = AdminWebResearchService.appendSourceLists(safe, web, internal);
        assertTrue(answer.contains("[EduRepo · Giáo trình Java](/view/12)"));
        assertTrue(answer.contains("[Official guide](https://docs.example.org/guide)"));
    }

    @Test
    void sourceCardsCarryCatalogCountsAndDistinguishUnratedDocuments() {
        var rated = new DocumentCardDto(12L, "Java", "", "Lập trình", "Tác giả",
                4.6, 32L, 1240L, 86L, "", "/view/12", "/download/12");
        var unrated = new DocumentCardDto(13L, "SQL", "", "CSDL", "Tác giả",
                0.0, 0L, 0L, 0L, "", "/view/13", "/download/13");
        String answer = AdminWebResearchService.appendSourceLists("Tìm hiểu [D1](/view/12) và [D2](/view/13).",
                java.util.List.of(new AdminWebResearchService.Resource("Official", "https://example.org/guide")),
                java.util.List.of(rated, unrated));
        assertTrue(answer.contains("/view/12) |  | Tác giả |  | 1240 | 86 | 4.6 | 32"));
        assertTrue(answer.contains("/view/13) |  | Tác giả |  | 0 | 0 | - | 0"));
        assertFalse(answer.contains("https://example.org/guide) |  |  |  | 1240"));
        assertFalse(answer.contains("[Official](https://example.org/guide)"));
    }

    @Test
    void bibliographyIncludesOnlySourcesCitedInAnswer() {
        var relevant = new DocumentCardDto(12L, "Think Python", "Lập trình Python", "CNTT",
                "Tác giả", null, null, 0L, 0L, "2026-01-01", "/view/12", "/download/12");
        var unrelated = new DocumentCardDto(13L, "Văn học dân gian", "Ngữ văn", "CNTT",
                "Tác giả", null, null, 0L, 0L, "2026-01-01", "/view/13", "/download/13");
        String answer = AdminWebResearchService.appendSourceLists("Bắt đầu với [D1](/view/12).",
                java.util.List.of(), java.util.List.of(relevant, unrelated));
        assertTrue(answer.contains("[EduRepo · Think Python](/view/12)"));
        assertFalse(answer.contains("Văn học dân gian"));
    }

    @Test
    void webCardsUseVerifiedSourceSummaryWhenModelOmitsDescription() {
        var source = new AdminWebResearchService.Resource("CS50 Python", "https://cs50.harvard.edu/python/");
        var finding = new AdminWebResearchService.Result(
                "Khóa học giới thiệu Python qua bài giảng và bài tập thực hành [Nguồn](https://cs50.harvard.edu/python/).",
                java.util.List.of(source));
        assertEquals("Khóa học giới thiệu Python qua bài giảng và bài tập thực hành",
                AdminWebResearchService.sourceDescription(source, java.util.List.of(finding)));
        String answer = AdminWebResearchService.appendSourceLists(
                "Bạn có thể học qua [W1](https://cs50.harvard.edu/python/).", java.util.List.of(source), java.util.List.of());
        assertTrue(answer.contains("Tài liệu trực tuyến về CS50 Python"));
    }

    @Test
    void geminiKeyPoolEnablesAdminWebSearchWithoutOpenAiKeyAndEnforcesAdminRbac() {
        UserRepository users = mock(UserRepository.class);
        var admin = new com.hieu.edurepo.entity.User();
        var adminRole = new com.hieu.edurepo.entity.Role();
        adminRole.setName(com.hieu.edurepo.enums.RoleName.ADMIN);
        admin.setRoles(java.util.Set.of(adminRole));
        when(users.findById(1L)).thenReturn(Optional.of(admin));

        var normalUser = new com.hieu.edurepo.entity.User();
        var userRole = new com.hieu.edurepo.entity.Role();
        userRole.setName(com.hieu.edurepo.enums.RoleName.USER);
        normalUser.setRoles(java.util.Set.of(userRole));
        when(users.findById(2L)).thenReturn(Optional.of(normalUser));

        AssistantProperties props = new AssistantProperties();
        props.setOpenAiApiKey("");
        props.setGeminiApiKey("gem-key-1");
        props.setGeminiApiKeys("gem-key-2,gem-key-3");
        props.setGeminiModel("gemini-3.5-flash-lite");

        var service = new AdminWebResearchService(users, props, JsonMapper.builder().build());
        assertEquals(3, props.getGeminiKeyPool().size());
        assertTrue(service.useGeminiForWebResearch());
        assertEquals("gemini-3.5-flash-lite", service.activeModel());
        assertTrue(service.availableTo(1L), "ADMIN must be able to use Internet search with Gemini keys alone");
        assertFalse(service.availableTo(2L), "Non-ADMIN USER must remain strictly blocked from Internet search");
        assertTrue(service.availableInternalTo(2L));
    }

    @Test
    void resolveGeminiNativeEndpointNormalizesOpenAiCompatBaseUrlAndRejectsUnsafeHost() {
        var nonStream = AdminWebResearchService.resolveGeminiNativeEndpoint(
                "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.5-flash-lite", false);
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
                nonStream.toString());

        var stream = AdminWebResearchService.resolveGeminiNativeEndpoint(
                "https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-3.5-flash-lite", true);
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:streamGenerateContent?alt=sse",
                stream.toString());

        assertThrows(AssistantFailure.class, () -> AdminWebResearchService.resolveGeminiNativeEndpoint(
                "https://evil.example/v1beta", "gemini-3.5-flash-lite", false));
    }

    @Test
    void parseGeminiGroundingResponseExtractsVerifiedHttpsSourcesAndStripsUnsafeUrls() {
        String payload = """
                {
                  "candidates": [{
                    "content": { "parts": [{ "text": "Spring Boot 3.4 hỗ trợ Java 21. Xem thêm https://evil.example/unverified" }] },
                    "groundingMetadata": {
                      "groundingChunks": [
                        { "web": { "uri": "https://spring.io/projects/spring-boot?utm_source=test", "title": "Spring Boot Official" } },
                        { "web": { "uri": "http://insecure.example/page", "title": "Insecure" } },
                        { "web": { "uri": "https://127.0.0.1/admin", "title": "Loopback" } }
                      ]
                    }
                  }]
                }
                """;
        var res = AdminWebResearchService.parseGeminiGroundingResponse(JsonMapper.builder().build().readTree(payload), 6);
        assertEquals(1, res.resources().size());
        assertEquals("https://spring.io/projects/spring-boot", res.resources().getFirst().url());
        assertEquals("Spring Boot Official", res.resources().getFirst().title());
        assertFalse(res.answer().contains("evil.example"));
        assertTrue(res.answer().contains("[Spring Boot Official](https://spring.io/projects/spring-boot)"));
    }

    @Test
    void parsesWikipediaAndOpenAlexPublicKnowledgeResponsesSafely() {
        var mapper = JsonMapper.builder().build();
        var wikiJson = mapper.readTree("""
                ["Java", ["Java (ngôn ngữ lập trình)", "Unsafe"], ["Ngôn ngữ hướng đối tượng", "bad"], ["https://vi.wikipedia.org/wiki/Java", "http://127.0.0.1/bad"]]
                """);
        var wikiHits = AdminWebResearchService.parseWikipediaOpenSearch(wikiJson);
        assertEquals(1, wikiHits.size());
        assertEquals("https://vi.wikipedia.org/wiki/Java", wikiHits.getFirst().url());

        var oaJson = mapper.readTree("""
                {"results":[{"title":"Spring Boot Microservices","doi":"https://doi.org/10.1000/test","publication_year":2025,"primary_location":{"landing_page_url":"https://arxiv.org/abs/2501.00001","source":{"display_name":"arXiv"}}}]}
                """);
        var oaHits = AdminWebResearchService.parseOpenAlexWorks(oaJson);
        assertEquals(1, oaHits.size());
        assertEquals("https://arxiv.org/abs/2501.00001", oaHits.getFirst().url());
    }
}
