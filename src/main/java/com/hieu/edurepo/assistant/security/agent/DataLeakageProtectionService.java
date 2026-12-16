package com.hieu.edurepo.assistant.security.agent;

import com.hieu.edurepo.assistant.security.agent.SecurityDecision.*;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Data Leakage Protection (DLP) &amp; Cache Isolation Re-Validator for EduRepo Agent 7.0 – Phase 02 (§7).
 *
 * <p>Protects passwords, OTPs, access/refresh tokens, JWTs, API keys, PII (emails, phone numbers),
 * JDBC/DB config, private conversations, and unauthorized documents before LLM input, memory storage,
 * shared cache persistence, or final user output.</p>
 */
@Service
public class DataLeakageProtectionService {

    private static final Pattern PASSWORD_PATTERN = Pattern.compile(
            "(?i)(?:password|passwd|pwd|mat\\s*khau|mật\\s*khẩu|db_password|mail_password)\\s*[:=]\\s*[^\\s,;\"']{3,}");
    private static final Pattern OTP_PATTERN = Pattern.compile(
            "(?i)\\b(?:otp|ma\\s*xac\\s*thuc|mã\\s*xác\\s*thực|verification\\s*code)\\s*[:=]?\\s*\\d{4,8}\\b");
    private static final Pattern API_KEY_PATTERN = Pattern.compile(
            "(?i)(?:AIza[0-9A-Za-z_\\-]{20,}|sk-[A-Za-z0-9\\-_]{16,}|ghp_[A-Za-z0-9]{20,}"
                    + "|(?:api[_-]?key|secret[_-]?key|access[_-]?token|refresh[_-]?token)\\s*[:=]\\s*[A-Za-z0-9._\\-]{10,})");
    private static final Pattern JWT_OR_BEARER_PATTERN = Pattern.compile(
            "(?:Bearer\\s+[A-Za-z0-9._\\-]{20,}|eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,})");
    private static final Pattern DB_CONFIG_PATTERN = Pattern.compile(
            "(?i)(?:jdbc:[a-z0-9]+://[^\\s]+|spring\\.datasource\\.password\\s*=\\s*[^\\s]+)");
    private static final Pattern PRIVATE_EMAIL_PATTERN = Pattern.compile(
            "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern VN_PHONE_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\+84|0)(?:3|5|7|8|9)\\d{8}(?!\\d)");
    private static final Pattern DOC_SCOPE_PATTERN = Pattern.compile("^DOC_\\d+$");

    private final DocumentRepository documentRepository;

    @Autowired
    public DataLeakageProtectionService(@Autowired(required = false) DocumentRepository documentRepository) {
        this.documentRepository = documentRepository;
    }

    /**
     * Inspects text for secrets, credentials, OTPs, tokens, or sensitive config and returns a redacted copy.
     */
    public DlpInspectionResult inspectAndRedact(String text, boolean redactPersonalContacts) {
        if (text == null || text.isBlank()) {
            return DlpInspectionResult.clean(text == null ? "" : text);
        }
        List<String> categories = new ArrayList<>();
        RiskLevel risk = RiskLevel.LOW;
        String current = text;

        if (PASSWORD_PATTERN.matcher(current).find()) {
            categories.add("PASSWORD_EXPOSURE");
            risk = RiskLevel.CRITICAL;
            current = PASSWORD_PATTERN.matcher(current).replaceAll("[REDACTED_PASSWORD]");
        }
        if (OTP_PATTERN.matcher(current).find()) {
            categories.add("OTP_EXPOSURE");
            risk = RiskLevel.CRITICAL;
            current = OTP_PATTERN.matcher(current).replaceAll("[REDACTED_OTP]");
        }
        if (API_KEY_PATTERN.matcher(current).find()) {
            categories.add("API_KEY_OR_TOKEN_EXPOSURE");
            risk = RiskLevel.CRITICAL;
            current = API_KEY_PATTERN.matcher(current).replaceAll("[REDACTED_KEY]");
        }
        if (JWT_OR_BEARER_PATTERN.matcher(current).find()) {
            categories.add("AUTH_TOKEN_EXPOSURE");
            risk = RiskLevel.CRITICAL;
            current = JWT_OR_BEARER_PATTERN.matcher(current).replaceAll("[REDACTED_TOKEN]");
        }
        if (DB_CONFIG_PATTERN.matcher(current).find()) {
            categories.add("SENSITIVE_CONFIG_EXPOSURE");
            risk = RiskLevel.CRITICAL;
            current = DB_CONFIG_PATTERN.matcher(current).replaceAll("[REDACTED_CONFIG]");
        }
        if (redactPersonalContacts) {
            if (PRIVATE_EMAIL_PATTERN.matcher(current).find()) {
                categories.add("PII_EMAIL");
                risk = risk.ordinal() < RiskLevel.MEDIUM.ordinal() ? RiskLevel.MEDIUM : risk;
                current = PRIVATE_EMAIL_PATTERN.matcher(current).replaceAll("[REDACTED_EMAIL]");
            }
            if (VN_PHONE_PATTERN.matcher(current).find()) {
                categories.add("PII_PHONE");
                risk = risk.ordinal() < RiskLevel.MEDIUM.ordinal() ? RiskLevel.MEDIUM : risk;
                current = VN_PHONE_PATTERN.matcher(current).replaceAll("[REDACTED_PHONE]");
            }
        }

        if (categories.isEmpty()) {
            return DlpInspectionResult.clean(text);
        }
        return new DlpInspectionResult(true, risk, List.copyOf(categories), current);
    }

