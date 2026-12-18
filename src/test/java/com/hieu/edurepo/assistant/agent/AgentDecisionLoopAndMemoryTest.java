package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.dto.DocumentSearchRequest;
import com.hieu.edurepo.assistant.dto.DocumentSearchResponse;
import com.hieu.edurepo.assistant.memory.SessionTaskStateEntity;
import com.hieu.edurepo.assistant.memory.SessionTaskStateService;
import com.hieu.edurepo.assistant.mentor.InterestDetectionService;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.MentorDtos;
import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.provider.*;
import com.hieu.edurepo.assistant.retrieval.CatalogSearchService;
import com.hieu.edurepo.assistant.service.AdminWebResearchService.StreamListener;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.DocumentCollection;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.LibraryService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentDecisionLoopAndMemoryTest {

    private static UserInterestEntity interest(
            String key, String label, String domain, String type,
            int mentions, double confidence, LocalDateTime lastSeen
    ) {
        UserInterestEntity e = new UserInterestEntity();
        e.setUserId(1L);
        e.setTopicKey(key);
        e.setTopicLabel(label);
        e.setDomainCategory(domain);
        e.setInterestType(type);
        e.setMentionCount(mentions);
        e.setConfidenceScore(confidence);
        e.setDecayWeight(1.0d);
        e.setLastSeenAt(lastSeen);
        return e;
    }

    @Test
    void filtersOutTemporaryDismissedStaleAndUnrelatedInterests() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 16, 18, 0);
        List<UserInterestEntity> raw = List.of(
                interest("java_backend", "Java Backend Developer", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_CAREER_GOAL, 5, 1.0, now.minusDays(1)),
                interest("spring_boot", "Spring Boot", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_INFERRED, 3, 0.72, now.minusDays(2)),
                interest("network_sec", "Mạng & Bảo mật", "GENERAL",
                        UserInterestEntity.TYPE_INFERRED, 3, 0.75, now.minusDays(1)),
                interest("accounting", "Kế toán quản trị", "ECONOMICS_BUSINESS",
                        UserInterestEntity.TYPE_INFERRED, 4, 0.80, now.minusDays(1)),
                interest("react_fe", "React Frontend", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_INFERRED, 3, 0.70, now.minusDays(1)),
                interest("stale_sql", "SQL nâng cao", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_INFERRED, 2, 0.50, now.minusDays(40)),
                interest("temp_docker", "Docker", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_TEMPORARY, 1, 0.25, now),
                interest("dismissed_java", "Java Swing", "SOFTWARE_ENGINEERING",
                        UserInterestEntity.TYPE_DISMISSED, 5, 0.0, now)
        );

        List<UserInterestEntity> filtered = InterestDetectionService.filterRelevantInterests(
                raw, "Java Backend Developer", 3, now);
        List<String> labels = filtered.stream().map(UserInterestEntity::getTopicLabel).toList();

        assertEquals(List.of("Java Backend Developer", "Spring Boot"), labels);
        assertFalse(labels.contains("Mạng & Bảo mật"), "Unrelated network security topic must be excluded");
        assertFalse(labels.contains("Kế toán quản trị"), "Unrelated business topic must be excluded");
        assertFalse(labels.contains("React Frontend"), "Frontend-only topic must not pollute backend-only goal");
        assertFalse(labels.contains("SQL nâng cao"), "Decayed stale inferred topic must be excluded");
        assertFalse(labels.contains("Docker"), "One-off TEMPORARY mention must be excluded");
        assertFalse(labels.contains("Java Swing"), "DISMISSED topic must be excluded");
    }

    @Test
    void monthHeadingsAloneDoNotCompleteBackendOrOnlineRequirements() {
        var ev = new DynamicStudyPlanner.Evidence(new StudyActions.Source(1L, "index"), "Java", "Java Core", 1);
        var req = new AgentTaskCompletionVerifier.VerificationRequest(
                "Java Backend 7 tháng bổ sung nguồn online", "Java Backend", 7, false, false, true, 8,
                Map.of(1L, ev), Map.of(), List.of(new DynamicStudyPlanner.Lesson(1L, null,
                "Java cơ bản", "Viết chương trình console", 7, null)));
        var report = new AgentTaskCompletionVerifier().verify(req, s -> s, s -> s, s -> s, s -> {});
        assertFalse(report.passed());
        assertTrue(report.missingChecks().containsAll(List.of("SQL", "HTTP_REST", "SPRING_BOOT", "TESTING",
                "DEPLOYMENT", "MISSING_REQUESTED_ONLINE_SOURCE")));
    }

    @Test
    void digestPreservesTypesAndFieldBoundaries() {
        var gate = new AgentConfirmationGate();
        var token = gate.issue(1L, "plan", Map.of("careerGoal", "Java;major=SQL"), "", "plan", null).token();
        assertFalse(gate.verifyAndConsume(token, 1L, "plan", Map.of("careerGoal", "Java", "major", "SQL")).valid());
        assertFalse(gate.verifyAndConsume(token, 1L, "plan", Map.of()).valid());
        assertTrue(gate.verifyAndConsume(token, 1L, "plan", Map.of("careerGoal", "Java;major=SQL")).valid());
        assertNotEquals(AgentConfirmationGate.canonicalDigest("plan", Map.of("hours", "7")),
                AgentConfirmationGate.canonicalDigest("plan", Map.of("hours", 7)));
    }

    @Test
    void completionVerifierEnforcesSourcesMonthsComparisonAndRbac() {
        var verifier = new AgentTaskCompletionVerifier();
        var src1 = new StudyActions.Source(1L, "idx1");
        var ev1 = new DynamicStudyPlanner.Evidence(src1, "Java Core căn bản", "Hướng dẫn Java Core và lập trình hướng đối tượng.", 5);
        var web1 = new DynamicStudyPlanner.WebEvidence("Dev.java Learn", "https://dev.java/learn/", "Official Java tutorial for beginners.");

        // 1. Unauthorized online source for non-admin must fail
        var unauthReq = new AgentTaskCompletionVerifier.VerificationRequest(
                "Kế hoạch học Java tuần này", "Java Backend", 0, true, false, false, 10,
                Map.of(1L, ev1), Map.of(web1.url(), web1),
                List.of(new DynamicStudyPlanner.Lesson(0, web1.url(), "Tài liệu chính thức", "Viết 3 chương trình console", null, "Ngày 1–2"))
        );
        var unauthReport = verifier.verify(unauthReq, s -> s, s -> s, s -> s, s -> {});
        assertFalse(unauthReport.passed());
        assertTrue(unauthReport.missingChecks().contains("UNAUTHORIZED_ONLINE_SOURCE"));

        // 2. Incomplete months coverage must fail and mention increasing endMonth
        var badMonthsReq = new AgentTaskCompletionVerifier.VerificationRequest(
                "Lộ trình Java 3 tháng", "Java", 3, false, false, false, 8,
                Map.of(1L, ev1), Map.of(),
                List.of(new DynamicStudyPlanner.Lesson(1L, null, "Nền tảng Java", "Làm bài tập OOP", 2, null))
        );
        var badMonthsReport = verifier.verify(badMonthsReq, s -> s, s -> s, s -> s, s -> {});
        assertFalse(badMonthsReport.passed());
        assertTrue(badMonthsReport.retryFeedback().contains("increasing endMonth"));

        // 3. Complete authorized internal + online weekly plan passes cleanly
        var okReq = new AgentTaskCompletionVerifier.VerificationRequest(
                "Dựa vào những gì tôi đã kể, tìm tài liệu phù hợp và lập kế hoạch học tuần này",
                "Java Backend Developer", 0, true, false, true, 10,
                Map.of(1L, ev1), Map.of(web1.url(), web1),
                List.of(
                        new DynamicStudyPlanner.Lesson(1L, null, "Học cú pháp Java từ tài liệu nội bộ", "Viết bài tập biến và vòng lặp", null, "Ngày 1–3"),
                        new DynamicStudyPlanner.Lesson(0L, web1.url(), "Bổ sung kiến thức Java hiện đại trực tuyến", "Viết ứng dụng quản lý điểm console", null, "Ngày 4–7")
                )
        );
        var okReport = verifier.verify(okReq, s -> s, s -> s, s -> s, s -> {});
        assertTrue(okReport.passed());
        assertEquals(2, okReport.verifiedSteps().size());
        assertFalse(okReport.verifiedSteps().get(0).online());
        assertTrue(okReport.verifiedSteps().get(1).online());
    }

    @Test
    void executesFullFiveStepPersonalizedWeeklyPlanWithAdminOnlineSupplementAndVerifierRetry() {
        String promptText = "Dựa vào những gì tôi đã kể, tìm tài liệu phù hợp và lập kế hoạch học tuần này";
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var taskPlanner = new AgentTaskPlanner(guard, config);
        assertTrue(taskPlanner.studyRequest(promptText, null));
        assertTrue(AgentTaskPlanner.isWeeklyStudyPlan(promptText));

        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), new AgentConfirmationGate(java.time.Clock.systemUTC()), guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var model = mock(OpenAiChatProvider.class);
        var actions = mock(StudyActions.class);
        when(actions.personalized(1L)).thenReturn(true);
        var policy = mock(AiProcessingPolicyService.class);
        when(policy.isOpenAiAllowed()).thenReturn(true);

        var sessionStates = mock(SessionTaskStateService.class);
        var state = new SessionTaskStateEntity();
        state.setLearningGoal("Java Backend Developer");
        state.setPrimaryLanguage("Java");
        state.setLearnerLevel("BEGINNER");
        state.setCurrentStage("Tuần 1");
        when(sessionStates.load(1L, "sid-5step")).thenReturn(Optional.of(state));

        var planner = new DynamicStudyPlanner(config, model, registry, guard, mapper,
                new SimpleMeterRegistry(), actions, policy, new AiCostPricingProperties());
        planner.setSessionTaskStateService(sessionStates);

        List<String> executedTools = new ArrayList<>();
        List<String> modelPrompts = new ArrayList<>();
        when(model.generateWithUsage(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            String ctxJson = invocation.getArgument(1);
            modelPrompts.add(ctxJson);
            String reply;
            if (!ctxJson.contains("Lập trình Java căn bản")) {
                reply = "{\"action\":\"search_and_read\",\"args\":{\"keyword\":\"Java\"}}";
            } else if (!ctxJson.contains("https://dev.java/learn/")) {
                reply = "{\"action\":\"search_internet\",\"args\":{\"query\":\"Java Backend beginner tutorial\"}}";
            } else if (!ctxJson.contains("MISSING_EXERCISE")) {
                // First finish omits exercise -> verifier catches and feeds retryFeedback
                reply = """
                        {"action":"finish","lessons":[
                        {"id":1,"scheduleSlot":"Ngày 1–3","comparison":"Giáo trình nội bộ vững cú pháp Java","exercise":""},
                        {"id":0,"url":"https://dev.java/learn/","scheduleSlot":"Ngày 4–7","comparison":"Nguồn online chính thức cập nhật Java mới","exercise":"Viết mini app quản lý sinh viên"}]}
                        """;
            } else {
                reply = """
                        {"action":"finish","lessons":[
                        {"id":1,"scheduleSlot":"Ngày 1–3","comparison":"Giáo trình nội bộ vững cú pháp Java","exercise":"Giải 15 bài tập biến, vòng lặp và mảng"},
                        {"id":0,"url":"https://dev.java/learn/","scheduleSlot":"Ngày 4–7","comparison":"Nguồn online chính thức cập nhật Java mới","exercise":"Viết mini app quản lý sinh viên bằng Java Console"}]}
                        """;
            }
            return new OpenAiChatProvider.PromptResult(reply, "gpt-4o-mini", 120, 40);
        });

        var doc1 = new DocumentCardDto(1L, "Lập trình Java căn bản", "", "", "", 4.8, 10L, 100L, 50L, "", "/view/1", "");
        // Dispatch now supplies the single centrally resolved question to every planner.
        String resolvedPrompt = new SessionTaskStateService(null).enrichAmbiguousQuestion(state, promptText,
                SessionTaskStateService.GoalShiftResult.none());
        AgentOutcome outcome = planner.run(1L, Set.of(RoleName.ADMIN), true, "sid-5step", resolvedPrompt,
                "study_5step", System.nanoTime() + 10_000_000_000L, StreamListener.noop(), step -> {
                    executedTools.add(step.toolId());
                    return switch (step.toolId()) {
                        case AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE -> ToolResult.success(
                                step.toolId(),
                                Map.of(
                                        "careerGoal", "Java Backend Developer",
                                        "level", "BEGINNER",
                                        "hoursPerWeek", 10,
                                        "relevantInterests", List.of("Spring Boot")
                                ),
                                "DATABASE", "mysql:mentor_learning_profiles", 2, false
                        );
                        case AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS -> ToolResult.success(
                                step.toolId(), Map.of("cards", List.of(doc1)), "DB", "DB", 2, false);
                        case AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS -> ToolResult.success(
                                step.toolId(),
                                Map.of("chunks", List.of(Map.of(
                                        "documentId", 1L, "indexId", "idx1", "page", 12,
                                        "content", "Java căn bản hướng dẫn biến, kiểu dữ liệu, vòng lặp và hướng đối tượng cho người mới."
                                ))),
                                "DB", "DB", 3, false);
                        case AgentDeterministicTools.TOOL_SEARCH_INTERNET -> ToolResult.success(
                                step.toolId(),
                                Map.of("sources", List.of(Map.of(
                                        "title", "Dev.java – Learn Java",
                                        "url", "https://dev.java/learn/",
                                        "excerpt", "Official Java tutorial covering syntax, OOP, and backend foundations."
                                ))),
                                "WEB_SEARCH", "admin:web-research", 12, false);
                        default -> ToolResult.error(step.toolId(), ToolStatus.ERROR, "UNEXPECTED", "Unexpected tool", 1);
                    };
                });

        assertEquals("STUDY_COMPLETE", outcome.code());
        assertEquals(List.of(
                AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE,
                AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS,
                AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS,
                AgentDeterministicTools.TOOL_SEARCH_INTERNET
        ), executedTools);
        assertEquals(4, outcome.modelCallsExecuted());
        assertTrue(modelPrompts.get(0).contains("\"hoursPerWeek\":10"));
        assertTrue(modelPrompts.get(0).contains("Java Backend Developer"));
        assertTrue(modelPrompts.get(0).contains("m\u1ee5c ti\u00eau ACTIVE"));
        assertTrue(outcome.answerMarkdown().contains("Kế hoạch học tuần này"));
        assertTrue(outcome.answerMarkdown().contains("10 giờ/tuần"));
        assertTrue(outcome.answerMarkdown().contains("[Lập trình Java căn bản](/view/1)"));
        assertTrue(outcome.answerMarkdown().contains("[Dev.java – Learn Java](https://dev.java/learn/)"));
        assertEquals(1, outcome.documents().size());
    }

    @Test
    void nonAdminUserNeverReceivesOrExecutesOnlineSearchToolInDecisionLoop() {
        String promptText = "Dựa vào những gì tôi đã kể, tìm tài liệu phù hợp và lập kế hoạch học tuần này";
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), new AgentConfirmationGate(java.time.Clock.systemUTC()), guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var model = mock(OpenAiChatProvider.class);
        var actions = mock(StudyActions.class);
        when(actions.personalized(2L)).thenReturn(true);
        var policy = mock(AiProcessingPolicyService.class);
        when(policy.isOpenAiAllowed()).thenReturn(true);

        var planner = new DynamicStudyPlanner(config, model, registry, guard, mapper,
                new SimpleMeterRegistry(), actions, policy, new AiCostPricingProperties());

        List<String> executedTools = new ArrayList<>();
        List<String> promptsSeen = new ArrayList<>();
        when(model.generateWithUsage(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            promptsSeen.add(invocation.getArgument(1));
            // Simulate model attempting to call search_internet despite USER role
            return new OpenAiChatProvider.PromptResult(
                    "{\"action\":\"search_internet\",\"args\":{\"query\":\"Java tutorial\"}}",
                    "gpt-4o-mini", 80, 20);
        });

        AgentOutcome outcome = planner.run(2L, Set.of(RoleName.USER), false, "sid-user", promptText,
                "study_user", System.nanoTime() + 10_000_000_000L, StreamListener.noop(), step -> {
                    executedTools.add(step.toolId());
                    if (AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE.equals(step.toolId())) {
                        return ToolResult.success(step.toolId(),
                                Map.of("careerGoal", "Java Backend", "hoursPerWeek", 6, "level", "BEGINNER"),
                                "DATABASE", "mysql:mentor_learning_profiles", 1, false);
                    }
                    return ToolResult.error(step.toolId(), ToolStatus.DENIED, "DENIED", "Denied", 1);
                });

        assertEquals("INVALID", outcome.code());
        assertFalse(promptsSeen.get(0).contains("search_internet"), "search_internet must not be exposed to USER");
        assertFalse(executedTools.contains(AgentDeterministicTools.TOOL_SEARCH_INTERNET), "USER must never execute search_internet");
    }

    @Test
    void confirmationGatedCreateCollectionBlocksSilentWriteCrossUserAndReplay() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var docRepo = mock(DocumentRepository.class);
        var pubDoc = new Document();
        pubDoc.setId(10L);
        pubDoc.setTitle("Giáo trình Java Core");
        pubDoc.setStatus(DocumentStatus.PUBLISHED);
        var draftDoc = new Document();
        draftDoc.setId(11L);
        draftDoc.setTitle("Tài liệu nháp chưa duyệt");
        draftDoc.setStatus(DocumentStatus.DRAFT);
        when(docRepo.findById(10L)).thenReturn(Optional.of(pubDoc));
        when(docRepo.findById(11L)).thenReturn(Optional.of(draftDoc));

        var userRepo = mock(UserRepository.class);
        var actor = mock(User.class);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.getDeletedAt()).thenReturn(null);
        when(userRepo.findById(1L)).thenReturn(Optional.of(actor));

        var library = mock(LibraryService.class);
        var created = new DocumentCollection();
        created.setId(77L);
        created.setName("Java Tuần 1");
        when(library.createCollection(eq(actor), eq("Java Tuần 1"), anyString())).thenReturn(created);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                null, docRepo, null, userRepo, null, null, null, library, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            List<DocumentCardDto> priorDocs = List.of(
                    new DocumentCardDto(10L, "Giáo trình Java Core", "", "", "", 4.9, 5L, 20L, 15L, "", "/view/10", ""),
                    new DocumentCardDto(11L, "Tài liệu nháp chưa duyệt", "", "", "", 0.0, 0L, 0L, 0L, "", "/view/11", "")
            );

            // Step 1: Preview pauses at WAITING_FOR_CONFIRMATION with zero DB writes
            AgentOutcome preview = orchestrator.execute(
                    1L, Set.of(RoleName.USER), false, "sid-col", "req-1", null,
                    "Tạo bộ sưu tập \"Java Tuần 1\" từ các tài liệu vừa tìm", null, priorDocs, StreamListener.noop());
            assertEquals(AgentState.WAITING_FOR_CONFIRMATION, preview.finalState());
            assertNotNull(preview.confirmationRequest());
            String token = String.valueOf(preview.confirmationRequest().get("confirmationToken"));
            assertTrue(token.startsWith("agcfm_"));
            assertTrue(preview.answerMarkdown().contains("Xác nhận " + token));
            verify(library, never()).createCollection(any(), any(), any());

            // Step 2: Cross-user confirmation attempt is BLOCKED
            AgentOutcome crossUser = orchestrator.execute(
                    99L, Set.of(RoleName.USER), false, "sid-col", "req-2", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.BLOCKED, crossUser.finalState());
            verify(library, never()).createCollection(any(), any(), any());

            // Step 3: Owner confirms inline -> creates collection & adds ONLY published doc 10 (skips pending doc 11)
            AgentOutcome confirmed = orchestrator.execute(
                    1L, Set.of(RoleName.USER), false, "sid-col", "req-3", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, confirmed.finalState());
            assertTrue(confirmed.answerMarkdown().contains("Java Tuần 1"));
            verify(library, times(1)).createCollection(eq(actor), eq("Java Tuần 1"), anyString());
            verify(library, times(1)).addToCollection(77L, 10L, 1L);
            verify(library, never()).addToCollection(77L, 11L, 1L);

            // Step 4: Replay is rejected
            AgentOutcome replay = orchestrator.execute(
                    1L, Set.of(RoleName.USER), false, "sid-col", "req-4", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.BLOCKED, replay.finalState());
            verify(library, times(1)).createCollection(eq(actor), eq("Java Tuần 1"), anyString());
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void confirmationGatedUpdateLearningPlanSupportsPreviewConfirmAndCancel() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var profiles = mock(LearningProfileService.class);
        var current = new UserLearningProfileEntity(5L);
        current.setCareerGoal("Backend cơ bản");
        current.setHoursPerWeek(6);
        when(profiles.getOrCreateProfile(5L)).thenReturn(current);

        var updated = new UserLearningProfileEntity(5L);
        updated.setCareerGoal("Java Backend Developer");
        updated.setHoursPerWeek(12);
        updated.setMemoryVersion(2L);
        when(profiles.updateProfile(eq(5L), any(MentorDtos.UpdateProfileRequest.class))).thenReturn(updated);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                null, null, null, null, null, null, profiles, null, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            // 1. Preview pauses with before -> after diff, zero mutation
            AgentOutcome preview = orchestrator.execute(
                    5L, Set.of(RoleName.USER), false, "sid-plan", "req-p1", null,
                    "Cập nhật kế hoạch học: mục tiêu \"Java Backend Developer\", 12 giờ/tuần",
                    null, List.of(), StreamListener.noop());
            assertEquals(AgentState.WAITING_FOR_CONFIRMATION, preview.finalState());
            String token = String.valueOf(preview.confirmationRequest().get("confirmationToken"));
            assertTrue(preview.answerMarkdown().contains("Java Backend Developer"));
            assertTrue(preview.answerMarkdown().contains("12 giờ/tuần"));
            verify(profiles, never()).updateProfile(anyLong(), any());

            // 2. Owner confirms -> updates profile exactly once
            AgentOutcome confirmed = orchestrator.execute(
                    5L, Set.of(RoleName.USER), false, "sid-plan", "req-p2", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, confirmed.finalState());
            verify(profiles, times(1)).updateProfile(eq(5L), argThat(r ->
                    "Java Backend Developer".equals(r.careerGoal()) && Integer.valueOf(12).equals(r.hoursPerWeek())));

            // 3. Cancel flow leaves profile untouched
            AgentOutcome preview2 = orchestrator.execute(
                    5L, Set.of(RoleName.USER), false, "sid-plan", "req-p3", null,
                    "Đổi thời gian học lên 15 giờ/tuần", null, List.of(), StreamListener.noop());
            String token2 = String.valueOf(preview2.confirmationRequest().get("confirmationToken"));
            AgentOutcome cancelled = orchestrator.execute(
                    5L, Set.of(RoleName.USER), false, "sid-plan", "req-p4", null,
                    "Hủy " + token2, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.CANCELLED, cancelled.finalState());
            verify(profiles, times(1)).updateProfile(anyLong(), any());
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void generalizedAgentRoutingSupportsDeepResearchWithoutHijackingWriteCommands() {
        var planner = new AgentTaskPlanner(new AgentPermissionGuard(), new AssistantProperties());
        assertTrue(planner.studyRequest(
                "Tìm tài liệu Spring Security và JWT, so sánh nội dung và đề xuất bài tập", null));
        assertFalse(planner.studyRequest(
                "Tạo bộ sưu tập \"Java Tuần 1\" từ các tài liệu vừa tìm", null));
        assertFalse(planner.studyRequest(
                "Cập nhật kế hoạch học: mục tiêu \"Java Backend\", 10 giờ/tuần", null));
        assertFalse(planner.studyRequest(
                "Tìm 3 tài liệu Java rồi lưu vào yêu thích", null));
    }

    @Test
    void multiStepSearchThenCreateCollectionChainsRealDocumentsBeforeConfirmation() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var catalog = mock(CatalogSearchService.class);
        var card1 = new DocumentCardDto(21L, "Spring Boot Thực Chiến", "", "", "", 4.9, 12L, 300L, 120L, "", "/view/21", "");
        var card2 = new DocumentCardDto(22L, "Spring Security & JWT", "", "", "", 4.8, 9L, 210L, 95L, "", "/view/22", "");
        when(catalog.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "Spring Boot", "MOST_DOWNLOADED", "DATABASE", List.of(card1, card2), 2));

        var docRepo = mock(DocumentRepository.class);
        var d21 = new Document();
        d21.setId(21L);
        d21.setTitle("Spring Boot Thực Chiến");
        d21.setStatus(DocumentStatus.PUBLISHED);
        var d22 = new Document();
        d22.setId(22L);
        d22.setTitle("Spring Security & JWT");
        d22.setStatus(DocumentStatus.PUBLISHED);
        when(docRepo.findById(21L)).thenReturn(Optional.of(d21));
        when(docRepo.findById(22L)).thenReturn(Optional.of(d22));

        var userRepo = mock(UserRepository.class);
        var actor = mock(User.class);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.getDeletedAt()).thenReturn(null);
        when(userRepo.findById(7L)).thenReturn(Optional.of(actor));

        var library = mock(LibraryService.class);
        var created = new DocumentCollection();
        created.setId(88L);
        created.setName("Spring Boot Top 3");
        when(library.createCollection(eq(actor), eq("Spring Boot Top 3"), anyString())).thenReturn(created);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                catalog, docRepo, null, userRepo, null, null, null, library, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            // Single prompt chains step_search -> step_create_collection and pauses for confirmation
            AgentOutcome preview = orchestrator.execute(
                    7L, Set.of(RoleName.USER), false, "sid-chain", "req-c1", null,
                    "Tìm 3 tài liệu Spring Boot tải nhiều nhất rồi tạo bộ sưu tập \"Spring Boot Top 3\"",
                    null, List.of(), StreamListener.noop());
            assertEquals(AgentState.WAITING_FOR_CONFIRMATION, preview.finalState());
            assertEquals(2, preview.toolCallsExecuted());
            assertTrue(preview.answerMarkdown().contains("Spring Boot Thực Chiến"));
            assertTrue(preview.answerMarkdown().contains("Spring Security & JWT"));
            String token = String.valueOf(preview.confirmationRequest().get("confirmationToken"));
            verify(library, never()).createCollection(any(), any(), any());

            // Confirming creates collection with both chained documents
            AgentOutcome confirmed = orchestrator.execute(
                    7L, Set.of(RoleName.USER), false, "sid-chain", "req-c2", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, confirmed.finalState());
            verify(library, times(1)).createCollection(eq(actor), eq("Spring Boot Top 3"), anyString());
            verify(library, times(1)).addToCollection(88L, 21L, 7L);
            verify(library, times(1)).addToCollection(88L, 22L, 7L);
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void confirmationGatedBookmarkDocumentsIsIdempotentAndRequiresConsent() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var catalog = mock(CatalogSearchService.class);
        var card1 = new DocumentCardDto(31L, "Java Core", "", "", "", 4.7, 5L, 50L, 25L, "", "/view/31", "");
        var card2 = new DocumentCardDto(32L, "SQL Cơ Bản", "", "", "", 4.6, 4L, 40L, 20L, "", "/view/32", "");
        when(catalog.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "Java", "SEARCH", "DATABASE", List.of(card1, card2), 2));

        var docRepo = mock(DocumentRepository.class);
        var d31 = new Document();
        d31.setId(31L);
        d31.setTitle("Java Core");
        d31.setStatus(DocumentStatus.PUBLISHED);
        var d32 = new Document();
        d32.setId(32L);
        d32.setTitle("SQL Cơ Bản");
        d32.setStatus(DocumentStatus.PUBLISHED);
        when(docRepo.findById(31L)).thenReturn(Optional.of(d31));
        when(docRepo.findById(32L)).thenReturn(Optional.of(d32));

        var userRepo = mock(UserRepository.class);
        var actor = mock(User.class);
        when(actor.isEnabled()).thenReturn(true);
        when(actor.getDeletedAt()).thenReturn(null);
        when(userRepo.findById(9L)).thenReturn(Optional.of(actor));

        var library = mock(LibraryService.class);
        when(library.isBookmarked(9L, 31L)).thenReturn(false);
        when(library.isBookmarked(9L, 32L)).thenReturn(true); // Already bookmarked -> must NOT toggle off!
        when(library.toggleBookmark(actor, 31L)).thenReturn(true);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                catalog, docRepo, null, userRepo, null, null, null, library, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            AgentOutcome preview = orchestrator.execute(
                    9L, Set.of(RoleName.USER), false, "sid-bm", "req-b1", null,
                    "Tìm 2 tài liệu Java rồi lưu vào yêu thích", null, List.of(), StreamListener.noop());
            assertEquals(AgentState.WAITING_FOR_CONFIRMATION, preview.finalState());
            String token = String.valueOf(preview.confirmationRequest().get("confirmationToken"));
            verify(library, never()).toggleBookmark(any(), anyLong());

            AgentOutcome confirmed = orchestrator.execute(
                    9L, Set.of(RoleName.USER), false, "sid-bm", "req-b2", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, confirmed.finalState());
            assertTrue(confirmed.answerMarkdown().contains("**1**"));
            verify(library, times(1)).toggleBookmark(actor, 31L);
            verify(library, never()).toggleBookmark(actor, 32L);
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void plansSevenMonthJavaBackendRoadmapWithExplicitOnlineSupplementAndResilientParsing() {
        String promptText = "Tìm giáo trình Java Backend cho người mới, bổ sung nguồn online và lập lộ trình 7 tháng.";
        var config = new AssistantProperties();
        config.setMaxOpenAiCallsPerWorkflow(6);
        config.setAgentMaxToolCalls(8);
        config.setAgentMaxPlanningIterations(5);
        var guard = new AgentPermissionGuard();
        var taskPlanner = new AgentTaskPlanner(guard, config);
        assertTrue(taskPlanner.studyRequest(promptText, null));
        assertEquals(7, AgentTaskPlanner.studyMonths(promptText));

        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), new AgentConfirmationGate(java.time.Clock.systemUTC()), guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var model = mock(OpenAiChatProvider.class);
        var actions = mock(StudyActions.class);
        when(actions.personalized(1L)).thenReturn(true);
        var policy = mock(AiProcessingPolicyService.class);
        when(policy.isOpenAiAllowed()).thenReturn(true);

        var planner = new DynamicStudyPlanner(config, model, registry, guard, mapper,
                new SimpleMeterRegistry(), actions, policy, new AiCostPricingProperties());

        List<String> executedTools = new ArrayList<>();
        List<String> modelPrompts = new ArrayList<>();
        when(model.generateWithUsage(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            String ctxJson = invocation.getArgument(1);
            modelPrompts.add(ctxJson);
            String reply;
            if (!ctxJson.contains("Giáo trình Java Core")) {
                // Model passes extra optional schema key sortBy and wraps JSON in prose + markdown fence
                reply = "Bước 1 tìm giáo trình:\n```json\n{\"thought\":\"search java\",\"action\":\"search_and_read\",\"args\":{\"keyword\":\"Java\",\"sortBy\":\"relevance\",\"limit\":5}}\n```";
            } else if (!ctxJson.contains("https://dev.java/learn/")) {
                // Even with 2 internal docs, explicit onlineRequested=true allows search_internet
                reply = "{\"action\":\"search_internet\",\"args\":{\"query\":\"Java Backend Spring Boot roadmap\",\"limit\":5}}";
            } else {
                // Online lesson omits "id" (null/missing) and covers months 1..7 cleanly
                reply = """
                        {"action":"finish","lessons":[
                          {"id":1,"endMonth":2,"comparison":"Nền tảng cú pháp Java và OOP từ kho EduRepo","exercise":"Viết chương trình quản lý sinh viên bằng Java Console"},
                          {"id":2,"endMonth":4,"comparison":"Học thiết kế cơ sở dữ liệu quan hệ và câu lệnh SQL","exercise":"Thiết kế CSDL thư viện và viết 15 câu truy vấn JOIN"},
                          {"url":"https://dev.java/learn/","endMonth":5,"comparison":"Bổ sung tính năng Java hiện đại trực tuyến","exercise":"Áp dụng Stream API và Optional xử lý danh sách giao dịch"},
                          {"id":0,"url":"https://spring.io/guides","endMonth":7,"comparison":"Thực hành Spring Boot REST API và bảo mật ứng dụng","exercise":"Xây dựng REST API có phân quyền JWT, kiểm thử bằng JUnit và triển khai qua Docker"}
                        ]}
                        """;
            }
            return new OpenAiChatProvider.PromptResult(reply, "gpt-4o-mini", 240, 120);
        });

        AgentOutcome outcome = planner.run(
                1L, Set.of(RoleName.ADMIN), true, "sid-7m", promptText, "study_7m",
                System.nanoTime() + 15_000_000_000L, StreamListener.noop(),
                step -> {
                    executedTools.add(step.toolId());
                    return switch (step.toolId()) {
                        case AgentDeterministicTools.TOOL_GET_LEARNING_PROFILE -> ToolResult.success(
                                step.toolId(),
                                Map.of("careerGoal", "Java Backend Developer", "level", "BEGINNER", "hoursPerWeek", 18),
                                "DB", "profile", 1, false);
                        case AgentDeterministicTools.TOOL_SEARCH_DOCUMENTS -> ToolResult.success(
                                step.toolId(),
                                Map.of("cards", List.of(
                                        new DocumentCardDto(1L, "Giáo trình Java Core & OOP", "", "", "", 4.8, 120L, 40L, 12L, "", "/view/1", ""),
                                        new DocumentCardDto(2L, "SQL và Cơ sở dữ liệu MySQL cho Backend", "", "", "", 4.7, 95L, 30L, 9L, "", "/view/2", "")
                                )),
                                "DB", "catalog", 2, false);
                        case AgentDeterministicTools.TOOL_RETRIEVE_DOCUMENT_CHUNKS -> ToolResult.success(
                                step.toolId(),
                                Map.of("chunks", List.of(
                                        Map.of("documentId", 1L, "indexId", "idx1", "page", 12,
                                                "content", "Giáo trình Java Core hướng dẫn biến, vòng lặp, OOP, Collections và Exception cho người mới."),
                                        Map.of("documentId", 2L, "indexId", "idx2", "page", 24,
                                                "content", "SQL và MySQL hướng dẫn SELECT, JOIN, Index, Transaction và kết nối JDBC cho ứng dụng backend.")
                                )),
                                "RAG", "hybrid", 3, false);
                        case AgentDeterministicTools.TOOL_SEARCH_INTERNET -> ToolResult.success(
                                step.toolId(),
                                Map.of("summary", "Official Java and Spring Boot guides for backend beginners.",
                                        "sources", List.of(
                                                Map.of("title", "Dev.java – Learn Java", "url", "https://dev.java/learn/", "resourceType", "COURSE"),
                                                Map.of("title", "Spring Guides – Building REST services", "url", "https://spring.io/guides", "resourceType", "DOC")
                                        )),
                                "WEB_SEARCH", "admin:web-research", 15, false);
                        default -> ToolResult.error(step.toolId(), ToolStatus.ERROR, "UNEXPECTED", "Unexpected", 1);
                    };
                }
        );

        assertEquals("STUDY_COMPLETE", outcome.code());
        assertEquals(AgentState.COMPLETED, outcome.finalState());
        assertTrue(modelPrompts.get(0).contains("\"onlineRequested\":true"),
                "Explicit online request must set onlineRequested=true in planner context");
        assertTrue(executedTools.contains(AgentDeterministicTools.TOOL_SEARCH_INTERNET));
        assertTrue(outcome.answerMarkdown().contains("Tháng 1–2"));
        assertTrue(outcome.answerMarkdown().contains("Tháng 3–4"));
        assertTrue(outcome.answerMarkdown().contains("Tháng 5"));
        assertTrue(outcome.answerMarkdown().contains("Tháng 6–7"));
        assertTrue(outcome.answerMarkdown().contains("https://dev.java/learn/"));
        assertTrue(outcome.answerMarkdown().contains("https://spring.io/guides"));
        assertEquals(2, outcome.documents().size());
    }

    @Test
    void verifierRejectsAdvancedManualInMonthOneForBeginner() {
        var verifier = new AgentTaskCompletionVerifier();
        var sec = new DynamicStudyPlanner.Evidence(new StudyActions.Source(16L, "idx16"), "Spring Security Reference",
                "Spring Security authentication and authorization architecture for enterprise Java applications.", 1);
        var javaDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(331L, "idx331"), "Think Java 2nd Edition",
                "Introduction to Java programming, variables, loops, methods, and OOP for beginners.", 1);
        var sqlDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(335L, "idx335"), "SQL Notes for Professionals",
                "SQL SELECT, JOIN, indexes, transactions, and relational database design.", 1);
        var springDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(88L, "idx88"), "Spring Boot 3 & Java 21 Enterprise",
                "Spring Boot REST API, Spring Data JPA, testing with JUnit, and Docker deployment.", 1);
        var web = new DynamicStudyPlanner.WebEvidence("Spring Guides", "https://spring.io/guides",
                "Official Spring Boot guides for building RESTful web services and testing.");

        var req = new AgentTaskCompletionVerifier.VerificationRequest(
                "Tìm giáo trình Java Backend cho người mới, bổ sung nguồn online và lập lộ trình 7 tháng.",
                "Java Backend cho người mới",
                7, false, false, true, 18,
                Map.of(16L, sec, 331L, javaDoc, 335L, sqlDoc, 88L, springDoc),
                Map.of(web.url(), web),
                List.of(
                        new DynamicStudyPlanner.Lesson(16L, null, "Học bảo mật Spring Security ngay từ tháng nhập môn", "Cấu hình bộ lọc bảo mật JWT", 2, null),
                        new DynamicStudyPlanner.Lesson(331L, null, "Học cú pháp Java cơ bản và OOP", "Viết chương trình quản lý sinh viên console", 4, null),
                        new DynamicStudyPlanner.Lesson(335L, null, "Học SQL và thiết kế cơ sở dữ liệu", "Viết 15 câu lệnh JOIN và chuẩn hóa bảng", 5, null),
                        new DynamicStudyPlanner.Lesson(0L, web.url(), "Xây dựng Spring Boot REST API, kiểm thử JUnit và triển khai Docker", "Tạo REST API CRUD có unit test và Dockerfile", 7, null)
                )
        );
        var report = verifier.verify(req, s -> s, s -> s, s -> s, src -> {});
        assertFalse(report.passed());
        assertTrue(report.missingChecks().contains("ADVANCED_SOURCE_IN_INTRO_MONTH"),
                "Beginner Month 1 must reject Spring Security Reference: " + report.missingChecks());
        assertTrue(report.missingChecks().contains("INVALID_LEARNING_ORDER"),
                "Spring Security before Java OOP must fail learning order: " + report.missingChecks());
    }

    @Test
    void verifierRejectsReversedLearningOrderForJavaBackendRoadmap() {
        var verifier = new AgentTaskCompletionVerifier();
        var javaDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(331L, "idx331"), "Think Java 2nd Edition",
                "Introduction to Java programming, OOP, classes, objects, and collections.", 1);
        var sqlDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(335L, "idx335"), "SQL Notes for Professionals",
                "SQL SELECT, JOIN, indexes, and relational databases.", 1);
        var springDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(88L, "idx88"), "Spring Boot 3 & Java 21 Enterprise",
                "Spring Boot REST API, Spring Data JPA, JUnit testing, and Docker deployment.", 1);

        var req = new AgentTaskCompletionVerifier.VerificationRequest(
                "Lập lộ trình Java Backend 7 tháng cho người mới",
                "Java Backend cho người mới",
                7, false, false, false, 15,
                Map.of(331L, javaDoc, 335L, sqlDoc, 88L, springDoc),
                Map.of(),
                List.of(
                        new DynamicStudyPlanner.Lesson(335L, null, "Bắt đầu tháng 1 bằng SQL và thiết kế CSDL", "Tạo bảng và viết truy vấn JOIN", 2, null),
                        new DynamicStudyPlanner.Lesson(88L, null, "Xây dựng Spring Boot REST API, kiểm thử và triển khai Docker", "Tạo REST API CRUD", 5, null),
                        new DynamicStudyPlanner.Lesson(331L, null, "Quay lại học Java cơ bản và lập trình hướng đối tượng OOP", "Viết bài tập lớp và đối tượng Java", 7, null)
                )
        );
        var report = verifier.verify(req, s -> s, s -> s, s -> s, src -> {});
        assertFalse(report.passed());
        assertTrue(report.missingChecks().contains("INVALID_LEARNING_ORDER"),
                "SQL/Spring Boot before Java OOP must fail learning order: " + report.missingChecks());
    }

    @Test
    void verifierRejectsOffTopicSourceMismatchAndPlannerFiltersMismatchedLanguage() {
        assertTrue(DynamicStudyPlanner.isMismatchedLanguageDocument("Java Backend cho người mới", "Eloquent JavaScript 3rd Edition"));
        assertTrue(DynamicStudyPlanner.isMismatchedLanguageDocument("Java Backend cho người mới", "Laravel Framework Documentation"));
        assertFalse(DynamicStudyPlanner.isMismatchedLanguageDocument("Java Backend cho người mới", "Think Java 2nd Edition"));

        var verifier = new AgentTaskCompletionVerifier();
        var jsDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(18L, "idx18"), "Eloquent JavaScript",
                "A modern introduction to JavaScript programming, DOM, and Node.js.", 1);
        var javaDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(331L, "idx331"), "Think Java 2nd Edition",
                "Introduction to Java programming and OOP.", 1);
        var req = new AgentTaskCompletionVerifier.VerificationRequest(
                "Lập lộ trình Java Backend 3 tháng cho người mới",
                "Java Backend cho người mới",
                3, false, false, false, 12,
                Map.of(18L, jsDoc, 331L, javaDoc),
                Map.of(),
                List.of(
                        new DynamicStudyPlanner.Lesson(331L, null, "Học Java cơ bản và OOP", "Viết bài tập quản lý sinh viên Java", 1, null),
                        new DynamicStudyPlanner.Lesson(18L, null, "Học thiết kế cơ sở dữ liệu SQL và Spring Boot REST API", "Tạo API CRUD với MySQL và Spring Boot", 3, null)
                )
        );
        var report = verifier.verify(req, s -> s, s -> s, s -> s, src -> {});
        assertFalse(report.passed());
        assertTrue(report.missingChecks().contains("SOURCE_TOPIC_MISMATCH"),
                "Eloquent JavaScript attached to SQL/Spring Boot step must fail SOURCE_TOPIC_MISMATCH: " + report.missingChecks());
    }

    @Test
    void verifierRejectsTestingPlacedBeforeSpringBootInJavaBackendRoadmap() {
        var verifier = new AgentTaskCompletionVerifier();
        var javaDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(330L, "idx330"),
                "Introduction to Programming Using Java (9th Ed.)",
                "Java syntax, variables, loops, OOP classes and objects for beginners.", 1);
        var sqlDoc = new DynamicStudyPlanner.Evidence(new StudyActions.Source(335L, "idx335"),
                "SQL Notes for Professionals",
                "SQL SELECT, JOIN, indexes, transactions, and JDBC.", 1);
        var junitWeb = new DynamicStudyPlanner.WebEvidence("Overview :: JUnit User Guide",
                "https://docs.junit.org/6.1.3/overview.html",
                "Official JUnit guide for writing automated Java unit tests.");
        var springWeb = new DynamicStudyPlanner.WebEvidence("Spring Boot :: Spring Boot",
                "https://docs.spring.io/spring-boot/index.html",
                "Official Spring Boot documentation for RESTful APIs and deployment.");

        var req = new AgentTaskCompletionVerifier.VerificationRequest(
                "Tìm giáo trình Java Backend cho người mới, bổ sung nguồn online và lập lộ trình 7 tháng.",
                "Java Backend cho người mới",
                7, false, false, true, 12,
                Map.of(330L, javaDoc, 335L, sqlDoc),
                Map.of(junitWeb.url(), junitWeb, springWeb.url(), springWeb),
                List.of(
                        new DynamicStudyPlanner.Lesson(330L, null, "Học Java cơ bản và lập trình hướng đối tượng OOP", "Viết ứng dụng console Java", 2, null),
                        new DynamicStudyPlanner.Lesson(335L, null, "Học SQL và thiết kế cơ sở dữ liệu quan hệ", "Viết 15 truy vấn JOIN", 4, null),
                        new DynamicStudyPlanner.Lesson(0L, junitWeb.url(), "Viết kiểm thử tự động JUnit cho ứng dụng Java", "Viết 10 unit test với JUnit", 5, null),
                        new DynamicStudyPlanner.Lesson(0L, springWeb.url(), "Xây dựng HTTP REST API bằng Spring Boot và triển khai Docker", "Tạo REST API CRUD bằng Spring Boot", 7, null)
                )
        );
        var report = verifier.verify(req, s -> s, s -> s, s -> s, src -> {});
        assertFalse(report.passed());
        assertTrue(report.missingChecks().contains("INVALID_LEARNING_ORDER"),
                "Testing placed before Spring Boot must fail INVALID_LEARNING_ORDER: " + report.missingChecks());
    }

    @Test
    void beginnerComparisonRankerDemotesAdvancedSecurityAndJavaScriptBooks() {
        var planner = new AgentTaskPlanner(new AgentPermissionGuard(), new AssistantProperties());
        var planned = planner.plan(
                "Chọn 3 tài liệu Java trong kho EduRepo, so sánh bằng bảng, nêu ưu nhược điểm và đề xuất tài liệu học trước.",
                false, null, List.of());
        assertNotNull(planned.plan());
        var searchStep = planned.plan().steps().getFirst();
        assertEquals("Java", searchStep.input().get("keyword"));
        assertEquals("beginner", searchStep.input().get("level"));

        List<DocumentCardDto> catalog = List.of(
                new DocumentCardDto(16L, "Tài liệu hướng dẫn và tham khảo chính thức Spring Security (Spring Security Reference)", "Tài liệu chính thức về framework bảo mật Spring Security", "", "", 4.9, 10L, 100L, 50L, "", "/view/16", ""),
                new DocumentCardDto(18L, "Eloquent JavaScript 3rd Edition", "A modern introduction to JavaScript programming", "", "", 4.8, 12L, 120L, 60L, "", "/view/18", ""),
                new DocumentCardDto(331L, "Giáo trình Tư duy Lập trình Java (Think Java 2nd Edition)", "Giáo trình nhập môn phát triển phần mềm bằng Java theo hướng tư duy thuật toán và OOP", "", "", 4.9, 15L, 200L, 90L, "", "/view/331", ""),
                new DocumentCardDto(330L, "Khóa học Java Developer Toàn diện: Introduction to Programming Using Java (9th Ed.)", "Giáo trình nền tảng Java cơ bản cho người mới", "", "", 4.8, 11L, 180L, 80L, "", "/view/330", ""),
                new DocumentCardDto(164L, "Giáo trình Ngôn ngữ lập trình Java", "Giáo trình ngôn ngữ lập trình Java và lập trình hướng đối tượng", "", "", 4.7, 9L, 150L, 70L, "", "/view/164", "")
        );
        List<DocumentCardDto> ranked = AgentDeterministicTools.rankBeginnerCandidates("Java", catalog, 3);
        assertEquals(3, ranked.size());
        List<Long> ids = ranked.stream().map(DocumentCardDto::id).toList();
        assertFalse(ids.contains(16L), "Spring Security Reference must be demoted below introductory Java books: " + ids);
        assertFalse(ids.contains(18L), "Eloquent JavaScript must be excluded for Java queries: " + ids);
        assertTrue(ids.containsAll(List.of(331L, 330L, 164L)), "Expected 3 intro Java textbooks, got: " + ids);
    }

    @Test
    void practiceQuizWorkflowGroundsQuestionsInCatalogDocsAndEmitsQuizBlock() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var catalog = mock(CatalogSearchService.class);
        var card1 = new DocumentCardDto(331L, "Think Java 2nd Edition", "Giáo trình Java và OOP nhập môn", "", "", 4.9, 15L, 200L, 90L, "", "/view/331", "");
        var card2 = new DocumentCardDto(330L, "Introduction to Programming Using Java", "Java cơ bản cho người mới", "", "", 4.8, 12L, 180L, 80L, "", "/view/330", "");
        when(catalog.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "Java OOP", "SEARCH", "DATABASE", List.of(card1, card2), 2));

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                catalog, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            AgentOutcome out = orchestrator.execute(
                    5L, Set.of(RoleName.USER), false, "sid-quiz", "req-q1", null,
                    "Tạo bài kiểm tra 3 câu về Java OOP dựa trên tài liệu trong kho",
                    null, List.of(), StreamListener.noop());
            assertTrue(out.handled());
            assertEquals("PRACTICE_QUIZ_WORKFLOW", out.intent());
            assertTrue(out.answerMarkdown().contains("/view/331"));
            assertEquals(1, out.structuredBlocks().size());
            var block = out.structuredBlocks().getFirst();
            assertEquals("quiz", block.type());
            assertEquals("practice", block.payload().get("mode"));
            assertTrue(block.payload().get("questions") instanceof List<?> qs && qs.size() == 3);
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void confirmationGatedCreateStudyScheduleProtectsPreviewAndConfirmFlow() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var profiles = mock(LearningProfileService.class);
        var cur = new UserLearningProfileEntity(8L);
        cur.setCareerGoal("Java Backend");
        cur.setHoursPerWeek(6);
        when(profiles.getOrCreateProfile(8L)).thenReturn(cur);
        when(profiles.updateProfile(eq(8L), any())).thenReturn(cur);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                null, null, null, null, null, null, profiles, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            AgentOutcome preview = orchestrator.execute(
                    8L, Set.of(RoleName.USER), false, "sid-sched", "req-s1", null,
                    "Tạo lịch học tuần này cho mục tiêu \"Java Backend\" 10 giờ/tuần 5 ngày",
                    null, List.of(), StreamListener.noop());
            assertEquals(AgentState.WAITING_FOR_CONFIRMATION, preview.finalState());
            String token = String.valueOf(preview.confirmationRequest().get("confirmationToken"));
            assertTrue(preview.answerMarkdown().contains("Lịch học dự kiến"));
            verify(profiles, never()).updateProfile(anyLong(), any());

            // Cross-user denied
            AgentOutcome cross = orchestrator.execute(
                    99L, Set.of(RoleName.USER), false, "sid-sched", "req-s2", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.BLOCKED, cross.finalState());
            verify(profiles, never()).updateProfile(anyLong(), any());

            // Owner confirms -> updates profile once
            AgentOutcome ok = orchestrator.execute(
                    8L, Set.of(RoleName.USER), false, "sid-sched", "req-s3", null,
                    "Xác nhận " + token, null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, ok.finalState());
            assertTrue(ok.answerMarkdown().contains("Đã lưu **lịch học tuần**"));
            verify(profiles, times(1)).updateProfile(eq(8L), any());
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void multiDocumentSynthesisWorkflowProducesOrderedStudyGuideAndActions() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var catalog = mock(CatalogSearchService.class);
        var advancedDoc = new DocumentCardDto(402L, "Spring Security & Microservices Architecture",
                "Kiến trúc bảo mật và microservices nâng cao cho hệ thống doanh nghiệp.", "CNTT", "HTTT",
                4.8, 12L, 300L, 120L, "2026-01-01", "/view/402", "");
        var beginnerDoc = new DocumentCardDto(401L, "Think Java – Nhập môn lập trình Java cơ bản",
                "Giáo trình nhập môn tư duy lập trình, biến, vòng lặp và hướng đối tượng Java.", "CNTT", "KHMT",
                4.9, 25L, 500L, 210L, "2026-01-01", "/view/401", "");
        when(catalog.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "Java", "SEARCH", "DATABASE", List.of(advancedDoc, beginnerDoc), 2));

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                catalog, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            AgentOutcome out = orchestrator.execute(
                    12L, Set.of(RoleName.USER), false, "sid-syn", "req-syn1", null,
                    "Tổng hợp tài liệu và lập đề cương ôn thi về Java",
                    null, List.of(), StreamListener.noop());
            assertTrue(out.finalState() == AgentState.COMPLETED || out.finalState() == AgentState.PARTIALLY_COMPLETED);
            assertEquals("MULTI_DOC_SYNTHESIS_WORKFLOW", out.intent());
            assertTrue(out.answerMarkdown().contains("/view/401"));
            assertTrue(out.answerMarkdown().contains("/view/402"));
            assertTrue(out.answerMarkdown().indexOf("/view/401") < out.answerMarkdown().indexOf("/view/402"),
                    "Beginner foundation document must be ordered before advanced document");

            var guideBlock = out.structuredBlocks().stream()
                    .filter(b -> "study_guide".equals(b.type()))
                    .findFirst()
                    .orElseThrow();
            assertEquals("exam_guide", guideBlock.payload().get("mode"));
            assertEquals(2, guideBlock.payload().get("sourceCount"));
            assertTrue(out.structuredBlocks().stream().anyMatch(b -> "suggested_actions".equals(b.type())));
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void learningProgressReviewWorkflowReportsProfileAndSuggestedActions() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var profiles = mock(LearningProfileService.class);
        var cur = new UserLearningProfileEntity(15L);
        cur.setCareerGoal("Java Backend Developer");
        cur.setCurrentFocusTopic("Spring Boot");
        cur.setHoursPerWeek(8);
        when(profiles.getOrCreateProfile(15L)).thenReturn(cur);

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                null, null, null, null, null, null, profiles, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var registry = new AgentToolRegistry(guard, handlers);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), registry, guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);

        try {
            AgentOutcome out = orchestrator.execute(
                    15L, Set.of(RoleName.USER), false, "sid-prog", "req-prog1", null,
                    "Xem tiến độ học tập của tôi và tôi đang yếu phần nào",
                    null, List.of(), StreamListener.noop());
            assertTrue(out.finalState() == AgentState.COMPLETED || out.finalState() == AgentState.PARTIALLY_COMPLETED);
            assertEquals("LEARNING_PROGRESS_REVIEW", out.intent());
            assertTrue(out.answerMarkdown().contains("Java Backend Developer"));
            assertTrue(out.answerMarkdown().contains("8 giờ/tuần"));
            assertTrue(out.structuredBlocks().stream().anyMatch(b -> "suggested_actions".equals(b.type())));
            verify(profiles, times(1)).getOrCreateProfile(15L);
        } finally {
            orchestrator.shutdown();
        }
    }

    @Test
    void reviewLearningProgressHandlesNullRoadmapFieldsAndReportsDbOutage() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        // Case A: Roadmap LinkedHashMap contains explicit null values for title & estimatedWeeks -> no NPE
        var profiles = mock(LearningProfileService.class);
        var cur = new UserLearningProfileEntity(21L);
        cur.setCareerGoal("Java Backend");
        cur.setHoursPerWeek(10);
        when(profiles.getOrCreateProfile(21L)).thenReturn(cur);

        var roadmapService = mock(com.hieu.edurepo.assistant.mentor.LearningRoadmapService.class);
        Map<String, Object> roadmapWithNulls = new LinkedHashMap<>();
        roadmapWithNulls.put("title", null);
        roadmapWithNulls.put("estimatedWeeks", null);
        roadmapWithNulls.put("progressPercent", 40);
        when(roadmapService.getActiveRoadmapDetail(21L)).thenReturn(Optional.of(roadmapWithNulls));

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                null, null, null, null, null, null, profiles, () -> roadmapService, null, null,
                () -> null, null, new LocalCalculationEngine(), gate, guard, mapper, null);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), new AgentToolRegistry(guard, handlers), guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);
        try {
            AgentOutcome out = orchestrator.execute(
                    21L, Set.of(RoleName.USER), false, "sid-nullsafe", "req-ns1", null,
                    "Xem tiến độ học tập của tôi", null, List.of(), StreamListener.noop());
            assertEquals(AgentState.COMPLETED, out.finalState());
            var progressBlock = out.structuredBlocks().stream()
                    .filter(b -> "progress".equals(b.type()))
                    .findFirst()
                    .orElseThrow();
            assertEquals("Lộ trình đang học", progressBlock.payload().get("roadmapTitle"));
            assertEquals(0, progressBlock.payload().get("estimatedWeeks"));
        } finally {
            orchestrator.shutdown();
        }

        // Case B: All DB sources throw -> must fail with DATABASE_UNAVAILABLE instead of fake empty success
        var failingProfiles = mock(LearningProfileService.class);
        when(failingProfiles.getOrCreateProfile(22L)).thenThrow(new RuntimeException("MySQL connection lost"));
        var failingRoadmap = mock(com.hieu.edurepo.assistant.mentor.LearningRoadmapService.class);
        when(failingRoadmap.getActiveRoadmapDetail(22L)).thenThrow(new RuntimeException("MySQL connection lost"));

        var failHandlers = AgentDeterministicTools.createDefaultHandlers(
                null, null, null, null, null, null, failingProfiles, () -> failingRoadmap, null, null,
                () -> null, null, new LocalCalculationEngine(), gate, guard, mapper, null);
        var failOrchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), new AgentToolRegistry(guard, failHandlers), guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);
        try {
            AgentOutcome out = failOrchestrator.execute(
                    22L, Set.of(RoleName.USER), false, "sid-dbdown", "req-db1", null,
                    "Xem tiến độ học tập của tôi", null, List.of(), StreamListener.noop());
            assertEquals(AgentState.FAILED, out.finalState());
        } finally {
            failOrchestrator.shutdown();
        }
    }

    @Test
    void multiDocumentSynthesisRanksMultilineSummariesAndResistsLongInputReDoS() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var gate = new AgentConfirmationGate(java.time.Clock.systemUTC());
        var mapper = JsonMapper.builder().build();

        var catalog = mock(CatalogSearchService.class);
        var advancedDoc = new DocumentCardDto(502L, "Hệ thống phân tán",
                "Dòng 1\nKiến trúc Microservices nâng cao và Spring Security\nDòng 3", "CNTT", "HTTT",
                4.7, 9L, 200L, 90L, "2026-01-01", "/view/502", "");
        var beginnerDoc = new DocumentCardDto(501L, "Lập trình Java",
                "Chương 1\nGiáo trình nhập môn tư duy lập trình cơ bản cho người mới\nChương 2", "CNTT", "KHMT",
                4.9, 18L, 420L, 180L, "2026-01-01", "/view/501", "");
        when(catalog.search(any(DocumentSearchRequest.class), anyString(), any()))
                .thenReturn(new DocumentSearchResponse(true, "Java", "SEARCH", "DATABASE", List.of(advancedDoc, beginnerDoc), 2));

        var handlers = AgentDeterministicTools.createDefaultHandlers(
                catalog, null, null, null, null, null, null, null,
                new LocalCalculationEngine(), gate, guard, mapper, null);
        var orchestrator = new BoundedAgentOrchestrator(
                new AgentTaskPlanner(guard, config), new AgentToolRegistry(guard, handlers), guard,
                new AgentArgumentValidator(), new AgentToolResultCache(), gate, config, null);
        try {
            String adversarialPrompt = "Hãy   tổng hợp   tài liệu   và lập đề cương ôn tập   ".repeat(6) + "về Java";
            long startMs = System.currentTimeMillis();
            AgentOutcome out = orchestrator.execute(
                    25L, Set.of(RoleName.USER), false, "sid-ml", "req-ml1", null,
                    adversarialPrompt, null, List.of(), StreamListener.noop());
            long elapsed = System.currentTimeMillis() - startMs;
            assertTrue(elapsed < 3_000L, "Topic extraction must not exhibit ReDoS, took " + elapsed + "ms");
            assertTrue(out.finalState() == AgentState.COMPLETED || out.finalState() == AgentState.PARTIALLY_COMPLETED);
            assertTrue(out.answerMarkdown().indexOf("/view/501") < out.answerMarkdown().indexOf("/view/502"),
                    "Multiline beginner summary must still sort before multiline advanced summary");
        } finally {
            orchestrator.shutdown();
        }
    }
}
