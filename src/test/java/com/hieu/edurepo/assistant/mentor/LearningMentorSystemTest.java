package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.memory.*;
import com.hieu.edurepo.assistant.mentor.MentorDtos.*;
import com.hieu.edurepo.assistant.mentor.entity.*;
import com.hieu.edurepo.assistant.mentor.repository.*;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LearningMentorSystemTest {

    private final QuestionNormalizer normalizer = new QuestionNormalizer();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("Hỏi nhiều câu liên tiếp cùng chủ đề -> suy luận sở thích (không tự gán CAREER_GOAL) và gợi ý lộ trình có kiểm soát từ chối")
    void repeatedQuestionsDetectInterestAndRespectDismissedRecommendation() {
        UserLearningProfileRepository profileRepo = mock(UserLearningProfileRepository.class);
        UserInterestRepository interestRepo = mock(UserInterestRepository.class);
        MemoryEventRepository eventRepo = mock(MemoryEventRepository.class);
        UserSkillRepository skillRepo = mock(UserSkillRepository.class);
        LearningRoadmapRepository roadmapRepo = mock(LearningRoadmapRepository.class);
        LearningRecommendationRepository recRepo = mock(LearningRecommendationRepository.class);
        UserMemorySettingsRepository settingsRepo = mock(UserMemorySettingsRepository.class);
        MemoryConsolidationService consolidation = mock(MemoryConsolidationService.class);

        when(consolidation.isPersonalizationEnabled(1L)).thenReturn(true);
        when(consolidation.isLongTermMemoryEnabled(1L)).thenReturn(true);
        when(consolidation.getSettings(1L)).thenReturn(new UserMemorySettingsEntity(1L));
        when(profileRepo.findById(1L)).thenReturn(Optional.of(new UserLearningProfileEntity(1L)));
        when(profileRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(roadmapRepo.findByUserIdOrderByUpdatedAtDesc(1L)).thenReturn(List.of());

        Map<String, UserInterestEntity> store = new HashMap<>();
        AtomicLong idGen = new AtomicLong(1);
        when(interestRepo.findByUserIdAndTopicKey(eq(1L), anyString())).thenAnswer(inv -> Optional.ofNullable(store.get(inv.getArgument(1))));
        when(interestRepo.save(any(UserInterestEntity.class))).thenAnswer(inv -> {
            UserInterestEntity e = inv.getArgument(0);
            if (e.getId() == null) e.setId(idGen.getAndIncrement());
            store.put(e.getTopicKey(), e);
            return e;
        });

        LearningProfileService profileService = new LearningProfileService(
                profileRepo, interestRepo, eventRepo, skillRepo, roadmapRepo, recRepo, settingsRepo, consolidation);
        InterestDetectionService interestService = new InterestDetectionService(
                interestRepo, profileRepo, profileService, consolidation, normalizer);
        ProactiveRecommendationService proactiveService = new ProactiveRecommendationService(
                recRepo, interestRepo, roadmapRepo, profileService);

        // 3 câu hỏi liên tiếp về Python / Machine Learning
        var i1 = interestService.observeInteraction(1L, "s1", "Tôi muốn tìm hiểu về Machine Learning cơ bản").orElseThrow();
        assertEquals(UserInterestEntity.TYPE_TEMPORARY, i1.getInterestType());

        var i2 = interestService.observeInteraction(1L, "s1", "Giải thích về Machine Learning và thuật toán phân loại").orElseThrow();
        assertEquals(UserInterestEntity.TYPE_INFERRED, i2.getInterestType());
        assertNotEquals(UserInterestEntity.TYPE_CAREER_GOAL, i2.getInterestType(), "Must never auto-assign CAREER_GOAL from questions");

        var i3 = interestService.observeInteraction(1L, "s1", "Tối ưu mô hình Machine Learning nâng cao như thế nào?").orElseThrow();
        assertEquals(3, i3.getMentionCount());

        // Chưa có đề xuất nào trước đó -> kích hoạt gợi ý lộ trình
        when(recRepo.findByUserIdAndShownAtAfterOrderByShownAtDesc(eq(1L), any())).thenReturn(List.of());
        when(recRepo.findTopByUserIdAndRecKeyOrderByShownAtDesc(eq(1L), anyString())).thenReturn(Optional.empty());
        when(recRepo.save(any(LearningRecommendationEntity.class))).thenAnswer(inv -> {
            LearningRecommendationEntity r = inv.getArgument(0);
            r.setId(50L);
            return r;
        });

        Optional<StructuredBlock> offer = proactiveService.evaluateProactiveOffer(1L, i3);
        assertTrue(offer.isPresent());
        assertEquals("memory_confirmation", offer.get().type());

        // Người dùng từ chối đề xuất -> không gợi ý lặp lại nữa
        LearningRecommendationEntity dismissed = new LearningRecommendationEntity();
        dismissed.setId(50L);
        dismissed.setUserId(1L);
        dismissed.setRecKey("roadmap_offer:" + i3.getTopicKey());
        dismissed.setStatus(LearningRecommendationEntity.STATUS_DISMISSED);
        when(recRepo.findTopByUserIdAndRecKeyOrderByShownAtDesc(eq(1L), eq("roadmap_offer:" + i3.getTopicKey())))
                .thenReturn(Optional.of(dismissed));

        assertTrue(proactiveService.evaluateProactiveOffer(1L, i3).isEmpty(), "Dismissed recommendation must not reappear");
    }

    @Test
    @DisplayName("Tắt bộ nhớ dài hạn và xóa bộ nhớ: không ghi mới, xóa đồng bộ nhưng giữ nguyên lộ trình đã lưu")
    void disablingAndWipingMemoryRespectsPrivacyAndPreservesRoadmaps() {
        UserLearningProfileRepository profileRepo = mock(UserLearningProfileRepository.class);
        UserInterestRepository interestRepo = mock(UserInterestRepository.class);
        MemoryEventRepository eventRepo = mock(MemoryEventRepository.class);
        UserSkillRepository skillRepo = mock(UserSkillRepository.class);
        LearningRoadmapRepository roadmapRepo = mock(LearningRoadmapRepository.class);
        LearningRecommendationRepository recRepo = mock(LearningRecommendationRepository.class);
        UserMemorySettingsRepository settingsRepo = mock(UserMemorySettingsRepository.class);
        MemoryConsolidationService consolidation = mock(MemoryConsolidationService.class);

        UserMemorySettingsEntity disabledSettings = new UserMemorySettingsEntity(2L);
        disabledSettings.setLongTermMemoryEnabled(false);
        when(consolidation.isPersonalizationEnabled(2L)).thenReturn(false);
        when(consolidation.isLongTermMemoryEnabled(2L)).thenReturn(false);
        when(consolidation.getSettings(2L)).thenReturn(disabledSettings);

        UserLearningProfileEntity p2 = new UserLearningProfileEntity(2L);
        p2.setMemoryVersion(1L);
        when(profileRepo.findById(2L)).thenReturn(Optional.of(p2));
        when(profileRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        LearningProfileService profileService = new LearningProfileService(
                profileRepo, interestRepo, eventRepo, skillRepo, roadmapRepo, recRepo, settingsRepo, consolidation);
        InterestDetectionService interestService = new InterestDetectionService(
                interestRepo, profileRepo, profileService, consolidation, normalizer);

        // Khi tắt bộ nhớ dài hạn -> không ghi sở thích và không bơm memory vào prompt
        assertTrue(interestService.observeInteraction(2L, "s2", "Học về Marketing và Kinh tế").isEmpty());
        assertEquals("", profileService.buildContextualMemoryPrompt(2L, "Marketing là gì?", 500));
        verify(interestRepo, never()).save(any());

        // Khi xóa bộ nhớ hội thoại -> xóa sạch items/summaries/index/interests/events/recs, tăng memoryVersion, KHÔNG xóa roadmap
        profileService.wipeConversationalMemoryPreservingRoadmaps(2L);
        verify(consolidation).deleteAllUserMemory(2L);
        verify(interestRepo).deleteByUserId(2L);
        verify(eventRepo).deleteByUserId(2L);
        verify(recRepo).deleteByUserId(2L);
        verify(roadmapRepo, never()).delete(any());
        assertEquals(2L, p2.getMemoryVersion());
    }

    @Test
    @DisplayName("Tạo lộ trình (fallback khi AI trả JSON lỗi), tiến độ tính ở Backend, Adaptive Learning khi điểm thấp, đổi lịch học và chặn truy cập chéo user")
    void roadmapGenerationProgressAdaptiveAndCrossUserSecurity() {
        LearningRoadmapRepository roadmapRepo = mock(LearningRoadmapRepository.class);
        RoadmapPhaseRepository phaseRepo = mock(RoadmapPhaseRepository.class);
        LearningTaskRepository taskRepo = mock(LearningTaskRepository.class);
        RoadmapVersionRepository versionRepo = mock(RoadmapVersionRepository.class);
        LearningProfileService profileService = mock(LearningProfileService.class);
        SkillGapAnalysisService skillGapService = mock(SkillGapAnalysisService.class);
        LearningResourceService resourceService = mock(LearningResourceService.class);
        AssistantProperties props = new AssistantProperties();
        props.setEnabled(true);
        props.setOpenAiApiKey("test-key");
        props.setOpenAiModel("gpt-5-nano");
        RubricAiProvider brokenAi = mock(RubricAiProvider.class);
        when(brokenAi.evaluate(anyString(), anyString()))
                .thenReturn(new RubricAiProvider.RubricModelResult("{ invalid json !!!", "gpt-5-nano", 100, 50, 150, 200, 100L));

        when(profileService.getOrCreateProfile(10L)).thenReturn(new UserLearningProfileEntity(10L));
        when(skillGapService.listSkills(10L)).thenReturn(List.of());
        when(resourceService.findGroundedResources(anyString(), anyInt())).thenReturn(List.of());

        AtomicLong idGen = new AtomicLong(100);
        Map<Long, LearningRoadmapEntity> roadmaps = new HashMap<>();
        List<RoadmapPhaseEntity> phases = new ArrayList<>();
        List<LearningTaskEntity> tasks = new ArrayList<>();
        List<RoadmapVersionEntity> versions = new ArrayList<>();

        when(roadmapRepo.findFirstByUserIdAndStatusOrderByUpdatedAtDesc(eq(10L), eq(LearningRoadmapEntity.STATUS_ACTIVE)))
                .thenAnswer(inv -> roadmaps.values().stream()
                        .filter(r -> r.getUserId().equals(10L) && LearningRoadmapEntity.STATUS_ACTIVE.equals(r.getStatus()))
                        .findFirst());
        when(roadmapRepo.save(any(LearningRoadmapEntity.class))).thenAnswer(inv -> {
            LearningRoadmapEntity r = inv.getArgument(0);
            if (r.getId() == null) r.setId(idGen.getAndIncrement());
            roadmaps.put(r.getId(), r);
            return r;
        });
        when(roadmapRepo.findByIdAndUserId(anyLong(), anyLong())).thenAnswer(inv -> {
            LearningRoadmapEntity r = roadmaps.get(inv.getArgument(0));
            return (r != null && r.getUserId().equals(inv.getArgument(1))) ? Optional.of(r) : Optional.empty();
        });
        when(roadmapRepo.existsById(anyLong())).thenAnswer(inv -> roadmaps.containsKey(inv.getArgument(0)));
        when(phaseRepo.save(any(RoadmapPhaseEntity.class))).thenAnswer(inv -> {
            RoadmapPhaseEntity p = inv.getArgument(0);
            if (p.getId() == null) p.setId(idGen.getAndIncrement());
            phases.add(p);
            return p;
        });
        when(phaseRepo.findByRoadmapIdOrderByPhaseOrderAsc(anyLong())).thenAnswer(inv ->
                phases.stream().filter(p -> p.getRoadmapId().equals(inv.getArgument(0))).toList());
        when(phaseRepo.findById(anyLong())).thenAnswer(inv ->
                phases.stream().filter(p -> p.getId().equals(inv.getArgument(0))).findFirst());
        when(taskRepo.save(any(LearningTaskEntity.class))).thenAnswer(inv -> {
            LearningTaskEntity t = inv.getArgument(0);
            if (t.getId() == null) {
                t.setId(idGen.getAndIncrement());
                tasks.add(t);
            }
            return t;
        });
        when(taskRepo.findByRoadmapIdOrderByTaskOrderAsc(anyLong())).thenAnswer(inv ->
                tasks.stream().filter(t -> t.getRoadmapId().equals(inv.getArgument(0))).toList());
        when(taskRepo.findById(anyLong())).thenAnswer(inv ->
                tasks.stream().filter(t -> t.getId().equals(inv.getArgument(0))).findFirst());
        when(versionRepo.save(any(RoadmapVersionEntity.class))).thenAnswer(inv -> {
            RoadmapVersionEntity v = inv.getArgument(0);
            versions.add(v);
            return v;
        });
        when(versionRepo.findByRoadmapIdOrderByVersionNumberDesc(anyLong())).thenReturn(versions);

        LearningRoadmapService service = new LearningRoadmapService(
                roadmapRepo, phaseRepo, taskRepo, versionRepo, profileService, skillGapService,
                resourceService, props, brokenAi, mapper);

        // 1. Tạo lộ trình (AI trả JSON lỗi -> fallback thành công, không crash)
        Map<String, Object> created = service.generateAndSaveRoadmap(10L,
                new GenerateRoadmapRequest("Computer Vision", "AI Engineer", "CNTT", 8, "PRACTICAL", true));
        long roadmapId = ((Number) created.get("id")).longValue();
        assertEquals(0, created.get("progressPercent"));
        assertFalse(tasks.isEmpty());

        // 2. Hoàn thành bài tập 1 -> Backend tính lại % tiến độ thực tế > 0
        long firstTaskId = tasks.get(0).getId();
        Map<String, Object> afterComplete = service.updateTaskProgress(10L, firstTaskId,
                new UpdateTaskRequest("COMPLETED", null, "Đã nắm vững lý thuyết"));
        assertTrue(((Number) afterComplete.get("progressPercent")).intValue() > 0);

        // 3. Điểm đánh giá thấp (45/100) ở bài 2 -> chuyển NEEDS_REVIEW + adaptiveNotice
        long secondTaskId = tasks.get(1).getId();
        Map<String, Object> afterLowQuiz = service.updateTaskProgress(10L, secondTaskId,
                new UpdateTaskRequest(null, 45.0, null));
        assertEquals(LearningTaskEntity.STATUS_NEEDS_REVIEW, tasks.get(1).getStatus());
        assertNotNull(afterLowQuiz.get("adaptiveNotice"));

        // 4. Tiếp tục bài học ở phiên mới -> trỏ đúng bài NEEDS_REVIEW
        Map<String, Object> cont = service.getContinueContext(10L, roadmapId);
        @SuppressWarnings("unchecked")
        Map<String, Object> nextTask = (Map<String, Object>) cont.get("task");
        assertEquals(secondTaskId, ((Number) nextTask.get("id")).longValue());

        // 5. Thay đổi thời gian học -> tăng version và lưu lịch sử phiên bản
        Map<String, Object> rescheduled = service.updateSchedule(10L, roadmapId, new UpdateScheduleRequest(4, "Bận thi cuối kỳ"));
        assertEquals(2, rescheduled.get("version"));
        assertEquals(2, versions.size());

        // 6. Tài khoản khác (user 99) cố truy cập lộ trình của user 10 -> 403 ROADMAP_ACCESS_DENIED
        AssistantFailure denied = assertThrows(AssistantFailure.class, () -> service.getRoadmapDetail(99L, roadmapId));
        assertEquals(403, denied.status);
        assertEquals("ROADMAP_ACCESS_DENIED", denied.code);
    }

    @Test
    @DisplayName("Không tìm thấy học liệu phù hợp -> trả thông báo minh bạch, không bịa tên tài liệu")
    void emptyResourcesReturnsHonestNoticeWithoutHallucination() {
        LearningResourceService resourceService = new LearningResourceService(null, null, null);
        List<ResourceRef> refs = resourceService.findGroundedResources("Quantum Biology", 3);
        assertTrue(refs.isEmpty());

        StructuredBlock block = resourceService.buildResourceBlock("Quantum Biology", refs);
        assertEquals("resource_list", block.type());
        assertTrue(String.valueOf(block.payload().get("emptyMessage")).contains("chưa tìm thấy tài liệu phù hợp"));
    }
}
