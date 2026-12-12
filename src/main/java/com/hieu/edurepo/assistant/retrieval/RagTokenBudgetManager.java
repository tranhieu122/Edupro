package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.springframework.stereotype.Service;

/**
 * Explicit RAG Token Budget Manager (Advanced RAG 5.0).
 * Allocates safe bounded token envelopes across System Prompt, User Query, Conversation History,
 * HRAM Memory, Retrieved Context, Expected Output, and Safety Margin — never relying on max model
 * context window as the default budget and never letting long history starve document evidence.
 * All counts are explicitly marked as {@code estimatedTokenCount} since Java uses deterministic estimation.
 */
@Service
public class RagTokenBudgetManager {

    public record TokenAllocation(
            int totalInputBudget,
            int systemPromptEstimatedTokens,
            int userQueryEstimatedTokens,
            int historyTokenCap,
            int hramTokenCap,
            int retrievedContextTokenCap,
            int expectedOutputTokens,
            int safetyMarginTokens,
            int maxChunksCap,
            boolean estimatedTokenCount
    ) {}

    private static final int ESTIMATED_SYSTEM_PROMPT_TOKENS = 650;
    private static final int SAFETY_MARGIN_TOKENS = 400;

    public TokenAllocation allocate(
            AssistantProperties properties,
            String question,
            AdvancedRagPlanner.RetrievalLevel level,
            boolean adminRequest,
            boolean topicSwitched
    ) {
        int baseContextBudget = Math.max(400, adminRequest
                ? properties.getAdminMaxContextTokensBudget()
                : properties.getMaxContextTokensBudget());
        int expectedOutput = adminRequest ? properties.getAdminMaxOutputTokens() : properties.getMaxOutputTokens();
        int userQueryTokens = AssistantProperties.estimateTokens(question);

        // On topic switch, zero out short-term history allocation so unrelated turns never pollute context
        int historyCap = topicSwitched ? 0 : switch (level) {
            case LEVEL_0_DIRECT -> 250;
            case LEVEL_1_FAST_RAG -> 300;
            case LEVEL_2_STANDARD_HYBRID -> 500;
            case LEVEL_3_MULTI_STEP -> 600;
        };
        int hramCap = topicSwitched ? 0 : switch (level) {
            case LEVEL_0_DIRECT -> 0;
            case LEVEL_1_FAST_RAG -> 350;
            case LEVEL_2_STANDARD_HYBRID -> 600;
            case LEVEL_3_MULTI_STEP -> 750;
        };

        int maxChunksCap = switch (level) {
            case LEVEL_0_DIRECT -> 0;
            case LEVEL_1_FAST_RAG -> Math.min(4, Math.max(2, properties.getMaxChunksPerAnswer()));
            case LEVEL_2_STANDARD_HYBRID -> Math.min(6, Math.max(4, properties.getMaxChunksPerAnswer()));
            case LEVEL_3_MULTI_STEP -> Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS, adminRequest ? 10 : 8);
        };

        // Ensure workflow ceiling is respected
        int workflowCap = adminRequest ? properties.getAdminMaxWorkflowInputTokens() : properties.getMaxWorkflowInputTokens();
        int availableForContext = Math.max(400, Math.min(baseContextBudget,
                workflowCap - ESTIMATED_SYSTEM_PROMPT_TOKENS - userQueryTokens - historyCap - hramCap - SAFETY_MARGIN_TOKENS));
        int totalInputBudget = ESTIMATED_SYSTEM_PROMPT_TOKENS + userQueryTokens + historyCap + hramCap + availableForContext;

        return new TokenAllocation(
                totalInputBudget,
                ESTIMATED_SYSTEM_PROMPT_TOKENS,
                userQueryTokens,
                historyCap,
                hramCap,
                availableForContext,
                expectedOutput,
                SAFETY_MARGIN_TOKENS,
                Math.min(AdvancedRagPlanner.HARD_MAX_CONTEXT_CHUNKS, maxChunksCap),
                true
        );
    }
}
