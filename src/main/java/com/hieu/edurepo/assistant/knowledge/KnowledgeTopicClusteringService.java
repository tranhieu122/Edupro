package com.hieu.edurepo.assistant.knowledge;

import com.hieu.edurepo.assistant.cache.LocalEmbeddingService;
import com.hieu.edurepo.assistant.knowledge.KnowledgeModels.*;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intelligent Topic Clustering Service (§7, §8).
 *
 * <p>Combines normalized keyword/BM25 matching + optional local embedding cosine similarity
 * to cluster near-meaning queries without merging distinct academic topics, never re-embeds
 * unchanged topic text (Content Hash), degrades gracefully when embedding is offline,
 * and NEVER persists raw private user prompts verbatim inside shared topic clusters.</p>
 */
@Service
public class KnowledgeTopicClusteringService {

    public static final String DOMAIN_SE = "Công nghệ phần mềm";
    public static final String DOMAIN_AI = "Trí tuệ nhân tạo";
    public static final String DOMAIN_CS = "Khoa học máy tính";
    public static final String DOMAIN_EN = "Ngôn ngữ Anh";

    private final KnowledgeAgentPolicy policy;
    private final LocalEmbeddingService embeddingService;
    private final ConcurrentHashMap<String, TopicCluster> topicsById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<Long>> uniqueUsersByTopic = new ConcurrentHashMap<>();

    @Autowired
    public KnowledgeTopicClusteringService(
            KnowledgeAgentPolicy policy,
            @Autowired(required = false) LocalEmbeddingService embeddingService
    ) {
        this.policy = policy;
        this.embeddingService = embeddingService;
        seedExtensibleStarterTaxonomy();
    }

