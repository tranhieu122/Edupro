package com.hieu.edurepo.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Cấu hình giới hạn và provider của chatbot.
 * API key chỉ đọc từ biến môi trường hoặc .env, không ghi trong mã nguồn.
 * Các giới hạn bảo vệ bộ nhớ, thời gian, chi phí và lượng dữ liệu gửi ra ngoài.
 */
@Component
@ConfigurationProperties(prefix = "app.assistant")
public class AssistantProperties {
    private boolean enabled = true;
    private String provider = "openai";
    private String apiKey = "";
    private String model = "gemini-3.8-flash";
    private String baseUrl = "https://generativelanguage.googleapis.com";
    private String openAiApiKey = "";
    private String openAiModel = "gpt-5-nano";
    private String openAiBaseUrl = "https://api.openai.com/v1";
    private int timeoutSeconds = 45;
    private int maxConcurrent = 5;
    private int requestsPerMinute = 30;
    private int maxContextChars = 16000;
    private int maxOutputTokens = 2048;
    private int chunkChars = 1800;
    private int overlapChars = 180;
    private long maxFileBytes = 20 * 1024 * 1024;
    private int maxPages = 200;
    private int maxExtractedChars = 500000;
    private int extractionSeconds = 40;
    private boolean workerEnabled = true;
    private String retrievalMode = "HYBRID";
    private double keywordWeight = 0.45;
    private double semanticWeight = 0.55;
    private int topK = 8;
    private double minScore = 0.35;
    private double minSimilarityScore = 0.35;
    private int maxRetrievalDocuments = 3;
    private boolean embeddingEnabled = true;
    private String embeddingModel = "gemini-embedding-001";
    private int embeddingDimensions = 768;
    private int embeddingBatchSize = 16;
    private boolean routerEnabled = true;
    private int fallbackAttempts = 1;
    private boolean translateEnabled = true;
    private String translateProjectId = "";
    private String translateLocation = "global";
    private String translateCredentialsPath = "";
    private String translateAccessToken = "";
    private String translateApiKey = "";
    private String translateBaseUrl = "https://translation.googleapis.com";
    private String translateTokenUrl = "https://oauth2.googleapis.com/token";
    private int translateTimeoutSeconds = 15;
    private int translateMaxConcurrent = 5;
    private int translateMaxChars = 5000;
    private int translateCacheTtlMinutes = 30;
    private int translateCacheMaxEntries = 500;
    public boolean ready() {
        if (!enabled) return false;
        if ("openai".equalsIgnoreCase(provider)) {
            return !openAiApiKey.isBlank() && !openAiModel.isBlank();
        }
        return !apiKey.isBlank() && !model.isBlank();
    }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getOpenAiApiKey() { return openAiApiKey; }
    public void setOpenAiApiKey(String openAiApiKey) { this.openAiApiKey = openAiApiKey; }
    public String getOpenAiModel() { return openAiModel; }
    public void setOpenAiModel(String openAiModel) { this.openAiModel = openAiModel; }
    public String getOpenAiBaseUrl() { return openAiBaseUrl; }
    public void setOpenAiBaseUrl(String openAiBaseUrl) { this.openAiBaseUrl = openAiBaseUrl; }
    public boolean isEnabled() {return enabled;}
    public void setEnabled(boolean value) {this.enabled=value;}
    public String getApiKey() {return apiKey;}
    public void setApiKey(String value) {this.apiKey=value;}
    public String getModel() {return model;}
    public void setModel(String value) {this.model=value;}
    public String getBaseUrl() {return baseUrl;}
    public void setBaseUrl(String value) {this.baseUrl=value;}
    public int getTimeoutSeconds() {return timeoutSeconds;}
    public void setTimeoutSeconds(int value) {this.timeoutSeconds=value;}
    public int getMaxConcurrent() {return maxConcurrent;}
    public void setMaxConcurrent(int value) {this.maxConcurrent=value;}
    public int getRequestsPerMinute() {return requestsPerMinute;}
    public void setRequestsPerMinute(int value) {this.requestsPerMinute=value;}
    public int getMaxContextChars() {return maxContextChars;}
    public void setMaxContextChars(int value) {this.maxContextChars=value;}
    public int getMaxOutputTokens() {return maxOutputTokens;}
    public void setMaxOutputTokens(int value) {this.maxOutputTokens=value;}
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
    public void setKeywordWeight(double value) {this.keywordWeight=value;}
    public double getSemanticWeight() {return semanticWeight;}
    public void setSemanticWeight(double value) {this.semanticWeight=value;}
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
    public boolean isRouterEnabled() { return routerEnabled; }
    public void setRouterEnabled(boolean value) { this.routerEnabled = value; }
    public int getFallbackAttempts() { return fallbackAttempts; }
    public void setFallbackAttempts(int value) { this.fallbackAttempts = Math.max(0, Math.min(1, value)); }
    public boolean isTranslateEnabled() { return translateEnabled; }
    public void setTranslateEnabled(boolean translateEnabled) { this.translateEnabled = translateEnabled; }
    public String getTranslateProjectId() { return translateProjectId; }
    public void setTranslateProjectId(String translateProjectId) { this.translateProjectId = translateProjectId != null ? translateProjectId : ""; }
    public String getTranslateLocation() { return translateLocation; }
    public void setTranslateLocation(String translateLocation) { this.translateLocation = translateLocation != null ? translateLocation : "global"; }
    public String getTranslateCredentialsPath() { return translateCredentialsPath; }
    public void setTranslateCredentialsPath(String translateCredentialsPath) { this.translateCredentialsPath = translateCredentialsPath != null ? translateCredentialsPath : ""; }
    public String getTranslateAccessToken() { return translateAccessToken; }
    public void setTranslateAccessToken(String translateAccessToken) { this.translateAccessToken = translateAccessToken != null ? translateAccessToken : ""; }
    public String getTranslateApiKey() { return translateApiKey; }
    public void setTranslateApiKey(String translateApiKey) { this.translateApiKey = translateApiKey != null ? translateApiKey : ""; }
    public String getTranslateBaseUrl() { return translateBaseUrl; }
    public void setTranslateBaseUrl(String translateBaseUrl) { this.translateBaseUrl = translateBaseUrl != null ? translateBaseUrl : ""; }
    public String getTranslateTokenUrl() { return translateTokenUrl; }
    public void setTranslateTokenUrl(String translateTokenUrl) { this.translateTokenUrl = translateTokenUrl != null ? translateTokenUrl : ""; }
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
}
