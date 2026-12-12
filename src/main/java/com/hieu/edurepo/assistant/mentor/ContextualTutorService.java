package com.hieu.edurepo.assistant.mentor;

import com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent.DetectionResult;
import com.hieu.edurepo.assistant.mentor.ContextAwareLearningIntent.Intent;
import com.hieu.edurepo.assistant.mentor.MentorDtos.*;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.provider.RubricAiProvider;
import com.hieu.edurepo.assistant.retrieval.DocumentRetrievalService;
import com.hieu.edurepo.assistant.service.ConversationService.GlobalTurn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Context-Aware Learning State Manager + Contextual Query Rewriter + AI Tutor Mode.
 * - Hiểu các câu nối tiếp tự nhiên ("Bắt đầu tuần 1 2 đi", "tôi chưa hiểu phần này", "cho ví dụ khác",
 *   "cho tôi bài tập", "chấm bài", "học tiếp đi", "bỏ qua phần này") dựa trên ngữ cảnh hội thoại và lộ trình đang học.
 * - Hoạt động ngay lập tức với giáo trình vừa tạo trong phiên (kể cả khi tắt bộ nhớ dài hạn)
 *   VÀ đồng bộ với lộ trình đã lưu trong database qua các phiên khác nhau.
 * - Viết lại truy vấn theo ngữ cảnh trước khi gọi RAG Hybrid Search, luôn giữ câu hỏi gốc để hiểu ý định.
 */
@Service
public class ContextualTutorService {

    private static final Logger log = LoggerFactory.getLogger(ContextualTutorService.class);

    private static final Pattern WEEK_LINE_PATTERN = Pattern.compile(
            "(?im)^\\s*(?:[-*•#]+\\s*)?(?:\\*\\*)?Tuần\\s+(\\d+)(?:\\s*[-–]\\s*(\\d+))?\\s*[:\\-–]\\s*(.+?)(?:\\*\\*)?\\s*$");
    private static final Pattern PHASE_LINE_PATTERN = Pattern.compile(
            "(?im)^\\s*(?:[-*•#]+\\s*)?(?:\\*\\*)?(?:Giai đoạn|Tháng|Phần|Chương)\\s+(\\d+)\\s*[:\\-–]\\s*(.+?)(?:\\*\\*)?\\s*$");
    private static final Pattern CURRICULUM_SIGNAL = Pattern.compile(
            "(?i)(lộ trình|giáo trình|khóa học|tuần\\s+1|giai đoạn\\s+1|tháng\\s+1|roadmap|curriculum|syllabus)");
    private static final Pattern TITLE_HEADING = Pattern.compile(
            "(?im)^#{1,4}\\s+(.{6,140})$");

    private static final String TUTOR_SYSTEM_PROMPT = """
            Bạn là Gia sư AI thực thụ của hệ thống EduRepo. Nhiệm vụ của bạn là TRỰC TIẾP GIẢNG BÀI VÀ VIẾT LÝ THUYẾT CHI TIẾT để người học hiểu ngay trong khung chat.
            NGUYÊN TẮC BẮT BUỘC:
            1. TRỰC TIẾP VIẾT NỘI DUNG LÝ THUYẾT ĐẦY ĐỦ: định nghĩa rõ ràng, bản chất/nguyên lý hoạt động, các thành phần hoặc cú pháp cốt lõi và lỗi thường gặp.
            2. TUYỆT ĐỐI KHÔNG gửi danh sách tài liệu hay bảo người học "mở tài liệu để đọc", "đọc lướt tài liệu ở trên", "tự ghi chú từ giáo trình". Người học muốn BẠN giảng thẳng kiến thức ra ngay tại đây.
            3. Không liệt kê URL, đường dẫn file, hay tên danh sách tài liệu; nếu có trích đoạn kiến thức nền từ kho EduRepo được cung cấp, hãy chuyển hóa thành lời giảng lý thuyết mạch lạc, dễ hiểu.
            4. Trình bày bằng tiếng Việt học thuật rõ ràng, chuẩn Markdown, KHÔNG hỏi lại người dùng muốn học chủ đề gì khi đã có bài học hiện tại.
            5. Cấu trúc bài giảng chuẩn (khi bắt đầu/tiếp tục bài học):
               - **Mục tiêu bài học** (2–3 gạch đầu dòng ngắn).
               - **Lý thuyết trọng tâm** (giảng giải chi tiết khái niệm, cơ chế, các ý cốt lõi — đây là phần dài và quan trọng nhất).
               - **Ví dụ minh họa thực tế** (bắt buộc kèm đoạn code ngắn chạy được nếu là môn lập trình/kỹ thuật).
               - **Bài tập thực hành ngắn** (1 đề bài cụ thể để người học làm và gửi lại).
               - **Câu hỏi kiểm tra nhanh** (1 câu hỏi ngắn xác nhận hiểu bài).
            """;

