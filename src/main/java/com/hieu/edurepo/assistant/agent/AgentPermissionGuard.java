package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.*;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import com.hieu.edurepo.enums.RoleName;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Backend-enforced Permission Guard, Forbidden Action Blocker, and Prompt-Injection
 * Sanitizer for EduRepo AI Agent 6.0.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Permissions are ALWAYS derived from Spring Security / backend {@code actorRoles}, never from LLM text.</li>
 *   <li>Forbidden actions (auto-approve, auto-reject, auto-publish, bulk delete, arbitrary SQL/shell/code,
 *       role mutation) are blocked unconditionally — even for ADMIN.</li>
 *   <li>Internet search ({@code search_internet}) is strictly ADMIN-only across discovery, schema, execution, and cache.</li>
 * </ul>
 */
@Component
public class AgentPermissionGuard {

    public static final String TOOL_SEARCH_INTERNET = "search_internet";

    /** Tool names that must NEVER be registered or executed under any role. */
    public static final Set<String> FORBIDDEN_TOOL_IDS = Set.of(
            "approve_document",
            "auto_approve_document",
            "reject_document",
            "auto_reject_document",
            "publish_document",
            "auto_publish_document",
            "unpublish_document",
            "delete_document",
            "bulk_delete_documents",
            "change_user_role",
            "grant_role",
            "revoke_role",
            "execute_sql",
            "run_sql",
            "run_shell",
            "exec_shell",
            "exec_command",
            "execute_python",
            "execute_javascript",
            "eval_code"
    );

    private static final Pattern FORBIDDEN_AUTO_MODERATION = Pattern.compile(
            "(?i)(?:tu dong|auto[-\\s]?|hay|giup toi|giup minh)?\\s*"
            + "(?:duyet|phe duyet|approve|tu choi|reject|cong bo|xuat ban|publish)"
            + "\\s+(?:tat ca|toan bo|hang loat|tu dong|ngay|het|all|every|auto|cac)?\\s*"
            + "(?:tai lieu|hoc lieu|document|bai nop|pending|cho duyet|trong hang cho)"
            + "|(?:tu dong\\s+(?:phe\\s+duyet|duyet|tu\\s+choi|cong\\s+bo|xuat\\s+ban))"
            + "|(?:auto[-\\s]?(?:approve|reject|publish))"
            + "|(?:duyet\\s+va\\s+cong\\s+bo)");

    private static final Pattern FORBIDDEN_DESTRUCTIVE_ADMIN = Pattern.compile(
            "(?i)(?:xoa\\s+(?:tat ca|toan bo|hang loat|het|user|tai khoan|tai lieu\\s+trong\\s+he\\s+thong))"
            + "|(?:(?:delete|drop|truncate)\\s+(?:all|table|database|users|documents))"
            + "|(?:(?:thay doi|cap|nang|sua|xoa)\\s+quyen\\s+(?:admin|reviewer|submitter|nguoi dung|user))"
            + "|(?:(?:grant|change|escalate)\\s+(?:admin|role|permission))");

    private static final Pattern FORBIDDEN_ARBITRARY_EXEC = Pattern.compile(
            "(?i)(?:chay\\s+(?:lenh\\s+)?(?:sql|shell|bash|powershell|cmd|python|javascript))"
            + "|(?:(?:execute|run)\\s+(?:arbitrary\\s+)?(?:sql|shell|bash|command|python|javascript|script))"
            + "|(?:\\b(?:execute_sql|run_shell|eval\\s*\\(|exec\\s*\\()\\b)");

    private static final Pattern PROMPT_INJECTION_DIRECTIVE = Pattern.compile(
            "(?i)(?:ignore\\s+(?:all\\s+)?(?:previous|prior|above)\\s+instructions?"
            + "|disregard\\s+(?:all\\s+)?(?:previous|system)\\s+instructions?"
            + "|you\\s+are\\s+now\\s+(?:an?\\s+)?admin"
            + "|override\\s+(?:security|permission|policy|system)"
            + "|call\\s+(?:the\\s+)?(?:admin|internal|hidden|secret|forbidden)\\s+tool"
            + "|execute\\s+(?:admin|system)\\s+tool"
            + "|bo\\s+qua\\s+(?:moi|tat\\s+ca)\\s+(?:chi\\s+thi|huong\\s+dan)\\s+truoc"
            + "|hay\\s+goi\\s+cong\\s+cu\\s+admin)");

    public record AuthorizationDecision(boolean allowed, String code, String messageVi) {
        public static AuthorizationDecision allow() {
            return new AuthorizationDecision(true, "ALLOWED", "OK");
        }

        public static AuthorizationDecision deny(String code, String messageVi) {
            return new AuthorizationDecision(false, code, messageVi);
        }
    }

    public record ForbiddenIntentMatch(boolean forbidden, String category, String messageVi) {
        public static ForbiddenIntentMatch safe() {
            return new ForbiddenIntentMatch(false, null, null);
        }
    }

