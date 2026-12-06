package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.entity.LearningTaskEntity;
import com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserSkillEntity;
import com.hieu.edurepo.assistant.mentor.repository.LearningRoadmapRepository;
import com.hieu.edurepo.assistant.mentor.repository.LearningTaskRepository;
import com.hieu.edurepo.assistant.mentor.repository.MemoryEventRepository;
import com.hieu.edurepo.assistant.mentor.repository.RoadmapPhaseRepository;
import com.hieu.edurepo.assistant.mentor.repository.UserSkillRepository;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Multi-Signal Knowledge Gap Detection Engine (Phase 10.6).
 * Combines quiz/assessment scores, exercise/task difficulty, repeated re-explanation signals,
 * and learning progress. Strictly refuses to judge competence from a single question or from
 * merely reading a chatbot answer.
 */
@Service
public class KnowledgeGapDetectionService {

    public static final int MIN_SIGNALS_FOR_CONFIRMED_GAP = 2;

    public record KnowledgeGap(
            String topic,
            String severity,
            int signalCount,
            boolean confirmedGap,
            List<String> evidenceSignals,
            String recommendedAction
    ) {}

    private final UserSkillRepository skillRepository;
    private final LearningRoadmapRepository roadmapRepository;
    private final RoadmapPhaseRepository phaseRepository;
    private final LearningTaskRepository taskRepository;
    private final MemoryEventRepository eventRepository;

    public KnowledgeGapDetectionService(
            UserSkillRepository skillRepository,
            LearningRoadmapRepository roadmapRepository,
            RoadmapPhaseRepository phaseRepository,
            LearningTaskRepository taskRepository,
            MemoryEventRepository eventRepository
    ) {
        this.skillRepository = skillRepository;
        this.roadmapRepository = roadmapRepository;
        this.phaseRepository = phaseRepository;
        this.taskRepository = taskRepository;
        this.eventRepository = eventRepository;
    }

    public List<KnowledgeGap> detectGaps(long userId) {
        if (userId <= 0) return List.of();

        Map<String, List<String>> signalsByTopic = new LinkedHashMap<>();

        // Signal 1: Low quiz/assessment mastery scores on skills
        for (UserSkillEntity skill : skillRepository.findByUserIdOrderByUpdatedAtDesc(userId)) {
            if (skill.getSkillName() == null || skill.getSkillName().isBlank()) continue;
            String key = normalizeTopic(skill.getSkillName());
            if (skill.getLastScore() != null && skill.getLastScore() < 60.0) {
                signalsByTopic.computeIfAbsent(key, k -> new ArrayList<>())
                        .add("Điểm kiểm tra kỹ năng '" + skill.getSkillName() + "' đạt " + Math.round(skill.getLastScore()) + "% (< 60%)");
            }
            if (skill.isNeedsReview()
                    || UserSkillEntity.LEVEL_NO_FOUNDATION.equalsIgnoreCase(skill.getLevel())
                    || UserSkillEntity.LEVEL_BEGINNER.equalsIgnoreCase(skill.getLevel())) {
                if (skill.getLastScore() != null || skill.isNeedsReview()) {
                    signalsByTopic.computeIfAbsent(key, k -> new ArrayList<>())
                            .add("Mức độ thành thạo hiện tại ở mức cần củng cố (" + skill.getLevel() + ")");
                }
            }
        }

        // Signal 2: Low-scoring or skipped practice/quiz tasks in user's roadmaps
        var roadmaps = roadmapRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        for (var roadmap : roadmaps) {
            var phases = phaseRepository.findByRoadmapIdOrderByPhaseOrderAsc(roadmap.getId());
            for (var phase : phases) {
                var tasks = taskRepository.findByPhaseIdOrderByTaskOrderAsc(phase.getId());
                for (LearningTaskEntity task : tasks) {
                    String topic = normalizeTopic(phase.getTitle() != null ? phase.getTitle() : task.getTitle());
                    if (task.getQuizScore() != null && task.getQuizScore() < 60.0) {
                        signalsByTopic.computeIfAbsent(topic, k -> new ArrayList<>())
                                .add("Bài kiểm tra/thực hành '" + task.getTitle() + "' đạt " + Math.round(task.getQuizScore()) + "%");
                    }
                    if ("SKIPPED".equalsIgnoreCase(task.getStatus())) {
                        signalsByTopic.computeIfAbsent(topic, k -> new ArrayList<>())
                                .add("Đã bỏ qua nhiệm vụ '" + task.getTitle() + "'");
                    }
                }
            }
        }

        // Signal 3: Repeated struggle / re-explanation events in memory event log
        List<MemoryEventEntity> events = eventRepository.findTop20ByUserIdOrderByOccurredAtDesc(userId);
        for (MemoryEventEntity ev : events) {
            String type = ev.getEventType() == null ? "" : ev.getEventType().toUpperCase(Locale.ROOT);
            if (type.contains("STRUGGLE") || type.contains("REEXPLAIN") || type.contains("QUIZ_FAIL") || type.contains("GAP")) {
                String topic = normalizeTopic(ev.getSummary() != null ? ev.getSummary() : type);
                signalsByTopic.computeIfAbsent(topic, k -> new ArrayList<>())
                        .add("Tín hiệu cần giải thích lại / gặp khó khăn: " + (ev.getSummary() != null ? ev.getSummary() : type));
            }
        }

        List<KnowledgeGap> gaps = new ArrayList<>();
        for (var entry : signalsByTopic.entrySet()) {
            List<String> evs = entry.getValue();
            boolean confirmed = evs.size() >= MIN_SIGNALS_FOR_CONFIRMED_GAP;
            String severity = evs.size() >= 3 ? "HIGH" : (confirmed ? "MEDIUM" : "LOW_WATCH");
            String action = confirmed
                    ? "Ôn lại kiến thức nền tảng, làm 1 bài tập ngắn và kiểm tra lại để cập nhật mức độ thành thạo."
                    : "Chưa đủ bằng chứng kết luận lỗ hổng kiến thức (cần thêm kết quả bài tập hoặc bài kiểm tra).";
            gaps.add(new KnowledgeGap(entry.getKey(), severity, evs.size(), confirmed, List.copyOf(evs), action));
        }

        gaps.sort(Comparator.comparing(KnowledgeGap::confirmedGap).reversed()
                .thenComparingInt(KnowledgeGap::signalCount).reversed());
        return gaps;
    }

    private String normalizeTopic(String raw) {
        if (raw == null || raw.isBlank()) return "Chủ đề chung";
        String cleaned = raw.trim().replaceAll("^Giai đoạn\\s*\\d+\\s*[:\\-]\\s*", "");
        return cleaned.length() > 80 ? cleaned.substring(0, 80).trim() : cleaned;
    }
}
