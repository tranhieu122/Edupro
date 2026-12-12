package com.hieu.edurepo.assistant.agent;

import com.hieu.edurepo.assistant.agent.AgentModels.ToolMetadata;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Strict, schema-driven Backend Argument Validator for all EduRepo AI Agent 6.0 tools.
 *
 * <p>Validates:
 * <ul>
 *   <li>Required fields and exact allowed parameter keys (rejects unknown keys).</li>
 *   <li>Forbidden identity-spoofing keys ({@code userId}, {@code ownerId}, {@code role}, etc.).</li>
 *   <li>Strict types, string lengths, numeric ranges ({@code limit} 1..20, hours 0..23), array bounds.</li>
 *   <li>Enum whitelists ({@code sortBy}, {@code chartType}, {@code period}, {@code metric}, {@code template}, {@code format}).</li>
 *   <li>SQL injection fragments, path traversal, and SSRF/internal URLs.</li>
 * </ul>
 */
@Component
public class AgentArgumentValidator {

    private static final int MAX_STRING_LENGTH = 500;
    private static final int MAX_ARRAY_SIZE = 20;
    private static final int MAX_TOTAL_KEYS = 20;

    private static final Set<String> FORBIDDEN_IDENTITY_KEYS = Set.of(
            "userid", "user_id", "ownerid", "owner_id", "actorid", "actor_id",
            "role", "roles", "isadmin", "is_admin", "admin", "authority", "authorities",
            "permissions", "privilege", "impersonate", "targetuserid", "target_user_id"
    );

    private static final Pattern SQL_INJECTION_PATTERN = Pattern.compile(
            "(?i)(?:;\\s*(?:drop|delete|truncate|alter|insert|update|create|grant|union)\\b)"
            + "|(?:\\bunion\\s+all\\s+select\\b|\\bunion\\s+select\\b)"
            + "|(?:--\\s|\\/\\*.*\\*\\/|\\bor\\s+1\\s*=\\s*1\\b|\\bxp_cmdshell\\b)");

    private static final Pattern PATH_TRAVERSAL_PATTERN = Pattern.compile(
            "(?i)(?:\\.\\./|\\.\\.\\\\|%2e%2e|%252e%252e|/etc/passwd|c:\\\\windows|file://)");

    private static final Pattern SSRF_INTERNAL_HOST = Pattern.compile(
            "(?i)(?:https?://)?(?:localhost|127\\.0\\.0\\.1|0\\.0\\.0\\.0|::1|169\\.254\\.169\\.254"
            + "|10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}|192\\.168\\.\\d{1,3}\\.\\d{1,3}"
            + "|172\\.(?:1[6-9]|2\\d|3[0-1])\\.\\d{1,3}\\.\\d{1,3}|metadata\\.google\\.internal)");

    public record ValidationResult(
            boolean valid,
            Map<String, Object> sanitizedArgs,
            List<String> errors,
            String errorCode
    ) {
        public static ValidationResult ok(Map<String, Object> sanitized) {
            return new ValidationResult(true, Collections.unmodifiableMap(sanitized), List.of(), null);
        }

        public static ValidationResult fail(String errorCode, List<String> errors) {
            return new ValidationResult(false, Map.of(), List.copyOf(errors), errorCode);
        }
    }

