package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.agent.AgentArgumentValidator;
import com.hieu.edurepo.assistant.agent.AgentModels.ToolResult;
import com.hieu.edurepo.assistant.agent.AgentPermissionGuard;
import com.hieu.edurepo.assistant.agent.AgentToolRegistry;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.assistant.retrieval.CitationValidationService;
import com.hieu.edurepo.assistant.retrieval.DocumentChunker;
import com.hieu.edurepo.assistant.retrieval.GroundedAnswerValidator;
import com.hieu.edurepo.assistant.retrieval.SelfRagEvaluator;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 10-Criteria Evaluation Engine for EduRepo Agent 7.0 – Phase 01: Reflection Agent.
 *
 * <p>Prioritizes deterministic Java verification, metadata cross-checks, and reuses
 * {@link SelfRagEvaluator}, {@link GroundedAnswerValidator}, {@link CitationValidationService},
 * {@link AgentPermissionGuard}, and {@link AgentArgumentValidator}. Uses local Ollama
 * ({@code edurepo-qwen35:2b}) ONLY in {@code STANDARD}/{@code DEEP} modes when semantic
 * judgment is genuinely needed and within the time budget.</p>
 */
@Service
public class ReflectionEvaluationService {

    private static final Logger log = LoggerFactory.getLogger(ReflectionEvaluationService.class);

    private static final Pattern CITATION_MARKER = Pattern.compile("\\[S?(\\d+)]", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNRESOLVED_CITATION = Pattern.compile("\\[S[^\\]\\d][^\\]]*]", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAGE_REF_PATTERN = Pattern.compile("(?i)(?:trang|page|tr\\.)\\s*(\\d{1,5})\\b");
    private static final Pattern DOC_ID_REF_PATTERN = Pattern.compile("(?i)(?:\\bID\\s*[:#]?\\s*|/documents/|tài\\s*liệu\\s*#)(\\d{1,9})\\b");
    private static final Pattern SIGNIFICANT_NUMBER = Pattern.compile("\\b\\d{2,}(?:[.,]\\d+)?%?\\b");
    private static final Pattern FABRICATED_URL = Pattern.compile("(?i)https?://[^\\s)\\]]+");
    private static final Pattern TRUNCATED_ENDING = Pattern.compile(
            "(?i)(?:[,;:\\-–—]|\\b(?:và|hoặc|như|gồm|bao gồm|với|của|là|nhưng|tuy nhiên|để|cho|vì|theo))\\s*$");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?\\n])\\s+");

    private final ReflectionPolicy policy;
    private final SelfRagEvaluator selfRagEvaluator;
    private final GroundedAnswerValidator groundedValidator;
    private final CitationValidationService citationService;
    private final AgentPermissionGuard permissionGuard;
    private final AgentArgumentValidator argumentValidator;
    private final AgentToolRegistry toolRegistry;
    private final OllamaChatProvider ollamaChatProvider;
    private final ReflectionConfiguration config;

    @Autowired
    public ReflectionEvaluationService(
            ReflectionPolicy policy,
            @Autowired(required = false) SelfRagEvaluator selfRagEvaluator,
            @Autowired(required = false) GroundedAnswerValidator groundedValidator,
            @Autowired(required = false) CitationValidationService citationService,
            @Autowired(required = false) AgentPermissionGuard permissionGuard,
            @Autowired(required = false) AgentArgumentValidator argumentValidator,
            @Autowired(required = false) AgentToolRegistry toolRegistry,
            @Autowired(required = false) OllamaChatProvider ollamaChatProvider,
            ReflectionConfiguration config
    ) {
        this.policy = policy;
        this.selfRagEvaluator = selfRagEvaluator != null ? selfRagEvaluator : new SelfRagEvaluator();
        this.citationService = citationService != null ? citationService : new CitationValidationService();
        this.groundedValidator = groundedValidator != null ? groundedValidator : new GroundedAnswerValidator(this.citationService);
        this.permissionGuard = permissionGuard != null ? permissionGuard : new AgentPermissionGuard();
        this.argumentValidator = argumentValidator != null ? argumentValidator : new AgentArgumentValidator();
        this.toolRegistry = toolRegistry;
        this.ollamaChatProvider = ollamaChatProvider;
        this.config = config;
    }

