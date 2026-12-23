package com.hieu.edurepo.assistant.skydive;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.math.BigDecimal;
import java.nio.file.Path;

@Component
public class SkydiveFallbackProperties {
    @Value("${SKYDIVE_OPENAI_API_KEY:}") private String openAiApiKey = "";
    String openAiApiKey() { return openAiApiKey; }
    public void setOpenAiApiKey(String value) { openAiApiKey = value == null ? "" : value.trim(); }
    @Value("${SKYDIVE_FALLBACK_ENABLED:true}") boolean enabled = true;
    @Value("${SKYDIVE_OPENAI_DAILY_BUDGET_USD:1.00}") BigDecimal dailyBudget = new BigDecimal("1.00");
    @Value("${SKYDIVE_GEMINI_COOLDOWN_SECONDS:60}") long cooldownSeconds = 60;
    @Value("${SKYDIVE_MAX_OUTPUT_TOKENS:1800}") int maxOutput = 1800;
    @Value("${SKYDIVE_PROVIDER_MAX_ATTEMPTS:2}") int attempts = 2;
    @Value("${SKYDIVE_PROVIDER_TIMEOUT_SECONDS:30}") int timeoutSeconds = 30;
    @Value("${SKYDIVE_OPENAI_INPUT_USD_PER_MILLION:0.10}") BigDecimal inputPrice = new BigDecimal("0.10");
    @Value("${SKYDIVE_OPENAI_OUTPUT_USD_PER_MILLION:0.50}") BigDecimal outputPrice = new BigDecimal("0.50");
    @Value("${SKYDIVE_BUDGET_FILE:.data/skydive-openai-budget.json}") Path budgetFile = Path.of(".data/skydive-openai-budget.json");
}
