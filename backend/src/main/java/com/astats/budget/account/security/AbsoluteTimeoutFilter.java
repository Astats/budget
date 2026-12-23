package com.astats.budget.account.security;

import com.astats.budget.account.internal.AuditEvent;
import com.astats.budget.account.internal.AuditLog;
import com.astats.budget.shared.AuthenticatedUser;
import com.astats.budget.shared.CurrentUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends a session a fixed time after it was created, however busy it is, so a stolen cookie doesn't
 * work for ever. Spring Session only knows the idle timeout. Runs before Spring Security reads the
 * session, so the request then continues as if nobody were signed in.
 */
class AbsoluteTimeoutFilter extends OncePerRequestFilter {

    private final AccessProperties properties;
    private final Clock clock;
    private final CurrentUser currentUser;
    private final AuditLog audit;

    AbsoluteTimeoutFilter(AccessProperties properties, Clock clock, CurrentUser currentUser, AuditLog audit) {
        this.properties = properties;
        this.clock = clock;
        this.currentUser = currentUser;
        this.audit = audit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null && !clock.instant().isBefore(CurrentSession.absoluteExpiry(session, properties))) {
            Optional<UUID> userId = userOf(session);
            session.invalidate();
            userId.ifPresent(this::recordExpiry);
        }
        chain.doFilter(request, response);
    }

    private void recordExpiry(UUID userId) {
        currentUser.callAs(userId, () -> {
            audit.record(AuditEvent.SESSION_EXPIRED);
            return userId;
        });
    }

    /** Empty for a session that only holds a sign-in in progress. */
    private static Optional<UUID> userOf(HttpSession session) {
        Object context = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        Authentication authentication =
                context instanceof SecurityContext securityContext ? securityContext.getAuthentication() : null;
        return authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user
                ? Optional.of(user.userId())
                : Optional.empty();
    }
}
