package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.provider.*;
import com.hieu.edurepo.assistant.service.AdminWebResearchService.StreamListener;
import com.hieu.edurepo.enums.RoleName;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DynamicStudyPlannerTest {
    @Test void missingUsageOrPricingIsUnknownInsteadOfZeroCost() {
        var config = new AssistantProperties();
        var guard = new AgentPermissionGuard();
        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null,null,null,null,null,null,null,null,
                new LocalCalculationEngine(),new AgentConfirmationGate(),guard,mapper,null);
        var provider = mock(OpenAiChatProvider.class);
        when(provider.generateWithUsage(anyString(),anyString(),anyInt())).thenReturn(
                new OpenAiChatProvider.PromptResult("{\"action\":\"clarify\"}","QA_VERIFY_unpriced",-1,-1));
        var policy = mock(AiProcessingPolicyService.class); when(policy.isOpenAiAllowed()).thenReturn(true);
        var meters = new SimpleMeterRegistry();
        var planner = new DynamicStudyPlanner(config,provider,new AgentToolRegistry(guard,handlers),guard,mapper,meters,
                mock(StudyActions.class),policy,new AiCostPricingProperties());
        planner.run(7,Set.of(RoleName.USER),false,"QA_VERIFY_session","Tìm tài liệu Java cho người mới và lập lộ trình",
                "QA_VERIFY_task",System.nanoTime()+10_000_000_000L,StreamListener.noop(),step ->
                        ToolResult.error(step.toolId(),ToolStatus.ERROR,"QA_VERIFY_NO_DATA","QA_VERIFY",0));
        assertEquals(1.0,meters.find("edurepo.study.task.cost.unknown").counters().stream().mapToDouble(c -> c.count()).sum());
        assertNull(meters.find("edurepo.study.task.model.cost.usd").summary());
    }
    final String goal = "Tìm tài liệu Spring Boot phù hợp với người mới, so sánh và lập lộ trình học cho tôi.";
    final String search = """
            {"action":"search_documents","args":{"keyword":"Spring Boot"}}
            """;
    final String read = """
            {"action":"retrieve_document_chunks","args":{"query":"Spring Boot cơ bản"}}
            """;
    final String finish = """
            {"action":"finish","lessons":[{"id":1,"comparison":"Nhập môn","exercise":"Tạo dự án"},
            {"id":2,"comparison":"Chuyên sâu hơn về REST","exercise":"Tạo API"}]}
            """;
    final OpenAiChatProvider model = mock(OpenAiChatProvider.class);
    final StudyActions actions = mock(StudyActions.class);
    final AssistantProperties config = new AssistantProperties();
    final AgentPermissionGuard guard = new AgentPermissionGuard();
    final List<String> tools = new ArrayList<>();

    AgentOutcome run(String first,String... rest) {
        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null,null,null,null,null,null,null,null,
                new LocalCalculationEngine(),new AgentConfirmationGate(java.time.Clock.systemUTC()),guard,mapper,null);
        var policy = mock(AiProcessingPolicyService.class);
        when(policy.isOpenAiAllowed()).thenReturn(true);
        var planner = new DynamicStudyPlanner(config,model,
                new AgentToolRegistry(guard,handlers),guard,mapper,new SimpleMeterRegistry(),actions,policy,new AiCostPricingProperties());
        var replies = new ArrayDeque<>(List.of(rest));
        replies.addFirst(first);
        when(model.generateWithUsage(anyString(),anyString(),anyInt())).thenAnswer(invocation ->
                new OpenAiChatProvider.PromptResult(replies.size() > 1 ? replies.removeFirst() : replies.element(),
                        "gpt-5-mini",100,20));
        return planner.run(1,Set.of(RoleName.USER),false,"sid",goal,"study_test",System.nanoTime()+10_000_000_000L,
                StreamListener.noop(), step -> {
                    tools.add(step.toolId());
                    Map<String,Object> data = step.input().containsKey("keyword")
                            ? Map.of("cards", "missing".equals(step.input().get("keyword")) ? List.of() : List.of(card(1),card(2)))
                            : Map.of("chunks",List.of(chunk(1),chunk(2),chunk(99)));
                    return ToolResult.success(step.toolId(),data,"DB","DB",1,false);
                });
    }

    DocumentCardDto card(long id) {
        return new DocumentCardDto(id,"Spring Boot "+id,"","","",4.0,1L,1L,1L,"","/view/"+id,"");
    }
    Map<String,Object> chunk(long id) {
        return Map.of("documentId",id,"indexId","idx"+id,"page",3,"content","Spring Boot giúp xây dựng dịch vụ REST bằng Java.");
    }

    @Test void mixedRateUsageCannotBePricedAsStandardTokens() {
        var mapper = JsonMapper.builder().build();
        assertFalse(OpenAiChatProvider.standardUsage(mapper.readTree("""
                {"prompt_tokens":200,"completion_tokens":4,"prompt_tokens_details":{"cached_tokens":120}}
                """)));
        assertTrue(OpenAiChatProvider.standardUsage(mapper.readTree("""
                {"prompt_tokens":200,"completion_tokens":4,"prompt_tokens_details":{"cached_tokens":0}}
                """)));
    }

    @Test void readsJavaBeforeChoosingSqlAndChecksDuration() {
        String request = "Tìm giáo trình Java Backend cho người mới và lập lộ trình 7 tháng";
        assertTrue(new AgentTaskPlanner(guard,config).studyRequest(request,null));
        var mapper = JsonMapper.builder().build();
        var handlers = AgentDeterministicTools.createDefaultHandlers(null,null,null,null,null,null,null,null,
                new LocalCalculationEngine(),new AgentConfirmationGate(java.time.Clock.systemUTC()),guard,mapper,null);
        var policy = mock(AiProcessingPolicyService.class);
        when(policy.isOpenAiAllowed()).thenReturn(true);
        var meters = new SimpleMeterRegistry();
        var registry = new AgentToolRegistry(guard);
        for (var handler : handlers) {
            var meta = handler.metadata();
            if (!Set.of("search_documents","retrieve_document_chunks").contains(meta.toolId())) continue;
            var fixture = mock(AgentToolHandler.class);
            when(fixture.metadata()).thenReturn(meta);
            when(fixture.execute(any(),any())).thenAnswer(call -> observation(meta.toolId(),call.getArgument(0)));
            registry.register(fixture);
        }
        var props = spy(config);
        doReturn(true).when(props).ready();
        var planner = new DynamicStudyPlanner(props,model,registry,guard,mapper,
                meters,actions,policy,new AiCostPricingProperties());
        when(model.generateWithUsage(anyString(),anyString(),anyInt())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(1);
            String response;
            if (!prompt.contains("lập trình hướng đối tượng")) {
                response = """
                        {"action":"search_and_read","args":{"keyword":"Java"}}
                        """;
            } else if (!prompt.contains("truy vấn quan hệ")) {
                response = """
                        {"action":"search_and_read","args":{"keyword":"SQL"}}
                        """;
            } else {
                response = """
                        {"action":"finish","lessons":[
                        {"id":1,"endMonth":3,"comparison":"Java cơ bản","exercise":"Tạo lớp"},
                        {"id":2,"endMonth":7,"comparison":"SQL và HTTP REST với Spring Boot","exercise":"Viết truy vấn, kiểm thử REST API rồi triển khai bằng Docker"}]}
                        """;
                if (!prompt.contains("increasing endMonth")) response = response.replace("Month\":7","Month\":6");
            }
            return new OpenAiChatProvider.PromptResult(response,"gpt-5-mini",100,20);
        });
        var agent = new BoundedAgentOrchestrator(new AgentTaskPlanner(guard,props),registry,guard,
                new AgentArgumentValidator(),new AgentToolResultCache(),new AgentConfirmationGate(),props,null);
        org.springframework.test.util.ReflectionTestUtils.setField(agent,"study",planner);
        AgentOutcome result;
        try {
            result = agent.execute(1,Set.of(RoleName.USER),false,"sid","request",null,request,null,List.of(),StreamListener.noop());
        } finally {
            agent.shutdown();
        }
        assertEquals("STUDY_COMPLETE",result.code());
        assertEquals(4,result.modelCallsExecuted());
        assertEquals(List.of("search_documents","retrieve_document_chunks","search_documents","retrieve_document_chunks"),tools);
        assertTrue(result.answerMarkdown().contains("Tháng 1–3"));
        assertTrue(result.answerMarkdown().contains("Tháng 4–7"));
        assertEquals(2,result.documents().size());
        assertEquals(1,meters.get("edurepo.study.tasks").tag("outcome","STUDY_COMPLETE").counter().count());
        assertEquals(0.00018,meters.get("edurepo.study.task.model.cost.usd").summary().totalAmount(),1e-10);
    }

    private ToolResult observation(String name, Map<String,Object> args) {
        tools.add(name);
        boolean searchCall = args.containsKey("keyword");
        String topic = (String)args.get(searchCall ? "keyword" : "query");
        long id = topic.equals("Java") ? 1L : 2L;
        var doc = new DocumentCardDto(id,topic+" cơ bản","","","",4.0,1L,1L,1L,"","/view/"+id,"");
        String excerpt = id == 1 ? "Java hỗ trợ lập trình hướng đối tượng với lớp và đối tượng."
                : "SQL hỗ trợ truy vấn quan hệ giữa các bảng dữ liệu.";
        Map<String,Object> data = searchCall ? Map.of("cards",List.of(doc))
                : Map.of("chunks",List.of(Map.of("documentId",id,"indexId","idx"+id,"content",excerpt)));
        return ToolResult.success(name,data,"DB","DB",1,false);
    }

    @Test void measuresProviderUsageWithoutTreatingMissingCountsAsFree() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var first = new java.util.concurrent.atomic.AtomicBoolean(true);
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String body = first.getAndSet(false) ? """
                    {"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":111,"completion_tokens":12}}
                    """ : """
                    {"choices":[{"message":{"content":"ok"}}]}
                    """;
            byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            config.setEnabled(true);
            config.setChatProvider("openai");
            config.setOpenAiApiKey("sk-test-local-only");
            config.setOpenAiModel("gpt-5-mini");
            config.setOpenAiBaseUrl("http://127.0.0.1:"+server.getAddress().getPort()+"/v1");
            var provider = new OpenAiChatProvider(config,JsonMapper.builder().build(),null,null,null);
            assertEquals(new OpenAiChatProvider.PromptResult("ok","gpt-5-mini",111,12),
                    provider.generateWithUsage("test","test",640));
            assertEquals(-1,provider.generateWithUsage("test","test",640).inputTokens());
        } finally {
            server.stop(0);
        }
    }

    @Test void pairedReadNeedsTwoAvailableToolCalls() {
        config.setAgentMaxToolCalls(1);
        assertEquals("BUDGET",run(search.replace("search_documents","search_and_read")).code());
        assertTrue(tools.isEmpty());
    }

    @Test void pairedReadSkipsEmptyCatalog() {
        assertEquals("CLARIFY",run(search.replace("search_documents","search_and_read")
                .replace("Spring Boot","missing"),"{\"action\":\"clarify\"}").code());
        assertEquals(List.of("search_documents"),tools);
    }

    @Test void recoversEmptySearchAndCitesOnlyReadSources() {
        assertTrue(new AgentTaskPlanner(guard,config).studyRequest(goal,null));
        var result = run(search.replace("Spring Boot","missing"),search,read,finish);
        assertEquals("STUDY_COMPLETE",result.code());
        assertEquals(4,result.modelCallsExecuted());
        assertEquals(List.of("search_documents","search_documents","retrieve_document_chunks"),tools);
        assertTrue(result.answerMarkdown().contains("/view/2"));
        assertEquals(2,result.documents().size());
        verify(actions).stage(eq(1L),eq("study_test"),any());
    }

    @Test void toleratesTopLevelKeywordAndRepairsMissingArgsOnce() {
        var top = run("{\"action\":\"search_documents\",\"keyword\":\"Spring Boot\"}", read, finish);
        assertEquals("STUDY_COMPLETE", top.code());
        tools.clear();
        var repaired = run("{\"action\":\"search_documents\"}", search, read, finish);
        assertEquals("STUDY_COMPLETE", repaired.code());
        tools.clear();
        var garbage = run("{\"action\":\"search_docu", search, read, finish);
        assertEquals("STUDY_COMPLETE", garbage.code());
    }

    @Test void rejectsInventedSourceEvenIfPresentOutsideCatalog() {
        var result = run(search,read,finish.replace("id\":2","id\":99"));
        assertTrue(result.documents().isEmpty());
        verify(actions,never()).stage(anyLong(),anyString(),any());
    }
    @Test void blocksRepeat() {
        assertEquals("LOOP",run(search,search).code());
        assertEquals(1,tools.size());
    }
    @Test void rejectsWriteTool() {
        assertEquals("INVALID",run(search.replace("search_documents","create_collection")).code());
        assertTrue(tools.isEmpty());
    }
    @Test void isolatesConsent() {
        var service = new StudyActions(null,null,null,null,null,null);
        service.stage(1,"study_test",new StudyActions.Task(goal,List.of(),"","abcd123456"));
        service.bind(1,"study_test","sid");
        for (String sid : List.of("sid","other")) {
            assertTrue(service.confirm(2,sid,"Tạo bộ sưu tập abcd123456").contains("hết hạn"));
        }
        assertTrue(service.confirm(1,"other","Tạo bộ sưu tập abcd123456").contains("hết hạn"));
        assertNotNull(service.recall(1,"sid"));
    }
    @Test void confirmedCollectionCannotBeReplayed() {
        var library = mock(com.hieu.edurepo.service.LibraryService.class);
        var users = mock(com.hieu.edurepo.repository.UserRepository.class);
        var user = mock(com.hieu.edurepo.entity.User.class);
        when(user.isEnabled()).thenReturn(true);
        when(users.findById(1L)).thenReturn(Optional.of(user));
        var collection = mock(com.hieu.edurepo.entity.DocumentCollection.class);
        when(collection.getId()).thenReturn(10L);
        when(library.createCollection(eq(user),anyString(),eq(goal))).thenReturn(collection);
        var service = spy(new StudyActions(null,null,null,library,users,null));
        doNothing().when(service).verify(any());
        service.stage(1,"study_test",new StudyActions.Task(goal,List.of(new StudyActions.Source(9L,"idx")),"","abcd123456"));
        service.bind(1,"study_test","sid");
        assertTrue(service.confirm(1,"sid","Tạo bộ sưu tập abcd123456").startsWith("Đã tạo"));
        assertTrue(service.confirm(1,"sid","Tạo bộ sưu tập abcd123456").contains("hết hạn"));
        verify(library).addToCollection(10L,9L,1L);
        assertEquals(goal, service.resume(1,"sid").goal());
    }

    @Test void resumesOnlyExplicitSavedGoalInSameSession() {
        var events = mock(com.hieu.edurepo.assistant.mentor.repository.MemoryEventRepository.class);
        var profiles = mock(com.hieu.edurepo.assistant.mentor.LearningProfileService.class);
        when(profiles.isMemoryActive(1)).thenReturn(true);
        var event = mock(com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity.class);
        when(event.getTopic()).thenReturn(goal);
        when(events.findFirstByUserIdAndSessionIdAndEventTypeAndStatusOrderByOccurredAtDesc(
                1L,"sid","STUDY_GOAL","RECORDED")).thenReturn(Optional.of(event));
        var service = new StudyActions(null,null,profiles,null,null,events);
        assertEquals(goal,service.resume(1,"sid").goal());
        assertNull(service.resume(1,"other"));
        assertNull(service.resume(2,"sid"));
    }
    @Test void rejectsUnrelatedTopicAndScopedChat() {
        assertFalse(DynamicStudyPlanner.relevant(goal,"Chuyên đề hóa học đại cương"));
        assertFalse(new AgentTaskPlanner(guard,config).studyRequest(goal,2L));
    }
}
