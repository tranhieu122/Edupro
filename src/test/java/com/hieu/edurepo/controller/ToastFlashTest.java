package com.hieu.edurepo.controller;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.support.SessionFlashMapManager;

import static org.junit.jupiter.api.Assertions.*;

class ToastFlashTest {
    @Test
    void flashTargetsFinalRedirectAndIsConsumedOnce() {
        var request = new MockHttpServletRequest("POST", "/login");
        var response = new MockHttpServletResponse();
        ToastFlash.save(request, response, "/admin/dashboard", "success", "Chào mừng", "Đăng nhập thành công");

        var manager = new SessionFlashMapManager();
        var intermediate = new MockHttpServletRequest("GET", "/dashboard");
        intermediate.setSession(request.getSession());
        assertNull(manager.retrieveAndUpdate(intermediate, new MockHttpServletResponse()));

        var destination = new MockHttpServletRequest("GET", "/admin/dashboard");
        destination.setSession(request.getSession());
        var flash = manager.retrieveAndUpdate(destination, new MockHttpServletResponse());
        assertNotNull(flash);
        assertEquals("Đăng nhập thành công", flash.get("toastMessage"));
        assertNull(manager.retrieveAndUpdate(destination, new MockHttpServletResponse()));
    }
}
