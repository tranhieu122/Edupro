package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.cache.AiCacheEligibilityPolicy;
import com.hieu.edurepo.assistant.cache.AiCacheProperties;
import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.memory.UserMemorySettingsRepository;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.mentor.repository.*;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CareerTrackChatbotMemoryTest {

    @Test
    void learningProfileAlwaysReflectsAndSwitchesLiveAccountCareerTrack() {
        UserLearningProfileRepository profileRepo = mock(UserLearningProfileRepository.class);
        UserInterestRepository interestRepo = mock(UserInterestRepository.class);
        MemoryEventRepository eventRepo = mock(MemoryEventRepository.class);
        UserSkillRepository skillRepo = mock(UserSkillRepository.class);
        LearningRoadmapRepository roadmapRepo = mock(LearningRoadmapRepository.class);
        LearningRecommendationRepository recRepo = mock(LearningRecommendationRepository.class);
        UserMemorySettingsRepository settingsRepo = mock(UserMemorySettingsRepository.class);
        MemoryConsolidationService consolidation = mock(MemoryConsolidationService.class);
        UserRepository userRepo = mock(UserRepository.class);

        LearningProfileService service = new LearningProfileService(
                profileRepo, interestRepo, eventRepo, skillRepo, roadmapRepo, recRepo, settingsRepo, consolidation);
        ReflectionTestUtils.setField(service, "userRepository", userRepo);

        UserLearningProfileEntity stored = new UserLearningProfileEntity(42L);
        when(profileRepo.findById(42L)).thenReturn(Optional.of(stored));
        when(profileRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // 1. User selects BACKEND_DEVELOPER in /profile
        User user = new User();
        user.setId(42L);
        user.setCareerTrack("BACKEND_DEVELOPER");
        when(userRepo.findById(42L)).thenReturn(Optional.of(user));

        service.syncCareerTrackFromAccount(42L, "BACKEND_DEVELOPER");
        UserLearningProfileEntity p1 = service.getOrCreateProfile(42L);
        assertThat(p1.getCareerGoal()).isEqualTo("Backend Developer");
        assertThat(p1.getCareerGoalStatus()).isEqualTo(UserLearningProfileEntity.GOAL_CONFIRMED);
        assertThat(p1.getCurrentFocusTopic()).isEqualTo("Backend Developer");

        // 2. User switches to AI_ENGINEER in /profile -> immediately switches memory
        user.setCareerTrack("AI_ENGINEER");
        service.syncCareerTrackFromAccount(42L, "AI_ENGINEER");
        UserLearningProfileEntity p2 = service.getOrCreateProfile(42L);
        assertThat(p2.getCareerGoal()).isEqualTo("AI Engineer");
        assertThat(p2.getCareerGoalStatus()).isEqualTo(UserLearningProfileEntity.GOAL_CONFIRMED);
        assertThat(p2.getCurrentFocusTopic()).isEqualTo("AI Engineer");

        // 3. User clears careerTrack in /profile -> memory clears old careerTrack
        user.setCareerTrack(null);
        service.syncCareerTrackFromAccount(42L, null);
        UserLearningProfileEntity p3 = service.getOrCreateProfile(42L);
        assertThat(p3.getCareerGoal()).isNull();
        assertThat(p3.getCareerGoalStatus()).isEqualTo(UserLearningProfileEntity.GOAL_UNSET);
        assertThat(p3.getCurrentFocusTopic()).isNull();
    }

    @Test
    void cachePolicyRejectsPersonalizedCareerQuestions() {
        AiCacheProperties props = new AiCacheProperties();
        props.setEnabled(true);
        AiCacheEligibilityPolicy policy = new AiCacheEligibilityPolicy(new QuestionNormalizer(), props);

        var r1 = policy.evaluateQuestion("Ngành tôi chọn trong hồ sơ cần học những gì?", "REPOSITORY", false, false, null, false);
        var r2 = policy.evaluateQuestion("Tôi nên học gì tiếp theo cho định hướng của tôi?", "REPOSITORY", false, false, null, false);
        var r3 = policy.evaluateQuestion("Gợi ý tài liệu phù hợp với tôi", "REPOSITORY", false, false, null, false);

        assertThat(r1.eligible()).isFalse();
        assertThat(r2.eligible()).isFalse();
        assertThat(r3.eligible()).isFalse();
    }
}
