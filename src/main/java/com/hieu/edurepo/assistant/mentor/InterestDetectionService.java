package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.cache.QuestionNormalizer;
import com.hieu.edurepo.assistant.memory.MemoryConsolidationService;
import com.hieu.edurepo.assistant.mentor.entity.MemoryEventEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserInterestEntity;
import com.hieu.edurepo.assistant.mentor.entity.UserLearningProfileEntity;
import com.hieu.edurepo.assistant.mentor.repository.UserInterestRepository;
import com.hieu.edurepo.assistant.mentor.repository.UserLearningProfileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Interest Detection Engine:
 * - Phân tích chủ đề đa lĩnh vực (không giới hạn CNTT) từ hội thoại.
 * - Tính tần suất, mức độ chuyên sâu (depthScore), điểm tin cậy bảo thủ và cơ chế giảm trọng số theo thời gian (decayWeight).
 * - Phân biệt rõ INFERRED, CONFIRMED, CAREER_GOAL, TEMPORARY và DISMISSED.
 * - Tuyệt đối không tự kết luận mục tiêu nghề nghiệp chỉ từ lịch sử câu hỏi.
 */
@Service
public class InterestDetectionService {

    private static final double DECAY_LAMBDA_PER_DAY = 0.03d;
    static final int MIN_INFERRED_MENTIONS = 2;
    static final double MIN_EFFECTIVE_INFERRED_SCORE = 0.45d;
    private static final Set<String> ALIGNMENT_STOPWORDS = Set.copyOf(List.of(
            "la", "gi", "va", "cua", "cho", "toi", "minh", "ban", "hoc", "tim", "tai", "lieu",
            "giao", "trinh", "sach", "lo", "ke", "hoach", "tuan", "nay", "thang", "nam",
            "nguoi", "moi", "co", "nang", "cao", "phu", "hop", "voi", "ve", "tu", "dua",
            "vao", "nhung", "da", "lap", "hay", "giup", "cac", "mot", "theo", "the", "nao",
            "for", "and", "with", "study", "plan", "roadmap", "learn", "learning", "course",
            "book", "documents", "resources", "this", "week", "month", "beginner", "developer", "engineer"
    ));

    private static final Pattern STRUGGLE_PATTERN = Pattern.compile(
            "\\b(kho hieu|chua hieu|khong hieu|bi ket|gap kho khan|nham lan|sai hoai|khong chay|giai thich lai|confused|stuck|struggling)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern COMPLETED_PATTERN = Pattern.compile(
            "\\b(da hoc xong|vua hoan thanh|lam xong bai tap|da nam duoc|completed|finished)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DEPTH_PATTERN = Pattern.compile(
            "\\b(kien truc|toi uu|optimization|backpropagation|architecture|microservices|gradient|loss function|concurrency|phan tich|so sanh|thiet ke|production|benchmark|chuyen sau|advanced|theorem|chung minh)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EXPLICIT_TOPIC_PATTERN = Pattern.compile(
            "(?:ve|hoc|tim hieu|nghien cuu|lam ve|quan tam|chuyen de|mon|linh vuc)\\s+([\\p{L}0-9+#.\\-/ ]{3,50}?)(?:[,.?!;]|\\s+(?:la gi|nhu the nao|o dau|khi nao|khong|nhe|nha|giup|voi)|$)",
            Pattern.CASE_INSENSITIVE);

    private final UserInterestRepository interestRepository;
    private final UserLearningProfileRepository profileRepository;
    private final LearningProfileService profileService;
    private final MemoryConsolidationService consolidationService;
    private final QuestionNormalizer normalizer;

    public InterestDetectionService(
            UserInterestRepository interestRepository,
            UserLearningProfileRepository profileRepository,
            LearningProfileService profileService,
            MemoryConsolidationService consolidationService,
            QuestionNormalizer normalizer
    ) {
        this.interestRepository = interestRepository;
        this.profileRepository = profileRepository;
        this.profileService = profileService;
        this.consolidationService = consolidationService;
        this.normalizer = normalizer;
    }

