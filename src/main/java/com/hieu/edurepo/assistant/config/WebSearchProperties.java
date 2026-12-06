package com.hieu.edurepo.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Cấu hình tối ưu hiệu năng, ngân sách, cache TTL và khả năng chịu lỗi cho tìm kiếm Internet của Admin.
 */
@Component
@ConfigurationProperties(prefix = "edurepo.ai.web-search")
public class WebSearchProperties {

    private boolean enabled = true;
    private String model = "gpt-6-luna";
    private int standardQueries = 3;
    private int bookCourseMaxQueries = 2;
    private int roadmapMaxQueries = 3;
    private int comparisonMaxQueries = 3;
    private int deepQueries = 5;
    private int cacheSeconds = 600;
    private int maxConcurrentProviderCalls = 4;
    private int connectTimeoutMillis = 4000;
    private int circuitBreakerFailureThreshold = 5;
    private int circuitBreakerOpenSeconds = 30;
    private double inputPricePerMillionUsd = 0.10;
    private double cachedInputPricePerMillionUsd = 0.01;
    private double outputPricePerMillionUsd = 0.50;
    private double webSearchCallPriceUsd = 0.01;

    private CacheTtl cacheTtl = new CacheTtl();
    private StrategyBudget fast = StrategyBudget.defaults(1, "low", false, 0, 1200, 4000, 30);
    private StrategyBudget balanced = StrategyBudget.defaults(3, "medium", true, 1, 3200, 10000, 65);
    private StrategyBudget deep = StrategyBudget.defaults(5, "medium", true, 2, 6000, 16000, 85);

    public static class CacheTtl {
        private int newsSeconds = 120;
        private int softwareVersionSeconds = 900;
        private int foundationalSeconds = 3600;
        private int bookCourseSeconds = 1800;
        private int planSeconds = 1800;
        private int metadataSeconds = 3600;
        private int maxEntries = 500;

        public int getNewsSeconds() { return newsSeconds; }
        public void setNewsSeconds(int newsSeconds) { this.newsSeconds = Math.clamp(newsSeconds, 30, 3600); }
        public int getSoftwareVersionSeconds() { return softwareVersionSeconds; }
        public void setSoftwareVersionSeconds(int softwareVersionSeconds) { this.softwareVersionSeconds = Math.clamp(softwareVersionSeconds, 60, 7200); }
        public int getFoundationalSeconds() { return foundationalSeconds; }
        public void setFoundationalSeconds(int foundationalSeconds) { this.foundationalSeconds = Math.clamp(foundationalSeconds, 60, 86400); }
        public int getBookCourseSeconds() { return bookCourseSeconds; }
        public void setBookCourseSeconds(int bookCourseSeconds) { this.bookCourseSeconds = Math.clamp(bookCourseSeconds, 60, 86400); }
        public int getPlanSeconds() { return planSeconds; }
        public void setPlanSeconds(int planSeconds) { this.planSeconds = Math.clamp(planSeconds, 60, 86400); }
        public int getMetadataSeconds() { return metadataSeconds; }
        public void setMetadataSeconds(int metadataSeconds) { this.metadataSeconds = Math.clamp(metadataSeconds, 60, 86400); }
        public int getMaxEntries() { return maxEntries; }
        public void setMaxEntries(int maxEntries) { this.maxEntries = Math.clamp(maxEntries, 50, 5000); }
    }

    public static class StrategyBudget {
        private int maxQueries;
        private String searchContextSize;
        private boolean allowPlanning;
        private int maxGapRounds;
        private int maxOutputTokens;
        private int maxEvidenceChars;
        private int deadlineSeconds;

        public static StrategyBudget defaults(int maxQueries, String searchContextSize, boolean allowPlanning,
                                              int maxGapRounds, int maxOutputTokens, int maxEvidenceChars,
                                              int deadlineSeconds) {
            StrategyBudget b = new StrategyBudget();
            b.maxQueries = maxQueries;
            b.searchContextSize = searchContextSize;
            b.allowPlanning = allowPlanning;
            b.maxGapRounds = maxGapRounds;
            b.maxOutputTokens = maxOutputTokens;
            b.maxEvidenceChars = maxEvidenceChars;
            b.deadlineSeconds = deadlineSeconds;
            return b;
        }

