package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssistantRequestCancellationTest {
    @Test
    void onlyOwnerCanInterruptAnActiveRequestAndDuplicateWorkIsRejected() throws Exception {
        var cancellation = new AssistantRequestCancellation();
        var started = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        CompletableFuture<Void> request = CompletableFuture.runAsync(() ->
                assertThrows(RuntimeException.class, () -> cancellation.run(7, "client-1", () -> {
                    started.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException stopped) {
                        interrupted.set(true);
                        throw new RuntimeException(stopped);
                    }
                    return "unreachable";
                })));
        assertTrue(started.await(2, TimeUnit.SECONDS));
        assertFalse(cancellation.cancel(8, "client-1"));
        AssistantFailure duplicate = assertThrows(AssistantFailure.class,
                () -> cancellation.run(7, "client-1", () -> "duplicate"));
        assertEquals("REQUEST_IN_PROGRESS", duplicate.code);
        assertTrue(cancellation.cancel(7, "client-1"));
        request.get(2, TimeUnit.SECONDS);
        assertTrue(interrupted.get());
        assertFalse(cancellation.cancel(7, "client-1"));
        assertEquals("next", cancellation.run(7, "client-1", () -> "next"));
    }
}
