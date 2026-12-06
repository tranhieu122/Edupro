package com.hieu.edurepo.assistant.model;

/**
 * Lỗi nghiệp vụ có HTTP status và code ổn định cho frontend.
 * Message chỉ chứa nội dung an toàn đã kiểm soát.
 */
public class AssistantFailure extends RuntimeException {
    public final int status;
    public final String code;
    public AssistantFailure(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
    public AssistantFailure(int status, String code, String message, Throwable cause) {
        super(message, cause); this.status = status; this.code = code;
    }
    public static AssistantFailure missing() {
        return new AssistantFailure(404, "NOT_AVAILABLE", "Hội thoại hoặc tài liệu không còn truy cập được.");
    }
}
