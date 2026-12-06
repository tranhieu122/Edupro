package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.dto.AssistantData.ProviderAnswer;
import com.hieu.edurepo.assistant.retrieval.LocalDocumentIntelligenceService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local Extractive & Deterministic Fallback Answer Engine (0 external API calls).
 * Used in strict {@code LOCAL} mode and during graceful degradation when OpenAI is unconfigured,
 * rate-limited (429), timed out, or unavailable (502/503).
 *
 * <p>Never fabricates answers when verified document evidence is absent; always distinguishes
 * extractive local evidence from LLM synthesis.</p>
 */
@Service
public class LocalExtractiveAnswerEngine {

    private static final Pattern SOURCE_BLOCK_HEADER = Pattern.compile("(?m)^\\[(\\d+)]\\s+(.+)$");
    private final LocalDocumentIntelligenceService docIntelligence;

    public LocalExtractiveAnswerEngine(LocalDocumentIntelligenceService docIntelligence) {
        this.docIntelligence = docIntelligence;
    }

    public ProviderAnswer answerLocally(String question, String context, String reasonTag, boolean degradedFromOpenAi) {
        String safeReason = (reasonTag == null || reasonTag.isBlank()) ? "LOCAL_MODE" : reasonTag;
        if (context == null || context.isBlank()) {
            String message = degradedFromOpenAi
                    ? "Hiện không thể kết nối dịch vụ OpenAI (" + safeReason + ") và chưa tìm thấy đoạn trích tài liệu khớp trực tiếp trong kho học liệu cục bộ. "
                      + "Bạn vẫn có thể tra cứu danh mục tài liệu, thống kê kho học liệu hoặc đặt câu hỏi gắn với tài liệu cụ thể."
                    : "Hệ thống đang chạy ở **Chế độ Cục bộ (Local Mode — 0 API call)**. "
                      + "Chưa tìm thấy đoạn bằng chứng trực tiếp cho câu hỏi này trong kho học liệu cục bộ. "
                      + "Hãy thử tìm kiếm theo từ khóa cụ thể hoặc mở trực tiếp một tài liệu để hỏi đáp trích xuất cục bộ.";
            return new ProviderAnswer(
                    message,
                    "INSUFFICIENT_EVIDENCE",
                    "local-engine",
                    "LOCAL",
                    "local_engine:" + safeReason,
                    false,
                    0.35
            );
        }

        List<String> sourceMarkers = extractSourceMarkers(context);
        String cleanedContext = stripInternalHeaders(context);
        String extractiveSummary = docIntelligence.summarizeExtractive(cleanedContext, 4, 950);

        StringBuilder answer = new StringBuilder();
        if (degradedFromOpenAi) {
            answer.append("> **Chế độ dự phòng cục bộ (Local Fallback · 0 OpenAI call)** — ")
                  .append("Dịch vụ AI bên ngoài tạm thời không khả dụng (`").append(safeReason).append("`). ")
                  .append("Dưới đây là phần **tóm tắt trích xuất trực tiếp** từ nguồn tài liệu đã xác minh trong EduRepo:\n\n");
        } else {
            answer.append("> **Trả lời trích xuất cục bộ (Local Engine · 0 OpenAI call)** — ")
                  .append("Tổng hợp trực tiếp từ các đoạn trích đã xác minh trong kho học liệu:\n\n");
        }

        if (!extractiveSummary.isBlank()) {
            answer.append(extractiveSummary);
            if (!sourceMarkers.isEmpty()) {
                answer.append(' ').append(String.join(" ", sourceMarkers.subList(0, Math.min(3, sourceMarkers.size()))));
            }
            answer.append("\n");
        } else {
            String excerpt = cleanedContext.length() > 700 ? cleanedContext.substring(0, 697) + "..." : cleanedContext;
            answer.append(excerpt);
            if (!sourceMarkers.isEmpty()) {
                answer.append(' ').append(sourceMarkers.getFirst());
            }
            answer.append("\n");
        }

        List<String> keywords = docIntelligence.extractKeywords(cleanedContext, 6);
        if (!keywords.isEmpty()) {
            answer.append("\n**Từ khóa trọng tâm trong nguồn:** ").append(String.join(", ", keywords)).append(".");
        }

        return new ProviderAnswer(
                answer.toString().strip(),
                "ANSWER",
                "local-engine",
                "LOCAL",
                "local_engine:" + safeReason + ";extractive_only",
                true,
                0.72
        );
    }

    private static List<String> extractSourceMarkers(String context) {
        List<String> markers = new ArrayList<>();
        Matcher m = SOURCE_BLOCK_HEADER.matcher(context);
        Set<String> seen = new LinkedHashSet<>();
        while (m.find() && seen.size() < 5) {
            seen.add("[" + m.group(1) + "]");
        }
        markers.addAll(seen);
        return markers;
    }

    private static String stripInternalHeaders(String context) {
        StringBuilder sb = new StringBuilder();
        for (String line : context.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("SOURCE ") || trimmed.startsWith("DOCUMENT_ID:") || trimmed.startsWith("METADATA:")) {
                continue;
            }
            sb.append(trimmed).append(' ');
        }
        return sb.toString().strip();
    }
}
