package com.hieu.edurepo.assistant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class AssistantWorkflowBudget extends OncePerRequestFilter {
    private static final ThreadLocal<Budget> CURRENT = new ThreadLocal<>();
    private final AssistantProperties properties;

    public AssistantWorkflowBudget(AssistantProperties properties) {
        this.properties = properties;
    }

    static final class Budget {
        private final long deadline;
        private final int maxCalls;
        private final int maxInputTokens;
        private int calls;
        private int inputTokens;

        Budget(AssistantProperties properties) {
            deadline = System.nanoTime() + Duration.ofSeconds(properties.getTimeoutSeconds()).toNanos();
            maxCalls = properties.getMaxOpenAiCallsPerWorkflow();
            maxInputTokens = properties.getMaxWorkflowInputTokens();
        }

        long remainingNanos() {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0)
                throw new AssistantFailure(504, "PROVIDER_TIMEOUT", "Đã hết thời gian xử lý AI. Vui lòng thử lại.");
            return remaining;
        }

        boolean hasCallRemaining() { return calls < maxCalls; }
        int calls() { return calls; }

        Duration reserve(String payload, Duration maxTimeout) {
            long remaining = remainingNanos();
            int estimated = AssistantProperties.estimateTokens(payload);
            if (!hasCallRemaining() || estimated > maxInputTokens - inputTokens)
                throw new AssistantFailure(429, "RATE_LIMITED",
                        "Yêu cầu đã đạt giới hạn lượt gọi hoặc dữ liệu gửi đến AI. Hãy thu hẹp yêu cầu.");
            calls++;
            inputTokens += estimated;
            return Duration.ofNanos(Math.min(remaining, maxTimeout.toNanos()));
        }
    }

    static Budget currentOrNew(AssistantProperties properties) {
        Budget budget = CURRENT.get();
        return budget != null ? budget : new Budget(properties);
    }

    static Duration reserveIfActive(String payload, Duration timeout) {
        Budget budget = CURRENT.get();
        return budget != null ? budget.reserve(payload, timeout) : timeout;
    }

    static <T> HttpResponse<T> send(HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws Exception {
        // Wait for the full body within the same budget, including a slow response after headers.
        var pending = client.sendAsync(request, handler);
        try {
            return pending.get(request.timeout().orElseThrow().toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            pending.cancel(true);
            throw new HttpTimeoutException("Provider response deadline exceeded");
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            throw interrupted;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Exception cause) throw cause;
            throw failed;
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !request.getMethod().equals("POST") || !(path.startsWith("/api/assistant/")
                || path.startsWith("/api/reviews/ai/") || path.startsWith("/api/admin/assistant/rubric/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        CURRENT.set(new Budget(properties));
        try {
            chain.doFilter(request, response);
        } finally {
            CURRENT.remove();
        }
    }
}
