package com.astats.budget.shared;

import java.util.Optional;
import java.util.UUID;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * The signed-in user of the current request. It comes only from the security context, never from a
 * path, parameter or body, so a client can't choose whose data it works on (SECURITY.md T1).
 */
@Component
public class CurrentUser {

    /** The current user's id, or empty when nobody is signed in (sign-in itself, scheduled jobs). */
    public Optional<UUID> id() {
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
}