    private void seedExtensibleStarterTaxonomy() {
        // 1. Công nghệ phần mềm (§7)
        seed("se_java_core", "Java Core", DOMAIN_SE, null, List.of("java core", "java", "jdk", "jvm", "collections", "jdbc", "stream api"));
        seed("se_oop", "OOP", DOMAIN_SE, "se_java_core", List.of("oop", "huong doi tuong", "object oriented", "da hinh", "ke thua", "dong goi"));
        seed("se_collections", "Collections", DOMAIN_SE, "se_oop", List.of("collections", "arraylist", "hashmap", "linkedlist", "treemap", "java collections"));
        seed("se_jdbc", "JDBC", DOMAIN_SE, "se_collections", List.of("jdbc", "resultset", "preparedstatement", "ket noi co so du lieu java"));
        seed("se_spring_boot", "Spring Boot", DOMAIN_SE, "se_java_core", List.of("spring boot", "springboot", "spring framework", "dependency injection", "bean"));
        seed("se_spring_security", "Spring Security", DOMAIN_SE, "se_spring_boot", List.of("spring security", "jwt", "oauth2", "bao mat spring", "bao mat ung dung", "rbac", "authentication", "authorization"));
        seed("se_spring_jpa", "Spring Data JPA", DOMAIN_SE, "se_spring_boot", List.of("spring data jpa", "jpa", "hibernate", "entity", "repository", "jpql", "n+1"));
        seed("se_rest_api", "REST API", DOMAIN_SE, "se_spring_boot", List.of("rest api", "restful", "http", "openapi", "swagger", "controller", "json api"));
        seed("se_mysql", "MySQL", DOMAIN_SE, null, List.of("mysql", "sql", "index mysql", "innodb", "transaction", "flyway"));
        seed("se_docker", "Docker", DOMAIN_SE, null, List.of("docker", "dockerfile", "container", "docker compose", "kubernetes"));
        seed("se_microservices", "Microservices", DOMAIN_SE, "se_spring_boot", List.of("microservices", "api gateway", "service discovery", "kafka", "saga", "event driven"));
        seed("se_testing", "Software Testing", DOMAIN_SE, null, List.of("software testing", "junit", "mockito", "unit test", "integration test", "kiem thu phan mem"));
        seed("se_system_design", "System Design", DOMAIN_SE, null, List.of("system design", "thiet ke he thong", "load balancer", "caching", "scalability", "sharding"));
        seed("se_design_patterns", "Design Patterns", DOMAIN_SE, "se_oop", List.of("design patterns", "mau thiet ke", "singleton", "factory", "strategy", "observer", "solid"));

        // 2. Trí tuệ nhân tạo (§7)
        seed("ai_ml", "Machine Learning", DOMAIN_AI, null, List.of("machine learning", "hoc may", "regression", "classification", "random forest", "xgboost", "scikit"));
        seed("ai_dl", "Deep Learning", DOMAIN_AI, "ai_ml", List.of("deep learning", "hoc sau", "neural network", "mang no ron", "cnn", "rnn", "backpropagation", "pytorch"));
        seed("ai_cv", "Computer Vision", DOMAIN_AI, "ai_dl", List.of("computer vision", "thi giac may tinh", "yolo", "object detection", "opencv", "image segmentation"));
        seed("ai_nlp", "NLP", DOMAIN_AI, "ai_dl", List.of("nlp", "xu ly ngon ngu tu nhien", "tokenization", "transformer", "bert", "named entity"));
        seed("ai_llm", "Large Language Models", DOMAIN_AI, "ai_nlp", List.of("llm", "large language model", "mo hinh ngon ngu lon", "qlora", "lora", "fine tuning", "qwen", "ollama"));
        seed("ai_rag", "RAG", DOMAIN_AI, "ai_llm", List.of("rag", "retrieval augmented generation", "hybrid search", "bm25", "reranking", "vector database", "chunking", "embedding"));
        seed("ai_agent", "AI Agent", DOMAIN_AI, "ai_llm", List.of("ai agent", "multi agent", "tool calling", "reflection agent", "autonomous agent", "orchestrator"));
        seed("ai_rl", "Reinforcement Learning", DOMAIN_AI, "ai_ml", List.of("reinforcement learning", "hoc tang cuong", "q learning", "markov", "ppo", "rlhf"));
        seed("ai_mlops", "MLOps", DOMAIN_AI, "ai_ml", List.of("mlops", "trien khai mo hinh", "model registry", "mlflow", "drift detection", "serving"));

        // 3. Khoa học máy tính (§7)
        seed("cs_dsa", "Cấu trúc dữ liệu", DOMAIN_CS, null, List.of("cau truc du lieu", "data structure", "linked list", "binary tree", "heap", "hash table", "graph"));
        seed("cs_algo", "Giải thuật", DOMAIN_CS, "cs_dsa", List.of("giai thuat", "thuat toan", "algorithm", "quy hoach dong", "dynamic programming", "dijkstra", "sorting", "big o"));
        seed("cs_os", "Hệ điều hành", DOMAIN_CS, null, List.of("he dieu hanh", "operating system", "deadlock", "process", "thread", "scheduling", "virtual memory", "linux"));
        seed("cs_network", "Mạng máy tính", DOMAIN_CS, null, List.of("mang may tinh", "computer network", "tcp", "udp", "http", "dns", "osi", "routing", "ip"));
        seed("cs_db", "Cơ sở dữ liệu", DOMAIN_CS, null, List.of("co so du lieu", "database", "chuan hoa", "acid", "b tree", "relational algebra", "erd"));
        seed("cs_arch", "Kiến trúc máy tính", DOMAIN_CS, null, List.of("kien truc may tinh", "computer architecture", "cpu", "cache memory", "pipeline", "assembly"));
        seed("cs_infosec", "An toàn thông tin", DOMAIN_CS, null, List.of("an toan thong tin", "cybersecurity", "cryptography", "ma hoa", "rsa", "aes", "xss", "sql injection"));

        // 4. Ngôn ngữ Anh (§7)
        seed("en_vocab", "Từ vựng", DOMAIN_EN, null, List.of("tu vung", "vocabulary", "collocation", "idioms", "phrasal verbs"));
        seed("en_grammar", "Ngữ pháp", DOMAIN_EN, null, List.of("ngu phap", "grammar", "tenses", "cau bi dong", "menh de quan he", "conditionals"));
        seed("en_listening", "Listening", DOMAIN_EN, null, List.of("listening", "luyen nghe tieng anh", "ielts listening", "toeic listening"));
        seed("en_speaking", "Speaking", DOMAIN_EN, null, List.of("speaking", "luyen noi tieng anh", "pronunciation", "ielts speaking", "giao tiep tieng anh"));
        seed("en_reading", "Reading", DOMAIN_EN, null, List.of("reading", "doc hieu tieng anh", "skimming", "scanning", "ielts reading"));
        seed("en_writing", "Writing", DOMAIN_EN, null, List.of("writing", "viet luan tieng anh", "essay", "ielts writing", "academic writing"));
        seed("en_it", "Tiếng Anh chuyên ngành CNTT", DOMAIN_EN, null, List.of("tieng anh chuyen nganh", "english for it", "technical english", "doc tai lieu cntt"));
    }

    private void seed(String key, String name, String domain, String parentId, List<String> keywords) {
        String text = name + " " + String.join(" ", keywords);
        String hash = sha256(QueryNormalizationService.fold(text));
        TopicCluster tc = new TopicCluster(
                key, key, name, domain, parentId, List.copyOf(keywords),
                0, 0, 0, 0.0, CoverageLevel.INSUFFICIENT_EVIDENCE, 0.0, 0.0,
                hash, null, null);
        topicsById.put(key, tc);
    }

