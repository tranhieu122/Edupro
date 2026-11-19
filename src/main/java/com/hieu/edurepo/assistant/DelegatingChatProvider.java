package com.hieu.edurepo.assistant;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.hieu.edurepo.assistant.AssistantData.ProviderAnswer;

/**
 * Primary ChatGenerationProvider điều phối động giữa OpenAI (ChatGPT) và Gemini
 * dựa trên cấu hình app.assistant.provider trong application.properties và .env.
 */
@Primary
@Component
public class DelegatingChatProvider implements ChatGenerationProvider {
    private static final Logger log = LoggerFactory.getLogger(DelegatingChatProvider.class);
    private final AssistantProperties properties;
    private final OpenAiChatProvider openAiProvider;
    private final GeminiChatProvider geminiProvider;
    private final AiRouterService router;

    @Autowired
    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  GeminiChatProvider geminiProvider,
                                  AiRouterService router) {
        this.properties = properties;
        this.openAiProvider = openAiProvider;
        this.geminiProvider = geminiProvider;
        this.router = router;
    }

    /** Backward-compatible constructor for lightweight unit tests and integrations. */
    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  GeminiChatProvider geminiProvider) {
        this(properties, openAiProvider, geminiProvider,
                new AiRouterService(new QuestionClassificationService()));
    }

    @Override
    public ProviderAnswer generate(String question, String history, String context) {
        if (!properties.isRouterEnabled()) {
            String configured = "openai".equalsIgnoreCase(properties.getProvider()) ? "openai" : "gemini";
            ProviderAnswer answer = "openai".equals(configured)
                    ? openAiProvider.generate(question, history, context)
                    : geminiProvider.generate(question, history, context);
            return answer.withRoute(configured, "UNKNOWN", "router disabled by configuration", false, 0.0);
        }
        AiRouterService.Decision decision = router.decide(question, context);
        if ("none".equals(decision.provider())) {
            return new ProviderAnswer("Câu hỏi này không phù hợp với phạm vi trợ lý học liệu. Vui lòng hỏi về nội dung trong các tài liệu đã được cung cấp.",
                    "CLARIFY", "none", decision.difficulty().name(), decision.reason(), false, 0.0);
        }
        boolean configuredOpenAi = !properties.getOpenAiApiKey().isBlank();
        boolean configuredGemini = !properties.getApiKey().isBlank();

        // app.assistant.provider is the administrator's selected credential/model pair.
        // The difficulty router may classify the request, but it must not silently switch
        // to another provider merely because a second (possibly stale) key is present.
        // That previously made a valid OpenAI setup fail with PROVIDER_AUTH when a simple
        // question such as "Spring Boot là gì?" was routed to Gemini.
        String configuredPrimary = "openai".equalsIgnoreCase(properties.getProvider()) ? "openai" : "gemini";
        String preferred = configuredPrimary;
        if ("openai".equals(preferred) && !configuredOpenAi && configuredGemini) preferred = "gemini";
        else if ("gemini".equals(preferred) && !configuredGemini && configuredOpenAi) preferred = "openai";
        String model = "openai".equals(preferred) ? properties.getOpenAiModel() : properties.getModel();
        log.info("Assistant provider route: requestId={} provider={} model={} difficulty={} reason={}",
                MDC.get("requestId"), preferred, model, decision.difficulty(), decision.reason());
        try {
            ProviderAnswer answer = "openai".equals(preferred)
                    ? openAiProvider.generate(question, history, context)
                    : geminiProvider.generate(question, history, context);
            return answer.withRoute(preferred, decision.difficulty().name(), decision.reason(),
                    "ANSWER".equals(answer.status()) && context != null && !context.isBlank(),
                    "ANSWER".equals(answer.status()) ? 0.82 : 0.35);
        } catch (AssistantFailure first) {
            String fallback = "openai".equals(preferred) ? "gemini" : "openai";
            boolean available = "openai".equals(fallback) ? configuredOpenAi : configuredGemini;
            log.warn("Assistant provider failure: requestId={} provider={} code={} status={} fallback={} available={}",
                    MDC.get("requestId"), preferred, first.code, first.status, fallback, available);
            if (!available || !(first.status == 429 || first.status >= 500)) throw first;
            try {
                ProviderAnswer answer = "openai".equals(fallback)
                        ? openAiProvider.generate(question, history, context)
                        : geminiProvider.generate(question, history, context);
                return answer.withRoute(fallback, decision.difficulty().name(),
                        decision.reason() + "; fallback after " + preferred + " failure",
                        "ANSWER".equals(answer.status()) && context != null && !context.isBlank(),
                        "ANSWER".equals(answer.status()) ? 0.70 : 0.25);
            } catch (AssistantFailure fallbackFailure) {
                // Fallback is best-effort. A stale secondary credential must not replace
                // the selected provider's real transient failure with a misleading
                // PROVIDER_AUTH response (for example Gemini 503 followed by OpenAI 401).
                log.warn("Assistant fallback failure: requestId={} provider={} code={} status={}; preserving primaryCode={}",
                        MDC.get("requestId"), fallback, fallbackFailure.code,
                        fallbackFailure.status, first.code);
                throw first;
            }
        }
    }
}