    public static final class SessionLearningState {
        String roadmapTitle;
        Long persistedRoadmapId;
        int totalWeeks;
        Map<Integer, String> weekTopics = new LinkedHashMap<>();
        Map<Integer, String> phaseTopics = new LinkedHashMap<>();
        List<String> activeLessons = new ArrayList<>();
        List<Long> activeTaskIds = new ArrayList<>();
        Set<Integer> completedLessonIndices = new LinkedHashSet<>();
        Set<Integer> skippedLessonIndices = new LinkedHashSet<>();
        List<Integer> activeWeeks = new ArrayList<>();
        int currentLessonIndex = 0;
        String currentLessonTitle;
        String lastTaughtContent;
        boolean pendingExercise;
        String lastExercisePrompt;
        String sourceSessionSignature;
    }

    public record TutorOutcome(
            boolean handled,
            Intent detectedIntent,
            String rewrittenRagQuery,
            MentorChatResult result
    ) {
        public static TutorOutcome notHandled() {
            return new TutorOutcome(false, Intent.GENERAL_QUESTION, null, MentorChatResult.notHandled());
        }
    }

    private final ContextAwareLearningIntent intentDetector;
    private final LearningRoadmapService roadmapService;
    private final LearningResourceService resourceService;
    private final RubricAiProvider aiProvider;
    @Lazy
    @Autowired(required = false)
    private OllamaChatProvider ollamaChatProvider;
    @Lazy
    @Autowired(required = false)
    private DocumentRetrievalService retrievalService;

    private final ConcurrentHashMap<String, SessionLearningState> sessionStates = new ConcurrentHashMap<>();

    @Autowired
    public ContextualTutorService(
            ContextAwareLearningIntent intentDetector,
            LearningRoadmapService roadmapService,
            LearningResourceService resourceService,
            @Autowired(required = false) RubricAiProvider aiProvider
    ) {
        this.intentDetector = intentDetector;
        this.roadmapService = roadmapService;
        this.resourceService = resourceService;
        this.aiProvider = aiProvider;
    }

    @Lazy
    @Autowired(required = false)
    public void setOllamaChatProvider(OllamaChatProvider ollamaChatProvider) {
        this.ollamaChatProvider = ollamaChatProvider;
    }

    @Lazy
    @Autowired(required = false)
    public void setRetrievalService(DocumentRetrievalService retrievalService) {
        this.retrievalService = retrievalService;
    }

    /**
     * Kiểm tra và xử lý các câu hỏi phụ thuộc ngữ cảnh học tập (AI Tutor Mode).
     * Trả về {@link TutorOutcome#notHandled()} nếu đây là câu hỏi thông thường ngoài luồng học tập.
     */
    public TutorOutcome tryHandle(long userId,
                                  String sessionId,
                                  String originalQuestion,
                                  List<GlobalTurn> recentTurns) {
        if (originalQuestion == null || originalQuestion.isBlank()) {
            return TutorOutcome.notHandled();
        }
        String stateKey = stateKey(userId, sessionId);
        SessionLearningState state = resolveOrHydrateState(userId, stateKey, recentTurns);
        boolean hasContext = state != null && hasUsableContext(state);

        DetectionResult detected = intentDetector.detect(
                originalQuestion, hasContext, state != null && state.pendingExercise);

        if (!detected.isTutorOrLearningIntent()) {
            return TutorOutcome.notHandled();
        }
        if (!hasContext) {
            return TutorOutcome.notHandled();
        }

        // Cập nhật trạng thái học tập theo ý định người dùng
        applyIntentToState(userId, state, detected, originalQuestion);
        sessionStates.put(stateKey, state);

        // Contextual Query Rewriting: viết lại truy vấn đầy đủ ngữ cảnh cho RAG Hybrid Search
        String rewrittenQuery = rewriteQueryForRag(originalQuestion, state, detected);
        List<ResourceRef> ragResources = safeRetrieveResources(rewrittenQuery, 3);

        // Sinh phản hồi Gia sư AI (ưu tiên LLM với token budget gọn; fallback sạch khi offline/test)
        String answerMarkdown = generateTutorResponse(originalQuestion, state, detected, ragResources, recentTurns);
        state.lastTaughtContent = answerMarkdown;
        if (detected.intent() == Intent.REQUEST_EXERCISE
                || detected.intent() == Intent.START_LEARNING
                || detected.intent() == Intent.CONTINUE_LEARNING
                || detected.intent() == Intent.SELECT_LEARNING_PHASE) {
            state.pendingExercise = true;
        } else if (detected.intent() == Intent.SUBMIT_ANSWER) {
            state.pendingExercise = false;
        }

        List<StructuredBlock> blocks = buildTutorStructuredBlocks(state, ragResources);
        MentorChatResult mentorResult = new MentorChatResult(
                true, answerMarkdown, "AI_TUTOR_" + detected.intent().name(), blocks, List.of());
        return new TutorOutcome(true, detected.intent(), rewrittenQuery, mentorResult);
    }

