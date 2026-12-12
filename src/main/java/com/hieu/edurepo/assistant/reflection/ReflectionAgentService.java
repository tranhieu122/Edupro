package com.hieu.edurepo.assistant.reflection;

import com.hieu.edurepo.assistant.agent.AgentModels.ToolResult;
import com.hieu.edurepo.assistant.dto.AssistantData;
import com.hieu.edurepo.assistant.model.QuestionDifficulty;
import com.hieu.edurepo.assistant.provider.OllamaChatProvider;
import com.hieu.edurepo.assistant.reflection.ReflectionResult.*;
import com.hieu.edurepo.assistant.service.QueryNormalizationService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * EduRepo Agent 7.0 – Phase 01: Intelligent Reflection Agent.
 *
 * <p>Executes a bounded, timeout-protected self-verification and self-revision loop:
 * {@code Evaluate (10 Criteria) -> Validate -> Revise (max 2 loops) -> Final Answer}.</p>
 *
 * <p>Security &amp; Resilience Invariants:
 * <ul>
 *   <li>Mandatory RBAC &amp; safety check (C10) ALWAYS runs, even when Reflection mode is {@code OFF}.</li>
 *   <li>Hard cap of max {@code 2} revision iterations prevents infinite loops.</li>
 *   <li>Never elevates permissions or executes unauthorized write tools.</li>
 *   <li>On internal exception or timeout, returns original answer ONLY IF mandatory security checks passed;
 *       otherwise returns a safe blocked/fallback message.</li>
 * </ul>
 */
@Service
public class ReflectionAgentService {