    /**
     * Resolves a user query to the best-matching existing TopicCluster via keyword/BM25 + cosine similarity,
     * or dynamically creates a new extensible TopicCluster when no existing topic matches (§7, §8).
     */
    public TopicCluster resolveOrCreateTopic(String queryText, long userId, String optionalDomainHint) {
        String folded = QueryNormalizationService.fold(queryText == null ? "" : queryText);
        Set<String> queryTerms = extractSignificantTerms(folded);

        TopicCluster bestTopic = null;
        double bestScore = 0.0;

        // 1. Keyword + phrase matching (high precision so distinct topics like Spring Security vs Computer Vision never merge)
        for (TopicCluster tc : topicsById.values()) {
            double kwScore = scoreKeywordMatch(folded, queryTerms, tc);
            if (kwScore > bestScore) {
                bestScore = kwScore;
                bestTopic = tc;
            }
        }

        // 2. If keyword match is weak, try local embedding cosine similarity (gracefully skips if offline)
        float[] queryVec = null;
        if (bestScore < 0.45 && embeddingService != null) {
            queryVec = embedSafely(folded);
            if (queryVec != null) {
                for (TopicCluster tc : topicsById.values()) {
                    float[] tVec = ensureTopicEmbedding(tc);
                    if (tVec == null) continue;
                    double cos = cosine(queryVec, tVec);
                    if (cos >= policy.getTopicClusterCosineThreshold() && cos > bestScore) {
                        bestScore = cos;
                        bestTopic = tc;
                    }
                }
            }
        }

        // 3. Extensible dynamic topic creation when genuinely new academic topic appears (§7)
        if (bestTopic == null || bestScore < 0.35) {
            String dynamicName = deriveTopicName(queryTerms);
            String dynKey = "dyn_" + QueryNormalizationService.fold(dynamicName).replaceAll("[^a-z0-9]+", "_");
            if (dynKey.length() > 48) dynKey = dynKey.substring(0, 48);
            String domain = (optionalDomainHint != null && !optionalDomainHint.isBlank())
                    ? optionalDomainHint : inferDomain(folded);
            List<String> kws = queryTerms.stream().limit(6).toList();
            String hash = sha256(dynKey + "|" + String.join(",", kws));
            bestTopic = topicsById.computeIfAbsent(dynKey, k -> new TopicCluster(
                    k, k, dynamicName, domain, null, kws,
                    0, 0, 0, 0.0, CoverageLevel.INSUFFICIENT_EVIDENCE, 0.0, 0.0,
                    hash, null, Instant.now().toString()));
        }

        // Update cluster counters without ever storing the raw private user question text (§8)
        final String targetId = bestTopic.topicId();
        if (userId > 0) {
            uniqueUsersByTopic.computeIfAbsent(targetId, k -> ConcurrentHashMap.newKeySet()).add(userId);
        }
        int uniqueCount = uniqueUsersByTopic.getOrDefault(targetId, Set.of()).size();
        String now = Instant.now().toString();
        return topicsById.compute(targetId, (id, cur) -> {
            if (cur == null) return null;
            return new TopicCluster(
                    cur.topicId(), cur.topicKey(), cur.topicName(), cur.domainName(), cur.parentTopicId(),
                    cur.relatedKeywords(), cur.questionCount() + 1, Math.max(cur.uniqueUserCount(), uniqueCount),
                    cur.existingDocumentCount(), cur.coverageScore(), cur.coverageLevel(),
                    cur.demandScore(), cur.gapScore(), cur.contentHash(), cur.topicEmbedding(), now);
        });
    }

    public TopicCluster updateClusterScores(
            String topicId, int docCount, double coverageScore, CoverageLevel covLevel, double demandScore) {
        return topicsById.computeIfPresent(topicId, (id, cur) -> {
            double gapScore = covLevel == CoverageLevel.INSUFFICIENT_EVIDENCE
                    ? Math.min(100.0, demandScore)
                    : Math.round(Math.max(0.0, 100.0 - coverageScore) * 10.0) / 10.0;
            return new TopicCluster(
                    cur.topicId(), cur.topicKey(), cur.topicName(), cur.domainName(), cur.parentTopicId(),
                    cur.relatedKeywords(), cur.questionCount(), cur.uniqueUserCount(),
                    docCount, coverageScore, covLevel, demandScore, gapScore,
                    cur.contentHash(), cur.topicEmbedding(), cur.lastDetectedAtUtc());
        });
    }

    public Optional<TopicCluster> findById(String topicId) {
        return topicId == null ? Optional.empty() : Optional.ofNullable(topicsById.get(topicId));
    }

    public List<TopicCluster> listAllTopics() {
        return List.copyOf(topicsById.values());
    }

    public void restoreTopics(Collection<TopicCluster> restored) {
        if (restored == null) return;
        for (TopicCluster tc : restored) {
            if (tc != null && tc.topicId() != null) topicsById.put(tc.topicId(), tc);
        }
    }

