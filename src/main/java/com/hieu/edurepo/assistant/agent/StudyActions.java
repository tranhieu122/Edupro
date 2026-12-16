package com.hieu.edurepo.assistant.agent;

import com.github.benmanes.caffeine.cache.*;
import com.hieu.edurepo.assistant.mentor.LearningProfileService;
import com.hieu.edurepo.assistant.mentor.repository.MemoryEventRepository;
import com.hieu.edurepo.assistant.retrieval.AssistantStore;
import com.hieu.edurepo.assistant.security.AssistantAccessPolicy;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.LibraryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.*;

@Service
public class StudyActions {
    record Source(long document, String index) {}
    record Task(String goal, List<Source> sources, String progress, String token) {}
    record Session(long owner, String id) {}
    private final Cache<Session,Task> tasks = Caffeine.newBuilder().maximumSize(1000)
            .expireAfterWrite(Duration.ofMinutes(20)).build();
    private final AssistantAccessPolicy access;
    private final AssistantStore store;
    private final LearningProfileService profiles;
    private final LibraryService library;
    private final UserRepository users;
    private final MemoryEventRepository events;

    public StudyActions(AssistantAccessPolicy access, AssistantStore store, LearningProfileService profiles,
                        LibraryService library, UserRepository users, MemoryEventRepository events) {
        this.events = events;
        this.access = access;
        this.store = store;
        this.profiles = profiles;
        this.library = library;
        this.users = users;
    }

    static boolean command(String text) {
        return text.strip().matches("(?iu)(tiếp tục lộ trình|(?:lưu mục tiêu|tạo bộ sưu tập) [a-f0-9]{10})");
    }

    void bind(long owner, String taskId, String session) {
        Task task = tasks.asMap().remove(new Session(owner, taskId));
        if (task != null && session != null && !session.isBlank()) tasks.put(new Session(owner, session), task);
    }

    void stage(long owner, String taskId, Task task) {
        tasks.put(new Session(owner, taskId), task);
    }

    void verify(Source source) {
        var index = store.index(source.index());
        if (!"PUBLIC".equals(index.scopeType()) || !"READY".equals(index.status())
                || index.documentId() != source.document()) throw new IllegalStateException("Source expired");
        access.requireCurrent(index);
    }

    Task recall(long owner, String session) {
        Task task = tasks.getIfPresent(new Session(owner, session));
        if (task != null) task.sources().forEach(this::verify);
        return task;
    }

    Task resume(long owner, String session) {
        if (session == null || session.isBlank()) return null;
        var active = recall(owner, session);
        if (active != null || !personalized(owner)) return active;
        // Re-run public retrieval instead of trusting old document IDs or replaying a consent code.
        return events.findFirstByUserIdAndSessionIdAndEventTypeAndStatusOrderByOccurredAtDesc(
                owner, session, "STUDY_GOAL", "RECORDED")
                .map(event -> new Task(event.getTopic(), List.of(), event.getSummary(), ""))
                .orElse(null);
    }

    boolean personalized(long owner) {
        return profiles.isMemoryActive(owner);
    }

    @Transactional
    public String confirm(long owner, String session, String text) {
        Session key = new Session(owner, session);
        Task task = recall(owner, session);
        String command = text.strip().toLowerCase(Locale.ROOT);
        if (task == null || !command.endsWith(" " + task.token()) || !command(command)
                || !tasks.asMap().replace(key, task, new Task(task.goal(), task.sources(), task.progress(), "")))
            return "Mã xác nhận đã hết hạn hoặc không thuộc phiên này.";
        var user = users.findById(owner).filter(u -> u.isEnabled()).orElseThrow();
        if (command.startsWith("lưu mục tiêu")) {
            if (!personalized(owner) || profiles.recordEvent(owner, task.goal(), "STUDY_GOAL",
                    task.goal() + " | " + task.progress(), "EXPLICIT", session) == null)
                return "Không lưu được mục tiêu. Hãy kiểm tra cài đặt bộ nhớ học tập.";
            return "Đã lưu mục tiêu vào bộ nhớ học tập.";
        }
        var collection = library.createCollection(user, "Lộ trình " + task.token(), task.goal());
        for (Source s : task.sources()) library.addToCollection(collection.getId(), s.document(), owner);
        return "Đã tạo bộ sưu tập **Lộ trình " + task.token() + "** gồm " + task.sources().size() + " tài liệu.";
    }
}
