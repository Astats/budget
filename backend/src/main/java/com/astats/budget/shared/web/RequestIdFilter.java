package com.astats.budget.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an id: in the {@code X-Request-Id} response header, in every log line (field
 * {@code request.id}) and in problem-details bodies, so a user's error report leads to the logs.
 *
 * <p>The id is always generated here. An incoming {@code X-Request-Id} is ignored: it is attacker
 * controlled and could forge log correlation or inject text into logs (trace propagation across
 * services is OpenTelemetry's job, ADR 0023).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE) // before Spring Security, so its responses carry the id too
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "request.id";

    /** The signed-in user's internal id. Set by the account module, which knows the session; removed here. */
    public static final String USER_MDC_KEY = "user.id";

    static final List<String> MDC_KEYS = List.of(MDC_KEY, USER_MDC_KEY);
    static final String ATTRIBUTE = RequestIdFilter.class.getName() + ".id";

    /** So that failures while an export is being sent are logged with the id too. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String known = requestId(request);
        String id = known == null ? UUID.randomUUID().toString() : known;
        request.setAttribute(ATTRIBUTE, id);
        response.setHeader(HEADER, id);
        MDC.put(MDC_KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            // Virtual threads are not pooled, but servlet containers may reuse platform threads.
            MDC_KEYS.forEach(MDC::remove);
        }
    }

    /** The id of the current request, or null outside a filtered request (e.g. some unit tests). */
    static @Nullable String requestId(HttpServletRequest request) {
        return request.getAttribute(ATTRIBUTE) instanceof String id ? id : null;
    }
}
