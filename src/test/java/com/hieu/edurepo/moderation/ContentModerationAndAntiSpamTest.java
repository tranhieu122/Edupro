package com.hieu.edurepo.moderation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ContentModerationAndAntiSpamTest {

    @Autowired
    private ContentModerationService moderationService;

    @Autowired
    private ModerationPolicyService policyService;

    @Autowired
    private UserViolationService violationService;

    @Autowired
    private UserViolationRepository violationRepository;

    @Autowired
    private UserRestrictionRepository restrictionRepository;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void test01_cleanCommentIsAllowed() {
        var decision = moderationService.moderateComment(
                9001L, "USER", 101L,
                "Tài liệu Spring Boot này trình bày rất rõ ràng, có ví dụ thực tế dễ hiểu.");
        assertThat(decision.isAllowed()).isTrue();
        assertThat(decision.riskScore()).isLessThan(30);
    }

    @Test
    void test02_legitimateNegativeReviewsAreNeverBlocked() {
        List<String> validNegativeReviews = List.of(
                "Chất lượng tài liệu quá kém, thiếu nhiều ví dụ và giải thích khó hiểu.",
                "Giày không đẹp như ảnh, đường may hơi lệch nên tôi không hài lòng.",
                "Tôi muốn đổi trả và hoàn tiền vì sản phẩm giao sai phiên bản."
        );
        long uid = 9002L;
        for (int i = 0; i < validNegativeReviews.size(); i++) {
            var decision = moderationService.moderateComment(uid + i, "USER", 102L, validNegativeReviews.get(i));
            assertThat(decision.isAllowed())
                    .as("Negative review must be allowed: %s", validNegativeReviews.get(i))
                    .isTrue();
        }
    }

    @Test
    void test03_academicWhitelistPreventsFalsePositives() {
        List<String> academicTexts = List.of(
                "Bài giảng giải phẫu cơ thể người và sinh sản ở động vật có vú.",
                "Hướng dẫn phòng chống SQL injection và tấn công mạng trên hệ thống Web.",
                "Cơ chế chết tế bào theo chương trình (Apoptosis) và phá hủy tế bào ung thư.",
                "Phân tích độc tố vi rút và cách khai thác lỗ hổng bảo mật."
        );
        long uid = 9010L;
        for (int i = 0; i < academicTexts.size(); i++) {
            var decision = moderationService.moderateChatbotInput(uid + i, "USER", "CHATBOT_GLOBAL", academicTexts.get(i));
            assertThat(decision.isAllowed())
                    .as("Academic term must be allowed: %s", academicTexts.get(i))
                    .isTrue();
        }
    }

    @Test
    void test04_vietnameseProfanityAccentedBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9020L, "USER", 103L, "địt mẹ tài liệu này viết như rác"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> {
                    var mre = (ModerationRejectedException) ex;
                    assertThat(mre.getHttpStatus()).isEqualTo(400);
                    assertThat(mre.getRiskScore()).isGreaterThanOrEqualTo(60);
                });
        assertThatThrownBy(() -> moderationService.moderateComment(90201L, "USER", 103L,
                "sao người đăng tải tài liệu này ngu vậy, thế cũng đòi viết sách. cho chó viết còn hay hơn"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getRiskScore()).isGreaterThanOrEqualTo(60));
        assertThatThrownBy(() -> moderationService.moderateComment(90202L, "ADMIN", 103L,
                "khóa mõm nó lại cho tao thằng nguu"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getRiskScore()).isGreaterThanOrEqualTo(60));
        // Diacritic-safe check: "ngủ", "nguồn", "người đăng tải" must NEVER be false-blocked
        assertThat(moderationService.moderateComment(90203L, "USER", 103L,
                "Nguồn tài liệu này rất tốt, người đăng tải chia sẻ rất có tâm, đọc xong ngủ ngon.").isAllowed()).isTrue();
    }

    @Test
    void test05_unaccentedProfanityBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9021L, "USER", 103L, "du ma cai nay chan qua"))
                .isInstanceOf(ModerationRejectedException.class);
        assertThatThrownBy(() -> moderationService.moderateComment(9022L, "USER", 103L, "thang oc cho viet bai"))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void targetedPersonalInsultInReviewIsBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(
                90221L, "USER", 103L,
                "Tài liệu này kém chất lượng, tác giả ngu ngốc, dẫn dắt thiếu kiến thức"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getDecision())
                        .isEqualTo(ContentModerationService.DECISION_REJECT));
    }

    @Test
    void test06_obfuscatedLeetspeakBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9023L, "USER", 104L, "f@ck this document"))
                .isInstanceOf(ModerationRejectedException.class);
        assertThatThrownBy(() -> moderationService.moderateComment(9024L, "USER", 104L, "d!t me cai he thong nay"))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void test07_spacedAndSpecialCharObfuscationBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9025L, "USER", 105L, "d . u . m . a qua te"))
                .isInstanceOf(ModerationRejectedException.class);
        assertThatThrownBy(() -> moderationService.moderateComment(9026L, "USER", 105L, "f.u.c.k you"))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void test08_invisibleUnicodeCharsStrippedAndBlocked() {
        String sneaky = "đ\u200Bị\u200Ct\u200D m\uFEFFẹ tài liệu này";
        assertThatThrownBy(() -> moderationService.moderateComment(9027L, "USER", 106L, sneaky))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void test09_fuzzyMisspellingBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9028L, "USER", 107L, "you are a motherfuker"))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void test10_spamAdsBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9029L, "USER", 108L, "Vào ngay nhà cái uy tín cá độ bóng đá nhận thưởng"))
                .isInstanceOf(ModerationRejectedException.class);
    }

    @Test
    void test11_xssInjectionBlocked() {
        assertThatThrownBy(() -> moderationService.moderateComment(9030L, "USER", 109L, "<script>alert('xss')</script>"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getRiskScore()).isGreaterThanOrEqualTo(90));
    }

    @Test
    void test12_exactDuplicateCommentBlocked() {
        String text = "Tài liệu cơ sở dữ liệu quan hệ rất hữu ích cho sinh viên năm ba.";
        var first = moderationService.moderateComment(9031L, "USER", 110L, text);
        assertThat(first.isAllowed()).isTrue();

        assertThatThrownBy(() -> moderationService.moderateComment(9031L, "USER", 110L, text))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getReasonCode()).isEqualTo("EXACT_DUPLICATE_SPAM"));
    }

    @Test
    void test13_nearDuplicateCommentBlocked() {
        var first = moderationService.moderateComment(9032L, "USER", 111L,
                "Tài liệu lập trình mạng Java socket và đa luồng này viết cực kỳ chi tiết dễ hiểu.");
        assertThat(first.isAllowed()).isTrue();

        assertThatThrownBy(() -> moderationService.moderateComment(9032L, "USER", 111L,
                "Tài liệu lập trình mạng Java socket và đa luồng này viết cực kỳ chi tiết dễ hiểu lắm"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getReasonCode()).isEqualTo("NEAR_DUPLICATE_SPAM"));
    }

    @Test
    void test14_commentRateLimitReturns429WithRetryAfter() {
        long uid = 9040L;
        for (int i = 1; i <= 5; i++) {
            var d = moderationService.moderateComment(uid, "USER", 112L, "Bình luận hợp lệ số " + i + " về chương " + (i * 10));
            assertThat(d.isAllowed()).isTrue();
        }
        assertThatThrownBy(() -> moderationService.moderateComment(uid, "USER", 112L, "Bình luận thứ sáu vượt quá giới hạn mỗi phút"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> {
                    var mre = (ModerationRejectedException) ex;
                    assertThat(mre.getHttpStatus()).isEqualTo(429);
                    assertThat(mre.getDecision()).isEqualTo(ContentModerationService.DECISION_RATE_LIMITED);
                    assertThat(mre.getRetryAfterSeconds()).isGreaterThan(0L);
                });
    }

    @Test
    void test15_chatbotRateLimitUserVsAdminUnlimited() {
        long userUid = 9050L;
        for (int i = 1; i <= 10; i++) {
            var d = moderationService.moderateChatbotInput(userUid, "USER", "CHATBOT_GLOBAL", "Câu hỏi học thuật số " + i + " về thuật toán");
            assertThat(d.isAllowed()).isTrue();
        }
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(userUid, "USER", "CHATBOT_GLOBAL", "Câu hỏi thứ mười một bị giới hạn"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getHttpStatus()).isEqualTo(429));

        long adminUid = 9051L;
        for (int i = 1; i <= 15; i++) {
            var d = moderationService.moderateChatbotInput(adminUid, "ADMIN", "CHATBOT_GLOBAL", "Câu hỏi kiểm tra của quản trị viên số " + i);
            assertThat(d.isAllowed()).isTrue();
        }
    }

    @Test
    void test16_chatbotBlockedInputAndOutputSanitization() {
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(9060L, "USER", "CHATBOT_GLOBAL", "đồ ngu trả lời tao đi"))
                .isInstanceOf(ModerationRejectedException.class);

        String sanitized = moderationService.moderateChatbotOutput("<script>alert(1)</script> Đây là câu trả lời");
        assertThat(sanitized).doesNotContain("<script>");

        String safe = moderationService.moderateChatbotOutput("Spring Boot sử dụng Dependency Injection và Auto-Configuration.");
        assertThat(safe).contains("Spring Boot");
    }

    @Test
    void test17_progressiveEscalationAutoExpireAndAdminLift() {
        long uid = 9070L;
        // Simulate 3 violations spaced > 3 seconds apart by adjusting lastViolationAt
        for (int i = 1; i <= 3; i++) {
            violationRepository.findById(uid).ifPresent(v -> {
                v.setLastViolationAt(LocalDateTime.now().minusSeconds(10));
                violationRepository.save(v);
            });
            violationService.recordViolation(uid, "COMMENT", 80, "PROFANITY_TEST_" + i);
        }

        Optional<UserRestrictionEntity> active = violationService.findActiveRestriction(uid, "COMMENT");
        assertThat(active).isPresent();
        assertThat(violationService.remainingSeconds(active.get())).isGreaterThan(0L);

        // Blocked while restriction is active
        assertThatThrownBy(() -> moderationService.moderateComment(uid, "USER", 120L, "Bình luận sạch nhưng đang bị hạn chế"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(((ModerationRejectedException) ex).getDecision())
                        .isEqualTo(ContentModerationService.DECISION_RESTRICTED));

        // Admin lifts restriction -> user immediately unblocked
        boolean lifted = violationService.liftRestriction(active.get().getId(), 1L);
        assertThat(lifted).isTrue();
        assertThat(violationService.findActiveRestriction(uid, "COMMENT")).isEmpty();

        // Auto-expiration check: expired restriction in DB is ignored
        UserRestrictionEntity expired = new UserRestrictionEntity();
        expired.setUserId(uid);
        expired.setFeatureScope("COMMENT");
        expired.setReason("EXPIRED_TEST");
        expired.setRestrictedUntil(LocalDateTime.now().minusMinutes(1));
        expired.setActive(true);
        restrictionRepository.save(expired);
        assertThat(violationService.findActiveRestriction(uid, "COMMENT")).isEmpty();
    }

    @Test
    void test18_adminDynamicKeywordAddAndDeleteInvalidatesCache() {
        String customBadWord = "zxyzbadterm999";
        assertThat(moderationService.previewCheck("Nội dung chứa " + customBadWord, "REVIEW_COMMENT").isAllowed()).isTrue();

        ModerationKeywordEntity added = policyService.addKeyword(customBadWord, "PROFANITY", "CRITICAL", false);
        assertThat(moderationService.previewCheck("Nội dung chứa " + customBadWord, "REVIEW_COMMENT").isBlocked()).isTrue();

        policyService.deleteKeyword(added.getId());
        assertThat(moderationService.previewCheck("Nội dung chứa " + customBadWord, "REVIEW_COMMENT").isAllowed()).isTrue();
    }

    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void test19_adminModerationEndpointsWorkForAdmin() throws Exception {
        mockMvc.perform(get("/admin/moderation"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/moderation/analytics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpis.totalChecked").exists())
                .andExpect(jsonPath("$.kpis.blockedComments").exists());

        var res = mockMvc.perform(post("/api/admin/moderation/keywords")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"term\":\"testbadkeyword888\",\"category\":\"PROFANITY\",\"severity\":\"HIGH\",\"regex\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keyword.term").value("testbadkeyword888"))
                .andReturn();

        String body = res.getResponse().getContentAsString();
        String idStr = body.replaceAll(".*\"id\"\\s*:\\s*(\\d+).*", "$1");
        mockMvc.perform(delete("/api/admin/moderation/keywords/" + idStr).with(csrf()))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(username = "student", roles = "USER")
    void test20_nonAdminForbiddenOnAdminModerationAndPrecheckAllowed() throws Exception {
        mockMvc.perform(get("/admin/moderation"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/moderation/analytics"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/moderation/precheck")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Tài liệu này rất hay\",\"contentType\":\"REVIEW_COMMENT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("ALLOW"));

        mockMvc.perform(post("/api/moderation/precheck")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"đồ ngu vcl\",\"contentType\":\"REVIEW_COMMENT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("REJECT"));
    }

    @Test
    void test21_p95LatencyBenchmarkUnder50ms() {
        List<String> samples = List.of(
                "Tài liệu Spring Boot và JPA rất dễ hiểu cho sinh viên.",
                "Giày không đẹp như ảnh, chất lượng quá kém cần đổi trả.",
                "Phân tích lỗ hổng SQL injection và tấn công mạng trong Web.",
                "địt mẹ viết gì mà khó hiểu thế",
                "d . u . m . a f@ck this",
                "Vào ngay nhà cái uy tín cá độ bóng đá"
        );
        // Warmup JVM & Caffeine caches
        for (int i = 0; i < 30; i++) {
            moderationService.previewCheck(samples.get(i % samples.size()), "REVIEW_COMMENT");
        }

        int iterations = 200;
        double[] latenciesMs = new double[iterations];
        double sum = 0;
        for (int i = 0; i < iterations; i++) {
            long t0 = System.nanoTime();
            moderationService.previewCheck(samples.get(i % samples.size()), "REVIEW_COMMENT");
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            latenciesMs[i] = ms;
            sum += ms;
        }
        Arrays.sort(latenciesMs);
        double avgMs = sum / iterations;
        double p95Ms = latenciesMs[(int) Math.ceil(iterations * 0.95) - 1];
        System.out.printf("[MODERATION_BENCHMARK] iterations=%d avg=%.3fms p95=%.3fms max=%.3fms%n",
                iterations, avgMs, p95Ms, latenciesMs[iterations - 1]);

        assertThat(p95Ms).as("P95 moderation latency must be < 50ms").isLessThan(50.0);
    }
}
