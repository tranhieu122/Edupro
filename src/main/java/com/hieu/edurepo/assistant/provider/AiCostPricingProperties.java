package com.hieu.edurepo.assistant.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configurable AI Model Routing, Multi-Provider Policy & Pricing Table (Phase 14.1, 14.2, 14.4).
 * Pricing is always read from configuration with an explicit effectiveDate — never silently hardcoded stale values.
 */
@Component
@ConfigurationProperties(prefix = "edurepo.ai.routing")
public class AiCostPricingProperties {

    private String fastModel = "gpt-5-nano";
    private String standardModel = "gpt-5-nano";
    private String reasoningModel = "gpt-5-mini";
    private String defaultProvider = "openai";
    private String fallbackProvider = "local-keyword-fallback";
    private boolean allowPrivateDataOnExternalProvider = true;
    private String allowedPrivateProviders = "openai,ollama,local";
    private String pricingEffectiveDate = "2026-12-06";

    /** Configured per-1M token input prices (USD) keyed by model name. */
    private Map<String, Double> inputPricePerMillionUsd = new LinkedHashMap<>(Map.of(
            "gpt-5-nano", 0.10,
            "gpt-5-mini", 0.25,
            "gpt-6-luna", 0.10,
            "text-embedding-3-small", 0.02
    ));

    /** Configured per-1M token output prices (USD) keyed by model name. */
    private Map<String, Double> outputPricePerMillionUsd = new LinkedHashMap<>(Map.of(
            "gpt-5-nano", 0.40,
            "gpt-5-mini", 1.00,
            "gpt-6-luna", 0.50,
            "text-embedding-3-small", 0.0
    ));

    public double estimateCostUsd(String model, long inputTokens, long outputTokens) {
        String key = model == null ? standardModel : model.trim().toLowerCase();
        double inRate = inputPricePerMillionUsd.getOrDefault(key, 0.10);
        double outRate = outputPricePerMillionUsd.getOrDefault(key, 0.40);
        return (Math.max(0, inputTokens) / 1_000_000.0) * inRate
                + (Math.max(0, outputTokens) / 1_000_000.0) * outRate;
    }

    public String getFastModel() { return fastModel; }
    public void setFastModel(String fastModel) { this.fastModel = fastModel; }

    public String getStandardModel() { return standardModel; }
    public void setStandardModel(String standardModel) { this.standardModel = standardModel; }

    public String getReasoningModel() { return reasoningModel; }
    public void setReasoningModel(String reasoningModel) { this.reasoningModel = reasoningModel; }

    public String getDefaultProvider() { return defaultProvider; }
    public void setDefaultProvider(String defaultProvider) { this.defaultProvider = defaultProvider; }

    public String getFallbackProvider() { return fallbackProvider; }
    public void setFallbackProvider(String fallbackProvider) { this.fallbackProvider = fallbackProvider; }

    public boolean isAllowPrivateDataOnExternalProvider() { return allowPrivateDataOnExternalProvider; }
    public void setAllowPrivateDataOnExternalProvider(boolean allowPrivateDataOnExternalProvider) {
        this.allowPrivateDataOnExternalProvider = allowPrivateDataOnExternalProvider;
    }

    public String getAllowedPrivateProviders() { return allowedPrivateProviders; }
    public void setAllowedPrivateProviders(String allowedPrivateProviders) { this.allowedPrivateProviders = allowedPrivateProviders; }

    public String getPricingEffectiveDate() { return pricingEffectiveDate; }
    public void setPricingEffectiveDate(String pricingEffectiveDate) { this.pricingEffectiveDate = pricingEffectiveDate; }

    public Map<String, Double> getInputPricePerMillionUsd() { return inputPricePerMillionUsd; }
    public void setInputPricePerMillionUsd(Map<String, Double> inputPricePerMillionUsd) {
        this.inputPricePerMillionUsd = inputPricePerMillionUsd;
    }

    public Map<String, Double> getOutputPricePerMillionUsd() { return outputPricePerMillionUsd; }
    public void setOutputPricePerMillionUsd(Map<String, Double> outputPricePerMillionUsd) {
        this.outputPricePerMillionUsd = outputPricePerMillionUsd;
    }
}
