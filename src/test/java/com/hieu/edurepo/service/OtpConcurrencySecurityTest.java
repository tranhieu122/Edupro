package com.hieu.edurepo.service;

import com.hieu.edurepo.entity.AuthOtpToken;
import com.hieu.edurepo.enums.OtpPurpose;
import com.hieu.edurepo.repository.AuthOtpTokenRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kiểm thử an toàn luồng và phòng chống tấn công Race Condition khi xác thực OTP (OTP Concurrency Security Test).
 * <p>
 * Mục đích kiểm thử:
 * <ul>
 *   <li>Ngăn chặn tấn công tiêu thụ OTP trùng lặp (Double Spending): Khi 10 luồng gửi mã OTP đúng cùng 1 thời điểm, chỉ duy nhất 1 luồng được chấp thuận.</li>
 *   <li>Phòng thủ tấn công dò quét vét cạn (Brute-Force Attack): Khóa token vĩnh viễn khi số lần thử vượt quá ngưỡng cho phép (maxAttempts = 5).</li>
 *   <li>Kiểm tra chuẩn hóa định dạng Email (Case-Insensitive): Ngăn chặn việc lách luật phân biệt chữ hoa, chữ thường trong địa chỉ email.</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:otp_concurrency_test;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "app.upload.dir=target/otp-concurrency-test-uploads"
})
class OtpConcurrencySecurityTest {

    @Autowired
    private OtpService otpService;

    @Autowired
    private AuthOtpTokenRepository tokenRepository;

    /**
     * Kiểm thử xác thực OTP đồng thời cao điểm ngăn chặn tái sử dụng mã (Race Condition Double-Spending):
     * <ul>
     *   <li><b>Given:</b> Một mã OTP hợp lệ được phát hành cho email đăng ký mới.</li>
     *   <li><b>When:</b> Khởi chạy 10 luồng đồng thời thông qua {@link CountDownLatch} để cùng gọi {@code verify()} tại đúng 1 mili-giây.</li>
     *   <li><b>Then:</b> Chỉ có duy nhất 1 luồng nhận kết quả {@code VALID}; 9 luồng còn lại bị từ chối; token được đánh dấu đã tiêu thụ (consumedAt != null).</li>
     * </ul>
     */
    // Test Case: UT67
    @Test
    @DisplayName("P1-CONC-01: Xác thực OTP đồng thời cao điểm phải ngăn chặn việc tiêu thụ trùng lặp (chỉ 1 luồng thành công)")
    void concurrentOtpVerification_shouldAllowOnlyOneSuccess() throws InterruptedException {
        String email = "concurrent-verify-" + UUID.randomUUID() + "@edurepo.vn";
        OtpService.OtpIssue issue = otpService.issue(email, OtpPurpose.REGISTER);
        String correctCode = issue.code();

        int threadCount = 10;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threadCount);

        List<OtpService.OtpVerification> results = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger validCount = new AtomicInteger(0);

        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    OtpService.OtpVerification result = otpService.verify(email, OtpPurpose.REGISTER, correctCode);
                    results.add(result);
                    if (result == OtpService.OtpVerification.VALID) {
                        validCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    // Exception is also recorded if database deadlock/conflict occurs
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Fire all 10 threads at the exact same millisecond
        assertTrue(doneLatch.await(10, TimeUnit.SECONDS), "All verification threads should finish in 10s");
        executor.shutdown();

        // Under transactional execution, only 1 thread should consume the token.
        // If race condition exists without locking, multiple threads might both read consumedAt == null
        // and both set consumedAt = now.
        assertEquals(1, validCount.get(), 
                "Only exactly 1 thread should get VALID result; concurrent reuse must be blocked!");

        AuthOtpToken token = tokenRepository.findById(issue.tokenId()).orElseThrow();
        assertNotNull(token.getConsumedAt(), "Token must be marked consumed");
    }

    /**
     * Kiểm thử dò quét mã đồng thời (Brute-Force) phải kích hoạt cơ chế khóa mã và không vượt quá số lần thử:
     * <ul>
     *   <li><b>Given:</b> Một mã OTP đặt lại mật khẩu với giới hạn thử tối đa.</li>
     *   <li><b>When:</b> 15 luồng đồng thời gửi các mã sai ngẫu nhiên nhằm phá khóa.</li>
     *   <li><b>Then:</b> Biến đếm số lần thử được ghi nhận đầy đủ, token bị vô hiệu hóa hoặc đánh dấu consumed; sau đó nhập mã đúng vẫn bị từ chối.</li>
     * </ul>
     */
    // Test Case: UT67
    @Test
    @DisplayName("P1-SEC-02: Tấn công Brute-force đồng thời phải kích hoạt khóa token và vô hiệu hóa các lần thử tiếp theo")
    void concurrentBruteForce_shouldLockToken() throws InterruptedException {
        String email = "bruteforce-" + UUID.randomUUID() + "@edurepo.vn";
        OtpService.OtpIssue issue = otpService.issue(email, OtpPurpose.PASSWORD_RESET);

        int totalAttempts = 15;
        ExecutorService executor = Executors.newFixedThreadPool(totalAttempts);
        CountDownLatch readyLatch = new CountDownLatch(totalAttempts);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(totalAttempts);

        List<OtpService.OtpVerification> results = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < totalAttempts; i++) {
            final String wrongCode = String.format("%06d", 900000 + i);
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    OtpService.OtpVerification result = otpService.verify(email, OtpPurpose.PASSWORD_RESET, wrongCode);
                    results.add(result);
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        assertTrue(doneLatch.await(10, TimeUnit.SECONDS));
        executor.shutdown();

        // Ensure token ends up in locked or consumed state
        AuthOtpToken token = tokenRepository.findById(issue.tokenId()).orElseThrow();
        assertNotNull(token.getConsumedAt(), "Token must be marked consumed once locked or expired");
        assertTrue(token.getAttempts() >= 5, "Token attempts counter must record wrong attempts");

        // Subsequent verification with the right code must fail because it's locked
        OtpService.OtpVerification followUp = otpService.verify(email, OtpPurpose.PASSWORD_RESET, issue.code());
        assertNotEquals(OtpService.OtpVerification.VALID, followUp, "Token must not be valid after brute-force lockout");
    }

    /**
     * Kiểm thử chuẩn hóa địa chỉ email không phân biệt chữ hoa, chữ thường:
     * <ul>
     *   <li><b>Given:</b> Email đăng ký sử dụng chữ hoa, chữ thường xen kẽ ("MixedCase...EduRepo.VN").</li>
     *   <li><b>When:</b> Người dùng xác thực mã OTP bằng email viết thường hoàn toàn ("mixedcase...edurepo.vn").</li>
     *   <li><b>Then:</b> Hệ thống tự động chuẩn hóa chữ thường và xác thực thành công (VALID).</li>
     * </ul>
     */
    // Test Case: UT67
    @Test
    @DisplayName("P2-SEC-03: Chuẩn hóa email ngăn chặn việc lách luật phân biệt chữ hoa, chữ thường")
    void emailNormalization_handlesCasingConsistently() {
        String baseEmail = "MixedCase." + UUID.randomUUID() + "@EduRepo.VN";
        OtpService.OtpIssue issue = otpService.issue(baseEmail, OtpPurpose.REGISTER);

        // Verification using lowercase version
        OtpService.OtpVerification result = otpService.verify(baseEmail.toLowerCase(), OtpPurpose.REGISTER, issue.code());
        assertEquals(OtpService.OtpVerification.VALID, result, "Verification must succeed regardless of email case");
    }
}
