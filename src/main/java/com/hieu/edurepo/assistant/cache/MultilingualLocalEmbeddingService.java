package com.hieu.edurepo.assistant.cache;

import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Zero-external-API local multilingual (Vietnamese + English) semantic embedding engine.
 * Combines curated Vietnamese/English academic & software-engineering concept canonicalization,
 * stop-word pruning (preserving negations, versions, durations, and tech entities),
 * token n-grams, and signed feature hashing into a 384-dimensional L2-normalized dense vector.
 */
@Service
public class MultilingualLocalEmbeddingService implements LocalEmbeddingService {

    public static final String MODEL_NAME = "edurepo-local-vi-en-semantic-v1";
    public static final int DIMENSION = 384;

    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9+#._\\s]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    /** Politeness / filler words removed so paraphrases map tightly together. Negations & intent markers are NOT here. */
    private static final Set<String> STOP_WORDS = Set.of(
            "toi", "minh", "ban", "em", "anh", "chi", "cho", "muon", "thi", "de", "ve", "cua", "cac",
            "nhung", "mot", "nhieu", "nay", "kia", "do", "day", "nhe", "nha", "a", "oi", "vui", "long",
            "giup", "hay", "duoc", "khong_can", "la", "o", "tai", "tu", "den", "voi", "va", "hoac",
            "the", "an", "to", "for", "of", "in", "on", "at", "about", "please", "me", "my", "i",
            "want", "would", "like", "can", "you", "tell", "give", "some"
    );

    /**
     * Multi-word phrase -> canonical semantic concept.
     * Ordered longest-first at matching time so paraphrases like
     * "học như thế nào để trở thành dev java" and "lộ trình học để trở thành lập trình viên java"
     * activate identical high-weight semantic concepts.
     */
    private static final List<Map.Entry<String, String>> PHRASE_CONCEPTS = List.of(
            Map.entry("lap trinh vien", "CONCEPT_DEVELOPER"),
            Map.entry("ky su phan mem", "CONCEPT_DEVELOPER"),
            Map.entry("software engineer", "CONCEPT_DEVELOPER"),
            Map.entry("software developer", "CONCEPT_DEVELOPER"),
            Map.entry("spring boot", "TECH_SPRING_BOOT"),
            Map.entry("springboot", "TECH_SPRING_BOOT"),
            Map.entry("nhu the nao", "CONCEPT_HOW_TO"),
            Map.entry("ra sao", "CONCEPT_HOW_TO"),
            Map.entry("cach hoc", "CONCEPT_LEARNING_PATH"),
            Map.entry("lo trinh hoc", "CONCEPT_LEARNING_PATH"),
            Map.entry("lo trinh", "CONCEPT_LEARNING_PATH"),
            Map.entry("nen hoc", "CONCEPT_LEARNING_PATH"),
            Map.entry("bat dau hoc", "CONCEPT_LEARNING_PATH"),
            Map.entry("learning path", "CONCEPT_LEARNING_PATH"),
            Map.entry("how to learn", "CONCEPT_LEARNING_PATH"),
            Map.entry("tro thanh", "CONCEPT_BECOME"),
            Map.entry("lam nghe", "CONCEPT_BECOME"),
            Map.entry("become a", "CONCEPT_BECOME"),
            Map.entry("la gi", "CONCEPT_DEFINITION"),
            Map.entry("giai thich", "CONCEPT_DEFINITION"),
            Map.entry("khai niem", "CONCEPT_DEFINITION"),
            Map.entry("dinh nghia", "CONCEPT_DEFINITION"),
            Map.entry("what is", "CONCEPT_DEFINITION"),
            Map.entry("gioi thieu", "CONCEPT_RECOMMEND"),
            Map.entry("de xuat", "CONCEPT_RECOMMEND"),
            Map.entry("goi y", "CONCEPT_RECOMMEND"),
            Map.entry("khoa hoc", "CONCEPT_COURSE"),
            Map.entry("tai lieu", "CONCEPT_DOCUMENT"),
            Map.entry("giao trinh", "CONCEPT_BOOK"),
            Map.entry("so sanh", "CONCEPT_COMPARE"),
            Map.entry("khac nhau", "CONCEPT_COMPARE"),
            Map.entry("khac biet", "CONCEPT_COMPARE"),
            Map.entry("da ke thua", "CONCEPT_MULTIPLE_INHERITANCE"),
            Map.entry("multiple inheritance", "CONCEPT_MULTIPLE_INHERITANCE"),
            Map.entry("co ho tro", "CONCEPT_SUPPORTS"),
            Map.entry("tai sao khong", "CONCEPT_WHY_NOT"),
            Map.entry("vi sao khong", "CONCEPT_WHY_NOT"),
            Map.entry("tai sao", "CONCEPT_WHY"),
            Map.entry("vi sao", "CONCEPT_WHY"),
            Map.entry("khong ho tro", "CONCEPT_NOT_SUPPORT"),
            Map.entry("mien phi", "CONCEPT_FREE")
    );