    /**
     * Quan sát lượt hỏi đáp của người dùng để cập nhật sở thích suy luận (INFERRED) và sự kiện học tập.
     * Bỏ qua hoàn toàn nếu người dùng đã tắt bộ nhớ dài hạn hoặc câu hỏi chứa dữ liệu nhạy cảm.
     */
    @Transactional
    public Optional<UserInterestEntity> observeInteraction(long userId, String sessionId, String question) {
        if (userId <= 0 || question == null || question.isBlank()) return Optional.empty();
        if (!profileService.isMemoryActive(userId)) return Optional.empty();
        if (consolidationService.isUnsafeForMemory(question)) return Optional.empty();

        String folded = normalizer.stripDiacritics(normalizer.normalize(question));
        DetectedTopic detected = detectTopic(question, folded);
        if (detected == null) return Optional.empty();

        double questionDepth = DEPTH_PATTERN.matcher(folded).find() ? 0.80d : 0.40d;
        LocalDateTime now = LocalDateTime.now();

        UserInterestEntity entity = interestRepository.findByUserIdAndTopicKey(userId, detected.topicKey())
                .orElseGet(() -> {
                    UserInterestEntity e = new UserInterestEntity();
                    e.setUserId(userId);
                    e.setTopicKey(detected.topicKey());
                    e.setTopicLabel(detected.topicLabel());
                    e.setDomainCategory(detected.domainCategory());
                    e.setInterestType(UserInterestEntity.TYPE_TEMPORARY);
                    e.setMentionCount(0);
                    e.setDepthScore(questionDepth);
                    e.setConfidenceScore(0.25d);
                    e.setDecayWeight(1.0d);
                    e.setSourceType("INFERRED");
                    return e;
                });

        // Nếu người dùng đã từ chối chủ đề này, không tự động khôi phục thành INFERRED
        if (UserInterestEntity.TYPE_DISMISSED.equals(entity.getInterestType())) {
            return Optional.of(entity);
        }

        entity.setMentionCount(entity.getMentionCount() + 1);
        entity.setDepthScore(Math.min(1.0d, (entity.getDepthScore() * 0.7d) + (questionDepth * 0.3d)));
        entity.setDecayWeight(1.0d);
        entity.setLastSeenAt(now);

        // Chỉ chuyển từ TEMPORARY -> INFERRED khi được hỏi lặp lại (>= 2 lần); không bao giờ tự gán CAREER_GOAL
        if (UserInterestEntity.TYPE_TEMPORARY.equals(entity.getInterestType()) && entity.getMentionCount() >= 2) {
            entity.setInterestType(UserInterestEntity.TYPE_INFERRED);
        }
        // Điểm tin cậy bảo thủ (tối đa 0.85 khi chỉ là suy luận, không phải xác suất tuyệt đối)
        if (!UserInterestEntity.TYPE_CONFIRMED.equals(entity.getInterestType())
                && !UserInterestEntity.TYPE_CAREER_GOAL.equals(entity.getInterestType())) {
            double inferredConf = Math.min(0.85d, 0.25d + entity.getMentionCount() * 0.12d + entity.getDepthScore() * 0.15d);
            entity.setConfidenceScore(Math.round(inferredConf * 100.0d) / 100.0d);
        }

        UserInterestEntity saved = interestRepository.save(entity);

        // Chỉ cập nhật chủ đề trọng tâm khi sở thích đã vượt ngưỡng TEMPORARY (>= 2 lần hoặc đã xác nhận)
        if (!UserInterestEntity.TYPE_TEMPORARY.equals(saved.getInterestType())) {
            UserLearningProfileEntity profile = profileService.getOrCreateProfile(userId);
            profile.setCurrentFocusTopic(detected.topicLabel());
            profile.setMemoryVersion(profile.getMemoryVersion() + 1);
            profileRepository.save(profile);
        }

        // Ghi nhận Episodic Memory nếu phát hiện tín hiệu gặp khó khăn hoặc hoàn thành bài học
        if (STRUGGLE_PATTERN.matcher(folded).find()) {
            profileService.recordEvent(userId, detected.topicLabel(), MemoryEventEntity.EVENT_STRUGGLED,
                    "Gặp khó khăn khi học " + detected.topicLabel() + ": " + truncate(question, 180),
                    "INFERRED", sessionId);
        } else if (COMPLETED_PATTERN.matcher(folded).find()) {
            profileService.recordEvent(userId, detected.topicLabel(), MemoryEventEntity.EVENT_LEARNED,
                    "Đã hoàn thành nội dung về " + detected.topicLabel() + ": " + truncate(question, 180),
                    "USER_CONFIRMED", sessionId);
        }

        return Optional.of(saved);
    }

