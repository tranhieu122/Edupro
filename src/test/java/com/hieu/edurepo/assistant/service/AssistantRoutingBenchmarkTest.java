package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.QueryIntent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Small, requirement-labeled offline routing set. It is not a 300-question RAG evaluation. */
class AssistantRoutingBenchmarkTest {
    private record Case(String id, String question, QueryIntent intent, ResearchIntent.Scope scope) {}

    private static final List<Case> CASES = List.of(
            new Case("R01", "Spring Boot có vai trò gì?", QueryIntent.RAG_CONTENT_QUERY, ResearchIntent.Scope.NONE),
            new Case("R02", "Máy chủ web nhúng có quyền truy cập như thế nào?", QueryIntent.RAG_CONTENT_QUERY, ResearchIntent.Scope.NONE),
            new Case("R03", "Spring Security có những quyền gì?", QueryIntent.RAG_CONTENT_QUERY, ResearchIntent.Scope.NONE),
            new Case("R04", "Java có sẵn những thư viện nào?", QueryIntent.RAG_CONTENT_QUERY, ResearchIntent.Scope.NONE),
            new Case("R05", "Vai trò ADMIN trong EduRepo là gì?", QueryIntent.ADMIN_SYSTEM_QUERY, ResearchIntent.Scope.NONE),
            new Case("R06", "Trong hệ thống hiện có bao nhiêu Admin?", QueryIntent.ADMIN_SYSTEM_QUERY, ResearchIntent.Scope.NONE),
            new Case("R07", "Hãy tìm thêm tài liệu trên mạng.", QueryIntent.RAG_CONTENT_QUERY, ResearchIntent.Scope.WEB)
    );

    @Test
    void writeOfflineRoutingReport() throws IOException {
        assertEquals(7, CASES.size());
        var router = new AssistantQueryRouter();
        String phase = System.getProperty("benchmark.phase", "baseline");
        if (!phase.matches("baseline|after")) throw new IllegalArgumentException("Invalid benchmark phase");
        Path directory = Path.of("target", "ai-benchmark", phase);
        Files.createDirectories(directory);
        StringBuilder csv = new StringBuilder("id,expectedIntent,actualIntent,expectedResearchScope,actualResearchScope,intentCorrect,scopeCorrect\n");
        StringBuilder json = new StringBuilder("{\"phase\":\"").append(phase).append("\",\"cases\":[");
        int intentCorrect = 0;
        int scopeCorrect = 0;
        for (int i = 0; i < CASES.size(); i++) {
            Case sample = CASES.get(i);
            QueryIntent actualIntent = router.route(sample.question(), (Long) null).intent();
            ResearchIntent.Scope actualScope = ResearchIntent.classify(sample.question(), "REPOSITORY").scope();
            boolean intentMatch = sample.intent() == actualIntent;
            boolean scopeMatch = sample.scope() == actualScope;
            if (intentMatch) intentCorrect++;
            if (scopeMatch) scopeCorrect++;
            csv.append(sample.id()).append(',').append(sample.intent()).append(',').append(actualIntent)
                    .append(',').append(sample.scope()).append(',').append(actualScope)
                    .append(',').append(intentMatch).append(',').append(scopeMatch).append('\n');
            if (i > 0) json.append(',');
            json.append("{\"id\":\"").append(sample.id()).append("\",\"question\":\"")
                    .append(sample.question()).append("\",\"expectedIntent\":\"").append(sample.intent())
                    .append("\",\"actualIntent\":\"").append(actualIntent)
                    .append("\",\"expectedResearchScope\":\"").append(sample.scope())
                    .append("\",\"actualResearchScope\":\"").append(actualScope).append("\"}");
        }
        json.append("],\"intentCorrect\":").append(intentCorrect).append(",\"scopeCorrect\":")
                .append(scopeCorrect).append(",\"total\":").append(CASES.size()).append('}');
        Files.writeString(directory.resolve("routing.csv"), csv, StandardCharsets.UTF_8);
        Files.writeString(directory.resolve("routing.json"), json, StandardCharsets.UTF_8);
        Files.writeString(directory.resolve("routing.md"), "# Offline routing benchmark (" + phase + ")\n\n"
                + "Requirement-labeled, deterministic questions: " + CASES.size() + ". No live API calls.\n\n"
                + "- Router intent: " + intentCorrect + "/" + CASES.size() + "\n"
                + "- Research scope: " + scopeCorrect + "/" + CASES.size() + "\n\n"
                + "This set does not measure retrieval, answer faithfulness, citations, latency, tokens or cost.\n",
                StandardCharsets.UTF_8);
    }
}
