package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.memory.SessionTaskStateEntity;
import com.hieu.edurepo.assistant.memory.SessionTaskStateService;
import com.hieu.edurepo.assistant.mentor.InterestDetectionService;
import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import com.hieu.edurepo.assistant.provider.*;
import com.hieu.edurepo.assistant.service.AdminWebResearchService.StreamListener;
import com.hieu.edurepo.enums.RoleName;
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
        AgentOutcome outcome = planner.run(1L, Set.of(RoleName.ADMIN), true, "sid-5step", promptText,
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
        assertTrue(modelPrompts.get(0).contains("\"effectiveGoal\":\"Java Backend Developer\""));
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
}