    /**
     * Xây dựng truy vấn RAG có đầy đủ ngữ cảnh (Contextual Query Rewriting)
     * mà vẫn giữ nguyên câu hỏi gốc phục vụ phân tích ý định.
     */
    public String rewriteQueryForRag(String originalQuestion, SessionLearningState state, DetectionResult detected) {
        StringBuilder q = new StringBuilder("Tài liệu học ");
        if (state.currentLessonTitle != null && !state.currentLessonTitle.isBlank()) {
            q.append(state.currentLessonTitle);
        }
        if (!state.activeWeeks.isEmpty()) {
            List<String> topics = new ArrayList<>();
            for (Integer w : state.activeWeeks) {
                String t = state.weekTopics.get(w);
                if (t != null && !t.isBlank()) topics.add(t);
            }
            if (!topics.isEmpty()) {
                if (q.length() > 14) q.append(" — ");
                q.append(String.join(", ", topics));
            }
        }
        if (state.roadmapTitle != null && !state.roadmapTitle.isBlank()) {
            q.append(" trong lộ trình ").append(state.roadmapTitle);
        }
        String built = q.toString().replaceAll("\\s+", " ").trim();
        return built.length() > 240 ? built.substring(0, 240) : built;
    }

    /**
     * Đồng bộ hóa trạng thái phiên từ:
     * 1) Giáo trình mới vừa tạo trong hội thoại hiện tại (ưu tiên cao nhất để không nhầm giữa 2 ngành),
     * 2) Trạng thái phiên đã lưu trong RAM,
     * 3) Lộ trình đang ACTIVE trong database (tiếp tục học giữa các phiên mới).
     */
    private SessionLearningState resolveOrHydrateState(long userId, String stateKey, List<GlobalTurn> recentTurns) {
        SessionLearningState existing = sessionStates.get(stateKey);

        // Kiểm tra xem lượt gần nhất trong phiên có vừa sinh ra giáo trình/lộ trình mới không
        if (recentTurns != null && !recentTurns.isEmpty()) {
            for (int i = recentTurns.size() - 1; i >= 0; i--) {
                GlobalTurn turn = recentTurns.get(i);
                if (turn.assistantAnswer() != null && CURRICULUM_SIGNAL.matcher(turn.assistantAnswer()).find()) {
                    String sig = Integer.toHexString(turn.assistantAnswer().hashCode());
                    if (existing != null && sig.equals(existing.sourceSessionSignature)) {
                        return existing; // Đã nạp đúng giáo trình này rồi, giữ nguyên tiến độ hiện tại
                    }
                    SessionLearningState parsed = parseCurriculumFromTurn(turn, sig);
                    if (parsed != null && hasUsableContext(parsed)) {
                        sessionStates.put(stateKey, parsed);
                        return parsed;
                    }
                }
            }
        }

        if (existing != null && hasUsableContext(existing)) {
            return existing;
        }

        // Thử nạp lộ trình ACTIVE đã lưu trong database (hỗ trợ tiếp tục học ở phiên mới)
        if (userId > 0) {
            SessionLearningState fromDb = loadFromActiveDbRoadmap(userId);
            if (fromDb != null && hasUsableContext(fromDb)) {
                sessionStates.put(stateKey, fromDb);
                return fromDb;
            }
        }
        return existing;
    }

    private SessionLearningState parseCurriculumFromTurn(GlobalTurn turn, String signature) {
        String ans = turn.assistantAnswer();
        if (ans == null || ans.isBlank()) return null;

        SessionLearningState st = new SessionLearningState();
        st.sourceSessionSignature = signature;

        // Xác định tên lộ trình/giáo trình
        Matcher tm = TITLE_HEADING.matcher(ans);
        if (tm.find()) {
            st.roadmapTitle = tm.group(1).replaceAll("[*_`]", "").trim();
        } else if (turn.userQuestion() != null && !turn.userQuestion().isBlank()) {
            st.roadmapTitle = turn.userQuestion().trim();
        } else {
            st.roadmapTitle = "Lộ trình học tập hiện tại";
        }

        // Trích xuất từng tuần (Tuần 1: ..., Tuần 2: ..., Tuần 1-2: ...)
        Matcher wm = WEEK_LINE_PATTERN.matcher(ans);
        while (wm.find()) {
            try {
                int wStart = Integer.parseInt(wm.group(1));
                int wEnd = wm.group(2) != null ? Integer.parseInt(wm.group(2)) : wStart;
                String topic = wm.group(3).replaceAll("[*_`]", "").trim();
                for (int w = wStart; w <= Math.min(wEnd, wStart + 4); w++) {
                    st.weekTopics.putIfAbsent(w, topic);
                    st.totalWeeks = Math.max(st.totalWeeks, w);
                }
            } catch (NumberFormatException ignored) {}
        }

        // Trích xuất từng giai đoạn / tháng / phần
        Matcher pm = PHASE_LINE_PATTERN.matcher(ans);
        while (pm.find()) {
            try {
                int pNum = Integer.parseInt(pm.group(1));
                String topic = pm.group(2).replaceAll("[*_`]", "").trim();
                st.phaseTopics.putIfAbsent(pNum, topic);
            } catch (NumberFormatException ignored) {}
        }

        if (st.weekTopics.isEmpty() && st.phaseTopics.isEmpty()) {
            return null;
        }
        if (st.totalWeeks == 0) {
            st.totalWeeks = Math.max(4, st.phaseTopics.size() * 4);
        }
        return st;
    }