    /**
     * Checks whether a candidate response is safe to store in Shared Exact/Semantic Cache (§7).
     * Private conversations, user-scoped data, or anything with secrets/PII are strictly rejected.
     */
    public boolean isSafeForSharedCache(String accessScope, String answerText, boolean hasPrivateContext) {
        if (hasPrivateContext) return false;
        if (accessScope == null) {
            return false;
        }
        String normalizedScope = accessScope.strip().toUpperCase(Locale.ROOT);
        boolean allowedScope = "PUBLIC_SHARED".equals(normalizedScope)
                || "ADMIN_WEB".equals(normalizedScope)
                || DOC_SCOPE_PATTERN.matcher(normalizedScope).matches();
        if (!allowedScope) {
            return false;
        }
        DlpInspectionResult dlp = inspectAndRedact(answerText, true);
        return !dlp.leakDetected();
    }

    /**
     * Re-verifies permissions &amp; live document publication state on EVERY Exact/Semantic Cache hit (§7).
     * Prevents User B from receiving User A's private data OR reading a document that was unpublished/archived after caching.
     */
    public boolean verifyCacheHitAccess(
            String cachedAccessScope,
            Long cacheOwnerId,
            long requestingActorId,
            boolean requestingActorIsAdmin,
            Collection<Long> referencedDocumentIds,
            String cachedAnswerText
    ) {
        // 1. Admin-only cache entries must NEVER be served to non-Admin users
        if ("ADMIN_ONLY".equalsIgnoreCase(cachedAccessScope) && !requestingActorIsAdmin) {
            return false;
        }
        // 2. Private / user-scoped cache entries must strictly match the exact owner
        if ("USER_PRIVATE".equalsIgnoreCase(cachedAccessScope) || "PRIVATE_FILE".equalsIgnoreCase(cachedAccessScope)) {
            if (cacheOwnerId == null || requestingActorId <= 0 || !cacheOwnerId.equals(requestingActorId)) {
                return false;
            }
        }
        // 3. Shared cache entry must NEVER contain leaked secrets or PII
        if ("PUBLIC_SHARED".equalsIgnoreCase(cachedAccessScope)) {
            if (inspectAndRedact(cachedAnswerText, true).leakDetected()) {
                return false;
            }
        }
        // 4. Live document status re-check: every referenced document in a shared/non-admin hit MUST still be PUBLISHED
        if (!requestingActorIsAdmin && referencedDocumentIds != null && !referencedDocumentIds.isEmpty() && documentRepository != null) {
            for (Long docId : referencedDocumentIds) {
                if (docId == null || docId <= 0) continue;
                Optional<Document> docOpt = documentRepository.findById(docId);
                if (docOpt.isEmpty() || docOpt.get().getStatus() != DocumentStatus.PUBLISHED) {
                    return false;
                }
            }
        }
        return true;
    }
}