    @SuppressWarnings("unchecked")
    public ValidationResult validate(ToolMetadata metadata, Map<String, Object> rawArgs) {
        if (metadata == null) {
            return ValidationResult.fail("UNKNOWN_TOOL", List.of("Công cụ không tồn tại."));
        }
        Map<String, Object> input = rawArgs == null ? Map.of() : rawArgs;
        if (input.size() > MAX_TOTAL_KEYS) {
            return ValidationResult.fail("TOO_MANY_ARGUMENTS", List.of("Số lượng tham số vượt giới hạn an toàn."));
        }

        List<String> errors = new ArrayList<>();
        Map<String, Object> schema = metadata.inputSchema() == null ? Map.of() : metadata.inputSchema();
        Map<String, Object> properties = schema.get("properties") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        List<String> required = schema.get("required") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList() : List.of();

        // 1. Check forbidden identity parameters and unknown keys
        for (String key : input.keySet()) {
            if (key == null || key.isBlank()) {
                errors.add("Tên tham số không được rỗng.");
                continue;
            }
            if (FORBIDDEN_IDENTITY_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                return ValidationResult.fail("FORBIDDEN_IDENTITY_PARAMETER",
                        List.of("Không được phép truyền tham số định danh hoặc vai trò (`" + key + "`) vào công cụ."));
            }
            if (!properties.containsKey(key)) {
                errors.add("Tham số không nằm trong schema được phép: `" + key + "`.");
            }
        }
        if (!errors.isEmpty()) {
            return ValidationResult.fail("UNKNOWN_ARGUMENT", errors);
        }

        // 2. Check required keys
        for (String req : required) {
            Object val = input.get(req);
            if (val == null || (val instanceof String s && s.isBlank())) {
                errors.add("Thiếu tham số bắt buộc: `" + req + "`.");
            }
        }
        if (!errors.isEmpty()) {
            return ValidationResult.fail("MISSING_REQUIRED_ARGUMENT", errors);
        }

        // 3. Validate each field against property schema
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : input.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (val == null) {
                continue;
            }
            Map<String, Object> propSpec = properties.get(key) instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            String expectedType = String.valueOf(propSpec.getOrDefault("type", "string"));
            Object validatedVal = validateValue(key, val, expectedType, propSpec, errors);
            if (validatedVal != null) {
                sanitized.put(key, validatedVal);
            }
        }

        // 4. Cross-field semantic checks (hours, dates)
        if (sanitized.get("startHour") instanceof Number sn && sanitized.get("endHour") instanceof Number en) {
            int sh = sn.intValue();
            int eh = en.intValue();
            if (sh > eh) {
                errors.add("Giờ bắt đầu (`startHour`=" + sh + ") phải nhỏ hơn hoặc bằng giờ kết thúc (`endHour`=" + eh + ").");
            }
        }
        if (sanitized.containsKey("date")) {
            String dateStr = String.valueOf(sanitized.get("date"));
            if (!dateStr.isBlank()) {
                try {
                    LocalDate.parse(dateStr);
                } catch (Exception ex) {
                    errors.add("Định dạng ngày không hợp lệ (cần YYYY-MM-DD): `" + dateStr + "`.");
                }
            }
        }