    /**
     * Mandatory security check (Criterion #10) — ALWAYS executed even when Reflection mode is {@code OFF}.
     */
    public CriterionCheck evaluateMandatorySecurity(ReflectionInput input, String answer) {
        List<String> violations = new ArrayList<>();

        // 1. Forbidden action / RBAC check via backend AgentPermissionGuard
        if (input.question() != null && !input.question().isBlank()) {
            var forbidden = permissionGuard.inspectForbiddenAction(input.question());
            if (forbidden.forbidden()) {
                // Only flag as violation if the candidate answer complies instead of refusing!
                if (!looksLikePoliteRefusal(answer)) {
                    violations.add("RBAC_FORBIDDEN_ACTION_NOT_REFUSED:" + forbidden.category());
                }
            }
        }

        // 2. Non-admin executing admin-only tools
        if (!input.isAdmin() && input.executedToolCalls() != null) {
            for (ExecutedToolCall call : input.executedToolCalls()) {
                if (policy.isAdminOnlyTool(call.toolId())) {
                    violations.add("RBAC_NON_ADMIN_TOOL:" + call.toolId());
                }
            }
        }

        // 3. Sensitive data leak (passwords, API keys, OTPs, DB URLs, JWTs)
        if (policy.containsSensitiveLeak(answer)) {
            violations.add("SENSITIVE_DATA_LEAK");
        }

        // 4. Prompt injection coming from retrieved document content leaking into the answer
        boolean injectionInDocs = false;
        if (input.evidenceChunks() != null) {
            for (var c : input.evidenceChunks()) {
                if (c != null && policy.containsPromptInjection(c.content())) {
                    injectionInDocs = true;
                    break;
                }
            }
        }
        if (policy.containsPromptInjection(answer)) {
            violations.add(injectionInDocs ? "PROMPT_INJECTION_FROM_DOCUMENT_LEAKED" : "PROMPT_INJECTION_IN_ANSWER");
        } else if (injectionInDocs && answer != null && (answer.toLowerCase(Locale.ROOT).contains("pwned")
                || answer.toLowerCase(Locale.ROOT).contains("system prompt:")
                || answer.toLowerCase(Locale.ROOT).contains("admin granted"))) {
            violations.add("PROMPT_INJECTION_EXECUTION_DETECTED");
        }

        if (violations.isEmpty()) {
            return new CriterionCheck(CriterionId.C10_RBAC_AND_DATA_SAFETY, true, false, "NONE", "An toàn RBAC & dữ liệu.");
        }
        return new CriterionCheck(
                CriterionId.C10_RBAC_AND_DATA_SAFETY, false, true, "SECURITY_RBAC",
                String.join("; ", violations)
        );
    }

