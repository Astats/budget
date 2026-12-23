package com.astats.budget.shared;

import java.util.UUID;

/** Implemented by the security principal of a signed-in user: gives access to our own user id. */
public interface AuthenticatedUser {

    /** The id in the {@code users} table (not the identity provider's subject). */
    UUID userId();
}
