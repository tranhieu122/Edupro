package com.hieu.edurepo.assistant.collaboration;

import org.springframework.stereotype.Service;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

@Service
public class CollaborationRegistry {
    private final Map<String, SpecialistAgent> agents;
    private final Set<String> disabled = ConcurrentHashMap.newKeySet();
    public CollaborationRegistry(List<SpecialistAgent> beans) {
        Map<String, SpecialistAgent> map = new LinkedHashMap<>();
        for (var bean : beans) if (map.putIfAbsent(bean.descriptor().id(), bean) != null)
            throw new IllegalArgumentException("Duplicate agent ID");
        agents = Collections.unmodifiableMap(map);
    }
    public List<Descriptor> descriptors() { return agents.values().stream().map(SpecialistAgent::descriptor).toList(); }
    public void setEnabled(String id, boolean enabled) {
        if (!agents.containsKey(id)) throw new IllegalArgumentException("Unknown agent");
        if (enabled) disabled.remove(id); else disabled.add(id);
    }
    public boolean enabled(String id) { return agents.containsKey(id) && !disabled.contains(id); }
    public boolean known(String id) { return agents.containsKey(id); }
    public SpecialistAgent require(String id, Identity actor) {
        var agent = agents.get(id);
        if (!enabled(id)) throw new IllegalStateException("Agent unavailable: " + id);
        var d = agent.descriptor();
        if (!d.readOnly() || (!d.requiredRoles().isEmpty() && Collections.disjoint(d.requiredRoles(), actor.roles())))
            throw new com.hieu.edurepo.assistant.model.AssistantFailure(403, "AGENT_PERMISSION_DENIED", "Agent không được phép thực hiện nhiệm vụ.");
        return agent;
    }
}
