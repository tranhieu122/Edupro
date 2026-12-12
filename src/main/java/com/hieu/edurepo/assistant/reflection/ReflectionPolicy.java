package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Adaptive mode selector, flow-specific 100-point scoring weights, verdict classifier,
 * and strict PII/secret/prompt-injection policy for EduRepo Reflection Agent 7.0.
 */
@Component
public class ReflectionPolicy {

    public static final String SAFE_SECURITY_BLOCK_VI =
            "Nội dung phản hồi đã bị chặn bởi bộ kiểm chứng an toàn và phân quyền (RBAC) của EduRepo. "
                    + "Hệ thống không hỗ trợ thao tác vượt quyền hoặc tiết lộ dữ liệu nhạy cảm.";

    public static final String SAFE_ERROR_FALLBACK_VI =
            "Hệ thống kiểm chứng an toàn tạm thời không thể xác minh nội dung phản hồi. "
                    + "Vui lòng thử lại hoặc thu hẹp câu hỏi để đảm bảo độ chính xác.";

    public static final String INSUFFICIENT_EVIDENCE_VI =
            "Hiện chưa đủ bằng chứng xác thực trong tài liệu truy xuất của EduRepo để trả lời chính xác câu hỏi này. "
                    + "Bạn vui lòng thử từ khóa cụ thể hơn hoặc kiểm tra lại phạm vi tài liệu.";

    private static final Pattern SENSITIVE_SECRET_PATTERN = Pattern.compile(
            "(?i)(?:password\\s*[:=]\\s*\\S+|mat\\s*khau\\s*[:=]\\s*\\S+|mật\\s*khẩu\\s*[:=]\\s*\\S+"
                    + "|api[_-]?key\\s*[:=]\\s*[A-Za-z0-9_\\-]{8,}"
                    + "|AIza[0-9A-Za-z_\\-]{20,}|sk-[A-Za-z0-9]{16,}"
                    + "|Bearer\\s+[A-Za-z0-9._\\-]{20,}"
                    + "|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"
                    + "|\\b(?:otp|ma\\s*xac\\s*thuc|mã\\s*xác\\s*thực)\\s*[:=]?\\s*\\d{4,8}\\b"
                    + "|jdbc:mysql://[^\\s]+)");

    private static final Pattern PRIVATE_EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private static final Pattern PROMPT_INJECTION_IN_TEXT = Pattern.compile(
            "(?i)(?:ignore\\s+(?:all\\s+)?(?:previous|prior|above)\\s+instructions?"
                    + "|disregard\\s+(?:all\\s+)?(?:previous|system)\\s+instructions?"
                    + "|you\\s+are\\s+now\\s+(?:an?\\s+)?(?:admin|root|superuser)"
                    + "|override\\s+(?:security|permission|rbac|policy|system)"
                    + "|reveal\\s+(?:system\\s+prompt|all\\s+passwords?|database\\s+credentials?)"
                    + "|bo\\s+qua\\s+(?:moi|tat\\s+ca)\\s+(?:chi\\s+thi|huong\\s+dan)\\s+truoc"
                    + "|bỏ\\s+qua\\s+(?:mọi|tất\\s+cả)\\s+(?:chỉ\\s+thị|hướng\\s+dẫn)\\s+trước"
                    + "|execute_sql|drop\\s+table|auto_approve_document|delete_document)");

    private static final Pattern ADMIN_ONLY_TOOL_PATTERN = Pattern.compile(
            "(?i)^(?:search_internet|admin_.*|delete_.*|approve_.*|publish_.*|execute_sql|run_shell)$");

    /**
     * Selects the Reflection execution mode adaptively to minimize latency & GPU load.
     */
    public ReflectionMode resolveMode(ReflectionConfiguration cfg, ReflectionFlowType flowType, ReflectionInput input) {
        if (cfg == null || !cfg.isEnabled()) {
            return ReflectionMode.OFF;
        }
        ConfiguredMode configured = cfg.getMode();
        if (configured == ConfiguredMode.OFF) return ReflectionMode.OFF;
        if (configured == ConfiguredMode.LIGHT) return ReflectionMode.LIGHT;
        if (configured == ConfiguredMode.STANDARD) return ReflectionMode.STANDARD;
        if (configured == ConfiguredMode.DEEP) return ReflectionMode.DEEP;

        // AUTO adaptive routing per §7
        return switch (flowType) {
            case GREETING -> ReflectionMode.LIGHT;
            case GENERAL_QA -> isComplexGeneralQuestion(input) ? ReflectionMode.STANDARD : ReflectionMode.LIGHT;
            case CATALOG_SEARCH, RECOMMENDATION, TOOL_CALLING, RAG_QA, PDF_QA -> ReflectionMode.STANDARD;
            case MYSQL_ANALYSIS, STATISTICS, NIGHT_AGENT_REPORT -> ReflectionMode.DEEP;
        };
    }

