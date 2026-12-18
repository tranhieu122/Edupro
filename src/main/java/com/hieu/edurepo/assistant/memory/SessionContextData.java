package com.hieu.edurepo.assistant.memory;

import java.util.*;
import tools.jackson.databind.json.JsonMapper;

/** Bounded, versioned payload in the existing session state TEXT column. No document content. */
public record SessionContextData(int schemaVersion, String activeGoalId, ReferenceList references,
                                 List<ReferenceList> superseded, List<Goal> parkedGoals,
                                 List<SessionTaskStateService.ResourceRef> resources) {
    public static final int MAX_JSON_CHARS = 24_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    public record Item(int position, long documentId, Long versionId) {}
    public record ReferenceList(String listId, long userId, String sessionId, String goalId, String kind,
                                List<Item> items, String createdAt, String supersededBy, Long focusedDocumentId) {
        public ReferenceList(String listId, long userId, String sessionId, String goalId, String kind,
                             List<Item> items, String createdAt, String supersededBy) {
            this(listId,userId,sessionId,goalId,kind,items,createdAt,supersededBy,null);
        }
        public ReferenceList focused(long id) {
            return new ReferenceList(listId,userId,sessionId,goalId,kind,items,createdAt,supersededBy,id);
        }
    }
    public record Goal(String goalId, String topic, String language, String level, String duration,
                       String stage, String activeTopic, String outline, ReferenceList references,
                       String constraintProvenance) {}

    public static SessionContextData empty() {
        return new SessionContextData(1, UUID.randomUUID().toString(), null, List.of(), List.of(), List.of());
    }
    public static SessionContextData read(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_JSON_CHARS) return empty();
        try {
            var tree = JSON.readTree(raw);
            if (tree.isArray()) {
                var legacy = JSON.readerForListOf(SessionTaskStateService.ResourceRef.class).<List<SessionTaskStateService.ResourceRef>>readValue(raw);
                return new SessionContextData(1, UUID.randomUUID().toString(), null, List.of(), List.of(), legacy.stream().limit(8).toList());
            }
            if (tree.path("schemaVersion").asInt() != 1) return empty();
            SessionContextData data = JSON.readValue(raw, SessionContextData.class);
            if (data.parkedGoals() == null || data.parkedGoals().size() > 4 || data.superseded() == null
                    || data.superseded().size() > 4 || data.resources() == null
                    || (data.references() != null && data.references().items().size() > 20)) return empty();
            return data;
        } catch (RuntimeException malformed) { return empty(); }
    }
    public String json() {
        String raw = JSON.writeValueAsString(this);
        if (raw.length() > MAX_JSON_CHARS) {
            if (!superseded.isEmpty()) return new SessionContextData(1, activeGoalId, references, superseded.subList(1, superseded.size()), parkedGoals, resources).json();
            if (!parkedGoals.isEmpty()) return new SessionContextData(1, activeGoalId, references, superseded, parkedGoals.subList(1, parkedGoals.size()), resources).json();
            throw new IllegalArgumentException("SESSION_CONTEXT_TOO_LARGE");
        }
        return raw;
    }
    public SessionContextData withResources(List<SessionTaskStateService.ResourceRef> value) {
        return new SessionContextData(1, activeGoalId, references, superseded, parkedGoals, List.copyOf(value));
    }
    public SessionContextData replace(ReferenceList next) {
        var old = new ArrayList<>(superseded);
        if (references != null) old.add(new ReferenceList(references.listId(), references.userId(), references.sessionId(),
                references.goalId(), references.kind(), references.items(), references.createdAt(), next.listId()));
        return new SessionContextData(1, activeGoalId, next, tail(old, 4), parkedGoals, resources);
    }
    public Goal snapshot(SessionTaskStateEntity s) {
        return new Goal(activeGoalId, s.getLearningGoal(), s.getPrimaryLanguage(), s.getLearnerLevel(),
                s.getDurationPlan(), s.getCurrentStage(), s.getActiveTopic(), s.getRoadmapOutline(), references, "USER_CONFIRMED");
    }
    public SessionContextData switchGoal(SessionTaskStateEntity s, String returningTopic) {
        var parked = new ArrayList<>(parkedGoals);
        Goal restored = returningTopic == null ? null : parked.stream().filter(g -> Objects.equals(g.topic(), returningTopic)).findFirst().orElse(null);
        if (restored != null) parked.remove(restored);
        if (s.getLearningGoal() != null) parked.add(snapshot(s));
        if (restored != null) {
            s.setLearnerLevel(restored.level()); s.setDurationPlan(restored.duration());
            s.setCurrentStage(restored.stage()); s.setActiveTopic(restored.activeTopic()); s.setRoadmapOutline(restored.outline());
        }
        return new SessionContextData(1, restored == null ? UUID.randomUUID().toString() : restored.goalId(),
                restored == null ? null : restored.references(), superseded, tail(parked, 4), List.of());
    }
    private static <T> List<T> tail(List<T> values, int n) { return List.copyOf(values.subList(Math.max(0, values.size()-n), values.size())); }
}
