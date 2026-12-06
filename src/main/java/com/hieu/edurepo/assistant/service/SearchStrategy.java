package com.hieu.edurepo.assistant.service;

/**
 * Ba chiến lược tìm kiếm Internet thích ứng (Adaptive Web Search).
 */
public enum SearchStrategy {
    FAST_SEARCH(ResearchIntent.Depth.QUICK),
    BALANCED_SEARCH(ResearchIntent.Depth.STANDARD),
    DEEP_SEARCH(ResearchIntent.Depth.DEEP);

    private final ResearchIntent.Depth legacyDepth;

    SearchStrategy(ResearchIntent.Depth legacyDepth) {
        this.legacyDepth = legacyDepth;
    }

    public ResearchIntent.Depth legacyDepth() {
        return legacyDepth;
    }

    public static SearchStrategy fromDepth(ResearchIntent.Depth depth) {
        if (depth == null) return FAST_SEARCH;
        return switch (depth) {
            case QUICK -> FAST_SEARCH;
            case STANDARD -> BALANCED_SEARCH;
            case DEEP -> DEEP_SEARCH;
        };
    }
}
