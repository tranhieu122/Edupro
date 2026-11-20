package com.hieu.edurepo.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.IOException;

/** Keep the assistant HTML uncommitted until Thymeleaf has finished rendering. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 11)
public class AssistantPageResponseBufferFilter extends OncePerRequestFilter {
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"GET".equals(request.getMethod())
                || !"/assistant".equals(request.getRequestURI().substring(request.getContextPath().length()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        ContentCachingResponseWrapper buffered = new ContentCachingResponseWrapper(response);
        try {
            chain.doFilter(request, buffered);
            if (!response.isCommitted()) buffered.copyBodyToResponse();
        } catch (ServletException | IOException | RuntimeException failure) {
            // Let Spring render its error page into a clean response instead of sending half a page.
            if (!response.isCommitted()) buffered.resetBuffer();
            throw failure;
        }
    }
}