    /** Matches documents/queries against a topic's keywords (used by Coverage &amp; Verification engines). */
    public boolean textMatchesTopic(String text, TopicCluster topic) {
        if (text == null || text.isBlank() || topic == null) return false;
        String folded = QueryNormalizationService.fold(text);
        if (folded.contains(QueryNormalizationService.fold(topic.topicName()))) return true;
        for (String kw : topic.relatedKeywords()) {
            String fkw = QueryNormalizationService.fold(kw);
            if (fkw.length() >= 3 && folded.contains(fkw)) return true;
        }
        return false;
    }

    private float[] ensureTopicEmbedding(TopicCluster tc) {
        if (tc.topicEmbedding() != null) return tc.topicEmbedding(); // Content Hash invariant: never re-embed unchanged!
        String text = tc.topicName() + " " + String.join(" ", tc.relatedKeywords());
        float[] vec = embedSafely(text);
        if (vec != null) {
            topicsById.computeIfPresent(tc.topicId(), (id, cur) -> new TopicCluster(
                    cur.topicId(), cur.topicKey(), cur.topicName(), cur.domainName(), cur.parentTopicId(),
                    cur.relatedKeywords(), cur.questionCount(), cur.uniqueUserCount(),
                    cur.existingDocumentCount(), cur.coverageScore(), cur.coverageLevel(),
                    cur.demandScore(), cur.gapScore(), cur.contentHash(), vec, cur.lastDetectedAtUtc()));
        }
        return vec;
    }

    private float[] embedSafely(String text) {
        if (embeddingService == null || text == null || text.isBlank()) return null;
        try {
            return embeddingService.embed(text);
        } catch (Exception ex) {
            return null;
        }
    }

    private static double scoreKeywordMatch(String foldedQuery, Set<String> qTerms, TopicCluster tc) {
        double best = 0.0;
        String topicFold = QueryNormalizationService.fold(tc.topicName());
        if (topicFold.length() >= 3 && foldedQuery.contains(topicFold)) {
            best = 0.94 + Math.min(0.03, topicFold.length() / 500.0);
        }
        int matchedKws = 0;
        for (String kw : tc.relatedKeywords()) {
            String fkw = QueryNormalizationService.fold(kw);
            if (fkw.length() >= 3 && foldedQuery.contains(fkw)) {
                matchedKws++;
                double phraseBonus = fkw.contains(" ") ? 0.90 : 0.72;
                best = Math.max(best, phraseBonus + Math.min(0.04, fkw.length() / 400.0));
            }
        }
        // Specificity boost: child topic matching >= 2 distinct keywords beats broad parent match
        if (matchedKws >= 2) {
            best = Math.min(0.99, Math.max(best, 0.95) + (tc.parentTopicId() != null ? 0.03 : 0.01));
        }
        if (best > 0.0 || qTerms.isEmpty()) return best;
        // Token overlap fallback
        Set<String> topicTokens = extractSignificantTerms(topicFold + " " + String.join(" ", tc.relatedKeywords()));
        long overlap = qTerms.stream().filter(topicTokens::contains).count();
        return overlap >= 2 ? Math.min(0.65, (double) overlap / Math.max(2, qTerms.size())) : 0.0;
    }

    private static Set<String> extractSignificantTerms(String folded) {
        Set<String> stop = Set.of("toi", "muon", "hoc", "nhu", "the", "nao", "lam", "sao", "cua", "trong", "cho", "voi", "ve", "cac", "mot", "co", "khong", "la", "gi", "how", "what", "for", "and", "with");
        Set<String> out = new LinkedHashSet<>();
        for (String t : folded.split("[^a-z0-9+]+")) {
            if (t.length() >= 2 && !stop.contains(t)) out.add(t);
        }
        return out;
    }

    private static String deriveTopicName(Set<String> terms) {
        if (terms.isEmpty()) return "Chủ đề học thuật mới";
        List<String> top = terms.stream().limit(3).toList();
        String joined = String.join(" ", top);
        return Character.toUpperCase(joined.charAt(0)) + joined.substring(1);
    }

    private static String inferDomain(String folded) {
        if (folded.contains("ai") || folded.contains("machine") || folded.contains("deep") || folded.contains("llm") || folded.contains("model")) return DOMAIN_AI;
        if (folded.contains("english") || folded.contains("ielts") || folded.contains("toeic") || folded.contains("tieng anh")) return DOMAIN_EN;
        if (folded.contains("thuat toan") || folded.contains("mang") || folded.contains("he dieu hanh") || folded.contains("bao mat")) return DOMAIN_CS;
        return DOMAIN_SE;
    }

    private static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) return 0.0;
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return (na == 0 || nb == 0) ? 0.0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