        public int getMaxQueries() { return maxQueries; }
        public void setMaxQueries(int maxQueries) { this.maxQueries = Math.clamp(maxQueries, 1, 8); }
        public String getSearchContextSize() { return searchContextSize; }
        public void setSearchContextSize(String searchContextSize) {
            String v = searchContextSize == null ? "medium" : searchContextSize.trim().toLowerCase();
            this.searchContextSize = ("low".equals(v) || "high".equals(v)) ? v : "medium";
        }
        public boolean isAllowPlanning() { return allowPlanning; }
        public void setAllowPlanning(boolean allowPlanning) { this.allowPlanning = allowPlanning; }
        public int getMaxGapRounds() { return maxGapRounds; }
        public void setMaxGapRounds(int maxGapRounds) { this.maxGapRounds = Math.clamp(maxGapRounds, 0, 3); }
        public int getMaxOutputTokens() { return maxOutputTokens; }
        public void setMaxOutputTokens(int maxOutputTokens) { this.maxOutputTokens = Math.clamp(maxOutputTokens, 400, 12000); }
        public int getMaxEvidenceChars() { return maxEvidenceChars; }
        public void setMaxEvidenceChars(int maxEvidenceChars) { this.maxEvidenceChars = Math.clamp(maxEvidenceChars, 1000, 24000); }
        public int getDeadlineSeconds() { return deadlineSeconds; }
        public void setDeadlineSeconds(int deadlineSeconds) { this.deadlineSeconds = Math.clamp(deadlineSeconds, 5, 120); }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model == null ? "" : model.trim(); }
    public int getStandardQueries() { return standardQueries; }
    public void setStandardQueries(int standardQueries) { this.standardQueries = Math.clamp(standardQueries, 1, 6); }
    public int getBookCourseMaxQueries() { return bookCourseMaxQueries; }
    public void setBookCourseMaxQueries(int bookCourseMaxQueries) { this.bookCourseMaxQueries = Math.clamp(bookCourseMaxQueries, 1, 3); }
    public int getRoadmapMaxQueries() { return roadmapMaxQueries; }
    public void setRoadmapMaxQueries(int roadmapMaxQueries) { this.roadmapMaxQueries = Math.clamp(roadmapMaxQueries, 1, 4); }
    public int getComparisonMaxQueries() { return comparisonMaxQueries; }
    public void setComparisonMaxQueries(int comparisonMaxQueries) { this.comparisonMaxQueries = Math.clamp(comparisonMaxQueries, 1, 4); }
    public int getDeepQueries() { return deepQueries; }
    public void setDeepQueries(int deepQueries) { this.deepQueries = Math.clamp(deepQueries, 2, 8); }
    public int getCacheSeconds() { return cacheSeconds; }
    public void setCacheSeconds(int cacheSeconds) { this.cacheSeconds = Math.clamp(cacheSeconds, 30, 86400); }
    public int getMaxConcurrentProviderCalls() { return maxConcurrentProviderCalls; }
    public void setMaxConcurrentProviderCalls(int maxConcurrentProviderCalls) { this.maxConcurrentProviderCalls = Math.clamp(maxConcurrentProviderCalls, 1, 16); }
    public int getConnectTimeoutMillis() { return connectTimeoutMillis; }
    public void setConnectTimeoutMillis(int connectTimeoutMillis) { this.connectTimeoutMillis = Math.clamp(connectTimeoutMillis, 500, 15000); }
    public int getCircuitBreakerFailureThreshold() { return circuitBreakerFailureThreshold; }
    public void setCircuitBreakerFailureThreshold(int threshold) { this.circuitBreakerFailureThreshold = Math.clamp(threshold, 2, 20); }
    public int getCircuitBreakerOpenSeconds() { return circuitBreakerOpenSeconds; }
    public void setCircuitBreakerOpenSeconds(int openSeconds) { this.circuitBreakerOpenSeconds = Math.clamp(openSeconds, 5, 300); }
    public double getInputPricePerMillionUsd() { return inputPricePerMillionUsd; }
    public void setInputPricePerMillionUsd(double price) { this.inputPricePerMillionUsd = Math.max(0.0, price); }
    public double getCachedInputPricePerMillionUsd() { return cachedInputPricePerMillionUsd; }
    public void setCachedInputPricePerMillionUsd(double price) { this.cachedInputPricePerMillionUsd = Math.max(0.0, price); }
    public double getOutputPricePerMillionUsd() { return outputPricePerMillionUsd; }
    public void setOutputPricePerMillionUsd(double price) { this.outputPricePerMillionUsd = Math.max(0.0, price); }
    public double getWebSearchCallPriceUsd() { return webSearchCallPriceUsd; }
    public void setWebSearchCallPriceUsd(double price) { this.webSearchCallPriceUsd = Math.max(0.0, price); }
    public CacheTtl getCacheTtl() { return cacheTtl; }
    public void setCacheTtl(CacheTtl cacheTtl) { this.cacheTtl = cacheTtl != null ? cacheTtl : new CacheTtl(); }
    public StrategyBudget getFast() { return fast; }
    public void setFast(StrategyBudget fast) { this.fast = fast != null ? fast : this.fast; }
    public StrategyBudget getBalanced() { return balanced; }
    public void setBalanced(StrategyBudget balanced) { this.balanced = balanced != null ? balanced : this.balanced; }
    public StrategyBudget getDeep() { return deep; }
    public void setDeep(StrategyBudget deep) { this.deep = deep != null ? deep : this.deep; }
}
