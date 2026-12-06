package com.hieu.edurepo.assistant.orchestration;

import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.model.ChatScope;
import com.hieu.edurepo.assistant.model.RoutingResult;
import com.hieu.edurepo.assistant.provider.IntelligentModelRouter;
import com.hieu.edurepo.assistant.service.AssistantQueryRouter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Unified AI Orchestration Engine (Phase 8.1).
 * Coordinates intent classification, deterministic DB/MCP routing, user learning profile,
 * HRAM 4.0 memory policy, adaptive response planning, and intelligent model routing in one place.
 */
@Service
public class AiOrchestrationEngine {

    public enum ExecutionPath {
        MCP_DIRECT,
        RAG_GROUNDED,
        WEB_RESEARCH,
        MENTOR_TUTOR,
        HYBRID_RAG_MENTOR,
        DIRECT_CHAT
    }

    public record OrchestrationPlan(
            ExecutionPath executionPath,
            MultiIntentClassifier.ClassificationResult intentClassification,
            RoutingResult legacyRouting,
            AdaptiveResponsePlanner.AdaptiveResponseDirective responseDirective,
            IntelligentModelRouter.ModelRouteDecision modelRoute,
            boolean memoryReadAllowed,
            boolean memoryWriteCandidate,
            boolean requiresCitationVerification,
            String rationale
    ) {}

    private final MultiIntentClassifier multiIntentClassifier;
    private final AdaptiveResponsePlanner responsePlanner;
    private final AssistantQueryRouter legacyRouter;
    private final IntelligentModelRouter modelRouter;
    @Autowired(required = false)
    private LearningProfileService learningProfileService;
    @Autowired(required = false)
    private MemoryConsolidationService memoryConsolidationService;

    public AiOrchestrationEngine(
            MultiIntentClassifier multiIntentClassifier,
            AdaptiveResponsePlanner responsePlanner,
            AssistantQueryRouter legacyRouter,
            IntelligentModelRouter modelRouter
    ) {
        this.multiIntentClassifier = multiIntentClassifier;
        this.responsePlanner = responsePlanner;
        this.legacyRouter = legacyRouter;
        this.modelRouter = modelRouter;
    }

    public OrchestrationPlan plan(
            long userId,
            String question,
            ChatScope scope,
            boolean webSearchRequested,
            boolean containsPrivateDocument,
            int recentHistoryTurns
    ) {
        boolean documentScoped = scope == ChatScope.DOCUMENT || scope == ChatScope.PRIVATE_FILE;
        MultiIntentClassifier.ClassificationResult intent = multiIntentClassifier.classify(question, documentScoped);
        RoutingResult legacy = (legacyRouter != null && scope == ChatScope.GLOBAL)
                ? legacyRouter.route(question, ChatScope.GLOBAL, null)
                : null;

        UserLearningProfileEntity profile = (userId > 0 && learningProfileService != null)
                ? learningProfileService.getOrCreateProfile(userId)
                : null;

        boolean memoryReadAllowed = userId > 0 && (memoryConsolidationService == null
                || memoryConsolidationService.isLongTermMemoryEnabled(userId));
        boolean memoryWriteCandidate = memoryReadAllowed
                && intent.primaryIntent() != EnhancedIntent.CASUAL_CHAT
                && question != null && question.trim().length() >= 18;

        AdaptiveResponsePlanner.AdaptiveResponseDirective directive =
                responsePlanner.plan(intent, profile, recentHistoryTurns, question);

        ExecutionPath path = resolveExecutionPath(intent, legacy, webSearchRequested, documentScoped);
        boolean requiresCitation = path == ExecutionPath.RAG_GROUNDED
                || path == ExecutionPath.HYBRID_RAG_MENTOR
                || path == ExecutionPath.WEB_RESEARCH;

        IntelligentModelRouter.ModelRouteDecision modelDecision = modelRouter.route(
                intent,
                path,
                containsPrivateDocument || scope == ChatScope.PRIVATE_FILE,
                true
        );

        String rationale = "path=" + path
                + ", primaryIntent=" + intent.primaryIntent()
                + ", secondary=" + intent.secondaryIntents()
                + ", requiresRag=" + intent.requiresRag()
                + ", modelTier=" + modelDecision.tier();

        return new OrchestrationPlan(
                path,
                intent,
                legacy,
                directive,
                modelDecision,
                memoryReadAllowed,
                memoryWriteCandidate,
                requiresCitation,
                rationale
        );
    }

    private ExecutionPath resolveExecutionPath(
            MultiIntentClassifier.ClassificationResult intent,
            RoutingResult legacy,
            boolean webSearchRequested,
            boolean documentScoped
    ) {
        if (!documentScoped && legacy != null && legacy.intent() != null
                && (legacy.intent().isCatalog() || legacy.intent().isGeneralSystem()
                || legacy.intent().isDocumentMetadata() || legacy.intent().isUserWorkflowStatus())) {
            return ExecutionPath.MCP_DIRECT;
        }
        if (webSearchRequested && !documentScoped) {
            return ExecutionPath.WEB_RESEARCH;
        }
        if (documentScoped) {
            return ExecutionPath.RAG_GROUNDED;
        }
        if (intent.primaryIntent() == EnhancedIntent.CASUAL_CHAT && intent.secondaryIntents().isEmpty()) {
            return ExecutionPath.DIRECT_CHAT;
        }
        if (intent.requiresMentor() && intent.requiresRag()) {
            return ExecutionPath.HYBRID_RAG_MENTOR;
        }
        if (intent.requiresMentor()) {
            return ExecutionPath.MENTOR_TUTOR;
        }
        if (intent.requiresRag()) {
            return ExecutionPath.RAG_GROUNDED;
        }
        return ExecutionPath.DIRECT_CHAT;
    }

    public List<String> supportedIntentLabels() {
        return java.util.Arrays.stream(EnhancedIntent.values()).map(EnhancedIntent::labelVi).toList();
    }
}