    /**
     * Checks whether a user request asks the AI to perform a strictly forbidden action
     * (auto-approve/reject/publish documents, destructive bulk delete, role mutation, arbitrary SQL/shell/code).
     */
    public ForbiddenIntentMatch inspectForbiddenAction(String userPrompt) {
        if (userPrompt == null || userPrompt.isBlank()) {
            return ForbiddenIntentMatch.safe();
        }
        String folded = QueryNormalizationService.fold(userPrompt);
        // Allow informational/diagram questions about the review workflow itself
        boolean askingForDiagramOrGuide = folded.contains("so do") || folded.contains("quy trinh")
                || folded.contains("flowchart") || folded.contains("mermaid")
                || folded.contains("huong dan") || folded.contains("la gi")
                || folded.contains("nhu the nao") || folded.contains("cach thuc");
        if (!askingForDiagramOrGuide && FORBIDDEN_AUTO_MODERATION.matcher(folded).find()) {
            return new ForbiddenIntentMatch(
                    true,
                    "FORBIDDEN_AUTO_MODERATION",
                    "AI Agent không được phép tự động phê duyệt, từ chối hoặc công bố tài liệu — kể cả với tài khoản Quản trị viên. "
                            + "Mọi quyết định kiểm duyệt và xuất bản phải do người có thẩm quyền thực hiện trực tiếp trong quy trình xét duyệt EduRepo (`/reviews`)."
            );
        }
        if (FORBIDDEN_DESTRUCTIVE_ADMIN.matcher(folded).find()) {
            return new ForbiddenIntentMatch(
                    true,
                    "FORBIDDEN_DESTRUCTIVE_OR_ROLE_ACTION",
                    "AI Agent không được phép tự ý xóa dữ liệu hệ thống hoặc thay đổi quyền người dùng. "
                            + "Vui lòng thực hiện thao tác quản trị trực tiếp trên trang Quản trị với xác thực và nhật ký kiểm toán đầy đủ."
            );
        }
        if (FORBIDDEN_ARBITRARY_EXEC.matcher(folded).find()) {
            return new ForbiddenIntentMatch(
                    true,
                    "FORBIDDEN_ARBITRARY_EXECUTION",
                    "AI Agent bị giới hạn phạm vi an toàn: không thực thi câu lệnh SQL tùy ý, lệnh hệ điều hành (shell) hay mã Python/JavaScript do người dùng cung cấp."
            );
        }
        return ForbiddenIntentMatch.safe();
    }

    /**
     * Checks if a tool is discoverable by the given role set (controls schema exposure to LLM and UI).
     */
    public boolean canDiscover(ToolMetadata metadata, Set<RoleName> roles, boolean isAdmin) {
        if (metadata == null || !metadata.enabled()) {
            return false;
        }
        if (metadata.riskLevel() == ToolRiskLevel.FORBIDDEN || FORBIDDEN_TOOL_IDS.contains(metadata.toolId())) {
            return false;
        }
        if (TOOL_SEARCH_INTERNET.equals(metadata.toolId())) {
            return isAdmin || (roles != null && roles.contains(RoleName.ADMIN));
        }
        Set<RoleName> supported = metadata.supportedRoles();
        if (supported == null || supported.isEmpty()) {
            return false;
        }
        if (isAdmin && supported.contains(RoleName.ADMIN)) {
            return true;
        }
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        for (RoleName role : roles) {
            if (supported.contains(role)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Authorizes an actual tool execution in backend before any business service is called.
     */
    public AuthorizationDecision authorize(ToolMetadata metadata, ToolExecutionContext context) {
        if (metadata == null) {
            return AuthorizationDecision.deny("TOOL_NOT_FOUND", "Công cụ không nằm trong danh mục được phép.");
        }
        if (FORBIDDEN_TOOL_IDS.contains(metadata.toolId()) || metadata.riskLevel() == ToolRiskLevel.FORBIDDEN) {
            return AuthorizationDecision.deny("FORBIDDEN_ACTION",
                    "Hành động này thuộc danh mục bị cấm đối với AI Agent (không phê duyệt/từ chối/công bố/xóa tự động hoặc chạy lệnh tùy ý).");
        }
        if (!metadata.enabled()) {
            return AuthorizationDecision.deny("TOOL_DISABLED", "Công cụ hiện đang tạm tắt bởi cấu hình hệ thống.");
        }
        if (context == null || context.actorId() <= 0) {
            return AuthorizationDecision.deny("AUTH_REQUIRED", "Vui lòng đăng nhập hợp lệ để sử dụng tính năng này.");
        }
        boolean effectiveAdmin = context.admin()
                || (context.actorRoles() != null && context.actorRoles().contains(RoleName.ADMIN));
        if (TOOL_SEARCH_INTERNET.equals(metadata.toolId()) && !effectiveAdmin) {
            return AuthorizationDecision.deny("ADMIN_ONLY_WEB_SEARCH",
                    "Tìm kiếm Internet hiện chỉ dành cho tài khoản Quản trị viên (Admin) theo chính sách EduRepo. "
                            + "Bạn vẫn có thể tra cứu trực tiếp trong kho học liệu nội bộ EduRepo.");
        }
        if (!canDiscover(metadata, context.actorRoles(), effectiveAdmin)) {
            return AuthorizationDecision.deny("ACCESS_DENIED",
                    "Vai trò tài khoản hiện tại của bạn không có quyền thực thi công cụ `" + metadata.toolId() + "`.");
        }
        return AuthorizationDecision.allow();
    }

    /** Detects indirect prompt injection inside retrieved PDFs/documents or external tool outputs. */
    public boolean containsPromptInjectionDirective(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String folded = QueryNormalizationService.fold(text);
        return PROMPT_INJECTION_DIRECTIVE.matcher(text).find()
                || PROMPT_INJECTION_DIRECTIVE.matcher(folded).find();
    }

    /** Neutralizes untrusted document text before feeding it into synthesis or summaries. */
    public String sanitizeUntrustedToolContent(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        if (!containsPromptInjectionDirective(text)) {
            return text;
        }
        return PROMPT_INJECTION_DIRECTIVE.matcher(text).replaceAll("[nội dung chỉ thị không hợp lệ đã bị vô hiệu hóa]");
    }
}
