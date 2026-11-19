package com.hieu.edurepo.assistant;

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
        if (difficulty == QuestionDifficulty.COMPLEX)
            return new Decision("openai", difficulty, "complex, multi-hop, comparison, or large context");
        return new Decision("gemini", difficulty, "simple or moderate grounded RAG question");
    }
}
