package com.hieu.edurepo.assistant.memory.agent;

import com.hieu.edurepo.assistant.memory.agent.MemoryAgentModels.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded Working Memory (§4.1) and Short-Term Conversation Memory (§4.2).
 *
 * <p>Stores active task state (prepared for future Persistent Task State) and recent session turns
 * with strict capacity caps and automatic summarization of long sessions so prompts stay compact.</p>
 */
@Service
public class WorkingMemoryService {

    private static final int MAX_ACTIVE_TASKS = 200;
    private static final int MAX_SESSIONS = 400;
    private static final int MAX_RAW_TURNS_PER_SESSION = 10;

    private final ConcurrentHashMap<String, WorkingMemoryState> taskStates = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<ShortTermTurn>> sessionTurns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> sessionSummaries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> sessionOwners = new ConcurrentHashMap<>();

    public WorkingMemoryState upsertWorkingState(WorkingMemoryState state) {
        if (state == null || state.taskId() == null || state.taskId().isBlank()) return state;
        if (taskStates.size() >= MAX_ACTIVE_TASKS && !taskStates.containsKey(state.taskId())) {
            // Evict oldest task state
            taskStates.entrySet().stream()
                    .min(Comparator.comparing(e -> e.getValue().updatedAtUtc()))
                    .map(Map.Entry::getKey)
                    .ifPresent(taskStates::remove);
        }
        taskStates.put(state.taskId(), state);
        return state;
    }

    public Optional<WorkingMemoryState> getWorkingState(String taskId, long actorId, boolean isAdmin) {
        if (taskId == null || taskId.isBlank()) return Optional.empty();
        WorkingMemoryState st = taskStates.get(taskId);
        if (st == null) return Optional.empty();
        if (!isAdmin && st.ownerId() > 0 && st.ownerId() != actorId) return Optional.empty();
        return Optional.of(st);
    }

    public void clearWorkingState(String taskId) {
        if (taskId != null) taskStates.remove(taskId);
    }

    /** Records a short-term conversation turn and compresses older turns into a concise summary if > 10 turns. */
    public void recordTurn(long ownerId, String sessionId, String role, String content, String detectedEntity) {
        if (sessionId == null || sessionId.isBlank() || content == null || content.isBlank()) return;
        if (sessionTurns.size() >= MAX_SESSIONS && !sessionTurns.containsKey(sessionId)) {
            String firstKey = sessionTurns.keys().nextElement();
            sessionTurns.remove(firstKey);
            sessionSummaries.remove(firstKey);
            sessionOwners.remove(firstKey);
        }
        sessionOwners.put(sessionId, ownerId);
        List<ShortTermTurn> list = sessionTurns.computeIfAbsent(sessionId, k -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (list) {
            list.add(new ShortTermTurn(role, content.strip(), detectedEntity, Instant.now().toString()));
            if (list.size() > MAX_RAW_TURNS_PER_SESSION) {
                List<ShortTermTurn> overflow = new ArrayList<>(list.subList(0, list.size() - 6));
                list.subList(0, list.size() - 6).clear();
                String prevSum = sessionSummaries.getOrDefault(sessionId, "");
                StringBuilder sb = new StringBuilder(prevSum);
                for (ShortTermTurn t : overflow) {
                    if (sb.length() > 0) sb.append(" | ");
                    String snippet = t.content().length() > 90 ? t.content().substring(0, 90) + "…" : t.content();
                    sb.append(t.role()).append(": ").append(snippet);
                }
                String compacted = sb.toString();
                if (compacted.length() > 600) compacted = compacted.substring(compacted.length() - 600);
                sessionSummaries.put(sessionId, compacted);
            }
        }
    }

    public List<ShortTermTurn> getRecentTurns(long actorId, String sessionId, int limit) {
        if (sessionId == null || sessionId.isBlank()) return List.of();
        Long owner = sessionOwners.get(sessionId);
        if (owner != null && owner > 0 && actorId > 0 && !owner.equals(actorId)) {
            return List.of(); // strict session ownership isolation
        }
        List<ShortTermTurn> list = sessionTurns.get(sessionId);
        if (list == null) return List.of();
        synchronized (list) {
            int max = Math.max(1, Math.min(limit, MAX_RAW_TURNS_PER_SESSION));
            int from = Math.max(0, list.size() - max);
            return List.copyOf(list.subList(from, list.size()));
        }
    }

    public String getSessionSummary(long actorId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return "";
        Long owner = sessionOwners.get(sessionId);
        if (owner != null && owner > 0 && actorId > 0 && !owner.equals(actorId)) return "";
        return sessionSummaries.getOrDefault(sessionId, "");
    }

    /** Clears all short-term & working memory owned by a user upon personal-data erasure request (§9). */
    public int purgeUserMemory(long userId) {
        int removed = 0;
        for (Map.Entry<String, WorkingMemoryState> e : taskStates.entrySet()) {
            if (e.getValue().ownerId() == userId) {
                taskStates.remove(e.getKey());
                removed++;
            }
        }
        for (Map.Entry<String, Long> e : sessionOwners.entrySet()) {
            if (Long.valueOf(userId).equals(e.getValue())) {
                sessionTurns.remove(e.getKey());
                sessionSummaries.remove(e.getKey());
                sessionOwners.remove(e.getKey());
                removed++;
            }
        }
        return removed;
    }

    public int activeTaskCount() { return taskStates.size(); }
    public int activeSessionCount() { return sessionTurns.size(); }
}
