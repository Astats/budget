package com.astats.budget.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Writes one log line per request when it ends. It has the route ({@code /transactions/{id}}), not the path or the
 * query string: those are the client's own text (SECURITY.md T9).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2) // within the filter that starts the trace, so the line has the trace id
class RequestLogFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);
    private static final String START = RequestLogFilter.class.getName() + ".start";

    /** An export ends in a second dispatch. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getAttribute(START) == null) {
            request.setAttribute(START, System.nanoTime());
        }
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            if (!completed) {
                // The container sets the status only after this filter.
                write(request, HttpStatus.INTERNAL_SERVER_ERROR.value());
            } else if (!request.isAsyncStarted()) {
                write(request, response.getStatus());
            }
        }
    }

    private static void write(HttpServletRequest request, int status) {
        LoggingEventBuilder line = log.atInfo()
                .addKeyValue("http.request.method", request.getMethod())
                .addKeyValue("http.response.status_code", status);
        if (request.getAttribute(START) instanceof Long start) {
            line = line.addKeyValue("event.duration", System.nanoTime() - start); // ECS: nanoseconds
        }
        // Without one, no controller was asked: refused by Spring Security, sign-in, or an unknown path.
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (route != null) {
            line = line.addKeyValue("http.route", route.toString());
        }
        line.log("{} {} {}", request.getMethod(), route == null ? "(no route)" : route, status);
    }
}