    /**
     * Tính lại trọng số suy giảm theo thời gian cho các sở thích cũ.
     */
    public List<UserInterestEntity> listInterestsWithDecay(long userId) {
        List<UserInterestEntity> list = interestRepository.findByUserIdOrderByConfidenceScoreDescLastSeenAtDesc(userId);
        LocalDateTime now = LocalDateTime.now();
        for (UserInterestEntity e : list) {
            if (e.getLastSeenAt() != null) {
                long days = Math.max(0L, Duration.between(e.getLastSeenAt(), now).toDays());
                double decayed = Math.exp(-DECAY_LAMBDA_PER_DAY * days);
                e.setDecayWeight(Math.round(decayed * 1000.0d) / 1000.0d);
            }
        }
        return list;
    }

    /**
     * Lọc chặt các sở thích còn hiệu lực và phù hợp với mục tiêu/ngữ cảnh hiện tại:
     * - Loại tuyệt đối DISMISSED và TEMPORARY (chỉ nhắc thoáng qua 1 lần).
     * - Với INFERRED: yêu cầu mentionCount >= 2, điểm hiệu lực sau suy giảm thời gian >= 0.45,
     *   và nếu có mục tiêu/ngữ cảnh hiện tại thì phải liên quan về từ khóa hoặc cùng miền kiến thức.
     * - Ưu tiên CAREER_GOAL / CONFIRMED trước INFERRED và giới hạn tối đa maxItems.
     */
    public List<UserInterestEntity> selectRelevantInterests(long userId, String activeGoalOrQuery, int maxItems) {
        if (userId <= 0 || maxItems <= 0) {
            return List.of();
        }
        return filterRelevantInterests(listInterestsWithDecay(userId), activeGoalOrQuery, maxItems, LocalDateTime.now());
    }

    public static List<UserInterestEntity> filterRelevantInterests(
            List<UserInterestEntity> raw,
            String activeGoalOrQuery,
            int maxItems,
            LocalDateTime now
    ) {
        if (raw == null || raw.isEmpty() || maxItems <= 0) {
            return List.of();
        }
        LocalDateTime refNow = now != null ? now : LocalDateTime.now();
        String anchorFolded = foldAscii(activeGoalOrQuery);
        String anchorDomain = anchorFolded.isBlank() ? "GENERAL" : classifyDomain(anchorFolded);
        Set<String> anchorTokens = meaningfulTokens(anchorFolded);
        boolean hasExplicitAnchor = !anchorTokens.isEmpty();

        List<ScoredInterest> kept = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (UserInterestEntity e : raw) {
            if (e == null || e.getTopicLabel() == null || e.getTopicLabel().isBlank()) {
                continue;
            }
            String type = e.getInterestType() == null ? "" : e.getInterestType();
            if (UserInterestEntity.TYPE_DISMISSED.equals(type) || UserInterestEntity.TYPE_TEMPORARY.equals(type)) {
                continue;
            }

            double liveDecay = computeLiveDecay(e, refNow);
            double effectiveScore = Math.max(0.0d, e.getConfidenceScore()) * liveDecay;
            boolean isCareerGoal = UserInterestEntity.TYPE_CAREER_GOAL.equals(type);
            boolean isConfirmed = UserInterestEntity.TYPE_CONFIRMED.equals(type);

            if (!isCareerGoal && !isConfirmed) {
                if (e.getMentionCount() < MIN_INFERRED_MENTIONS || effectiveScore < MIN_EFFECTIVE_INFERRED_SCORE) {
                    continue;
                }
            }

            String labelFolded = foldAscii(e.getTopicLabel());
            String itemDomain = resolveEffectiveDomain(e.getDomainCategory(), labelFolded);
            boolean aligned = !hasExplicitAnchor || isAlignedWithAnchor(labelFolded, itemDomain, anchorFolded, anchorDomain, anchorTokens);

            if (!isCareerGoal && hasExplicitAnchor && !aligned) {
                continue;
            }

            String dedupKey = e.getTopicKey() != null && !e.getTopicKey().isBlank()
                    ? e.getTopicKey().toLowerCase(Locale.ROOT)
                    : slugify(labelFolded);
            if (!seenKeys.add(dedupKey)) {
                continue;
            }
            int priority = isCareerGoal ? 0 : (isConfirmed ? 1 : 2);
            kept.add(new ScoredInterest(e, priority, aligned, effectiveScore));
        }

        kept.sort(Comparator
                .comparingInt(ScoredInterest::priority)
                .thenComparing((ScoredInterest s) -> !s.aligned())
                .thenComparingDouble(s -> -s.effectiveScore())
                .thenComparing(s -> s.entity().getLastSeenAt(), Comparator.nullsLast(Comparator.reverseOrder())));

        List<UserInterestEntity> out = new ArrayList<>(Math.min(maxItems, kept.size()));
        for (int i = 0; i < kept.size() && i < maxItems; i++) {
            out.add(kept.get(i).entity());
        }
        return out;
    }

