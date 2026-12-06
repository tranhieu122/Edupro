package com.hieu.edurepo.assistant.voice;

import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VoiceHandshakeTest {
    @Test
    void requiresAuthenticatedSameOriginBrowserSession() {
        var interceptor = new VoiceWebSocketConfig.VoiceHandshakeInterceptor();
        var request = new MockHttpServletRequest("GET", "/ws/assistant/voice");
        request.setScheme("http");
        request.setServerName("localhost");
        request.setServerPort(8080);
        request.addHeader("Origin", "http://localhost:8080");
        request.getSession(true);
        Authentication auth = mock(Authentication.class);
        CustomUserPrincipal principal = mock(CustomUserPrincipal.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn(principal);
        when(principal.isEnabled()).thenReturn(true);
        when(principal.isAccountNonLocked()).thenReturn(true);
        when(principal.getId()).thenReturn(42L);
        request.setUserPrincipal(auth);
        var attributes = new HashMap<String, Object>();
        assertThat(interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class), attributes)).isTrue();
        assertThat(attributes).containsEntry("voiceUserId", 42L);

        request.removeHeader("Origin");
        request.addHeader("Origin", "https://evil.example");
        assertThat(interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class), new HashMap<>())).isFalse();
        request.setUserPrincipal(null);
        assertThat(interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                new ServletServerHttpResponse(new MockHttpServletResponse()),
                mock(WebSocketHandler.class), new HashMap<>())).isFalse();
    }
}
