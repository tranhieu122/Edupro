package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import org.springframework.stereotype.Service;

/** Quyết định provider tập trung; không tự retrieval và không làm mất evidence. */
@Service
public class AiRouterService {
    public record Decision(String provider, QuestionDifficulty difficulty, String reason) {}
    private final QuestionClassificationService classifier;
    public AiRouterService(QuestionClassificationService classifier) { this.classifier = classifier; }

    public Decision decide(String question, String context) {
        QuestionDifficulty difficulty = classifier.classify(question, context);
        if (difficulty == QuestionDifficulty.UNSUPPORTED)
            return new Decision("none", difficulty, "unsupported or prompt-injection-like request");
        return new Decision("openai", difficulty, "supported grounded RAG question");
    }
}