    @SuppressWarnings("unchecked")
    private SessionLearningState loadFromActiveDbRoadmap(long userId) {
        try {
            Optional<Map<String, Object>> activeOpt = roadmapService.getActiveRoadmapDetail(userId);
            if (activeOpt.isEmpty()) return null;
            Map<String, Object> rm = activeOpt.get();

            SessionLearningState st = new SessionLearningState();
            st.persistedRoadmapId = rm.get("id") instanceof Number n ? n.longValue() : null;
            st.roadmapTitle = Objects.toString(rm.get("title"), "Lộ trình học tập của bạn");
            st.totalWeeks = rm.get("estimatedWeeks") instanceof Number n ? n.intValue() : 4;

            List<Map<String, Object>> phases = (List<Map<String, Object>>) rm.getOrDefault("phases", List.of());
            int pIdx = 0;
            for (Map<String, Object> phase : phases) {
                pIdx++;
                st.phaseTopics.put(pIdx, Objects.toString(phase.get("title"), "Giai đoạn " + pIdx));
                List<Map<String, Object>> tasks = (List<Map<String, Object>>) phase.getOrDefault("tasks", List.of());
                for (Map<String, Object> task : tasks) {
                    String title = Objects.toString(task.get("title"), "Bài học");
                    Long taskId = task.get("id") instanceof Number n ? n.longValue() : null;
                    Integer weekNum = task.get("weekNumber") instanceof Number n ? n.intValue() : pIdx;
                    String status = Objects.toString(task.get("status"), "NOT_STARTED");
                    st.weekTopics.merge(weekNum, title, (a, b) -> a.contains(b) ? a : a + "; " + b);
                    int idx = st.activeLessons.size();
                    st.activeLessons.add(title);
                    st.activeTaskIds.add(taskId);
                    if ("COMPLETED".equals(status) || "QUIZ_PASSED".equals(status)) {
                        st.completedLessonIndices.add(idx);
                    }
                }
            }
            // Đặt currentLessonIndex vào bài đầu tiên chưa hoàn thành
            for (int i = 0; i < st.activeLessons.size(); i++) {
                if (!st.completedLessonIndices.contains(i)) {
                    st.currentLessonIndex = i;
                    st.currentLessonTitle = st.activeLessons.get(i);
                    break;
                }
            }
            if (st.currentLessonTitle == null && !st.activeLessons.isEmpty()) {
                st.currentLessonIndex = 0;
                st.currentLessonTitle = st.activeLessons.get(0);
            }
            return st;
        } catch (Exception ex) {
            log.debug("Could not load active DB roadmap for tutor state: {}", ex.getMessage());
            return null;
        }
    }

    private void applyIntentToState(long userId, SessionLearningState state, DetectionResult detected, String original) {
        Intent intent = detected.intent();
        if (intent == Intent.START_LEARNING || intent == Intent.SELECT_LEARNING_PHASE) {
            List<Integer> chosenWeeks = detected.referencedWeeks();
            if (!chosenWeeks.isEmpty()) {
                state.activeWeeks = new ArrayList<>(chosenWeeks);
                rebuildLessonsForWeeks(state, chosenWeeks);
                state.currentLessonIndex = 0;
                state.currentLessonTitle = state.activeLessons.isEmpty()
                        ? "Nội dung tuần " + chosenWeeks.get(0) : state.activeLessons.get(0);
            } else if (detected.referencedPhase() != null && state.phaseTopics.containsKey(detected.referencedPhase())) {
                String phaseTopic = state.phaseTopics.get(detected.referencedPhase());
                state.activeWeeks = List.of(detected.referencedPhase());
                state.activeLessons = splitTopicIntoLessons(phaseTopic);
                state.currentLessonIndex = 0;
                state.currentLessonTitle = state.activeLessons.isEmpty() ? phaseTopic : state.activeLessons.get(0);
            } else if (state.activeLessons.isEmpty()) {
                List<Integer> firstWeeks = state.weekTopics.keySet().stream().limit(2).toList();
                state.activeWeeks = new ArrayList<>(firstWeeks);
                rebuildLessonsForWeeks(state, firstWeeks);
                state.currentLessonIndex = 0;
                state.currentLessonTitle = state.activeLessons.isEmpty()
                        ? state.roadmapTitle : state.activeLessons.get(0);
            }
        } else if (intent == Intent.CONTINUE_LEARNING || intent == Intent.SKIP_LESSON || intent == Intent.UPDATE_LEARNING_PROGRESS) {
            if (intent == Intent.SKIP_LESSON) {
                state.skippedLessonIndices.add(state.currentLessonIndex);
            } else {
                state.completedLessonIndices.add(state.currentLessonIndex);
                syncTaskCompletionToDb(userId, state, state.currentLessonIndex);
            }
            if (state.currentLessonIndex + 1 < state.activeLessons.size()) {
                state.currentLessonIndex++;
                state.currentLessonTitle = state.activeLessons.get(state.currentLessonIndex);
            } else if (!state.weekTopics.isEmpty()) {
                int nextWeek = state.activeWeeks.isEmpty()
                        ? 1 : state.activeWeeks.get(state.activeWeeks.size() - 1) + 1;
                if (state.weekTopics.containsKey(nextWeek)) {
                    state.activeWeeks = List.of(nextWeek);
                    rebuildLessonsForWeeks(state, state.activeWeeks);
                    state.currentLessonIndex = 0;
                    state.currentLessonTitle = state.activeLessons.isEmpty()
                            ? state.weekTopics.get(nextWeek) : state.activeLessons.get(0);
                }
            }
        } else if (detected.referencedLessonIndex() != null
                && detected.referencedLessonIndex() >= 1
                && detected.referencedLessonIndex() <= state.activeLessons.size()) {
            state.currentLessonIndex = detected.referencedLessonIndex() - 1;
            state.currentLessonTitle = state.activeLessons.get(state.currentLessonIndex);
        }

        if (state.currentLessonTitle == null || state.currentLessonTitle.isBlank()) {
            state.currentLessonTitle = !state.activeLessons.isEmpty()
                    ? state.activeLessons.get(0) : state.roadmapTitle;
        }
    }

