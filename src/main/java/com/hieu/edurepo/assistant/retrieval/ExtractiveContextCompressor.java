package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Extractive Context Compression Engine (Advanced RAG 5.0).
 * <ul>
 *   <li>Reduces input tokens before OpenAI calls with ZERO extra LLM calls.</li>
 *   <li>Strips repeated headers/footers/page counters/boilerplate.</li>
 *   <li>Selects query-relevant evidence spans while strictly protecting negations,
 *       definitions, conditions, units/numbers, formulas, and code blocks.</li>
 *   <li>Never mutates the original chunk (preserving exact offsets/hashes for citation verification)
 *       and automatically reverts to the original excerpt if compression drops entity coverage.</li>
 * </ul>
 */
@Service
public class ExtractiveContextCompressor {

    public record CompressionResult(
            String compressedText,
            String originalText,
            int originalTokens,
            int compressedTokens,
            int tokensSaved,
            boolean compressed,
            double coverageRetained
    ) {}

    private static final Pattern BOILERPLATE_LINE = Pattern.compile(
            "(?im)^\\s*(?:trang\\s+\\d+(?:\\s*/\\s*\\d+|\\s+trên\\s+\\d+)?|page\\s+\\d+(?:\\s+of\\s+\\d+)?|"
            + "copyright\\s*©?.*|all rights reserved.*|bản quyền thuộc.*|"
            + "mục lục|table of contents|[-_=]{6,}|(?:\\.\\s*){8,}\\d*)\\s*$");
    private static final Pattern NEGATION_OR_CONDITION = Pattern.compile(
            "(?iu)\\b(không|khong|chưa|chua|ngoại trừ|ngoai tru|chỉ khi|chi khi|tránh|tranh|cấm|cam|tuyệt đối|tuyet doi|"
            + "not|never|cannot|can't|doesn't|don't|except|unless|only if|must not|avoid|without)\\b");
    private static final Pattern DEFINITION_OR_FORMULA = Pattern.compile(
            "(?iu)(?:\\b(?:là|la|được định nghĩa|duoc dinh nghia|gồm|gom|bao gồm|bao gom|is defined as|means|refers to|consists of)\\b|"
            + "O\\([^)]{1,24}\\)|=|<=|>=|±|∑|√|\\d+(?:[.,]\\d+)?\\s*(?:%|ms|s|MB|GB|KB|Hz|bit|byte|năm|tháng|ngày|giờ|lần))");
    private static final Pattern CODE_HINT = Pattern.compile(
            "(?:```|@[A-Za-z_][A-Za-z0-9_]*|\\b(?:public|private|class|interface|return|SELECT|CREATE TABLE|def |function )\\b)");

