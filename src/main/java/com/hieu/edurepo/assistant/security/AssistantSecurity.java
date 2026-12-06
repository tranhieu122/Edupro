package com.hieu.edurepo.assistant.security;
import jakarta.servlet.http.*;
import java.io.IOException;
/**
 * Tiện ích để API assistant trả JSON 401/403 thay vì redirect HTML.
 * Trang web thường vẫn dùng cơ chế chuyển hướng đến trang đăng nhập.
 */
public final class AssistantSecurity {
    private AssistantSecurity() {}
    public static boolean isApi(HttpServletRequest request){
        String path=request.getRequestURI().substring(request.getContextPath().length());
        return path.startsWith("/api/assistant/") || path.startsWith("/api/admin/assistant/")
                || path.startsWith("/api/reviews/ai/") || path.startsWith("/api/rankings/")
                || path.startsWith("/api/documents/ai-metadata/");
    }
    public static void reject(HttpServletResponse response,int status) throws IOException {
        response.setStatus(status);response.setContentType("application/problem+json");response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control","no-store");
        response.getWriter().write(status==401?
            "{\"status\":401,\"code\":\"AUTH_REQUIRED\",\"detail\":\"Bạn cần đăng nhập lại.\"}":
            "{\"status\":403,\"code\":\"FORBIDDEN\",\"detail\":\"Không có quyền hoặc phiên bảo mật đã hết hạn. Hãy tải lại trang.\"}");
    }
}