    private void syncTaskCompletionToDb(long userId, SessionLearningState state, int idx) {
        if (userId <= 0 || state.persistedRoadmapId == null || idx < 0 || idx >= state.activeTaskIds.size()) return;
        Long taskId = state.activeTaskIds.get(idx);
        if (taskId == null) return;
        try {
            roadmapService.updateTaskProgress(userId, taskId, new UpdateTaskRequest("COMPLETED", null, "Hoàn thành qua AI Tutor Mode"));
        } catch (Exception ex) {
            log.debug("Could not sync task progress to DB: {}", ex.getMessage());
        }
    }

    private void rebuildLessonsForWeeks(SessionLearningState state, List<Integer> weeks) {
        List<String> lessons = new ArrayList<>();
        for (Integer w : weeks) {
            String topic = state.weekTopics.get(w);
            if (topic != null && !topic.isBlank()) {
                lessons.addAll(splitTopicIntoLessons(topic));
            }
        }
        if (lessons.isEmpty() && !state.phaseTopics.isEmpty()) {
            lessons.addAll(splitTopicIntoLessons(state.phaseTopics.values().iterator().next()));
        }
        if (lessons.isEmpty()) {
            lessons.add("Bài 1: Nền tảng " + state.roadmapTitle);
        }
        state.activeLessons = lessons;
        state.completedLessonIndices.clear();
        state.skippedLessonIndices.clear();
    }

