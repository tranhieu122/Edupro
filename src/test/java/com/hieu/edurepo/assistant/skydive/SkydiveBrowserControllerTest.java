package com.hieu.edurepo.assistant.skydive;

import com.hieu.edurepo.assistant.model.AssistantFailure;
import com.hieu.edurepo.security.CustomUserPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SkydiveBrowserControllerTest {
    @Test void refusesAnonymousAndNonAdminBeforeStartingAnyProcess() {
        var service = mock(SkydiveBrowserService.class);
        var controller = new SkydiveBrowserController(service);
        assertEquals(403, assertThrows(AssistantFailure.class, () -> controller.status(null)).status);
        var user = mock(CustomUserPrincipal.class);
        when(user.isEnabled()).thenReturn(true);
        doReturn(List.of(new SimpleGrantedAuthority("ROLE_USER"))).when(user).getAuthorities();
        assertEquals(403, assertThrows(AssistantFailure.class, () -> controller.run(user,
                new SkydiveBrowserController.Request("Mở trang"))).status);
        verifyNoInteractions(service);
    }
    @Test void derivesBrowserOwnerFromAuthenticatedAdmin() {
        var service = mock(SkydiveBrowserService.class);
        var controller = new SkydiveBrowserController(service);
        var admin = mock(CustomUserPrincipal.class);
        when(admin.isEnabled()).thenReturn(true);
        when(admin.getId()).thenReturn(7L);
        doReturn(List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))).when(admin).getAuthorities();
        controller.run(admin, new SkydiveBrowserController.Request("Tìm Java"));
        verify(service).run(7L, "Tìm Java");
        controller.stop(admin);
        verify(service).stop(7L);
    }
}
