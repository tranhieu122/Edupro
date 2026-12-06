package com.hieu.edurepo.assistant.model;

/**
 * Chế độ xử lý AI toàn hệ thống của EduRepo.
 * <ul>
 *   <li>{@link #LOCAL}: Không gọi API AI bên ngoài, không phụ thuộc OPENAI_API_KEY.</li>
 *   <li>{@link #HYBRID}: Mặc định — Local-first, chỉ gọi OpenAI khi thực sự cần và tự động hạ cấp khi lỗi.</li>
 *   <li>{@link #ADVANCED}: Ưu tiên OpenAI cho suy luận/tổng hợp phức tạp nhưng vẫn tận dụng cache, retrieval cục bộ và đầy đủ kiểm soát quyền/hạn mức.</li>
 * </ul>
 */
public enum AiProcessingMode {
    LOCAL,
    HYBRID,
    ADVANCED;

    public static AiProcessingMode parseOrDefault(String raw, AiProcessingMode fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return AiProcessingMode.valueOf(raw.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
