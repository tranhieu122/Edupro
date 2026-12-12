package com.hieu.edurepo.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * Cấu hình giới hạn và OpenAI provider của chatbot.
 * API key chỉ đọc từ biến môi trường hoặc .env, không ghi trong mã nguồn.
 * Các giới hạn bảo vệ bộ nhớ, thời gian, chi phí và lượng dữ liệu gửi ra ngoài.
 */
@Component
@ConfigurationProperties(prefix = "app.assistant")
public class AssistantProperties {
    private static final List<Path> DOT_ENV_CANDIDATES = List.of(
            Path.of(".env"),
            Path.of("EduRepo", ".env")
    );
    private boolean enabled = true;
    private boolean queryRecoveryEnabled = true;
    private String chatProvider = "auto";
    private String geminiApiKey = "";
    private String geminiApiKeys = "";
    private final java.util.concurrent.ConcurrentHashMap<String, Long> geminiKeyCooldownUntilMs = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger geminiKeyCursor = new java.util.concurrent.atomic.AtomicInteger();
    private String geminiModel = "gemini-3.5-flash-lite";
    private String geminiBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai";
    private String openAiApiKey = "";
    private volatile long lastDotEnvModifiedMs = currentDotEnvMaxModifiedMs();
    private volatile long lastDotEnvCheckAtMs = System.currentTimeMillis();
    private String openAiModel = "gpt-5-nano";
    private String openAiBaseUrl = "https://api.openai.com/v1";
    private int timeoutSeconds = 45;
    private int maxConcurrent = 5;
    private int requestsPerMinute = 30;
    private int reviewerRequestsPerMinute = 30;
    // 0 disables EduRepo's per-user throttle for administrators.
    private int adminRequestsPerMinute = 0;
    private int maxOpenAiCallsPerWorkflow = 4;
    private int maxToolRounds = 2;
    private int maxWorkflowInputTokens = 24000;
    private int adminMaxWorkflowInputTokens = 32000;
    private int maxQuestionChars = 2000;
    private int maxHistoryChars = 4000;
    private int maxHistoryTurns = 3;
    private int conversationalHistoryTurns = 6;
    private int conversationalHistoryChars = 4000;
    private int maxContextChars = 12000;
    private int maxContextTokensBudget = 3200;
    private int adminMaxContextTokensBudget = 6000;
    private int maxChunksPerAnswer = 5;
    private int maxChunkCharsSent = 1400;
    private int maxAdditionalSearchResults = 4;
    private int maxToolCallsPerTurn = 2;
    private int maxToolOutputChars = 2400;
    private int retrievalTimeoutMillis = 5000;
    private int toolTimeoutSeconds = 5;
    private int maxOutputTokens = 2048;
    private int adminMaxOutputTokens = 4096;
    private int maxProviderAttempts = 2;
    private int retryBackoffMillis = 400;
    private int chunkChars = 1800;
    private int overlapChars = 180;
    private long maxFileBytes = 20 * 1024 * 1024;
    private int maxPages = 200;
    private int maxExtractedChars = 500000;
    private int extractionSeconds = 40;
    private boolean workerEnabled = true;
    private String retrievalMode = "HYBRID";
    private double keywordWeight = 0.30;
    private double semanticWeight = 0.70;
    private int topK = 8;
    private double minScore = 0.35;
    private double minSimilarityScore = 0.35;
    private int maxRetrievalDocuments = 3;
    private boolean embeddingEnabled = true;
    private String embeddingModel = "text-embedding-3-small";
    private int embeddingDimensions = 768;
    private int embeddingBatchSize = 16;
    private int embeddingTimeoutSeconds = 10;
    private int embeddingMaxConcurrent = 2;
    private int embeddingMaxInputChars = 8000;
    private boolean embeddingQueryCacheEnabled = true;
    private int embeddingQueryCacheMaxEntries = 256;
    private int embeddingQueryCacheTtlMinutes = 10;
    private boolean routerEnabled = true;
    private int fallbackAttempts = 1;
    private boolean translateEnabled = true;
    private String translateBaseUrl = "http://localhost:5000";
    private int translateTimeoutSeconds = 30;
    private int translateMaxConcurrent = 2;
    private int translateMaxChars = 5000;
    private int translateCacheTtlMinutes = 30;
    private int translateCacheMaxEntries = 500;
    private int rubricMaxChunks = 15;
    private int rubricMaxCharsPerChunk = 1000;
    private int rubricMaxTotalContextChars = 18000;
    private int rubricMinChunkChars = 80;
    private Double rubricInputPricePerMillionUsd = null;
    private Double rubricOutputPricePerMillionUsd = null;
    private String rubricPricingVersion = "";
    private String rubricPricingModel = "";
    private int reviewComparisonMaxChars = 2400;
    private int reviewComparisonMaxChunks = 3;
    private int reviewComparisonMaxCharsPerChunk = 600;
    private int reviewReanalyzeMaxPerWindow = 3;
    private int reviewReanalyzeWindowMinutes = 60;
    private String processingMode = "HYBRID";
    private String embeddingProviderMode = "LOCAL";
    private boolean localEmbeddingEnabled = true;
    private int localEmbeddingMaxConcurrent = 4;
    private boolean localEmbeddingWarmupEnabled = true;
    private String localEmbeddingOnnxPath = "";
    private String localEmbeddingExpectedSha256 = "";
    private int circuitBreakerFailureThreshold = 4;
    private int circuitBreakerOpenSeconds = 45;
    // Advanced RAG 5.0 Feature Flags & Bounded Controls
    private boolean adaptiveRetrievalEnabled = true;
    private boolean queryDecompositionEnabled = true;
    private boolean rrfEnabled = true;
    private int rrfK = 60;
    private boolean localRerankingEnabled = true;
    private boolean correctiveRetrievalEnabled = true;
    private int maxCorrectiveAttempts = 1;
    private boolean contextCompressionEnabled = true;
    private boolean answerVerificationEnabled = true;
    private boolean incrementalIndexingEnabled = true;
    private boolean parentChildExpansionEnabled = true;
    private int maxSubQueries = 4;
    // AI Agent & Intelligent Tool Calling 6.0 Feature Flags (never disables mandatory security checks)
    private boolean agentEnabled = true;
    private boolean toolCallingEnabled = true;
    private boolean localToolExecutionEnabled = true;
    private boolean multiToolExecutionEnabled = true;
    private boolean parallelExecutionEnabled = true;
    private boolean toolResultCacheEnabled = true;
    private boolean confirmationGateEnabled = true;
    private boolean agentExecutionTraceEnabled = true;
    private int agentMaxToolCalls = 6;
    private int agentMaxPlanningIterations = 3;
    // Local AI Training & Ollama Multi-Model Routing (Giai đoạn 8-10)
    private boolean ollamaEnabled = false;
    private String ollamaBaseUrl = "http://127.0.0.1:11434";
    private String ollamaEduRepoModel = "edurepo-ai:v1";
    private String ollamaGeneralModel = "qwen3.5:4b";
    private String ollamaEmbeddingModel = "nomic-embed-text:latest";
    private int ollamaTimeoutSeconds = 45;
    private boolean ollamaFallbackToOpenAi = true;
    private String localTrainerDir = "local-trainer";
    private Mcp mcp = new Mcp();

