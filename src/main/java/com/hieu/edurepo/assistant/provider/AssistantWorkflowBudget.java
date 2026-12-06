package com.hieu.edurepo.assistant.provider;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.security.core.context.SecurityContextHolder;
import com.hieu.edurepo.security.CustomUserPrincipal;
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

    public static final class Budget {
        private final long deadline;
        private final int maxCalls;
        private final int maxInputTokens;
        private final int adminMaxInputTokens;
        private int calls;
        private int inputTokens;
        private int heldCalls;
        private int heldTokens;
        private long heldNanos;

        public Budget(AssistantProperties properties) {
            deadline = System.nanoTime() + Duration.ofSeconds(properties.getTimeoutSeconds()).toNanos();
            maxCalls = properties.getMaxOpenAiCallsPerWorkflow();
            maxInputTokens = properties.getMaxWorkflowInputTokens();
            adminMaxInputTokens = properties.getAdminMaxWorkflowInputTokens();
        }

        long remainingNanos() {
            if (Thread.currentThread().isInterrupted())
                throw new AssistantFailure(504, "PROVIDER_TIMEOUT", "Yêu cầu AI đã bị hủy.");
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0)
                throw new AssistantFailure(504, "PROVIDER_TIMEOUT", "Đã hết thời gian xử lý AI. Vui lòng thử lại.");
            return remaining;
        }

        boolean hasCallRemaining() { return calls < maxCalls - heldCalls; }
        public int calls() { return calls; }
        public int estimatedInputTokens() { return inputTokens; }

        public boolean canAfford(int additionalCalls, int tokens, Duration minimumTime) {
            return additionalCalls <= maxCalls - calls - heldCalls
                    && tokens <= (isAdminRequest() ? adminMaxInputTokens : maxInputTokens) - inputTokens - heldTokens
                    && remainingNanos() - heldNanos >= minimumTime.toNanos();
        }

        /** Protect downstream embedding/generation (including citation repair) from HTTP retries. */
        public Scope hold(int calls, int tokens, Duration time) {
            if (!canAfford(calls, tokens, time))
                throw new AssistantFailure(429, "RATE_LIMITED", "Không đủ ngân sách cho bước AI tiếp theo.");
            heldCalls += calls;
            heldTokens += tokens;
            heldNanos += time.toNanos();
            return () -> { heldCalls -= calls; heldTokens -= tokens; heldNanos -= time.toNanos(); };
        }

        public Duration reserve(String payload, Duration maxTimeout) {
            long remaining = remainingNanos() - heldNanos;
            if (remaining <= 0)
                throw new AssistantFailure(504, "PROVIDER_TIMEOUT", "Không còn thời gian dành cho bước AI này.");
            int estimated = AssistantProperties.estimateTokens(payload);
            if (!hasCallRemaining() || estimated > (isAdminRequest() ? adminMaxInputTokens : maxInputTokens) - inputTokens - heldTokens)
                throw new AssistantFailure(429, "RATE_LIMITED",
                        "Yêu cầu đã đạt giới hạn lượt gọi hoặc dữ liệu gửi đến AI. Hãy thu hẹp yêu cầu.");
            calls++;
            inputTokens += estimated;
            return Duration.ofNanos(Math.min(remaining, maxTimeout.toNanos()));
        }
    }

    public interface Scope extends AutoCloseable { @Override void close(); }

    public static Scope open(AssistantProperties properties) {
        if (CURRENT.get() != null) return () -> {};
        CURRENT.set(new Budget(properties));
        return CURRENT::remove;
    }

    public static Scope inactiveScope() { return () -> {}; }

    public static void checkActive() {
        Budget budget = CURRENT.get();
        if (budget != null) budget.remainingNanos();
    }

    public static Budget currentOrNew(AssistantProperties properties) {
        Budget budget = CURRENT.get();
        return budget != null ? budget : new Budget(properties);
    }

    /** Role comes from the authenticated principal, never from a client request field. */
    public static boolean isAdminRequest() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof CustomUserPrincipal principal
                && principal.isEnabled() && principal.isAccountNonLocked()
                && principal.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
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
