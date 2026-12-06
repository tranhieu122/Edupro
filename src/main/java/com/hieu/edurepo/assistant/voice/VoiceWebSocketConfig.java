package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.security.CustomUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.util.Map;

@Configuration
@EnableWebSocket
@EnableConfigurationProperties(VoiceProperties.class)
public class VoiceWebSocketConfig implements WebSocketConfigurer {
    private final VoiceWebSocketHandler handler;

    public VoiceWebSocketConfig(VoiceWebSocketHandler handler) { this.handler = handler; }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Spring's default same-origin restriction remains active; the interceptor also
        // rejects non-browser/no-Origin and verifies the authenticated HTTP session.
        registry.addHandler(handler, "/ws/assistant/voice")
                .addInterceptors(new VoiceHandshakeInterceptor());
    }

    static final class VoiceHandshakeInterceptor implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request,
                org.springframework.http.server.ServerHttpResponse response,
                org.springframework.web.socket.WebSocketHandler wsHandler,
                Map<String, Object> attributes) {
            if (!(request instanceof ServletServerHttpRequest servletRequest)) return false;
            HttpServletRequest http = servletRequest.getServletRequest();
            if (!(http.getUserPrincipal() instanceof Authentication auth)
                    || !auth.isAuthenticated()
                    || !(auth.getPrincipal() instanceof CustomUserPrincipal principal)
                    || !principal.isEnabled() || !principal.isAccountNonLocked()) return false;
            String originHeader = request.getHeaders().getOrigin();
            if (originHeader == null || originHeader.isBlank()) return false;
            try {
                URI origin = URI.create(originHeader);
                URI target = request.getURI();
                if (!origin.getScheme().equalsIgnoreCase(target.getScheme())
                        || !origin.getHost().equalsIgnoreCase(target.getHost())
                        || port(origin) != port(target)
                        || origin.getRawUserInfo() != null
                        || origin.getRawPath() != null && !origin.getRawPath().isEmpty()) return false;
            } catch (IllegalArgumentException | NullPointerException exception) {
                return false;
            }
            HttpSession session = http.getSession(false);
            if (session == null) return false;
            attributes.put("voiceUserId", principal.getId());
            attributes.put("voiceHttpSession", session);
            return true;
        }

        private static int port(URI uri) {
            if (uri.getPort() >= 0) return uri.getPort();
            return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request,
                org.springframework.http.server.ServerHttpResponse response,
                org.springframework.web.socket.WebSocketHandler wsHandler, Exception exception) { }
    }
}