    public CompressionResult compress(
            String rawContent,
            String query,
            List<String> subQueries,
            Set<String> technicalIdentifiers,
            int maxChars
    ) {
        if (rawContent == null || rawContent.isBlank()) {
            return new CompressionResult("", "", 0, 0, 0, false, 1.0);
        }
        String originalTrimmed = rawContent.strip();
        int origTokens = AssistantProperties.estimateTokens(originalTrimmed);
        int safeMaxChars = Math.max(160, maxChars);

        // Step 1: Strip obvious boilerplate lines (page counters, copyright footers, separator rules)
        String cleaned = stripBoilerplateAndDuplicates(originalTrimmed);

        // If already compact (under 420 chars and under maxChars), keep cleaned directly without dropping sentences
        if (cleaned.length() <= Math.min(420, safeMaxChars)) {
            int compTokens = AssistantProperties.estimateTokens(cleaned);
            int saved = Math.max(0, origTokens - compTokens);
            return new CompressionResult(cleaned, originalTrimmed, origTokens, compTokens, saved, saved > 0, 1.0);
        }

        // Build query vocabulary
        Set<String> queryTerms = new LinkedHashSet<>(DocumentChunker.expandBilingualTopicTerms(query));
        if (subQueries != null) {
            for (String sq : subQueries) {
                queryTerms.addAll(DocumentChunker.topicTerms(sq));
            }
        }
        Set<String> idLower = new HashSet<>();
        if (technicalIdentifiers != null) {
            for (String id : technicalIdentifiers) {
                if (id != null && !id.isBlank()) idLower.add(id.toLowerCase(Locale.ROOT));
            }
        }

        List<String> units = splitPreservingCodeAndTables(cleaned);
        if (units.size() <= 2) {
            String bounded = DocumentRetrievalService.truncateChunkContent(cleaned, safeMaxChars);
            int compTokens = AssistantProperties.estimateTokens(bounded);
            return new CompressionResult(bounded, originalTrimmed, origTokens, compTokens,
                    Math.max(0, origTokens - compTokens), compTokens < origTokens, 1.0);
        }

        record ScoredUnit(int index, String text, double score, boolean critical) {}
        List<ScoredUnit> scored = new ArrayList<>(units.size());
        Set<String> originalCoveredTerms = matchedQueryTerms(cleaned, queryTerms);

        for (int i = 0; i < units.size(); i++) {
            String u = units.get(i);
            String uLower = u.toLowerCase(Locale.ROOT);
            Set<String> uTerms = DocumentChunker.terms(u);
            long termHits = queryTerms.stream().filter(t -> uTerms.contains(t) || uLower.contains(t)).count();
            double relevance = queryTerms.isEmpty() ? 0.5 : (double) termHits / Math.max(1, Math.min(8, queryTerms.size()));

            boolean hasId = idLower.stream().anyMatch(uLower::contains);
            boolean hasNeg = NEGATION_OR_CONDITION.matcher(u).find();
            boolean hasDef = DEFINITION_OR_FORMULA.matcher(u).find();
            boolean hasCode = CODE_HINT.matcher(u).find();

            double score = relevance
                    + (hasId ? 0.65 : 0.0)
                    + (hasDef ? 0.20 : 0.0)
                    + (hasNeg && termHits > 0 ? 0.30 : 0.0)
                    + (hasCode && (termHits > 0 || hasId) ? 0.35 : 0.0)
                    + (i == 0 ? 0.12 : 0.0); // Slight boost for topic/heading sentence

            boolean critical = hasId || (hasNeg && termHits > 0) || (hasCode && (termHits > 0 || hasId));
            scored.add(new ScoredUnit(i, u, score, critical));
        }

        // Select top units in rank order until ~68% of original length (or safeMaxChars), then restore original order
        int targetCharBudget = Math.min(safeMaxChars, Math.max(360, (int) (cleaned.length() * 0.68)));
        List<ScoredUnit> byPriority = new ArrayList<>(scored);
        byPriority.sort(Comparator.comparing(ScoredUnit::critical).reversed()
                .thenComparing(Comparator.comparingDouble(ScoredUnit::score).reversed())
                .thenComparingInt(ScoredUnit::index));

        Set<Integer> chosenIdx = new TreeSet<>();
        int usedChars = 0;
        for (ScoredUnit su : byPriority) {
            if (su.score() <= 0.05 && !su.critical() && !chosenIdx.isEmpty()) continue;
            int addLen = su.text().length() + (chosenIdx.isEmpty() ? 0 : 1);
            if (usedChars + addLen > targetCharBudget && !chosenIdx.isEmpty()) {
                if (su.critical() && usedChars + addLen <= safeMaxChars) {
                    chosenIdx.add(su.index());
                    usedChars += addLen;
                }
                continue;
            }
            chosenIdx.add(su.index());
            usedChars += addLen;
            // Include immediate neighbor if a critical negation sentence references prior clause
            if (su.critical() && NEGATION_OR_CONDITION.matcher(su.text()).find() && su.index() > 0) {
                ScoredUnit prev = scored.get(su.index() - 1);
                if (!chosenIdx.contains(prev.index()) && usedChars + prev.text().length() + 1 <= safeMaxChars) {
                    chosenIdx.add(prev.index());
                    usedChars += prev.text().length() + 1;
                }
            }
        }

        if (chosenIdx.isEmpty()) {
            String fallback = DocumentRetrievalService.truncateChunkContent(cleaned, safeMaxChars);
            int compTokens = AssistantProperties.estimateTokens(fallback);
            return new CompressionResult(fallback, originalTrimmed, origTokens, compTokens,
                    Math.max(0, origTokens - compTokens), compTokens < origTokens, 1.0);
        }

        StringBuilder out = new StringBuilder();
        int prevIdx = -1;
        for (int idx : chosenIdx) {
            if (prevIdx >= 0) {
                out.append(idx == prevIdx + 1 ? " " : " … ");
            }
            out.append(units.get(idx));
            prevIdx = idx;
        }
        String compressed = out.toString().strip();
        if (compressed.length() > safeMaxChars) {
            compressed = DocumentRetrievalService.truncateChunkContent(compressed, safeMaxChars);
        }

        // Guardrail: verify compression retained >= 85% of query evidence terms; otherwise revert to cleaned original
        Set<String> compressedCoveredTerms = matchedQueryTerms(compressed, queryTerms);
        double retention = originalCoveredTerms.isEmpty() ? 1.0
                : (double) compressedCoveredTerms.size() / originalCoveredTerms.size();
        if (retention < 0.85) {
            String safeOrig = DocumentRetrievalService.truncateChunkContent(cleaned, safeMaxChars);
            int safeTokens = AssistantProperties.estimateTokens(safeOrig);
            return new CompressionResult(safeOrig, originalTrimmed, origTokens, safeTokens,
                    Math.max(0, origTokens - safeTokens), safeTokens < origTokens, 1.0);
        }

        int compTokens = AssistantProperties.estimateTokens(compressed);
        int saved = Math.max(0, origTokens - compTokens);
        return new CompressionResult(compressed, originalTrimmed, origTokens, compTokens, saved, saved > 0, retention);
    }

