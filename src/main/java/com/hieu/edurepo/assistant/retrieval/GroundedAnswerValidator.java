package com.hieu.edurepo.assistant.retrieval;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.List;
import org.springframework.stereotype.Service;
import static com.hieu.edurepo.assistant.dto.AssistantData.*;

/** Shared guardrail for answers returned by either model. */
@Service
public class GroundedAnswerValidator {
    private final CitationValidationService citations;
    public GroundedAnswerValidator(CitationValidationService citations) { this.citations = citations; }
    public CitationValidationService.Validated validate(ProviderAnswer answer, List<Chunk> evidence) {
        if (answer == null || !"ANSWER".equals(answer.status()))
            throw new AssistantFailure(502, "UNGROUNDED_ANSWER", "Câu trả lời chưa có trạng thái hợp lệ.");
        return citations.validate(answer.answer(), evidence);
    }
}
