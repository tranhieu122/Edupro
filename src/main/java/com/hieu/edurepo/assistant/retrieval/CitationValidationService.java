package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.*;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Kiểm tra citation do model trả về.
 * Model chỉ được tham chiếu S1, S2... do backend cấp trong context.
 * Mã lạ, câu trả lời thiếu nguồn và URL tự tạo đều bị từ chối.
 */
@Service
public class CitationValidationService {
    private static final Logger log = LoggerFactory.getLogger(CitationValidationService.class);
    public record Validated(String answer,List<Integer> sourceNumbers) {}
    private static final Pattern GROUPED_CITATION=Pattern.compile(
            "\\[S?\\d+(?:\\s*[,;]\\s*S?\\d+)+\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern GROUPED_NUMBER=Pattern.compile("S?(\\d+)");
    private static final Pattern CITATION=Pattern.compile("\\[S?(\\d+)\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNRESOLVED_SOURCE_TAG = Pattern.compile("\\[S[^]]*]", Pattern.CASE_INSENSITIVE);
    private static final Pattern FORBIDDEN_URI_SCHEME = Pattern.compile("https?://|javascript:|data:", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOOL_ONLY_CITATION_TAG = Pattern.compile("\\[S[^]]*]|\\[\\d+]", Pattern.CASE_INSENSITIVE);

    public String repairInstruction() {
        return """
                Yêu cầu sửa định dạng: phản hồi trước không vượt qua kiểm tra trích dẫn.
                Hãy tạo lại toàn bộ câu trả lời, chỉ dùng bằng chứng trong CONTEXT.
                Mỗi luận điểm phải gắn mã nguồn tồn tại trong CONTEXT theo đúng dạng [S1], [S2]...
                Không dùng URL, không dùng số nguồn ngoài phạm vi và không bỏ trích dẫn.
                Chỉ trả JSON đúng hợp đồng đã yêu cầu.
                """;
    }

    public Validated validate(String answer,int available) {
        String normalized=expandGroupedCitations(answer);
        var matcher=CITATION.matcher(normalized);
        var result=new StringBuffer(); var used=new LinkedHashSet<Integer>();
        while(matcher.find()) {
            int number;
            try {number=Integer.parseInt(matcher.group(1));} catch(NumberFormatException e){throw invalid("NON_NUMERIC");}
            if(number<1 || number>available) throw invalid("OUT_OF_RANGE:" + number + "/" + available);
            used.add(number);matcher.appendReplacement(result,"["+number+"]");
        }
        matcher.appendTail(result);
        if (used.isEmpty()) throw invalid("MISSING_CITATION");
        if (UNRESOLVED_SOURCE_TAG.matcher(result).find()) throw invalid("UNRESOLVED_SOURCE_TAG");
        if (FORBIDDEN_URI_SCHEME.matcher(normalized).find()) throw invalid("FORBIDDEN_URI");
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
    public Validated validate(String answer, List<AssistantData.Chunk> evidence) {
        if (evidence == null || evidence.isEmpty()) throw invalid("MISSING_EVIDENCE");
        Validated validated = validate(answer, evidence.size());
        for (Integer n : validated.sourceNumbers()) {
            AssistantData.Chunk chunk = evidence.get(n - 1);
            if (chunk == null || chunk.id() == null || chunk.content() == null || chunk.content().isBlank()) {
                throw invalid("INVALID_EVIDENCE_CHUNK:" + n);
            }
        }
        return validated;
    }
    /**
     * Kiểm tra an toàn cho câu trả lời được tổng hợp thuần từ kết quả Tool (không trích dẫn chunk tài liệu):
     * đảm bảo model không tự gắn số trích dẫn giả [1], [S#] hoặc tự bịa URL.
     */
    public String validateToolOnlyAnswer(String answer) {
        if (answer == null || answer.isBlank()) throw invalid("EMPTY_TOOL_ANSWER");
        if (TOOL_ONLY_CITATION_TAG.matcher(answer).find()
                || FORBIDDEN_URI_SCHEME.matcher(answer).find()) {
            throw invalid("TOOL_ANSWER_CONTAINS_SOURCE_OR_URI");
        }
        return answer.strip();
    }

    /**
     * Xác minh offset, độ dài, hash nội dung, indexId, locationType, checksum tệp và tọa độ PDF
     * trước khi cho phép tô sáng. Mọi sai lệch đều trả về {@code HIGHLIGHT_UNAVAILABLE}.
     */
    public static String resolveHighlightStatus(AssistantData.Index sourceIndex, AssistantData.Chunk chunk) {
        return resolveHighlightStatus(sourceIndex, chunk, true);
    }

    public static String resolveHighlightStatus(AssistantData.Index sourceIndex, AssistantData.Chunk chunk,
                                                boolean fileChecksumValid) {
        if (!hasValidBaseChunkMetadata(sourceIndex, chunk, fileChecksumValid)) {
            return "HIGHLIGHT_UNAVAILABLE";
        }
        if (isPdfIndex(sourceIndex) && parseValidPdfBoxes(chunk).isEmpty()) {
            return "HIGHLIGHT_UNAVAILABLE";
        }
        return "AVAILABLE";
    }

    public static List<AssistantData.HighlightBox> resolvePdfHighlightBoxes(
            AssistantData.Index sourceIndex, AssistantData.Chunk chunk, boolean fileChecksumValid) {
        if (!hasValidBaseChunkMetadata(sourceIndex, chunk, fileChecksumValid) || !isPdfIndex(sourceIndex)) {
            return List.of();
        }
        return parseValidPdfBoxes(chunk);
    }

    private static boolean hasValidBaseChunkMetadata(AssistantData.Index sourceIndex, AssistantData.Chunk chunk,
                                                     boolean fileChecksumValid) {
        if (!fileChecksumValid || sourceIndex == null || chunk == null
                || sourceIndex.id() == null || !sourceIndex.id().equals(chunk.indexId())) {
            return false;
        }
        if (chunk.id() == null || chunk.id().isBlank() || chunk.content() == null || chunk.content().isBlank()) {
            return false;
        }
        if (chunk.startOffset() == null || chunk.endOffset() == null
                || chunk.startOffset() < 0 || chunk.endOffset() <= chunk.startOffset()
                || (chunk.endOffset() - chunk.startOffset()) != chunk.content().length()) {
            return false;
        }
        if (chunk.locationType() == null || !DocumentChunker.VALID_LOCATION_TYPES.contains(chunk.locationType())) {
            return false;
        }
        return chunk.textHash() != null && Objects.equals(chunk.textHash(), DocumentChunker.hash(chunk.content()));
    }

    private static boolean isPdfIndex(AssistantData.Index sourceIndex) {
        return sourceIndex.fileName() != null
                && sourceIndex.fileName().toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    private static List<AssistantData.HighlightBox> parseValidPdfBoxes(AssistantData.Chunk chunk) {
        if (chunk.pageNumber() == null || chunk.pageNumber() < 1) return List.of();
        List<AssistantData.HighlightBox> boxes = DocumentChunker.parseBoxes(chunk.highlightBoxesJson());
        if (boxes.isEmpty()) return List.of();
        for (AssistantData.HighlightBox b : boxes) {
            if (b.page() != chunk.pageNumber()) return List.of();
        }
        return boxes;
    }

    private static AssistantFailure invalid(String reason) {
        log.warn("Assistant citation validation rejected output: reason={}", reason);
        return new AssistantFailure(502,"INVALID_CITATION","Câu trả lời có nguồn không hợp lệ. Hãy thử lại.");
    }
}
