package com.hieu.edurepo.assistant.controller;

import com.hieu.edurepo.assistant.retrieval.AssistantOperationService;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/assistant/operations")
public class AssistantReindexConfirmationController {
    public record ProposalRequest(@NotBlank String scope, Long documentId) {}
    public record ConfirmationRequest(@NotNull UUID operationId) {}

    private final AssistantOperationService operations;

    public AssistantReindexConfirmationController(AssistantOperationService operations) {
        this.operations = operations;
    }

    @PostMapping("/reindex")
    public ResponseEntity<AssistantOperationService.Preview> prepare(
            @AuthenticationPrincipal CustomUserPrincipal actor, @Valid @RequestBody ProposalRequest request) {
        return privateResponse(operations.prepare(owner(actor), request.scope(), request.documentId()));
    }

    @GetMapping
    public ResponseEntity<List<AssistantOperationService.Preview>> latest(@AuthenticationPrincipal CustomUserPrincipal actor) {
        return privateResponse(operations.latest(owner(actor)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<AssistantOperationService.Preview> view(
            @AuthenticationPrincipal CustomUserPrincipal actor, @PathVariable UUID id) {
        return privateResponse(operations.apply(owner(actor), id, AssistantOperationService.Action.VIEW));
    }

    @PostMapping("/confirm")
    public ResponseEntity<AssistantOperationService.Preview> confirm(
            @AuthenticationPrincipal CustomUserPrincipal actor, @Valid @RequestBody ConfirmationRequest request) {
        return privateResponse(operations.apply(owner(actor), request.operationId(), AssistantOperationService.Action.CONFIRM));
    }

    @PostMapping("/cancel")
    public ResponseEntity<AssistantOperationService.Preview> cancel(
            @AuthenticationPrincipal CustomUserPrincipal actor, @Valid @RequestBody ConfirmationRequest request) {
        return privateResponse(operations.apply(owner(actor), request.operationId(), AssistantOperationService.Action.CANCEL));
    }

    private static long owner(CustomUserPrincipal actor) {
        if (actor == null) throw new AssistantFailure(401, "AUTH_REQUIRED", "Bạn cần đăng nhập để tiếp tục.");
        return actor.getId();
    }

    private static <T> ResponseEntity<T> privateResponse(T value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
