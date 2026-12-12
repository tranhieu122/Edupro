package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.model.AiProcessingMode;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.AiProcessingPolicyService.ProcessingSource;
import com.hieu.edurepo.assistant.retrieval.LocalDocumentIntelligenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Runtime {@link ChatGenerationProvider} supporting Local-First AI Processing Modes
 * ({@code LOCAL}, {@code HYBRID}, {@code ADVANCED}), circuit breaking, and graceful degradation
 * to {@link LocalExtractiveAnswerEngine} when {@code OPENAI_API_KEY} is missing or OpenAI fails.
 */
@Primary
@Component
public class DelegatingChatProvider implements ChatGenerationProvider {

    private static final Logger log = LoggerFactory.getLogger(DelegatingChatProvider.class);
    private final AssistantProperties properties;
    private final OpenAiChatProvider openAiProvider;
    private final AiRouterService router;
    private final AiProcessingPolicyService policyService;
    private final LocalExtractiveAnswerEngine localEngine;
    private final boolean gracefulFallbackOnError;
    private volatile OllamaChatProvider ollamaProvider;

    @Autowired(required = false)
    public void setOllamaProvider(OllamaChatProvider ollamaProvider) {
        this.ollamaProvider = ollamaProvider;
    }

    /** Backward-compatible constructor for existing unit tests expecting strict OpenAI failure propagation. */
    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  AiRouterService router) {
        this(properties, openAiProvider, router,
                new AiProcessingPolicyService(properties),
                new LocalExtractiveAnswerEngine(new LocalDocumentIntelligenceService()),
                false);
    }

    @Autowired
    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  AiRouterService router,
                                  AiProcessingPolicyService policyService,
                                  LocalExtractiveAnswerEngine localEngine) {
        this(properties, openAiProvider, router, policyService, localEngine, true);
    }

    private DelegatingChatProvider(AssistantProperties properties,
                                   OpenAiChatProvider openAiProvider,
                                   AiRouterService router,
                                   AiProcessingPolicyService policyService,
                                   LocalExtractiveAnswerEngine localEngine,
                                   boolean gracefulFallbackOnError) {
        this.properties = properties;
        this.openAiProvider = openAiProvider;
        this.router = router;
        this.policyService = policyService != null ? policyService : new AiProcessingPolicyService(properties);
        this.localEngine = localEngine != null ? localEngine : new LocalExtractiveAnswerEngine(new LocalDocumentIntelligenceService());
        this.gracefulFallbackOnError = gracefulFallbackOnError;
    }

    @Override
    public String rewriteQuery(String question) {
        if (ollamaProvider != null && ollamaProvider.isEnabled() && ollamaProvider.isHealthy()) {
            String localRewritten = ollamaProvider.rewriteQuery(question);
            if (localRewritten != null && !localRewritten.isBlank()) {
                return localRewritten;
            }
        }
        if (policyService.isStrictLocal() || !properties.ready() || policyService.isOpenAiCircuitOpen()) {
            return question == null ? "" : question.strip();
        }
        try {
            return openAiProvider.rewriteQuery(question);
        } catch (RuntimeException ex) {
            policyService.recordOpenAiFailure(extractErrorCode(ex));
            return question == null ? "" : question.strip();
        }
    }

    @Override
    public ProviderAnswer generate(String question, String history, String context) {
        return generate(question, history, context, null);
    }

    @Override
    public ProviderAnswer generate(String question, String history, String context, Long ownerId) {
        long startedNs = System.nanoTime();
        AiRouterService.Decision decision = router.decide(question, context);
        if ("none".equals(decision.provider())) {
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return new ProviderAnswer("Câu hỏi này không phù hợp với phạm vi trợ lý học liệu. Vui lòng hỏi về nội dung trong các tài liệu đã được cung cấp.",
                    "CLARIFY", "none", decision.difficulty().name(), decision.reason(), false, 0.0);
        }

        AiProcessingMode mode = policyService.currentMode();
        if (mode == AiProcessingMode.LOCAL) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), null, () -> false);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
            ProviderAnswer local = localEngine.answerLocally(question, context, "LOCAL_MODE_ACTIVE", false);
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return local;
        }

        // HYBRID routing: route SIMPLE questions directly to local EduRepo AI / Ollama first (zero paid API calls)
        if (mode == AiProcessingMode.HYBRID
                && decision.difficulty() == com.hieu.edurepo.assistant.model.QuestionDifficulty.SIMPLE
                && ollamaProvider != null && ollamaProvider.isEnabled() && ollamaProvider.isHealthy()) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), null, () -> false);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
            if (!properties.isOllamaFallbackToOpenAi()) {
                ProviderAnswer local = localEngine.answerLocally(question, context, "OLLAMA_FALLBACK_DISABLED", true);
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return local;
            }
        }

        if (!properties.ready()) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), null, () -> false);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
            policyService.recordFallback("MISSING_OPENAI_API_KEY");
            ProviderAnswer degraded = localEngine.answerLocally(question, context, "OPENAI_KEY_NOT_CONFIGURED", true);
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return degraded;
        }

        if (policyService.isOpenAiCircuitOpen()) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), null, () -> false);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
            policyService.recordFallback("OPENAI_CIRCUIT_OPEN");
            ProviderAnswer degraded = localEngine.answerLocally(question, context, "OPENAI_CIRCUIT_OPEN", true);
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return degraded;
        }

        String activeProvider = properties.getActiveChatProviderName().toLowerCase(java.util.Locale.ROOT);
        String model = properties.getActiveChatModel();
        log.info("Assistant provider route: requestId={} mode={} provider={} model={} difficulty={} reason={}",
                MDC.get("requestId"), mode, activeProvider, model, decision.difficulty(), decision.reason());
        try {
            ProviderAnswer answer = ownerId != null
                    ? openAiProvider.generate(question, history, context, ownerId)
                    : openAiProvider.generate(question, history, context);
            policyService.recordOpenAiSuccess();
            policyService.recordQueryHandled(ProcessingSource.OPENAI, elapsedMs(startedNs));
            String routeReason = (answer.routeReason() != null && answer.routeReason().startsWith("tool_calls="))
                    ? decision.reason() + "; " + answer.routeReason()
                    : decision.reason();
            return answer.withRoute(activeProvider, decision.difficulty().name(), routeReason,
                    "ANSWER".equals(answer.status()) && context != null && !context.isBlank(),
                    "ANSWER".equals(answer.status()) ? 0.82 : 0.35);
        } catch (RuntimeException ex) {
            String errCode = extractErrorCode(ex);
            policyService.recordOpenAiFailure(errCode);
            if (!gracefulFallbackOnError || "PROVIDER_INVALID_RESPONSE".equals(errCode)) {
                throw ex;
            }
            policyService.recordFallback(errCode);
            log.warn("OpenAI chat failed ({}); degrading gracefully to local extractive engine.", errCode);
            ProviderAnswer degraded = localEngine.answerLocally(question, context, errCode, true);
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return degraded;
        }
    }

    @Override
    public ProviderAnswer generateStreaming(String question, String history, String context, Long ownerId,
                                            java.util.function.Consumer<String> deltaConsumer,
                                            java.util.function.BooleanSupplier cancelled) {
        long startedNs = System.nanoTime();
        AiRouterService.Decision decision = router.decide(question, context);
        if ("none".equals(decision.provider())) {
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return new ProviderAnswer("Câu hỏi này không phù hợp với phạm vi trợ lý học liệu. Vui lòng hỏi về nội dung trong các tài liệu đã được cung cấp.",
                    "CLARIFY", "none", decision.difficulty().name(), decision.reason(), false, 0.0);
        }

        AiProcessingMode mode = policyService.currentMode();
        if (mode == AiProcessingMode.LOCAL || !properties.ready() || policyService.isOpenAiCircuitOpen()) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), deltaConsumer, cancelled);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
            boolean degraded = mode != AiProcessingMode.LOCAL;
            String reason = mode == AiProcessingMode.LOCAL ? "LOCAL_MODE_ACTIVE"
                    : (!properties.ready() ? "OPENAI_KEY_NOT_CONFIGURED" : "OPENAI_CIRCUIT_OPEN");
            if (degraded) policyService.recordFallback(reason);
            ProviderAnswer local = localEngine.answerLocally(question, context, reason, degraded);
            if (deltaConsumer != null && local.answer() != null && !local.answer().isBlank()) {
                deltaConsumer.accept(local.answer());
            }
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return local;
        }

        if (mode == AiProcessingMode.HYBRID
                && decision.difficulty() == com.hieu.edurepo.assistant.model.QuestionDifficulty.SIMPLE
                && ollamaProvider != null && ollamaProvider.isEnabled() && ollamaProvider.isHealthy()) {
            ProviderAnswer ollamaAns = tryOllama(question, history, context, decision.difficulty(), deltaConsumer, cancelled);
            if (ollamaAns != null) {
                policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
                return ollamaAns;
            }
        }

        String activeProvider = properties.getActiveChatProviderName().toLowerCase(java.util.Locale.ROOT);
        String model = properties.getActiveChatModel();
        log.info("Assistant streaming route: requestId={} mode={} provider={} model={} difficulty={} reason={}",
                MDC.get("requestId"), mode, activeProvider, model, decision.difficulty(), decision.reason());
        try {
            ProviderAnswer answer = openAiProvider.generateStreaming(question, history, context, ownerId, deltaConsumer, cancelled);
            policyService.recordOpenAiSuccess();
            policyService.recordQueryHandled(ProcessingSource.OPENAI, elapsedMs(startedNs));
            return answer.withRoute(activeProvider, decision.difficulty().name(), decision.reason() + ";stream",
                    "ANSWER".equals(answer.status()) && context != null && !context.isBlank(),
                    "ANSWER".equals(answer.status()) ? 0.82 : 0.35);
        } catch (RuntimeException ex) {
            String errCode = extractErrorCode(ex);
            policyService.recordOpenAiFailure(errCode);
            policyService.recordFallback(errCode);
            log.warn("OpenAI streaming failed ({}); degrading gracefully to local extractive engine.", errCode);
            ProviderAnswer degraded = localEngine.answerLocally(question, context, errCode, true);
            if (deltaConsumer != null && degraded.answer() != null && !degraded.answer().isBlank()) {
                deltaConsumer.accept(degraded.answer());
            }
            policyService.recordQueryHandled(ProcessingSource.LOCAL_ENGINE, elapsedMs(startedNs));
            return degraded;
        }
    }

    private ProviderAnswer tryOllama(String question, String history, String context,
                                     com.hieu.edurepo.assistant.model.QuestionDifficulty difficulty,
                                     java.util.function.Consumer<String> deltaConsumer,
                                     java.util.function.BooleanSupplier cancelled) {
        if (ollamaProvider == null || !ollamaProvider.isEnabled() || !ollamaProvider.isHealthy()) {
            return null;
        }
        try {
            return ollamaProvider.generateStreaming(question, history, context, difficulty, deltaConsumer, cancelled);
        } catch (AssistantFailure af) {
            if ("CANCELLED".equals(af.code)) throw af;
            policyService.recordProviderError("ollama", af.code);
            log.warn("Ollama local model call failed ({}); continuing with configured fallback.", af.code);
            return null;
        } catch (RuntimeException ex) {
            policyService.recordProviderError("ollama", "OLLAMA_ERROR");
            log.warn("Ollama local model call failed: {}", ex.getMessage());
            return null;
        }
    }

    private static long elapsedMs(long startedNs) {
        return Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
    }

    private static String extractErrorCode(Throwable ex) {
        if (ex instanceof AssistantFailure failure && failure.code != null && !failure.code.isBlank()) {
            return failure.code;
        }
        String msg = ex != null && ex.getMessage() != null ? ex.getMessage().toLowerCase() : "";
        if (msg.contains("429") || msg.contains("rate")) return "OPENAI_RATE_LIMITED_429";
        if (msg.contains("timeout") || msg.contains("timed out")) return "OPENAI_TIMEOUT";
        if (msg.contains("502") || msg.contains("503")) return "OPENAI_UPSTREAM_5XX";
        if (msg.contains("401") || msg.contains("403")) return "OPENAI_AUTH_ERROR";
        return "OPENAI_UNAVAILABLE";
    }
}
