package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.MentorDtos.StructuredBlock;
import com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserSkillEntity;
import com.hieu.edurepo.assistant.mentor.repository.UserSkillRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Skill Gap Analysis Service:
 * - Phân biệt rõ kỹ năng SELF_REPORTED, INFERRED, QUIZ_VERIFIED, EXERCISE_VERIFIED.
 * - Không tự đánh dấu người dùng thành thạo chỉ vì họ từng hỏi về kỹ năng đó.
 * - Hỗ trợ cập nhật trình độ từ bài kiểm tra/bài tập thực tế và phát hiện khoảng trống kỹ năng.
 */
@Service
public class SkillGapAnalysisService {

    private final UserSkillRepository skillRepository;
    private final LearningProfileService profileService;

    public SkillGapAnalysisService(UserSkillRepository skillRepository, LearningProfileService profileService) {
        this.skillRepository = skillRepository;
        this.profileService = profileService;
    }

    public List<UserSkillEntity> listSkills(long userId) {
        return skillRepository.findByUserIdOrderByUpdatedAtDesc(userId);
    }

    /**
     * Ghi nhận kỹ năng từ câu hỏi (chỉ ở mức UNASSESSED / INFERRED — tuyệt đối không tự đánh dấu thành thạo).
     */
    @Transactional
    public UserSkillEntity noteMentionedSkill(long userId, String skillName) {
        if (userId <= 0 || skillName == null || skillName.isBlank()) return null;
        if (!profileService.isMemoryActive(userId)) return null;
        String key = InterestDetectionService.slugify(skillName);
        if (key.length() < 2) return null;

        return skillRepository.findByUserIdAndSkillKey(userId, key).orElseGet(() -> {
            UserSkillEntity e = new UserSkillEntity();
            e.setUserId(userId);
            e.setSkillKey(key);
            e.setSkillName(skillName.trim());
            e.setLevel(UserSkillEntity.LEVEL_UNASSESSED);
            e.setEvidenceSource(UserSkillEntity.SRC_INFERRED);
            e.setNeedsReview(false);
            return skillRepository.save(e);
        });
    }

    /**
     * Cập nhật kỹ năng từ kết quả bài kiểm tra thực tế (QUIZ_VERIFIED) hoặc bài tập (EXERCISE_VERIFIED).
     */
    @Transactional
    public UserSkillEntity recordAssessmentResult(long userId, String skillName, double scorePercent,
                                                  boolean fromExercise, String sessionId) {
        double clamped = Math.max(0.0d, Math.min(100.0d, scorePercent));
        String key = InterestDetectionService.slugify(skillName);
        UserSkillEntity skill = skillRepository.findByUserIdAndSkillKey(userId, key).orElseGet(() -> {
            UserSkillEntity e = new UserSkillEntity();
            e.setUserId(userId);
            e.setSkillKey(key);
            e.setSkillName(skillName.trim());
            return e;
        });

        skill.setEvidenceSource(fromExercise ? UserSkillEntity.SRC_EXERCISE_VERIFIED : UserSkillEntity.SRC_QUIZ_VERIFIED);
        skill.setLastScore(clamped);

        if (clamped >= 90.0d) {
            skill.setLevel(UserSkillEntity.LEVEL_ADVANCED);
            skill.setNeedsReview(false);
        } else if (clamped >= 75.0d) {
            skill.setLevel(UserSkillEntity.LEVEL_INTERMEDIATE);
            skill.setNeedsReview(false);
        } else if (clamped >= 55.0d) {
            skill.setLevel(UserSkillEntity.LEVEL_BEGINNER);
            skill.setNeedsReview(false);
        } else {
            skill.setLevel(UserSkillEntity.LEVEL_NO_FOUNDATION);
            skill.setNeedsReview(true);
        }

        UserSkillEntity saved = skillRepository.save(skill);
        String eventType = clamped >= 60.0d ? MemoryEventEntity.EVENT_PASSED_QUIZ : MemoryEventEntity.EVENT_FAILED_QUIZ;
        profileService.recordEvent(userId, skill.getSkillName(), eventType,
                String.format(Locale.US, "Đánh giá %s: %.0f/100 -> mức %s", skill.getSkillName(), clamped, skill.getLevel()),
                skill.getEvidenceSource(), sessionId);
        return saved;
    }