    /** Single-token synonyms -> canonical concept. */
    private static final Map<String, String> TOKEN_CONCEPTS = Map.ofEntries(
            Map.entry("dev", "CONCEPT_DEVELOPER"),
            Map.entry("developer", "CONCEPT_DEVELOPER"),
            Map.entry("coder", "CONCEPT_DEVELOPER"),
            Map.entry("programmer", "CONCEPT_DEVELOPER"),
            Map.entry("roadmap", "CONCEPT_LEARNING_PATH"),
            Map.entry("hoc", "CONCEPT_LEARN"),
            Map.entry("learn", "CONCEPT_LEARN"),
            Map.entry("study", "CONCEPT_LEARN"),
            Map.entry("explain", "CONCEPT_DEFINITION"),
            Map.entry("define", "CONCEPT_DEFINITION"),
            Map.entry("recommend", "CONCEPT_RECOMMEND"),
            Map.entry("suggest", "CONCEPT_RECOMMEND"),
            Map.entry("sach", "CONCEPT_BOOK"),
            Map.entry("book", "CONCEPT_BOOK"),
            Map.entry("books", "CONCEPT_BOOK"),
            Map.entry("course", "CONCEPT_COURSE"),
            Map.entry("courses", "CONCEPT_COURSE"),
            Map.entry("doc", "CONCEPT_DOCUMENT"),
            Map.entry("docs", "CONCEPT_DOCUMENT"),
            Map.entry("documentation", "CONCEPT_DOCUMENT"),
            Map.entry("compare", "CONCEPT_COMPARE"),
            Map.entry("vs", "CONCEPT_COMPARE"),
            Map.entry("versus", "CONCEPT_COMPARE"),
            Map.entry("why", "CONCEPT_WHY"),
            Map.entry("free", "CONCEPT_FREE"),
            Map.entry("java", "TECH_JAVA"),
            Map.entry("python", "TECH_PYTHON"),
            Map.entry("docker", "TECH_DOCKER"),
            Map.entry("mysql", "TECH_MYSQL"),
            Map.entry("sql", "TECH_SQL"),
            Map.entry("react", "TECH_REACT"),
            Map.entry("javascript", "TECH_JAVASCRIPT"),
            Map.entry("typescript", "TECH_TYPESCRIPT")
    );

    private final QuestionNormalizer normalizer;

