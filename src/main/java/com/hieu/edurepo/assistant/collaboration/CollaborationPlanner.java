package com.hieu.edurepo.assistant.collaboration;

import org.springframework.stereotype.Service;
import java.util.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

@Service
public class CollaborationPlanner {
    public Plan plan(String question, Profile profile) {
        var tasks = new ArrayList<Task>();
        tasks.add(new Task("security", "security", List.of(), false));
        if (profile == Profile.MAINTENANCE) {
            tasks.add(new Task("maintenance", "maintenance", List.of("security"), false));
            tasks.add(new Task("learning", "learning", List.of("maintenance"), true));
        } else if (question.strip().matches("(?iu)(xin chào|chào|hello|hi)[!. ]*")) {
            tasks.add(new Task("direct", "direct", List.of("security"), false));
        } else if (question.strip().matches("[0-9.,+*/%() ^=-]+") || question.toLowerCase(Locale.ROOT).contains("thống kê")) {
            tasks.add(new Task("tools", "tools", List.of("security"), false));
            tasks.add(new Task("verification", "verification", List.of("tools"), false));
        } else {
            if (profile != Profile.FAST) tasks.add(new Task("memory", "memory", List.of("security"), true));
            tasks.add(new Task("retrieval", "retrieval", List.of("security"), false));
            if (profile == Profile.DEEP) tasks.add(new Task("research", "research", List.of("retrieval"), true));
            tasks.add(new Task("reasoning", "reasoning", profile == Profile.DEEP ? List.of("retrieval", "research") : List.of("retrieval"), false));
            tasks.add(new Task("verification", "verification", List.of("reasoning", "retrieval"), false));
            tasks.add(new Task("recovery", "recovery", List.of("verification"), true));
            tasks.add(new Task("learning", "learning", List.of("recovery"), true));
        }
        return new Plan(profile, tasks, profile == Profile.MAINTENANCE ? 0 : 1, 1);
    }
    public List<Task> validateAndOrder(Plan plan, CollaborationRegistry registry, Identity actor) {
        if (plan.tasks().isEmpty() || plan.tasks().size() > 10 || plan.maxModelCalls() > 2 || plan.maxReplans() > 1)
            throw new IllegalArgumentException("Plan exceeds bounded policy");
        Map<String, Task> pending = new LinkedHashMap<>();
        for (Task t : plan.tasks()) {
            if(!registry.known(t.agentId())) throw new IllegalArgumentException("Unknown agent");
            if (!t.optional() || registry.enabled(t.agentId())) registry.require(t.agentId(), actor);
            if (t.id() == null || pending.putIfAbsent(t.id(), t) != null) throw new IllegalArgumentException("Duplicate task");
        }
        for (Task t : pending.values()) if (!pending.keySet().containsAll(t.dependencies())) throw new IllegalArgumentException("Missing dependency");
        Set<String> skipped=pending.values().stream().filter(t->t.optional() && !registry.enabled(t.agentId())).map(Task::id).collect(java.util.stream.Collectors.toSet());
        skipped.forEach(pending::remove);
        pending.replaceAll((id,t)->new Task(t.id(),t.agentId(),t.dependencies().stream().filter(dep->!skipped.contains(dep)).toList(),t.optional()));
        List<Task> sorted = new ArrayList<>(); Set<String> done = new HashSet<>();
        while (!pending.isEmpty()) {
            var ready = pending.values().stream().filter(t -> done.containsAll(t.dependencies())).toList();
            if (ready.isEmpty()) throw new IllegalArgumentException("Task dependency cycle");
            for (Task t : ready) { sorted.add(t); done.add(t.id()); pending.remove(t.id()); }
        }
        return List.copyOf(sorted);
    }
}
