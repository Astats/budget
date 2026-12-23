package com.astats.budget.account.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One token bucket per user: it holds up to {@code capacity} tokens, refills evenly over {@code
 * period}, and each request takes one. In memory, so each app instance counts on its own; the limit
 * protects the instance rather than selling a quota (AWS WAF limits per IP address in front of it).
 */
class RateLimiter {

    private static final long SWEEP_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();

    private final Map<UUID, Bucket> buckets = new ConcurrentHashMap<>();
    private final int capacity;
    private final Bandwidth limit;
    private final TimeMeter time;
    private final AtomicLong nextSweep;

    RateLimiter(int capacity, Duration period, Clock clock) {
        this.capacity = capacity;
        this.limit = Bandwidth.builder()
                .capacity(capacity)
                .refillGreedy(capacity, period)
                .build();
        this.time = new ClockTimeMeter(clock);
        this.nextSweep = new AtomicLong(time.currentTimeNanos() + SWEEP_INTERVAL_NANOS);
    }

    /** Takes a token. Returns 0, or the seconds to wait until there is one again. */
    long secondsToWait(UUID userId) {
        sweep();
        ConsumptionProbe probe =
                buckets.computeIfAbsent(userId, id -> newBucket()).tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            return 0;
        }
        return Math.ceilDiv(probe.getNanosToWaitForRefill(), TimeUnit.SECONDS.toNanos(1));
    }

    int trackedUsers() {
        return buckets.size();
    }

    private Bucket newBucket() {
        return Bucket.builder().addLimit(limit).withCustomTimePrecision(time).build();
    }

    /**
     * Forgets users whose bucket is full again: a new bucket would be the same. A request at the very
     * same moment may go uncounted, which is harmless.
     */
    private void sweep() {
        long now = time.currentTimeNanos();
        long due = nextSweep.get();
        if (now >= due && nextSweep.compareAndSet(due, now + SWEEP_INTERVAL_NANOS)) {
            buckets.values().removeIf(bucket -> bucket.getAvailableTokens() >= capacity);
        }
    }

    private record ClockTimeMeter(Clock clock) implements TimeMeter {

        @Override
        public long currentTimeNanos() {
            return TimeUnit.MILLISECONDS.toNanos(clock.millis());
        }

        @Override
        public boolean isWallClockBased() {
            return true;
        }
    }
}
