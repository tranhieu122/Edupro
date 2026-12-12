package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.orchestration.MultiIntentClassifier;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adaptive Retrieval Planner & Bounded Local Query Decomposition Engine (Advanced RAG 5.0).
 * <ul>
 *   <li>Classifies retrieval strategy into Level 0 (Direct), Level 1 (Fast RAG, 2–4 chunks),
 *       Level 2 (Standard Hybrid, 4–6 chunks), and Level 3 (Multi-step / Multi-doc, 6–10 chunks).</li>
 *   <li>Performs deterministic local query decomposition (2–4 deduplicated sub-queries, 0 LLM calls)
 *       only for complex comparison, multi-part, or multi-intent questions.</li>
 *   <li>Computes dynamic lexical/semantic weights (boosting lexical/exact match for technical
 *       identifiers like {@code @RestController}, {@code SecurityFilterChain}, {@code JpaRepository}).</li>
 * </ul>
 */
@Service
public class AdvancedRagPlanner {

    public static final int HARD_MAX_CONTEXT_CHUNKS = 10;

    public enum RetrievalLevel {
        LEVEL_0_DIRECT,
        LEVEL_1_FAST_RAG,
        LEVEL_2_STANDARD_HYBRID,
        LEVEL_3_MULTI_STEP
    }

    public record RetrievalPlan(
            RetrievalLevel level,
            QueryNormalizationService.NormalizedQuery normalized,
            List<String> subQueries,
            int targetChunks,
            int maxChunksPerDocument,
            int candidatePoolSize,
            double lexicalWeight,
            double semanticWeight,
            boolean multiDocumentExpected,
            boolean comparisonQuery,
            boolean parentExpansionAllowed,
            String rationale
    ) {}

    private static final Pattern SIMPLE_DEFINITION = Pattern.compile(
            "(?iu)^(?:khái niệm |định nghĩa |giải thích ngắn |what is |define )?[\\p{L}\\p{N}_@+#.\\-\\s]{2,55}(?: là gì| la gi| nghĩa là gì| nghia la gi)?[?!.]*$");
    private static final Pattern COMPARISON_PATTERN = Pattern.compile(
            "(?iu)(?:so sánh|so sanh|khác nhau|khac nhau|khác gì|khac gi|đối chiếu|doi chieu|compare|comparison|difference between|versus|\\bvs\\.?\\b|nhanh hơn|nhanh hon|tốt hơn|tot hon|ưu nhược điểm|uu nhuoc diem)");
    private static final Pattern COMPARE_PAIR = Pattern.compile(
            "(?iu)(?:so sánh|so sanh|compare|giữa|giua)\\s+([^,.;?!]+?)\\s+(?:và|va|với|voi|and|vs\\.?|versus)\\s+([^,.;?!]+)");
    private static final Pattern FASTER_THAN_PAIR = Pattern.compile(
            "(?iu)(?:tại sao|tai sao|vì sao|vi sao|why)\\s+([^,.;?!]{3,70}?)\\s+(?:nhanh hơn|nhanh hon|tốt hơn|tot hon|mạnh hơn|manh hon|hiệu quả hơn|hieu qua hon|better than|faster than)\\s+([^,.;?!]{3,70})");
    private static final Pattern CLAUSE_SPLIT = Pattern.compile(
            "(?iu)\\s*(?:,\\s*(?:và|va|đồng thời|dong thoi|ngoài ra|ngoai ra)?\\s*|;\\s*|\\s+(?:và|va|đồng thời|dong thoi|and)\\s+(?=(?:cơ chế|co che|máy chủ|may chu|vai trò|vai tro|giải thích|giai thich|cho ví dụ|cho vi du|đề xuất|de xuat|gợi ý|goi y|làm thế nào|lam the nao|tại sao|tai sao|how |why |what |role of )))");
    private static final Pattern MULTI_DOC_CUE = Pattern.compile(
            "(?iu)(?:nhiều tài liệu|nhieu tai lieu|tổng hợp|tong hop|đối chiếu|doi chieu|so sánh|so sanh|các phiên bản|cac phien ban|across documents|multiple documents|compare)");

    private final AssistantProperties properties;
    private final QueryNormalizationService normalizationService;
    private final MultiIntentClassifier multiIntentClassifier;

    public AdvancedRagPlanner(AssistantProperties properties) {
        this(properties, new QueryNormalizationService(), new MultiIntentClassifier());
    }

    @Autowired
    public AdvancedRagPlanner(
            AssistantProperties properties,
            QueryNormalizationService normalizationService,
            @Autowired(required = false) MultiIntentClassifier multiIntentClassifier
    ) {
        this.properties = properties;
        this.normalizationService = normalizationService != null ? normalizationService : new QueryNormalizationService();
        this.multiIntentClassifier = multiIntentClassifier != null ? multiIntentClassifier : new MultiIntentClassifier();
    }

