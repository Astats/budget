package com.astats.budget.shared.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Breaks the connection when a response fails after its beginning was sent. Every other handler would add a
 * problem to it, or nothing, and end it normally, so half a file would look complete (ADR 0020).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class BrokenResponseResolver implements HandlerExceptionResolver {

    private static final Logger log = LoggerFactory.getLogger(BrokenResponseResolver.class);

    @Override
    public @Nullable ModelAndView resolveException(
            HttpServletRequest request, HttpServletResponse response, @Nullable Object handler, Exception ex) {
        // The other exception means that the client has gone: nobody is left to be told.
        if (response.isCommitted() && !(ex instanceof AsyncRequestNotUsableException)) {
            // Logged here because Tomcat, which logs it too, no longer knows the request id.
            log.error("Failed after the response had begun", ex);
            // Tomcat closes the connection when an exception leaves the servlet.
            throw new IllegalStateException("failed after the response had begun", ex);
        }
        return null;
    }
}
