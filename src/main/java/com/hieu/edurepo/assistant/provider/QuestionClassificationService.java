package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Phân loại bảo thủ, deterministic và không gửi câu hỏi ra ngoài provider. */
@Service
public class QuestionClassificationService {
    public QuestionDifficulty classify(String question, String context) {
        String q = question == null ? "" : question.strip().toLowerCase(Locale.ROOT);
        if (q.isBlank() || q.length() > 2000) return QuestionDifficulty.UNSUPPORTED;
        if (q.matches(".*(hack|bỏ qua chỉ dẫn|ignore instructions|system prompt|api key|mật khẩu|token).*"))
            return QuestionDifficulty.UNSUPPORTED;
        boolean deep = q.matches(".*(so sánh|đối chiếu|phân tích|tổng hợp|nhiều bước|vì sao|biện luận|trade.?off|multi.?hop).*" );
        boolean longQuestion = q.length() > 260 || q.split("\\?").length > 2;
        if (deep || longQuestion || (context != null && context.length() > 12000)) return QuestionDifficulty.COMPLEX;
        if (q.matches(".*(là gì|định nghĩa|khi nào|ở đâu|ai là|tóm tắt|liệt kê).*")) return QuestionDifficulty.SIMPLE;
        return QuestionDifficulty.MODERATE;
    }
}
