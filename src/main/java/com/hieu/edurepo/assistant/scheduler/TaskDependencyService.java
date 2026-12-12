package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.*;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Task Dependency DAG &amp; Cycle Detection Service (§13).
 *
 * <p>Validates defined task dependencies, rejects circular dependency graphs via DFS before queueing,
 * supports sequential/parallel execution gating, and propagates upstream failures so downstream
 * tasks NEVER auto-execute after an upstream prerequisite fails.</p>
 */
@Service
public class TaskDependencyService {

    public enum DependencyResolution {
        READY,
        WAITING,
        UPSTREAM_FAILED
    }

    private final ConcurrentHashMap<String, List<String>> dependenciesByTask = new ConcurrentHashMap<>();

    /**
     * Registers dependencies for {@code taskId} after verifying zero cycles in the DAG (§13).
     * Throws {@link IllegalArgumentException} if a direct or transitive cycle is detected.
     */
    public void registerDependencies(String taskId, List<String> dependsOnIds) {
        if (taskId == null || taskId.isBlank()) return;
        List<String> cleaned = dependsOnIds == null ? List.of() : dependsOnIds.stream()
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        if (cleaned.isEmpty()) {
            dependenciesByTask.put(taskId, List.of());
            return;
        }
        if (cleaned.contains(taskId)) {
            throw new IllegalArgumentException("DEPENDENCY_CYCLE_DETECTED: Task cannot depend on itself (" + taskId + ").");
        }
        // Temporarily inspect reachability from every upstream node back to taskId
        for (String dep : cleaned) {
            if (canReach(dep, taskId, new HashSet<>())) {
                throw new IllegalArgumentException("DEPENDENCY_CYCLE_DETECTED: Circular dependency involving " + taskId + " -> " + dep);
            }
        }
        dependenciesByTask.put(taskId, cleaned);
    }

    public List<String> getDependencies(String taskId) {
        return dependenciesByTask.getOrDefault(taskId, List.of());
    }

    /** Evaluates current upstream completion status for a waiting task (§13). */
    public DependencyResolution evaluateDependencies(String taskId, Map<String, AgentTaskRecord> allTasks) {
        List<String> deps = dependenciesByTask.getOrDefault(taskId, List.of());
        if (deps.isEmpty()) return DependencyResolution.READY;

        for (String depId : deps) {
            AgentTaskRecord up = allTasks.get(depId);
            if (up == null) return DependencyResolution.UPSTREAM_FAILED;
            TaskLifecycleStatus st = up.executionStatus();
            if (st == TaskLifecycleStatus.FAILED || st == TaskLifecycleStatus.CANCELLED
                    || st == TaskLifecycleStatus.TIMED_OUT || st == TaskLifecycleStatus.SKIPPED
                    || st == TaskLifecycleStatus.INTERRUPTED) {
                return DependencyResolution.UPSTREAM_FAILED;
            }
            if (st != TaskLifecycleStatus.COMPLETED) {
                return DependencyResolution.WAITING;
            }
        }
        return DependencyResolution.READY;
    }

    public List<String> findDownstreamTasks(String completedOrFailedTaskId) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : dependenciesByTask.entrySet()) {
            if (e.getValue().contains(completedOrFailedTaskId)) out.add(e.getKey());
        }
        return out;
    }

    private boolean canReach(String current, String target, Set<String> visited) {
        if (current.equals(target)) return true;
        if (!visited.add(current)) return false;
        for (String next : dependenciesByTask.getOrDefault(current, List.of())) {
            if (canReach(next, target, visited)) return true;
        }
        return false;
    }
}