    public RetrievalPlan plan(String rawQuestion, boolean documentScoped, boolean adminRequest) {
        var norm = normalizationService.normalize(rawQuestion);
        String normalizedText = norm.normalizedQuery();
        String folded = norm.foldedQuery();
        int configuredBaseCap = Math.min(HARD_MAX_CONTEXT_CHUNKS,
                Math.max(1, adminRequest ? 8 : properties.getMaxChunksPerAnswer()));

        if (normalizedText.isBlank()) {
            return new RetrievalPlan(RetrievalLevel.LEVEL_0_DIRECT, norm, List.of(), 0, 1, 0,
                    properties.getKeywordWeight(), properties.getSemanticWeight(), false, false, false, "EMPTY");
        }

        var intentClass = multiIntentClassifier.classify(normalizedText, documentScoped);
        if (!documentScoped && intentClass.primaryIntent().name().equals("CASUAL_CHAT")
                && intentClass.secondaryIntents().isEmpty()) {
            return new RetrievalPlan(RetrievalLevel.LEVEL_0_DIRECT, norm, List.of(), 0, 1, 0,
                    properties.getKeywordWeight(), properties.getSemanticWeight(), false, false, false, "CASUAL_DIRECT");
        }

        // Dynamic lexical/semantic weighting for exact technical identifiers vs conceptual queries
        double kwWeight = properties.getKeywordWeight();
        double semWeight = properties.getSemanticWeight();
        if (norm.hasTechnicalIdentifiers() || !norm.exactQuotedPhrases().isEmpty()) {
            kwWeight = Math.max(kwWeight, 0.55);
            semWeight = Math.min(semWeight, 0.45);
        }

        boolean isComparison = COMPARISON_PATTERN.matcher(normalizedText).find();
        boolean isMultiDoc = !documentScoped && (isComparison || MULTI_DOC_CUE.matcher(normalizedText).find());
        boolean isComplex = isComparison
                || norm.multiObjective()
                || intentClass.complexityScore() >= 6
                || intentClass.secondaryIntents().size() >= 1
                || normalizedText.length() >= 120;

        if (!properties.isAdaptiveRetrievalEnabled()) {
            return new RetrievalPlan(
                    RetrievalLevel.LEVEL_2_STANDARD_HYBRID,
                    norm,
                    List.of(normalizedText),
                    configuredBaseCap,
                    documentScoped ? configuredBaseCap : Math.max(2, properties.getMaxRetrievalDocuments()),
                    Math.max(16, properties.getTopK() * 3),
                    kwWeight,
                    semWeight,
                    isMultiDoc,
                    isComparison,
                    properties.isParentChildExpansionEnabled(),
                    "ADAPTIVE_DISABLED_STANDARD"
            );
        }

        // Level 1 – Fast RAG: short single-concept definition/lookup
        int wordCount = folded.isEmpty() ? 0 : folded.split(" ").length;
        if (!isComplex && wordCount <= 12 && SIMPLE_DEFINITION.matcher(normalizedText).matches()) {
            int fastTarget = Math.min(configuredBaseCap, Math.max(2, Math.min(4, configuredBaseCap)));
            return new RetrievalPlan(
                    RetrievalLevel.LEVEL_1_FAST_RAG,
                    norm,
                    List.of(normalizedText),
                    fastTarget,
                    documentScoped ? fastTarget : 2,
                    16,
                    kwWeight,
                    semWeight,
                    false,
                    false,
                    false,
                    "FAST_DEFINITION"
            );
        }

        // Level 3 – Multi-step / Multi-document / Multi-intent / Comparison RAG
        if (isComplex) {
            List<String> subQueries = properties.isQueryDecompositionEnabled()
                    ? decomposeLocally(normalizedText, properties.getMaxSubQueries())
                    : List.of(normalizedText);
            // Respect hard max 10 chunks ceiling while allowing multi-step queries more evidence than simple queries
            int complexCap = Math.min(HARD_MAX_CONTEXT_CHUNKS, Math.max(configuredBaseCap, adminRequest ? 10 : 8));
            int perDocCap = documentScoped ? complexCap : (isMultiDoc ? 3 : 4);
            return new RetrievalPlan(
                    RetrievalLevel.LEVEL_3_MULTI_STEP,
                    norm,
                    subQueries,
                    complexCap,
                    perDocCap,
                    40,
                    kwWeight,
                    semWeight,
                    isMultiDoc,
                    isComparison,
                    properties.isParentChildExpansionEnabled(),
                    "COMPLEX_MULTI_STEP:subQueries=" + subQueries.size()
            );
        }

        // Level 2 – Standard Hybrid RAG
        int stdTarget = Math.min(HARD_MAX_CONTEXT_CHUNKS, Math.max(4, Math.min(6, configuredBaseCap)));
        return new RetrievalPlan(
                RetrievalLevel.LEVEL_2_STANDARD_HYBRID,
                norm,
                List.of(normalizedText),
                stdTarget,
                documentScoped ? stdTarget : 3,
                28,
                kwWeight,
                semWeight,
                false,
                false,
                properties.isParentChildExpansionEnabled(),
                "STANDARD_HYBRID"
        );
    }

