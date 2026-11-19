package com.hieu.edurepo.assistant;

import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Kiểm tra citation do model trả về.
 * Model chỉ được tham chiếu S1, S2... do backend cấp trong context.
 * Mã lạ, câu trả lời thiếu nguồn và URL tự tạo đều bị từ chối.
 */
@Service
public class CitationValidationService {
    public record Validated(String answer,List<Integer> sourceNumbers) {}
    private static final Pattern GROUPED_CITATION=Pattern.compile("\\[S\\d+(?:\\s*[,;]\\s*S?\\d+)+\\]");
    private static final Pattern GROUPED_NUMBER=Pattern.compile("S?(\\d+)");
    private static final Pattern CITATION=Pattern.compile("\\[S(\\d+)\\]");
    public Validated validate(String answer,int available) {
        String normalized=expandGroupedCitations(answer);
        var matcher=CITATION.matcher(normalized);
        var result=new StringBuffer(); var used=new LinkedHashSet<Integer>();
        while(matcher.find()) {
            int number;
            try {number=Integer.parseInt(matcher.group(1));} catch(NumberFormatException e){throw invalid();}
            if(number<1 || number>available) throw invalid();
            used.add(number);matcher.appendReplacement(result,"["+number+"]");
        }
        matcher.appendTail(result);
        if(used.isEmpty() || Pattern.compile("\\[S[^]]*]").matcher(result).find()
            || Pattern.compile("https?://|javascript:|data:",Pattern.CASE_INSENSITIVE).matcher(normalized).find()) throw invalid();
        // Numeric references not issued by us must not become clickable source buttons.
        var numeric=Pattern.compile("\\[(\\d+)\\]").matcher(normalized);
        if(numeric.find()) throw invalid();
        return new Validated(result.toString(),List.copyOf(used));
    }
    private static String expandGroupedCitations(String answer) {
        if (answer == null) return "";
        var matcher = GROUPED_CITATION.matcher(answer);
        var expanded = new StringBuffer();
        while (matcher.find()) {
            var numMatcher = GROUPED_NUMBER.matcher(matcher.group());
            var tags = new ArrayList<String>();
            while (numMatcher.find()) tags.add("[S" + numMatcher.group(1) + "]");
            matcher.appendReplacement(expanded, String.join(" ", tags));
        }
        matcher.appendTail(expanded);
        return expanded.toString();
    }

    /** Validates citations against the exact retrieved chunks, not just a model-supplied count. */
    public Validated validate(String answer, java.util.List<AssistantData.Chunk> evidence) {
        if (evidence == null || evidence.isEmpty()) throw invalid();
        Validated validated = validate(answer, evidence.size());
        for (Integer n : validated.sourceNumbers()) {
            AssistantData.Chunk chunk = evidence.get(n - 1);
            if (chunk == null || chunk.id() == null || chunk.content() == null || chunk.content().isBlank()) throw invalid();
        }
        return validated;
    }
    private static AssistantFailure invalid(){return new AssistantFailure(502,"INVALID_CITATION","Câu trả lời có nguồn không hợp lệ. Hãy thử lại.");}
}
