package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.dto.DocumentCardDto;
import com.hieu.edurepo.assistant.memory.SessionContextData;
import java.util.List;

/** Immutable result shared by routing, planners and RAG. All text remains untrusted data. */
public record ResolvedTaskContext(String rawQuestion, String resolvedQuestion, Type type, String source,
                                  String clarification, List<SessionContextData.Item> references,
                                  List<DocumentCardDto> documents, List<String> warnings,
                                  SessionContextData.ReferenceList referenceList) {
    public ResolvedTaskContext(String rawQuestion, String resolvedQuestion, Type type, String source, String clarification,
                               List<SessionContextData.Item> references, List<DocumentCardDto> documents, List<String> warnings) {
        this(rawQuestion,resolvedQuestion,type,source,clarification,references,documents,warnings,null);
    }
    public enum Type { NONE, ORDINAL, PLURAL, ANAPHORA, ELLIPSIS, GOAL_SWITCH, GOAL_RETURN, AMBIGUOUS, EVIDENCE_LOST }
    public List<Long> documentIds() { return references.stream().map(SessionContextData.Item::documentId).toList(); }
    public boolean usesReferences() { return !references.isEmpty(); }
}
