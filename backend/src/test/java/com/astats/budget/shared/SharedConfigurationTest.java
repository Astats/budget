package com.astats.budget.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SharedConfigurationTest {

    private final SharedConfiguration configuration = new SharedConfiguration();

    @Test
    @DisplayName("the clock is UTC")
    void clockIsUtc() {
        Clock clock = configuration.clock();
        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
    }

    @Test
    @DisplayName("ids are unique, version 7 (RFC 9562) and time-ordered")
    void idsAreUuidV7() {
        IdGenerator ids = configuration.idGenerator();

        List<UUID> generated =
                IntStream.range(0, 10_000).mapToObj(i -> ids.newId()).toList();

        assertThat(generated).allSatisfy(id -> {
            assertThat(id.version()).isEqualTo(7);
            assertThat(id.variant()).isEqualTo(2); // IETF variant
        });
        assertThat(new HashSet<>(generated)).hasSameSizeAs(generated);
        // Monotonic: each id sorts after the previous one (as Postgres compares uuid values).
        assertThat(generated).isSortedAccordingTo((a, b) -> a.toString().compareTo(b.toString()));
        long millis = generated.getLast().getMostSignificantBits() >>> 16;
        assertThat(millis).isCloseTo(System.currentTimeMillis(), org.assertj.core.data.Offset.offset(60_000L));
    }
}
