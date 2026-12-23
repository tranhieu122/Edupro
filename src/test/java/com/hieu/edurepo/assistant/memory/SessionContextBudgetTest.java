package com.hieu.edurepo.assistant.memory;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionContextBudgetTest {
    @Test void currentQuestionAndReferenceIdsAreProtectedWhileHistoryIsTrimmedFirst() {
        var config = new AiMemoryProperties();
        var budgets = new ContextBudgetManager(config,null,null,null,null);
        String question = "QA_VERIFY_current ".repeat(130) + " ID [31,12,93]";
        var full = budgets.computeAllocation(question,"QA_VERIFY_history ".repeat(1000),"QA_VERIFY_evidence ".repeat(1000),"QA_VERIFY_web ".repeat(1000));
        assertEquals(ContextBudgetManager.estimateTokens(question),full.questionTokens());
        assertTrue(full.recentHistoryTokens() < config.getRecentHistoryTokenBudget());
        assertEquals(config.getMemoryTokenBudget(),full.longTermMemoryBudgetTokens());
        assertTrue(question.endsWith("ID [31,12,93]"));
        assertEquals(12000,config.getTotalContextTokenBudget());
    }
}
