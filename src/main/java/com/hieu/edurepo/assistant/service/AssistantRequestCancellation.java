package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/** Owner-scoped, in-process cancellation for synchronous assistant requests. */
@Service
public class AssistantRequestCancellation {
    private record Key(long owner, String requestId) {}
    private record Running(Thread thread, AtomicBoolean cancelled) {}

    private final ConcurrentHashMap<Key, Running> active = new ConcurrentHashMap<>();

    public <T> T run(long owner, String requestId, Supplier<T> work) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 64)
            return work.get();
        Key key = new Key(owner, requestId);
        Running running = new Running(Thread.currentThread(), new AtomicBoolean());
        if (active.putIfAbsent(key, running) != null)
            throw new AssistantFailure(409, "REQUEST_IN_PROGRESS",
                    "Lượt hỏi này đang được xử lý. Vui lòng đợi hoặc dừng trước khi gửi lại.");
        try {
            T result = work.get();
            if (running.cancelled().get())
                throw new AssistantFailure(409, "REQUEST_CANCELLED", "Đã dừng tạo câu trả lời.");
            return result;
        } finally {
            active.remove(key, running);
            // Servlet threads are reused; do not leak a cancellation interrupt to the next request.
            if (running.cancelled().get()) Thread.interrupted();
        }
    }

    public boolean cancel(long owner, String requestId) {
        if (requestId == null || requestId.isBlank() || requestId.length() > 64) return false;
        Running running = active.get(new Key(owner, requestId));
        if (running == null) return false;
        running.cancelled().set(true);
        running.thread().interrupt();
        return true;
    }
}