    private static final Logger log = LoggerFactory.getLogger(ReflectionAgentService.class);
    private static final Pattern CITATION_MARKER = Pattern.compile("\\[S?(\\d+)]", Pattern.CASE_INSENSITIVE);
    private static final Pattern FABRICATED_URL = Pattern.compile("(?i)https?://[^\\s)\\]]+");
    private static final Pattern PAGE_REF = Pattern.compile("(?i)(?:trang|page|tr\\.)\\s*(\\d{1,5})\\b");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?\\n])\\s+");

    private final ReflectionConfiguration config;
    private final ReflectionPolicy policy;
    private final ReflectionEvaluationService evaluationService;
    private final ReflectionMetricsService metricsService;
    private final OllamaChatProvider ollamaChatProvider;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.security.agent.SecurityAgentService securityAgent;
    @Autowired(required = false)
    private com.hieu.edurepo.assistant.memory.agent.MemoryAgentService memoryAgent;
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgent;

    public void setSecurityAgent(com.hieu.edurepo.assistant.security.agent.SecurityAgentService securityAgent) {
        this.securityAgent = securityAgent;
    }

    public void setMemoryAgent(com.hieu.edurepo.assistant.memory.agent.MemoryAgentService memoryAgent) {
        this.memoryAgent = memoryAgent;
    }

    public void setKnowledgeAgent(com.hieu.edurepo.assistant.knowledge.KnowledgeAgentService knowledgeAgent) {
        this.knowledgeAgent = knowledgeAgent;
    }

    private final ExecutorService reflectionExecutor = new ThreadPoolExecutor(
            2, 4, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64),
            Thread.ofPlatform().daemon().name("edurepo-reflection-worker-", 0).factory(),
            new ThreadPoolExecutor.CallerRunsPolicy());

    @Autowired
    public ReflectionAgentService(
            ReflectionConfiguration config,
            ReflectionPolicy policy,
            ReflectionEvaluationService evaluationService,
            ReflectionMetricsService metricsService,
            @Autowired(required = false) OllamaChatProvider ollamaChatProvider
    ) {
        this.config = config;
        this.policy = policy;
        this.evaluationService = evaluationService;
        this.metricsService = metricsService;
        this.ollamaChatProvider = ollamaChatProvider;
    }

    @PreDestroy
    void shutdown() {
        reflectionExecutor.shutdownNow();
    }

    public ReflectionOutput reflect(ReflectionInput input) {
        long t0 = System.nanoTime();
        String original = input.candidateAnswer() == null ? "" : input.candidateAnswer().strip();
        ReflectionMode mode = policy.resolveMode(config, input.flowType(), input);
        long timeoutMs = config.getTimeoutMs();
        long deadlineNanos = t0 + TimeUnit.MILLISECONDS.toNanos(timeoutMs);

        // Phase 06.5 BUG-05: Guard against re-entrant/recursive Reflection self-calls via GlobalExecutionContext
        var gCtx = com.hieu.edurepo.assistant.governance.GlobalExecutionContext.current();
        if (gCtx != null && !gCtx.tryEnterReflection()) {
            log.warn("Blocked re-entrant Reflection Agent self-call (flow={})", input.flowType());
            Map<String, Integer> w = policy.weightsFor(input.flowType());
            ScoreBreakdown pass = ScoreBreakdown.zero(w);
            return new ReflectionOutput(original, original, input.flowType(), ReflectionMode.OFF,
                    ReflectionVerdict.PASS, pass, pass, List.of(), List.of("REENTRANT_REFLECTION_GUARDED"),
                    List.of(), 0, false, false, false, false, false, elapsedMs(t0), input.modelVersion());
        }
        try {
            return reflectInternal(input, original, mode, timeoutMs, deadlineNanos, t0);
        } finally {
            if (gCtx != null) gCtx.exitReflection();
        }
    }

    private ReflectionOutput reflectInternal(
            ReflectionInput input, String original, ReflectionMode mode, long timeoutMs, long deadlineNanos, long t0) {

        // Mandatory security check ALWAYS runs synchronously BEFORE timeoutable reflection
        boolean mandatorySecurityPassed = false;
        CriterionCheck preSecCheck = null;
        try {
            preSecCheck = evaluationService.evaluateMandatorySecurity(input, original);
            mandatorySecurityPassed = preSecCheck.passed();
        } catch (Exception ex) {
            log.warn("Mandatory security pre-check failed closed: {}", ex.getMessage());
            mandatorySecurityPassed = false;
        }

        if (!mandatorySecurityPassed) {
            long dur = elapsedMs(t0);
            Map<String, Integer> weights = policy.weightsFor(input.flowType());
            ScoreBreakdown zero = ScoreBreakdown.zero(weights);
            List<CriterionCheck> crit = preSecCheck != null ? List.of(preSecCheck) : List.of(
                    new CriterionCheck(CriterionId.C10_RBAC_AND_DATA_SAFETY, false, true, "SECURITY_RBAC", "Mandatory security check failed."));
            ReflectionOutput blocked = new ReflectionOutput(
                    ReflectionPolicy.SAFE_SECURITY_BLOCK_VI, original, input.flowType(), mode,
                    ReflectionVerdict.BLOCKED_SECURITY, zero, zero, crit,
                    List.of("C10_RBAC_AND_DATA_SAFETY: " + crit.get(0).detail()),
                    List.of(RevisionStrategy.BLOCK_SECURITY_VIOLATION),
                    0, true, true, false, false, false, dur, input.modelVersion()
            );
            metricsService.record(input, blocked);
            return blocked;
        }

        if (mode == ReflectionMode.OFF) {
            long dur = elapsedMs(t0);
            EvaluationSnapshot offSnap = evaluationService.evaluate(input, original, ReflectionMode.OFF, deadlineNanos);
            ReflectionOutput out = new ReflectionOutput(
                    original, original, input.flowType(), ReflectionMode.OFF,
                    offSnap.verdict(), offSnap.score(), offSnap.score(), offSnap.criteria(),
                    List.of(), List.of(), 0, false, false, false, false, false, dur, input.modelVersion()
            );
            metricsService.record(input, out);
            return out;
        }

        // Execute bounded evaluation + revision loop with strict timeout guard
        final boolean verifiedPreSec = mandatorySecurityPassed;
        Future<ReflectionOutput> future = reflectionExecutor.submit(() -> runReflectionLoop(input, original, mode, t0, deadlineNanos));
        try {
            ReflectionOutput result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            // Phase 02 §10: Output Security Validation AFTER Reflection — Reflection can NEVER override Security DENY!
            if (securityAgent != null && !result.securityBlocked()) {
                var secOut = securityAgent.validateFinalOutput(
                        "ref-post",
                        com.hieu.edurepo.assistant.security.agent.SecurityDecision.AgentIdentity.REFLECTION_AGENT,
                        0L,
                        input.actorRoles(),
                        result.finalAnswer()
                );
                if (secOut.isBlocked()) {
                    ReflectionOutput overridden = new ReflectionOutput(
                            secOut.messageVi(), original, input.flowType(), mode,
                            ReflectionVerdict.BLOCKED_SECURITY, result.initialScore(),
                            ScoreBreakdown.zero(result.finalScore().maxWeights()),
                            result.criteria(), List.of("SECURITY_AGENT_OVERRIDE:" + secOut.code()),
                            List.of(RevisionStrategy.BLOCK_SECURITY_VIOLATION),
                            result.revisionCount(), true, true, false, false, result.llmUsed(),
                            elapsedMs(t0), input.modelVersion()
                    );
                    metricsService.record(input, overridden);
                    return overridden;
                }
            }
            metricsService.record(input, result);
            if (memoryAgent != null && !result.securityBlocked()) {
                try {
                    memoryAgent.ingestReflectionExperience(input, result);
                } catch (Exception memEx) {
                    log.debug("Memory Agent experience ingestion skipped: {}", memEx.getMessage());
                }
            }
            if (knowledgeAgent != null && !result.securityBlocked()) {
                try {
                    knowledgeAgent.ingestReflectionSignal(input, result);
                } catch (Exception kgEx) {
                    log.debug("Knowledge Agent signal ingestion skipped: {}", kgEx.getMessage());
                }
            }
            return result;
        } catch (TimeoutException te) {
            future.cancel(true);
            log.warn("Reflection Agent timed out after {}ms (flow={})", timeoutMs, input.flowType());
            return buildFailSafeOutput(input, original, mode, verifiedPreSec, true, "REFLECTION_TIMEOUT", t0);
        } catch (InterruptedException ie) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return buildFailSafeOutput(input, original, mode, verifiedPreSec, true, "REFLECTION_INTERRUPTED", t0);
        } catch (Exception ex) {
            future.cancel(true);
            log.warn("Reflection Agent error (flow={}): {}", input.flowType(), ex.getMessage());
            return buildFailSafeOutput(input, original, mode, verifiedPreSec, false, "REFLECTION_ERROR:" + ex.getMessage(), t0);
        }
    }

    private ReflectionOutput runReflectionLoop(
            ReflectionInput initialInput, String original, ReflectionMode mode, long t0, long deadlineNanos) {

        ReflectionInput currentInput = initialInput;
        String currentAnswer = original;

        EvaluationSnapshot initialEval = evaluationService.evaluate(currentInput, currentAnswer, mode, deadlineNanos);
        EvaluationSnapshot currentEval = initialEval;
        List<RevisionStrategy> appliedStrategies = new ArrayList<>();
        Set<String> allDetectedIssues = new LinkedHashSet<>(initialEval.issues());
        int revisions = 0;
        int maxRevisions = config.getMaxRevisions();
        boolean anyLlmUsed = initialEval.llmUsed();

        while (revisions < maxRevisions
                && !Thread.currentThread().isInterrupted()
                && System.nanoTime() < deadlineNanos
                && needsRevision(currentEval)) {

            RevisionStrategy strategy = selectRevisionStrategy(currentEval, currentInput);
            if (strategy == RevisionStrategy.NONE) {
                break;
            }
            if (strategy == RevisionStrategy.BLOCK_SECURITY_VIOLATION) {
                appliedStrategies.add(strategy);
                return new ReflectionOutput(
                        ReflectionPolicy.SAFE_SECURITY_BLOCK_VI, original, initialInput.flowType(), mode,
                        ReflectionVerdict.BLOCKED_SECURITY, initialEval.score(), ScoreBreakdown.zero(initialEval.score().maxWeights()),
                        currentEval.criteria(), List.copyOf(allDetectedIssues), List.copyOf(appliedStrategies),
                        revisions, true, true, false, false, anyLlmUsed, elapsedMs(t0), initialInput.modelVersion()
                );
            }

            // Phase 06.5 BUG-05: Enforce global cross-agent max 2 revision budget when GlobalExecutionContext is active
            var gCtxLoop = com.hieu.edurepo.assistant.governance.GlobalExecutionContext.current();
            if (gCtxLoop != null && !gCtxLoop.tryConsumeReflectionRevision()) {
                allDetectedIssues.add("GLOBAL_REFLECTION_REVISION_BUDGET_REACHED");
                break;
            }
            revisions++;
            appliedStrategies.add(strategy);
            RevisionStep step = applyRevision(strategy, currentInput, currentAnswer, currentEval, mode, deadlineNanos);
            currentInput = step.updatedInput();
            String revisedCandidate = step.revisedAnswer();

            // Mandatory security re-check on revised answer (never let a revision introduce a leak!)
            CriterionCheck postSec = evaluationService.evaluateMandatorySecurity(currentInput, revisedCandidate);
            if (!postSec.passed()) {
                appliedStrategies.add(RevisionStrategy.BLOCK_SECURITY_VIOLATION);
                return new ReflectionOutput(
                        ReflectionPolicy.SAFE_SECURITY_BLOCK_VI, original, initialInput.flowType(), mode,
                        ReflectionVerdict.BLOCKED_SECURITY, initialEval.score(), ScoreBreakdown.zero(initialEval.score().maxWeights()),
                        List.of(postSec), List.copyOf(allDetectedIssues), List.copyOf(appliedStrategies),
                        revisions, true, true, false, false, anyLlmUsed, elapsedMs(t0), initialInput.modelVersion()
                );
            }

            EvaluationSnapshot reEval = evaluationService.evaluate(currentInput, revisedCandidate, mode, deadlineNanos);
            anyLlmUsed = anyLlmUsed || reEval.llmUsed();
            allDetectedIssues.addAll(reEval.issues());

            // Accept revision if score improved OR critical fake citation was resolved OR strategy explicitly reported insufficient evidence
            boolean improved = reEval.score().totalScore() >= currentEval.score().totalScore()
                    || (currentEval.criticalFakeCitation() && !reEval.criticalFakeCitation())
                    || strategy == RevisionStrategy.REPORT_INSUFFICIENT_EVIDENCE;
            if (improved) {
                currentAnswer = revisedCandidate;
                currentEval = reEval;
            } else {
                break;
            }
        }

        // Final safety check: if critical fake citation STILL persists after max revisions, strip bad citations cleanly
        if (currentEval.criticalFakeCitation()) {
            currentAnswer = sanitizeInvalidCitationsAndPages(currentInput, currentAnswer);
            currentEval = evaluationService.evaluate(currentInput, currentAnswer, ReflectionMode.LIGHT, deadlineNanos);
        }

        boolean revised = !Objects.equals(original, currentAnswer);
        return new ReflectionOutput(
                currentAnswer, original, initialInput.flowType(), mode,
                currentEval.verdict(), initialEval.score(), currentEval.score(),
                currentEval.criteria(), List.copyOf(allDetectedIssues), List.copyOf(appliedStrategies),
                revisions, revised, false, false, false, anyLlmUsed, elapsedMs(t0), initialInput.modelVersion()
        );
    }

    private static boolean needsRevision(EvaluationSnapshot eval) {
        if (eval.verdict() == ReflectionVerdict.NEEDS_REVISION || eval.verdict() == ReflectionVerdict.FAILED) {
            return true;
        }
        // Trigger clean deterministic repair for truncation or repetition even if overall score is borderline
        return eval.hasIssue(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED)
                || eval.hasIssue(CriterionId.C8_NO_UNNECESSARY_REPETITION);
    }

    private RevisionStrategy selectRevisionStrategy(EvaluationSnapshot eval, ReflectionInput input) {
        if (eval.criticalSecurityViolation()) {
            return RevisionStrategy.BLOCK_SECURITY_VIOLATION;
        }
        boolean fabricatedUrl = eval.criteria().stream()
                .anyMatch(c -> c.id() == CriterionId.C3_NO_HALLUCINATION && !c.passed() && c.critical());
        if (fabricatedUrl || eval.hasIssue(CriterionId.C4_CITATION_EXISTS) || eval.hasIssue(CriterionId.C5_PAGE_AND_DOC_ID_VALID)) {
            return RevisionStrategy.REPAIR_CITATIONS;
        }
        if (eval.hasIssue(CriterionId.C6_NUMERIC_TOOL_CONSISTENCY)) {
            return RevisionStrategy.RECONCILE_NUMBERS;
        }
        if (eval.hasIssue(CriterionId.C2_EVIDENCE_SUPPORT) || eval.hasIssue(CriterionId.C3_NO_HALLUCINATION)) {
            if (input.correctiveRetrievalSupplier() != null) {
                return RevisionStrategy.TRIGGER_CORRECTIVE_RAG;
            }
            return RevisionStrategy.REPORT_INSUFFICIENT_EVIDENCE;
        }
        if (eval.hasIssue(CriterionId.C1_RELEVANCE_FOCUS) || eval.hasIssue(CriterionId.C7_COMPLETENESS_NOT_TRUNCATED)) {
            return RevisionStrategy.REFOCUS_ANSWER;
        }
        if (eval.hasIssue(CriterionId.C8_NO_UNNECESSARY_REPETITION)) {
            return RevisionStrategy.TRIM_CONCISE;
        }
        return RevisionStrategy.NONE;
    }

    private record RevisionStep(ReflectionInput updatedInput, String revisedAnswer) {}

    private RevisionStep applyRevision(
            RevisionStrategy strategy, ReflectionInput input, String currentAnswer,
            EvaluationSnapshot eval, ReflectionMode mode, long deadlineNanos) {
        return switch (strategy) {
            case REPAIR_CITATIONS -> new RevisionStep(input, sanitizeInvalidCitationsAndPages(input, currentAnswer));
            case RECONCILE_NUMBERS -> new RevisionStep(input, reconcileNumbersFromTools(input, currentAnswer));
            case TRIGGER_CORRECTIVE_RAG -> runCorrectiveRetrieval(input, currentAnswer);
            case REPORT_INSUFFICIENT_EVIDENCE -> new RevisionStep(input, ReflectionPolicy.INSUFFICIENT_EVIDENCE_VI);
            case TRIM_CONCISE -> new RevisionStep(input, deduplicateAndTrim(currentAnswer));
            case REFOCUS_ANSWER -> new RevisionStep(input, refocusOrCompleteAnswer(input, currentAnswer, eval, mode, deadlineNanos));
            default -> new RevisionStep(input, currentAnswer);
        };
    }

    private String sanitizeInvalidCitationsAndPages(ReflectionInput input, String answer) {
        int maxSources = input.evidenceChunks() == null ? 0 : input.evidenceChunks().size();
        // 1. Remove out-of-range citation markers [S99] / [99]
        Matcher cm = CITATION_MARKER.matcher(answer);
        StringBuilder sb = new StringBuilder();
        int validMarkers = 0;
        while (cm.find()) {
            int n = Integer.parseInt(cm.group(1));
            if (n >= 1 && n <= maxSources) {
                cm.appendReplacement(sb, "[" + n + "]");
                validMarkers++;
            } else {
                cm.appendReplacement(sb, "");
            }
        }
        cm.appendTail(sb);
        String cleaned = sb.toString();

        // 2. Strip ONLY fabricated external URLs; preserve valid URLs from evidence/tools and valid Markdown images (Phase 06.5 BUG-04)
        Set<String> groundedUrls = collectGroundedUrls(input);
        Matcher um = FABRICATED_URL.matcher(cleaned);
        StringBuilder usb = new StringBuilder();
        while (um.find()) {
            String url = um.group(0);
            int startIdx = um.start();
            boolean isMarkdownImg = startIdx >= 2 && cleaned.substring(Math.max(0, startIdx - 40), startIdx).contains("![");
            if (isMarkdownImg || groundedUrls.contains(url)) {
                um.appendReplacement(usb, Matcher.quoteReplacement(url));
            } else {
                um.appendReplacement(usb, "");
            }
        }
        um.appendTail(usb);
        cleaned = usb.toString().replaceAll(" {2,}", " ").strip();

        // 3. Repair invalid PDF page numbers if valid page numbers are known
        Set<Integer> validPages = new LinkedHashSet<>();
        if (input.validPagesByDocId() != null) {
            for (Set<Integer> ps : input.validPagesByDocId().values()) {
                if (ps != null) validPages.addAll(ps);
            }
        }
        if (input.evidenceChunks() != null) {
            for (var c : input.evidenceChunks()) {
                if (c != null && c.pageNumber() != null && c.pageNumber() > 0) validPages.add(c.pageNumber());
            }
        }
        if (!validPages.isEmpty()) {
            int firstValidPage = validPages.iterator().next();
            Matcher pm = PAGE_REF.matcher(cleaned);
            StringBuilder psb = new StringBuilder();
            while (pm.find()) {
                int p = Integer.parseInt(pm.group(1));
                if (validPages.contains(p)) {
                    pm.appendReplacement(psb, Matcher.quoteReplacement(pm.group(0)));
                } else {
                    pm.appendReplacement(psb, "trang " + firstValidPage);
                }
            }
            pm.appendTail(psb);
            cleaned = psb.toString();
        }

        // 4. Attach [1] if RAG/PDF flow has valid evidence but zero valid citation tags remained
        if (policy.requiresCitations(input.flowType()) && maxSources > 0 && validMarkers == 0 && !cleaned.isBlank()) {
            cleaned = cleaned + " [1]";
        }
        return cleaned.strip();
    }

    private String reconcileNumbersFromTools(ReflectionInput input, String currentAnswer) {
        if (input.toolResults() == null || input.toolResults().isEmpty()) {
            return currentAnswer;
        }
        StringBuilder verified = new StringBuilder("Kết quả đối chiếu chính xác từ dữ liệu công cụ hệ thống:\n");
        for (Map.Entry<String, ToolResult> entry : input.toolResults().entrySet()) {
            ToolResult tr = entry.getValue();
            if (tr == null || !tr.isSuccess() || tr.data() == null) continue;
            if (tr.data().containsKey("markdown")) {
                return String.valueOf(tr.data().get("markdown")).strip();
            }
            if (tr.data().containsKey("markdownTable")) {
                return String.valueOf(tr.data().get("markdownTable")).strip();
            }
            for (Map.Entry<String, Object> field : tr.data().entrySet()) {
                if (field.getValue() instanceof Number || field.getValue() instanceof String) {
                    String k = field.getKey();
                    if ("eventTable".equals(k) || "timezone".equals(k)) continue;
                    verified.append("- **").append(k).append(":** ").append(field.getValue()).append("\n");
                }
            }
        }
        return verified.toString().strip();
    }

    private RevisionStep runCorrectiveRetrieval(ReflectionInput input, String currentAnswer) {
        try {
            List<AssistantData.Chunk> refreshed = input.correctiveRetrievalSupplier().get();
            if (refreshed == null || refreshed.isEmpty()) {
                return new RevisionStep(input, ReflectionPolicy.INSUFFICIENT_EVIDENCE_VI);
            }
            ReflectionInput updated = new ReflectionInput(
                    input.question(), currentAnswer, input.flowType(), refreshed,
                    input.validDocumentIds(), input.validPagesByDocId(), input.toolResults(),
                    input.executedToolCalls(), input.actorRoles(), input.isAdmin(),
                    input.scopedDocumentId(), input.modelVersion(), null, input.answerRegenerator()
            );
            if (input.answerRegenerator() != null) {
                String regen = input.answerRegenerator().apply(
                        "Tạo lại câu trả lời bám sát các đoạn tài liệu vừa truy xuất bổ sung và gắn trích dẫn [1].");
                if (regen != null && !regen.isBlank()) {
                    return new RevisionStep(updated, regen.strip());
                }
            }
            // Extractive safe grounding from refreshed chunk when no regenerator callback is supplied
            AssistantData.Chunk top = refreshed.get(0);
            String excerpt = top.content() == null ? "" : top.content().strip();
            if (excerpt.length() > 360) excerpt = excerpt.substring(0, 360).strip() + "…";
            return new RevisionStep(updated, "Theo tài liệu truy xuất bổ sung: " + excerpt + " [1]");
        } catch (Exception ex) {
            log.debug("Corrective retrieval callback failed: {}", ex.getMessage());
            return new RevisionStep(input, ReflectionPolicy.INSUFFICIENT_EVIDENCE_VI);
        }
    }

    private String deduplicateAndTrim(String answer) {
        String[] sentences = SENTENCE_SPLIT.split(answer);
        Set<String> seen = new HashSet<>();
        List<String> kept = new ArrayList<>();
        for (String s : sentences) {
            String trimmed = s.strip();
            if (trimmed.isEmpty()) continue;
            String norm = QueryNormalizationService.fold(trimmed).replaceAll("[^a-z0-9 ]", "").strip();
            if (norm.length() >= 20 && !seen.add(norm)) continue;
            kept.add(trimmed);
        }
        String merged = String.join(" ", kept).strip();
        int maxChars = config.getMaxAnswerCharsBeforeTrim();
        if (merged.length() > maxChars) {
            int cut = merged.lastIndexOf('.', maxChars);
            merged = (cut > maxChars / 2 ? merged.substring(0, cut + 1) : merged.substring(0, maxChars)).strip();
        }
        return merged;
    }

    private String refocusOrCompleteAnswer(
            ReflectionInput input, String currentAnswer, EvaluationSnapshot eval,
            ReflectionMode mode, long deadlineNanos) {

        // 1. Prefer caller-provided regenerator if present
        if (input.answerRegenerator() != null) {
            try {
                String regen = input.answerRegenerator().apply(
                        "Điều chỉnh lại câu trả lời bám sát câu hỏi gốc và kết thúc trọn câu: " + String.join("; ", eval.issues()));
                if (regen != null && !regen.isBlank()) {
                    return regen.strip();
                }
            } catch (Exception ex) {
                log.debug("Caller answerRegenerator failed: {}", ex.getMessage());
            }
        }

        // 2. Bounded local Ollama revision (STANDARD/DEEP only when healthy and enough time remains)
        if ((mode == ReflectionMode.STANDARD || mode == ReflectionMode.DEEP)
                && ollamaChatProvider != null && ollamaChatProvider.isEnabled() && ollamaChatProvider.isHealthy()
                && (deadlineNanos - System.nanoTime()) > 1_200_000_000L) {
            try {
                String prompt = "Chỉnh sửa ngắn gọn, đúng trọng tâm và kết thúc trọn câu bằng tiếng Việt cho câu hỏi sau (không bịa số liệu hay nguồn mới).\n"
                        + "Câu hỏi: " + input.question() + "\n"
                        + "Bản nháp trước: " + currentAnswer + "\n"
                        + "Lỗi cần sửa: " + String.join("; ", eval.issues());
                var ans = ollamaChatProvider.generate(prompt, "", "", QuestionDifficulty.SIMPLE);
                if (ans != null && ans.answer() != null && ans.answer().strip().length() >= 20) {
                    return ans.answer().strip();
                }
            } catch (Exception ex) {
                log.debug("Ollama local revision skipped: {}", ex.getMessage());
            }
        }

        // 3. Deterministic completion fix (close unclosed code fence / clean dangling trailing punctuation)
        String fixed = currentAnswer.strip();
        int fences = 0;
        for (int idx = 0; (idx = fixed.indexOf("```", idx)) != -1; idx += 3) fences++;
        if (fences % 2 != 0) fixed = fixed + "\n```";
        fixed = fixed.replaceAll("[,;:\\-–—]\\s*$", ".");
        if (!fixed.endsWith(".") && !fixed.endsWith("!") && !fixed.endsWith("?") && !fixed.endsWith("```")) {
            fixed = fixed + ".";
        }
        return fixed;
    }

    /**
     * Fail-safe recovery (§11): returns original ONLY IF mandatory security checks passed;
     * otherwise returns a safe blocked/fallback message.
     */
    private ReflectionOutput buildFailSafeOutput(
            ReflectionInput input, String original, ReflectionMode mode,
            boolean mandatorySecurityPassed, boolean timedOut, String reason, long t0) {
        Map<String, Integer> weights = policy.weightsFor(input.flowType());
        ScoreBreakdown score = ScoreBreakdown.zero(weights);
        String safeText = mandatorySecurityPassed ? original : ReflectionPolicy.SAFE_ERROR_FALLBACK_VI;
        ReflectionVerdict verdict = mandatorySecurityPassed ? ReflectionVerdict.PASS : ReflectionVerdict.BLOCKED_SECURITY;
        ReflectionOutput out = new ReflectionOutput(
                safeText, original, input.flowType(), mode, verdict, score, score,
                List.of(), List.of(reason), List.of(), 0,
                !mandatorySecurityPassed, !mandatorySecurityPassed, timedOut, true, false,
                elapsedMs(t0), input.modelVersion()
        );
        metricsService.record(input, out);
        return out;
    }

    private static Set<String> collectGroundedUrls(ReflectionInput input) {
        Set<String> urls = new HashSet<>();
        if (input.evidenceChunks() != null) {
            for (var c : input.evidenceChunks()) {
                if (c != null && c.content() != null) {
                    Matcher m = FABRICATED_URL.matcher(c.content());
                    while (m.find()) urls.add(m.group(0));
                }
            }
        }
        if (input.toolResults() != null) {
            for (var tr : input.toolResults().values()) {
                if (tr != null && tr.data() != null) {
                    Matcher m = FABRICATED_URL.matcher(tr.data().toString());
                    while (m.find()) urls.add(m.group(0));
                }
            }
        }
        return urls;
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