    public static class Mcp {
        private boolean enabled = true;
        private boolean embeddedServerEnabled = true;
        private String serverUrl = "";
        private int port = 0;
        private int timeoutSeconds = 5;
        private String sharedSecret = "";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public boolean isEmbeddedServerEnabled() { return embeddedServerEnabled; }
        public void setEmbeddedServerEnabled(boolean embeddedServerEnabled) { this.embeddedServerEnabled = embeddedServerEnabled; }
        public String getServerUrl() { return serverUrl; }
        public void setServerUrl(String serverUrl) { this.serverUrl = serverUrl == null ? "" : serverUrl.trim(); }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = Math.max(0, Math.min(65535, port)); }
        public int getTimeoutSeconds() { return timeoutSeconds; }
        public void setTimeoutSeconds(int timeoutSeconds) { this.timeoutSeconds = Math.max(1, Math.min(30, timeoutSeconds)); }
        public String getSharedSecret() { return sharedSecret; }
        public void setSharedSecret(String sharedSecret) { this.sharedSecret = sharedSecret == null ? "" : sharedSecret.trim(); }
    }

    public Mcp getMcp() { return mcp; }
    public void setMcp(Mcp mcp) { this.mcp = mcp != null ? mcp : new Mcp(); }

    public boolean isQueryRecoveryEnabled() { return queryRecoveryEnabled; }
    public void setQueryRecoveryEnabled(boolean enabled) { queryRecoveryEnabled = enabled; }

    public boolean ready() {
        refreshFromDotEnvIfModified();
        return enabled && !getActiveChatApiKey().isBlank() && !getActiveChatModel().isBlank();
    }

    public String getChatProvider() { return chatProvider; }
    public void setChatProvider(String chatProvider) {
        if (chatProvider == null || chatProvider.isBlank()) { this.chatProvider = "auto"; return; }
        String norm = chatProvider.trim().toLowerCase(Locale.ROOT);
        this.chatProvider = ("gemini".equals(norm) || "openai".equals(norm) || "auto".equals(norm)) ? norm : "auto";
    }

    public String getGeminiApiKey() {
        refreshFromDotEnvIfModified();
        return geminiApiKey;
    }
    public void setGeminiApiKey(String geminiApiKey) {
        this.geminiApiKey = geminiApiKey == null ? "" : geminiApiKey.trim();
        this.lastDotEnvModifiedMs = currentDotEnvMaxModifiedMs();
        this.lastDotEnvCheckAtMs = System.currentTimeMillis();
    }
    public String getGeminiApiKeys() { return geminiApiKeys; }
    public void setGeminiApiKeys(String value) { this.geminiApiKeys = value == null ? "" : value.trim(); }

    /** Tất cả key Gemini hợp lệ (GEMINI_API_KEY + GEMINI_API_KEYS), đã khử trùng lặp. */
    public List<String> getGeminiKeyPool() {
        java.util.LinkedHashSet<String> pool = new java.util.LinkedHashSet<>();
        if (geminiApiKey != null && !geminiApiKey.isBlank()) pool.add(geminiApiKey.trim());
        if (geminiApiKeys != null) {
            for (String part : geminiApiKeys.split("[,;\\s]+")) {
                if (!part.isBlank()) pool.add(part.trim());
            }
        }
        return List.copyOf(pool);
    }

    /** Chọn key Gemini kế tiếp theo vòng tròn, bỏ qua key đang bị khóa tạm do 429/401. */
    public String pickGeminiKey() {
        List<String> pool = getGeminiKeyPool();
        if (pool.isEmpty()) return "";
        long now = System.currentTimeMillis();
        int start = Math.floorMod(geminiKeyCursor.get(), pool.size());
        for (int i = 0; i < pool.size(); i++) {
            String candidate = pool.get((start + i) % pool.size());
            Long until = geminiKeyCooldownUntilMs.get(candidate);
            if (until == null || until <= now) return candidate;
        }
        return pool.get(start);
    }

    /** Đánh dấu key bị giới hạn/lỗi để tạm bỏ qua và xoay sang key khác. */
    public void markGeminiKeyFailed(String key, long cooldownMs) {
        if (key == null || key.isBlank()) return;
        geminiKeyCooldownUntilMs.put(key, System.currentTimeMillis() + Math.max(1000L, cooldownMs));
        geminiKeyCursor.incrementAndGet();
    }

    /** Key Gemini khác còn khả dụng (không phải key vừa lỗi, không đang bị khóa tạm). */
    public String nextAvailableGeminiKey(String failedKey) {
        long now = System.currentTimeMillis();
        for (String candidate : getGeminiKeyPool()) {
            if (candidate.equals(failedKey)) continue;
            Long until = geminiKeyCooldownUntilMs.get(candidate);
            if (until == null || until <= now) return candidate;
        }
        return null;
    }

    public String getGeminiModel() { return geminiModel; }
    public void setGeminiModel(String geminiModel) { this.geminiModel = geminiModel == null ? "" : geminiModel.trim(); }
    public String getGeminiBaseUrl() { return geminiBaseUrl; }
    public void setGeminiBaseUrl(String geminiBaseUrl) { this.geminiBaseUrl = geminiBaseUrl == null ? "" : geminiBaseUrl.trim(); }

    public boolean isGeminiConfigured() {
        return !getGeminiKeyPool().isEmpty()
                && geminiModel != null && !geminiModel.isBlank()
                && geminiBaseUrl != null && !geminiBaseUrl.isBlank();
    }

    public boolean isOpenAiConfigured() {
        return openAiApiKey != null && !openAiApiKey.isBlank()
                && openAiModel != null && !openAiModel.isBlank()
                && openAiBaseUrl != null && !openAiBaseUrl.isBlank();
    }

    public boolean useGeminiForChat() {
        refreshFromDotEnvIfModified();
        if ("openai".equalsIgnoreCase(chatProvider)) return false;
        if ("gemini".equalsIgnoreCase(chatProvider)) return isGeminiConfigured();
        return isGeminiConfigured();
    }

    public boolean canFallbackFromGeminiToOpenAi() {
        return "auto".equalsIgnoreCase(chatProvider) && isGeminiConfigured() && isOpenAiConfigured();
    }

    public String getActiveChatApiKey() {
        return useGeminiForChat() ? pickGeminiKey() : openAiApiKey;
    }

    public String getActiveChatModel() {
        return useGeminiForChat() ? geminiModel : openAiModel;
    }

    public String getActiveChatBaseUrl() {
        return useGeminiForChat() ? geminiBaseUrl : openAiBaseUrl;
    }

    public String getActiveChatProviderName() {
        return useGeminiForChat() ? "Gemini" : "OpenAI";
    }

    public String getOpenAiApiKey() {
        refreshFromDotEnvIfModified();
        return openAiApiKey;
    }
    public void setOpenAiApiKey(String openAiApiKey) {
        this.openAiApiKey = openAiApiKey == null ? "" : openAiApiKey.trim();
        this.lastDotEnvModifiedMs = currentDotEnvMaxModifiedMs();
        this.lastDotEnvCheckAtMs = System.currentTimeMillis();
    }

    /**
     * Tự động nạp lại OPENAI_API_KEY từ tệp .env trên đĩa nếu tệp .env vừa được cập nhật sau khi ứng dụng khởi động.
     * Không áp dụng cho môi trường test cục bộ (127.0.0.1 / localhost hoặc test key).
     */
    public boolean refreshFromDotEnvIfModified() {
        long now = System.currentTimeMillis();
        if (now - lastDotEnvCheckAtMs < 2000L) {
            return false;
        }
        lastDotEnvCheckAtMs = now;
        if (!isRealOpenAiEndpoint() || isTestKey(this.openAiApiKey)) {
            return false;
        }
        long currentMod = currentDotEnvMaxModifiedMs();
        if (currentMod > lastDotEnvModifiedMs) {
            lastDotEnvModifiedMs = currentMod;
            return reloadApiKeyFromDotEnvFile(this.openAiApiKey);
        }
        return false;
    }

    /**
     * Khi gặp lỗi 401/403 từ api.openai.com (ví dụ biến môi trường cũ trong cmd/shell đè lên tệp .env mới),
     * thử đọc lại trực tiếp từ tệp .env trên đĩa. Nếu có khóa khác hợp lệ thì cập nhật ngay trong bộ nhớ.
     */
    public synchronized boolean tryReloadApiKeyFromDotEnvOnAuthError(String failedKey) {
        if (!isRealOpenAiEndpoint() || isTestKey(failedKey)) {
            return false;
        }
        lastDotEnvModifiedMs = currentDotEnvMaxModifiedMs();
        lastDotEnvCheckAtMs = System.currentTimeMillis();
        return reloadApiKeyFromDotEnvFile(failedKey);
    }

    private boolean isRealOpenAiEndpoint() {
        boolean openAiReal = openAiBaseUrl != null && openAiBaseUrl.toLowerCase(Locale.ROOT).contains("api.openai.com");
        boolean geminiReal = geminiBaseUrl != null && geminiBaseUrl.toLowerCase(Locale.ROOT).contains("generativelanguage.googleapis.com");
        return openAiReal || geminiReal;
    }

    private static boolean isTestKey(String key) {
        if (key == null) return false;
        String lower = key.toLowerCase(Locale.ROOT);
        return lower.startsWith("test-") || lower.startsWith("sk-secret-test") || lower.equals("bad-key");
    }

    private static long currentDotEnvMaxModifiedMs() {
        long max = 0L;
        for (Path candidate : DOT_ENV_CANDIDATES) {
            try {
                if (Files.isRegularFile(candidate)) {
                    long mod = Files.getLastModifiedTime(candidate).toMillis();
                    if (mod > max) max = mod;
                }
            } catch (Exception ignored) {
            }
        }
        return max;
    }

    private synchronized boolean reloadApiKeyFromDotEnvFile(String previousKey) {
        Path bestFile = null;
        long bestMod = -1L;
        for (Path candidate : DOT_ENV_CANDIDATES) {
            try {
                if (Files.isRegularFile(candidate)) {
                    long mod = Files.getLastModifiedTime(candidate).toMillis();
                    if (mod > bestMod) {
                        bestMod = mod;
                        bestFile = candidate;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (bestFile == null) return false;
        try (Reader reader = Files.newBufferedReader(bestFile, StandardCharsets.UTF_8)) {
            Properties props = new Properties();
            props.load(reader);
            boolean updated = false;
            String rawKey = props.getProperty("OPENAI_API_KEY");
            if (rawKey != null) {
                String cleaned = stripQuotes(rawKey);
                if (!cleaned.isBlank() && !cleaned.equals(this.openAiApiKey) && !cleaned.equals(previousKey)) {
                    this.openAiApiKey = cleaned;
                    updated = true;
                }
            }
            String rawGeminiKey = props.getProperty("GEMINI_API_KEY");
            if (rawGeminiKey != null) {
                String cleaned = stripQuotes(rawGeminiKey);
                if (!cleaned.equals(this.geminiApiKey)) {
                    this.geminiApiKey = cleaned;
                    updated = true;
                }
            }
            String rawGeminiKeys = props.getProperty("GEMINI_API_KEYS");
            if (rawGeminiKeys != null) {
                String cleaned = stripQuotes(rawGeminiKeys);
                if (!cleaned.equals(this.geminiApiKeys)) {
                    this.geminiApiKeys = cleaned;
                    updated = true;
                }
            }
            String rawGeminiModel = props.getProperty("GEMINI_MODEL");
            if (rawGeminiModel != null) {
                String cleaned = stripQuotes(rawGeminiModel);
                if (!cleaned.isBlank() && !cleaned.equals(this.geminiModel)) {
                    this.geminiModel = cleaned;
                    updated = true;
                }
            }
            String rawProvider = props.getProperty("ASSISTANT_CHAT_PROVIDER");
            if (rawProvider != null) {
                setChatProvider(stripQuotes(rawProvider));
            }
            return updated;
        } catch (Exception ignored) {
        }
        return false;
    }

    private static String stripQuotes(String raw) {
        String cleaned = raw == null ? "" : raw.trim();
        if ((cleaned.startsWith("\"") && cleaned.endsWith("\""))
                || (cleaned.startsWith("'") && cleaned.endsWith("'"))) {
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        }
        return cleaned;
    }
    public String getOpenAiModel() { return openAiModel; }
    public void setOpenAiModel(String openAiModel) { this.openAiModel = openAiModel == null ? "" : openAiModel.trim(); }
    public String getOpenAiBaseUrl() { return openAiBaseUrl; }
    public void setOpenAiBaseUrl(String openAiBaseUrl) { this.openAiBaseUrl = openAiBaseUrl == null ? "" : openAiBaseUrl.trim(); }
    public boolean isEnabled() {return enabled;}
    public void setEnabled(boolean value) {this.enabled=value;}
    public int getTimeoutSeconds() {return timeoutSeconds;}
    public void setTimeoutSeconds(int value) {this.timeoutSeconds=Math.max(1, Math.min(120, value));}
    public int getMaxConcurrent() {return maxConcurrent;}
    public void setMaxConcurrent(int value) {this.maxConcurrent=value;}
    public int getRequestsPerMinute() {return requestsPerMinute;}
    public void setRequestsPerMinute(int value) {this.requestsPerMinute=value;}
    public int getReviewerRequestsPerMinute() { return reviewerRequestsPerMinute; }
    public void setReviewerRequestsPerMinute(int value) { reviewerRequestsPerMinute = Math.max(1, value); }
    public int getAdminRequestsPerMinute() { return adminRequestsPerMinute; }
    public void setAdminRequestsPerMinute(int value) { adminRequestsPerMinute = Math.max(0, value); }
    public int getMaxOpenAiCallsPerWorkflow() { return maxOpenAiCallsPerWorkflow; }
    public void setMaxOpenAiCallsPerWorkflow(int value) { maxOpenAiCallsPerWorkflow = Math.clamp(value, 1, 12); }
    public int getMaxToolRounds() { return maxToolRounds; }
    public void setMaxToolRounds(int value) { maxToolRounds = Math.clamp(value, 0, 8); }
    public int getMaxWorkflowInputTokens() { return maxWorkflowInputTokens; }
    public void setMaxWorkflowInputTokens(int value) { maxWorkflowInputTokens = Math.clamp(value, 1000, 100000); }
    public int getAdminMaxWorkflowInputTokens() { return adminMaxWorkflowInputTokens; }
    public void setAdminMaxWorkflowInputTokens(int value) { adminMaxWorkflowInputTokens = Math.clamp(value, 1000, 100000); }
    public int getMaxQuestionChars() {return maxQuestionChars;}
    public void setMaxQuestionChars(int value) {this.maxQuestionChars=Math.max(100, Math.min(2000, value));}
    public int getMaxHistoryChars() {return maxHistoryChars;}
    public void setMaxHistoryChars(int value) {this.maxHistoryChars=Math.max(0, Math.min(16000, value));}
    public int getMaxHistoryTurns() {return maxHistoryTurns;}
    public void setMaxHistoryTurns(int value) {this.maxHistoryTurns=Math.max(0, Math.min(10, value));}
    public int getConversationalHistoryTurns() { return conversationalHistoryTurns; }
    public void setConversationalHistoryTurns(int value) { conversationalHistoryTurns = Math.max(1, Math.min(6, value)); }
    public int getConversationalHistoryChars() { return conversationalHistoryChars; }
    public void setConversationalHistoryChars(int value) { conversationalHistoryChars = Math.max(200, Math.min(8000, value)); }
    public int getMaxContextChars() {return maxContextChars;}
    public void setMaxContextChars(int value) {this.maxContextChars=Math.max(100, Math.min(32000, value));}
    public int getMaxContextTokensBudget() {return maxContextTokensBudget;}
    public void setMaxContextTokensBudget(int value) {this.maxContextTokensBudget=Math.max(50, Math.min(12000, value));}
    public int getAdminMaxContextTokensBudget() {return adminMaxContextTokensBudget;}
    public void setAdminMaxContextTokensBudget(int value) {this.adminMaxContextTokensBudget=Math.max(50, Math.min(12000, value));}
    public int getMaxChunksPerAnswer() {return maxChunksPerAnswer;}
    public void setMaxChunksPerAnswer(int value) {this.maxChunksPerAnswer=Math.max(1, Math.min(10, value));}
    public int getMaxChunkCharsSent() {return maxChunkCharsSent;}
    public void setMaxChunkCharsSent(int value) {this.maxChunkCharsSent=Math.max(120, Math.min(4000, value));}
    public int getMaxAdditionalSearchResults() {return maxAdditionalSearchResults;}
    public void setMaxAdditionalSearchResults(int value) {this.maxAdditionalSearchResults=Math.max(1, Math.min(8, value));}
    public int getMaxToolCallsPerTurn() {return maxToolCallsPerTurn;}
    public void setMaxToolCallsPerTurn(int value) {this.maxToolCallsPerTurn=Math.max(0, Math.min(4, value));}
    public int getMaxToolOutputChars() {return maxToolOutputChars;}
    public void setMaxToolOutputChars(int value) {this.maxToolOutputChars=Math.max(200, Math.min(8000, value));}
    public int getRetrievalTimeoutMillis() {return retrievalTimeoutMillis;}
    public void setRetrievalTimeoutMillis(int value) {this.retrievalTimeoutMillis=Math.max(200, Math.min(30000, value));}
    public int getToolTimeoutSeconds() {return toolTimeoutSeconds;}
    public void setToolTimeoutSeconds(int value) {this.toolTimeoutSeconds=Math.max(1, Math.min(20, value));}
    public int getMaxOutputTokens() {return maxOutputTokens;}
    public void setMaxOutputTokens(int value) {this.maxOutputTokens=Math.max(128, Math.min(16384, value));}
    public int getAdminMaxOutputTokens() {return adminMaxOutputTokens;}
    public void setAdminMaxOutputTokens(int value) {this.adminMaxOutputTokens=Math.max(128, Math.min(16384, value));}

    /**
     * Ước lượng thận trọng số token từ độ dài chuỗi (không phải bộ đếm tokenizer chính xác).
     * Với tiếng Việt có dấu + thuật ngữ kỹ thuật trên chuẩn tokenizer OpenAI (o200k_base),
     * tỷ lệ ~3.2 ký tự/token giúp kiểm soát ngân sách ngữ cảnh an toàn mà không cần thêm thư viện nặng.
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return (int) Math.ceil(text.length() / 3.2);
    }
    public int getMaxProviderAttempts() {return maxProviderAttempts;}
    public void setMaxProviderAttempts(int value) {this.maxProviderAttempts=Math.max(1, Math.min(2, value));}
    public int getRetryBackoffMillis() {return retryBackoffMillis;}
    public void setRetryBackoffMillis(int value) {this.retryBackoffMillis=Math.max(0, Math.min(2000, value));}
    public int getChunkChars() {return chunkChars;}
    public void setChunkChars(int value) {this.chunkChars=value;}
    public int getOverlapChars() {return overlapChars;}
    public void setOverlapChars(int value) {this.overlapChars=value;}
    public long getMaxFileBytes() {return maxFileBytes;}
    public void setMaxFileBytes(long value) {this.maxFileBytes=value;}
    public int getMaxPages() {return maxPages;}
    public void setMaxPages(int value) {this.maxPages=value;}
    public int getMaxExtractedChars() {return maxExtractedChars;}
    public void setMaxExtractedChars(int value) {this.maxExtractedChars=value;}
    public int getExtractionSeconds() {return extractionSeconds;}
    public void setExtractionSeconds(int value) {this.extractionSeconds=value;}
    public boolean isWorkerEnabled() {return workerEnabled;}
    public void setWorkerEnabled(boolean value) {this.workerEnabled=value;}
    public String getRetrievalMode() {return retrievalMode;}
    public void setRetrievalMode(String value) {this.retrievalMode=value;}
    public double getKeywordWeight() {return keywordWeight;}
    public void setKeywordWeight(double value) {this.keywordWeight=(Double.isFinite(value) && value>=0) ? value : 0.30;}
    public double getSemanticWeight() {return semanticWeight;}
    public void setSemanticWeight(double value) {this.semanticWeight=(Double.isFinite(value) && value>=0) ? value : 0.70;}
    public int getTopK() {return topK;}
    public void setTopK(int value) {this.topK=value;}
    public double getMinScore() {return minScore;}
    public void setMinScore(double value) {this.minScore=value; this.minSimilarityScore=value;}
    public double getMinSimilarityScore() { return minSimilarityScore > 0 ? minSimilarityScore : minScore; }
    public void setMinSimilarityScore(double value) { this.minSimilarityScore = Math.max(0, Math.min(1, value)); this.minScore = this.minSimilarityScore; }
    public int getMaxRetrievalDocuments() { return maxRetrievalDocuments; }
    public void setMaxRetrievalDocuments(int value) { this.maxRetrievalDocuments = Math.max(1, Math.min(10, value)); }
    public boolean isEmbeddingEnabled() {return embeddingEnabled;}
    public void setEmbeddingEnabled(boolean value) {this.embeddingEnabled=value;}
    public String getEmbeddingModel() {return embeddingModel;}
    public void setEmbeddingModel(String value) {this.embeddingModel=value;}
    public int getEmbeddingDimensions() {return embeddingDimensions;}
    public void setEmbeddingDimensions(int value) {this.embeddingDimensions=value;}
    public int getEmbeddingBatchSize() {return embeddingBatchSize;}
    public void setEmbeddingBatchSize(int value) {this.embeddingBatchSize=value;}
    public int getEmbeddingTimeoutSeconds() {return embeddingTimeoutSeconds;}
    public void setEmbeddingTimeoutSeconds(int value) {this.embeddingTimeoutSeconds=Math.max(1, Math.min(60, value));}
    public int getEmbeddingMaxConcurrent() {return embeddingMaxConcurrent;}
    public void setEmbeddingMaxConcurrent(int value) {this.embeddingMaxConcurrent=Math.max(1, Math.min(20, value));}
    public int getEmbeddingMaxInputChars() {return embeddingMaxInputChars;}
    public void setEmbeddingMaxInputChars(int value) {this.embeddingMaxInputChars=Math.max(500, Math.min(32000, value));}
    public boolean isEmbeddingQueryCacheEnabled() { return embeddingQueryCacheEnabled; }
    public void setEmbeddingQueryCacheEnabled(boolean value) { embeddingQueryCacheEnabled = value; }
    public int getEmbeddingQueryCacheMaxEntries() { return embeddingQueryCacheMaxEntries; }
    public void setEmbeddingQueryCacheMaxEntries(int value) { embeddingQueryCacheMaxEntries = Math.clamp(value, 16, 2048); }
    public int getEmbeddingQueryCacheTtlMinutes() { return embeddingQueryCacheTtlMinutes; }
    public void setEmbeddingQueryCacheTtlMinutes(int value) { embeddingQueryCacheTtlMinutes = Math.clamp(value, 1, 60); }
    public boolean isRouterEnabled() { return routerEnabled; }
    public void setRouterEnabled(boolean value) { this.routerEnabled = value; }
    public int getFallbackAttempts() { return fallbackAttempts; }
    public void setFallbackAttempts(int value) { this.fallbackAttempts = Math.max(0, Math.min(1, value)); }
    public boolean isTranslateEnabled() { return translateEnabled; }
    public void setTranslateEnabled(boolean translateEnabled) { this.translateEnabled = translateEnabled; }
    public String getTranslateBaseUrl() { return translateBaseUrl; }
    public void setTranslateBaseUrl(String translateBaseUrl) { this.translateBaseUrl = translateBaseUrl != null ? translateBaseUrl : ""; }
    public int getTranslateTimeoutSeconds() { return translateTimeoutSeconds; }
    public void setTranslateTimeoutSeconds(int translateTimeoutSeconds) { this.translateTimeoutSeconds = translateTimeoutSeconds; }
    public int getTranslateMaxConcurrent() { return translateMaxConcurrent; }
    public void setTranslateMaxConcurrent(int translateMaxConcurrent) { this.translateMaxConcurrent = translateMaxConcurrent; }
    public int getTranslateMaxChars() { return translateMaxChars; }
    public void setTranslateMaxChars(int translateMaxChars) { this.translateMaxChars = translateMaxChars; }
    public int getTranslateCacheTtlMinutes() { return translateCacheTtlMinutes; }
    public void setTranslateCacheTtlMinutes(int translateCacheTtlMinutes) { this.translateCacheTtlMinutes = translateCacheTtlMinutes; }
    public int getTranslateCacheMaxEntries() { return translateCacheMaxEntries; }
    public void setTranslateCacheMaxEntries(int translateCacheMaxEntries) { this.translateCacheMaxEntries = translateCacheMaxEntries; }
    public int getRubricMaxChunks() { return rubricMaxChunks; }
    public void setRubricMaxChunks(int value) { this.rubricMaxChunks = Math.max(1, Math.min(20, value)); }
    public int getRubricMaxCharsPerChunk() { return rubricMaxCharsPerChunk; }
    public void setRubricMaxCharsPerChunk(int value) { this.rubricMaxCharsPerChunk = Math.max(200, Math.min(2000, value)); }
    public int getRubricMaxTotalContextChars() { return rubricMaxTotalContextChars; }
    public void setRubricMaxTotalContextChars(int value) { this.rubricMaxTotalContextChars = Math.max(1000, Math.min(24000, value)); }
    public int getRubricMinChunkChars() { return rubricMinChunkChars; }
    public void setRubricMinChunkChars(int value) { this.rubricMinChunkChars = Math.max(20, Math.min(400, value)); }
    public Double getRubricInputPricePerMillionUsd() { return rubricInputPricePerMillionUsd; }
    public void setRubricInputPricePerMillionUsd(Double value) { this.rubricInputPricePerMillionUsd = (value != null && value >= 0) ? value : null; }
    public Double getRubricOutputPricePerMillionUsd() { return rubricOutputPricePerMillionUsd; }
    public void setRubricOutputPricePerMillionUsd(Double value) { this.rubricOutputPricePerMillionUsd = (value != null && value >= 0) ? value : null; }
    public String getRubricPricingVersion() { return rubricPricingVersion; }
    public void setRubricPricingVersion(String value) { rubricPricingVersion = value == null ? "" : value.strip(); }
    public String getRubricPricingModel() { return rubricPricingModel; }
    public void setRubricPricingModel(String value) { rubricPricingModel = value == null ? "" : value.strip(); }
    public boolean hasRubricPricing(String model) {
        return !rubricPricingVersion.isBlank() && rubricPricingModel.equals(model)
                && rubricInputPricePerMillionUsd != null && Double.isFinite(rubricInputPricePerMillionUsd)
                && rubricOutputPricePerMillionUsd != null && Double.isFinite(rubricOutputPricePerMillionUsd);
    }
    public int getReviewComparisonMaxChars() { return reviewComparisonMaxChars; }
    public void setReviewComparisonMaxChars(int value) { this.reviewComparisonMaxChars = Math.max(400, Math.min(6000, value)); }
    public int getReviewComparisonMaxChunks() { return reviewComparisonMaxChunks; }
    public void setReviewComparisonMaxChunks(int value) { this.reviewComparisonMaxChunks = Math.max(1, Math.min(6, value)); }
    public int getReviewComparisonMaxCharsPerChunk() { return reviewComparisonMaxCharsPerChunk; }
    public void setReviewComparisonMaxCharsPerChunk(int value) { this.reviewComparisonMaxCharsPerChunk = Math.max(200, Math.min(1200, value)); }
    public int getReviewReanalyzeMaxPerWindow() { return reviewReanalyzeMaxPerWindow; }
    public void setReviewReanalyzeMaxPerWindow(int value) { this.reviewReanalyzeMaxPerWindow = Math.max(1, Math.min(20, value)); }
    public int getReviewReanalyzeWindowMinutes() { return reviewReanalyzeWindowMinutes; }
    public void setReviewReanalyzeWindowMinutes(int value) { this.reviewReanalyzeWindowMinutes = Math.max(1, Math.min(1440, value)); }
    public String getProcessingMode() { return processingMode; }
    public void setProcessingMode(String value) {
        if (value == null || value.isBlank()) { this.processingMode = "HYBRID"; return; }
        String norm = value.strip().toUpperCase(Locale.ROOT);
        this.processingMode = ("LOCAL".equals(norm) || "HYBRID".equals(norm) || "ADVANCED".equals(norm)) ? norm : "HYBRID";
    }
    public String getEmbeddingProviderMode() { return embeddingProviderMode; }
    public void setEmbeddingProviderMode(String value) {
        if (value == null || value.isBlank()) { this.embeddingProviderMode = "LOCAL"; return; }
        String norm = value.strip().toUpperCase(Locale.ROOT);
        this.embeddingProviderMode = ("LOCAL".equals(norm) || "HYBRID".equals(norm) || "OPENAI".equals(norm) || "OLLAMA".equals(norm)) ? norm : "LOCAL";
    }
    public boolean isLocalEmbeddingEnabled() { return localEmbeddingEnabled; }
    public void setLocalEmbeddingEnabled(boolean value) { this.localEmbeddingEnabled = value; }
    public int getLocalEmbeddingMaxConcurrent() { return localEmbeddingMaxConcurrent; }
    public void setLocalEmbeddingMaxConcurrent(int value) { this.localEmbeddingMaxConcurrent = Math.max(1, Math.min(16, value)); }
    public boolean isLocalEmbeddingWarmupEnabled() { return localEmbeddingWarmupEnabled; }
    public void setLocalEmbeddingWarmupEnabled(boolean value) { this.localEmbeddingWarmupEnabled = value; }
    public String getLocalEmbeddingOnnxPath() { return localEmbeddingOnnxPath; }
    public void setLocalEmbeddingOnnxPath(String value) { this.localEmbeddingOnnxPath = value == null ? "" : value.strip(); }
    public String getLocalEmbeddingExpectedSha256() { return localEmbeddingExpectedSha256; }
    public void setLocalEmbeddingExpectedSha256(String value) { this.localEmbeddingExpectedSha256 = value == null ? "" : value.strip(); }
    public int getCircuitBreakerFailureThreshold() { return circuitBreakerFailureThreshold; }
    public void setCircuitBreakerFailureThreshold(int value) { this.circuitBreakerFailureThreshold = Math.max(1, Math.min(20, value)); }
    public int getCircuitBreakerOpenSeconds() { return circuitBreakerOpenSeconds; }
    public void setCircuitBreakerOpenSeconds(int value) { this.circuitBreakerOpenSeconds = Math.max(5, Math.min(600, value)); }

    public boolean isAdaptiveRetrievalEnabled() { return adaptiveRetrievalEnabled; }
    public void setAdaptiveRetrievalEnabled(boolean adaptiveRetrievalEnabled) { this.adaptiveRetrievalEnabled = adaptiveRetrievalEnabled; }
    public boolean isQueryDecompositionEnabled() { return queryDecompositionEnabled; }
    public void setQueryDecompositionEnabled(boolean queryDecompositionEnabled) { this.queryDecompositionEnabled = queryDecompositionEnabled; }
    public boolean isRrfEnabled() { return rrfEnabled; }
    public void setRrfEnabled(boolean rrfEnabled) { this.rrfEnabled = rrfEnabled; }
    public int getRrfK() { return rrfK; }
    public void setRrfK(int rrfK) { this.rrfK = Math.max(1, Math.min(200, rrfK)); }
    public boolean isLocalRerankingEnabled() { return localRerankingEnabled; }
    public void setLocalRerankingEnabled(boolean localRerankingEnabled) { this.localRerankingEnabled = localRerankingEnabled; }
    public boolean isCorrectiveRetrievalEnabled() { return correctiveRetrievalEnabled; }
    public void setCorrectiveRetrievalEnabled(boolean correctiveRetrievalEnabled) { this.correctiveRetrievalEnabled = correctiveRetrievalEnabled; }
    public int getMaxCorrectiveAttempts() { return maxCorrectiveAttempts; }
    public void setMaxCorrectiveAttempts(int maxCorrectiveAttempts) { this.maxCorrectiveAttempts = Math.max(0, Math.min(2, maxCorrectiveAttempts)); }
    public boolean isContextCompressionEnabled() { return contextCompressionEnabled; }
    public void setContextCompressionEnabled(boolean contextCompressionEnabled) { this.contextCompressionEnabled = contextCompressionEnabled; }
    public boolean isAnswerVerificationEnabled() { return answerVerificationEnabled; }
    public void setAnswerVerificationEnabled(boolean answerVerificationEnabled) { this.answerVerificationEnabled = answerVerificationEnabled; }
    public boolean isIncrementalIndexingEnabled() { return incrementalIndexingEnabled; }
    public void setIncrementalIndexingEnabled(boolean incrementalIndexingEnabled) { this.incrementalIndexingEnabled = incrementalIndexingEnabled; }
    public boolean isParentChildExpansionEnabled() { return parentChildExpansionEnabled; }
    public void setParentChildExpansionEnabled(boolean parentChildExpansionEnabled) { this.parentChildExpansionEnabled = parentChildExpansionEnabled; }
    public int getMaxSubQueries() { return maxSubQueries; }
    public void setMaxSubQueries(int maxSubQueries) { this.maxSubQueries = Math.max(1, Math.min(4, maxSubQueries)); }

    public boolean isAgentEnabled() { return agentEnabled; }
    public void setAgentEnabled(boolean agentEnabled) { this.agentEnabled = agentEnabled; }
    public boolean isToolCallingEnabled() { return toolCallingEnabled; }
    public void setToolCallingEnabled(boolean toolCallingEnabled) { this.toolCallingEnabled = toolCallingEnabled; }
    public boolean isLocalToolExecutionEnabled() { return localToolExecutionEnabled; }
    public void setLocalToolExecutionEnabled(boolean localToolExecutionEnabled) { this.localToolExecutionEnabled = localToolExecutionEnabled; }
    public boolean isMultiToolExecutionEnabled() { return multiToolExecutionEnabled; }
    public void setMultiToolExecutionEnabled(boolean multiToolExecutionEnabled) { this.multiToolExecutionEnabled = multiToolExecutionEnabled; }
    public boolean isParallelExecutionEnabled() { return parallelExecutionEnabled; }
    public void setParallelExecutionEnabled(boolean parallelExecutionEnabled) { this.parallelExecutionEnabled = parallelExecutionEnabled; }
    public boolean isToolResultCacheEnabled() { return toolResultCacheEnabled; }
    public void setToolResultCacheEnabled(boolean toolResultCacheEnabled) { this.toolResultCacheEnabled = toolResultCacheEnabled; }
    public boolean isConfirmationGateEnabled() { return confirmationGateEnabled; }
    public void setConfirmationGateEnabled(boolean confirmationGateEnabled) { this.confirmationGateEnabled = confirmationGateEnabled; }
    public boolean isAgentExecutionTraceEnabled() { return agentExecutionTraceEnabled; }
    public void setAgentExecutionTraceEnabled(boolean agentExecutionTraceEnabled) { this.agentExecutionTraceEnabled = agentExecutionTraceEnabled; }
    public int getAgentMaxToolCalls() { return agentMaxToolCalls; }
    public void setAgentMaxToolCalls(int agentMaxToolCalls) { this.agentMaxToolCalls = Math.max(1, Math.min(10, agentMaxToolCalls)); }
    public int getAgentMaxPlanningIterations() { return agentMaxPlanningIterations; }
    public void setAgentMaxPlanningIterations(int agentMaxPlanningIterations) { this.agentMaxPlanningIterations = Math.max(1, Math.min(5, agentMaxPlanningIterations)); }

    public boolean isOllamaEnabled() { return ollamaEnabled; }
    public void setOllamaEnabled(boolean ollamaEnabled) { this.ollamaEnabled = ollamaEnabled; }
    public String getOllamaBaseUrl() { return ollamaBaseUrl; }
    public void setOllamaBaseUrl(String ollamaBaseUrl) {
        if (ollamaBaseUrl != null && !ollamaBaseUrl.isBlank()) this.ollamaBaseUrl = ollamaBaseUrl.strip();
    }
    public String getOllamaEduRepoModel() { return ollamaEduRepoModel; }
    public void setOllamaEduRepoModel(String ollamaEduRepoModel) {
        if (ollamaEduRepoModel != null && !ollamaEduRepoModel.isBlank()) this.ollamaEduRepoModel = ollamaEduRepoModel.strip();
    }
    public String getOllamaGeneralModel() { return ollamaGeneralModel; }
    public void setOllamaGeneralModel(String ollamaGeneralModel) {
        if (ollamaGeneralModel != null && !ollamaGeneralModel.isBlank()) this.ollamaGeneralModel = ollamaGeneralModel.strip();
    }
    public String getOllamaEmbeddingModel() { return ollamaEmbeddingModel; }
    public void setOllamaEmbeddingModel(String ollamaEmbeddingModel) {
        if (ollamaEmbeddingModel != null && !ollamaEmbeddingModel.isBlank()) this.ollamaEmbeddingModel = ollamaEmbeddingModel.strip();
    }
    public int getOllamaTimeoutSeconds() { return ollamaTimeoutSeconds; }
    public void setOllamaTimeoutSeconds(int ollamaTimeoutSeconds) { this.ollamaTimeoutSeconds = Math.max(5, Math.min(180, ollamaTimeoutSeconds)); }
    public boolean isOllamaFallbackToOpenAi() { return ollamaFallbackToOpenAi; }
    public void setOllamaFallbackToOpenAi(boolean ollamaFallbackToOpenAi) { this.ollamaFallbackToOpenAi = ollamaFallbackToOpenAi; }
    public String getLocalTrainerDir() { return localTrainerDir; }
    public void setLocalTrainerDir(String localTrainerDir) {
        if (localTrainerDir != null && !localTrainerDir.isBlank()) this.localTrainerDir = localTrainerDir.strip();
    }
}
