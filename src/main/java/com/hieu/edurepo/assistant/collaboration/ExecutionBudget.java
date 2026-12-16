package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

public final class ExecutionBudget {
    private final long started = System.nanoTime();
    private final long deadline;
    private final int maxCalls, maxInputTokens;
    private final AtomicInteger calls = new AtomicInteger(), tokens = new AtomicInteger();
    public ExecutionBudget(long timeoutMs, int maxCalls, int maxInputTokens) {
        if (timeoutMs < 1 || maxCalls < 0 || maxInputTokens < 1) throw new IllegalArgumentException("Invalid budget");
        deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        this.maxCalls = maxCalls; this.maxInputTokens = maxInputTokens;
    }
    public void check(BooleanSupplier cancelled) {
        if (Thread.currentThread().isInterrupted() || (cancelled != null && cancelled.getAsBoolean()))
            throw new AssistantFailure(499, "CANCELLED", "Đã dừng workflow.");
        if (remainingMillis() <= 0) throw new AssistantFailure(504, "WORKFLOW_TIMEOUT", "Workflow đã hết thời gian.");
    }
    public void reserveModel(int inputTokens) {
        check(null);
        if (inputTokens < 0 || calls.incrementAndGet() > maxCalls || tokens.addAndGet(inputTokens) > maxInputTokens)
            throw new AssistantFailure(429, "COLLABORATION_BUDGET", "Đã đạt giới hạn xử lý workflow.");
    }
    public int modelCalls() { return calls.get(); }
    public long elapsedMillis() { return (System.nanoTime()-started)/1_000_000; }
    public long remainingMillis() { return Math.max(0, (deadline - System.nanoTime()) / 1_000_000); }
}
