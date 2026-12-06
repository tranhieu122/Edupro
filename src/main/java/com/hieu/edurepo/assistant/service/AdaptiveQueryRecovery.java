package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.AssistantWorkflowBudget;
import com.hieu.edurepo.assistant.retrieval.AssistantMonitoringService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService.Context;
import org.slf4j.*;
import org.springframework.stereotype.Service;

import java.time.Duration;

/** Bounded recovery for empty retrieval or initial evidence rejected by the answer model. */
@Service
public class AdaptiveQueryRecovery {
    public record Outcome(Context context, String clarification, String reason) {}
    private static final Logger log = LoggerFactory.getLogger(AdaptiveQueryRecovery.class);
    private final AssistantProperties properties;
    private final QueryRewriteService rewriter;
    private final DocumentRetrievalService retrieval;

    public AdaptiveQueryRecovery(AssistantProperties properties, QueryRewriteService rewriter,
                                 DocumentRetrievalService retrieval) {
        this.properties = properties;
        this.rewriter = rewriter;
        this.retrieval = retrieval;
    }

    public AssistantWorkflowBudget.Scope openBudget() {
        return properties.isQueryRecoveryEnabled() ? AssistantWorkflowBudget.open(properties)
                : AssistantWorkflowBudget.inactiveScope();
    }

    public Context validate(Context context) {
        return properties.isQueryRecoveryEnabled() ? retrieval.revalidateGlobal(context) : context;
    }

    public Outcome recover(String original, Context initial) {
        return recover(original, initial, false);
    }

    public Outcome recoverAfterNoEvidence(String original, Context initial) {
        return recover(original, initial, true);
    }

