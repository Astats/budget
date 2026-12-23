package com.astats.budget.account.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** The HTTP session of the request being handled. */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CurrentSession {

    private final HttpServletRequest request; // a proxy that finds the current request
    private final Clock clock;
    private final AccessProperties properties;

    CurrentSession(HttpServletRequest request, Clock clock, AccessProperties properties) {
        this.request = request;
        this.clock = clock;
        this.properties = properties;
    }

    /** When the session ends without further requests: idle or absolute timeout, whichever is first. */
    public Instant expiresAt() {
        HttpSession session = request.getSession();
        Instant idle = clock.instant().plusSeconds(session.getMaxInactiveInterval());
        Instant absolute = absoluteExpiry(session, properties);
        return idle.isBefore(absolute) ? idle : absolute;
    }

    /** Deletes the session on the server and its cookie in the browser. */
    public void end() {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    static Instant absoluteExpiry(HttpSession session, AccessProperties properties) {
        return Instant.ofEpochMilli(session.getCreationTime())
                .plus(properties.session().absoluteTimeout());
    }
}
