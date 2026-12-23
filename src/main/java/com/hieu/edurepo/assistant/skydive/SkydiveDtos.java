package com.hieu.edurepo.assistant.skydive;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request/response contracts for EduRepo Skydive Co-Pilot (In-App Action Agent & UI Inspector).
 */
public final class SkydiveDtos {
    private SkydiveDtos() {
    }

    public record ActionTarget(
            String ref,
            String tag,
            String text,
            String href,
            String name,
            String placeholder,
            String ariaLabel
    ) {
    }

    public record PageSnapshot(
            String path,
            String title,
            String query,
            List<String> headings,
            List<ActionTarget> targets,
            List<String> visibleIssues
    ) {
    }

    public record PlanRequest(
            @NotBlank(message = "Vui lòng nhập yêu cầu cho Skydive.")
            @Size(max = 1200, message = "Yêu cầu quá dài (tối đa 1200 ký tự).")
            String instruction,
            PageSnapshot page,
            Boolean readOnly
    ) {
    }

    public record SkydiveStep(
            String id,
            String type,
            String label,
            String detail,
            String selector,
            String targetRef,
            String url,
            String value,
            boolean requiresConfirm
    ) {
    }

    public record PlanResponse(
            boolean ok,
            String goal,
            String summary,
            String mode,
            boolean requiresPermission,
            List<SkydiveStep> steps,
            List<String> notes
    ) {
    }

    public record RecentTurn(
            String instruction,
            String action,
            String outcome,
            String url
    ) {
    }

    public record UnderstandRequest(
            @NotBlank(message = "Vui lòng nhập yêu cầu cho Skydive.")
            @Size(max = 1200, message = "Yêu cầu quá dài (tối đa 1200 ký tự).")
            String utterance,
            PageSnapshot page,
            String mode,
            boolean browserSessionActive,
            List<RecentTurn> recentTurns
    ) {
    }

    public record UnderstandResponse(
            boolean ok,
            String decision,
            double confidence,
            String reasoning,
            String normalizedInstruction,
            String targetMode,
            String chatQuestion,
            boolean explicitChatRequest,
            PlanResponse plan,
            String reply
    ) {
    }
}
