package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class AdaptiveWorkflowBudgetTest {
    @Test void nestedScopesCannotResetCallsOrTokensAndReleaseOnExit() {
        var properties = new AssistantProperties();
        try (var _ = AssistantWorkflowBudget.open(properties)) {
            var budget = AssistantWorkflowBudget.currentOrNew(properties);
            budget.reserve("request", Duration.ofSeconds(5));
            try (var _ = AssistantWorkflowBudget.open(properties)) {
                assertSame(budget, AssistantWorkflowBudget.currentOrNew(properties));
                budget.reserve("retry request", Duration.ofSeconds(5));
            }
            assertEquals(2, budget.calls());
            assertTrue(budget.estimatedInputTokens() > 0);
        }
        assertEquals(0, AssistantWorkflowBudget.currentOrNew(properties).calls());
    }

    @Test void tailReservationProtectsGenerationAgainstProviderRetryAndTokens() {
        var properties = new AssistantProperties();
        properties.setMaxOpenAiCallsPerWorkflow(4);
        properties.setMaxWorkflowInputTokens(1000);
        var budget = new AssistantWorkflowBudget.Budget(properties);
        try (var _ = budget.hold(3, 900, Duration.ofSeconds(10))) {
            var timeout = budget.reserve("rewrite", Duration.ofSeconds(45));
            assertTrue(timeout.compareTo(Duration.ofSeconds(35)) <= 0);
            assertThrows(AssistantFailure.class, () -> budget.reserve("retry", Duration.ofSeconds(5)));
            assertFalse(budget.canAfford(1, 1, Duration.ZERO));
        }
        budget.reserve("generation", Duration.ofSeconds(5));
        budget.reserve("repair", Duration.ofSeconds(5));
        assertEquals(3, budget.calls());
        var tokens = new AssistantWorkflowBudget.Budget(properties);
        try (var _ = tokens.hold(1, 900, Duration.ofSeconds(5))) {
            assertThrows(AssistantFailure.class, () -> tokens.reserve("x".repeat(500), Duration.ofSeconds(2)));
        }
    }

    @Test void expiredDeadlineAndInterruptCannotStartAnotherStage() throws Exception {
        var properties = new AssistantProperties();
        properties.setTimeoutSeconds(1);
        var budget = new AssistantWorkflowBudget.Budget(properties);
        // Test only; avoids waiting for a real request deadline.
        var deadline = budget.getClass().getDeclaredField("deadline");
        deadline.setAccessible(true);
        deadline.setLong(budget, System.nanoTime() - 1);
        assertEquals("PROVIDER_TIMEOUT", assertThrows(AssistantFailure.class,
                () -> budget.reserve("expired", Duration.ofSeconds(1))).code);
        try (var _ = AssistantWorkflowBudget.open(properties)) {
            Thread.currentThread().interrupt();
            try { assertThrows(AssistantFailure.class, AssistantWorkflowBudget::checkActive); }
            finally { Thread.interrupted(); }
        }
    }

    @Test void exhaustedRequestDoesNotSpendAnotherThreadsBudget() throws Exception {
        var properties = new AssistantProperties();
        properties.setMaxOpenAiCallsPerWorkflow(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CyclicBarrier(2);
            var exhausted = pool.submit(() -> {
                try (var _ = AssistantWorkflowBudget.open(properties)) {
                    var budget = AssistantWorkflowBudget.currentOrNew(properties);
                    budget.reserve("first", Duration.ofSeconds(1)); gate.await();
                    return assertThrows(AssistantFailure.class, () -> budget.reserve("second", Duration.ofSeconds(1))).code;
                }
            });
            var other = pool.submit(() -> {
                try (var _ = AssistantWorkflowBudget.open(properties)) {
                    gate.await();
                    var budget = AssistantWorkflowBudget.currentOrNew(properties);
                    budget.reserve("independent", Duration.ofSeconds(1)); return budget.calls();
                }
            });
            assertEquals("RATE_LIMITED", exhausted.get(5, TimeUnit.SECONDS));
            assertEquals(1, other.get(5, TimeUnit.SECONDS));
        }
    }
}