    public MultilingualLocalEmbeddingService(QuestionNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    @Override
    public String modelName() {
        return MODEL_NAME;
    }

    @Override
    public int dimension() {
        return DIMENSION;
    }

    @Override
    public float[] embed(String text) {
        float[] vec = new float[DIMENSION];
        if (text == null || text.isBlank()) {
            return vec;
        }

        String norm = normalizer.normalize(text);
        String folded = normalizer.stripDiacritics(norm);
        String cleaned = NON_WORD.matcher(folded).replaceAll(" ");
        cleaned = WHITESPACE.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.isEmpty()) {
            return vec;
        }

        // 1. Phrase-level semantic concepts (highest weight)
        String working = " " + cleaned + " ";
        Set<String> activatedConcepts = new LinkedHashSet<>();
        for (var entry : PHRASE_CONCEPTS) {
            String phrase = " " + entry.getKey() + " ";
            if (working.contains(phrase)) {
                activatedConcepts.add(entry.getValue());
                working = working.replace(phrase, " " + entry.getValue() + " ");
            }
        }

        // 2. Token-level concepts & filtered content tokens
        String[] rawTokens = WHITESPACE.split(working.trim());
        List<String> contentTokens = new ArrayList<>();
        for (String tok : rawTokens) {
            if (tok.isEmpty()) continue;
            if (tok.startsWith("CONCEPT_") || tok.startsWith("TECH_")) {
                activatedConcepts.add(tok);
                contentTokens.add(tok);
                continue;
            }
            if (STOP_WORDS.contains(tok)) continue;
            String mapped = TOKEN_CONCEPTS.get(tok);
            if (mapped != null) {
                activatedConcepts.add(mapped);
                contentTokens.add(mapped);
            } else {
                contentTokens.add(tok);
            }
        }

        // 3. Structural constraint concepts (question frame & technologies)
        QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(text);
        addFeature(vec, "FRAME:" + constraints.questionFrame(), 3.0f);
        for (String tech : constraints.technologies()) {
            addFeature(vec, "TECH_ENTITY:" + tech, 4.0f);
        }
        for (String ver : constraints.techVersions()) {
            addFeature(vec, "VERSION:" + ver, 4.0f);
        }
        for (String dur : constraints.durations()) {
            addFeature(vec, "DURATION:" + dur, 3.5f);
        }
        if (constraints.hasNegation()) {
            addFeature(vec, "POLARITY:NEG", 3.5f);
        }

        // 4. Project activated concepts
        for (String concept : activatedConcepts) {
            addFeature(vec, "C:" + concept, 3.5f);
        }

        // 5. Project content unigrams & bigrams
        for (int i = 0; i < contentTokens.size(); i++) {
            String tok = contentTokens.get(i);
            addFeature(vec, "U:" + tok, 2.2f);
            if (i + 1 < contentTokens.size()) {
                addFeature(vec, "B:" + tok + "_" + contentTokens.get(i + 1), 1.4f);
            }
            // Character 3-grams for non-concept lexical terms (handles spelling variants)
            if (!tok.startsWith("CONCEPT_") && !tok.startsWith("TECH_") && tok.length() >= 4) {
                for (int j = 0; j <= tok.length() - 3; j++) {
                    addFeature(vec, "G3:" + tok.substring(j, j + 3), 0.45f);
                }
            }
        }

        l2Normalize(vec);
        return vec;
    }

    @Override
    public double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0.0d;
        }
        double dot = 0.0d;
        double normA = 0.0d;
        double normB = 0.0d;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA <= 1e-12 || normB <= 1e-12) {
            return 0.0d;
        }
        double sim = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        return Math.max(-1.0d, Math.min(1.0d, sim));
    }

    @Override
    public String encodeVector(float[] vector) {
        if (vector == null || vector.length == 0) return null;
        ByteBuffer buf = ByteBuffer.allocate(vector.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buf.putFloat(v);
        }
        return Base64.getEncoder().encodeToString(buf.array());
    }

    @Override
    public float[] decodeVector(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length % 4 != 0) return null;
            int len = bytes.length / 4;
            float[] out = new float[len];
            ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < len; i++) {
                out[i] = buf.getFloat();
            }
            return out;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void addFeature(float[] vec, String feature, float weight) {
        long h1 = fnv1a64(feature, 0xcbf29ce484222325L);
        long h2 = fnv1a64(feature + "#2", 0x84222325cbf29ce4L);

        int idx1 = Math.floorMod((int) (h1 ^ (h1 >>> 32)), DIMENSION);
        float sign1 = ((h1 >>> 63) == 0) ? 1.0f : -1.0f;
        vec[idx1] += sign1 * weight;

        int idx2 = Math.floorMod((int) (h2 ^ (h2 >>> 32)), DIMENSION);
        float sign2 = ((h2 >>> 63) == 0) ? 1.0f : -1.0f;
        vec[idx2] += sign2 * (weight * 0.5f);
    }

    private long fnv1a64(String s, long seed) {
        long hash = seed;
        for (int i = 0; i < s.length(); i++) {
            hash ^= s.charAt(i);
            hash *= 0x100000001b3L;
        }
        return hash;
    }

    private void l2Normalize(float[] vec) {
        double sumSq = 0.0d;
        for (float v : vec) {
            sumSq += (double) v * v;
        }
        if (sumSq <= 1e-12) return;
        float invNorm = (float) (1.0d / Math.sqrt(sumSq));
        for (int i = 0; i < vec.length; i++) {
            vec[i] *= invNorm;
        }
    }
}
