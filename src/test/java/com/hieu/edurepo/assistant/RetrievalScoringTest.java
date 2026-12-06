package com.hieu.edurepo.assistant;

import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RetrievalScoringTest {
    @Test void springBootTitleRanksAboveGenericJava() {
        double springBoot = DocumentRetrievalService.calculateFinalScore(.55, 1.0, .8, .8);
        double genericJava = DocumentRetrievalService.calculateFinalScore(.72, 0, 0, 0);
        assertTrue(springBoot > genericJava);
    }

    @Test void exactPhraseEvidenceIsStrongest() {
        double bothTerms = DocumentRetrievalService.calculateFinalScore(.5, 1, 1, .8);
        double semanticOnly = DocumentRetrievalService.calculateFinalScore(.8, 0, 0, 0);
        assertTrue(bothTerms > semanticOnly);
    }

    @Test void noEvidenceDoesNotPassDefaultThreshold() {
        assertTrue(DocumentRetrievalService.calculateFinalScore(.2, 0, 0, 0) < .35);
    }

    @Test void titleCannotSubstituteForSpringBootEvidenceInChunk() {
        assertFalse(DocumentRetrievalService.hasEnoughContentEvidence(2, 0));
        assertFalse(DocumentRetrievalService.hasEnoughContentEvidence(2, .5));
        assertTrue(DocumentRetrievalService.hasEnoughContentEvidence(2, 1));
        assertTrue(DocumentRetrievalService.hasEnoughContentEvidence(3, 2.0 / 3));
    }
    @Test void explanationPrefersDefinitionOverCover() {
        String question="Giải thích khái niệm và thuật ngữ của Spring Boot";
        assertEquals(.18,DocumentRetrievalService.explanationBonus(question,"spring boot",
            "Introducing Spring Boot. Spring Boot helps you create stand-alone applications."));
        assertEquals(0,DocumentRetrievalService.explanationBonus(question,"spring boot",
            "Spring Boot Reference Documentation Phillip Webb and colleagues."));
    }
    @Test void prefixHitDoesNotOutrankExactSpringAndBootTerms() {
        assertEquals(1,DocumentRetrievalService.normalizeLexical(6,2));
        assertEquals(1,DocumentRetrievalService.normalizeLexical(7,2));
        assertEquals(.5,DocumentRetrievalService.normalizeLexical(3,2));
    }

    @Test void hybridSignalDoesNotDiscardExactLexicalEvidence() {
        assertEquals(.752,DocumentRetrievalService.combineRetrievalScores(.95,.59,.45,.55),1e-9);
        assertEquals(.95,DocumentRetrievalService.combineRetrievalScores(.95,0,.45,.55),1e-9);
        assertEquals(.59,DocumentRetrievalService.combineRetrievalScores(0,.59,.45,.55),1e-9);
    }

    @Test void hybridFusionRejectsInvalidOrOutOfRangeSignals() {
        assertEquals(.80,DocumentRetrievalService.combineRetrievalScores(Double.NaN,.80,.30,.70),1e-9);
        assertEquals(1.0,DocumentRetrievalService.combineRetrievalScores(4.0,2.0,.30,.70),1e-9);
        assertEquals(.80,DocumentRetrievalService.combineRetrievalScores(.40,.80,-1,0),1e-9);
        assertEquals(.40,DocumentRetrievalService.calculateFinalScore(Double.POSITIVE_INFINITY,2.0,.50,-3),1e-9);
    }

    @Test void exactPhraseAndSectionHeadingImproveDeterministicRerank() {
        assertEquals(.08,DocumentRetrievalService.exactPhraseBonus("spring security",
                "Spring Security protects web applications."),1e-9);
        assertEquals(.04,DocumentRetrievalService.exactPhraseBonus("spring security",
                "Spring provides authentication and authorization. Security filters enforce the policy."),1e-9);
        assertEquals(.08,DocumentRetrievalService.sectionHeadingBonus("spring security",
                "3. Spring Security"),1e-9);
        assertEquals(.08,DocumentRetrievalService.sectionHeadingBonus("tri tue nhan tao",
                "Chương 1: Trí tuệ nhân tạo"),1e-9);
        assertEquals(0,DocumentRetrievalService.sectionHeadingBonus("spring security",
                "Java collections"),1e-9);
    }

    @Test void procedureAndComparisonQuestionsPreferMatchingEvidenceShape() {
        assertEquals(.12,DocumentRetrievalService.taskIntentBonus(
                "Làm thế nào để cấu hình Spring Security?",
                "Bước 1 tạo SecurityFilterChain. Tiếp theo cấu hình quyền truy cập."),1e-9);
        assertEquals(.12,DocumentRetrievalService.taskIntentBonus(
                "So sánh authentication và authorization",
                "Authentication xác minh danh tính, trong khi authorization kiểm tra quyền."),1e-9);
        assertEquals(0,DocumentRetrievalService.taskIntentBonus(
                "So sánh authentication và authorization",
                "Tài liệu tham khảo Spring Security."),1e-9);
    }

    @Test void combinedRuleBasedBonusIsBounded() {
        assertEquals(.24,DocumentRetrievalService.deterministicRerankBonus(
                "Giải thích khái niệm Spring Boot","spring boot","Spring Boot",
                "Spring Boot is a framework. Spring Boot helps create stand-alone applications."),1e-9);
    }

    @Test void defaultWeightsAre70PercentSemanticAnd30PercentKeyword() {
        var props = new AssistantProperties();
        assertEquals(0.70, props.getSemanticWeight(), 1e-9);
        assertEquals(0.30, props.getKeywordWeight(), 1e-9);

        // Both normalized scores present: 0.70 * semantic + 0.30 * keyword
        double hybrid = DocumentRetrievalService.combineRetrievalScores(0.40, 0.90,
                props.getKeywordWeight(), props.getSemanticWeight());
        assertEquals(0.70 * 0.90 + 0.30 * 0.40, hybrid, 1e-9);

        // Semantic-strong chunk outranks keyword-strong chunk under 70/30 even after calculateFinalScore rerank
        double semanticStrongHybrid = DocumentRetrievalService.combineRetrievalScores(0.40, 0.90, 0.30, 0.70);
        double keywordStrongHybrid = DocumentRetrievalService.combineRetrievalScores(0.90, 0.40, 0.30, 0.70);
        double finalSemanticStrong = DocumentRetrievalService.calculateFinalScore(semanticStrongHybrid, 0.5, 0.5, 0.5);
        double finalKeywordStrong = DocumentRetrievalService.calculateFinalScore(keywordStrongHybrid, 0.5, 0.5, 0.5);
        assertTrue(finalSemanticStrong > finalKeywordStrong);
    }
}
