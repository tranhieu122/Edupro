package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantInFlightTest {
    @Test
    void identicalConcurrentRequestsUseOneOperationAndCompletedWorkIsNotCached() throws Exception {
        var gate = new CountDownLatch(1);
        var firstStarted = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var dedup = new AssistantInFlight<String>(8, 5);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> dedup.run("owner:1|request:a", () -> {
                calls.incrementAndGet();
                firstStarted.countDown();
                try { gate.await(2, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                return "answer";
            }));
            assertThat(firstStarted.await(2, TimeUnit.SECONDS)).isTrue();
            var second = workers.submit(() -> { secondStarted.countDown(); return dedup.run("owner:1|request:a", () -> {
                calls.incrementAndGet();
                return "duplicate";
            }); });
            assertThat(secondStarted.await(2, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(30);
            gate.countDown();
            assertThat(first.get()).isEqualTo("answer");
            assertThat(second.get()).isEqualTo("answer");
            assertThat(calls).hasValue(1);
        }
        assertThat(dedup.run("owner:1|request:a", () -> "next turn")).isEqualTo("next turn");
    }
}
