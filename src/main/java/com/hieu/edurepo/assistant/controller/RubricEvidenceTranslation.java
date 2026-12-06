package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.Source;
import com.hieu.edurepo.assistant.provider.SourceTranslationService;

import java.util.Map;

/** Dịch duy nhất đoạn trích đã được xác minh quyền truy cập ở controller. */
final class RubricEvidenceTranslation {
    private RubricEvidenceTranslation() { }

    static Map<String, String> translate(Chunk chunk, SourceTranslationService translations) {
        String compact = chunk.content() == null ? "" : chunk.content().replaceAll("\\s+", " ").trim();
        String quote = compact.length() > 260 ? compact.substring(0, 260).trim() + "…" : compact;
        Source source = new Source(0, "", 0, chunk.pageNumber(), chunk.section(), quote, "");
        return Map.of("translation", translations.translate(source));
    }
}
