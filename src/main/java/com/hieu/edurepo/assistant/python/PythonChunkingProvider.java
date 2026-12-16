package com.hieu.edurepo.assistant.python;

import com.hieu.edurepo.assistant.retrieval.DocumentTextExtractor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.*;

/**
 * Python-backed Hybrid Semantic Chunking Provider ({@code POST /v1/chunking/semantic}).
 * Returns {@link Optional#empty()} whenever Python AI Service is disabled, offline, or times out
 * so {@code DocumentChunker} seamlessly falls back to local Java chunking without data loss.
 */
@Component
public class PythonChunkingProvider {

    private static final Logger log = LoggerFactory.getLogger(PythonChunkingProvider.class);

    public record SemanticChunkDto(
            int chunkIndex,
            int blockIndex,
            String chunkType,
            String section,
            Integer page,
            int startOffset,
            int endOffset,
            String rawContent,
            String retrievalContent,
            int tokenCount,
            String contentHash,
            String language,
            String strategyVersion
    ) {}

    public record SemanticChunkingResult(
            List<SemanticChunkDto> chunks,
            String strategyVersion,
            String embeddingModelId,
            double adaptiveThreshold,
            double processingTimeMs
    ) {}

    private final PythonAiProperties properties;
    private final PythonAiClient client;

    public PythonChunkingProvider(PythonAiProperties properties, PythonAiClient client) {
        this.properties = properties;
        this.client = client;
    }

    public boolean available() {
        return client.isAvailable();
    }

    public Optional<SemanticChunkingResult> chunk(DocumentTextExtractor.Extracted extracted) {
        return chunk(extracted, null, 1, "");
    }

    public Optional<SemanticChunkingResult> chunk(
            DocumentTextExtractor.Extracted extracted,
            Long documentId,
            int documentVersion,
            String documentTitle
    ) {
        if (!client.isAvailable() || extracted == null || extracted.blocks() == null || extracted.blocks().isEmpty()) {
            return Optional.empty();
        }
        // Keep per-request payload bounded for 16GB RAM; oversized PDFs (>250 blocks) fall back safely
        if (extracted.blocks().size() > 250) {
            return Optional.empty();
        }

        List<Map<String, Object>> blockPayloads = new ArrayList<>(extracted.blocks().size());
        for (var block : extracted.blocks()) {
            if (block == null || block.text() == null || block.text().isBlank()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            if (block.page() != null) m.put("page", block.page());
            m.put("section", block.section() != null ? block.section() : "");
            m.put("text", block.text());
            blockPayloads.add(m);
        }
        if (blockPayloads.isEmpty()) return Optional.empty();

        Map<String, Object> body = new LinkedHashMap<>();
        if (documentId != null) body.put("document_id", documentId);
        body.put("document_version", Math.max(1, documentVersion));
        body.put("document_title", documentTitle != null ? documentTitle : "");
        body.put("language", "auto");
        body.put("blocks", blockPayloads);

        try {
            JsonNode resp = client.post(
                    "/v1/chunking/semantic",
                    body,
                    properties.getDocumentTimeoutMillis()
            );
            JsonNode chunksNode = resp.path("chunks");
            if (!chunksNode.isArray() || chunksNode.isEmpty()) {
                return Optional.empty();
            }
            List<SemanticChunkDto> items = new ArrayList<>(chunksNode.size());
            for (JsonNode n : chunksNode) {
                items.add(new SemanticChunkDto(
                        n.path("chunk_index").asInt(items.size()),
                        n.path("block_index").asInt(0),
                        n.path("chunk_type").asString("PROSE"),
                        n.path("section").asString(""),
                        n.path("page").isInt() ? n.path("page").asInt() : null,
                        n.path("start_offset").asInt(0),
                        n.path("end_offset").asInt(0),
                        n.path("raw_content").asString(""),
                        n.path("retrieval_content").asString(""),
                        n.path("token_count").asInt(0),
                        n.path("content_hash").asString(""),
                        n.path("language").asString("auto"),
                        n.path("strategy_version").asString("hybrid-semantic-v1")
                ));
            }
            return Optional.of(new SemanticChunkingResult(
                    List.copyOf(items),
                    resp.path("strategy_version").asString("hybrid-semantic-v1"),
                    resp.path("embedding_model_id").asString(properties.getEmbeddingModelId()),
                    resp.path("adaptive_threshold").asDouble(0.35),
                    resp.path("processing_time_ms").asDouble(0.0)
            ));
        } catch (Exception ex) {
            log.warn("Python semantic chunking unavailable ({}); falling back to Java DocumentChunker.", ex.getMessage());
            return Optional.empty();
        }
    }
}
