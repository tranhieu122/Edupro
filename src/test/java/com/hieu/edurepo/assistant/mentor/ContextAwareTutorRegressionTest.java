package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent.Intent;
import com.hieu.edurepo.assistant.mentor.MentorDtos.GenerateRoadmapRequest;
import com.hieu.edurepo.assistant.service.ConversationService.GlobalTurn;
import com.hieu.edurepo.assistant.service.ConversationalQueryResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class ContextAwareTutorRegressionTest {

    @Autowired
    private ContextualTutorService tutorService;

    @Autowired
    private LearningRoadmapService roadmapService;

    @Autowired
    private LearningProfileService profileService;

    @Autowired
    private ConversationalQueryResolver conversationalResolver;

    private static final String AI_ENGINEER_CURRICULUM = """
            ### Giáo trình học tập AI Engineer trong 6 tháng (24 tuần)

            - Tuần 1: Biến và kiểu dữ liệu trong Python, Toán tử, Câu lệnh điều kiện, Vòng lặp
            - Tuần 2: Hàm, Cấu trúc dữ liệu Python, Xử lý ngoại lệ và Đọc tệp
            - Tuần 3: NumPy, Pandas và Tiền xử lý dữ liệu
            - Tuần 4: Trực quan hóa dữ liệu và Dự án nhỏ tháng 1
            """;

    private static final String IELTS_CURRICULUM = """
            ### Lộ trình Ngôn ngữ Anh IELTS 6.5 trong 3 tháng (12 tuần)

            - Tuần 1: Ngữ pháp các thì cốt lõi, Cấu trúc câu phức, Từ vựng học thuật
            - Tuần 2: Kỹ năng Reading Skimming và Scanning
            """;

    @Test
    void regression_startWeek12ImmediatelyTeachesWithoutAskingForTopic() {
        long uid = 99101L;
        String sid = "sess-regression-1";
        List<GlobalTurn> history = List.of(new GlobalTurn(
                "Hãy xây dựng giáo trình học tập AI Engineer trong 6 tháng gồm 24 tuần",
                AI_ENGINEER_CURRICULUM,
                "INTERNAL_ADVICE"
        ));

        // 1. "Bắt đầu tuần 1 2 đi" -> MUST be recognized as follow-up (never hits shared cache!)
        assertThat(conversationalResolver.isFollowUp("Bắt đầu tuần 1 2 đi")).isTrue();

        var step1 = tutorService.tryHandle(uid, sid, "Bắt đầu tuần 1 2 đi", history);
        assertThat(step1.handled()).isTrue();
        assertThat(step1.detectedIntent()).isEqualTo(Intent.START_LEARNING);
        assertThat(step1.rewrittenRagQuery()).contains("Biến và kiểu dữ liệu").contains("AI Engineer");
        assertThat(step1.result().answerMarkdown())
                .contains("Tuần 1–2")
                .contains("Biến và kiểu dữ liệu")
                .doesNotContain("Bạn hãy nêu rõ khái niệm hoặc chủ đề muốn tìm trong kho tài liệu");
        assertThat(step1.result().structuredBlocks())
                .noneMatch(b -> "tutor_lesson_card".equals(b.type()));

        // 2. "tôi chưa hiểu phần này" -> EXPLAIN_PREVIOUS_CONTENT
        var step2 = tutorService.tryHandle(uid, sid, "tôi chưa hiểu phần này", history);
        assertThat(step2.handled()).isTrue();
        assertThat(step2.detectedIntent()).isEqualTo(Intent.EXPLAIN_PREVIOUS_CONTENT);
        assertThat(step2.result().answerMarkdown()).contains("Biến và kiểu dữ liệu");

        // 3. "cho ví dụ khác" -> REQUEST_EXAMPLE
        var step3 = tutorService.tryHandle(uid, sid, "cho ví dụ khác", history);
        assertThat(step3.handled()).isTrue();
        assertThat(step3.detectedIntent()).isEqualTo(Intent.REQUEST_EXAMPLE);
        assertThat(step3.result().answerMarkdown()).contains("Biến và kiểu dữ liệu");

        // 4. "cho tôi bài tập" -> REQUEST_EXERCISE
        var step4 = tutorService.tryHandle(uid, sid, "cho tôi bài tập", history);
        assertThat(step4.handled()).isTrue();
        assertThat(step4.detectedIntent()).isEqualTo(Intent.REQUEST_EXERCISE);
        assertThat(step4.result().answerMarkdown()).contains("Bài tập thực hành");

        // 5. User submits code solution -> SUBMIT_ANSWER
        var step5 = tutorService.tryHandle(uid, sid, "name = \"An\"\nage = 21\nprint(name, age)", history);
        assertThat(step5.handled()).isTrue();
        assertThat(step5.detectedIntent()).isEqualTo(Intent.SUBMIT_ANSWER);

        // 6. "học tiếp đi" -> CONTINUE_LEARNING advances to Lesson 2 (Toán tử)
        var step6 = tutorService.tryHandle(uid, sid, "học tiếp đi", history);
        assertThat(step6.handled()).isTrue();
        assertThat(step6.detectedIntent()).isEqualTo(Intent.CONTINUE_LEARNING);
        assertThat(step6.result().answerMarkdown()).contains("Toán tử");

        // 7. "phần này tôi biết rồi, bỏ qua phần này" -> SKIP_LESSON advances to Lesson 3 (Câu lệnh điều kiện)
        var step7 = tutorService.tryHandle(uid, sid, "phần này tôi biết rồi, bỏ qua phần này", history);
        assertThat(step7.handled()).isTrue();
        assertThat(step7.detectedIntent()).isEqualTo(Intent.SKIP_LESSON);
        assertThat(step7.result().answerMarkdown()).contains("Câu lệnh điều kiện");
    }

    @Test
    void crossSessionResumeAndSwitchingMajorWithoutConfusion() {
        long uid = 99102L;
        roadmapService.generateAndSaveRoadmap(uid, new GenerateRoadmapRequest(
                "Spring Boot Backend", "Java Backend Engineer", "Công nghệ phần mềm", 6, "PROJECT_BASED", true));

        // Open a brand new session with empty turn history -> resumes persisted DB roadmap
        var resumed = tutorService.tryHandle(uid, "brand-new-session", "học tiếp bài hôm qua", List.of());
        assertThat(resumed.handled()).isTrue();
        assertThat(resumed.detectedIntent()).isEqualTo(Intent.CONTINUE_LEARNING);
        assertThat(resumed.result().answerMarkdown()).containsIgnoringCase("Spring Boot");

        // Switch to a different curriculum (IELTS) in a new session -> must NOT confuse with Spring Boot
        List<GlobalTurn> ieltsHistory = List.of(new GlobalTurn(
                "Tạo lộ trình IELTS 6.5", IELTS_CURRICULUM, "INTERNAL_ADVICE"));
        var switched = tutorService.tryHandle(uid, "ielts-session", "bắt đầu tuần 1 đi", ieltsHistory);
        assertThat(switched.handled()).isTrue();
        assertThat(switched.result().answerMarkdown())
                .contains("Ngữ pháp các thì cốt lõi")
                .doesNotContain("Spring Boot");
    }

    @Test
    void checklistIsShownOnlyWhenRequestedAndViewingDoesNotAdvanceTheLesson() {
        long uid = 99104L;
        String sid = "progress-on-request";
        var history = List.of(new GlobalTurn("Tạo giáo trình AI Engineer", AI_ENGINEER_CURRICULUM, "MENTOR_RESULT"));
        var started = tutorService.tryHandle(uid, sid, "Bắt đầu tuần 1 đi", history);
        assertThat(started.result().structuredBlocks()).noneMatch(b -> "tutor_lesson_card".equals(b.type()));

        var first = tutorService.tryHandle(uid, sid, "Xem tiến độ học tập", history);
        assertThat(first.detectedIntent()).isEqualTo(Intent.SHOW_LEARNING_PROGRESS);
        var firstCard = first.result().structuredBlocks().stream().filter(b -> "tutor_lesson_card".equals(b.type())).findFirst().orElseThrow();
        assertThat(firstCard.payload().get("checklist")).isInstanceOf(List.class);

        var again = tutorService.tryHandle(uid, sid, "Cho tôi xem checklist", history);
        assertThat(again.detectedIntent()).isEqualTo(Intent.SHOW_LEARNING_PROGRESS);
        var secondCard = again.result().structuredBlocks().stream().filter(b -> "tutor_lesson_card".equals(b.type())).findFirst().orElseThrow();
        assertThat(secondCard.payload().get("currentLessonTitle")).isEqualTo(firstCard.payload().get("currentLessonTitle"));
        assertThat(secondCard.payload().get("completedCount")).isEqualTo(firstCard.payload().get("completedCount"));

        var explanation = tutorService.tryHandle(uid, sid, "Tôi chưa hiểu phần này", history);
        assertThat(explanation.result().structuredBlocks()).noneMatch(b -> "tutor_lesson_card".equals(b.type()));
    }

    @Test
    void worksEvenWhenLongTermMemoryIsDisabled() {
        long uid = 99103L;
        profileService.updateProfile(uid, new MentorDtos.UpdateProfileRequest(
                null, null, null, null, null, null, false));

        List<GlobalTurn> history = List.of(new GlobalTurn(
                "Tạo giáo trình AI Engineer", AI_ENGINEER_CURRICULUM, "MENTOR_RESULT"));
        var outcome = tutorService.tryHandle(uid, "no-ltm-session", "bắt đầu tuần 1 2 đi", history);
        assertThat(outcome.handled()).isTrue();
        assertThat(outcome.detectedIntent()).isEqualTo(Intent.START_LEARNING);
        assertThat(outcome.result().answerMarkdown()).contains("Biến và kiểu dữ liệu");
    }
}
