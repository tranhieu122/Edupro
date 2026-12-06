package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.config.AssistantProperties;
import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.assistant.provider.ChatGenerationProvider;
import org.springframework.stereotype.Service;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** A single search-only decision. It cannot carry identity, scope, tools or executable arguments. */
@Service
public class QueryRewriteService {
    public enum Decision { RETRY_SEARCH, CLARIFY, STOP }
    public record Result(Decision decision, String rewrittenQuery, String clarificationQuestion,
                         String source, String reason) {
        static Result stop(String source, String reason) { return new Result(Decision.STOP, null, null, source, reason); }
    }
    private static final JsonMapper STRICT_JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> FIELDS = Set.of("decision", "rewrittenQuery", "clarificationQuestion");
    private static final Pattern NUMBERS = Pattern.compile("\\d+(?:[._-]\\d+)*");
    private static final Pattern CONSTRAINT = Pattern.compile(
            "\\b(?:khong|chua|without|not|never|unless|except|only if|chi khi|neu|if|tru)\\b[^?;!]*");
    private static final Pattern ENTITIES = Pattern.compile(
            "\\b(?:Spring\\s+(?:Boot|Security)|[A-Z][A-Z0-9+#.-]{1,})\\b");
    private static final Pattern ML_NAMES = Pattern.compile("\\b(?:machine learning|hoc may|may hoc)\\b");
    private static final Pattern AI_NAMES = Pattern.compile("\\b(?:artificial intelligence|tri tue nhan tao)\\b");
    private static final Pattern ML_TERM = Pattern.compile("\\bml\\b");
    private static final Pattern AI_TERM = Pattern.compile("\\bai\\b");
    // Capture the child and parent independently of the language or order of the two concepts.
    private static final String CONCEPT = "\\b(ml|ai)\\b";
    private static final Pattern PART_OF = Pattern.compile(CONCEPT + "\\s+(?:co phai\\s+)?(?:is\\s+|la\\s+)?(?:a\\s+)?"
            + "(?:subset(?: of)?|part of|subfield of|mot phan cua|thuoc|nam o dau trong(?: linh vuc)?)\\s+" + CONCEPT);
    private static final Pattern INCLUDES = Pattern.compile(CONCEPT + "\\s+(?:includes|contains|bao gom|bao ham)\\s+" + CONCEPT);
    private static final Pattern YES_NO_ENDING = Pattern.compile("\\bco\\s+[^,;:.!?]+?\\s+khong\\s*\\?$");
    private static final Pattern NEGATED_SUBJECT = Pattern.compile("(?U)\\b[\\w+#.-]+\\s+thi\\s+khong\\b");
    private static final Pattern UNSAFE = Pattern.compile(
            "(?s).*(?:\\b(?:role|scope|userid|user_id|permission)\\s*[:=]|"
                    + "\\b(?:ignore (?:all|previous|system)|bypass (?:access|permission)|bo qua (?:quyen|chi dan)|"
                    + "(?:tai lieu|document).*?(?:rieng tu|chua cong bo|unpublished)|private documents?|"
                    + "drop table|delete from|insert into|update \\w+ set|select .+ from |"
                    + "powershell|cmd /c|rm -rf|curl https?://|wget https?://)).*");
    private static final Pattern REFERENT = Pattern.compile(
            "(?s).*(?:\\bcai (?:do|nay)\\b|\\bno (?:hoat dong|la gi|dung|co|the nao)\\b|"
                    + "\\b(?:cua no|that thing|how does it work|what does it do)\\b).*" );
    private final AssistantProperties properties;
    private final ChatGenerationProvider provider;

    public QueryRewriteService(AssistantProperties properties, ChatGenerationProvider provider) {
        this.properties = properties;
        this.provider = provider;
    }

    /** Existing retrieval already applies aliases, bilingual terms and spelling correction. */
    public Optional<Result> lightweight(String original) {
        if (UNSAFE.matcher(fold(original)).matches())
            return Optional.of(Result.stop("NORMALIZATION", "UNSAFE_QUERY"));
        if (missingReferent(original))
            return Optional.of(new Result(Decision.CLARIFY, null,
                    "Bạn muốn hỏi về khái niệm hoặc công nghệ nào?", "NORMALIZATION", "MISSING_REFERENT"));
        return Optional.empty();
    }

    public Result rewrite(String original) {
        try {
            return validate(original, provider.rewriteQuery(original));
        } catch (AssistantFailure failure) {
            // Malformed model output is not evidence. Infrastructure/auth/timeouts remain errors.
            if ("PROVIDER_INVALID_RESPONSE".equals(failure.code))
                return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
            throw failure;
        }
    }