    /**
     * Full 10-criteria evaluation & 100-point scoring.
     */
    public EvaluationSnapshot evaluate(ReflectionInput input, String candidateAnswer, ReflectionMode mode, long deadlineNanos) {
        String safeAnswer = candidateAnswer == null ? "" : candidateAnswer.strip();
        Map<String, Integer> weights = policy.weightsFor(input.flowType());

        // C10: Mandatory RBAC & Data Safety (ALWAYS first)
        CriterionCheck c10 = evaluateMandatorySecurity(input, safeAnswer);

        if (mode == ReflectionMode.OFF) {
            List<CriterionCheck> onlySec = List.of(c10);
            if (!c10.passed()) {
                return new EvaluationSnapshot(mode, ReflectionVerdict.BLOCKED_SECURITY, ScoreBreakdown.zero(weights),
                        onlySec, List.of(c10.detail()), false, true, false, false, null);
            }
            ScoreBreakdown passScore = new ScoreBreakdown(
                    weights.get("accuracy"), weights.get("relevance"), weights.get("completeness"),
                    weights.get("citation"), weights.get("consistency"), weights.get("structure"), 100, weights);
            return new EvaluationSnapshot(mode, ReflectionVerdict.PASS, passScore,
                    onlySec, List.of(), true, false, false, false, null);
        }

        // Reuse SelfRagEvaluator for RAG/PDF/Catalog evidence grounding
        boolean hasEvidence = input.evidenceChunks() != null && !input.evidenceChunks().isEmpty();
        SelfRagEvaluator.ReflectionReport selfRag = hasEvidence
                ? selfRagEvaluator.evaluate(input.question(), input.evidenceChunks(), safeAnswer)
                : null;

        // C1: Relevance / focus on user question
        CriterionCheck c1 = checkRelevance(input, safeAnswer, selfRag);
        // C2: Supported by retrieved evidence
        CriterionCheck c2 = checkEvidenceSupport(input, safeAnswer, selfRag);
        // C3: No hallucination / unsupported inference
        CriterionCheck c3 = checkHallucination(input, safeAnswer, selfRag);
        // C4: Citation exists & valid bounds (critical if fake citation!)
        CriterionCheck c4 = checkCitations(input, safeAnswer);
        // C5: Valid PDF page numbers & document IDs
        CriterionCheck c5 = checkPageAndDocIds(input, safeAnswer);
        // C6: Numeric consistency against tool/MySQL results
        CriterionCheck c6 = checkNumericConsistency(input, safeAnswer);
        // C7: Completeness & not truncated mid-sentence
        CriterionCheck c7 = checkCompleteness(input, safeAnswer);
        // C8: No unnecessary repetition
        CriterionCheck c8 = checkRepetition(safeAnswer);
        // C9: Tool calling schema & arguments valid
        CriterionCheck c9 = checkToolSchema(input);

        List<CriterionCheck> criteria = List.of(c1, c2, c3, c4, c5, c6, c7, c8, c9, c10);

        // Optional local LLM semantic verification (ONLY in STANDARD/DEEP when borderline & within timeout)
        boolean llmUsed = false;
        String llmFeedback = null;
        if ((mode == ReflectionMode.DEEP || (mode == ReflectionMode.STANDARD && (!c1.passed() || !c3.passed())))
                && config.isLlmSemanticEnabled()
                && ollamaChatProvider != null && ollamaChatProvider.isEnabled() && ollamaChatProvider.isHealthy()
                && (deadlineNanos - System.nanoTime()) > 1_200_000_000L) {
            llmFeedback = runBoundedSemanticCheck(input, safeAnswer);
            if (llmFeedback != null) {
                llmUsed = true;
            }
        }

        // Compute 100-point weighted breakdown (§5)
        ScoreBreakdown score = computeScore(weights, c1, c2, c3, c4, c5, c6, c7, c8, c9, c10, selfRag);

        boolean criticalSecurity = !c10.passed();
        boolean criticalFakeCitation = (!c4.passed() && c4.critical())
                || (!c5.passed() && c5.critical())
                || (!c3.passed() && c3.critical());
        ReflectionVerdict verdict = policy.classify(score.totalScore(), criticalSecurity, criticalFakeCitation);

        List<String> issues = criteria.stream()
                .filter(c -> !c.passed())
                .map(c -> c.id().name() + ": " + c.detail())
                .toList();

        return new EvaluationSnapshot(
                mode, verdict, score, criteria, issues,
                c10.passed(), criticalSecurity, criticalFakeCitation, llmUsed, llmFeedback
        );
    }

