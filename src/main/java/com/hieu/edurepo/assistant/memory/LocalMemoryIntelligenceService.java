package com.hieu.edurepo.assistant.memory;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HRAM 5.0 Local-First Memory Intelligence (0 external API calls):
 * <ul>
 *   <li>Rule-based personal fact extraction (major, career goal, focus topic, preferred language).</li>
 *   <li>Verifiable memory conflict detection between previous and newly stated facts.</li>
 *   <li>Local extractive conversation history summarization.</li>
 * </ul>
 */
@Service
public class LocalMemoryIntelligenceService {

    public record ExtractedFact(String factKey, String factValue, double confidence, String sourceExcerpt) {}

    public record MemoryConflict(String factKey, String previousValue, String newValue, String resolution) {}

    private static final Pattern MAJOR_PATTERN = Pattern.compile(
            "(?iu)(?:chuyên ngành|ngành học|học ngành|major(?:\\s+is)?)\\s*(?:của\\s+(?:tôi|mình|em)\\s*)?(?:là|:)?\\s*([\\p{L}\\p{N}\\s&+-]{3,50}?)(?:[.,;!?\\n]|\\s+(?:và|với|nên|nhưng|muốn)|$)");
    private static final Pattern GOAL_PATTERN = Pattern.compile(
            "(?iu)(?:mục tiêu|muốn trở thành|định hướng làm|career goal(?:\\s+is)?)\\s*(?:của\\s+(?:tôi|mình|em)\\s*)?(?:là|:)?\\s*([\\p{L}\\p{N}\\s/+.#-]{3,60}?)(?:[.,;!?\\n]|\\s+(?:nên|nhưng|trong\\s+\\d)|$)");
    private static final Pattern FOCUS_PATTERN = Pattern.compile(
            "(?iu)(?:đang học|đang ôn|đang tìm hiểu|tập trung học|focusing on)\\s+(?:về\\s+)?([\\p{L}\\p{N}\\s/+.#-]{2,50}?)(?:[.,;!?\\n]|\\s+(?:để|và|nhưng|nên)|$)");

    /**
     * Extracts structured personal learning facts locally using deterministic rules (0 API calls).
     */
    public List<ExtractedFact> extractPersonalFacts(String message) {
        if (message == null || message.isBlank()) return List.of();
        String trimmed = message.strip();
        List<ExtractedFact> facts = new ArrayList<>();
        // Questions, hypothetical examples and quoted third-party profiles are not personal facts.
        if (trimmed.contains("?") || trimmed.matches("(?isu).*(giả sử|nếu tôi|bạn tôi|người dùng nói).*")) return List.of();

        matchFact(Pattern.compile("(?iu)^(?:hãy |bạn |giúp tôi )?(?:nhớ|ghi nhớ)(?: rằng| là| giúp tôi)?[ :]+(.{3,500})$"),
                trimmed, "explicit_memory", 1.0).ifPresent(facts::add);
        matchFact(Pattern.compile("(?iu)(?:tôi|mình|em) (?:muốn làm|định hướng|đang tìm việc|đang tìm thực tập)(?: về| làm| là)?\\s+([^.!?\\n]{3,100})"),
                trimmed, "career_goal", 0.95).ifPresent(facts::add);
        matchFact(Pattern.compile("(?iu)(?:tôi|mình|em) (?:biết|thành thạo|có kinh nghiệm (?:với|về))\\s+([^.!?\\n]{2,180})"),
                trimmed, "skills", 0.95).ifPresent(facts::add);
        matchFact(Pattern.compile("(?iu)(?:tôi|mình|em) (?:thích|ưu tiên|muốn học theo)\\s+([^.!?\\n]{3,180})"),
                trimmed, "learning_preference", 0.95).ifPresent(facts::add);

        matchFact(MAJOR_PATTERN, trimmed, "major", 0.85).ifPresent(facts::add);
        matchFact(GOAL_PATTERN, trimmed, "career_goal", 0.82).ifPresent(facts::add);
        matchFact(FOCUS_PATTERN, trimmed, "focus_topic", 0.78).ifPresent(facts::add);

        return List.copyOf(facts);
    }

    /**
     * Detects verifiable conflicts between previously stored facts and newly extracted facts.
     */
    public List<MemoryConflict> detectConflicts(Map<String, String> existingFacts, List<ExtractedFact> newFacts) {
        if (existingFacts == null || existingFacts.isEmpty() || newFacts == null || newFacts.isEmpty()) {
            return List.of();
        }
        List<MemoryConflict> conflicts = new ArrayList<>();
        for (ExtractedFact fact : newFacts) {
            String prev = existingFacts.get(fact.factKey());
            if (prev == null || prev.isBlank()) continue;
            if (!normalizeForCompare(prev).equals(normalizeForCompare(fact.factValue()))) {
                conflicts.add(new MemoryConflict(
                        fact.factKey(),
                        prev.strip(),
                        fact.factValue().strip(),
                        "SUPERSEDED_BY_NEWER_EXPLICIT_USER_STATEMENT"
                ));
            }
        }
        return List.copyOf(conflicts);
    }

    /**
     * Produces a concise local extractive summary of recent conversation turns without calling OpenAI.
     */
    public String summarizeConversationExtractive(List<String> turns, int maxChars) {
        if (turns == null || turns.isEmpty()) return "";
        int budget = Math.max(120, Math.min(2000, maxChars));
        StringBuilder sb = new StringBuilder();
        sb.append("[Tóm tắt trích xuất cục bộ] ");
        Set<String> seen = new LinkedHashSet<>();
        for (String turn : turns) {
            if (turn == null || turn.isBlank()) continue;
            String clean = turn.replaceAll("\\s+", " ").strip();
            if (clean.length() < 8) continue;
            String snippet = clean.length() > 140 ? clean.substring(0, 137) + "..." : clean;
            if (!seen.add(normalizeForCompare(snippet))) continue;
            if (sb.length() + snippet.length() + 3 > budget) break;
            if (seen.size() > 1) sb.append(" | ");
            sb.append(snippet);
        }
        return sb.toString().strip();
    }

    private Optional<ExtractedFact> matchFact(Pattern pattern, String text, String key, double confidence) {
        Matcher m = pattern.matcher(text);
        if (!m.find()) return Optional.empty();
        String val = m.group(1) != null ? m.group(1).strip() : "";
        if (val.length() < 2) return Optional.empty();
        return Optional.of(new ExtractedFact(key, val, confidence, m.group(0).strip()));
    }

    private static String normalizeForCompare(String value) {
        String folded = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd');
        return folded.replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").strip();
    }
}
