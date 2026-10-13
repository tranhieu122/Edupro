package com.hieu.edurepo.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử giới hạn tần suất gửi tin nhắn tới Trợ lý AI (Document Assistant Rate Limiter Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li><b>Chống DoS / Lạm dụng Token AI:</b> Giới hạn số lượng câu hỏi một IP hoặc Client có thể gửi tới EduBot trong một khoảng thời gian.</li>
 *   <li><b>Tính cô lập giữa các Client (Client Isolation):</b> Việc Client A bị giới hạn tần suất (Rate Limit) không được làm ảnh hưởng đến Client B.</li>
 *   <li><b>Khả năng chịu lỗi với Client Key rỗng:</b> Xử lý an toàn khi clientIp bị null hoặc blank mà không gây crash ứng dụng.</li>
 * </ul>
 */
class DocumentAssistantRateLimiterTest {

    /**
     * Kiểm thử cho phép các request trong ngưỡng giới hạn và chặn khi vượt ngưỡng:
     * <ul>
     *   <li><b>Given:</b> Bộ giới hạn tần suất với hạn mức 5 request (limit = 5).</li>
     *   <li><b>When:</b> Client gửi liên tiếp 5 request.</li>
     *   <li><b>Then:</b> Cả 5 request đều được cấp phép {@code tryAcquire == true}. Ở request thứ 6, 
     *       kết quả trả về {@code false} và thời gian chờ {@code retryAfterSeconds} lớn hơn 0.</li>
     * </ul>
     */
    // Test Case: IT45
    @Test
    @DisplayName("Cấp phép request trong hạn mức và chặn đứng ở request vượt ngưỡng kèm thời gian retry")
    void allowsRequestsWithinLimit() {
        DocumentAssistantRateLimiter limiter = new DocumentAssistantRateLimiter(5);
        String clientIp = "192.168.1.100";

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.tryAcquire(clientIp), "Request " + (i + 1) + " phải được cho phép");
        }

        assertFalse(limiter.tryAcquire(clientIp), "Request thứ 6 phải bị từ chối do vượt hạn mức");
        assertTrue(limiter.getRetryAfterSeconds(clientIp) > 0, "Thời gian chờ Retry-After phải lớn hơn 0 giây");
    }

    /**
     * Kiểm thử tính cô lập giữa các Client khác nhau:
     * <ul>
     *   <li><b>Given:</b> Hai địa chỉ IP riêng biệt: Client A (10.0.0.1) và Client B (10.0.0.2).</li>
     *   <li><b>When:</b> Client A gửi hết hạn mức và bị chặn.</li>
     *   <li><b>Then:</b> Client B vẫn gửi được bình thường, chứng minh hạn mức được tính độc lập theo từng client.</li>
     * </ul>
     */
    // Test Case: UT46
    @Test
    @DisplayName("Hạn mức độc lập giữa các Client: Client A bị chặn không ảnh hưởng đến Client B")
    void isolatesDifferentClients() {
        DocumentAssistantRateLimiter limiter = new DocumentAssistantRateLimiter(2);
        String clientA = "10.0.0.1";
        String clientB = "10.0.0.2";

        assertTrue(limiter.tryAcquire(clientA));
        assertTrue(limiter.tryAcquire(clientA));
        assertFalse(limiter.tryAcquire(clientA), "Client A phải bị chặn ở lần thứ 3");

        // Client B không bị ảnh hưởng bởi việc Client A bị chặn
        assertTrue(limiter.tryAcquire(clientB), "Client B phải được cho phép ở lần 1");
        assertTrue(limiter.tryAcquire(clientB), "Client B phải được cho phép ở lần 2");
        assertFalse(limiter.tryAcquire(clientB), "Client B chỉ bị chặn khi chính nó vượt hạn mức");
    }

    /**
     * Kiểm thử xử lý an toàn khi khóa định danh Client là null hoặc khoảng trắng:
     * <ul>
     *   <li><b>Given:</b> Khóa Client gửi vào là null, chuỗi rỗng "" hoặc "   ".</li>
     *   <li><b>When:</b> Gọi hàm {@code tryAcquire}.</li>
     *   <li><b>Then:</b> Không ném lỗi NullPointerException, gom vào nhóm fallback chung và vẫn áp dụng rate limit khi pool đầy.</li>
     * </ul>
     */
    // Test Case: UT46
    @Test
    @DisplayName("Xử lý an toàn và bền bỉ khi clientKey bị null hoặc chuỗi khoảng trắng")
    void handlesNullOrBlankClientKeyGracefully() {
        DocumentAssistantRateLimiter limiter = new DocumentAssistantRateLimiter(3);
        assertTrue(limiter.tryAcquire(null));
        assertTrue(limiter.tryAcquire(""));
        assertTrue(limiter.tryAcquire("   "));
        assertFalse(limiter.tryAcquire(null), "Phải giới hạn nhóm client không xác định khi pool đã đầy");
    }
}