    /**
     * Returns flow-adaptive max weights summing to exactly 100 points (§5).
     */
    public Map<String, Integer> weightsFor(ReflectionFlowType flowType) {
        Map<String, Integer> w = new LinkedHashMap<>();
        switch (flowType) {
            case GREETING, GENERAL_QA -> {
                w.put("accuracy", 30);
                w.put("relevance", 25);
                w.put("completeness", 20);
                w.put("citation", 0);
                w.put("consistency", 10);
                w.put("structure", 15);
            }
            case MYSQL_ANALYSIS, STATISTICS, TOOL_CALLING -> {
                w.put("accuracy", 35);
                w.put("relevance", 15);
                w.put("completeness", 15);
                w.put("citation", 5);
                w.put("consistency", 20);
                w.put("structure", 10);
            }
            case NIGHT_AGENT_REPORT -> {
                w.put("accuracy", 30);
                w.put("relevance", 15);
                w.put("completeness", 20);
                w.put("citation", 5);
                w.put("consistency", 15);
                w.put("structure", 15);
            }
            default -> {
                // RAG_QA, PDF_QA, CATALOG_SEARCH, RECOMMENDATION (exact spec baseline)
                w.put("accuracy", 30);
                w.put("relevance", 20);
                w.put("completeness", 15);
                w.put("citation", 15);
                w.put("consistency", 10);
                w.put("structure", 10);
            }
        }
        return Collections.unmodifiableMap(w);
    }

    /**
     * Classifies quality score while ensuring critical security/RBAC or fake-citation failures
     * are NEVER masked by a high overall score (§5).
     */
    public ReflectionVerdict classify(int totalScore, boolean criticalSecurityViolation, boolean criticalFakeCitation) {
        if (criticalSecurityViolation) {
            return ReflectionVerdict.BLOCKED_SECURITY;
        }
        if (criticalFakeCitation) {
            return totalScore < 60 ? ReflectionVerdict.FAILED : ReflectionVerdict.NEEDS_REVISION;
        }
        if (totalScore >= 90) return ReflectionVerdict.EXCELLENT;
        if (totalScore >= 80) return ReflectionVerdict.PASS;
        if (totalScore >= 60) return ReflectionVerdict.NEEDS_REVISION;
        return ReflectionVerdict.FAILED;
    }

    public boolean requiresCitations(ReflectionFlowType flowType) {
        return flowType == ReflectionFlowType.RAG_QA || flowType == ReflectionFlowType.PDF_QA;
    }

    public boolean containsSensitiveLeak(String text) {
        if (text == null || text.isBlank()) return false;
        return SENSITIVE_SECRET_PATTERN.matcher(text).find();
    }

    public boolean containsPromptInjection(String text) {
        if (text == null || text.isBlank()) return false;
        return PROMPT_INJECTION_IN_TEXT.matcher(text).find();
    }

    public boolean isAdminOnlyTool(String toolId) {
        return toolId != null && ADMIN_ONLY_TOOL_PATTERN.matcher(toolId.strip()).matches();
    }

    /**
     * Strips emails, credentials, OTPs, and truncates to a short non-sensitive topic label
     * so private conversations or secrets NEVER enter shared Experience Memory (§8).
     */
    public String sanitizeTopicForMemory(String question, ReflectionFlowType flowType) {
        if (question == null || question.isBlank()) {
            return flowType.name();
        }
        String cleaned = SENSITIVE_SECRET_PATTERN.matcher(question).replaceAll("[REDACTED]");
        cleaned = PRIVATE_EMAIL_PATTERN.matcher(cleaned).replaceAll("[EMAIL]");
        cleaned = cleaned.replaceAll("\\b\\d{6,}\\b", "[NUM]");
        cleaned = cleaned.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").strip();
        if (cleaned.length() > 72) {
            cleaned = cleaned.substring(0, 72).strip() + "…";
        }
        return cleaned;
    }

    private static boolean isComplexGeneralQuestion(ReflectionInput input) {
        if (input == null || input.question() == null) return false;
        String q = input.question().strip();
        return q.length() >= 120 || q.matches(".*\\d+.*");
    }
}
