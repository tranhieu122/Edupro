package com.hieu.edurepo.assistant.metadata;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Cấu hình cho tính năng AI tự động phân tích và điền metadata học liệu khi đăng tải PDF.
 */
@Component
@ConfigurationProperties(prefix = "app.assistant.metadata-autofill")
public class AiMetadataProperties {

    private boolean enabled = true;
    private int maxChunks = 10;
    private long maxFileBytes = 50L * 1024 * 1024;
    private int maxPages = 200;
    private int maxExtractedChars = 500_000;
    private int maxTokenBudget = 8_000;
    private int maxChunkChars = 1_600;
    private int maxOutputTokens = 1_800;
    private int timeoutSeconds = 45;
    private int maxRetries = 1;
    private int retryBackoffMillis = 500;
    private int cacheTtlMinutes = 60;
    private int cacheMaxEntries = 300;
    private int jobTtlMinutes = 20;
    private int maxConcurrentJobs = 4;
    private String promptVersion = "metadata-autofill-v2-4majors";
    private double inputPricePerMillionUsd = 0.10;
    private double outputPricePerMillionUsd = 0.40;
    private boolean ocrEnabled = true;
    private String ocrBinaryPath = "tools/tesseract/tesseract.exe";
    private String ocrTessdataDir = "tools/tesseract/tessdata";
    private String ocrLanguage = "vie+eng";
    private int ocrMaxPages = 12;
    private int ocrDpi = 180;
    private int ocrPageTimeoutSeconds = 15;
    private int ocrTotalTimeoutSeconds = 60;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getMaxChunks() { return maxChunks; }
    public void setMaxChunks(int maxChunks) { this.maxChunks = Math.max(1, Math.min(50, maxChunks)); }

    public long getMaxFileBytes() { return maxFileBytes; }
    public void setMaxFileBytes(long maxFileBytes) { this.maxFileBytes = Math.max(1024 * 1024L, maxFileBytes); }

    public int getMaxPages() { return maxPages; }
    public void setMaxPages(int maxPages) { this.maxPages = Math.max(1, maxPages); }

    public int getMaxExtractedChars() { return maxExtractedChars; }
    public void setMaxExtractedChars(int maxExtractedChars) { this.maxExtractedChars = Math.max(10_000, maxExtractedChars); }

    public int getMaxTokenBudget() { return maxTokenBudget; }
    public void setMaxTokenBudget(int maxTokenBudget) { this.maxTokenBudget = Math.max(1_000, maxTokenBudget); }

    public int getMaxChunkChars() { return maxChunkChars; }
    public void setMaxChunkChars(int maxChunkChars) { this.maxChunkChars = Math.max(300, maxChunkChars); }

    public int getMaxOutputTokens() { return maxOutputTokens; }
    public void setMaxOutputTokens(int maxOutputTokens) { this.maxOutputTokens = Math.max(600, maxOutputTokens); }

    public int getTimeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = Math.max(5, timeoutSeconds); }

    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = Math.max(0, Math.min(3, maxRetries)); }

    public int getRetryBackoffMillis() { return retryBackoffMillis; }
    public void setRetryBackoffMillis(int retryBackoffMillis) { this.retryBackoffMillis = Math.max(50, retryBackoffMillis); }

    public int getCacheTtlMinutes() { return cacheTtlMinutes; }
    public void setCacheTtlMinutes(int cacheTtlMinutes) { this.cacheTtlMinutes = Math.max(1, cacheTtlMinutes); }

    public int getCacheMaxEntries() { return cacheMaxEntries; }
    public void setCacheMaxEntries(int cacheMaxEntries) { this.cacheMaxEntries = Math.max(10, cacheMaxEntries); }

    public int getJobTtlMinutes() { return jobTtlMinutes; }
    public void setJobTtlMinutes(int jobTtlMinutes) { this.jobTtlMinutes = Math.max(2, jobTtlMinutes); }

    public int getMaxConcurrentJobs() { return maxConcurrentJobs; }
    public void setMaxConcurrentJobs(int maxConcurrentJobs) { this.maxConcurrentJobs = Math.max(1, maxConcurrentJobs); }

    public String getPromptVersion() { return promptVersion; }
    public void setPromptVersion(String promptVersion) {
        this.promptVersion = (promptVersion == null || promptVersion.isBlank()) ? "metadata-autofill-v2-4majors" : promptVersion.trim();
    }

    public double getInputPricePerMillionUsd() { return inputPricePerMillionUsd; }
    public void setInputPricePerMillionUsd(double inputPricePerMillionUsd) { this.inputPricePerMillionUsd = Math.max(0.0, inputPricePerMillionUsd); }

    public double getOutputPricePerMillionUsd() { return outputPricePerMillionUsd; }
    public void setOutputPricePerMillionUsd(double outputPricePerMillionUsd) { this.outputPricePerMillionUsd = Math.max(0.0, outputPricePerMillionUsd); }

    public boolean isOcrEnabled() { return ocrEnabled; }
    public void setOcrEnabled(boolean ocrEnabled) { this.ocrEnabled = ocrEnabled; }

    public String getOcrBinaryPath() { return ocrBinaryPath; }
    public void setOcrBinaryPath(String ocrBinaryPath) { this.ocrBinaryPath = ocrBinaryPath; }

    public String getOcrTessdataDir() { return ocrTessdataDir; }
    public void setOcrTessdataDir(String ocrTessdataDir) { this.ocrTessdataDir = ocrTessdataDir; }

    public String getOcrLanguage() { return ocrLanguage; }
    public void setOcrLanguage(String ocrLanguage) { this.ocrLanguage = ocrLanguage; }

    public int getOcrMaxPages() { return ocrMaxPages; }
    public void setOcrMaxPages(int ocrMaxPages) { this.ocrMaxPages = Math.max(1, Math.min(30, ocrMaxPages)); }

    public int getOcrDpi() { return ocrDpi; }
    public void setOcrDpi(int ocrDpi) { this.ocrDpi = Math.max(100, Math.min(300, ocrDpi)); }

    public int getOcrPageTimeoutSeconds() { return ocrPageTimeoutSeconds; }
    public void setOcrPageTimeoutSeconds(int ocrPageTimeoutSeconds) { this.ocrPageTimeoutSeconds = Math.max(5, ocrPageTimeoutSeconds); }

    public int getOcrTotalTimeoutSeconds() { return ocrTotalTimeoutSeconds; }
    public void setOcrTotalTimeoutSeconds(int ocrTotalTimeoutSeconds) { this.ocrTotalTimeoutSeconds = Math.max(15, ocrTotalTimeoutSeconds); }

    public String chunkConfigFingerprint() {
        return "mc=" + maxChunks + ";mtb=" + maxTokenBudget + ";mcc=" + maxChunkChars + ";mp=" + maxPages;
    }
}