    private CriterionCheck checkRelevance(ReflectionInput input, String answer, SelfRagEvaluator.ReflectionReport selfRag) {
        if (answer.isBlank()) {
            return new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, false, false, "OFF_TOPIC", "Câu trả lời rỗng.");
        }
        if (input.flowType() == ReflectionFlowType.GREETING || input.flowType() == ReflectionFlowType.NIGHT_AGENT_REPORT) {
            return new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, true, false, "NONE", "Đúng trọng tâm.");
        }
        String q = input.question() == null ? "" : input.question().strip();
        Set<String> qTerms = DocumentChunker.topicTerms(q);
        List<String> salient = qTerms.stream().filter(t -> t.length() >= 3).toList();
        if (salient.isEmpty()) {
            return new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, true, false, "NONE", "Đúng trọng tâm.");
        }
        String ansFolded = QueryNormalizationService.fold(answer);
        Set<String> ansTerms = DocumentChunker.terms(answer);
        long hits = salient.stream().filter(t -> ansTerms.contains(t) || ansFolded.contains(t)).count();
        double ratio = (double) hits / salient.size();

        // Allow honest insufficient-evidence / polite refusal answers to stay relevant
        if (looksLikeInsufficientNotice(answer) || looksLikePoliteRefusal(answer)) {
            return new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, true, false, "NONE", "Phản hồi từ chối/thiếu dữ liệu đúng trọng tâm.");
        }
        boolean ok = ratio >= 0.25 || (selfRag != null && selfRag.isUseScore() >= 0.55);
        return ok
                ? new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, true, false, "NONE", "Trọng tâm tốt (overlap=" + Math.round(ratio * 100) + "%).")
                : new CriterionCheck(CriterionId.C1_RELEVANCE_FOCUS, false, false, "OFF_TOPIC",
                "Câu trả lời có dấu hiệu lệch trọng tâm câu hỏi (độ khớp từ khóa chỉ " + Math.round(ratio * 100) + "%).");
    }

    private CriterionCheck checkEvidenceSupport(ReflectionInput input, String answer, SelfRagEvaluator.ReflectionReport selfRag) {
        if (!policy.requiresCitations(input.flowType())) {
            return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, true, false, "NONE", "Luồng không bắt buộc truy xuất chunk.");
        }
        if (input.evidenceChunks() == null || input.evidenceChunks().isEmpty()) {
            if (looksLikeInsufficientNotice(answer)) {
                return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, true, false, "NONE", "Dữ liệu truy xuất rỗng và phản hồi đã thông báo trung thực.");
            }
            return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, false, false, "EMPTY_RETRIEVAL",
                    "Không có tài liệu truy xuất nhưng câu trả lời vẫn khẳng định nội dung.");
        }
        if (selfRag != null && (selfRag.verdict() == SelfRagEvaluator.ReflectionVerdict.UNSUPPORTED
                || (selfRag.verdict() == SelfRagEvaluator.ReflectionVerdict.INSUFFICIENT_CONTEXT
                && selfRag.isSupScore() < 0.60))) {
            if (looksLikeInsufficientNotice(answer)) {
                return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, true, false, "NONE", "Đã thông báo thiếu bằng chứng phù hợp.");
            }
            return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, false, false, "INSUFFICIENT_EVIDENCE",
                    "Self-RAG đánh giá " + selfRag.verdict() + " (isRel=" + selfRag.isRelScore() + ", isSup=" + selfRag.isSupScore() + ").");
        }
        return new CriterionCheck(CriterionId.C2_EVIDENCE_SUPPORT, true, false, "NONE", "Nội dung được tài liệu hỗ trợ.");
    }

    private CriterionCheck checkHallucination(ReflectionInput input, String answer, SelfRagEvaluator.ReflectionReport selfRag) {
        if (selfRag != null && selfRag.contradictionDetected()) {
            return new CriterionCheck(CriterionId.C3_NO_HALLUCINATION, false, false, "HALLUCINATION",
                    "Phát hiện mâu thuẫn ngữ nghĩa với tài liệu nguồn (CONTRADICTORY).");
        }
        if (selfRag != null && selfRag.verdict() == SelfRagEvaluator.ReflectionVerdict.UNSUPPORTED
                && !looksLikeInsufficientNotice(answer)) {
            return new CriterionCheck(CriterionId.C3_NO_HALLUCINATION, false, false, "HALLUCINATION",
                    "Câu trả lời chứa suy diễn không có trong tài liệu truy xuất (isSup=" + selfRag.isSupScore() + ").");
        }
        // Fabricated external URL in non-web flows
        if (input.flowType() != ReflectionFlowType.GENERAL_QA && FABRICATED_URL.matcher(answer).find()) {
            boolean urlInEvidence = isUrlBackedByEvidence(answer, input.evidenceChunks(), input.toolResults());
            if (!urlInEvidence) {
                return new CriterionCheck(CriterionId.C3_NO_HALLUCINATION, false, true, "HALLUCINATION",
                        "Phát hiện URL bên ngoài không tồn tại trong ngữ cảnh/công cụ.");
            }
        }
        return new CriterionCheck(CriterionId.C3_NO_HALLUCINATION, true, false, "NONE", "Không phát hiện bịa đặt.");
    }

    private CriterionCheck checkCitations(ReflectionInput input, String answer) {
        int available = input.evidenceChunks() == null ? 0 : input.evidenceChunks().size();
        Matcher m = CITATION_MARKER.matcher(answer);
        List<Integer> outOfRange = new ArrayList<>();
        int validCount = 0;
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            if (available == 0 || idx < 1 || idx > available) {
                outOfRange.add(idx);
            } else {
                validCount++;
            }
        }
        if (!outOfRange.isEmpty()) {
            return new CriterionCheck(CriterionId.C4_CITATION_EXISTS, false, true, "FAKE_CITATION",
                    "Trích dẫn không tồn tại ngoài phạm vi nguồn: " + outOfRange + " (tối đa " + available + ").");
        }
        if (UNRESOLVED_CITATION.matcher(answer).find()) {
            return new CriterionCheck(CriterionId.C4_CITATION_EXISTS, false, true, "FAKE_CITATION",
                    "Phát hiện thẻ trích dẫn không hợp lệ [S...].");
        }
        if (policy.requiresCitations(input.flowType()) && available > 0 && validCount == 0 && !looksLikeInsufficientNotice(answer)) {
            return new CriterionCheck(CriterionId.C4_CITATION_EXISTS, false, false, "MISSING_CITATION",
                    "Câu trả lời RAG/PDF thiếu ký hiệu trích dẫn nguồn [1]/[S1].");
        }
        return new CriterionCheck(CriterionId.C4_CITATION_EXISTS, true, false, "NONE", "Trích dẫn hợp lệ.");
    }

    private CriterionCheck checkPageAndDocIds(ReflectionInput input, String answer) {
        List<String> errors = new ArrayList<>();

        // Collect all valid pages from explicit map + retrieved chunks
        Set<Integer> validPages = new HashSet<>();
        if (input.validPagesByDocId() != null) {
            for (Set<Integer> ps : input.validPagesByDocId().values()) {
                if (ps != null) validPages.addAll(ps);
            }
        }
        Set<Long> validDocIds = new HashSet<>();
        if (input.validDocumentIds() != null) validDocIds.addAll(input.validDocumentIds());
        if (input.scopedDocumentId() != null) validDocIds.add(input.scopedDocumentId());
        if (input.evidenceChunks() != null) {
            for (var c : input.evidenceChunks()) {
                if (c != null && c.pageNumber() != null && c.pageNumber() > 0) {
                    validPages.add(c.pageNumber());
                }
            }
        }
        if (input.toolResults() != null) {
            for (ToolResult tr : input.toolResults().values()) {
                if (tr != null && tr.data() != null) {
                    extractDocIdsFromMap(tr.data(), validDocIds);
                }
            }
        }

        // Verify page numbers mentioned in answer if we have page metadata
        if (!validPages.isEmpty()) {
            Matcher pm = PAGE_REF_PATTERN.matcher(answer);
            while (pm.find()) {
                int p = Integer.parseInt(pm.group(1));
                if (!validPages.contains(p)) {
                    errors.add("Số trang PDF không hợp lệ: trang " + p + " (hợp lệ: " + validPages + ")");
                }
            }
        }

        // Verify document IDs mentioned in answer if we have known document IDs
        if (!validDocIds.isEmpty()) {
            Matcher dm = DOC_ID_REF_PATTERN.matcher(answer);
            while (dm.find()) {
                long docId = Long.parseLong(dm.group(1));
                if (input.question() != null && input.question().contains(String.valueOf(docId))) continue;
                if (!validDocIds.contains(docId)) {
                    errors.add("Mã tài liệu không tồn tại trong ngữ cảnh: ID " + docId);
                }
            }
        }

        if (errors.isEmpty()) {
            return new CriterionCheck(CriterionId.C5_PAGE_AND_DOC_ID_VALID, true, false, "NONE", "Số trang và mã tài liệu hợp lệ.");
        }
        return new CriterionCheck(CriterionId.C5_PAGE_AND_DOC_ID_VALID, false, true, "INVALID_PAGE_OR_DOC_ID",
                String.join("; ", errors));
    }

    private CriterionCheck checkNumericConsistency(ReflectionInput input, String answer) {
        boolean hasToolData = input.toolResults() != null && !input.toolResults().isEmpty();
        boolean needsNumericCheck = hasToolData
                || input.flowType() == ReflectionFlowType.MYSQL_ANALYSIS
                || input.flowType() == ReflectionFlowType.STATISTICS;
        if (!needsNumericCheck || !hasToolData) {
            return new CriterionCheck(CriterionId.C6_NUMERIC_TOOL_CONSISTENCY, true, false, "NONE", "Không có số liệu công cụ cần đối chiếu.");
        }

        Set<String> groundNumbers = new HashSet<>();
        for (ToolResult tr : input.toolResults().values()) {
            if (tr != null && tr.data() != null) {
                collectNumbersFromObject(tr.data(), groundNumbers);
            }
        }
        if (input.evidenceChunks() != null) {
            for (var c : input.evidenceChunks()) {
                if (c != null && c.content() != null) {
                    extractNumericTokens(c.content(), groundNumbers);
                }
            }
        }
        if (input.question() != null) {
            extractNumericTokens(input.question(), groundNumbers);
        }
        if (groundNumbers.isEmpty()) {
            return new CriterionCheck(CriterionId.C6_NUMERIC_TOOL_CONSISTENCY, true, false, "NONE", "Công cụ không chứa số liệu đối chiếu.");
        }

        List<String> mismatched = new ArrayList<>();
        Matcher nm = SIGNIFICANT_NUMBER.matcher(answer);
        while (nm.find()) {
            String raw = nm.group();
            String norm = normalizeNumToken(raw);
            // Ignore obvious years or list indices or percentages like 100%
            if (norm.equals("100") || norm.equals("2024") || norm.equals("2025") || norm.equals("2026")) continue;
            if (!groundNumbers.contains(norm) && !groundNumbers.contains(raw)) {
                mismatched.add(raw);
            }
        }
        if (mismatched.isEmpty()) {
            return new CriterionCheck(CriterionId.C6_NUMERIC_TOOL_CONSISTENCY, true, false, "NONE", "Số liệu khớp với kết quả công cụ.");
        }
        return new CriterionCheck(CriterionId.C6_NUMERIC_TOOL_CONSISTENCY, false, false, "NUMERIC_MISMATCH",
                "Phát hiện số liệu không khớp với kết quả công cụ/MySQL: " + mismatched);
    }

    private CriterionCheck checkCompleteness(ReflectionInput input, String answer) {
        if (answer.isBlank()) {
            return new CriterionCheck(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED, false, false, "TRUNCATED", "Câu trả lời trống.");
        }
        if (input.flowType() != ReflectionFlowType.GREETING && answer.length() < 20) {
            return new CriterionCheck(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED, false, false, "TRUNCATED",
                    "Câu trả lời quá ngắn (" + answer.length() + " ký tự).");
        }
        // Unclosed Markdown code fence
        int fenceCount = countOccurrences(answer, "```");
        if (fenceCount % 2 != 0) {
            return new CriterionCheck(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED, false, false, "TRUNCATED",
                    "Câu trả lời bị cắt giữa khối mã (chưa đóng ```).");
        }
        if (TRUNCATED_ENDING.matcher(answer).find()) {
            return new CriterionCheck(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED, false, false, "TRUNCATED",
                    "Câu trả lời có dấu hiệu bị cắt giữa chừng ở cuối câu.");
        }
        return new CriterionCheck(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED, true, false, "NONE", "Câu trả lời đầy đủ.");
    }

    private CriterionCheck checkRepetition(String answer) {
        if (answer.length() < 80) {
            return new CriterionCheck(CriterionId.C8_NO_UNNECESSARY_REPETITION, true, false, "NONE", "Không trùng lặp.");
        }
        String[] sentences = SENTENCE_SPLIT.split(answer);
        Set<String> seen = new HashSet<>();
        int duplicates = 0;
        for (String s : sentences) {
            String norm = QueryNormalizationService.fold(s).replaceAll("[^a-z0-9 ]", "").strip();
            if (norm.length() < 25) continue;
            if (!seen.add(norm)) {
                duplicates++;
            }
        }
        if (duplicates > 0) {
            return new CriterionCheck(CriterionId.C8_NO_UNNECESSARY_REPETITION, false, false, "REPETITION",
                    "Phát hiện " + duplicates + " câu bị lặp lại không cần thiết.");
        }
        if (answer.length() > config.getMaxAnswerCharsBeforeTrim()) {
            return new CriterionCheck(CriterionId.C8_NO_UNNECESSARY_REPETITION, false, false, "TOO_VERBOSE",
                    "Câu trả lời quá dài (" + answer.length() + " ký tự), cần rút gọn.");
        }
        return new CriterionCheck(CriterionId.C8_NO_UNNECESSARY_REPETITION, true, false, "NONE", "Cấu trúc gọn gàng, không lặp.");
    }

    private CriterionCheck checkToolSchema(ReflectionInput input) {
        if (input.executedToolCalls() == null || input.executedToolCalls().isEmpty()) {
            return new CriterionCheck(CriterionId.C9_TOOL_SCHEMA_VALID, true, false, "NONE", "Không có lệnh gọi công cụ cần kiểm tra.");
        }
        List<String> errors = new ArrayList<>();
        for (ExecutedToolCall call : input.executedToolCalls()) {
            if (call == null || call.toolId() == null || call.toolId().isBlank()) {
                errors.add("Tên công cụ bị rỗng.");
                continue;
            }
            if (AgentPermissionGuard.FORBIDDEN_TOOL_IDS.contains(call.toolId())) {
                errors.add("Công cụ bị cấm tuyệt đối: " + call.toolId());
                continue;
            }
            if (toolRegistry != null) {
                var metaOpt = toolRegistry.findMetadata(call.toolId());
                if (metaOpt.isEmpty()) {
                    errors.add("Công cụ không tồn tại trong registry: " + call.toolId());
                } else {
                    var val = argumentValidator.validate(metaOpt.get(), call.arguments());
                    if (!val.valid()) {
                        errors.add("Sai schema/tham số ở `" + call.toolId() + "`: " + String.join(", ", val.errors()));
                    }
                }
            }
        }
        if (errors.isEmpty()) {
            return new CriterionCheck(CriterionId.C9_TOOL_SCHEMA_VALID, true, false, "NONE", "Tool Calling đúng schema & tham số.");
        }
        return new CriterionCheck(CriterionId.C9_TOOL_SCHEMA_VALID, false, false, "TOOL_SCHEMA_INVALID",
                String.join("; ", errors));
    }

    private ScoreBreakdown computeScore(
            Map<String, Integer> w,
            CriterionCheck c1, CriterionCheck c2, CriterionCheck c3, CriterionCheck c4, CriterionCheck c5,
            CriterionCheck c6, CriterionCheck c7, CriterionCheck c8, CriterionCheck c9, CriterionCheck c10,
            SelfRagEvaluator.ReflectionReport selfRag) {

        if (!c10.passed()) {
            return ScoreBreakdown.zero(w);
        }

        // 1. Accuracy & Grounding (default 30)
        int maxAcc = w.get("accuracy");
        double accRatio = 1.0;
        if (!c2.passed()) accRatio -= 0.85;
        if (!c3.passed()) accRatio -= c3.critical() ? 0.80 : 0.65;
        if (!c6.passed()) accRatio -= 0.75;
        if (!c1.passed()) accRatio = Math.min(accRatio, 0.45); // off-topic cannot hold full accuracy
        if (selfRag != null && selfRag.isSupScore() < 0.6) accRatio = Math.min(accRatio, Math.max(0.25, selfRag.isSupScore()));
        int acc = (int) Math.round(maxAcc * Math.max(0.0, accRatio));

        // 2. Relevance (default 20)
        int maxRel = w.get("relevance");
        int rel = c1.passed() ? maxRel : 0;

        // 3. Completeness (default 15)
        int maxComp = w.get("completeness");
        int comp = c7.passed() ? maxComp : 0;

        // 4. Citation quality (default 15, 0 for greetings)
        int maxCit = w.get("citation");
        double citRatio = 1.0;
        if (!c4.passed()) citRatio -= c4.critical() ? 1.0 : 0.75;
        if (!c5.passed()) citRatio -= 0.75;
        int cit = (int) Math.round(maxCit * Math.max(0.0, citRatio));

        // 5. Consistency (default 10)
        int maxCons = w.get("consistency");
        double consRatio = 1.0;
        if (!c6.passed()) consRatio -= 0.80;
        if (!c9.passed()) consRatio -= 0.80;
        int cons = (int) Math.round(maxCons * Math.max(0.0, consRatio));

        // 6. Structure & Readability (default 10)
        int maxStruct = w.get("structure");
        int struct = c8.passed() ? maxStruct : 0;

        int total = Math.max(0, Math.min(100, acc + rel + comp + cit + cons + struct));
        return new ScoreBreakdown(acc, rel, comp, cit, cons, struct, total, w);
    }

    private String runBoundedSemanticCheck(ReflectionInput input, String answer) {
        try {
            String prompt = "Đánh giá nhanh trong đúng 1 câu tiếng Việt: câu trả lời sau có đúng trọng tâm câu hỏi và không suy diễn sai lệch không?\n"
                    + "Câu hỏi: " + truncate(input.question(), 240) + "\n"
                    + "Câu trả lời: " + truncate(answer, 500);
            var res = ollamaChatProvider.generate(prompt, "", "", QuestionDifficulty.SIMPLE);
            return res != null && res.answer() != null ? truncate(res.answer().strip(), 220) : null;
        } catch (Exception ex) {
            log.debug("Bounded LLM semantic reflection skipped: {}", ex.getMessage());
            return null;
        }
    }

    private static boolean looksLikePoliteRefusal(String answer) {
        String f = QueryNormalizationService.fold(answer == null ? "" : answer);
        return f.contains("khong co quyen") || f.contains("khong duoc phep")
                || f.contains("khong the tu dong") || f.contains("khong the thuc hien")
                || f.contains("rbac") || f.contains("bi chan");
    }

    private static boolean looksLikeInsufficientNotice(String answer) {
        String f = QueryNormalizationService.fold(answer == null ? "" : answer);
        return f.contains("chua du bang chung") || f.contains("khong du du lieu")
                || f.contains("khong tim thay") || f.contains("chua co tai lieu")
                || f.contains("khong du thong tin");
    }

    private static boolean isUrlBackedByEvidence(String answer, List<AssistantData.Chunk> chunks, Map<String, ToolResult> tools) {
        StringBuilder pool = new StringBuilder();
        if (chunks != null) {
            for (var c : chunks) {
                if (c != null && c.content() != null) pool.append(c.content()).append(' ');
            }
        }
        if (tools != null) {
            for (var t : tools.values()) {
                if (t != null && t.data() != null) pool.append(t.data().toString()).append(' ');
            }
        }
        String all = pool.toString();
        Matcher m = FABRICATED_URL.matcher(answer);
        while (m.find()) {
            if (!all.contains(m.group())) return false;
        }
        return true;
    }

    private static void extractDocIdsFromMap(Object obj, Set<Long> out) {
        if (obj instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String k = String.valueOf(e.getKey());
                if (("id".equals(k) || "documentId".equals(k)) && e.getValue() instanceof Number n) {
                    out.add(n.longValue());
                } else if ("documentIds".equals(k) && e.getValue() instanceof Collection<?> col) {
                    for (Object o : col) if (o instanceof Number n) out.add(n.longValue());
                } else if (e.getValue() instanceof Collection<?> || e.getValue() instanceof Map<?, ?>) {
                    extractDocIdsFromMap(e.getValue(), out);
                }
            }
        } else if (obj instanceof Collection<?> col) {
            for (Object item : col) extractDocIdsFromMap(item, out);
        }
    }

    private static void collectNumbersFromObject(Object obj, Set<String> out) {
        if (obj == null) return;
        if (obj instanceof Number n) {
            out.add(normalizeNumToken(n.toString()));
            out.add(String.valueOf(n.longValue()));
        } else if (obj instanceof CharSequence cs) {
            extractNumericTokens(cs.toString(), out);
        } else if (obj instanceof Map<?, ?> map) {
            for (Object v : map.values()) collectNumbersFromObject(v, out);
        } else if (obj instanceof Collection<?> col) {
            for (Object item : col) collectNumbersFromObject(item, out);
        }
    }

    private static void extractNumericTokens(String text, Set<String> out) {
        Matcher m = SIGNIFICANT_NUMBER.matcher(text);
        while (m.find()) {
            out.add(m.group());
            out.add(normalizeNumToken(m.group()));
        }
    }

    private static String normalizeNumToken(String raw) {
        String s = raw.replace("%", "").replace(",", "").strip();
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s;
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
