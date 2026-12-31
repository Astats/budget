package com.astats.budget.account.security;

import static com.astats.budget.contract.ContractValidator.assertMatchesContract;
import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestClock;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/** SEC-A06 with the production limits. */
@ApiTest
class RateLimitIT {

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestClock clock;

    @BeforeEach
    void stopClock() {
        clock.stop();
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    @DisplayName("request 301 within a minute is 429 with Retry-After, for that user only")
    void generalLimit() {
        Browser alice = sessions.signInNewUser();
        Browser bob = sessions.signInNewUser();
        for (int i = 0; i < 300; i++) {
            alice.get("/api/v1/settings").exchange().expectStatus().isOk();
        }

        var limited = alice.get("/api/v1/settings")
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("rate-limited")
                .returnResult();
        assertMatchesContract(limited);
        assertThat(limited.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1");
        // Another session of the same user shares the limit; another user has their own.
        sessions.newSession(alice.userId())
                .get("/api/v1/settings")
                .exchange()
                .expectStatus()
                .isEqualTo(429);
        bob.get("/api/v1/settings").exchange().expectStatus().isOk();

        clock.advance(Duration.ofSeconds(1));
        alice.get("/api/v1/settings").exchange().expectStatus().isOk();
    }

    /** The restore arrives in Step 3.3; until then it is 404. An import without a file is 415. */
    @Test
    @DisplayName("upload 11 within an hour is 429, while other requests still pass")
    void transferLimit() {
        Browser alice = sessions.signInNewUser();
        for (int i = 0; i < 10; i++) {
            boolean isImport = i % 2 == 0;
            alice.request(HttpMethod.POST, isImport ? "/api/v1/imports" : "/api/v1/account/restore")
                    .exchange()
                    .expectStatus()
                    .isEqualTo(isImport ? 415 : 404);
        }

        alice.request(HttpMethod.POST, "/api/v1/imports")
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .valueEquals("Retry-After", "360"); // one of 10 per hour
        alice.get("/api/v1/me").exchange().expectStatus().isOk();
    }
}
