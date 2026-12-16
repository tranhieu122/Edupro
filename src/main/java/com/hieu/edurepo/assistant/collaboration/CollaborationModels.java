package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.assistant.dto.AssistantData.Chunk;
import com.hieu.edurepo.assistant.dto.AssistantData.Source;
import com.hieu.edurepo.enums.RoleName;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;

public final class CollaborationModels {
    private CollaborationModels() {}
    public enum Profile { FAST, STANDARD, DEEP, MAINTENANCE }
    public enum State {
        CREATED, PLANNING, QUEUED, RUNNING, WAITING_FOR_DEPENDENCY, WAITING_FOR_APPROVAL,
        VERIFYING, RECOVERING, COMPLETED, PARTIALLY_COMPLETED, FAILED, CANCELLED, EXPIRED;
        public boolean terminal() { return Set.of(COMPLETED, PARTIALLY_COMPLETED, FAILED, CANCELLED, EXPIRED).contains(this); }
        public boolean allows(State next) {
            if(terminal()) return false;
            if(Set.of(FAILED,CANCELLED,EXPIRED,PARTIALLY_COMPLETED).contains(next)) return true;
            return switch(this) {
                case CREATED, RECOVERING -> next==State.QUEUED;
                case QUEUED -> next==State.PLANNING;
                case PLANNING -> next==State.RUNNING;
                case RUNNING -> Set.of(VERIFYING,COMPLETED,WAITING_FOR_APPROVAL).contains(next);
                case VERIFYING -> Set.of(COMPLETED,WAITING_FOR_APPROVAL).contains(next);
                default -> false;
            };
        }
    }
    public enum Verdict { VERIFIED, PARTIALLY_VERIFIED, INSUFFICIENT_EVIDENCE, NEEDS_REVISION,
        CONTRADICTORY_EVIDENCE, REJECTED, SECURITY_BLOCKED }
    public enum MessageType { TASK_REQUEST, TASK_ACCEPTED, TASK_RESULT, EVIDENCE_REQUEST, EVIDENCE_RESPONSE,
        VERIFICATION_REQUEST, REVISION_REQUEST, ERROR_REPORT, RECOVERY_REQUEST, TASK_CANCELLED, TASK_COMPLETED }
    public record Identity(long ownerId, Set<RoleName> roles) {
        public Identity { if (ownerId <= 0) throw new IllegalArgumentException("Authentication required"); roles = Set.copyOf(roles); }
    }
    public record Descriptor(String id, String name, String version, Set<String> capabilities,
                             Set<String> intents, Set<String> allowedTools, Set<RoleName> requiredRoles,
                             long timeoutMs, int retries, int tokenBudget, boolean needsModel, boolean readOnly) {
        public Descriptor {
            capabilities = Set.copyOf(capabilities); intents = Set.copyOf(intents);
            allowedTools = Set.copyOf(allowedTools); requiredRoles = Set.copyOf(requiredRoles);
            if (id == null || !id.matches("[a-z][a-z-]{1,40}") || timeoutMs < 1 || retries < 0 || retries > 1)
                throw new IllegalArgumentException("Invalid agent descriptor");
        }
    }
    public record Task(String id, String agentId, List<String> dependencies, boolean optional) {
        public Task { dependencies = List.copyOf(dependencies); }
    }
    public record Plan(Profile profile, List<Task> tasks, int maxModelCalls, int maxReplans) {
        public Plan { tasks = List.copyOf(tasks); }
    }
    public record Artifact(String text, List<Chunk> chunks, Verdict verdict, Map<String, String> facts) {
        public Artifact { text = text == null ? "" : text; chunks = List.copyOf(chunks); facts = Map.copyOf(facts); }
        public static Artifact note(String text) { return new Artifact(text, List.of(), Verdict.PARTIALLY_VERIFIED, Map.of()); }
    }
    public record Context(String workflowId, Identity identity, String question, String sessionId,
                          Map<String, Artifact> inputs, ExecutionBudget budget, BooleanSupplier cancelled) {
        public Context { inputs = Map.copyOf(inputs); }
        public void check() { budget.check(cancelled); }
        public Artifact input(String id) { return inputs.getOrDefault(id, Artifact.note("")); }
    }
    public record Message(String messageId, String correlationId, String workflowId, String taskId,
                          String sender, String receiver, MessageType type, long ownerId, String sessionId,
                          String schemaVersion, Instant expiresAt, Map<String, String> payload) {
        public Message { payload = Map.copyOf(payload); }
    }
    public record Step(String taskId, String agentId, State state, long durationMs, int attempts, String code) {}
    public record EvidenceReference(String chunkId,String indexId,String contentHash) {}
    public record Outcome(String workflowId, State state, String answer, Verdict verdict, List<Source> sources, List<String> evidenceChunkIds,
                          List<Step> steps, String provider, long durationMs, int modelCalls) {
        public Outcome { sources = List.copyOf(sources); evidenceChunkIds = List.copyOf(evidenceChunkIds); steps = List.copyOf(steps); }
    }
    public record Snapshot(String id, long ownerId, String sessionId, Profile profile, State state,
                           long createdAt, long updatedAt, int version, String question, Outcome outcome) {}
}
