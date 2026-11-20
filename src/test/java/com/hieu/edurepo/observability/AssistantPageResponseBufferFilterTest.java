package com.hieu.edurepo.observability;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class AssistantPageResponseBufferFilterTest {
    private final AssistantPageResponseBufferFilter filter = new AssistantPageResponseBufferFilter();

    @Test
    void sendsAssistantHtmlOnlyAfterRenderCompletes() throws Exception {
        var request = new MockHttpServletRequest("GET", "/assistant");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, buffered) -> buffered.getWriter().write("<main>ready</main>"));

        assertEquals("<main>ready</main>", response.getContentAsString());
    }

    @Test
    void discardsPartialAssistantHtmlWhenRenderFails() throws Exception {
        var request = new MockHttpServletRequest("GET", "/assistant");
        var response = new MockHttpServletResponse();

        assertThrows(ServletException.class, () -> filter.doFilter(request, response, (req, buffered) -> {
            buffered.getWriter().write("<main>half page");
            throw new ServletException("Thymeleaf failed after writing HTML");
        }));

        assertEquals("", response.getContentAsString());
        assertFalse(response.isCommitted());
    }
}
