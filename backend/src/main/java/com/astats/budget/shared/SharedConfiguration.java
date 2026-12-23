package com.astats.budget.shared;

import java.time.Clock;
import org.hibernate.id.uuid.UuidVersion7Strategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans of the shared kernel. Tests replace the clock with a fixed one. */
@Configuration(proxyBeanMethods = false)
class SharedConfiguration {

    /** All "now" in the application comes from this bean, never from {@code LocalDate.now()}. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /**
     * Hibernate's UUIDv7 generator (monotonic within a millisecond, random tail from SecureRandom).
     * It does not use the session it is given, so it works outside persistence code too.
     */
    @Bean
    IdGenerator idGenerator() {
        return () -> UuidVersion7Strategy.INSTANCE.generateUuid(null);
    }
}
