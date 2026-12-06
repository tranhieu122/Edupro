package com.hieu.edurepo.assistant.service;

import com.hieu.edurepo.assistant.mcp.AssistantDataAuthorization;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.UserRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class AdminUserQueryService {
    public static final String SUMMARY = "get_admin_user_summary";
    public static final String ROLES = "get_role_catalog";
    public static final String SEARCH = "search_users";
    public static final String ACCESS = "get_user_access_status";
    public static final Set<String> TOOLS = Set.of(SUMMARY, ROLES, SEARCH, ACCESS);

    private static final String UNLOCKED = "(u.login_locked_until is null or u.login_locked_until <= :now)";
    private static final String COLUMNS = "select u.id,u.username,u.full_name,u.login_locked_until,u.enabled from users u ";
    private final JdbcClient jdbc;
    private final UserRepository users;
    private final Clock clock;

    public AdminUserQueryService(JdbcClient jdbc, UserRepository users, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.clock = clock;
    }

    public record Account(long id, String username, String fullName, List<RoleName> roles,
                          boolean enabled, boolean locked, String lockedUntil) {}
    public record RoleCount(RoleName role, long userCount, long activeCount) {}
    public record RoleDescription(RoleName code, String displayName, List<String> capabilities) {}
    private record AccountRow(long id, String username, String name, LocalDateTime lockUntil, boolean enabled) {}

    public static final List<RoleDescription> CATALOG = List.of(
            new RoleDescription(RoleName.ADMIN, "Quản trị viên", List.of(
                    "Quản lý người dùng và vai trò trên màn hình quản trị",
                    "Quản lý danh mục và chỉ mục RAG",
                    "Kiểm duyệt, công bố hoặc lưu trữ tài liệu theo quy trình",
                    "Sử dụng AI hỗ trợ Rubric theo phạm vi được cấp")),
            new RoleDescription(RoleName.REVIEWER, "Người kiểm duyệt", List.of(
                    "Xem và đánh giá tài liệu được phép kiểm duyệt theo Rubric",
                    "Phê duyệt, từ chối hoặc yêu cầu chỉnh sửa theo quy trình",
                    "Dùng AI hỗ trợ Rubric cho tài liệu đủ điều kiện")),
            new RoleDescription(RoleName.SUBMITTER, "Người đóng góp", List.of(
                    "Tạo bản nháp và nộp học liệu", "Quản lý tài liệu của mình và gửi lại bản chỉnh sửa")),
            new RoleDescription(RoleName.USER, "Người dùng", List.of(
                    "Tìm kiếm, đọc và tải học liệu đã công bố", "Lưu và đánh giá học liệu theo quyền của tài khoản")));

    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Map<String, Object> execute(long actorId, String tool, JsonNode args) {
        if (!AssistantDataAuthorization.canUseTool(users.findById(actorId).orElse(null), tool)
                || !TOOLS.contains(tool)) {
            return error("ACCESS_DENIED", "Chỉ quản trị viên mới có thể tra cứu dữ liệu này.");
        }
        try {
            LocalDateTime now = LocalDateTime.now(clock);
            return switch (tool) {
                case SUMMARY -> { fields(args, Set.of()); yield summary(now); }
                case ROLES -> { fields(args, Set.of()); yield Map.of("roles", CATALOG); }
                case SEARCH -> search(args, now);
                case ACCESS -> detail(args, now);
                default -> throw new IllegalArgumentException();
            };
        } catch (IllegalArgumentException e) {
            return error("INVALID_ARGUMENT", "Tham số tra cứu không hợp lệ.");
        }
    }

    private Map<String, Object> summary(LocalDateTime now) {
        var totals = jdbc.sql("""
                select count(*) total, count(case when u.enabled = true then 1 end) enabled_count,
                       count(case when u.login_locked_until > :now then 1 end) locked_count,
                       count(case when u.enabled = true and
                           (u.login_locked_until is null or u.login_locked_until <= :now) then 1 end) active_count,
                       count(case when (select count(*) from user_roles ur where ur.user_id=u.id) > 1 then 1 end) multi_count
                from users u where u.deleted_at is null
                """).param("now", now).query((rs, n) -> Map.<String, Object>of(
                "totalUsers", rs.getLong("total"), "enabledUsers", rs.getLong("enabled_count"),
                "disabledUsers", rs.getLong("total") - rs.getLong("enabled_count"),
                "lockedUsers", rs.getLong("locked_count"), "activeUsers", rs.getLong("active_count"),
                "usersWithMultipleRoles", rs.getLong("multi_count"))).single();

        var counts = new EnumMap<RoleName, RoleCount>(RoleName.class);
        jdbc.sql("""
                select r.name, count(*) member_count,
                       count(case when u.enabled = true and
                           (u.login_locked_until is null or u.login_locked_until <= :now) then 1 end) active_count
                from roles r join user_roles ur on r.id=ur.role_id
                join users u on u.id=ur.user_id where u.deleted_at is null group by r.name
                """).param("now", now).query((rs, n) -> new RoleCount(RoleName.valueOf(rs.getString("name")),
                rs.getLong("member_count"), rs.getLong("active_count"))).list()
                .forEach(count -> counts.put(count.role(), count));
        var result = new LinkedHashMap<>(totals);
        result.put("roleDistribution", Arrays.stream(RoleName.values())
                .map(role -> counts.getOrDefault(role, new RoleCount(role, 0, 0))).toList());
        result.put("generatedAt", now.toString());
        return result;
    }

    private Map<String, Object> search(JsonNode args, LocalDateTime now) {
        fields(args, Set.of("keyword", "roleFilter", "enabled", "locked", "page", "limit", "sort"));
        int page = integer(args, "page", 0, 0, 10_000);
        int limit = integer(args, "limit", 10, 1, 20);
        String sort = switch (string(args, "sort", 20, "username,asc")) {
            case "username,asc" -> "lower(u.username),u.id";
            case "username,desc" -> "lower(u.username) desc,u.id";
            case "id,desc" -> "u.id desc";
            default -> throw new IllegalArgumentException();
        };
        var params = new HashMap<String, Object>();
        var where = new StringBuilder(" where u.deleted_at is null");
        String keyword = string(args, "keyword", 100, "");
        if (!keyword.isEmpty()) {
            where.append(" and (lower(u.username) like :keyword escape '!' or lower(u.full_name) like :keyword escape '!')");
            params.put("keyword", "%" + keyword.toLowerCase(Locale.ROOT)
                    .replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        if (args.has("roleFilter")) {
            String role = RoleName.valueOf(string(args, "roleFilter", 16, "")).name();
            where.append(" and exists (select 1 from user_roles ur join roles r on r.id=ur.role_id"
                    + " where ur.user_id=u.id and r.name=:roleFilter)");
            params.put("roleFilter", role);
        }
        if (args.has("enabled")) {
            where.append(" and u.enabled=:enabled");
            params.put("enabled", bool(args, "enabled"));
        }
        if (args.has("locked")) {
            where.append(bool(args, "locked") ? " and u.login_locked_until > :now" : " and " + UNLOCKED);
            params.put("now", now);
        }
        long total = jdbc.sql("select count(*) from users u" + where).params(params).query(Long.class).single();
        var rows = jdbc.sql(COLUMNS + where + " order by " + sort + " limit :limit offset :offset")
                .params(params).param("limit", limit).param("offset", (long) page * limit)
                .query(AdminUserQueryService::row).list();
        return Map.of("items", accounts(rows, now), "page", page, "limit", limit, "totalElements", total,
                "totalPages", (total + limit - 1) / limit, "hasNext", ((long) page + 1) * limit < total);
    }

    private Map<String, Object> detail(JsonNode args, LocalDateTime now) {
        fields(args, Set.of("username", "targetUserId"));
        if (args.size() != 1) throw new IllegalArgumentException();
        var query = args.has("username")
                ? jdbc.sql(COLUMNS + "where u.deleted_at is null and lower(u.username)=:target")
                    .param("target", string(args, "username", 255, "").toLowerCase(Locale.ROOT))
                : jdbc.sql(COLUMNS + "where u.deleted_at is null and u.id=:target")
                    .param("target", positiveId(args.path("targetUserId")));
        var result = accounts(query.query(AdminUserQueryService::row).list(), now);
        if (result.size() != 1) return error(result.isEmpty() ? "USER_NOT_FOUND" : "AMBIGUOUS_USER",
                result.isEmpty() ? "Không tìm thấy tài khoản." : "Có nhiều kết quả. Hãy dùng ID tài khoản.");
        Account account = result.getFirst();
        return Map.of("account", account, "effectiveAccess",
                CATALOG.stream().filter(role -> account.enabled() && !account.locked()
                        && account.roles().contains(role.code())).toList());
    }

    private List<Account> accounts(List<AccountRow> rows, LocalDateTime now) {
        if (rows.isEmpty()) return List.of();
        var roles = new HashMap<Long, List<RoleName>>();
        jdbc.sql("""
                select ur.user_id,r.name from user_roles ur join roles r on r.id=ur.role_id
                where ur.user_id in (:ids) order by r.name
                """).param("ids", rows.stream().map(AccountRow::id).toList()).query((rs, n) -> {
            roles.computeIfAbsent(rs.getLong("user_id"), id -> new ArrayList<>())
                    .add(RoleName.valueOf(rs.getString("name")));
            return n;
        }).list();
        return rows.stream().map(row -> {
            boolean locked = row.lockUntil() != null && row.lockUntil().isAfter(now);
            String username = row.username();
            int at = username.indexOf('@');
            if (at >= 0) username = username.substring(0, Math.min(at, 2)) + "***" + username.substring(at);
            return new Account(row.id(), username, row.name(), List.copyOf(roles.getOrDefault(row.id(), List.of())),
                    row.enabled(), locked, locked ? row.lockUntil().toString() : null);
        }).toList();
    }

    private static AccountRow row(java.sql.ResultSet rs, int index) throws java.sql.SQLException {
        return new AccountRow(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"),
                rs.getObject("login_locked_until", LocalDateTime.class), rs.getBoolean("enabled"));
    }

    private static void fields(JsonNode args, Set<String> allowed) {
        if (!args.isObject() || !allowed.containsAll(args.propertyNames())) throw new IllegalArgumentException();
    }

    private static String string(JsonNode args, String key, int max, String fallback) {
        if (!args.has(key)) return fallback;
        var node = args.path(key);
        if (!node.isString() || node.asString().length() > max || node.asString().isBlank())
            throw new IllegalArgumentException();
        return node.asString().strip();
    }

    private static int integer(JsonNode args, String key, int fallback, int min, int max) {
        if (!args.has(key)) return fallback;
        long number = positiveId(args.path(key), min);
        if (number > max) throw new IllegalArgumentException();
        return (int) number;
    }

    private static long positiveId(JsonNode node) {
        return positiveId(node, 1);
    }

    private static long positiveId(JsonNode node, int min) {
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() < min)
            throw new IllegalArgumentException();
        return node.asLong();
    }

    private static boolean bool(JsonNode args, String key) {
        if (!args.path(key).isBoolean()) throw new IllegalArgumentException();
        return args.path(key).asBoolean();
    }

    private static Map<String, Object> error(String code, String message) {
        return Map.of("error", code, "message", message);
    }
}
