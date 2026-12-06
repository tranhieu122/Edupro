package com.hieu.edurepo.assistant.retrieval;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Query-only spelling recovery against terms already present in the index. */
final class RetrievalQuerySpelling {
    private static final Pattern WORD = Pattern.compile("(?<![\\p{L}\\p{N}])[a-z]{4,20}(?![\\p{L}\\p{N}])");
    private static final int MAX_LOOKUPS = 4;

    private RetrievalQuerySpelling() {}

    record Correction(String question, Set<String> terms) {}

    static Optional<Correction> correct(String foldedQuestion, Function<Set<String>, Set<String>> lookup) {
        var remainingWords = new LinkedHashSet<>(DocumentChunker.topicTerms(foldedQuestion));
        var replacements = new HashMap<String, String>();
        var requiredTerms = new LinkedHashSet<String>();
        var words = WORD.matcher(foldedQuestion);
        var corrected = new StringBuilder();
        int lookups = 0;
        while (words.find()) {
            String word = words.group();
            if (remainingWords.remove(word) && lookups < MAX_LOOKUPS) {
                lookups++;
                var matches = lookup.apply(oneEditVariants(word));
                if (matches.size() == 1 && !matches.contains(word)) {
                    String replacement = matches.iterator().next();
                    replacements.put(word, replacement);
                    requiredTerms.add(replacement);
                }
            }
            words.appendReplacement(corrected, replacements.getOrDefault(word, word));
        }
        if (requiredTerms.isEmpty()) return Optional.empty();
        words.appendTail(corrected);
        return Optional.of(new Correction(corrected.toString(), Set.copyOf(requiredTerms)));
    }

    private static Set<String> oneEditVariants(String word) {
        var variants = new LinkedHashSet<String>();
        variants.add(word);
        for (int i = 0; i <= word.length(); i++) {
            String prefix = word.substring(0, i);
            String suffix = word.substring(i);
            for (char letter = 'a'; letter <= 'z'; letter++) {
                variants.add(prefix + letter + suffix);
                if (i < word.length()) variants.add(prefix + letter + word.substring(i + 1));
            }
            if (i < word.length() && word.length() > 4) variants.add(prefix + word.substring(i + 1));
            if (i + 1 < word.length()) {
                variants.add(prefix + word.charAt(i + 1) + word.charAt(i) + word.substring(i + 2));
            }
        }
        return variants;
    }
}