    /**
     * Ghi nhận kỹ năng do người dùng tự khai báo (SELF_REPORTED).
     */
    @Transactional
    public UserSkillEntity recordSelfReportedSkill(long userId, String skillName, String declaredLevel) {
        String key = InterestDetectionService.slugify(skillName);
        UserSkillEntity skill = skillRepository.findByUserIdAndSkillKey(userId, key).orElseGet(() -> {
            UserSkillEntity e = new UserSkillEntity();
            e.setUserId(userId);
            e.setSkillKey(key);
            e.setSkillName(skillName.trim());
            return e;
        });
        // Không hạ nguồn đã xác minh bằng bài kiểm tra xuống SELF_REPORTED
        if (!UserSkillEntity.SRC_QUIZ_VERIFIED.equals(skill.getEvidenceSource())
                && !UserSkillEntity.SRC_EXERCISE_VERIFIED.equals(skill.getEvidenceSource())) {
            skill.setEvidenceSource(UserSkillEntity.SRC_SELF_REPORTED);
            skill.setLevel(normalizeLevel(declaredLevel));
        }
        return skillRepository.save(skill);
    }

    public StructuredBlock buildSkillChartBlock(long userId, String title) {
        List<UserSkillEntity> skills = listSkills(userId);
        List<Map<String, Object>> rows = skills.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skillName", s.getSkillName());
            m.put("level", s.getLevel());
            m.put("levelLabel", levelLabel(s.getLevel()));
            m.put("scorePercent", levelToDisplayPercent(s.getLevel(), s.getLastScore()));
            m.put("evidenceSource", s.getEvidenceSource());
            m.put("evidenceLabel", evidenceLabel(s.getEvidenceSource()));
            m.put("needsReview", s.isNeedsReview());
            return m;
        }).toList();
        return new StructuredBlock("skill_chart", title != null ? title : "Biểu đồ năng lực & kỹ năng", Map.of(
                "skills", rows,
                "note", "Mức độ hiển thị phân biệt rõ giữa kỹ năng đã kiểm tra thực tế và kỹ năng tự khai báo/suy luận."
        ));
    }

    public static String normalizeLevel(String raw) {
        if (raw == null) return UserSkillEntity.LEVEL_UNASSESSED;
        String up = raw.trim().toUpperCase(Locale.ROOT);
        if (Set.of("UNASSESSED", "NO_FOUNDATION", "BEGINNER", "INTERMEDIATE", "ADVANCED").contains(up)) {
            return up;
        }
        return UserSkillEntity.LEVEL_UNASSESSED;
    }

    public static String levelLabel(String level) {
        return switch (level == null ? "" : level) {
            case UserSkillEntity.LEVEL_NO_FOUNDATION -> "Chưa có nền tảng";
            case UserSkillEntity.LEVEL_BEGINNER -> "Cơ bản";
            case UserSkillEntity.LEVEL_INTERMEDIATE -> "Trung cấp";
            case UserSkillEntity.LEVEL_ADVANCED -> "Nâng cao";
            default -> "Chưa đánh giá";
        };
    }

    public static String evidenceLabel(String src) {
        return switch (src == null ? "" : src) {
            case UserSkillEntity.SRC_QUIZ_VERIFIED -> "Xác nhận qua bài kiểm tra";
            case UserSkillEntity.SRC_EXERCISE_VERIFIED -> "Xác nhận qua bài tập/dự án";
            case UserSkillEntity.SRC_SELF_REPORTED -> "Người dùng tự khai báo";
            default -> "AI suy luận từ hội thoại";
        };
    }

    private static int levelToDisplayPercent(String level, Double lastScore) {
        if (lastScore != null) return (int) Math.round(lastScore);
        return switch (level == null ? "" : level) {
            case UserSkillEntity.LEVEL_NO_FOUNDATION -> 10;
            case UserSkillEntity.LEVEL_BEGINNER -> 35;
            case UserSkillEntity.LEVEL_INTERMEDIATE -> 65;
            case UserSkillEntity.LEVEL_ADVANCED -> 90;
            default -> 0;
        };
    }
}
