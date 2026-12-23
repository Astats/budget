package com.astats.budget.shared;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The signed-in user of the current request. It comes only from the security context, never from a
 * path, parameter or body, so a client can't choose whose data it works on (SECURITY.md T1). The one
 * exception is {@link #callAs}, for the moments around a session when there is no security context.
 */
@Component
public class CurrentUser {

    private static final ScopedValue<UUID> ACTING_AS = ScopedValue.newInstance();

    /** The current user's id, or empty when nobody is signed in (sign-in itself, scheduled jobs). */
    public Optional<UUID> id() {
        if (ACTING_AS.isBound()) {
            return Optional.of(ACTING_AS.get());
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return Optional.of(user.userId());
        }
        return Optional.empty();
    }

    /** The current user's id; without one, an authentication exception (401 for API calls). */
    public UUID requireId() {
        return id().orElseThrow(() -> new AuthenticationCredentialsNotFoundException("no signed-in user"));
    }

    /**
     * Runs {@code work} as {@code userId}: signing in (the user is known, but the security context is
     * set only afterwards) and ending an expired session. The id must come from the identity provider
     * or the server-side session, never from request data; an architecture test limits the callers to
     * the account module. Start transactions inside {@code work}: they read the user when they begin.
     */
    public <T> T callAs(UUID userId, Supplier<T> work) {
        return ScopedValue.where(ACTING_AS, userId).call(work::get);
    }
}