    private static double computeLiveDecay(UserInterestEntity e, LocalDateTime now) {
        if (e.getLastSeenAt() == null) {
            return Math.max(0.0d, Math.min(1.0d, e.getDecayWeight()));
        }
        long days = Math.max(0L, Duration.between(e.getLastSeenAt(), now).toDays());
        return Math.exp(-DECAY_LAMBDA_PER_DAY * days);
    }

    private static String resolveEffectiveDomain(String storedDomain, String labelFolded) {
        String reclassified = classifyDomain(labelFolded);
        if (!"GENERAL".equals(reclassified)) {
            return reclassified;
        }
        if (storedDomain != null && !storedDomain.isBlank() && !"GENERAL".equalsIgnoreCase(storedDomain)) {
            return storedDomain.trim().toUpperCase(Locale.ROOT);
        }
        return "GENERAL";
    }

    private static boolean isAlignedWithAnchor(
            String labelFolded,
            String itemDomain,
            String anchorFolded,
            String anchorDomain,
            Set<String> anchorTokens
    ) {
        Set<String> itemTokens = meaningfulTokens(labelFolded);
        for (String t : itemTokens) {
            if (anchorTokens.contains(t)) {
                return true;
            }
        }
        if (!"GENERAL".equals(anchorDomain) && anchorDomain.equals(itemDomain)) {
            // Tránh trộn frontend-only vào mục tiêu backend-only nếu không có token chung
            boolean anchorBackend = anchorFolded.matches(".*\\b(back[- ]?end|java|spring|sql|mysql|postgresql|api)\\b.*")
                    && !anchorFolded.matches(".*\\b(front[- ]?end|fullstack|full[- ]?stack|react|vue|angular|css)\\b.*");
            boolean itemFrontendOnly = labelFolded.matches(".*\\b(front[- ]?end|react|vue|angular|css|html|ui/ux)\\b.*")
                    && !labelFolded.matches(".*\\b(back[- ]?end|fullstack|api|java|sql)\\b.*");
            if (anchorBackend && itemFrontendOnly) {
                return false;
            }
            return true;
        }
        return false;
    }

    private static Set<String> meaningfulTokens(String folded) {
        if (folded == null || folded.isBlank()) {
            return Set.of();
        }
        Set<String> tokens = new LinkedHashSet<>();
        for (String w : folded.split("[^a-z0-9+#]+")) {
            if (w.length() >= 2 && !ALIGNMENT_STOPWORDS.contains(w) && !w.matches("\\d+")) {
                tokens.add(w);
            }
        }
        return tokens;
    }

    private static String foldAscii(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String n = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .trim();
        return n;
    }

    private record ScoredInterest(UserInterestEntity entity, int priority, boolean aligned, double effectiveScore) {}

    @Transactional
    public Optional<UserInterestEntity> confirmInterest(long userId, long interestId, boolean asCareerGoal) {
        Optional<UserInterestEntity> opt = interestRepository.findByIdAndUserId(interestId, userId);
        if (opt.isEmpty()) return Optional.empty();
        UserInterestEntity e = opt.get();
        e.setInterestType(asCareerGoal ? UserInterestEntity.TYPE_CAREER_GOAL : UserInterestEntity.TYPE_CONFIRMED);
        e.setSourceType("USER_CONFIRMED");
        e.setConfidenceScore(1.0d);
        e.setDecayWeight(1.0d);
        UserInterestEntity saved = interestRepository.save(e);
        if (asCareerGoal) {
            UserLearningProfileEntity p = profileService.getOrCreateProfile(userId);
            p.setCareerGoal(e.getTopicLabel());
            p.setCareerGoalStatus(UserLearningProfileEntity.GOAL_CONFIRMED);
            p.setMemoryVersion(p.getMemoryVersion() + 1);
            profileRepository.save(p);
        } else {
            profileService.bumpMemoryVersion(userId);
        }
        return Optional.of(saved);
    }

