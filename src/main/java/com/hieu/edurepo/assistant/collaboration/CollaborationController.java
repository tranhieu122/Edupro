package com.hieu.edurepo.assistant.collaboration;

import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.hieu.edurepo.assistant.collaboration.CollaborationModels.*;

@Controller
@PreAuthorize("isAuthenticated()")
public class CollaborationController {
    private final CollaborationSupervisor supervisor;
    private final CollaborationStore store;
    public CollaborationController(CollaborationSupervisor supervisor,CollaborationStore store) {this.supervisor=supervisor;this.store=store;}
    public record CreateRequest(@NotBlank @Size(max=2000) String question, @Size(max=100) String sessionId,
                                Profile profile, @NotBlank @Size(max=100) String requestKey) {}
    public record AgentSettings(boolean enabled) {}
    @PostMapping("/api/assistant/collaboration/workflows") @ResponseBody @ResponseStatus(HttpStatus.ACCEPTED)
    public Snapshot create(@AuthenticationPrincipal CustomUserPrincipal actor,@Valid @RequestBody CreateRequest request) {
        return supervisor.submit(owner(actor),request.question(),request.sessionId(),request.profile(),request.requestKey());
    }
    @GetMapping("/api/assistant/collaboration/workflows/{id}") @ResponseBody
    public Snapshot view(@AuthenticationPrincipal CustomUserPrincipal actor,@PathVariable String id) {return supervisor.view(id,owner(actor));}
    @DeleteMapping("/api/assistant/collaboration/workflows/{id}") @ResponseBody
    public Snapshot cancel(@AuthenticationPrincipal CustomUserPrincipal actor,@PathVariable String id) {return supervisor.cancel(id,owner(actor));}
    @PostMapping("/api/assistant/collaboration/workflows/{id}/resume") @ResponseBody
    public Snapshot resume(@AuthenticationPrincipal CustomUserPrincipal actor,@PathVariable String id) {return supervisor.resume(id,owner(actor));}
    @GetMapping("/admin/agent-collaboration") @PreAuthorize("hasRole('ADMIN')")
    public String page() {return "admin/agent-collaboration";}
    @GetMapping("/api/admin/collaboration/overview") @ResponseBody @PreAuthorize("hasRole('ADMIN')")
    public Map<String,Object> overview() {return supervisor.overview();}
    @PostMapping("/api/admin/collaboration/agents/{id}") @ResponseBody @PreAuthorize("hasRole('ADMIN')")
    public Map<String,Object> configure(@PathVariable String id,@RequestBody AgentSettings request) {
        supervisor.configure(id,request.enabled());return Map.of("id",id,"enabled",request.enabled());
    }
    @GetMapping("/api/admin/collaboration/workflows/{id}/trace") @ResponseBody @PreAuthorize("hasRole('ADMIN')")
    public List<Map<String,Object>> trace(@PathVariable String id) {return store.adminTrace(id);}
    private long owner(CustomUserPrincipal actor) {
        if(actor==null || actor.getId()==null || actor.getId()<=0)
            throw new com.hieu.edurepo.assistant.model.AssistantFailure(401,"AUTHENTICATION_REQUIRED","Vui lòng đăng nhập.");
        return actor.getId();
    }
}