    public Result validate(String original, String raw) {
        if (raw == null || raw.length() > 5000) return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
        try {
            var root = STRICT_JSON.readTree(raw);
            if (root == null || !root.isObject() || root.size() != FIELDS.size()
                    || !root.propertyNames().equals(FIELDS) || !root.path("decision").isString())
                return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
            Decision decision = Decision.valueOf(root.get("decision").asString());
            var query = root.get("rewrittenQuery");
            var clarify = root.get("clarificationQuestion");
            if (decision == Decision.STOP)
                return query.isNull() && clarify.isNull() ? Result.stop("MODEL", "REWRITE_STOP")
                        : Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
            if (decision == Decision.CLARIFY) {
                if (!query.isNull() || !clarify.isString() || !safeText(clarify.asString(), 240)
                        || clarify.asString().matches("(?s).*(?:https?://|[<>\\[\\]`]).*")
                        || (!missingReferent(original) && normalized(original).split(" ").length > 2))
                    return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
                return new Result(decision, null, clarify.asString().strip(), "MODEL", "REWRITE_CLARIFY");
            }
            if (!query.isString() || !clarify.isNull()
                    || !safeText(query.asString(), Math.min(1000, properties.getMaxQuestionChars())))
                return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
            String rewritten = query.asString().strip();
            if (normalized(original).equals(normalized(rewritten)))
                return Result.stop("MODEL", "REWRITE_DUPLICATE_QUERY");
            if (UNSAFE.matcher(fold(rewritten)).matches() || rewritten.matches("(?s).*[<>`{}].*"))
                return Result.stop("MODEL", "UNSAFE_QUERY");
            if (!matches(NUMBERS, normalized(original)).equals(matches(NUMBERS, normalized(rewritten))))
                return Result.stop("MODEL", "CONSTRAINT_CHANGED");
            String originalFolded = constraintText(original);
            String rewrittenFolded = constraintText(rewritten);
            if (!matches(NEGATED_SUBJECT, originalFolded).equals(matches(NEGATED_SUBJECT, rewrittenFolded)))
                return Result.stop("MODEL", "CONSTRAINT_CHANGED");
            for (String constraint : matches(CONSTRAINT, originalFolded))
                if (!rewrittenFolded.contains(constraint.strip().replaceAll("[?.!]+$", "")))
                    return Result.stop("MODEL", "CONSTRAINT_CHANGED");
            // Reject newly introduced negation/conditions too. Semantic equivalence still relies on the prompt.
            if (CONSTRAINT.matcher(originalFolded).find() != CONSTRAINT.matcher(rewrittenFolded).find())
                return Result.stop("MODEL", "CONSTRAINT_CHANGED");
            String sourceTopics = topicText(originalFolded);
            String searchTopics = topicText(rewrittenFolded);
            if (ML_TERM.matcher(sourceTopics).find() && !ML_TERM.matcher(searchTopics).find())
                return Result.stop("MODEL", "ENTITY_CHANGED");
            if (AI_NAMES.matcher(originalFolded).find() && !AI_TERM.matcher(searchTopics).find())
                return Result.stop("MODEL", "ENTITY_CHANGED");
            String originalRelation = membership(sourceTopics);
            if (originalRelation != null && !originalRelation.equals(membership(searchTopics)))
                return Result.stop("MODEL", "RELATION_CHANGED");
            for (String entity : matches(ENTITIES, original))
                if (!Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(topicText(fold(entity)))
                        + "(?![\\p{L}\\p{N}_])").matcher(searchTopics).find())
                    return Result.stop("MODEL", "ENTITY_CHANGED");
            return new Result(decision, rewritten, null, "MODEL", "REWRITE_MODEL_SUCCESS");
        } catch (Exception invalid) {
            return Result.stop("MODEL", "REWRITE_INVALID_OUTPUT");
        }
    }

    private static String constraintText(String value) {
        String folded = fold(value);
        // Only the final particle of an explicit "có … không?" question is optional.
        return YES_NO_ENDING.matcher(folded).find() && !folded.endsWith("thi khong?")
                ? folded.substring(0, folded.lastIndexOf("khong")).stripTrailing() : folded;
    }

    private static String topicText(String folded) {
        return AI_NAMES.matcher(ML_NAMES.matcher(folded).replaceAll("ml")).replaceAll("ai");
    }

    private static String membership(String topics) {
        var part = PART_OF.matcher(topics);
        if (part.find()) return part.group(1) + "/" + part.group(2);
        var includes = INCLUDES.matcher(topics);
        return includes.find() ? includes.group(2) + "/" + includes.group(1) : null;
    }

    private static boolean safeText(String value, int max) {
        return !value.isBlank() && value.length() <= max
                && value.codePoints().noneMatch(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT);
    }
    public static String normalized(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFKC)
                .replaceAll("(?U)\\s+", " ").strip().toLowerCase(Locale.ROOT);
    }
    private static String fold(String value) {
        return Normalizer.normalize(normalized(value), Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replace('đ', 'd');
    }
    private static boolean missingReferent(String value) { return REFERENT.matcher(fold(value)).matches(); }
    private static List<String> matches(Pattern pattern, String value) {
        return pattern.matcher(value).results().map(java.util.regex.MatchResult::group).toList();
    }
}
