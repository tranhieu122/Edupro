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
    void courseAdviceRequiresComparativeGuidanceAndGroundedCosts() {
        String instructions = AdminWebResearchService.courseRecommendationInstructions();
        assertTrue(instructions.contains("Thời gian / Khóa học / Chi phí"));
        assertTrue(instructions.contains("ngữ cảnh hội thoại cùng phiên"));
        assertTrue(instructions.contains("Không tự gán mục tiêu 1 năm"));
        assertTrue(instructions.contains("chứng chỉ trả phí"));
        assertTrue(instructions.contains("Chỉ dùng tên khóa và URL đã cấp"));
    }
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

    @Test
    void citeOnlyKnownSourcesPreservesFencedRoadmapResourcesTimeSplitAndJavaGenerics() {
        var mapper = JsonMapper.builder().build();
        var web = java.util.List.of(new AdminWebResearchService.Resource(
                "Spring Boot Official Docs", "https://docs.spring.io/spring-boot/",
                "https://docs.spring.io/images/boot.png", "DOCUMENTATION"));
        var internal = java.util.List.of(new DocumentCardDto(
                12L, "Giáo trình Java Core", "Tổng quan Java OOP", "CNTT", "Giảng viên A",
                4.8, 10L, 200L, 50L, "2026-01-01", "/view/12", "/download/12"));

        String markdown = """
                Bắt đầu học Java với `List<String>` và Map<String, Object> theo [D1] cùng [W1]. <script>alert(1)</script>
                Tránh [link giả](https://evil.example/prose) và https://evil.example/bare.

                ```roadmap
                {"title":"Lộ trình Backend 7 tháng","steps":[{"period":"Tháng 1","title":"Java Core","subtitle":"OOP và List<String>","color":"teal"}]}
                ```

                ```resources
                {
                  "items": [
                    {
                      "title": "Giáo trình Java Core",
                      "provider": "EduRepo",
                      "description": "Học Java từ cơ bản",
                      "url": "/view/12",
                      "coverUrl": "/documents/12/cover",
                      "badge": "EduRepo",
                      "accent": "blue"
                    },
                    {
                      "title": "Spring Boot Official Docs",
                      "provider": "Spring",
                      "description": "Tài liệu chính thức",
                      "url": "https://docs.spring.io/spring-boot/?utm_source=test",
                      "coverUrl": "https://docs.spring.io/images/boot.png",
                      "badge": "Giáo trình",
                      "accent": "teal"
                    },
                    {
                      "title": "Effective Java",
                      "provider": "Joshua Bloch",
                      "description": "Sách kinh điển không có link xác minh",
                      "url": "https://hallucinated.example/effective-java",
                      "coverUrl": "https://hallucinated.example/cover.png",
                      "badge": "Giáo trình",
                      "accent": "amber"
                    }
                  ]
                }
                ```

                ```time-split
                {"total":"4 giờ/ngày","segments":[{"label":"Lý thuyết","minutes":60,"duration":"60 phút","color":"blue"}]}
                ```
                """;

        String sanitized = AdminWebResearchService.citeOnlyKnownSources(markdown, web, internal);

        // Prose assertions: Java generics preserved, dangerous HTML & unverified prose URLs removed
        assertTrue(sanitized.contains("List<String>"), "Java generics must be preserved in prose");
        assertTrue(sanitized.contains("Map<String, Object>"), "Nested Java generics must be preserved in prose");
        assertFalse(sanitized.contains("<script>"), "Dangerous HTML tags must be stripped");
        assertTrue(sanitized.contains("[D1](/view/12)"));
        assertTrue(sanitized.contains("[W1](https://docs.spring.io/spring-boot/)"));
        assertFalse(sanitized.contains("https://evil.example"));
        assertFalse(sanitized.contains("https://hallucinated.example"));

        // Verify all 3 fenced JSON blocks remain valid, parseable JSON
        var roadmapJson = mapper.readTree(extractFence(sanitized, "roadmap"));
        assertEquals("Lộ trình Backend 7 tháng", roadmapJson.path("title").asString());
        assertEquals("OOP và List<String>", roadmapJson.path("steps").get(0).path("subtitle").asString());

        var resourcesJson = mapper.readTree(extractFence(sanitized, "resources"));
        var items = resourcesJson.path("items");
        assertEquals(3, items.size());
        assertEquals("/view/12", items.get(0).path("url").asString());
        assertEquals("/documents/12/cover", items.get(0).path("coverUrl").asString());
        assertEquals("https://docs.spring.io/spring-boot/", items.get(1).path("url").asString());
        assertEquals("https://docs.spring.io/images/boot.png", items.get(1).path("coverUrl").asString());
        assertEquals("Effective Java", items.get(2).path("title").asString());
        assertFalse(items.get(2).has("url"), "Unverified external url must be removed cleanly from resources JSON");
        assertFalse(items.get(2).has("coverUrl"), "Unverified external coverUrl must be removed cleanly from resources JSON");

        var timeSplitJson = mapper.readTree(extractFence(sanitized, "time-split"));
        assertEquals("4 giờ/ngày", timeSplitJson.path("total").asString());
        assertEquals(60, timeSplitJson.path("segments").get(0).path("minutes").asInt());
    }

    @Test
    void sanitizeGeneralKnowledgeMarkdownPreservesFencesAndGenericsWhileStrippingExternalUrls() {
        var mapper = JsonMapper.builder().build();
        String raw = """
                Dùng List<String> khi làm bài tập <iframe src="https://evil.example"></iframe>. Xem https://fake.example/abc.

                ```roadmap
                {"title":"7 tháng Frontend","steps":[{"period":"Tháng 1","title":"HTML/CSS","subtitle":"Nền tảng","color":"blue"}]}
                ```

                ```resources
                {"items":[{"title":"Eloquent JavaScript","provider":"Marijn Haverbeke","description":"Sách JS","url":"https://unverified.example/js","badge":"Giáo trình","accent":"indigo"}]}
                ```
                """;
        String clean = AdminWebResearchService.sanitizeGeneralKnowledgeMarkdown(raw);
        assertTrue(clean.contains("List<String>"));
        assertFalse(clean.contains("<iframe"));
        assertFalse(clean.contains("https://fake.example"));
        assertFalse(clean.contains("https://unverified.example"));

        var roadmap = mapper.readTree(extractFence(clean, "roadmap"));
        assertEquals("7 tháng Frontend", roadmap.path("title").asString());
        var resources = mapper.readTree(extractFence(clean, "resources"));
        assertEquals("Eloquent JavaScript", resources.path("items").get(0).path("title").asString());
        assertFalse(resources.path("items").get(0).has("url"));
    }

    @Test
    void researchIntentAllowsPersonalCareerTrackStudyWhileBlockingPrivateQueries() {
        var study = ResearchIntent.classify(
                "Hiện tại tôi muốn học về ngành của tôi bạn gợi ý cho tôi khóa học với giáo trình hiện có hiện nay xem khoảng 7 tháng từ người mới bắt đầu",
                "REPOSITORY");
        assertEquals(ResearchIntent.Scope.HYBRID, study.scope());
        assertEquals(ResearchIntent.Depth.STANDARD, study.depth());

        assertEquals(ResearchIntent.Scope.NONE,
                ResearchIntent.classify("Tài liệu riêng của tôi đang chờ duyệt?", "REPOSITORY").scope());
        assertEquals(ResearchIntent.Scope.NONE,
                ResearchIntent.classify("Tài khoản của tôi bị khóa?", "REPOSITORY").scope());
    }

    @Test
    void personalStudyRoutesNormalUserAcrossNonCsTrackToStreamingRoadmapWithoutStaticOutlineHack() {
        UserRepository users = mock(UserRepository.class);
        var user = new com.hieu.edurepo.entity.User();
        user.setEnabled(true);
        user.setCareerTrack("FRONTEND_DEVELOPER");
        user.setAffiliation("Đại học Bách Khoa");
        when(users.findById(25L)).thenReturn(Optional.of(user));

        var catalog = mock(com.hieu.edurepo.assistant.retrieval.CatalogSearchService.class);
        var htmlDoc = new DocumentCardDto(55L, "Giáo trình HTML và CSS hiện đại", "Thiết kế web chuẩn",
                "CNTT", "TS. Lê B", 4.9, 12L, 300L, 120L, "2026-01-01", "/view/55", "/download/55");
        when(catalog.search(any(), anyString(), isNull())).thenReturn(
                new com.hieu.edurepo.assistant.dto.DocumentSearchResponse(true, "SEARCH", "DATABASE", "", java.util.List.of(htmlDoc), 1));

        AdminWebResearchService web = mock(AdminWebResearchService.class);
        when(web.availableTo(25L)).thenReturn(false);
        when(web.availableInternalTo(25L)).thenReturn(true);
        String richRoadmap = """
                Chào bạn! Dựa trên hồ sơ Frontend Developer, đây là lộ trình 7 tháng từ người mới bắt đầu.

                ## 1. Tổng quan lộ trình 7 tháng
                ```roadmap
                {"title":"Lộ trình Frontend 7 tháng","steps":[{"period":"Tháng 1","title":"HTML & CSS","subtitle":"Nền tảng web","color":"teal"}]}
                ```
                """;
        when(web.adviseRoadmapStreaming(eq(25L), anyString(), anyList(), anyList(), any(), any()))
                .thenReturn(new AdminWebResearchService.Result(richRoadmap, java.util.List.of()));

        var chat = new GlobalChatService(null, null, null, null, null,
                mock(ConversationService.class), null, null, catalog, null);
        chat.setUserRepository(users);
        chat.setWebResearch(web);

        var req = new com.hieu.edurepo.assistant.dto.AssistantData.Ask(
                "Hiện tại tôi muốn học về ngành của tôi bạn gợi ý cho tôi khóa học với giáo trình hiện có hiện nay xem khoảng 7 tháng từ người mới bắt đầu",
                "msg-frontend-7m");
        var answer = chat.ask(25L, req);

        assertEquals("PERSONAL_STUDY", answer.code());
        assertEquals(richRoadmap, answer.answer(), "Must return Gemini rich roadmap directly without prepending static 4-line outline");
        assertFalse(answer.answer().contains("Mình chưa xác minh được khóa học đang mở trên Internet"));
        assertEquals(java.util.List.of(55L), answer.documents().stream().map(DocumentCardDto::id).toList());
        verify(web).adviseRoadmapStreaming(
                eq(25L),
                anyString(),
                argThat(docs -> docs.size() == 1 && docs.getFirst().id().equals(55L)),
                anyList(),
                argThat(ctx -> ctx != null
                        && "Frontend Developer".equals(ctx.careerTrackLabel())
                        && "Đại học Bách Khoa".equals(ctx.affiliation())
                        && Integer.valueOf(7).equals(ctx.months())
                        && ctx.beginner()),
                any());
    }

    @Test
    void resourcesFencePreservesTrustedOfficialLearningUrlsWhileBlockingUnknownDomains() {
        var mapper = JsonMapper.builder().build();
        String md = """
                ```resources
                {
                  "items": [
                    {"title":"MDN HTTP","provider":"Mozilla","url":"https://developer.mozilla.org/en-US/docs/Web/HTTP/Overview?utm_source=test","badge":"Tài liệu"},
                    {"title":"Udemy Node","provider":"Udemy","url":"https://www.udemy.com/course/nodejs-express-mongodb-bootcamp/","badge":"Khóa học"},
                    {"title":"Fake site","provider":"Unknown","url":"https://untrusted-random.example/course","badge":"Khóa học"},
                    {"title":"Loopback","provider":"Local","url":"https://127.0.0.1/secret","badge":"Tài liệu"}
                  ]
                }
                ```
                """;
        String clean = AdminWebResearchService.citeOnlyKnownSources(md, java.util.List.of(), java.util.List.of());
        var items = mapper.readTree(extractFence(clean, "resources")).path("items");
        assertEquals("https://developer.mozilla.org/en-US/docs/Web/HTTP/Overview", items.get(0).path("url").asString());
        assertEquals("https://www.udemy.com/course/nodejs-express-mongodb-bootcamp/", items.get(1).path("url").asString());
        assertFalse(items.get(2).has("url"), "Unknown domain must still be stripped");
        assertFalse(items.get(3).has("url"), "Loopback URL must still be stripped");
    }

    @Test
    void conceptAndSyntaxQuestionsNeverTriggerRoadmapLayoutWhileMonthlySchedulesDo() {
        assertFalse(AdminWebResearchService.isRoadmapQuestion("ý tôi là hàm trong lộ trình họ ấy cú pháp lập trình ấy"));
        assertFalse(GlobalChatService.isRichVisualRoadmapRequest("ý tôi là hàm trong lộ trình họ ấy cú pháp lập trình ấy"));
        assertFalse(AdminWebResearchService.isRoadmapQuestion("giải thích cú pháp hàm trong Java"));
        assertFalse(AdminWebResearchService.isRoadmapQuestion("so sánh backend với frontend developer"));
        assertFalse(AdminWebResearchService.isRoadmapQuestion("So sánh mà"));

        assertTrue(GlobalChatService.isRichVisualRoadmapRequest("Lịch tháng này thì ntn"));
        assertTrue(AdminWebResearchService.isRoadmapQuestion("Lịch tháng này thì ntn"));
        assertTrue(GlobalChatService.isRichVisualRoadmapRequest("Lộ trình tháng 1 thì như nào"));
        assertTrue(AdminWebResearchService.isRoadmapQuestion("Lộ trình 7 tháng từ người mới bắt đầu"));
        String ai2027 = "Dự kiến sẽ nâng cấp bản thân mình thành một AI Engineer và tôi sẽ có một công việc tốt vào năm 2027. Bạn có thể lên lộ trình cho tôi được không?";
        assertTrue(GlobalChatService.isRichVisualRoadmapRequest(ai2027));
        assertTrue(AdminWebResearchService.isRoadmapQuestion(ai2027));
        assertEquals("AI Engineer", GlobalChatService.detectExplicitCareerTrackLabel(QueryNormalizationService.fold(ai2027)));
    }

    @Test
    void detectsTruncatedGreetingStubFromStreamingSynthesis() {
        assertTrue(AdminWebResearchService.isTruncatedOrIncompleteSynthesis("Chào bạn,", true));
        assertTrue(AdminWebResearchService.isTruncatedOrIncompleteSynthesis("Chào bạn,", false));
        assertTrue(AdminWebResearchService.isTruncatedOrIncompleteSynthesis("", true));
        String fullRoadmap = "Chào bạn, dưới đây là lộ trình 12 tháng để trở thành AI Engineer vào năm 2027 với nền tảng vững chắc và dự án thực chiến.\n\n"
                + "## 1. Tổng quan lộ trình 12 tháng\n"
                + "```roadmap\n{\"title\":\"AI Engineer 2027\",\"steps\":[{\"period\":\"Tháng 1–3\",\"title\":\"Python & Toán cho ML\",\"subtitle\":\"NumPy, Pandas, Đại số tuyến tính\",\"color\":\"blue\"}]}\n```\n\n"
                + "## 2. Khóa học và giáo trình theo từng tháng\nNội dung chi tiết các khóa học và dự án thực hành cuối mỗi giai đoạn.";
        assertFalse(AdminWebResearchService.isTruncatedOrIncompleteSynthesis(fullRoadmap, true));
    }

    @Test
    void repairsMalformedInlineAndDuplicateVisualJsonFences() {
        String broken = """
                ### Tháng 3: Giao thức Web & HTTP
                Nội dung tháng 3.
                ```resources {"items":[{"title":"Overview of HTTP","provider":"MDN","url":"https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Overview","badge":"Tài liệu"}]}
                **Kết quả cuối tháng:** Hoàn thiện API spec.

                ### Tháng 8: Deep Learning & PyTorch
                ```resources {"items":[{"title":"PyTorch Tutorials","provider":"PyTorch","url":"https://docs.pytorch.org/tutorials/","badge":"Khóa học"}]}

                ### Tháng 11: AI Agent
                ```resources ```resources {"items":[{"title":"Nhập môn AI","provider":"PTIT","url":"/view/92","badge":"EduRepo"}]}
                **Kết quả cuối tháng:** Hoàn thiện dự án. ## 3. Phân bổ thời gian học mỗi ngày
                Nhịp học 2 giờ mỗi ngày. ```time-split {"total":"2 giờ/ngày","segments":[{"label":"Code","minutes":60,"duration":"60 phút","color":"blue"}]}
                """;
        String clean = AdminWebResearchService.citeOnlyKnownSources(broken, java.util.List.of(), java.util.List.of());
        assertFalse(clean.contains("```resources {"), "Inline resources JSON must be moved to its own line:\n" + clean);
        assertFalse(clean.contains("```resources ```resources"), "Duplicate fence markers must be collapsed:\n" + clean);
        assertTrue(clean.contains("https://docs.pytorch.org/tutorials/"), "docs.pytorch.org must be trusted:\n" + clean);
        assertTrue(clean.contains("\n## 3. Phân bổ thời gian học mỗi ngày"), "Inline section heading must be detached:\n" + clean);
        assertTrue(clean.contains("```time-split\n{\"total\":\"2 giờ/ngày\""), "Inline time-split must be properly fenced:\n" + clean);
    }

    @Test
    void geminiGenerationConfigUsesThinkingSettingsForEachModelFamily() {
        java.util.Map<String, Object> synthCfg = AdminWebResearchService.buildGeminiGenerationConfig(
                "gemini-3.5-flash", 3200, 0.35, false, false, null, true);
        assertEquals(java.util.Map.of("thinkingLevel", "LOW"), synthCfg.get("thinkingConfig"));
        assertTrue(((Integer) synthCfg.get("maxOutputTokens")) >= 4608,
                "Gemini 3 synthesis needs headroom for a complete response");

        java.util.Map<String, Object> searchCfg = AdminWebResearchService.buildGeminiGenerationConfig(
                "gemini-3.5-flash", 1800, 0.35, false, true, null, false);
        assertEquals(java.util.Map.of("thinkingLevel", "LOW"), searchCfg.get("thinkingConfig"));
        assertEquals(1800, searchCfg.get("maxOutputTokens"));

        var gemini25Cfg = AdminWebResearchService.buildGeminiGenerationConfig(
                "models/gemini-2.5-flash", 1800, 0.35, false, true, null, false);
        assertEquals(java.util.Map.of("thinkingBudget", 128), gemini25Cfg.get("thinkingConfig"));
        assertEquals(1928, gemini25Cfg.get("maxOutputTokens"));

        java.util.Map<String, Object> legacyCfg = AdminWebResearchService.buildGeminiGenerationConfig(
                "gemini-2.0-flash", 2000, 0.35, false, false, null, true);
        assertFalse(legacyCfg.containsKey("thinkingConfig"));
        assertEquals(2000, legacyCfg.get("maxOutputTokens"));
    }

    @Test
    void outputTextExtractsOpenAiChatFallbackAndExceptionHandlerSuppressesSseDisconnect() {
        var mapper = JsonMapper.builder().build();
        var chatJson = mapper.readTree("""
                {"choices":[{"message":{"content":"```json\\n{\\"goal\\":\\"AI\\",\\"queries\\":[\\"AI roadmap\\"]}\\n```"}}]}
                """);
        assertEquals("{\"goal\":\"AI\",\"queries\":[\"AI roadmap\"]}",
                AdminWebResearchService.outputText(chatJson));

        var handler = new com.hieu.edurepo.assistant.exception.AssistantExceptionHandler();
        var disconnect = new org.springframework.web.context.request.async.AsyncRequestNotUsableException(
                "Servlet container error notification for disconnected client");
        assertNull(handler.asyncClientDisconnected(disconnect));

        var sseResponse = new org.springframework.mock.web.MockHttpServletResponse();
        sseResponse.setContentType("text/event-stream;charset=UTF-8");
        assertNull(handler.unexpected(disconnect, sseResponse));
        assertNull(handler.unexpected(new RuntimeException("late error"), sseResponse));
        assertNull(handler.failure(new AssistantFailure(503, "WEB_SEARCH_UPSTREAM", "busy"), sseResponse));

        var jsonResponse = new org.springframework.mock.web.MockHttpServletResponse();
        jsonResponse.setContentType("application/json");
        var pdResp = handler.unexpected(new RuntimeException("real error"), jsonResponse);
        assertNotNull(pdResp);
        assertEquals(503, pdResp.getStatusCode().value());
    }


    @Test
    void gemini503UsesVerifiedRepositorySourcesWithoutRotatingOrCallingAgainDuringCooldown() throws Exception {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            var service = geminiService(server);
            for (int i = 0; i < 2; i++) {
                String answer = service.adviseFromRepository(7L, "Tôi muốn học Java",
                        topics -> java.util.List.of(javaGuide()), ResearchIntent.Depth.QUICK);
                assertEquals("ADVICE_INCOMPLETE", AdminWebResearchService.adviceCode(answer, "OK"));
                assertTrue(answer.contains("/view/12"));
            }
            assertEquals(1, calls.get(), "503 should skip the other keys and start cooldown");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void geminiMaxTokensRetriesEvenWhenPartialAnswerIsLong() throws Exception {
        var requests = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var mapper = JsonMapper.builder().build();
        String partial = "Mở đầu tư vấn bị cắt. ".repeat(40);
        String complete = "## Học Java\n\nĐọc giáo trình Java [D1] rồi viết một ứng dụng console nhỏ. "
                + "Sau mỗi phần, làm bài tập để ôn lại cú pháp và kiểm tra xem bạn có thể tự giải thích kết quả. ".repeat(4);
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            boolean stream = exchange.getRequestURI().getPath().endsWith(":streamGenerateContent");
            String text = stream ? partial : mapper.writeValueAsString(java.util.Map.of("answer", complete));
            String response = mapper.writeValueAsString(java.util.Map.of("candidates", java.util.List.of(
                    java.util.Map.of("finishReason", stream ? "MAX_TOKENS" : "STOP", "content",
                            java.util.Map.of("parts", java.util.List.of(java.util.Map.of("text", text)))))));
            if (stream) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                response = "data: " + response + "\n\n";
            }
            byte[] bytes = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) {
                body.write(bytes);
            }
        });
        server.start();
        try {
            var service = geminiService(server);
            var listener = new AdminWebResearchService.StreamListener() {
                public void onStage(String stage, String message, int count) {}
                public void onDelta(String chunk) {}
            };
            var result = service.adviseRoadmapStreaming(7L, "Lộ trình học Java",
                    java.util.List.of(javaGuide()), java.util.List.of(), null, listener);
            assertTrue(result.answer().contains("ứng dụng console"));
            assertFalse(result.answer().contains("Mở đầu tư vấn bị cắt"));
            assertEquals(2, requests.size());
            var recovery = mapper.readTree(requests.getLast()).path("generationConfig");
            assertTrue(recovery.path("maxOutputTokens").asInt() >= 8192);
            assertEquals("application/json", recovery.path("responseMimeType").asString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void groundingQuotaAndSynthesisTimeoutReturnTheCatalogWithoutRepeatingCalls() throws Exception {
        var groundingCalls = new java.util.concurrent.atomic.AtomicInteger();
        var synthesisCalls = new java.util.concurrent.atomic.AtomicInteger();
        var mapper = JsonMapper.builder().build();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var request = mapper.readTree(exchange.getRequestBody());
            if (request.has("tools")) {
                groundingCalls.incrementAndGet();
                exchange.sendResponseHeaders(429, -1);
            } else {
                synthesisCalls.incrementAndGet();
                exchange.sendResponseHeaders(504, -1);
            }
            exchange.close();
        });
        server.start();
        try {
            var service = geminiService(server);
            for (String query : java.util.List.of("Tìm khóa học Java trên Coursera", "Tìm khóa học Python trên Coursera")) {
                var result = service.searchStreaming(7L, query, topics -> java.util.List.of(javaGuide()),
                        ResearchIntent.Depth.QUICK, AdminWebResearchService.StreamListener.noop());
                assertEquals("ADVICE_INCOMPLETE", AdminWebResearchService.adviceCode(result.answer(), "OK"));
                assertTrue(result.answer().contains("/view/12"));
                assertTrue(result.resources().isEmpty());
            }
            assertEquals(2, groundingCalls.get(), "Each grounding key should be tried only once during cooldown");
            assertEquals(1, synthesisCalls.get(), "Only the first synthesis should call a timing-out provider");
        } finally {
            server.stop(0);
        }
    }


    private static AdminWebResearchService geminiService(com.sun.net.httpserver.HttpServer server) {
        UserRepository users = mock(UserRepository.class);
        var admin = new com.hieu.edurepo.entity.User();
        var role = new com.hieu.edurepo.entity.Role();
        role.setName(com.hieu.edurepo.enums.RoleName.ADMIN);
        admin.setRoles(java.util.Set.of(role));
        when(users.findById(7L)).thenReturn(Optional.of(admin));
        AssistantProperties props = new AssistantProperties();
        props.setChatProvider("gemini");
        props.setGeminiApiKey("test-gemini-primary");
        props.setGeminiApiKeys("test-gemini-secondary");
        props.setGeminiModel("gemini-3.5-flash");
        props.setGeminiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        return new AdminWebResearchService(users, props, JsonMapper.builder().build());
    }

    private static DocumentCardDto javaGuide() {
        return new DocumentCardDto(12L, "Giáo trình Java", "Tổng quan Java", "Lập trình",
                "Giảng viên", null, null, 0L, 0L, "2026-01-01", "/view/12", "/download/12");
    }

    private static String extractFence(String markdown, String lang) {
        var m = java.util.regex.Pattern.compile("(?s)```" + java.util.regex.Pattern.quote(lang) + "\\s*\\n(.*?)\\n```")
                .matcher(markdown);
        assertTrue(m.find(), "Expected fenced block ```" + lang + " in:\n" + markdown);
        return m.group(1).strip();
    }
}
