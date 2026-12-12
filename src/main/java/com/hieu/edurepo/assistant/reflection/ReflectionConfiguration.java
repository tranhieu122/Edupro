package com.hieu.edurepo.assistant.reflection;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Externalized and runtime-toggleable configuration for EduRepo Agent 7.0 – Phase 01: Reflection Agent.
 * Supports instant rollback by setting {@code app.assistant.reflection.enabled=false} or mode {@code OFF}.
 */
@Configuration
@ConfigurationProperties(prefix = "app.assistant.reflection")
public class ReflectionConfiguration {

    public static final int HARD_MAX_REVISIONS = 2;

    private volatile boolean enabled = true;
    private volatile ReflectionResult.ConfiguredMode mode = ReflectionResult.ConfiguredMode.AUTO;
    private volatile int maxRevisions = 2;
    private volatile long timeoutMs = 3500L;
    private volatile boolean llmSemanticEnabled = true;
    private volatile int maxExperienceEntries = 300;
    private volatile int maxAnswerCharsBeforeTrim = 2800;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public ReflectionResult.ConfiguredMode getMode() {
        return mode == null ? ReflectionResult.ConfiguredMode.AUTO : mode;
    }

    public void setMode(ReflectionResult.ConfiguredMode mode) {
        this.mode = mode == null ? ReflectionResult.ConfiguredMode.AUTO : mode;
    }

    public int getMaxRevisions() {
        return Math.max(0, Math.min(maxRevisions, HARD_MAX_REVISIONS));
    }

    public void setMaxRevisions(int maxRevisions) {
        this.maxRevisions = Math.max(0, Math.min(maxRevisions, HARD_MAX_REVISIONS));
    }

    public long getTimeoutMs() {
        return Math.max(300L, Math.min(timeoutMs, 15_000L));
    }

    public void setTimeoutMs(long timeoutMs) {
        this.timeoutMs = Math.max(300L, Math.min(timeoutMs, 15_000L));
    }

    public boolean isLlmSemanticEnabled() {
        return llmSemanticEnabled;
    }

    public void setLlmSemanticEnabled(boolean llmSemanticEnabled) {
        this.llmSemanticEnabled = llmSemanticEnabled;
    }

    public int getMaxExperienceEntries() {
        return Math.max(20, Math.min(maxExperienceEntries, 2000));
    }

    public void setMaxExperienceEntries(int maxExperienceEntries) {
        this.maxExperienceEntries = Math.max(20, Math.min(maxExperienceEntries, 2000));
    }

    public int getMaxAnswerCharsBeforeTrim() {
        return Math.max(600, Math.min(maxAnswerCharsBeforeTrim, 12_000));
    }

    public void setMaxAnswerCharsBeforeTrim(int maxAnswerCharsBeforeTrim) {
        this.maxAnswerCharsBeforeTrim = Math.max(600, Math.min(maxAnswerCharsBeforeTrim, 12_000));
    }
}
