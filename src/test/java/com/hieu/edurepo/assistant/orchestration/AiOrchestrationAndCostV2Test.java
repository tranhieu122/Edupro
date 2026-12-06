package com.hieu.edurepo.assistant.orchestration;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.provider.AiCostPricingProperties;
import com.hieu.edurepo.assistant.provider.IntelligentModelRouter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AiOrchestrationAndCostV2Test {

    @Test
    void multiIntentDetectsCompoundIntentsAndSkipsRagForCasualChat() {
        MultiIntentClassifier classifier = new MultiIntentClassifier();

        var casual = classifier.classify("Xin chào", false);
        assertEquals(EnhancedIntent.CASUAL_CHAT, casual.primaryIntent());
        assertFalse(casual.requiresRag(), "Casual chat must not be forced through RAG");

        var compound = classifier.classify(
                "So sánh Spring Boot và Laravel cho Backend Developer, kèm bài tập thực hành và phân tích code", false);
        assertTrue(compound.allIntents().contains(EnhancedIntent.TECH_COMPARISON));
        assertTrue(compound.allIntents().size() >= 2, "Compound question should yield multiple intents");

        var docScoped = classifier.classify("Giải thích chương 2 trong tài liệu này", true);
        assertTrue(docScoped.requiresRag());
        assertEquals(EnhancedIntent.DOCUMENT_EXPLAIN, docScoped.primaryIntent());
    }

    @Test
    void adaptiveResponsePlannerVariesStyleByUserProfileAndQuestion() {
        MultiIntentClassifier classifier = new MultiIntentClassifier();
        AdaptiveResponsePlanner planner = new AdaptiveResponsePlanner();

        UserLearningProfileEntity beginner = new UserLearningProfileEntity();
        beginner.setMajor("Công nghệ phần mềm");
        beginner.setAcademicYear("Năm 1");
        beginner.setCareerGoal("Backend Java Developer");

        var intent1 = classifier.classify("So sánh MySQL và PostgreSQL kèm sơ đồ kiến trúc", false);
        var directive1 = planner.plan(intent1, beginner, 2, "So sánh MySQL và PostgreSQL kèm sơ đồ kiến trúc");
        assertTrue(directive1.formats().contains(AdaptiveResponsePlanner.ResponseFormat.COMPARISON_TABLE));
        assertTrue(directive1.formats().contains(AdaptiveResponsePlanner.ResponseFormat.ARCHITECTURE_DIAGRAM));
        assertTrue(directive1.systemInstructionAddendum().contains("Công nghệ phần mềm"));

        var intent2 = classifier.classify("Xin chào", false);
        var directive2 = planner.plan(intent2, beginner, 0, "Xin chào");
        assertEquals(1, directive2.formats().size());
        assertTrue(directive2.formats().contains(AdaptiveResponsePlanner.ResponseFormat.CONCISE_CONVERSATION));
    }

    @Test
    void intelligentModelRouterSelectsCostOptimalTierAndEnforcesPrivacyGuard() {
        AiCostPricingProperties props = new AiCostPricingProperties();
        props.setDefaultProvider("openai");
        props.setFastModel("gpt-5-nano");
        props.setStandardModel("gpt-5-nano");
        props.setReasoningModel("gpt-5-mini");
        props.setAllowPrivateDataOnExternalProvider(false);

        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.setEnabled(true);
        assistantProps.setOpenAiApiKey("sk-test-1234567890abcdef");
        assistantProps.setOpenAiModel("gpt-5-nano");

        IntelligentModelRouter router = new IntelligentModelRouter(props, assistantProps);
        MultiIntentClassifier classifier = new MultiIntentClassifier();

        // MCP path -> 0 LLM cost
        var mcpRoute = router.route(classifier.classify("Tìm tài liệu Java", false),
                AiOrchestrationEngine.ExecutionPath.MCP_DIRECT, false, false);
        assertEquals(IntelligentModelRouter.ModelTier.NONE, mcpRoute.tier());
        assertEquals("local-mcp-mysql", mcpRoute.provider());

        // Casual chat -> FAST tier
        var fastRoute = router.route(classifier.classify("Xin chào", false),
                AiOrchestrationEngine.ExecutionPath.DIRECT_CHAT, false, true);
        assertEquals(IntelligentModelRouter.ModelTier.FAST, fastRoute.tier());
        assertEquals("gpt-5-nano", fastRoute.model());

        // Complex research/code -> REASONING tier
        var reasoningRoute = router.route(classifier.classify("Phân tích mã nguồn và nghiên cứu khoa học thuật toán B-Tree ```java public class A {}```", false),
                AiOrchestrationEngine.ExecutionPath.RAG_GROUNDED, false, true);
        assertEquals(IntelligentModelRouter.ModelTier.REASONING, reasoningRoute.tier());
        assertEquals("gpt-5-mini", reasoningRoute.model());

        // Privacy guard blocks private data when external provider disallowed
        var privateBlocked = router.route(classifier.classify("Giải thích tài liệu này", true),
                AiOrchestrationEngine.ExecutionPath.RAG_GROUNDED, true, true);
        assertEquals("local-fallback", privateBlocked.provider());
        assertEquals(IntelligentModelRouter.ModelTier.NONE, privateBlocked.tier());

        // Pricing calculation uses configured rates
        double cost = props.estimateCostUsd("gpt-5-nano", 1_000_000, 1_000_000);
        assertEquals(0.50, cost, 0.0001);
        assertNotNull(props.getPricingEffectiveDate());
    }

    @Test
    void orchestrationEngineProducesUnifiedPlan() {
        MultiIntentClassifier classifier = new MultiIntentClassifier();
        AdaptiveResponsePlanner planner = new AdaptiveResponsePlanner();
        AiCostPricingProperties pricing = new AiCostPricingProperties();
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.setEnabled(true);
        assistantProps.setOpenAiApiKey("sk-test-1234567890abcdef");
        IntelligentModelRouter modelRouter = new IntelligentModelRouter(pricing, assistantProps);

        AiOrchestrationEngine engine = new AiOrchestrationEngine(classifier, planner, null, modelRouter);
        var plan = engine.plan(1L, "Xây dựng lộ trình học Java Spring Boot trong 30 ngày", ChatScope.GLOBAL, false, false, 1);

        assertEquals(AiOrchestrationEngine.ExecutionPath.MENTOR_TUTOR, plan.executionPath());
        assertEquals(EnhancedIntent.ROADMAP_BUILD, plan.intentClassification().primaryIntent());
        assertTrue(plan.memoryWriteCandidate());
        assertFalse(plan.requiresCitationVerification());
        assertEquals(14, engine.supportedIntentLabels().size());
    }
}
