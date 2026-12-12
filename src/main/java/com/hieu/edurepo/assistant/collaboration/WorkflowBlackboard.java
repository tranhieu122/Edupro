package com.hieu.edurepo.assistant.collaboration;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

/** One workflow, one owner, append-only task outputs. The object never enters a global cache. */
public final class WorkflowBlackboard {
    private final long owner;
    private final String workflow;
    private final Map<String, Artifact> artifacts = new ConcurrentHashMap<>();
    private final Set<String> messages = ConcurrentHashMap.newKeySet();
    public WorkflowBlackboard(long owner, String workflow) { this.owner = owner; this.workflow = workflow; }
    public synchronized boolean receive(Message message, Artifact result, Identity actor) {
        if (actor.ownerId() != owner || message.ownerId() != owner || !workflow.equals(message.workflowId()))
            throw new SecurityException("Blackboard ownership mismatch");
        if (!"1".equals(message.schemaVersion()) || message.expiresAt() == null || !message.expiresAt().isAfter(Instant.now())
                || message.payload().toString().length() > 4096 || message.type() != MessageType.TASK_RESULT)
            throw new IllegalArgumentException("Invalid or expired agent message");
        if (messages.contains(message.messageId())) return false;
        if (messages.size() >= 64 || artifacts.size() >= 10) throw new IllegalStateException("Blackboard capacity exceeded");
        if (artifacts.putIfAbsent(message.taskId(), result) != null) throw new IllegalStateException("Task output is immutable");
        messages.add(message.messageId()); return true;
    }
    public Map<String,Artifact> snapshot(Identity actor) {
        if (actor.ownerId() != owner) throw new SecurityException("Blackboard ownership mismatch");
        return Map.copyOf(artifacts);
    }
}
