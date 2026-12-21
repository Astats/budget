package com.astats.budget.shared;

import java.util.UUID;

/**
 * New entity ids (AD10): UUID version 7, time-ordered (index-friendly) and not guessable. Services
 * assign ids themselves before saving, so a {@code Location} header or an idempotency record can
 * refer to the id before the insert is flushed.
 */
@FunctionalInterface
public interface IdGenerator {

    UUID newId();
}
