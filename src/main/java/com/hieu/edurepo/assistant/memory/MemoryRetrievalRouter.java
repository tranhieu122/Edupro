package com.hieu.edurepo.assistant.memory;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Local zero-LLM Memory Retrieval Router.
 * Distinguishes personal long-term memory recall / history search / continuation queries
 * from regular knowledge/RAG/Web questions before calling OpenAI.
 */
@Component
public class MemoryRetrievalRouter {

    public enum MemoryIntent {
        NONE,
        MEMORY_RECALL,
        HISTORY_SEARCH,
        HISTORY_SUMMARY,
        CONTEXT_CONTINUATION,
        PERSONALIZED_RECOMMENDATION
    }

    private static final Pattern PERSONALIZED_NEXT_STEP = Pattern.compile(
            "(?i)\\b(dua tren nhung gi toi da hoi|dua vao lich su .* de xuat|de xuat kien thuc tiep theo|nen hoc gi tiep theo dua tren|based on what i asked)\\b");

    private static final Pattern CONTINUATION_PATTERN = Pattern.compile(
            "(?i)\\b(tiep tuc lo trinh|tiep tuc phan|tiep tuc bai|tiep tuc cuoc tro chuyen|tiep tuc hoi thoai|continue .* roadmap|continue from last time|hoc tiep lo trinh)\\b");

    private static final Pattern SUMMARY_PATTERN = Pattern.compile(
            "(?i)\\b(tong hop lai lich su|tom tat lich su|tom tat cac cau hoi|tong ket cac cau hoi|summarize my history|summary of what i asked)\\b");

    private static final Pattern HISTORY_SEARCH_PATTERN = Pattern.compile(
            "(?i)\\b(toi da hoi nhung cau nao|toi da hoi gi|nhung cau toi da hoi|tim lai lo trinh|tim lai cau tra loi|tim lai hoi thoai|lich su hoi thoai cua toi|xem lai cau tra loi|what did i ask|find my previous|search my history)\\b");

    private static final Pattern MEMORY_RECALL_PATTERN = Pattern.compile(
            "(?i)\\b(ban con nho|co nho khong|nho khong|nho hom qua|nho tuan truoc|nho thang truoc|ban da tao cho toi|ban da lap cho toi|ban da gioi thieu|ban gioi thieu|ban da tra loi|cau tra loi .* (tuan truoc|hom qua|thang truoc|lan truoc|ngay truoc|hom truoc)|hom truoc toi hoi|hom truoc ban|do you remember|remember what i asked|what books did you recommend)\\b");

    private static final Pattern TEMPORAL_SELF_HISTORY = Pattern.compile(
            "(?i)\\b(hom qua|hom kia|tuan truoc|thang truoc|\\d+\\s*ngay truoc|hom truoc|lan truoc)\\b.*\\b(toi|minh|ban da|hoi|gioi thieu|tao|tra loi)\\b");

    private final QuestionNormalizer normalizer;

    public MemoryRetrievalRouter(QuestionNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    public MemoryIntent classify(String rawQuestion) {
        if (rawQuestion == null || rawQuestion.isBlank()) return MemoryIntent.NONE;
        String folded = normalizer.stripDiacritics(normalizer.normalize(rawQuestion));

        if (PERSONALIZED_NEXT_STEP.matcher(folded).find()) {
            return MemoryIntent.PERSONALIZED_RECOMMENDATION;
        }
        if (CONTINUATION_PATTERN.matcher(folded).find()) {
            return MemoryIntent.CONTEXT_CONTINUATION;
        }
        if (SUMMARY_PATTERN.matcher(folded).find()) {
            return MemoryIntent.HISTORY_SUMMARY;
        }
        if (HISTORY_SEARCH_PATTERN.matcher(folded).find()) {
            return MemoryIntent.HISTORY_SEARCH;
        }
        if (MEMORY_RECALL_PATTERN.matcher(folded).find() || TEMPORAL_SELF_HISTORY.matcher(folded).find()) {
            return MemoryIntent.MEMORY_RECALL;
        }
        return MemoryIntent.NONE;
    }

    public boolean isMemoryQuery(String rawQuestion) {
        return classify(rawQuestion) != MemoryIntent.NONE;
    }
}