    /**
     * Bounded, deterministic local query decomposition (2–4 deduplicated sub-queries, 0 LLM calls).
     * Never splits simple single-objective questions; never loops.
     */
    public List<String> decomposeLocally(String normalizedQuestion, int maxSubQueries) {
        int cap = Math.max(1, Math.min(4, maxSubQueries));
        if (normalizedQuestion == null || normalizedQuestion.isBlank()) return List.of();
        String clean = normalizedQuestion.strip();
        LinkedHashSet<String> parts = new LinkedHashSet<>();

        // 1. Comparison pair: "So sánh Spring Boot và Django..."
        String cmpLeft = "";
        String cmpRight = "";
        Matcher cmp = COMPARE_PAIR.matcher(clean);
        if (cmp.find()) {
            cmpLeft = cleanEntity(cmp.group(1));
            cmpRight = cleanEntity(cmp.group(2));
            if (isUsefulTopic(cmpLeft)) parts.add(cmpLeft + " hoạt động như thế nào");
            if (isUsefulTopic(cmpRight)) parts.add(cmpRight + " hoạt động như thế nào");
            if (isUsefulTopic(cmpLeft) && isUsefulTopic(cmpRight)) {
                parts.add("Điểm khác nhau giữa " + cmpLeft + " và " + cmpRight);
            }
        }

        // 2. Comparative why-question: "Tại sao Spring Boot giúp phát triển REST API nhanh hơn Java Servlet..."
        Matcher faster = FASTER_THAN_PAIR.matcher(clean);
        if (faster.find()) {
            String left = cleanEntity(faster.group(1));
            String right = cleanEntity(faster.group(2));
            if (isUsefulTopic(left)) parts.add(left);
            if (isUsefulTopic(right)) parts.add(right);
            if (isUsefulTopic(left) && isUsefulTopic(right)) {
                parts.add("So sánh " + left + " và " + right);
            }
        }

        // 3. Clause-based multi-objective decomposition
        String[] clauses = CLAUSE_SPLIT.split(clean);
        if (clauses.length >= 2) {
            for (String rawClause : clauses) {
                String clause = rawClause.strip().replaceAll("^[?!.,;:\\s]+|[?!.,;:\\s]+$", "");
                if (clause.length() < 8) continue;
                String foldedClause = QueryNormalizationService.fold(clause);
                if (foldedClause.matches("^(cho|dua ra) vi du( java| code| thuc te)?$")) {
                    continue;
                }
                if (foldedClause.matches("^(de xuat|goi y) (tai lieu|hoc lieu|sach).*")) {
                    if (!cmpLeft.isEmpty() && !cmpRight.isEmpty()) {
                        parts.add("Tài liệu học " + cmpLeft + " và " + cmpRight + " phù hợp");
                    } else if (!cmpLeft.isEmpty()) {
                        parts.add("Tài liệu học " + cmpLeft + " phù hợp");
                    } else {
                        parts.add(clause);
                    }
                    continue;
                }
                if (!cmpLeft.isEmpty() && !cmpRight.isEmpty()
                        && (foldedClause.startsWith("so sanh ") || foldedClause.startsWith("compare "))) {
                    continue;
                }
                parts.add(clause);
            }
        }

        // Deduplicate near-identical sub-queries
        List<String> deduped = new ArrayList<>();
        List<Set<String>> seenTokenSets = new ArrayList<>();
        for (String cand : parts) {
            if (deduped.size() >= cap) break;
            Set<String> tokens = DocumentChunker.topicTerms(cand);
            if (tokens.isEmpty()) continue;
            boolean dup = false;
            for (Set<String> prev : seenTokenSets) {
                if (overlapRatio(tokens, prev) >= 0.80) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                deduped.add(cand);
                seenTokenSets.add(tokens);
            }
        }

        if (deduped.size() <= 1) {
            return List.of(clean);
        }
        return List.copyOf(deduped);
    }

    private static String cleanEntity(String raw) {
        if (raw == null) return "";
        return raw.strip()
                .replaceAll("^(?:giữa|giua|của|cua|về|ve|hai|các|cac)\\s+", "")
                .replaceAll("\\s+(?:như thế nào|nhu the nao|ra sao|truyền thống.*|và cơ chế.*)$", "")
                .replaceAll("[?!.,;:]+$", "")
                .strip();
    }

    private static boolean isUsefulTopic(String s) {
        return s != null && s.length() >= 2 && s.length() <= 80;
    }

    private static double overlapRatio(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        long inter = a.stream().filter(b::contains).count();
        return (double) inter / Math.min(a.size(), b.size());
    }
}
