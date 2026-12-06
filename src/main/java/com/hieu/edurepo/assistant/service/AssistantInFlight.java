package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** Coalesces only concurrent identical requests; no completed answer is retained. */
final class AssistantInFlight<T> {
    private final ConcurrentHashMap<Object, CompletableFuture<T>> pending = new ConcurrentHashMap<>();
    private final int maxEntries;
    private final int waitSeconds;

    AssistantInFlight(int maxEntries, int waitSeconds) {
        this.maxEntries = Math.max(1, maxEntries);
        this.waitSeconds = Math.max(1, waitSeconds);
    }

    T run(Object key, Supplier<T> operation) {
        Objects.requireNonNull(key);
        var mine = new CompletableFuture<T>();
        CompletableFuture<T> existing;
        synchronized (pending) {
            existing = pending.get(key);
            if (existing == null) {
                if (pending.size() >= maxEntries)
                    throw new AssistantFailure(503, "ASSISTANT_BUSY", "Trợ lý đang bận. Vui lòng thử lại sau.");
                pending.put(key, mine);
            }
        }
        if (existing != null) return await(existing);
        try {
            T result = operation.get();
            mine.complete(result);
            return result;
        } catch (RuntimeException | Error failed) {
            mine.completeExceptionally(failed);
            throw failed;
        } finally {
            pending.remove(key, mine);
        }
    }

    private T await(CompletableFuture<T> existing) {
            try { return existing.get(waitSeconds, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssistantFailure(503, "REQUEST_INTERRUPTED", "Lượt hỏi bị gián đoạn.");
            } catch (TimeoutException timedOut) {
                throw new AssistantFailure(504, "REQUEST_TIMEOUT", "Lượt hỏi chờ quá lâu.");
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof RuntimeException runtime) throw runtime;
                if (failed.getCause() instanceof Error error) throw error;
                throw new IllegalStateException("Assistant request failed", failed.getCause());
            }
    }
}
