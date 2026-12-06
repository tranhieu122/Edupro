package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.orchestration.AiOrchestrationEngine.ExecutionPath;
import com.hieu.edurepo.assistant.orchestration.EnhancedIntent;
import com.hieu.edurepo.assistant.orchestration.MultiIntentClassifier;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Intelligent Model Routing & Multi-Provider Privacy Guard (Phase 14.1 & 14.2).
 * Selects the lowest-cost model tier that meets quality requirements, enforces privacy
 * boundaries for private documents, and provides controlled fallback when primary provider is unconfigured.
 */
@Service
public class IntelligentModelRouter {

    public enum ModelTier {
        NONE,
        FAST,
        STANDARD,
        REASONING
    }

    public record ModelRouteDecision(
            String provider,
            String model,
            ModelTier tier,
            boolean streamingSupported,
            boolean privacyCompliant,
            String fallbackProvider,
            String reason
    ) {}

    private final AiCostPricingProperties routingProperties;
    private final AssistantProperties assistantProperties;

    public IntelligentModelRouter(AiCostPricingProperties routingProperties, AssistantProperties assistantProperties) {
        this.routingProperties = routingProperties;
        this.assistantProperties = assistantProperties;
    }

    public ModelRouteDecision route(
            MultiIntentClassifier.ClassificationResult intent,
            ExecutionPath executionPath,
            boolean containsPrivateData,
            boolean streamingRequested
    ) {
        if (executionPath == ExecutionPath.MCP_DIRECT) {
            return new ModelRouteDecision(
                    "local-mcp-mysql", "none", ModelTier.NONE,
                    false, true, "none",
                    "Deterministic MySQL/MCP path (0 LLM tokens)"
            );
        }

        String primaryProvider = normalize(routingProperties.getDefaultProvider(), "openai");
        boolean providerReady = !"openai".equals(primaryProvider) || (assistantProperties != null && assistantProperties.ready());

        if (containsPrivateData && !isProviderAllowedForPrivateData(primaryProvider)) {
            return new ModelRouteDecision(
                    "local-fallback", "none", ModelTier.NONE,
                    false, true, "local-keyword-fallback",
                    "Privacy guard blocked private data from unapproved external provider: " + primaryProvider
            );
        }

        if (!providerReady) {
            return new ModelRouteDecision(
                    routingProperties.getFallbackProvider(), "keyword-fallback", ModelTier.NONE,
                    false, true, routingProperties.getFallbackProvider(),
                    "Primary provider unavailable; controlled fallback activated"
            );
        }

        ModelTier tier = chooseTier(intent, executionPath);
        String configuredBase = (assistantProperties != null && assistantProperties.getOpenAiModel() != null
                && !assistantProperties.getOpenAiModel().isBlank())
                ? assistantProperties.getOpenAiModel()
                : routingProperties.getStandardModel();

        String model = switch (tier) {
            case FAST -> nonBlank(routingProperties.getFastModel(), configuredBase);
            case REASONING -> nonBlank(routingProperties.getReasoningModel(), configuredBase);
            case STANDARD -> nonBlank(configuredBase, routingProperties.getStandardModel());
            case NONE -> "none";
        };

        boolean streamingSupported = streamingRequested && ("openai".equals(primaryProvider) || "ollama".equals(primaryProvider));
        String reason = "complexity=" + intent.complexityScore()
                + ", primaryIntent=" + intent.primaryIntent()
                + ", path=" + executionPath;

        return new ModelRouteDecision(
                primaryProvider, model, tier, streamingSupported, true,
                routingProperties.getFallbackProvider(), reason
        );
    }

    public boolean isProviderAllowedForPrivateData(String provider) {
        String norm = normalize(provider, "");
        if ("local".equals(norm) || "ollama".equals(norm) || "local-fallback".equals(norm) || "local-mcp-mysql".equals(norm)) {
            return true;
        }
        if (!routingProperties.isAllowPrivateDataOnExternalProvider()) {
            return false;
        }
        Set<String> allowed = Arrays.stream(nonBlank(routingProperties.getAllowedPrivateProviders(), "").split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        return allowed.contains(norm);
    }

    private ModelTier chooseTier(MultiIntentClassifier.ClassificationResult intent, ExecutionPath path) {
        if (intent.primaryIntent() == EnhancedIntent.CASUAL_CHAT && intent.secondaryIntents().isEmpty()) {
            return ModelTier.FAST;
        }
        if (path == ExecutionPath.WEB_RESEARCH
                || intent.primaryIntent() == EnhancedIntent.SCIENTIFIC_RESEARCH
                || intent.primaryIntent() == EnhancedIntent.CODE_ANALYSIS
                || intent.complexityScore() >= 8) {
            return ModelTier.REASONING;
        }
        if (intent.complexityScore() <= 3 && !intent.requiresRag()) {
            return ModelTier.FAST;
        }
        return ModelTier.STANDARD;
    }

    private String normalize(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim().toLowerCase(Locale.ROOT);
    }

    private String nonBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }
}
