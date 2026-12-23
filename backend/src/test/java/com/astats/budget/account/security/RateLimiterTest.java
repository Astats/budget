package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RateLimiterTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);

    private Instant now = Instant.parse("2026-01-31T10:00:00Z");
    private final Clock clock = ((InstantSource) () -> now).withZone(ZoneOffset.UTC);
    private final RateLimiter limiter = new RateLimiter(2, Duration.ofMinutes(1), clock);

    @Test
    @DisplayName("allows the capacity at once, then tells how long to wait")
    void limits() {
        assertThat(limiter.secondsToWait(ALICE)).isZero();
        assertThat(limiter.secondsToWait(ALICE)).isZero();
        assertThat(limiter.secondsToWait(ALICE)).isEqualTo(30); // 2 per minute = one every 30 s

        now = now.plusMillis(29_500);
        assertThat(limiter.secondsToWait(ALICE)).isEqualTo(1); // rounded up, never 0
        now = now.plusMillis(500);
        assertThat(limiter.secondsToWait(ALICE)).isZero();
    }

    @Test
    @DisplayName("users don't share a limit")
    void perUser() {
        limiter.secondsToWait(ALICE);
        limiter.secondsToWait(ALICE);

        assertThat(limiter.secondsToWait(ALICE)).isPositive();
        assertThat(limiter.secondsToWait(BOB)).isZero();
    }

    @Test
    @DisplayName("forgets a user once their bucket is full again, and not before")
    void forgetsIdleUsers() {
        limiter.secondsToWait(ALICE);
        now = now.plusSeconds(59);
        limiter.secondsToWait(BOB);
        assertThat(limiter.trackedUsers()).isEqualTo(2);

        now = now.plusSeconds(2); // sweep: Alice's bucket is full, Bob's is not
        limiter.secondsToWait(BOB);

        assertThat(limiter.trackedUsers()).isEqualTo(1);
    }
}
