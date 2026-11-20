package com.hieu.edurepo.assistant;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import com.hieu.edurepo.assistant.AssistantData.ProviderAnswer;

/**
 * Runtime ChatGenerationProvider. Mọi câu hỏi được hỗ trợ chỉ đi qua OpenAI;
 * không có fallback sang nhà cung cấp khác.
 */
@Primary
@Component
public class DelegatingChatProvider implements ChatGenerationProvider {
    private static final Logger log = LoggerFactory.getLogger(DelegatingChatProvider.class);
    private final AssistantProperties properties;
    private final OpenAiChatProvider openAiProvider;
    private final OllamaChatProvider ollamaProvider;
    private final AiRouterService router;

    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  AiRouterService router) {
        this(properties, openAiProvider, null, router);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public DelegatingChatProvider(AssistantProperties properties,
                                  OpenAiChatProvider openAiProvider,
                                  OllamaChatProvider ollamaProvider,
                                  AiRouterService router) {
        this.properties = properties;
        this.openAiProvider = openAiProvider;
        this.ollamaProvider = ollamaProvider;
        this.router = router;
    }

    @Override
    public ProviderAnswer generate(String question, String history, String context) {
        return generate(question, history, context, null);
    }

    @Override
    public ProviderAnswer generate(String question, String history, String context, Long ownerId) {
        AiRouterService.Decision decision = router.decide(question, context);
        if ("none".equals(decision.provider())) {
            return new ProviderAnswer("Câu hỏi này không phù hợp với phạm vi trợ lý học liệu. Vui lòng hỏi về nội dung trong các tài liệu đã được cung cấp.",
                    "CLARIFY", "none", decision.difficulty().name(), decision.reason(), false, 0.0);
        }
        boolean local = "ollama".equalsIgnoreCase(properties.getProvider());
        if (!local && !"openai".equalsIgnoreCase(properties.getProvider()))
            throw new AssistantFailure(503, "PROVIDER_CONFIG_INVALID", "Nhà cung cấp AI không hợp lệ.");
        String model = local ? properties.getOllamaModel() : properties.getOpenAiModel();
        log.info("Assistant provider route: requestId={} provider={} model={} difficulty={} reason={}",
                MDC.get("requestId"), local ? "ollama" : "openai", model, decision.difficulty(), decision.reason());
        if (local && ollamaProvider == null)
            throw new AssistantFailure(503, "PROVIDER_NOT_CONFIGURED", "Chưa cấu hình Ollama.");
        ChatGenerationProvider selected = local ? ollamaProvider : openAiProvider;
        ProviderAnswer answer = ownerId != null
                ? selected.generate(question, history, context, ownerId)
                : selected.generate(question, history, context);
        String routeReason = (answer.routeReason() != null && answer.routeReason().startsWith("tool_calls="))
                ? decision.reason() + "; " + answer.routeReason()
                : decision.reason();
        return answer.withRoute(local ? "ollama" : "openai", decision.difficulty().name(), routeReason,
                "ANSWER".equals(answer.status()) && context != null && !context.isBlank(),
                "ANSWER".equals(answer.status()) ? 0.82 : 0.35);
    }
}

