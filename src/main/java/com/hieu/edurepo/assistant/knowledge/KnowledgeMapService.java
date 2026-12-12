package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Relational Knowledge Map Service (§12).
 *
 * <p>Models domain -> topic -> subtopic -> prerequisite -> advanced relationships directly on
 * relational structures (zero Neo4j overhead). Detects missing prerequisite links
 * ({@code LEARNING_PATH_GAP}) and marks any LLM-proposed relationship as {@code UNVERIFIED}
 * until explicitly validated by rules or real catalog data.</p>
 */
@Service
public class KnowledgeMapService {

    private final ConcurrentHashMap<String, KnowledgeEdge> edges = new ConcurrentHashMap<>();

    public KnowledgeMapService() {
        seedVerifiedLearningPaths();
    }

    private void seedVerifiedLearningPaths() {
        // Software Engineering canonical chain (§12)
        addVerifiedEdge("se_java_core", "se_oop", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_oop", "se_collections", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_collections", "se_jdbc", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_jdbc", "se_spring_boot", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_spring_boot", "se_spring_jpa", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_spring_jpa", "se_spring_security", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_spring_security", "se_microservices", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("se_spring_boot", "se_rest_api", RelationType.FOUNDATION_OF);
        addVerifiedEdge("se_oop", "se_design_patterns", RelationType.FOUNDATION_OF);

        // AI canonical chain
        addVerifiedEdge("ai_ml", "ai_dl", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("ai_dl", "ai_nlp", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("ai_nlp", "ai_llm", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("ai_llm", "ai_rag", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("ai_rag", "ai_agent", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("ai_dl", "ai_cv", RelationType.FOUNDATION_OF);

        // Computer Science canonical chain
        addVerifiedEdge("cs_dsa", "cs_algo", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("cs_arch", "cs_os", RelationType.FOUNDATION_OF);
        addVerifiedEdge("cs_network", "cs_infosec", RelationType.PREREQUISITE_OF);

        // English canonical chain
        addVerifiedEdge("en_vocab", "en_reading", RelationType.FOUNDATION_OF);
        addVerifiedEdge("en_grammar", "en_writing", RelationType.PREREQUISITE_OF);
        addVerifiedEdge("en_reading", "en_it", RelationType.PREREQUISITE_OF);
    }

    public KnowledgeEdge addVerifiedEdge(String fromTopicId, String toTopicId, RelationType type) {
        String id = fromTopicId + "->" + toTopicId + ":" + type.name();
        KnowledgeEdge edge = new KnowledgeEdge(id, fromTopicId, toTopicId, type, "VERIFIED", "RULE_BASED");
        edges.put(id, edge);
        return edge;
    }

    /** Any relationship suggested by an LLM MUST start as UNVERIFIED until confirmed (§12). */
    public KnowledgeEdge proposeLlmEdge(String fromTopicId, String toTopicId, RelationType type) {
        String id = fromTopicId + "->" + toTopicId + ":" + type.name();
        KnowledgeEdge edge = new KnowledgeEdge(id, fromTopicId, toTopicId, type, "UNVERIFIED", "LLM_PROPOSED");
        edges.putIfAbsent(id, edge);
        return edges.get(id);
    }

    /** Returns verified prerequisites of a topic that currently have 0 published documents (LEARNING_PATH_GAP). */
    public List<String> findMissingPrerequisites(String targetTopicId, Map<String, Integer> docCountByTopicId) {
        if (targetTopicId == null || docCountByTopicId == null) return List.of();
        List<String> missing = new ArrayList<>();
        for (KnowledgeEdge e : edges.values()) {
            if (!"VERIFIED".equals(e.verificationStatus())) continue;
            if ((e.relationType() == RelationType.PREREQUISITE_OF || e.relationType() == RelationType.FOUNDATION_OF)
                    && targetTopicId.equals(e.toTopicId())) {
                int prereqDocs = docCountByTopicId.getOrDefault(e.fromTopicId(), 0);
                if (prereqDocs <= 0) {
                    missing.add(e.fromTopicId());
                }
            }
        }
        return missing;
    }

    /** Academic importance score (0..100): foundational topics with more downstream dependents score higher. */
    public double academicImportanceOf(String topicId) {
        long downstream = edges.values().stream()
                .filter(e -> "VERIFIED".equals(e.verificationStatus()) && topicId.equals(e.fromTopicId()))
                .count();
        return Math.min(100.0, 55.0 + downstream * 20.0);
    }

    public List<KnowledgeEdge> listAllEdges() {
        return List.copyOf(edges.values());
    }

    public Map<String, Object> buildGraphPayload(Collection<TopicCluster> topics) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        for (TopicCluster tc : topics) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", tc.topicId());
            n.put("name", tc.topicName());
            n.put("domain", tc.domainName());
            n.put("coverageScore", tc.coverageScore());
            n.put("coverageLevel", tc.coverageLevel().name());
            n.put("docCount", tc.existingDocumentCount());
            nodes.add(n);
        }
        List<Map<String, Object>> links = new ArrayList<>();
        for (KnowledgeEdge e : edges.values()) {
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("source", e.fromTopicId());
            l.put("target", e.toTopicId());
            l.put("relation", e.relationType().name());
            l.put("verified", "VERIFIED".equals(e.verificationStatus()));
            links.add(l);
        }
        return Map.of("nodes", nodes, "links", links);
    }
}
