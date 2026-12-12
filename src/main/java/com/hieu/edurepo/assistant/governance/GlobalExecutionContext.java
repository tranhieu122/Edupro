package com.hieu.edurepo.assistant.governance;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Global Execution Safety Context shared across ALL 6 Agents (Phase 06.5 – §11).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Single shared request budget across nested agent calls (child agents NEVER reset parent budgets!).</li>
 *   <li>Hard caps: max 2 Reflection revisions across entire request, max 4 nested agent depth,
 *       max 3 transient retries, max 10 RAG chunks, and distinct LLM/tool budgets for
 *       {@code INTERACTIVE_CHAT} vs {@code NIGHT_AGENT_BATCH}.</li>
 *   <li>Prevents re-entrant Reflection self-calls and Reflection ↔ Knowledge / Corrective RAG infinite loops.</li>
 * </ul>
 */
public final class GlobalExecutionContext {

    public enum WorkloadProfile {
        INTERACTIVE_CHAT,
        NIGHT_AGENT_BATCH
    }

    public record ResourceBudget(
            int maxReflectionRevisions,
            int maxTransientRetries,
            int maxAgentNestingDepth,
            int maxRagChunks,
            int maxLlmCalls,
            int maxToolCalls
    ) {
        public static ResourceBudget forInteractiveChat() {
            return new ResourceBudget(2, 3, 4, 10, 4, 8);
        }
        public static ResourceBudget forNightAgentBatch() {
            return new ResourceBudget(2, 3, 4, 10, 12, 80);
        }
    }

    private static final ThreadLocal<GlobalExecutionContext> CURRENT = new ThreadLocal<>();

    private final String requestId;
    private final String correlationId;
    private final String parentTaskId;
    private final String executionPrincipal;
    private final WorkloadProfile profile;
    private final ResourceBudget budget;
    private final Instant deadline;

    private final AtomicInteger executionDepth = new AtomicInteger(0);
    private final AtomicInteger reflectionRevisionsUsed = new AtomicInteger(0);
    private final AtomicInteger toolCallCount = new AtomicInteger(0);
    private final AtomicInteger llmCallCount = new AtomicInteger(0);
    private final AtomicInteger retryCount = new AtomicInteger(0);
    private final AtomicBoolean reflectionActiveOnThread = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final List<String> activeAgentStack = Collections.synchronizedList(new ArrayList<>());

    public GlobalExecutionContext(
            String requestId,
            String correlationId,
            String parentTaskId,
            String executionPrincipal,
            WorkloadProfile profile,
            ResourceBudget budget,
            Instant deadline
    ) {
        this.requestId = (requestId == null || requestId.isBlank()) ? "req_" + UUID.randomUUID().toString().substring(0, 10) : requestId;
        this.correlationId = (correlationId == null || correlationId.isBlank()) ? this.requestId : correlationId;
        this.parentTaskId = parentTaskId;
        this.executionPrincipal = executionPrincipal == null ? "anonymous" : executionPrincipal;
        this.profile = profile == null ? WorkloadProfile.INTERACTIVE_CHAT : profile;
        this.budget = budget != null ? budget
                : (this.profile == WorkloadProfile.NIGHT_AGENT_BATCH
                ? ResourceBudget.forNightAgentBatch() : ResourceBudget.forInteractiveChat());
        this.deadline = deadline != null ? deadline : Instant.now().plusSeconds(120);
    }

    public static GlobalExecutionContext current() {
        return CURRENT.get();
    }

    public static Scope openOrJoin(
            String requestId, String principal, WorkloadProfile profile, Instant deadline) {
        GlobalExecutionContext existing = CURRENT.get();
        if (existing != null) {
            return new Scope(existing, false); // NEVER resets existing parent budget!
        }
        GlobalExecutionContext fresh = new GlobalExecutionContext(
                requestId, requestId, null, principal, profile, null, deadline);
        CURRENT.set(fresh);
        return new Scope(fresh, true);
    }

    public static final class Scope implements AutoCloseable {
        private final GlobalExecutionContext ctx;
        private final boolean owner;

        Scope(GlobalExecutionContext ctx, boolean owner) {
            this.ctx = ctx;
            this.owner = owner;
        }

        public GlobalExecutionContext context() { return ctx; }

        @Override
        public void close() {
            if (owner) {
                CURRENT.remove();
            }
        }
    }

    /** Enters a nested agent call; throws IllegalStateException if nesting depth exceeds max (4). */
    public AutoCloseable enterAgent(String agentId) {
        int depth = executionDepth.incrementAndGet();
        if (depth > budget.maxAgentNestingDepth()) {
            executionDepth.decrementAndGet();
            throw new IllegalStateException("GLOBAL_MAX_AGENT_DEPTH_EXCEEDED: depth=" + depth + " > " + budget.maxAgentNestingDepth());
        }
        activeAgentStack.add(agentId);
        return () -> {
            activeAgentStack.remove(agentId);
            executionDepth.decrementAndGet();
        };
    }

    /** Guards against re-entrant / recursive Reflection self-calls (§4, §10). */
    public boolean tryEnterReflection() {
        return reflectionActiveOnThread.compareAndSet(false, true);
    }

    public void exitReflection() {
        reflectionActiveOnThread.set(false);
    }

    public boolean isReflectionActiveOnThread() {
        return reflectionActiveOnThread.get();
    }

    /** Consumes 1 revision from the global cross-agent budget (max 2 per request). */
    public boolean tryConsumeReflectionRevision() {
        while (true) {
            int cur = reflectionRevisionsUsed.get();
            if (cur >= budget.maxReflectionRevisions()) return false;
            if (reflectionRevisionsUsed.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public boolean tryConsumeToolCall() {
        while (true) {
            int cur = toolCallCount.get();
            if (cur >= budget.maxToolCalls()) return false;
            if (toolCallCount.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public boolean tryConsumeLlmCall() {
        while (true) {
            int cur = llmCallCount.get();
            if (cur >= budget.maxLlmCalls()) return false;
            if (llmCallCount.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public boolean tryConsumeRetry() {
        while (true) {
            int cur = retryCount.get();
            if (cur >= budget.maxTransientRetries()) return false;
            if (retryCount.compareAndSet(cur, cur + 1)) return true;
        }
    }

    public int clampRagChunks(int requested) {
        return Math.max(0, Math.min(requested, Math.min(10, budget.maxRagChunks())));
    }

    public boolean isExpiredOrCancelled() {
        return cancelled.get() || Instant.now().isAfter(deadline);
    }

    public void cancel() { cancelled.set(true); }

    public String requestId() { return requestId; }
    public String correlationId() { return correlationId; }
    public String parentTaskId() { return parentTaskId; }
    public String executionPrincipal() { return executionPrincipal; }
    public WorkloadProfile profile() { return profile; }
    public ResourceBudget budget() { return budget; }
    public Instant deadline() { return deadline; }
    public int executionDepth() { return executionDepth.get(); }
    public int reflectionRevisionsUsed() { return reflectionRevisionsUsed.get(); }
    public int toolCallCount() { return toolCallCount.get(); }
    public int llmCallCount() { return llmCallCount.get(); }
    public int retryCount() { return retryCount.get(); }
    public boolean isCancelled() { return cancelled.get(); }
}
