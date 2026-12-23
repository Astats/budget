package com.astats.budget.shared.tenancy;

import com.astats.budget.shared.CurrentUser;
import java.util.UUID;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;

/** Tells Hibernate whose rows a session may load and save (columns annotated {@code @TenantId}). */
class CurrentUserTenantResolver implements CurrentTenantIdentifierResolver<UUID> {

    /**
     * Used when nobody is signed in: Hibernate needs a tenant to open a session, and sign-in must
     * reach the {@code users} table. No user has this id, so user-owned tables look empty, and
     * row-level security rejects writes.
     */
    static final UUID NO_USER = new UUID(0, 0);

    private final CurrentUser currentUser;

    CurrentUserTenantResolver(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    public UUID resolveCurrentTenantIdentifier() {
        return currentUser.id().orElse(NO_USER);
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return true;
    }
}