    @Transactional
    public Optional<UserInterestEntity> dismissInterest(long userId, long interestId) {
        Optional<UserInterestEntity> opt = interestRepository.findByIdAndUserId(interestId, userId);
        if (opt.isEmpty()) return Optional.empty();
        UserInterestEntity e = opt.get();
        e.setInterestType(UserInterestEntity.TYPE_DISMISSED);
        e.setSourceType("USER_CONFIRMED");
        e.setConfidenceScore(0.0d);
        UserInterestEntity saved = interestRepository.save(e);
        profileService.bumpMemoryVersion(userId);
        return Optional.of(saved);
    }

    /**
     * Trích xuất chủ đề linh hoạt (đa ngành, không hardcode 1 ngành duy nhất).
     */
    DetectedTopic detectTopic(String rawQuestion, String folded) {
        // 1. Tận dụng constraints/technologies từ QuestionNormalizer nếu có
        QuestionNormalizer.SemanticConstraints constraints = normalizer.extractConstraints(rawQuestion);
        if (constraints != null && constraints.technologies() != null && !constraints.technologies().isEmpty()) {
            String firstTech = constraints.technologies().iterator().next();
            String label = toTitleCase(firstTech.replace('_', ' '));
            return new DetectedTopic(slugify(firstTech), label, classifyDomain(folded));
        }

        // 2. Phát hiện chủ đề ngữ nghĩa từ mẫu câu tiếng Việt / tiếng Anh cho mọi ngành học
        Matcher m = EXPLICIT_TOPIC_PATTERN.matcher(rawQuestion);
        if (m.find()) {
            String phrase = m.group(1).trim();
            String slug = slugify(normalizer.stripDiacritics(phrase));
            if (slug.length() >= 3 && !Set.of("cai_nay", "phan_tren", "van_de", "bai_tap", "tai_lieu").contains(slug)) {
                return new DetectedTopic(slug, toTitleCase(phrase), classifyDomain(folded));
            }
        }

        // 3. Fallback theo topic tổng quát của normalizer nếu đủ ý nghĩa
        if (constraints != null && constraints.topic() != null
                && !constraints.topic().isBlank() && !"GENERAL".equalsIgnoreCase(constraints.topic())) {
            String t = constraints.topic().replace('_', ' ').trim();
            return new DetectedTopic(slugify(t), toTitleCase(t), classifyDomain(folded));
        }

        return null;
    }

    private static String classifyDomain(String folded) {
        if (folded.matches(".*\\b(ai|machine learning|deep learning|neural|cnn|yolo|transformer|nlp|computer vision|data science|backpropagation|llm)\\b.*")) {
            return "AI_DATA";
        }
        if (folded.matches(".*\\b(an toan thong tin|bao mat|mang may tinh|mang va bao mat|mang|cyber|security|pentest|firewall|owasp|cryptography|mat ma)\\b.*")) {
            return "SECURITY_NETWORK";
        }
        if (folded.matches(".*\\b(java|spring|python|php|javascript|typescript|react|sql|mysql|postgresql|database|csdl|backend|back-end|frontend|front-end|devops|docker|web|software|oop|algorithm|dsa|cau truc du lieu)\\b.*")) {
            return "SOFTWARE_ENGINEERING";
        }
        if (folded.matches(".*\\b(kinh te|marketing|tai chinh|ke toan|quan tri|finance|economics|business|accounting)\\b.*")) {
            return "ECONOMICS_BUSINESS";
        }
        if (folded.matches(".*\\b(tieng anh|ielts|toeic|ngu phap|english|linguistics|dich thuat|ngon ngu)\\b.*")) {
            return "LANGUAGES";
        }
        if (folded.matches(".*\\b(y hoc|duoc|giai phau|benh ly|medicine|biology|chemistry|physics|toan hoc|xac suat)\\b.*")) {
            return "SCIENCE_HEALTH";
        }
        if (folded.matches(".*\\b(luat|phap ly|hinh su|dan su|law|legal)\\b.*")) {
            return "LAW_SOCIAL";
        }
        return "GENERAL";
    }

    static String slugify(String text) {
        if (text == null) return "";
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    private static String toTitleCase(String text) {
        if (text == null || text.isBlank()) return "";
        String t = text.trim().replaceAll("\\s+", " ");
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() <= max ? t : t.substring(0, max) + "...";
    }

    public record DetectedTopic(String topicKey, String topicLabel, String domainCategory) {}
}
