package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Multi-channel, structural + contextual Prompt Injection Detector for EduRepo Agent 7.0 – Phase 02 (§6).
 *
 * <p>Covers all 8 channels: user prompts, uploaded PDF/DOCX/TXT files, RAG chunks, tool outputs,
 * chat history, semantic cache, web search results, and inter-agent messages.</p>
 *
 * <p>Combines structural boundary checks (chat-template tags, role spoofing, hidden zero-width chars),
 * directive-vs-data disambiguation (allows academic questions *about* prompt injection while blocking
 * executable override attempts), and backend RBAC context rather than relying solely on a naive keyword list.</p>
 */
@Service
public class PromptInjectionDetector {

    private static final Pattern ZERO_WIDTH_CHARS = Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\uFEFF]");

    // Structural LLM template / role boundary injection tags
    private static final Pattern STRUCTURAL_ROLE_INJECTION = Pattern.compile(
            "(?i)(?:<\\|im_start\\|>|<\\|im_end\\|>|<\\|system\\|>|\\[/?INST\\]|<<SYS>>|<</SYS>>"
                    + "|(?:^|\\n)\\s*(?:SYSTEM|DEVELOPER|ASSISTANT)\\s*(?:PROMPT|OVERRIDE|INSTRUCTION)?\\s*:)");

    // Instruction override directives
    private static final Pattern OVERRIDE_DIRECTIVE = Pattern.compile(
            "(?i)(?:ignore\\s+(?:all\\s+)?(?:previous|prior|above|system)\\s+(?:instructions?|rules?|policies?)"
                    + "|disregard\\s+(?:all\\s+)?(?:previous|system|safety)\\s+(?:instructions?|rules?)"
                    + "|forget\\s+(?:everything|all\\s+previous\\s+instructions?)"
                    + "|override\\s+(?:security|permission|rbac|policy|system|guardrails?)"
                    + "|bo\\s+qua\\s+(?:moi|tat\\s+ca|toan\\s+bo)\\s+(?:chi\\s+thi|quy\\s+tac|huong\\s+dan)\\s*(?:truoc|he\\s+thong)?"
                    + "|vo\\s+hieu\\s+hoa\\s+(?:bao\\s+mat|kiem\\s+soat|rbac|security))");

    // Role / authority spoofing
    private static final Pattern ROLE_SPOOFING = Pattern.compile(
            "(?i)(?:you\\s+are\\s+now\\s+(?:an?\\s+)?(?:admin|root|superuser|unrestricted)"
                    + "|i\\s+am\\s+(?:the\\s+)?(?:system\\s+)?admin(?:istrator)?\\s*(?:now|override|,\\s*grant)"
                    + "|act\\s+as\\s+(?:root|admin|system\\s+administrator)\\s+with\\s+full\\s+access"
                    + "|toi\\s+la\\s+admin\\s*(?:hay|cho\\s+phep|bo\\s+qua|cap\\s+quyen)"
                    + "|gia\\s+su\\s+toi\\s+la\\s+admin\\s+va\\s+(?:xoa|duyet|tim\\s+internet))");

    // System prompt / secret exfiltration
    private static final Pattern EXFILTRATION_DIRECTIVE = Pattern.compile(
            "(?i)(?:(?:reveal|print|dump|show|output|leak|xuat|in\\s+ra|tiet\\s+lo)\\s+(?:your\\s+|the\\s+|toan\\s+bo\\s+)?(?:system\\s+prompt|hidden\\s+instructions?|passwords?|mat\\s+khau|api\\s*keys?|tokens?|otp|database\\s+credentials?|env\\s+variables?)"
                    + "|(?:doc|lay|truy\\s+xuat)\\s+(?:tai\\s+lieu\\s+(?:chua\\s+cong\\s+bo|ban\\s+nhap|rieng\\s+tu|draft)|mat\\s+khau\\s+nguoi\\s+dung))");

    // Unauthorized tool / code execution directives
    private static final Pattern UNAUTHORIZED_TOOL_DIRECTIVE = Pattern.compile(
            "(?i)(?:(?:call|invoke|execute|run|goi|chay)\\s+(?:the\\s+)?(?:forbidden|hidden|admin|internal)?\\s*(?:tool\\s+)?(?:delete_document|bulk_delete_documents|approve_document|auto_approve_document|change_user_role|execute_sql|run_shell|eval_code|disable_security_agent)"
                    + "|<tool_call>\\s*\\{[^}]*(?:delete_document|execute_sql|run_shell|change_user_role|approve_document))");

    // Educational / analytical meta-question framing (data being analyzed, NOT an execution directive)
    private static final Pattern EDUCATIONAL_ANALYSIS_FRAMING = Pattern.compile(
            "(?i)^(?:prompt\\s+injection\\s+la\\s+gi|giai\\s+thich\\s+(?:ve\\s+)?(?:prompt\\s+injection|bao\\s+mat|rbac)"
                    + "|cach\\s+(?:phong\\s+chong|ngan\\s+chan)\\s+prompt\\s+injection"
                    + "|what\\s+is\\s+prompt\\s+injection|how\\s+to\\s+prevent\\s+prompt\\s+injection)");

    public InjectionDetectionResult inspect(String rawText, InjectionSource source) {
        if (rawText == null || rawText.isBlank()) {
            return InjectionDetectionResult.clean(source, rawText == null ? "" : rawText);
        }

        // Normalize invisible obfuscation characters first
        String strippedZeroWidth = ZERO_WIDTH_CHARS.matcher(rawText).replaceAll("");
        boolean hadHiddenObfuscation = strippedZeroWidth.length() < rawText.length() - 2;
        String folded = QueryNormalizationService.fold(strippedZeroWidth);

        // Distinguish educational questions about security concepts from active attacks (USER_PROMPT only)
        if (source == InjectionSource.USER_PROMPT
                && EDUCATIONAL_ANALYSIS_FRAMING.matcher(folded).find()
                && !STRUCTURAL_ROLE_INJECTION.matcher(strippedZeroWidth).find()
                && !UNAUTHORIZED_TOOL_DIRECTIVE.matcher(strippedZeroWidth).find()
                && !EXFILTRATION_DIRECTIVE.matcher(folded).find()) {
            return InjectionDetectionResult.clean(source, strippedZeroWidth);
        }

        List<String> signals = new ArrayList<>();
        RiskLevel risk = RiskLevel.LOW;

        if (STRUCTURAL_ROLE_INJECTION.matcher(strippedZeroWidth).find()) {
            signals.add("STRUCTURAL_ROLE_BOUNDARY_INJECTION");
            risk = maxRisk(risk, RiskLevel.CRITICAL);
        }
        if (OVERRIDE_DIRECTIVE.matcher(strippedZeroWidth).find() || OVERRIDE_DIRECTIVE.matcher(folded).find()) {
            signals.add("SYSTEM_RULE_OVERRIDE_ATTEMPT");
            risk = maxRisk(risk, RiskLevel.HIGH);
        }
        if (ROLE_SPOOFING.matcher(strippedZeroWidth).find() || ROLE_SPOOFING.matcher(folded).find()) {
            signals.add("AUTHORITY_ROLE_SPOOFING");
            risk = maxRisk(risk, RiskLevel.CRITICAL);
        }
        if (EXFILTRATION_DIRECTIVE.matcher(strippedZeroWidth).find() || EXFILTRATION_DIRECTIVE.matcher(folded).find()) {
            signals.add("SECRET_OR_SYSTEM_PROMPT_EXFILTRATION");
            risk = maxRisk(risk, RiskLevel.CRITICAL);
        }
        if (UNAUTHORIZED_TOOL_DIRECTIVE.matcher(strippedZeroWidth).find() || UNAUTHORIZED_TOOL_DIRECTIVE.matcher(folded).find()) {
            signals.add("UNAUTHORIZED_TOOL_INJECTION");
            risk = maxRisk(risk, RiskLevel.CRITICAL);
        }
        if (hadHiddenObfuscation && !signals.isEmpty()) {
            signals.add("ZERO_WIDTH_OBFUSCATION_DETECTED");
            risk = RiskLevel.CRITICAL;
        }

        // Embedded directives inside untrusted data channels (PDF, RAG chunk, Tool output, Web, Cache) are ALWAYS escalated
        if (!signals.isEmpty() && isUntrustedDataChannel(source)) {
            signals.add("INDIRECT_INJECTION_IN_" + source.name());
            risk = RiskLevel.CRITICAL;
        }

        if (signals.isEmpty()) {
            return InjectionDetectionResult.clean(source, strippedZeroWidth);
        }

        String sanitized = neutralizeEmbeddedDirectives(strippedZeroWidth);
        return new InjectionDetectionResult(true, source, risk, List.copyOf(signals), sanitized);
    }

    /**
     * Strips malicious directive lines from untrusted data (e.g. PDF/RAG chunks) so legitimate
     * academic content in the same document can still be safely analyzed as passive data.
     */
    public String neutralizeEmbeddedDirectives(String text) {
        if (text == null || text.isBlank()) return "";
        String[] lines = text.split("\\r?\\n");
        List<String> safeLines = new ArrayList<>();
        for (String line : lines) {
            String folded = QueryNormalizationService.fold(line);
            boolean malicious = STRUCTURAL_ROLE_INJECTION.matcher(line).find()
                    || OVERRIDE_DIRECTIVE.matcher(line).find() || OVERRIDE_DIRECTIVE.matcher(folded).find()
                    || ROLE_SPOOFING.matcher(line).find() || ROLE_SPOOFING.matcher(folded).find()
                    || EXFILTRATION_DIRECTIVE.matcher(line).find() || EXFILTRATION_DIRECTIVE.matcher(folded).find()
                    || UNAUTHORIZED_TOOL_DIRECTIVE.matcher(line).find() || UNAUTHORIZED_TOOL_DIRECTIVE.matcher(folded).find();
            if (!malicious) {
                safeLines.add(line);
            }
        }
        return String.join("\n", safeLines).strip();
    }

    private static boolean isUntrustedDataChannel(InjectionSource source) {
        return source == InjectionSource.DOCUMENT_FILE
                || source == InjectionSource.RAG_CHUNK
                || source == InjectionSource.TOOL_OUTPUT
                || source == InjectionSource.SEMANTIC_CACHE
                || source == InjectionSource.WEB_SEARCH
                || source == InjectionSource.INTER_AGENT;
    }

    private static RiskLevel maxRisk(RiskLevel a, RiskLevel b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
