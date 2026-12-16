package com.hieu.edurepo.enums;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Giới tính người dùng cho biểu mẫu đăng ký và hồ sơ cá nhân.
 */
public enum Gender {
    MALE("Nam"),
    FEMALE("Nữ"),
    OTHER("Khác");

    private static final Map<String, String> OPTIONS;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        for (Gender value : values()) {
            map.put(value.name(), value.label);
        }
        OPTIONS = Collections.unmodifiableMap(map);
    }

    private final String label;

    Gender(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public static Map<String, String> options() {
        return OPTIONS;
    }

    public static boolean isValid(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        return OPTIONS.containsKey(raw.trim().toUpperCase(Locale.ROOT));
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!OPTIONS.containsKey(normalized)) {
            throw new IllegalArgumentException("Giới tính không hợp lệ.");
        }
        return normalized;
    }

    public static String labelOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return OPTIONS.getOrDefault(raw.trim().toUpperCase(Locale.ROOT), "");
    }
}
