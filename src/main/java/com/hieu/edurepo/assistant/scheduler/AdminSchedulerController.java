package com.hieu.edurepo.assistant.scheduler;

import com.hieu.edurepo.assistant.scheduler.SchedulerModels.TaskPriority;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

/**
 * Admin-only REST API for EduRepo Agent 7.0 – Phase 06: Intelligent Task Scheduler (§30).
 */
@RestController
@RequestMapping("/api/admin/scheduler")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSchedulerController {

    private final IntelligentTaskSchedulerService scheduler;

    public AdminSchedulerController(IntelligentTaskSchedulerService scheduler) {
        this.scheduler = scheduler;
    }

    public record ReprioritizeRequest(String priority) {}

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return scheduler.getAdminOverview();
    }

    @GetMapping("/chart")
    public Map<String, Object> chart(@RequestParam(defaultValue = "day") String range) {
        return scheduler.getTaskChart(range);
    }

    @GetMapping("/tasks")
    public Map<String, Object> tasks(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String agent,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return scheduler.searchTasks(q, agent, status, priority, page, size);
    }

    @GetMapping("/tasks/{taskId}")
    public ResponseEntity<?> detail(@PathVariable String taskId) {
        var opt = scheduler.getTask(taskId);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of(
                "task", opt.get(),
                "stateHistory", scheduler.getStateHistory(taskId)
        ));
    }

    @PostMapping("/tasks/{taskId}/pause")
    public ResponseEntity<?> pauseTask(@PathVariable String taskId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return scheduler.pauseTask(taskId, actor)
                ? ResponseEntity.ok(Map.of("status", "PAUSED", "overview", scheduler.getAdminOverview()))
                : ResponseEntity.notFound().build();
    }

    @PostMapping("/tasks/{taskId}/resume")
    public ResponseEntity<?> resumeTask(@PathVariable String taskId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return scheduler.resumeTask(taskId, actor, Set.of(RoleName.ADMIN))
                ? ResponseEntity.ok(Map.of("status", "QUEUED", "overview", scheduler.getAdminOverview()))
                : ResponseEntity.notFound().build();
    }

    @PostMapping("/tasks/{taskId}/cancel")
    public ResponseEntity<?> cancelTask(@PathVariable String taskId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        return scheduler.cancelTask(taskId, actor)
                ? ResponseEntity.ok(Map.of("status", "CANCELLED", "overview", scheduler.getAdminOverview()))
                : ResponseEntity.notFound().build();
    }

    @PostMapping("/tasks/{taskId}/retry")
    public ResponseEntity<?> retryTask(@PathVariable String taskId, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        try {
            return scheduler.manualRetryTask(taskId, actor, Set.of(RoleName.ADMIN))
                    ? ResponseEntity.ok(Map.of("status", "QUEUED", "overview", scheduler.getAdminOverview()))
                    : ResponseEntity.notFound().build();
        } catch (IllegalStateException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/tasks/{taskId}/reprioritize")
    public ResponseEntity<?> reprioritize(@PathVariable String taskId, @RequestBody(required = false) ReprioritizeRequest req, Authentication auth) {
        String actor = auth != null ? auth.getName() : "admin";
        if (req == null || req.priority() == null || req.priority().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Thiếu mức ưu tiên hợp lệ (priority)."));
        }
        try {
            TaskPriority tp = TaskPriority.valueOf(req.priority().strip());
            return scheduler.reprioritizeTask(taskId, tp, actor, Set.of(RoleName.ADMIN))
                    ? ResponseEntity.ok(Map.of("status", "UPDATED", "overview", scheduler.getAdminOverview()))
                    : ResponseEntity.notFound().build();
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }
    }

    @PostMapping("/queue/pause")
    public Map<String, Object> pauseQueue() {
        scheduler.setMaintenanceQueuePaused(true);
        return Map.of("paused", true, "overview", scheduler.getAdminOverview());
    }

    @PostMapping("/queue/resume")
    public Map<String, Object> resumeQueue() {
        scheduler.setMaintenanceQueuePaused(false);
        return Map.of("paused", false, "overview", scheduler.getAdminOverview());
    }

    @GetMapping("/morning-digest")
    public Map<String, Object> morningDigest() {
        return scheduler.buildMorningDigest();
    }
}
