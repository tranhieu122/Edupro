package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.enums.RoleName;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

import static com.hieu.edurepo.assistant.service.AdminUserQueryService.*;

public record AdminUserQuestion(String tool, Map<String, Object> arguments, Set<RoleName> roles,
                                boolean activeOnly, boolean countOnly) {
    private static final Pattern TARGET = Pattern.compile(
            "(?iu)^(?:tài khoản|tai khoan|username|user account)\\s+([\\p{L}\\p{N}_@.-]+)\\s+");
    private static final Pattern KEYWORD = Pattern.compile(
            "(?iu)^(?:tìm|tim|search|tra cứu|tra cuu)\\s+(?:người dùng|nguoi dung|tài khoản|tai khoan|users?)\\s+(?:(?:có tên|co ten|có username|co username|username|named)\\s+)?(.+?)\\s*[?!.]?$");
    private static final Pattern TARGET_ID = Pattern.compile("^(?:(?:tra cuu|xem|tim) )?tai khoan (?:id\\s*|#)([1-9]\\d{0,18})(?:\\b.*)?$");
    private static final Pattern WRITE = Pattern.compile(
            "^(?:(?:hay|vui long|please) )?(?:khoa|mo khoa|xoa|vo hieu hoa|kich hoat|doi|cap|thu hoi|dat lai|lock|unlock|delete|disable|enable|reset|change|grant|revoke)\\b");
    private static final Pattern LIMIT = Pattern.compile("\\b(?:toi da|top|limit)\\s+(\\d{1,3})\\b");
    private static final Pattern PAGE = Pattern.compile("\\b(?:trang|page)\\s+(\\d+)\\b");
    private static final Pattern DOCUMENT_QUERY = Pattern.compile(
            "\\b(?:(?:tim|tra cuu|liet ke|danh sach|xoa|doi|thong ke|bao nhieu|co san)\\s+(?:cac\\s+)?(?:tai lieu|hoc lieu)|(?:search|list|count|delete)\\s+documents?)\\b");
    private static final Pattern ACADEMIC_KNOWLEDGE_SUBJECT = Pattern.compile(
            "\\b(?:java|spring(?:\\s+boot|\\s+security|\\s+mvc)?|hibernate|jpa|mysql|sql|postgresql|mongodb|"
            + "docker|kubernetes|microservices?|rest\\s*api|graphql|jwt|oauth2?|http|tcp|udp|dns|osi|"
            + "python|javascript|typescript|react|angular|vue|node\\.?js|html|css|oop|interface|abstract|"
            + "design\\s+pattern|singleton|factory|mvc|mvvm|controller|service|repository|middleware|"
            + "machine\\s+learning|deep\\s+learning|neural\\s+network|transformer|llm|rag|embedding|"
            + "cau\\s+truc\\s+du\\s+lieu|giai\\s+thuat|thuat\\s+toan|co\\s+so\\s+du\\s+lieu|mang\\s+may\\s+tinh|"
            + "he\\s+dieu\\s+hanh|kien\\s+truc\\s+may\\s+tinh|tri\\s+tue\\s+nhan\\s+tao|hoc\\s+may)\\b");
    private static final Pattern KNOWLEDGE_PHRASE = Pattern.compile(
            "\\b(?:co\\s+vai\\s+tro\\s+gi|dong\\s+vai\\s+tro\\s+gi|vai\\s+tro\\s+cua\\s+(?:tang|lop|thanh\\s+phan|may\\s+chu|embedded|server|filter|controller|service|repository|di|ioc|bean|jvm|servlet|index|cache)|"
            + "co\\s+quyen\\s+gi\\s+trong|co\\s+san\\s+(?:nhung|cac)?\\s*(?:phuong\\s+thuc|ham|thu\\s+vien|annotation|lop|method|may\\s+chu|tinh\\s+nang)|"
            + "trong\\s+(?:ung\\s+dung\\s+java|ung\\s+dung\\s+web|spring(?:\\s+boot|\\s+security|\\s+mvc)?|co\\s+so\\s+du\\s+lieu|he\\s+quan\\s+tri|mysql|postgresql|oracle|sql\\s+server|"
            + "quy\\s+trinh\\s+phat\\s+trien\\s+phan\\s+mem|quy\\s+trinh\\s+code\\s+review|software\\s+development|git|github|pull\\s+request|linux|unix|he\\s+dieu\\s+hanh|rbac\\s+cua))\\b");
    private static final Pattern EXPLICIT_EDUREPO_SYSTEM_SCOPE = Pattern.compile(
            "\\b(?:edurepo|submitter|nguoi\\s+dong\\s+gop|rubric|tai\\s+khoan\\s+(?:id|#|[a-z0-9_@.-]+\\s+(?:bi\\s+khoa|hoat\\s+dong|trang\\s+thai|co\\s+vai\\s+tro|co\\s+quyen))|"
            + "(?:trong|tren|cua)\\s+he\\s+thong\\s+(?:nay|hien|edurepo)|he\\s+thong\\s+hien\\s+co|duyet\\s+tai\\s+lieu|duyet\\s+bai)\\b");
    private static final Pattern NEXT_PAGE = Pattern.compile("\\b(trang tiep theo|trang ke tiep|next page)\\b");
    private static final String ROLE_NAME = "(?:" + String.join("|", Arrays.stream(RoleName.values())
            .map(role -> role.name().toLowerCase(Locale.ROOT)).toList())
            + "|quan tri vien|nguoi kiem duyet|nguoi dong gop|nguoi dung)";
    private static final String ROLE_GROUP = "(?:(?:vai tro|role) )?" + ROLE_NAME
            + "(?:(?: va | voi | and |, ?)" + ROLE_NAME + ")*";
    private static final Pattern ROLE_CAPABILITY = Pattern.compile(
            "(?:" + ROLE_GROUP + "|(?:cac |nhung )?(?:vai tro|roles?)) "
            + "(?:(?:co |co nhung )?(?:quyen|vai tro) (?:gi|nao)|duoc lam gi|co the lam gi|duoc duyet(?: tai lieu)?|permissions)"
            + "|so sanh (?:quyen (?:cua )?)?" + ROLE_GROUP + "|what can " + ROLE_GROUP + " do"
            + "|" + ROLE_GROUP + " khac (?:nhau|" + ROLE_NAME + ")(?: nhu the nao| the nao| o diem nao)?"
            + "|(?:vai tro nao duoc duyet(?: tai lieu)?|(?:co )?(?:nhung |cac )?vai tro nao)");
    private static final Pattern ROLE_CAPABILITY_PREFIX = Pattern.compile(
            "^(?:quyen han|quyen|permissions) cua " + ROLE_GROUP + "(?: (?:la gi|nhu the nao))?$");
    private static final Pattern ACCOUNT_OR_ROLE_COUNT = Pattern.compile(
            "^(?:(?:hien |dang )?co )?(?:bao nhieu|tong so|so luong|thong ke|how many|count) "
            + "(?:cac )?(?:nguoi dung|tai khoan|usernames?|users?|accounts?|vai tro|roles?|" + ROLE_NAME + ")"
            + "(?: (?:(?:dang|khong|chua) )?(?:bi khoa|hoat dong|duoc bat|vo hieu hoa))*$");
    private static final Pattern MULTI_ROLE_COUNT = Pattern.compile(
            "^(?:(?:hien |dang )?co )?(?:bao nhieu|tong so|so luong|thong ke|how many|count) "
            + ROLE_GROUP + "$");

    private static String localSubject(String question) {
        // Only remove local scope. A qualifier such as "trong <technology>" is part of the subject.
        return question.replaceAll("\\b(?:(?:trong|tren|cua) )?(?:he thong(?: edurepo)?|edurepo)\\b", "")
                .replaceAll("[`?!.]", "").replaceAll("\\s+", " ").strip();
    }

    private static boolean asksRoleCapability(String question) {
        String subject = localSubject(question);
        return ROLE_CAPABILITY.matcher(subject).matches()
                || ROLE_CAPABILITY_PREFIX.matcher(subject).matches()
                || subject.matches("^(?:vai tro|role) " + ROLE_NAME + " (?:la gi|nghia la gi)$");
    }

    public static Optional<AdminUserQuestion> parse(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String q = Normalizer.normalize(raw.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd').replaceAll("\\s+", " ");
        if (DOCUMENT_QUERY.matcher(q).find()) return Optional.empty();
        boolean explicitEduRepoScope = EXPLICIT_EDUREPO_SYSTEM_SCOPE.matcher(q).find();
        if (!explicitEduRepoScope && KNOWLEDGE_PHRASE.matcher(q).find()) {
            return Optional.empty();
        }
        boolean mentionsEduRepoAdminScope = q.contains("edurepo")
                || q.matches(".*\\b(submitter|reviewer|admin|nguoi kiem duyet|nguoi dong gop|tai khoan|nguoi dung|username|accounts?|rubric)\\b.*");
        if (!explicitEduRepoScope && ACADEMIC_KNOWLEDGE_SUBJECT.matcher(q).find()
                && !q.matches(".*\\b(tai khoan|username|accounts?)\\b.*")) {
            return Optional.empty();
        }
        if (!mentionsEduRepoAdminScope
                && (KNOWLEDGE_PHRASE.matcher(q).find()
                || (ACADEMIC_KNOWLEDGE_SUBJECT.matcher(q).find()
                    && !q.matches(".*\\b(nguoi dung|tai khoan|username|accounts?)\\b.*")))) {
            return Optional.empty();
        }
        var roles = EnumSet.noneOf(RoleName.class);
        for (RoleName role : RoleName.values()) {
            if (Pattern.compile("\\b" + role.name().toLowerCase(Locale.ROOT) + "s?\\b").matcher(q).find())
                roles.add(role);
        }
        if (q.contains("quan tri vien")) roles.add(RoleName.ADMIN);
        if (q.contains("nguoi kiem duyet")) roles.add(RoleName.REVIEWER);
        if (q.contains("nguoi dong gop")) roles.add(RoleName.SUBMITTER);
        boolean account = q.matches(".*\\b(nguoi dung|tai khoan|username|users?|accounts?)\\b.*");
        boolean roleTopic = !roles.isEmpty() || q.matches(".*\\b(vai tro|roles?|phan quyen)\\b.*");
        boolean count = q.matches(".*\\b(bao nhieu|thong ke|tong so|so luong|how many|count)\\b.*");
        boolean disabled = q.matches(".*\\b(vo hieu hoa|disabled|inactive|khong hoat dong)\\b.*");
        boolean locked = q.matches(".*\\b(bi khoa|dang khoa|locked)\\b.*");
        boolean unlocked = q.matches(".*\\b(khong bi khoa|chua bi khoa|unlocked|not locked)\\b.*");
        boolean enabled = q.matches(".*\\b(duoc bat|enabled)\\b.*");
        boolean active = !disabled && q.matches(".*\\b(hoat dong|active)\\b.*");
        if (WRITE.matcher(q).find() && (account || roleTopic || q.matches(".*\\b(mat khau|password)\\b.*\\b(cho|for)\\b.*")))
            return of("READ_ONLY", Map.of(), roles, false);

        var targetId = TARGET_ID.matcher(q);
        if (targetId.matches()) {
            try {
                return of(ACCESS, Map.of("targetUserId", Long.parseLong(targetId.group(1))), roles, active);
            } catch (NumberFormatException e) {
                return of("CLARIFY", Map.of(), roles, active);
            }
        }
        var target = TARGET.matcher(raw.strip());
        if (target.find() && q.matches(".*\\b(vai tro|quyen|khoa|hoat dong|trang thai|roles?|locked|status|active)\\b.*")
                && !Set.of("này", "nay", "đang", "dang", "nào", "nao", "bị", "bi", "có", "co", "hiện", "hien", "tôi", "toi", "của", "cua")
                    .contains(target.group(1).toLowerCase(Locale.ROOT))
                && !count) {
            return of(ACCESS, Map.of("username", target.group(1)), roles, active);
        }
        boolean accountCount = count && ACCOUNT_OR_ROLE_COUNT.matcher(localSubject(q)).matches();
        if (count && roles.size() > 1 && MULTI_ROLE_COUNT.matcher(localSubject(q)).matches())
            return of(SUMMARY, Map.of(), roles, active);
        if (accountCount && !locked && !unlocked && !disabled && !enabled)
            return of(SUMMARY, Map.of(), roles, active);

        var keyword = KEYWORD.matcher(raw.strip());
        if (keyword.matches()) return of(SEARCH, Map.of("keyword", keyword.group(1).strip()), roles, false);

        boolean rubric = q.contains("rubric") && q.matches(".*\\b(ai duoc|ai co quyen|vai tro nao)\\b.*");
        boolean systemRoles = q.matches(".*\\b(cac quyen trong he thong|danh sach vai tro|liet ke (cac )?vai tro|role catalog|list roles)\\b.*");
        if (rubric || systemRoles || (roleTopic && asksRoleCapability(q))) {
            Set<RoleName> selected = roles;
            if (rubric || (roles.isEmpty() && q.contains("duoc duyet")))
                selected = Set.of(RoleName.ADMIN, RoleName.REVIEWER);
            return of(ROLES, Map.of(), selected, false);
        }

        boolean nextPage = NEXT_PAGE.matcher(q).find();
        boolean list = q.matches(".*\\b(danh sach|liet ke|cho xem|cho toi xem|trang tiep theo|list|show)\\b.*");
        if ((list && (account || roleTopic)) || (account && (locked || unlocked || disabled || enabled))
                || accountCount || (nextPage && (account || roleTopic))) {
            var args = new LinkedHashMap<String, Object>();
            if (roles.size() > 1) return of("CLARIFY", Map.of(), roles, false);
            if (roles.size() == 1) args.put("roleFilter", roles.iterator().next().name());
            if (locked || unlocked) args.put("locked", !unlocked);
            if (disabled) args.put("enabled", false);
            else if (enabled) args.put("enabled", true);
            if (active && !disabled) {
                args.put("enabled", true);
                if (!locked || unlocked) args.put("locked", false);
            }
            var limit = LIMIT.matcher(q);
            if (limit.find()) args.put("limit", Math.max(1, Math.min(20, Integer.parseInt(limit.group(1)))));
            var page = PAGE.matcher(q);
            if (page.find()) {
                if (page.group(1).length() > 5) return of("PAGE_REQUIRED", Map.of(), roles, false);
                int requestedPage = Integer.parseInt(page.group(1));
                if (requestedPage < 1 || requestedPage > 10_001) return of("PAGE_REQUIRED", Map.of(), roles, false);
                args.put("page", requestedPage - 1);
            } else if (nextPage) {
                return of("PAGE_REQUIRED", Map.of(), roles, false);
            }
            if (accountCount) {
                args.put("limit", 1);
                args.remove("page");
                return Optional.of(new AdminUserQuestion(SEARCH, Map.copyOf(args), Set.copyOf(roles), active, true));
            }
            return of(SEARCH, Map.copyOf(args), roles, active);
        }
        if (q.matches(".*\\b(he thong|edurepo)\\b.*\\b(nguoi dung|tai khoan)\\b.*")
                || q.matches("^(tim|tra cuu|search|xem)\\s+(tai khoan|nguoi dung|users?)\\s*[?!.]?$"))
            return of("CLARIFY", Map.of(), roles, false);
        return Optional.empty();
    }

    private static Optional<AdminUserQuestion> of(String tool, Map<String, Object> args,
                                                   Set<RoleName> roles, boolean active) {
        return Optional.of(new AdminUserQuestion(tool, args, Set.copyOf(roles), active, false));
    }
}