    private List<String> splitTopicIntoLessons(String topicLine) {
        if (topicLine == null || topicLine.isBlank()) return List.of();
        String[] parts = topicLine.split("[,;•|]");
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            String clean = p.replaceAll("\\s+", " ").trim();
            if (clean.length() >= 3) out.add(clean);
            if (out.size() >= 6) break;
        }
        if (out.isEmpty()) out.add(topicLine.trim());
        return out;
    }

    private List<ResourceRef> safeRetrieveResources(String query, int limit) {
        try {
            return resourceService.findGroundedResources(query, limit);
        } catch (Exception ex) {
            log.debug("Tutor RAG resource lookup skipped: {}", ex.getMessage());
            return List.of();
        }
    }

    private String generateTutorResponse(String originalQuestion,
                                         SessionLearningState state,
                                         DetectionResult detected,
                                         List<ResourceRef> ragResources,
                                         List<GlobalTurn> recentTurns) {
        String ragTheoryContext = safeRetrieveTheoryContext(state.currentLessonTitle, state.roadmapTitle);
        String tutorPrompt = buildCompactTutorPrompt(originalQuestion, state, detected, ragResources, ragTheoryContext, recentTurns);

        // Priority 1: Local Ollama model (edurepo-qwen35:2b) writes full pedagogical theory directly
        if (ollamaChatProvider != null && ollamaChatProvider.isEnabled()) {
            try {
                String generated = ollamaChatProvider.generateWithSystemPrompt(TUTOR_SYSTEM_PROMPT, tutorPrompt, 950);
                if (generated != null && generated.strip().length() >= 80) {
                    return ensureStructuredLessonHeader(generated.strip(), state, detected);
                }
            } catch (Exception ex) {
                log.debug("Local Ollama tutor generation fell back: {}", ex.getMessage());
            }
        }

        // Priority 2: External/Rubric AI provider fallback (when configured)
        if (aiProvider != null) {
            try {
                String jsonPrompt = tutorPrompt
                        + "\nTrả về JSON object có dạng {\"lessonMarkdown\": \"nội dung bài giảng markdown\"}.";
                RubricAiProvider.RubricModelResult res = aiProvider.evaluate(TUTOR_SYSTEM_PROMPT, jsonPrompt);
                String raw = res != null ? res.rawJson() : null;
                if (raw != null && !raw.isBlank()) {
                    String extracted = extractMarkdownFromJsonOrRaw(raw);
                    if (extracted != null && extracted.length() >= 80) {
                        return ensureStructuredLessonHeader(extracted, state, detected);
                    }
                }
            } catch (Exception ex) {
                log.debug("Tutor AI provider fell back to deterministic tutor response: {}", ex.getMessage());
            }
        }
        return buildDeterministicTutorFallback(originalQuestion, state, detected, ragResources);
    }

    private String safeRetrieveTheoryContext(String lessonTitle, String roadmapTitle) {
        if (retrievalService == null || lessonTitle == null || lessonTitle.isBlank()) {
            return "";
        }
        try {
            String query = (lessonTitle + " " + Objects.toString(roadmapTitle, "")).trim();
            var ctx = retrievalService.retrieveAny(query, "");
            if (ctx != null && ctx.text() != null && !ctx.text().isBlank()) {
                return ctx.text().length() > 3200 ? ctx.text().substring(0, 3200) : ctx.text();
            }
        } catch (Exception ex) {
            log.debug("Tutor RAG theory excerpt lookup skipped: {}", ex.getMessage());
        }
        return "";
    }

    private String ensureStructuredLessonHeader(String body, SessionLearningState state, DetectionResult detected) {
        String weekLabel = state.activeWeeks.isEmpty() ? "" : "Tuần " + formatWeekRange(state.activeWeeks);
        String lesson = Objects.toString(state.currentLessonTitle, state.roadmapTitle);
        String lower = body.toLowerCase(Locale.ROOT);
        StringBuilder prefix = new StringBuilder();
        boolean needsHeader = !lower.contains(lesson.toLowerCase(Locale.ROOT))
                || (!weekLabel.isBlank() && (detected.intent() == Intent.START_LEARNING || detected.intent() == Intent.SELECT_LEARNING_PHASE)
                    && !lower.contains(weekLabel.toLowerCase(Locale.ROOT)));
        if (needsHeader) {
            String heading = switch (detected.intent()) {
                case EXPLAIN_PREVIOUS_CONTENT -> "### Giải thích chi tiết hơn: " + lesson;
                case REQUEST_EXAMPLE -> "### Ví dụ thực tế minh họa: " + lesson;
                case REQUEST_EXERCISE -> "### Bài tập thực hành: " + lesson;
                case SUBMIT_ANSWER -> "### Nhận xét & chấm bài: " + lesson;
                case SKIP_LESSON -> "### Chuyển sang bài học mới: " + lesson;
                default -> "### " + (weekLabel.isBlank() ? "" : weekLabel + " · ")
                        + "Bài " + (state.currentLessonIndex + 1) + ": " + lesson;
            };
            prefix.append(heading).append("\n\n");
        } else if (detected.intent() == Intent.REQUEST_EXERCISE && !lower.contains("bài tập thực hành")) {
            prefix.append("### Bài tập thực hành: ").append(lesson).append("\n\n");
        }
        return prefix + body;
    }

    private String buildCompactTutorPrompt(String originalQuestion,
                                           SessionLearningState state,
                                           DetectionResult detected,
                                           List<ResourceRef> ragResources,
                                           String ragTheoryContext,
                                           List<GlobalTurn> recentTurns) {
        StringBuilder sb = new StringBuilder();
        sb.append("Lộ trình đang học: ").append(state.roadmapTitle).append("\n");
        if (!state.activeWeeks.isEmpty()) {
            sb.append("Các tuần đang chọn: Tuần ").append(formatWeekRange(state.activeWeeks)).append("\n");
            for (Integer w : state.activeWeeks) {
                if (state.weekTopics.containsKey(w)) {
                    sb.append("- Tuần ").append(w).append(": ").append(state.weekTopics.get(w)).append("\n");
                }
            }
        }
        sb.append("Bài học hiện tại (mục ").append(state.currentLessonIndex + 1).append("/")
                .append(Math.max(1, state.activeLessons.size())).append("): ")
                .append(state.currentLessonTitle).append("\n");
        sb.append("Ý định người học: ").append(detected.intent().name()).append("\n");
        sb.append("Câu nói của người học: ").append(originalQuestion).append("\n");
        sb.append("Yêu cầu trình bày: Hãy TRỰC TIẾP GIẢNG BÀI VÀ VIẾT LÝ THUYẾT ĐẦY ĐỦ cho bài học trên kèm ví dụ cụ thể (và code nếu là lập trình). ")
                .append("KHÔNG liệt kê tài liệu và KHÔNG bảo người học tự mở tài liệu đọc.\n");

        if (state.lastTaughtContent != null && !state.lastTaughtContent.isBlank()
                && (detected.intent() == Intent.EXPLAIN_PREVIOUS_CONTENT
                    || detected.intent() == Intent.REQUEST_EXAMPLE
                    || detected.intent() == Intent.SUBMIT_ANSWER)) {
            String prev = state.lastTaughtContent.length() > 1000
                    ? state.lastTaughtContent.substring(0, 1000) : state.lastTaughtContent;
            sb.append("\nNội dung vừa giảng ở lượt trước (tóm lược):\n").append(prev).append("\n");
        }

        if (ragTheoryContext != null && !ragTheoryContext.isBlank()) {
            sb.append("\nKiến thức nền trích xuất từ học liệu EduRepo (hãy tổng hợp và viết thành bài giảng lý thuyết dễ hiểu, không liệt kê link tài liệu):\n")
                    .append(ragTheoryContext).append("\n");
        } else if (!ragResources.isEmpty()) {
            sb.append("\nÝ chính tham khảo từ kho tri thức (dùng để tổng hợp thành bài giảng lý thuyết, không liệt kê link):\n");
            for (ResourceRef r : ragResources) {
                if (r.snippet() != null && !r.snippet().isBlank()) {
                    sb.append("- ").append(r.snippet()).append("\n");
                }
            }
        }
        return sb.toString();
    }

    private String buildDeterministicTutorFallback(String originalQuestion,
                                                   SessionLearningState state,
                                                   DetectionResult detected,
                                                   List<ResourceRef> ragResources) {
        StringBuilder md = new StringBuilder();
        String weekLabel = state.activeWeeks.isEmpty() ? "Hiện tại" : "Tuần " + formatWeekRange(state.activeWeeks);
        String lesson = state.currentLessonTitle;

        switch (detected.intent()) {
            case EXPLAIN_PREVIOUS_CONTENT -> {
                md.append("### Giải thích lại dễ hiểu hơn: ").append(lesson).append("\n\n")
                        .append("Không sao cả, mình sẽ diễn giải lại thật trực quan phần ").append(lesson)
                        .append(" trong lộ trình ").append(state.roadmapTitle).append(":\n\n")
                        .append("1. Bản chất cốt lõi: Hãy xem ").append(lesson)
                        .append(" như một viên gạch nền giúp bạn chia nhỏ bài toán lớn thành các bước rõ ràng, dễ kiểm soát.\n")
                        .append("2. Cách áp dụng từng bước: Xác định đầu vào → áp dụng quy tắc/công thức trọng tâm của ")
                        .append(lesson).append(" → kiểm tra kết quả đầu ra trên một trường hợp nhỏ.\n")
                        .append("3. Lỗi thường gặp: Nhầm lẫn phạm vi áp dụng hoặc bỏ qua bước kiểm thử ví dụ nhỏ trước khi mở rộng.\n\n")
                        .append("Bạn muốn mình lấy thêm một ví dụ đời thực khác hay thử 1 câu hỏi nhỏ để kiểm tra độ hiểu không?");
            }
            case REQUEST_EXAMPLE -> {
                md.append("### Ví dụ thực tế bổ sung cho: ").append(lesson).append("\n\n")
                        .append("Trong ngữ cảnh lộ trình ").append(state.roadmapTitle)
                        .append(" (").append(weekLabel).append("), bạn có thể hình dung ").append(lesson)
                        .append(" qua tình huống thực hành sau:\n\n")
                        .append("- Bài toán mẫu: Áp dụng trực tiếp ").append(lesson)
                        .append(" để xử lý một tập dữ liệu nhỏ gồm 3–5 mẫu và đối chiếu đầu ra từng bước.\n")
                        .append("- Điểm cần chú ý: Quan sát cách thay đổi từng tham số/giá trị đầu vào ảnh hưởng đến kết quả cuối cùng.\n\n")
                        .append("Bạn đã thấy rõ hơn chưa? Nếu sẵn sàng, hãy nói \"Cho tôi bài tập\" để bắt tay thực hành nhé.");
            }
            case REQUEST_EXERCISE -> {
                md.append("### Bài tập thực hành: ").append(lesson).append("\n\n")
                        .append("Mục tiêu: Vận dụng trực tiếp kiến thức của ").append(lesson)
                        .append(" (").append(weekLabel).append(" — ").append(state.roadmapTitle).append(").\n\n")
                        .append("- Yêu cầu: Hãy tự xây dựng một lời giải hoặc đoạn mã ngắn minh họa cách áp dụng ")
                        .append(lesson).append(" cho một tình huống cụ thể (nêu rõ đầu vào, các bước xử lý và kết quả mong đợi).\n")
                        .append("- Tiêu chí hoàn thành: Giải thích đúng bản chất và chạy/kiểm chứng được trên ít nhất 2 trường hợp thử nghiệm.\n\n")
                        .append("Bạn hãy gửi bài làm hoặc lời giải ngay tại đây để mình nhận xét và góp ý chi tiết nhé!");
            }
            case SUBMIT_ANSWER -> {
                md.append("### Nhận xét bài làm cho phần: ").append(lesson).append("\n\n")
                        .append("Mình đã ghi nhận phần bài làm bạn vừa gửi cho bài ").append(lesson).append(".\n\n")
                        .append("- Điểm tốt: Bạn đã bám sát yêu cầu trọng tâm của bài và trình bày trực tiếp hướng giải quyết.\n")
                        .append("- Gợi ý cải thiện: Hãy kiểm tra thêm các trường hợp biên (edge cases) và giải thích ngắn gọn lý do chọn cách tiếp cận này.\n\n")
                        .append("Nếu bạn muốn chuyển sang nội dung tiếp theo, hãy nhấn \"Chuyển sang bài tiếp theo\" hoặc nói \"Học tiếp đi\" nhé.");
            }
            case SKIP_LESSON -> {
                md.append("### Đã bỏ qua phần trước — Chuyển sang: ").append(lesson).append("\n\n")
                        .append("Tuyệt vời! Vì bạn đã nắm phần trước, chúng ta chuyển thẳng sang mục ")
                        .append(state.currentLessonIndex + 1).append("/").append(Math.max(1, state.activeLessons.size()))
                        .append(" (").append(weekLabel).append("): ").append(lesson).append(".\n\n")
                        .append("- Mục tiêu: Nắm vững khái niệm trọng tâm và thực hành áp dụng ").append(lesson).append(".\n")
                        .append("- Bài tập nhanh: Hãy nêu 1 ứng dụng thực tế hoặc viết 1 ví dụ ngắn cho ").append(lesson).append(".");
            }
            default -> {
                md.append("Được, chúng ta sẽ bắt đầu ").append(weekLabel)
                        .append(" trong lộ trình ").append(state.roadmapTitle).append(".\n\n");
                for (Integer w : state.activeWeeks) {
                    if (state.weekTopics.containsKey(w)) {
                        md.append("- Tuần ").append(w).append(": ").append(state.weekTopics.get(w)).append("\n");
                    }
                }
                md.append("\n### Bài ").append(state.currentLessonIndex + 1).append(": ").append(lesson).append("\n\n")
                        .append("- **Mục tiêu bài học:** Hiểu rõ khái niệm cốt lõi, cơ chế hoạt động và áp dụng thành thạo ")
                        .append(lesson).append(" vào bài toán thực tế.\n")
                        .append("- **Lý thuyết trọng tâm:** Phân tích bản chất của ").append(lesson)
                        .append(", vai trò của từng thành phần chính, quy trình triển khai từng bước và các lỗi thường gặp cần tránh.\n")
                        .append("- **Bài tập thực hành:** Hãy tự viết lại định nghĩa ngắn gọn hoặc một đoạn ví dụ minh họa cho ")
                        .append(lesson).append(" rồi gửi lại ngay tại đây để mình nhận xét và góp ý.\n");
            }
        }

        return md.toString().trim();
    }

    private List<StructuredBlock> buildTutorStructuredBlocks(SessionLearningState state, List<ResourceRef> ragResources) {
        List<StructuredBlock> blocks = new ArrayList<>();

        List<Map<String, Object>> checklist = new ArrayList<>();
        for (int i = 0; i < state.activeLessons.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", i);
            item.put("title", state.activeLessons.get(i));
            item.put("completed", state.completedLessonIndices.contains(i));
            item.put("skipped", state.skippedLessonIndices.contains(i));
            item.put("current", i == state.currentLessonIndex);
            if (i < state.activeTaskIds.size() && state.activeTaskIds.get(i) != null) {
                item.put("taskId", state.activeTaskIds.get(i));
            }
            checklist.add(item);
        }

        Map<String, Object> lessonData = new LinkedHashMap<>();
        lessonData.put("roadmapTitle", state.roadmapTitle);
        lessonData.put("weekLabel", state.activeWeeks.isEmpty() ? "Đang học" : "Tuần " + formatWeekRange(state.activeWeeks));
        lessonData.put("totalWeeks", state.totalWeeks);
        lessonData.put("currentLessonTitle", state.currentLessonTitle);
        lessonData.put("completedCount", state.completedLessonIndices.size());
        lessonData.put("totalCount", state.activeLessons.size());
        lessonData.put("checklist", checklist);
        blocks.add(new StructuredBlock("tutor_lesson_card", "AI Learning Mentor · " + state.roadmapTitle, lessonData));

        blocks.add(new StructuredBlock("suggested_actions", "Các lựa chọn học tập", Map.of(
                "actions", List.of(
                        new SuggestedAction("deeper", "Giải thích sâu hơn", "SEND_PROMPT", "Giải thích sâu hơn phần vừa rồi", Map.of()),
                        new SuggestedAction("example", "Cho thêm ví dụ", "SEND_PROMPT", "Cho tôi thêm ví dụ khác về phần này", Map.of()),
                        new SuggestedAction("exercise", "Làm bài tập", "SEND_PROMPT", "Cho tôi bài tập thực hành cho phần này", Map.of()),
                        new SuggestedAction("next", "Chuyển sang bài tiếp theo", "SEND_PROMPT", "Chuyển sang bài tiếp theo", Map.of()),
                        new SuggestedAction("skip", "Bỏ qua phần này", "SEND_PROMPT", "Phần này tôi biết rồi, bỏ qua phần này", Map.of())
                )
        )));
        return blocks;
    }

    private static String extractMarkdownFromJsonOrRaw(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("{")) {
            try {
                tools.jackson.databind.ObjectMapper om = new tools.jackson.databind.ObjectMapper();
                var node = om.readTree(trimmed);
                if (node.has("lessonMarkdown") && !node.get("lessonMarkdown").isNull()) {
                    return node.get("lessonMarkdown").asText().trim();
                }
                if (node.has("answer") && !node.get("answer").isNull()) {
                    return node.get("answer").asText().trim();
                }
            } catch (Exception ignored) {}
        }
        return trimmed;
    }

    private static boolean hasUsableContext(SessionLearningState st) {
        return st != null && ((st.weekTopics != null && !st.weekTopics.isEmpty())
                || (st.phaseTopics != null && !st.phaseTopics.isEmpty())
                || (st.activeLessons != null && !st.activeLessons.isEmpty()));
    }

    private static String stateKey(long userId, String sessionId) {
        return userId + ":" + (sessionId != null && !sessionId.isBlank() ? sessionId : "default");
    }

    private static String formatWeekRange(List<Integer> weeks) {
        if (weeks == null || weeks.isEmpty()) return "1";
        if (weeks.size() == 1) return String.valueOf(weeks.get(0));
        return weeks.get(0) + "–" + weeks.get(weeks.size() - 1);
    }
}
