package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.WebSearchProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cơ chế chịu lỗi cho tìm kiếm Internet:
 * - Executor dùng chung (Virtual Threads, không tạo thread pool mới cho từng request)
 * - Giới hạn concurrency toàn cục qua Semaphore
 * - Circuit Breaker đơn giản, thread-safe (không thêm dependency ngoài)
 * - Retry có giới hạn với exponential backoff + jitter chỉ cho lỗi tạm thời (5xx/429/network)
 */
@Component
public class WebSearchResilience {

    private final WebSearchProperties properties;
    private final ExecutorService sharedExecutor;
    private final Semaphore providerPermits;
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong circuitOpenUntilMs = new AtomicLong(0L);

    public WebSearchResilience(WebSearchProperties properties) {
        this.properties = properties != null ? properties : new WebSearchProperties();
        this.sharedExecutor = Executors.newVirtualThreadPerTaskExecutor();
        this.providerPermits = new Semaphore(Math.max(1, this.properties.getMaxConcurrentProviderCalls()));
    }

    public ExecutorService executor() {
        return sharedExecutor;
    }

    public void ensureCircuitClosed() {
        long openUntil = circuitOpenUntilMs.get();
        if (openUntil > 0 && System.currentTimeMillis() < openUntil) {
            throw new AssistantFailure(503, "WEB_SEARCH_CIRCUIT_OPEN",
                    "Dịch vụ tìm kiếm Internet đang tạm ngưng do lỗi liên tiếp. Vui lòng thử lại sau ít giây.");
        }
    }

    public void recordSuccess() {
        consecutiveFailures.set(0);
        circuitOpenUntilMs.set(0L);
    }

    public void recordUpstreamFailure() {
        int failures = consecutiveFailures.incrementAndGet();
        if (failures >= properties.getCircuitBreakerFailureThreshold()) {
            circuitOpenUntilMs.set(System.currentTimeMillis()
                    + properties.getCircuitBreakerOpenSeconds() * 1000L);
        }
    }

    public boolean acquirePermit(long timeoutMs) throws InterruptedException {
        return providerPermits.tryAcquire(Math.max(50L, timeoutMs), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    public void releasePermit() {
        providerPermits.release();
    }

    public static boolean isTransientStatus(int statusCode) {
        return statusCode == 429 || statusCode == 408 || statusCode >= 500;
    }

    public static boolean isRetryableException(Throwable t) {
        return t instanceof IOException && !(t instanceof HttpTimeoutException);
    }

    public static void backoffWithJitter(int attemptIndex) throws InterruptedException {
        long baseMs = 200L * (1L << Math.min(3, Math.max(0, attemptIndex)));
        long jitterMs = ThreadLocalRandom.current().nextLong(40L, 160L);
        Thread.sleep(baseMs + jitterMs);
    }

    public boolean isCircuitOpen() {
        return circuitOpenUntilMs.get() > System.currentTimeMillis();
    }

    @PreDestroy
    public void shutdown() {
        sharedExecutor.shutdown();
    }
}