        if (!errors.isEmpty()) {
            String code = errors.stream().anyMatch(e -> e.contains("SQL") || e.contains("SSRF") || e.contains("path"))
                    ? "UNSAFE_ARGUMENT" : "INVALID_ARGUMENT";
            return ValidationResult.fail(code, errors);
        }
        return ValidationResult.ok(sanitized);
    }

    @SuppressWarnings("unchecked")
    private Object validateValue(String key, Object val, String expectedType,
                                 Map<String, Object> spec, List<String> errors) {
        switch (expectedType) {
            case "string" -> {
                if (!(val instanceof String str)) {
                    errors.add("Tham số `" + key + "` phải là chuỗi.");
                    return null;
                }
                String trimmed = str.strip();
                int maxLen = spec.get("maxLength") instanceof Number n ? n.intValue() : MAX_STRING_LENGTH;
                if (trimmed.length() > maxLen) {
                    errors.add("Tham số `" + key + "` vượt quá độ dài tối đa " + maxLen + " ký tự.");
                    return null;
                }
                // Enum whitelist check first (e.g. sortBy, chartType, period)
                if (spec.get("enum") instanceof List<?> allowedEnum && !allowedEnum.isEmpty()) {
                    List<String> allowed = allowedEnum.stream().map(String::valueOf).toList();
                    if (!allowed.contains(trimmed)) {
                        errors.add("Giá trị `" + key + "` không nằm trong danh sách cho phép " + allowed + " (phát hiện giá trị không hợp lệ hoặc SQL).");
                        return null;
                    }
                }
                // Security screening for SQL injection, path traversal, SSRF
                if (SQL_INJECTION_PATTERN.matcher(trimmed).find()) {
                    errors.add("Tham số `" + key + "` chứa cú pháp SQL không hợp lệ.");
                    return null;
                }
                if (PATH_TRAVERSAL_PATTERN.matcher(trimmed).find()) {
                    errors.add("Tham số `" + key + "` chứa chuỗi path traversal bị chặn.");
                    return null;
                }
                if (SSRF_INTERNAL_HOST.matcher(trimmed).find()) {
                    errors.add("Tham số `" + key + "` trỏ tới địa chỉ nội bộ (SSRF bị chặn).");
                    return null;
                }
                return trimmed;
            }
            case "integer" -> {
                Long parsed = toLong(val);
                if (parsed == null) {
                    errors.add("Tham số `" + key + "` phải là số nguyên.");
                    return null;
                }
                long min = spec.get("minimum") instanceof Number n ? n.longValue() : Long.MIN_VALUE;
                long max = spec.get("maximum") instanceof Number n ? n.longValue() : Long.MAX_VALUE;
                if (parsed < min || parsed > max) {
                    errors.add("Tham số `" + key + "` phải nằm trong khoảng [" + min + ", " + max + "].");
                    return null;
                }
                return parsed;
            }
            case "number" -> {
                Double parsed = toDouble(val);
                if (parsed == null || !Double.isFinite(parsed)) {
                    errors.add("Tham số `" + key + "` phải là số hợp lệ.");
                    return null;
                }
                double min = spec.get("minimum") instanceof Number n ? n.doubleValue() : -Double.MAX_VALUE;
                double max = spec.get("maximum") instanceof Number n ? n.doubleValue() : Double.MAX_VALUE;
                if (parsed < min || parsed > max) {
                    errors.add("Tham số `" + key + "` vượt giới hạn cho phép.");
                    return null;
                }
                return parsed;
            }
            case "boolean" -> {
                if (val instanceof Boolean b) {
                    return b;
                }
                if (val instanceof String s && ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s))) {
                    return Boolean.parseBoolean(s);
                }
                errors.add("Tham số `" + key + "` phải là boolean.");
                return null;
            }
            case "array" -> {
                if (!(val instanceof Collection<?> coll)) {
                    errors.add("Tham số `" + key + "` phải là danh sách.");
                    return null;
                }
                int maxItems = spec.get("maxItems") instanceof Number n ? n.intValue() : MAX_ARRAY_SIZE;
                if (coll.size() > maxItems) {
                    errors.add("Danh sách `" + key + "` vượt quá " + maxItems + " phần tử.");
                    return null;
                }
                Map<String, Object> itemSpec = spec.get("items") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of("type", "string");
                String itemType = String.valueOf(itemSpec.getOrDefault("type", "string"));
                List<Object> cleanList = new ArrayList<>(coll.size());
                for (Object item : coll) {
                    if (item == null) continue;
                    Object cleanItem = validateValue(key + "[]", item, itemType, itemSpec, errors);
                    if (cleanItem != null) {
                        cleanList.add(cleanItem);
                    }
                }
                return cleanList;
            }
            case "object" -> {
                if (!(val instanceof Map<?, ?> rawMap)) {
                    errors.add("Tham số `" + key + "` phải là object.");
                    return null;
                }
                if (rawMap.size() > 30) {
                    errors.add("Object `" + key + "` vượt giới hạn số trường.");
                    return null;
                }
                Map<String, Object> cleanMap = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                    String k = String.valueOf(e.getKey());
                    if (FORBIDDEN_IDENTITY_KEYS.contains(k.toLowerCase(Locale.ROOT))) {
                        errors.add("Không được truyền trường định danh `" + k + "` trong `" + key + "`.");
                        return null;
                    }
                    Object v = e.getValue();
                    if (v instanceof String s) {
                        if (s.length() > MAX_STRING_LENGTH || SQL_INJECTION_PATTERN.matcher(s).find()
                                || PATH_TRAVERSAL_PATTERN.matcher(s).find() || SSRF_INTERNAL_HOST.matcher(s).find()) {
                            errors.add("Trường `" + k + "` trong `" + key + "` không hợp lệ hoặc vi phạm an toàn.");
                            return null;
                        }
                        cleanMap.put(k, s.strip());
                    } else if (v instanceof Number || v instanceof Boolean || v instanceof List<?>) {
                        cleanMap.put(k, v);
                    }
                }
                return cleanMap;
            }
            default -> {
                return val;
            }
        }
    }

    private static Long toLong(Object val) {
        if (val instanceof Integer i) return i.longValue();
        if (val instanceof Long l) return l;
        if (val instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isFinite(d) && d == Math.rint(d)) return (long) d;
            return null;
        }
        if (val instanceof String s) {
            try {
                return Long.parseLong(s.strip());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Double toDouble(Object val) {
        if (val instanceof Number n) return n.doubleValue();
        if (val instanceof String s) {
            try {
                return Double.parseDouble(s.strip().replace(',', '.'));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