    private Outcome recover(String original, Context initial, boolean evidenceRejected) {
        long started = System.nanoTime();
        int rewriteAttempts = 0;
        int retrievalAttempts = 1;
        String decision = "NONE", source = "NONE", reason = "RECOVERY_NOT_NEEDED";
        String secondaryMode = "NONE";
        int secondaryChunks = 0;
        int generationCalls = evidenceRejected ? 1 : 2;
        Context selected = initial;
        try {
            if (!properties.isQueryRecoveryEnabled()) {
                reason = "FEATURE_DISABLED";
                return new Outcome(initial, null, reason);
            }
            AssistantWorkflowBudget.checkActive();
            if (!initial.chunks().isEmpty() && !evidenceRejected) return new Outcome(initial, null, reason);
            if (initial.recoveryBlockedReason() != null) {
                reason = "RETRIEVAL_PROVIDER_ERROR";
                throw new AssistantFailure(503, initial.recoveryBlockedReason(),
                        "Tìm kiếm ngữ nghĩa đang gặp sự cố. Vui lòng thử lại sau.");
            }
            var cheap = rewriter.lightweight(original);
            QueryRewriteService.Result result;
            if (cheap.isPresent()) {
                result = cheap.get();
            } else {
                var budget = AssistantWorkflowBudget.currentOrNew(properties);
                int embeddingCalls = properties.isEmbeddingEnabled()
                        && "HYBRID".equalsIgnoreCase(properties.getRetrievalMode()) ? 1 : 0;
                int generationTokens = generationReserveTokens(original, generationCalls);
                int embeddingTokens = AssistantProperties.estimateTokens(original) + 400;
                Duration tailTime = Duration.ofSeconds(5L * generationCalls).plusMillis(properties.getRetrievalTimeoutMillis());
                // Preserve repair headroom when affordable. With four calls and two embeddings,
                // one generation is mandatory; retries/repair remain conditional on residual budget.
                if (!budget.canAfford(1 + embeddingCalls + generationCalls,
                        2500 + embeddingTokens + generationTokens, tailTime.plusSeconds(1))) {
                    generationCalls = 1;
                    generationTokens = generationReserveTokens(original, generationCalls);
                    tailTime = Duration.ofSeconds(5).plusMillis(properties.getRetrievalTimeoutMillis());
                }
                if (!budget.canAfford(1 + embeddingCalls + generationCalls,
                        2500 + embeddingTokens + generationTokens, tailTime.plusSeconds(1))) {
                    reason = "BUDGET_EXHAUSTED";
                    return new Outcome(initial, null, reason);
                }
                rewriteAttempts = 1;
                source = "MODEL";
                try (var _ = budget.hold(embeddingCalls + generationCalls, embeddingTokens + generationTokens, tailTime)) {
                    result = rewriter.rewrite(original);
                }
            }
            decision = result.decision().name();
            source = result.source();
            reason = result.reason();
            AssistantWorkflowBudget.checkActive();
            if (result.decision() == QueryRewriteService.Decision.CLARIFY)
                return new Outcome(initial, result.clarificationQuestion(), reason);
            if (result.decision() != QueryRewriteService.Decision.RETRY_SEARCH)
                return new Outcome(initial, null, reason);

            var budget = AssistantWorkflowBudget.currentOrNew(properties);
            if (evidenceRejected && !budget.canAfford(generationCalls, generationReserveTokens(original, generationCalls),
                    Duration.ofSeconds(5).plusMillis(properties.getRetrievalTimeoutMillis()))) {
                reason = "BUDGET_EXHAUSTED";
                return new Outcome(initial, null, reason);
            }
            // Reserve generation while an embedding HTTP retry might run in the second retrieval.
            try (var _ = budget.hold(generationCalls, generationReserveTokens(original, generationCalls),
                    Duration.ofSeconds(5L * generationCalls))) {
                retrievalAttempts = 2;
                selected = retrieval.retrieveAny(result.rewrittenQuery(), "");
            }
            AssistantWorkflowBudget.checkActive();
            secondaryMode = selected.retrievalMode();
            secondaryChunks = selected.chunks().size();
            if (selected.chunks().isEmpty() && selected.recoveryBlockedReason() != null) {
                reason = "RETRIEVAL_PROVIDER_ERROR";
                throw new AssistantFailure(503, selected.recoveryBlockedReason(),
                        "Tìm kiếm ngữ nghĩa đang gặp sự cố. Vui lòng thử lại sau.");
            }
            reason = selected.chunks().isEmpty() ? "SECONDARY_RETRIEVAL_EMPTY" : "SECONDARY_RETRIEVAL_SUCCESS";
            if (evidenceRejected && !selected.chunks().isEmpty() && selected.text().equals(initial.text())) {
                reason = "SECONDARY_CONTEXT_UNCHANGED";
                return new Outcome(initial, null, reason);
            }
            return new Outcome(selected, null, reason);
        } catch (AssistantFailure failure) {
            reason = failure.code;
            throw failure;
        } finally {
            log.info("Assistant adaptive recovery: requestId={} route=GLOBAL_KNOWLEDGE initialMode={} initialAcceptedChunks={} rewriteAttempts={} rewriteSource={} decision={} reason={} secondaryMode={} secondaryAcceptedChunks={} totalRetrievalAttempts={} finalContextChunks={} recoveryLatencyMs={} budgetExhausted={}",
                    AssistantMonitoringService.safeId(MDC.get("requestId")), initial.retrievalMode(), initial.chunks().size(),
                    rewriteAttempts, source, decision, reason, secondaryMode, secondaryChunks, retrievalAttempts,
                    selected.chunks().size(), Duration.ofNanos(System.nanoTime() - started).toMillis(),
                    "BUDGET_EXHAUSTED".equals(reason) || "RATE_LIMITED".equals(reason) || "PROVIDER_TIMEOUT".equals(reason));
        }
    }

    private int generationReserveTokens(String original, int calls) {
        // Conservative estimate, not billing tokens: current prompt/schema/repair envelope + bounded context.
        return calls * (4000 + AssistantProperties.estimateTokens(original)
                + Math.min(AssistantWorkflowBudget.isAdminRequest() ? properties.getAdminMaxContextTokensBudget()
                        : properties.getMaxContextTokensBudget(),
                        ((AssistantWorkflowBudget.isAdminRequest() ? 24000 : properties.getMaxContextChars()) + 2) / 3));
    }
}
