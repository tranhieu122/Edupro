package com.hieu.edurepo.enums;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Định hướng nghề nghiệp / chuyên môn công nghệ của người dùng.
 */
public enum CareerTrack {
    BACKEND_DEVELOPER("Backend Developer"),
    FRONTEND_DEVELOPER("Frontend Developer"),
    FULLSTACK_DEVELOPER("Full-Stack Developer"),
    AI_ENGINEER("AI Engineer"),
    QA_TESTER("QA / Software Tester"),
    JAVA_ENGINEER("Java Engineer"),
    PROMPT_ENGINEER("Prompt Engineer"),
    DATA_ENGINEER("Data Engineer"),
    DATA_SCIENTIST("Data Scientist"),
    DEVOPS_ENGINEER("DevOps Engineer"),
    MOBILE_DEVELOPER("Mobile Developer"),
    CYBERSECURITY_ENGINEER("Cybersecurity Engineer"),
    CLOUD_ENGINEER("Cloud Engineer"),
    UI_UX_DESIGNER("UI/UX Designer"),
    OTHER("Khác");

    private static final Map<String, String> OPTIONS;

    static {
        Map<String, String> map = new LinkedHashMap<>();
        for (CareerTrack value : values()) {
            map.put(value.name(), value.label);
        }
        OPTIONS = Collections.unmodifiableMap(map);
    }

    private final String label;

    CareerTrack(String label) {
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
            throw new IllegalArgumentException("Định hướng nghề nghiệp không hợp lệ.");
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
