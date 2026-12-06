package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.service.ConversationService;
import com.hieu.edurepo.assistant.service.GlobalChatService;
import com.hieu.edurepo.assistant.retrieval.AssistantIndexService;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import com.hieu.edurepo.assistant.retrieval.EmbeddingProvider;
import com.hieu.edurepo.assistant.retrieval.EmbeddingService;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;
import com.hieu.edurepo.assistant.provider.TranslationProvider;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.*;
import java.util.concurrent.*;
import com.hieu.edurepo.entity.*;
import com.hieu.edurepo.enums.*;
import com.hieu.edurepo.repository.*;
import com.hieu.edurepo.service.FileStorageService;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.core.io.ByteArrayResource;
import tools.jackson.databind.ObjectMapper;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.hamcrest.Matchers.containsString;

@SpringBootTest(properties = { "spring.datasource.url=jdbc:h2:mem:assistant-tests;MODE=MySQL;DB_CLOSE_DELAY=-1",
                "app.assistant.enabled=true", "app.assistant.worker-enabled=false",
                "app.assistant.openai-api-key=test-key-never-sent" })
@AutoConfigureMockMvc
@Sql(scripts = { "/db/migration/V25__document_assistant.sql", "/db/migration/V26__assistant_hybrid_retrieval.sql",
                "/db/migration/V27__assistant_chunk_language.sql", "/db/migration/V28__assistant_term_lookup.sql",
                "/db/migration/V29__assistant_source_locations_and_private_files.sql",
                "/db/migration/V30__assistant_pdf_highlight_boxes.sql",
                "/db/migration/V32__assistant_nullable_session_document.sql",
                "/db/migration/V34__assistant_review_private_scope.sql",
                "/assistant-message-versions-test.sql" }, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class AssistantIntegrationTest {
        @Autowired
        MockMvc mvc;
        @Autowired
        UserRepository users;
        @Autowired
        RoleRepository roles;
        @Autowired
        DocumentRepository documents;
        @Autowired
        DocumentVersionRepository versions;
        @Autowired
        ConversationService conversations;
        @Autowired
        AssistantIndexService indexes;
        @Autowired
        AssistantStore store;
        @Autowired
        AssistantAccessPolicy access;
        @Autowired
        DocumentRetrievalService retrieval;
        @Autowired
        GlobalChatService globalChat;
        @Autowired
        DocumentChunker chunker;
        @Autowired
        AssistantProperties properties;
        @Autowired
        EmbeddingService embeddingService;
        @Autowired
        SourceTranslationService sourceTranslationService;
        @Autowired
        org.springframework.context.ApplicationContext applicationContext;
        @Autowired
        ObjectMapper json;
        @MockitoBean
        ChatGenerationProvider provider;
        @MockitoBean
        EmbeddingProvider embeddingProvider;
        @MockitoBean
        TranslationProvider translationProvider;
        @MockitoBean
        FileStorageService storage;
        User owner;
        Document document;

        @BeforeEach
        void setup() {
                owner = userAccount();
                document = document("Đa hình Java");
                properties.setOpenAiApiKey("test-key-never-sent");
                properties.setRequestsPerMinute(100);
                properties.setEmbeddingEnabled(false);
                properties.setEmbeddingDimensions(2);
                properties.setTranslateEnabled(true);
                properties.setTranslateMaxChars(5000);
                sourceTranslationService.clearCache();
                when(provider.generate(anyString(), anyString(), anyString()))
                                .thenReturn(new ProviderAnswer("Đa hình có nhiều cách triển khai [S1].", "ANSWER"));
                when(translationProvider.configured()).thenReturn(true);
                when(translationProvider.translate(anyString(), any(), eq("vi")))
                                .thenReturn(new TranslationProvider.TranslationResult(
                                                "Spring Boot là framework xây dựng ứng dụng độc lập. @SpringBootApplication bật cấu hình tự động.",
                                                "en", "vi"));
                when(storage.load(anyString())).thenReturn(new ByteArrayResource("source-file".getBytes()));
        }

        @AfterEach
        void cleanup() {
                store.update("update assistant_indexes set status='FAILED' where status in ('QUEUED','PROCESSING')");
        }

        @Test
        void runtimeRegistersOpenAiProviders() {
                assertTrue(applicationContext.containsBean("openAiChatProvider"));
                // @MockitoBean replaces the EmbeddingProvider instance by interface type in
                // this
                // integration suite, but the production bean definition must still be present.
                assertTrue(applicationContext.containsBean("openAiEmbeddingProvider"));
        }

        User userAccount() {
                var u = new User();
                String name = UUID.randomUUID() + "@example.test";
                u.setUsername(name);
                u.setEmail(name);
                u.setPassword("test");
                u.setEnabled(true);
                u.setRoles(Set.of(roles.findByName(RoleName.USER).orElseThrow()));
                return users.saveAndFlush(u);
        }

        Document document(String title) {
                var d = new Document();
                d.setTitle(title);
                d.setStatus(DocumentStatus.PUBLISHED);
                d.setFileName("java.pdf");
                d.setFilePath(UUID.randomUUID() + ".pdf");
                d = documents.saveAndFlush(d);
                var v = new DocumentVersion();
                v.setDocument(d);
                v.setVersionNumber(1);
                v.setFileName(d.getFileName());
                v.setFilePath(d.getFilePath());
                v.setChecksum(UUID.randomUUID().toString());
                v.setCurrentVersion(true);
                versions.saveAndFlush(v);
                return d;
        }

        Index ready(Document d) {
                var queued = indexes.enqueue(d.getId(), false);
                if ("READY".equals(queued.status()))
                        return queued;
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job, () -> "queued=" + queued + " rows=" + store.query(
                                "select id,status,next_attempt_at from assistant_indexes where id=?",
                                (r, n) -> r.getString("id") + ":" + r.getString("status") + ":"
                                                + r.getTimestamp("next_attempt_at"),
                                queued.id()));
                assertEquals(queued.id(), job.id());
                String page3Text = "Đa hình cho phép một giao diện có nhiều cách triển khai. Ví dụ hình tròn và hình vuông.";
                String page5Text = "Kế thừa tái sử dụng hành vi từ lớp cha.";
                var extracted = new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(3, "Trang 3", page3Text, -1, -1, null, null, null, null,
                                                "PAGE", 595.0, 842.0, 0,
                                                List.of(new DocumentTextExtractor.TextSpan(0, page3Text.length(), 72.0, 120.0, 420.0, 14.0, 0))),
                                new DocumentTextExtractor.Block(5, "Trang 5", page5Text, -1, -1, null, null, null, null,
                                                "PAGE", 595.0, 842.0, 1,
                                                List.of(new DocumentTextExtractor.TextSpan(0, page5Text.length(), 72.0, 160.0, 380.0, 14.0, 0)))),
                                false);
                indexes.complete(job, chunker.chunks(job.id(), extracted), false);
                return indexes.ready(d.getId());
        }

        String session() {
                return conversations.create(owner.getId(), document.getId()).id();
        }

        Ask ask(String text) {
                return new Ask(text, UUID.randomUUID().toString());
        }

        @Test
        void standaloneCitationPreservesPageAndRejectsOtherOwnerAndUncitedSource() {
                var index = ready(document);
                var chunks = store.query("select * from assistant_chunks where index_id=? order by ordinal",
                                AssistantStore.CHUNK, index.id());
                String request = UUID.randomUUID().toString();
                conversations.saveStandalone(owner.getId(), request, "Câu hỏi", "Câu trả lời [1]", chunks,
                                document.getId());
                var sources = conversations.standaloneSources(owner.getId(), request);
                assertEquals(1, sources.size());
                assertEquals(3, sources.getFirst().page());
                assertTrue(sources.getFirst().url().endsWith("/sources/1/file#page=3"));
                String messageId = sources.getFirst().url().split("/")[4];
                assertThrows(AssistantFailure.class, () -> conversations.source(userAccount().getId(), messageId, 1));
                assertThrows(AssistantFailure.class, () -> conversations.source(owner.getId(), messageId, 2));
                assertEquals(index.id(), conversations.sourceIndex(owner.getId(), messageId, 1).id());
                assertEquals(document.getId(), sources.getFirst().documentId());
                assertEquals(chunks.getFirst().id(), sources.getFirst().chunkId());
                assertEquals(chunks.getFirst().section(), sources.getFirst().section());
                assertEquals(chunks.getFirst().content(), sources.getFirst().quote());
        }

        @Test
        void globalHistoryIsOwnerScopedAndAppendsInSequence() {
                var index = ready(document);
                var chunks = store.query("select * from assistant_chunks where index_id=? order by ordinal",
                                AssistantStore.CHUNK, index.id());
                String first = UUID.randomUUID().toString();
                String id = conversations.saveGlobalEvidence(owner.getId(), null, first,
                                "Spring Boot là gì?", "Spring Boot [1]", chunks, true);
                String second = UUID.randomUUID().toString();
                assertEquals(id, conversations.saveGlobalEvidence(owner.getId(), id, second,
                                "Nó giúp gì?", "Giúp chạy ứng dụng [1]", chunks, true));
                assertEquals(List.of("Nó giúp gì?", "Spring Boot là gì?"),
                                conversations.globalQuestions(owner.getId(), id, UUID.randomUUID().toString()));
                assertEquals(1, conversations.standaloneSources(owner.getId(), first).size());
                assertEquals(1, conversations.standaloneSources(owner.getId(), second).size());
                assertThrows(AssistantFailure.class,
                                () -> conversations.globalQuestions(userAccount().getId(), id, second));
                assertThrows(AssistantFailure.class,
                                () -> conversations.globalQuestions(owner.getId(), session(), second));
        }

        @Test
        void crossLanguageSemanticEvidenceAndTranslationKeepOriginalSource() throws Exception {
                properties.setEmbeddingEnabled(true);
                document.setLanguageCode("en");
                documents.saveAndFlush(document);
                when(embeddingProvider.configured()).thenReturn(true);
                when(embeddingProvider.embedDocuments(anyList())).thenReturn(List.of(new float[] { 1, 0 }));
                when(embeddingProvider.embedQuery(anyString())).thenReturn(new float[] { 1, 0 });
                var queued = indexes.enqueue(document.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                String original = "Spring Boot is a framework for standalone applications. @SpringBootApplication enables auto-configuration.";
                var chunks = chunker.chunks(job.id(), new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(7, "Getting started", original)), false));
                indexes.complete(job, chunks, false, embeddingService.documents(chunks));
                var context = retrieval.retrieve(indexes.ready(document.getId()),
                                "Cơ chế cấu hình tự động hoạt động thế nào?",
                                "");
                assertEquals(chunks.getFirst().id(), context.chunks().getFirst().id());
                assertEquals(original, context.chunks().getFirst().content());
                assertEquals("en", store.jdbc().queryForObject("select language_code from assistant_chunks where id=?",
                                String.class, chunks.getFirst().id()));
                when(provider.generate(anyString(), anyString(), anyString())).thenReturn(new ProviderAnswer(
                                "Spring Boot là framework xây dựng ứng dụng độc lập. @SpringBootApplication bật cấu hình tự động [S1].",
                                "ANSWER"));
                var answer = conversations.ask(owner.getId(), session(), ask("Spring Boot là gì?"));
                assertTrue(answer.answer().contains("Spring Boot"));
                assertTrue(answer.answer().contains("@SpringBootApplication"));
                assertTrue(answer.answer().contains("[1]"));
                var source = conversations.source(owner.getId(), answer.messageId(), 1);
                assertEquals(7, source.page());
                assertEquals("en", source.language());
                assertEquals(original, source.quote());
                assertTrue(source.url().endsWith("#page=7"));
                clearInvocations(provider);
                assertTrue(conversations.translateSource(owner.getId(), answer.messageId(), 1)
                                .contains("ứng dụng độc lập"));
                verify(translationProvider).translate(original, "en", "vi");
                verifyNoInteractions(provider);
                mvc.perform(get("/api/assistant/messages/" + answer.messageId() + "/sources/1/file")
                                .with(user(CustomUserPrincipal.from(owner)))).andExpect(status().isOk())
                                .andExpect(content().contentType("application/pdf"));
                mvc.perform(get("/api/assistant/messages/" + answer.messageId() + "/sources/1/viewer")
                                .with(user(CustomUserPrincipal.from(owner)))).andExpect(status().isOk())
                                .andExpect(content().string(containsString("/sources/1/file#page=7")))
                                .andExpect(content().string(containsString("id=\"pdf-viewer-root\"")))
                                .andExpect(content().string(containsString("assistant-pdf-viewer.js")));
                clearInvocations(provider, translationProvider);
                assertThrows(AssistantFailure.class,
                                () -> conversations.translateSource(userAccount().getId(), answer.messageId(), 1));
                assertThrows(AssistantFailure.class,
                                () -> conversations.translateSource(owner.getId(), answer.messageId(), 2));
                verifyNoInteractions(provider, translationProvider);
                document.setStatus(DocumentStatus.DRAFT);
                documents.saveAndFlush(document);
                assertThrows(AssistantFailure.class, () -> conversations.source(owner.getId(), answer.messageId(), 1));
        }

        @Test
        void textViewerHighlightsStoredSectionAndRejectsForeignOwner() throws Exception {
                document.setFileName("notes.txt");
                documents.saveAndFlush(document);
                var version = versions.findByDocumentIdAndCurrentVersionTrue(document.getId()).orElseThrow();
                version.setFileName("notes.txt");
                versions.saveAndFlush(version);
                var index = ready(document);
                var chunk = store.query("select * from assistant_chunks where index_id=? order by ordinal",
                                AssistantStore.CHUNK, index.id()).getFirst();
                store.update("update assistant_chunks set page_number=null,content=? where id=?",
                                "Original <script>alert(1)</script>", chunk.id());
                String request = UUID.randomUUID().toString();
                conversations.saveStandalone(owner.getId(), request, "Question", "Answer [1]", List.of(chunk),
                                document.getId());
                var source = conversations.standaloneSources(owner.getId(), request).getFirst();
                assertEquals("HIGHLIGHT_UNAVAILABLE", source.highlightStatus());
                String message = source.url().split("/")[4];
                assertNull(source.page());
                String viewer = "/api/assistant/messages/" + message + "/sources/1/viewer";
                mvc.perform(get(viewer).with(user(CustomUserPrincipal.from(owner))))
                                .andExpect(status().isOk())
                                .andExpect(content().string(containsString("id=\"chunk-" + chunk.id() + "\"")))
                                .andExpect(content().string(containsString("Không thể xác nhận vị trí tô sáng")))
                                .andExpect(content().string(containsString("&lt;script&gt;")));
                mvc.perform(get(viewer).with(user(CustomUserPrincipal.from(userAccount()))))
                                .andExpect(status().isNotFound());
        }

        @Test
        void completeFlowUsesStoredSourcesAndOwnHistory() {
                ready(document);
                String id = session();
                Ask request = ask("Đa hình là gì?");
                var answer = conversations.ask(owner.getId(), id, request);
                assertEquals("COMPLETED", answer.status());
                assertTrue(answer.answer().contains("[1]"));
                var source = conversations.source(owner.getId(), answer.messageId(), 1);
                assertEquals(3, source.page());
                assertEquals(1, source.version());
                assertTrue(source.quote().contains("hình tròn"));
                assertEquals("PAGE", source.locationType());
                assertEquals("AVAILABLE", source.highlightStatus());
                assertNotNull(source.startOffset());
                assertNotNull(source.endOffset());
                assertNotNull(source.textHash());
                assertTrue(source.url().endsWith("#page=3"));
                assertEquals(2, conversations.messages(owner.getId(), id, 0).items().size());
                conversations.ask(owner.getId(), id, ask("Khái niệm đó có ví dụ không?"));
                verify(provider).generate(eq("Khái niệm đó có ví dụ không?"), contains("Đa hình là gì?"),
                                contains("hình tròn"));
        }

        @Test
        void feedbackIsStoredOnceAndCannotBeOverwritten() {
                ready(document);
                String id = session();
                var answer = conversations.ask(owner.getId(), id, ask("Đa hình"));
                conversations.feedback(owner.getId(), answer.messageId(), "HELPFUL");
                assertEquals("HELPFUL", store.message(answer.messageId()).feedback());
                var duplicate = assertThrows(AssistantFailure.class,
                                () -> conversations.feedback(owner.getId(), answer.messageId(), "UNHELPFUL"));
                assertEquals("FEEDBACK_ALREADY_SUBMITTED", duplicate.code);
                assertEquals("HELPFUL", store.message(answer.messageId()).feedback());
                assertThrows(AssistantFailure.class,
                                () -> conversations.feedback(userAccount().getId(), answer.messageId(), "UNHELPFUL"));
        }

        @Test
        void concurrentFeedbackAcceptsExactlyOneRequest() throws Exception {
                ready(document);
                String id = session();
                var answer = conversations.ask(owner.getId(), id, ask("Đa hình"));
                var start = new java.util.concurrent.CountDownLatch(1);
                var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
                try {
                        var first = pool.submit(() -> feedbackResult(start, answer.messageId(), "HELPFUL"));
                        var second = pool.submit(() -> feedbackResult(start, answer.messageId(), "UNHELPFUL"));
                        start.countDown();
                        var results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
                        assertEquals(1, results.stream().filter("OK"::equals).count());
                        assertEquals(1, results.stream().filter("FEEDBACK_ALREADY_SUBMITTED"::equals).count());
                } finally {
                        pool.shutdownNow();
                }
        }

        private String feedbackResult(java.util.concurrent.CountDownLatch start, String messageId, String rating) {
                try {
                        start.await();
                        conversations.feedback(owner.getId(), messageId, rating);
                        return "OK";
                } catch (AssistantFailure e) {
                        return e.code;
                } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return "INTERRUPTED";
                }
        }

        @Test
        void statusReportsOpenAiModelsAndEmbeddingState() throws Exception {
                mvc.perform(get("/api/assistant/status").with(user(CustomUserPrincipal.from(owner))))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.provider").value("OpenAI"))
                                .andExpect(jsonPath("$.chatModel").value(properties.getOpenAiModel()))
                                .andExpect(jsonPath("$.embeddingModel").value(properties.getEmbeddingModel()))
                                .andExpect(jsonPath("$.embeddingDimensions").value(properties.getEmbeddingDimensions()))
                                .andExpect(jsonPath("$.embeddingStatus").exists());
        }

        @Test
        void scopedKeywordLookupPreservesTheExcerptContainingTheRequestedIdentifier() {
                var subject = document("Maintenance notes");
                var queued = indexes.enqueue(subject.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                String overlap = "QX72 inspection pressure";
                String lead = "Inspection pressure calibration valve schedule audit repair record. "
                                + "Routine maintenance. ".repeat(68) + overlap;
                var extracted = new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(4, "Page 4", lead),
                                new DocumentTextExtractor.Block(4, "Page 4", overlap + " stabilizes at 87 kPa.")), false);
                indexes.complete(job, chunker.chunks(job.id(), extracted), false);

                var context = retrieval.retrieve(indexes.ready(subject.getId()),
                                "QX72 inspection pressure calibration valve schedule audit repair record", "");
                assertTrue(context.text().contains(overlap + " stabilizes at 87 kPa."));
        }

        @Test
        void springBootDefinitionIsRetrievedAndCitedForVietnameseExplanation() {
                Document spring = document("Spring Boot Reference Documentation");
                var queued = indexes.enqueue(spring.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                var extracted = new DocumentTextExtractor.Extracted(List.of(new DocumentTextExtractor.Block(26,
                                "Trang 26",
                                "Spring Boot makes it easy to create stand-alone, production-grade Spring based Applications. It provides auto-configuration and starter dependencies.")),
                                false);
                indexes.complete(job, chunker.chunks(job.id(), extracted), false);
                String question = "Giải thích khái niệm và thuật ngữ của Spring Boot";
                when(provider.generate(eq(question), anyString(), contains("Spring Boot makes it easy")))
                                .thenReturn(new ProviderAnswer("Spring Boot giúp tạo ứng dụng Spring độc lập [S1].",
                                                "ANSWER"));
                var answer = globalChat.ask(owner.getId(), ask(question));
                assertEquals("ANSWER", answer.status());
                assertEquals(1, answer.sources().size());
                assertEquals(26, answer.sources().getFirst().page());
                assertTrue(answer.answer().contains("[1]"));
        }

        @Test
        void duplicateRequestIsReplayedWithoutBillingTwice() {
                ready(document);
                String id = session();
                Ask request = ask("Đa hình");
                var first = conversations.ask(owner.getId(), id, request);
                assertEquals(first.messageId(), conversations.ask(owner.getId(), id, request).messageId());
                verify(provider, times(1)).generate(anyString(), anyString(), anyString());
                assertEquals(2, store.count("select count(*) from assistant_messages where session_id=?", id));
                assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(AssistantFailure.class,
                                () -> conversations.ask(owner.getId(), id,
                                                new Ask("Khác", request.clientMessageId()))).code);
        }

        @Test
        void noEvidenceNeverCallsProviderAndAmbiguousFollowupRequestsClarification() {
                ready(document);
                String id = session();
                var empty = conversations.ask(owner.getId(), id, ask("Thiên văn lỗ đen"));
                assertEquals("NO_EVIDENCE", empty.code());
                assertEquals(
                                "Mình chưa tìm được phần thông tin đủ rõ để trả lời chính xác. Bạn thử hỏi cụ thể hơn hoặc chọn một tài liệu để mình tìm kỹ hơn nhé.",
                                empty.answer());
                verifyNoInteractions(provider);
                String fresh = session();
                assertEquals("CLARIFY",
                                conversations.ask(owner.getId(), fresh, ask("Khái niệm đó có ví dụ không?")).code());
        }

        @Test
        void invalidCitationIsFailedAndUnlocksSession() {
                ready(document);
                String id = session();
                when(provider.generate(anyString(), anyString(), anyString()))
                                .thenReturn(new ProviderAnswer("Bịa [S99]", "ANSWER"));
                assertEquals("INVALID_CITATION",
                                assertThrows(AssistantFailure.class,
                                                () -> conversations.ask(owner.getId(), id, ask("Đa hình"))).code);
                var messages = conversations.messages(owner.getId(), id, 0).items();
                assertEquals("FAILED", messages.getLast().status());
                assertNull(store.session(id, owner.getId(), false).busyMessageId());
        }

        @Test
        void revokedAndReplacedSourcesNeverOpenNewVersionAsOldCitation() {
                ready(document);
                String id = session();
                var answer = conversations.ask(owner.getId(), id, ask("Đa hình"));
                document.setStatus(DocumentStatus.ARCHIVED);
                documents.saveAndFlush(document);
                assertThrows(AssistantFailure.class, () -> conversations.source(owner.getId(), answer.messageId(), 1));
                assertThrows(AssistantFailure.class, () -> conversations.messages(owner.getId(), id, 0));
                assertFalse(conversations.session(owner.getId(), id).accessible());
                document.setStatus(DocumentStatus.PUBLISHED);
                documents.saveAndFlush(document);
                var v = versions.findByDocumentIdAndCurrentVersionTrue(document.getId()).orElseThrow();
                v.setChecksum("changed");
                versions.saveAndFlush(v);
                assertThrows(AssistantFailure.class, () -> conversations.source(owner.getId(), answer.messageId(), 1));
                assertTrue(conversations.messages(owner.getId(), id, 0).items().stream()
                                .allMatch(m -> "SOURCE_UNAVAILABLE".equals(m.code())));
                assertThrows(AssistantFailure.class, () -> indexes.ready(document.getId()));
        }

        @Test
        void databaseAnswersRemainVisibleAfterDocumentIsReindexed() {
                ready(document);
                String id = session();
                var answer = conversations.ask(owner.getId(), id, ask("Có bao nhiêu lượt xem?"));
                assertEquals("DOCUMENT_METADATA", answer.code());
                assertNull(store.message(answer.messageId()).indexId());

                var version = versions.findByDocumentIdAndCurrentVersionTrue(document.getId()).orElseThrow();
                version.setChecksum("new-version-" + UUID.randomUUID());
                versions.saveAndFlush(version);

                var history = conversations.messages(owner.getId(), id, 0).items();
                assertEquals(2, history.size());
                assertTrue(history.stream().noneMatch(message -> "SOURCE_UNAVAILABLE".equals(message.code())));
        }

        @Test
        void revocationWhileProviderIsRunningDoesNotPersistAnswer() {
                ready(document);
                String id = session();
                when(provider.generate(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                        document.setStatus(DocumentStatus.ARCHIVED);
                        documents.saveAndFlush(document);
                        return new ProviderAnswer("Đa hình [S1]", "ANSWER");
                });
                assertThrows(AssistantFailure.class, () -> conversations.ask(owner.getId(), id, ask("Đa hình")));
                assertEquals(0, store.count(
                                "select count(*) from assistant_sources s join assistant_messages m on m.id=s.message_id where m.session_id=?",
                                id));
        }

        @Test
        void requestDoesNotHoldTransactionAcrossProviderCallAndRejectsConcurrentQuestion() throws Exception {
                ready(document);
                String id = session();
                var entered = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                when(provider.generate(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                        assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager
                                        .isActualTransactionActive());
                        entered.countDown();
                        assertTrue(release.await(10, TimeUnit.SECONDS));
                        return new ProviderAnswer("Đa hình [S1]", "ANSWER");
                });
                try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                        var first = executor.submit(() -> conversations.ask(owner.getId(), id, ask("Đa hình")));
                        try {
                                assertTrue(entered.await(10, TimeUnit.SECONDS));
                                assertEquals("SESSION_BUSY", assertThrows(AssistantFailure.class,
                                                () -> conversations.ask(owner.getId(), id, ask("Kế thừa"))).code);
                        } finally {
                                release.countDown();
                        }
                        assertEquals("COMPLETED", first.get(10, TimeUnit.SECONDS).status());
                }
        }

        @Test
        void jobsDeduplicateRecoverExpiredLeaseAndKeepImmutableGenerations() {
                var first = indexes.enqueue(document.getId(), false);
                assertEquals(first.id(), indexes.enqueue(document.getId(), true).id());
                var claimed = indexes.claim();
                indexes.fail(claimed, "EXTRACTION_TIMEOUT");
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), first.id());
                var retry = indexes.claim();
                assertEquals(2, retry.attempts());
                assertNotEquals(claimed.claimToken(), retry.claimToken());
                var extracted = new DocumentTextExtractor.Extracted(
                                List.of(new DocumentTextExtractor.Block(1, "Trang 1",
                                                "Đa hình có nhiều cách triển khai.")),
                                false);
                indexes.complete(claimed, chunker.chunks(first.id(), extracted), false);
                assertEquals(0, store.count("select count(*) from assistant_chunks where index_id=?", first.id()));
                indexes.complete(retry, chunker.chunks(first.id(), extracted), false);
                assertEquals(first.id(), indexes.ready(document.getId()).id());
                var second = indexes.enqueue(document.getId(), true);
                assertNotEquals(first.id(), second.id());
                assertEquals(first.id(), indexes.ready(document.getId()).id());
                assertEquals(1, store.count("select count(*) from assistant_chunks where index_id=?", first.id()));
        }

        @Test
        void retrievalIsScopedBeforeRanking() {
                var first = ready(document);
                var other = document("Bí mật");
                ready(other);
                var context = retrieval.retrieve(first, "Đa hình", "");
                assertFalse(context.chunks().isEmpty());
                assertTrue(context.chunks().stream().allMatch(c -> c.indexId().equals(first.id())));
                document.setStatus(DocumentStatus.DRAFT);
                documents.saveAndFlush(document);
                assertThrows(AssistantFailure.class, () -> retrieval.retrieve(first, "Đa hình", ""));
        }

        @Test
        void vietnameseQueryWithoutDiacriticsUsesFoldedKeywordIndex() {
                var index = ready(document);
                var context = retrieval.retrieve(index, "da hinh co nhieu cach trien khai", "");
                assertFalse(context.chunks().isEmpty());
                assertTrue(context.chunks().getFirst().content().contains("Đa hình"));
        }

        @Test
        void semanticAndHybridRetrievalFindConceptWithoutSharedKeyword() {
                properties.setEmbeddingEnabled(true);
                when(embeddingProvider.configured()).thenReturn(true);
                when(embeddingProvider.embedDocuments(anyList()))
                                .thenReturn(List.of(new float[] { 1, 0 }, new float[] { 0, 1 }));
                var queued = indexes.enqueue(document.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                var extracted = new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(1, "Mở đầu", "Máy tính xử lý dữ liệu theo lệnh."),
                                new DocumentTextExtractor.Block(2, "Giao tiếp nghề nghiệp",
                                                "Trao đổi rõ ràng và lắng nghe chủ động giúp cộng tác tại nơi làm việc.")),
                                false);
                var chunks = chunker.chunks(job.id(), extracted);
                indexes.complete(job, chunks, false, embeddingService.documents(chunks));
                var index = indexes.ready(document.getId());
                when(embeddingProvider.embedQuery(anyString())).thenReturn(new float[] { 0, 1 });
                var context = retrieval.retrieve(index, "Làm sao phối hợp hiệu quả với đồng nghiệp?", "");
                assertFalse(context.chunks().isEmpty());
                assertTrue(context.chunks().getFirst().content().contains("lắng nghe chủ động"));
                assertEquals("HYBRID", retrieval.runtimeMode());
        }

        @Test
        void typoRecoversScopedAndGlobalEvidenceAndKeepsTheOriginalQuestion() throws Exception {
                var subject = document("Kubernetes");
                var index = readyWithText(subject, "Kubernetes điều phối container và tự phục hồi ứng dụng.");
                String question = "Kubernetse là gì?";
                assertEquals(index.id(), retrieval.retrieve(index, question, "").chunks().getFirst().indexId());
                assertTrue(retrieval.retrieve(ready(document), question, "").chunks().isEmpty());

                when(provider.generate(eq(question), anyString(), anyString()))
                                .thenReturn(new ProviderAnswer("Kubernetes điều phối container [S1].", "ANSWER"));
                mvc.perform(post("/api/assistant/chat").with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json").content(json.writeValueAsString(ask(question))))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANSWER"))
                                .andExpect(jsonPath("$.sources[0].documentId").value(subject.getId().intValue()));
                verify(provider).generate(eq(question), anyString(), contains("Kubernetes"));
                clearInvocations(provider);
                when(provider.rewriteQuery("qzxvklpj là gì?")).thenReturn(
                                "{\"decision\":\"STOP\",\"rewrittenQuery\":null,\"clarificationQuestion\":null}");
                mvc.perform(post("/api/assistant/chat").with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json").content(json.writeValueAsString(ask("qzxvklpj là gì?"))))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_EVIDENCE"));
                verify(provider).rewriteQuery("qzxvklpj là gì?");
                verifyNoMoreInteractions(provider);
        }

        @Test
        void commonParaphraseFindsCanonicalTermWithoutEmbedding() {
                var subject = document("Đệ quy");
                var index = readyWithText(subject, "Đệ quy làm giảm bài toán về trường hợp cơ sở.");

                var context = retrieval.retrieve(index, "Hàm tự gọi chính nó là gì?", "");

                assertEquals("KEYWORD_FALLBACK", context.retrievalMode());
                assertEquals(index.id(), context.chunks().getFirst().indexId());
        }

        @Test
        void ambiguousTypoDoesNotPickAnArbitraryIndexedWord() {
                var index = readyWithText(document("Từ điển"), "Trace and track are different words.");

                assertTrue(retrieval.retrieve(index, "Tracc", "").chunks().isEmpty());
        }

        @Test
        void partialTitleOverlapDoesNotHideSemanticEvidence() {
                properties.setEmbeddingEnabled(true);
                when(embeddingProvider.configured()).thenReturn(true);
                when(embeddingProvider.embedDocuments(anyList())).thenReturn(List.of(new float[]{1, 0}));
                String question = "Giao tiếp với đồng nghiệp như thế nào?";
                when(embeddingProvider.embedQuery(question)).thenReturn(new float[]{0.40f, 0.9165151f});
                var index = readyWithText(document("Giao tiếp"), "Lắng nghe kỹ và chia sẻ rõ ràng giúp phối hợp hiệu quả.");

                var context = retrieval.retrieve(index, question, "");

                assertEquals("HYBRID", context.retrievalMode());
                assertEquals(index.id(), context.chunks().getFirst().indexId());
                verify(embeddingProvider).embedQuery(question);
        }

        private Index readyWithText(Document subject, String text) {
                var queued = indexes.enqueue(subject.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertEquals(queued.id(), job.id());
                var extracted = new DocumentTextExtractor.Extracted(
                                List.of(new DocumentTextExtractor.Block(1, "Trang 1", text)), false);
                var chunks = chunker.chunks(job.id(), extracted);
                indexes.complete(job, chunks, false, embeddingService.documents(chunks));
                return indexes.ready(subject.getId());
        }

        @Test
        void embeddingFailureFallsBackToKeywordWithoutBreakingReadyIndex() {
                properties.setEmbeddingEnabled(true);
                when(embeddingProvider.configured()).thenReturn(true);
                when(embeddingProvider.embedDocuments(anyList()))
                                .thenReturn(List.of(new float[] { 1, 0 }, new float[] { 0, 1 }));
                var queued = indexes.enqueue(document.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                var extracted = new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(1, "Trang 1",
                                                "Đa hình cho phép nhiều cách triển khai."),
                                new DocumentTextExtractor.Block(2, "Trang 2", "Kế thừa tái sử dụng hành vi.")), false);
                var chunks = chunker.chunks(job.id(), extracted);
                indexes.complete(job, chunks, false, embeddingService.documents(chunks));
                var index = indexes.ready(document.getId());
                when(embeddingProvider.embedQuery(anyString())).thenThrow(new IllegalStateException("provider down"));
                assertFalse(retrieval.retrieve(index, "Đa hình", "").chunks().isEmpty());
                assertEquals("KEYWORD_FALLBACK", retrieval.runtimeMode());
        }

        @Test
        void globalChatUsesIndexedCorpusAndRejectsOutOfScopeQuestion() throws Exception {
                ready(document);
                mvc.perform(post("/api/assistant/chat").with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(ask("Đa hình là gì?"))))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ANSWER"))
                                .andExpect(jsonPath("$.scope").value("GLOBAL"))
                                .andExpect(jsonPath("$.sources[0].page").isNumber())
                                .andExpect(jsonPath("$.sources[0].url")
                                                .value(containsString("/api/assistant/messages/")));
                clearInvocations(provider);
                when(provider.rewriteQuery("Ai là tổng thống Hoa Kỳ?")).thenReturn(
                                "{\"decision\":\"STOP\",\"rewrittenQuery\":null,\"clarificationQuestion\":null}");
                mvc.perform(post("/api/assistant/chat").with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(ask("Ai là tổng thống Hoa Kỳ?"))))
                                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NO_EVIDENCE"));
                verify(provider).rewriteQuery("Ai là tổng thống Hoa Kỳ?");
                verifyNoMoreInteractions(provider);
        }

        @Test
        void documentEndpointUsesSessionDocumentAndRejectsForgedDocumentId() throws Exception {
                ready(document);
                String id = session();
                Document other = document("Tài liệu khác");
                ready(other);
                clearInvocations(provider);

                mvc.perform(post("/api/assistant/sessions/{id}/messages", id)
                                .with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(Map.of(
                                                "question", "Đa hình là gì?",
                                                "clientMessageId", UUID.randomUUID().toString(),
                                                "documentId", other.getId()))))
                                .andExpect(status().isForbidden())
                                .andExpect(jsonPath("$.code").value("DOCUMENT_SCOPE_VIOLATION"));
                verifyNoInteractions(provider);

                mvc.perform(post("/api/assistant/sessions/{id}/messages", id)
                                .with(user(CustomUserPrincipal.from(owner))).with(csrf())
                                .contentType("application/json")
                                .content(json.writeValueAsString(ask("Đa hình là gì?"))))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.scope").value("DOCUMENT"));
        }

        @Test
        void providerMissingAndQuotaAreExplicit() {
                ready(document);
                String id = session();
                properties.setOpenAiApiKey("");
                assertEquals("PROVIDER_NOT_CONFIGURED",
                                assertThrows(AssistantFailure.class,
                                                () -> conversations.ask(owner.getId(), id, ask("Đa hình"))).code);
                properties.setOpenAiApiKey("test");
                properties.setRequestsPerMinute(1);
                conversations.ask(owner.getId(), id, ask("Đa hình"));
                assertEquals("RATE_LIMIT",
                                assertThrows(AssistantFailure.class,
                                                () -> conversations.ask(owner.getId(), id, ask("Kế thừa"))).code);
                conversations.delete(owner.getId(), id);
                String fresh = session();
                assertEquals("RATE_LIMIT", assertThrows(AssistantFailure.class,
                                () -> conversations.ask(owner.getId(), fresh, ask("Đa hình"))).code);
        }

        @Test
        void webRoutesRequireOwnerAuthenticationCsrfAndAdmin() throws Exception {
                ready(document);
                String id = session();
                var other = userAccount();
                mvc.perform(get("/api/assistant/sessions")).andExpect(status().isUnauthorized())
                                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
                mvc.perform(get("/api/assistant/sessions/{id}", id).with(user(CustomUserPrincipal.from(other))))
                                .andExpect(status().isNotFound());
                mvc.perform(post("/api/assistant/sessions").with(user(CustomUserPrincipal.from(owner)))
                                .contentType("application/json")
                                .content(json.writeValueAsString(Map.of("documentId", document.getId()))))
                                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
                mvc.perform(post("/api/admin/assistant/documents/{id}/reindex", document.getId())
                                .with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                                .andExpect(status().isForbidden());
                mvc.perform(get("/assistant").with(user(CustomUserPrincipal.from(owner)))).andExpect(status().isOk())
                                .andExpect(content().string(containsString("Chatbot học liệu")))
                                .andExpect(content().string(containsString("/js/assistant.js")));
                var answer = conversations.ask(owner.getId(), id, ask("Đa hình"));
                mvc.perform(get("/api/assistant/messages/{id}/sources/1", answer.messageId())
                                .with(user(CustomUserPrincipal.from(other)))).andExpect(status().isNotFound());
                mvc.perform(get("/api/assistant/messages/{id}/sources/1/file", answer.messageId())
                                .with(user(CustomUserPrincipal.from(owner)))).andExpect(status().isOk())
                                .andExpect(header().string("Cache-Control", "no-store"));
        }

        @Test
        void invalidBodyAndProviderFailureReturnSafeProblemDetails() throws Exception {
                ready(document);
                String id = session();
                mvc.perform(post("/api/assistant/sessions/{id}/messages", id)
                                .with(user(CustomUserPrincipal.from(owner)))
                                .with(csrf()).contentType("application/json")
                                .content("{\"question\":\"\",\"clientMessageId\":\"invalid\"}"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
                when(provider.generate(anyString(), anyString(), anyString()))
                                .thenThrow(new AssistantFailure(504, "PROVIDER_TIMEOUT", "OpenAI phản hồi quá lâu."));
                mvc.perform(post("/api/assistant/sessions/{id}/messages", id)
                                .with(user(CustomUserPrincipal.from(owner)))
                                .with(csrf()).contentType("application/json")
                                .content(json.writeValueAsString(ask("Đa hình"))))
                                .andExpect(status().isGatewayTimeout())
                                .andExpect(jsonPath("$.code").value("PROVIDER_TIMEOUT"));
        }

        @Test
        void sourceTranslationEndpointEnforcesAccessCacheAndNeverFallsBackToChatLlm() throws Exception {
                document.setLanguageCode("en");
                documents.saveAndFlush(document);
                var queued = indexes.enqueue(document.getId(), false);
                store.update("update assistant_indexes set next_attempt_at=? where id=?",
                                java.time.LocalDateTime.now().minusSeconds(1), queued.id());
                var job = indexes.claim();
                assertNotNull(job);
                String englishQuote = "Dependency injection decouples object creation from business logic.";
                indexes.complete(job, chunker.chunks(job.id(), new DocumentTextExtractor.Extracted(List.of(
                                new DocumentTextExtractor.Block(4, "Chapter 2", englishQuote)), false)), false);
                var chunks = store.query("select * from assistant_chunks where index_id=? order by ordinal",
                                AssistantStore.CHUNK, job.id());
                String clientReq = UUID.randomUUID().toString();
                conversations.saveStandalone(owner.getId(), clientReq, "DI là gì?",
                                "DI tách biệt khởi tạo đối tượng [1].",
                                chunks, document.getId());
                var source = conversations.standaloneSources(owner.getId(), clientReq).getFirst();
                String messageId = source.url().split("/")[4];
                String translationUrl = "/api/assistant/messages/" + messageId + "/sources/1/translation";
                clearInvocations(provider, translationProvider);

                // 1. Unauthenticated / missing CSRF / foreign owner must be rejected before
                // calling translation provider
                mvc.perform(post(translationUrl).with(csrf())).andExpect(status().isUnauthorized());
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(owner))))
                                .andExpect(status().isForbidden());
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(userAccount()))).with(csrf()))
                                .andExpect(status().isNotFound());
                verifyNoInteractions(provider, translationProvider);

                // 2. Valid translation and cache hit on repeated call
                when(translationProvider.translate(englishQuote, "en", "vi")).thenReturn(
                                new TranslationProvider.TranslationResult(
                                                "Tiêm phụ thuộc tách biệt việc khởi tạo đối tượng khỏi nghiệp vụ.",
                                                "en", "vi"));
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.translation")
                                                .value("Tiêm phụ thuộc tách biệt việc khởi tạo đối tượng khỏi nghiệp vụ."));
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.translation")
                                                .value("Tiêm phụ thuộc tách biệt việc khởi tạo đối tượng khỏi nghiệp vụ."));
                verify(translationProvider, times(1)).translate(englishQuote, "en", "vi");
                verifyNoInteractions(provider);

                // 3. When unconfigured or failing, returns a safe error without calling OpenAI,
                // and the original source remains readable.
                sourceTranslationService.clearCache();
                when(translationProvider.configured()).thenReturn(false);
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                                .andExpect(status().isServiceUnavailable())
                                .andExpect(jsonPath("$.code").value("TRANSLATION_NOT_CONFIGURED"));
                verifyNoInteractions(provider);

                when(translationProvider.configured()).thenReturn(true);
                when(translationProvider.translate(englishQuote, "en", "vi"))
                                .thenThrow(new AssistantFailure(504, "TRANSLATION_TIMEOUT",
                                                "Dịch vụ dịch tự động phản hồi quá lâu."));
                mvc.perform(post(translationUrl).with(user(CustomUserPrincipal.from(owner))).with(csrf()))
                                .andExpect(status().isGatewayTimeout())
                                .andExpect(jsonPath("$.code").value("TRANSLATION_TIMEOUT"));
                verifyNoInteractions(provider);

                mvc.perform(
                                get("/api/assistant/messages/" + messageId + "/sources/1")
                                                .with(user(CustomUserPrincipal.from(owner))))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.quote").value(englishQuote));
        }
}
