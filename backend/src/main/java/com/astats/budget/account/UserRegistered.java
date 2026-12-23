package com.astats.budget.account;

import java.time.Instant;
import java.util.UUID;

/**
 * A user signed in for the first time. Published once per user, inside the transaction that sets up
 * the account and with that user as the current user. Listen with {@code @EventListener}: a failing
 * listener rolls the setup back, and the next sign-in tries again.
 */
public record UserRegistered(UUID userId, Instant at) {}
