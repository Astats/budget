package com.astats.budget;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** The real time until a test stops it. Tests that do so call {@link #reset} afterwards. */
public final class TestClock extends Clock {

    private volatile @Nullable Instant stoppedAt;

    public void stop() {
        stoppedAt = instant();
    }

    public void stopAt(Instant instant) {
        stoppedAt = instant;
    }

    /** Stops the clock at {@code duration} from now. */
    public void advance(Duration duration) {
        stoppedAt = instant().plus(duration);
    }

    public void reset() {
        stoppedAt = null;
    }

    @Override
    public Instant instant() {
        Instant stopped = stoppedAt;
        return stopped == null ? Clock.systemUTC().instant() : stopped;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException();
    }
}
