package com.hieu.edurepo.moderation;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ContentModerationUpgradeTest {

    @Autowired
    private ContentModerationService moderationService;

    @Autowired
    private UserViolationService violationService;

    @Autowired
    private UserViolationRepository violationRepository;

    @Test
    void obfuscatedVietnameseAndEnglishInsultsAreRejectedInComments() {
        List<String> abusiveComments = List.of(
                "[Cần cải thiện: Chất lượng file kém] sao mày trả lời ngu thế ? có biết trả lời không thế ?",
                "n.g.u thế viết gì vậy",
                "sao may n g u qua vay",
                "tài liệu này viết nguuuuu quá",
                "d0 ngu không biết gì",
                "bài viết v.c.l thật sự",
                "tác giả óc lợn viết sai hết",
                "đúng là đồ súc vật mất dạy",
                "cút đi đừng đăng nữa",
                "đi chết quách đi",
                "stupid bot useless trash"
        );

        long baseUser = 98000L;
        for (int i = 0; i < abusiveComments.size(); i++) {
            String comment = abusiveComments.get(i);
            long uid = baseUser + i;

            var preview = moderationService.previewCheck(comment, "REVIEW_COMMENT");
            assertThat(preview.decision())
                    .as("previewCheck must reject: %s", comment)
                    .isEqualTo(ContentModerationService.DECISION_REJECT);
            assertThat(preview.userMessage())
                    .isEqualTo("Bình luận chứa ngôn từ chưa phù hợp. Vui lòng chỉnh sửa trước khi gửi.");

            assertThatThrownBy(() -> moderationService.moderateComment(uid, "USER", 500L, comment))
                    .as("moderateComment must reject: %s", comment)
                    .isInstanceOf(ModerationRejectedException.class)
                    .satisfies(ex -> {
                        var mre = (ModerationRejectedException) ex;
                        assertThat(mre.getDecision()).isEqualTo(ContentModerationService.DECISION_REJECT);
                        assertThat(mre.getMessage())
                                .isEqualTo("Bình luận chứa ngôn từ chưa phù hợp. Vui lòng chỉnh sửa trước khi gửi.");
                    });
        }
    }

    @Test
    void constructiveNegativeReviewsAndAcademicTermsHaveZeroFalsePositives() {
        List<String> validTexts = List.of(
                "[Cần cải thiện: Chất lượng file kém] Tài liệu hơi khó hiểu, chữ bị mờ và cần thêm ví dụ minh họa.",
                "Tài liệu lớn về nguyên lý hệ điều hành và nguồn tham khảo rất rõ ràng.",
                "Ngữ pháp tiếng Anh chuyên ngành Công nghệ thông tin và class analysis trong Java.",
                "File cũ rồi, thiếu chương cuối nên mình chưa hài lòng lắm, mong tác giả bổ sung."
        );

        long baseUser = 98100L;
        for (int i = 0; i < validTexts.size(); i++) {
            String text = validTexts.get(i);
            var decision = moderationService.moderateComment(baseUser + i, "USER", 501L, text);
            assertThat(decision.isAllowed())
                    .as("Valid academic/constructive review must be allowed: %s", text)
                    .isTrue();
        }
    }

    @Test
    void chatbotThreeStrikeEscalationActivatesFiveHourBanAndFormatsRemainingTime() {
        long uid = 98200L;
        violationService.resetUserViolations(uid, 1L);

        // Strike 1
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(uid, "USER", "CHATBOT_GLOBAL", "sao may tra loi n.g.u the"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> assertThat(moderationService.isChatbotAbuseRejection((ModerationRejectedException) ex)).isTrue());
        var w1 = moderationService.buildChatbotAbuseReplyForUser(uid);
        assertThat(w1.violationCount()).isEqualTo(1);
        assertThat(w1.banned5Hours()).isFalse();
        assertThat(w1.replyMessage()).contains("lần 1/3").contains("5 giờ");

        // Bypass 3-second dedup window for Strike 2
        violationRepository.findById(uid).ifPresent(v -> {
            v.setLastViolationAt(LocalDateTime.now().minusSeconds(10));
            violationRepository.save(v);
        });

        // Strike 2
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(uid, "USER", "CHATBOT_GLOBAL", "bot v.c.l vo dung"))
                .isInstanceOf(ModerationRejectedException.class);
        var w2 = moderationService.buildChatbotAbuseReplyForUser(uid);
        assertThat(w2.violationCount()).isEqualTo(2);
        assertThat(w2.banned5Hours()).isFalse();
        assertThat(w2.replyMessage()).contains("lần 2/3").contains("5 giờ");

        // Bypass 3-second dedup window for Strike 3
        violationRepository.findById(uid).ifPresent(v -> {
            v.setLastViolationAt(LocalDateTime.now().minusSeconds(10));
            violationRepository.save(v);
        });

        // Strike 3 -> activates 5-hour CHATBOT restriction
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(uid, "USER", "CHATBOT_GLOBAL", "di chet quach di"))
                .isInstanceOf(ModerationRejectedException.class);
        var w3 = moderationService.buildChatbotAbuseReplyForUser(uid);
        assertThat(w3.violationCount()).isEqualTo(3);
        assertThat(w3.banned5Hours()).isTrue();
        assertThat(w3.replyMessage()).contains("lần 3/3").contains("5 giờ");

        Optional<UserRestrictionEntity> restriction = violationService.findActiveRestriction(uid, "CHATBOT");
        assertThat(restriction).isPresent();
        long remainingSec = violationService.remainingSeconds(restriction.get());
        assertThat(remainingSec).isGreaterThan(4L * 3600L); // ~5 hours

        // Next message while restricted triggers DECISION_RESTRICTED and formats polite reply
        assertThatThrownBy(() -> moderationService.moderateChatbotInput(uid, "USER", "CHATBOT_GLOBAL", "Spring Boot là gì?"))
                .isInstanceOf(ModerationRejectedException.class)
                .satisfies(ex -> {
                    var mre = (ModerationRejectedException) ex;
                    assertThat(mre.getDecision()).isEqualTo(ContentModerationService.DECISION_RESTRICTED);
                    String restrictedReply = moderationService.buildChatbotRestrictedReply(mre.getRetryAfterSeconds());
                    assertThat(restrictedReply)
                            .contains("Xin lỗi")
                            .contains("đang trong thời gian bị tạm khóa")
                            .contains("giờ");
                });
    }
}