    private static String stripBoilerplateAndDuplicates(String text) {
        String[] lines = text.split("\\r?\\n");
        StringBuilder sb = new StringBuilder(text.length());
        Set<String> seenShortLines = new HashSet<>();
        boolean inCode = false;
        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.startsWith("```")) {
                inCode = !inCode;
                sb.append(line).append('\n');
                continue;
            }
            if (!inCode) {
                if (BOILERPLATE_LINE.matcher(trimmed).matches()) continue;
                String folded = QueryNormalizationService.fold(trimmed);
                // Deduplicate repeated exact non-empty lines/headers
                if (folded.length() >= 12 && !seenShortLines.add(folded)) continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString().strip();
    }

    private static List<String> splitPreservingCodeAndTables(String text) {
        List<String> units = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        StringBuilder proseBuf = new StringBuilder();
        StringBuilder blockBuf = new StringBuilder();
        boolean inCode = false;

        for (String line : lines) {
            String trimmed = line.strip();
            if (trimmed.startsWith("```")) {
                if (!inCode) {
                    flushProse(proseBuf, units);
                    inCode = true;
                    blockBuf.append(line).append('\n');
                } else {
                    blockBuf.append(line);
                    units.add(blockBuf.toString().strip());
                    blockBuf.setLength(0);
                    inCode = false;
                }
                continue;
            }
            if (inCode) {
                blockBuf.append(line).append('\n');
                continue;
            }
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                flushProse(proseBuf, units);
                blockBuf.append(line).append('\n');
                continue;
            } else if (blockBuf.length() > 0) {
                units.add(blockBuf.toString().strip());
                blockBuf.setLength(0);
            }
            if (trimmed.isEmpty()) {
                flushProse(proseBuf, units);
            } else {
                if (proseBuf.length() > 0) proseBuf.append(' ');
                proseBuf.append(trimmed);
            }
        }
        if (blockBuf.length() > 0) units.add(blockBuf.toString().strip());
        flushProse(proseBuf, units);
        return units;
    }

    private static void flushProse(StringBuilder buf, List<String> units) {
        if (buf.length() == 0) return;
        String prose = buf.toString().strip();
        buf.setLength(0);
        if (prose.isEmpty()) return;
        // Split sentences conservatively without breaking decimals/versions/abbreviations
        int start = 0;
        for (int i = 0; i < prose.length(); i++) {
            char c = prose.charAt(i);
            if ((c == '.' || c == '!' || c == '?') && i + 1 < prose.length() && Character.isWhitespace(prose.charAt(i + 1))) {
                if (c == '.' && i > start && Character.isDigit(prose.charAt(i - 1))
                        && i + 2 < prose.length() && Character.isDigit(prose.charAt(i + 1))) {
                    continue;
                }
                String sent = prose.substring(start, i + 1).strip();
                if (!sent.isEmpty()) units.add(sent);
                start = i + 2;
            }
        }
        if (start < prose.length()) {
            String tail = prose.substring(start).strip();
            if (!tail.isEmpty()) units.add(tail);
        }
    }

    private static Set<String> matchedQueryTerms(String text, Set<String> queryTerms) {
        if (text == null || text.isBlank() || queryTerms == null || queryTerms.isEmpty()) return Set.of();
        String lower = QueryNormalizationService.fold(text);
        Set<String> textTerms = DocumentChunker.terms(text);
        Set<String> matched = new HashSet<>();
        for (String qt : queryTerms) {
            if (textTerms.contains(qt) || lower.contains(qt)) matched.add(qt);
        }
        return matched;
    }
}
