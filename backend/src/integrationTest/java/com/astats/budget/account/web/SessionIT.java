package com.astats.budget.account.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.ApiTest;
import com.astats.budget.TestClock;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestUsers;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Session lifetime (SEC-A05). Signing in and out is covered by {@code SignInIT}. */
@ApiTest
class SessionIT {

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestUsers users;

    @Autowired
    SessionRepository<?> repository;

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    @DisplayName("a session ends 12 hours after it was created, even if it is in use")
    void absoluteTimeout() {
        Browser browser = sessions.signInNewUser();
        clock.advance(Duration.ofHours(12).minusSeconds(30));
        me(browser).expectStatus().isOk();

        clock.advance(Duration.ofSeconds(31));

        me(browser)
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("unauthenticated");
        assertThat(storedSessions(browser)).isZero();
        assertThat(auditEvents(browser)).containsExactly("LOGIN_SUCCESS", "SESSION_EXPIRED");
    }

    /** Spring Session reads the system clock, so the test ages the session instead. */
    @Test
    @DisplayName("a session ends after 30 minutes without a request")
    void idleTimeout() {
        Browser browser = sessions.signInNewUser();
        age(browser, Duration.ofMinutes(29));
        me(browser).expectStatus().isOk(); // and starts the 30 minutes again

        age(browser, Duration.ofMinutes(29));
        me(browser).expectStatus().isOk();

        age(browser, Duration.ofMinutes(30).plusSeconds(1));
        me(browser).expectStatus().isUnauthorized();
    }

    @Test
    @DisplayName("sessionExpiresAt is the idle timeout, capped by the absolute one")
    void sessionExpiresAt() {
        Browser browser = sessions.signInNewUser();
        clock.stop();
        assertThat(expiresAt(browser)).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));

        clock.advance(Duration.ofHours(11).plusMinutes(45));

        assertThat(expiresAt(browser))
                .isBetween(
                        clock.instant().plus(Duration.ofMinutes(14)),
                        clock.instant().plus(Duration.ofMinutes(15)));
    }

    @Test
    @DisplayName("an unknown session cookie is ignored")
    void unknownSession() {
        Browser browser = sessions.signInNewUser();
        me(new Browser(browser.userId(), "bm90LWEtc2Vzc2lvbg==", browser.port()))
                .expectStatus()
                .isUnauthorized();
    }

    private static RestTestClient.ResponseSpec me(Browser browser) {
        return browser.get("/api/v1/me").exchange();
    }

    private static Instant expiresAt(Browser browser) {
        @SuppressWarnings("unchecked") // reason: a JSON object
        Map<String, String> body =
                me(browser).expectBody(Map.class).returnResult().getResponseBody();
        return Instant.parse(body.get("sessionExpiresAt"));
    }

    private void age(Browser browser, Duration duration) {
        jdbc.sql("""
                        UPDATE spring_session SET last_access_time = last_access_time - :millis,
                                                  expiry_time = expiry_time - :millis
                        WHERE session_id = :id""")
                .param("millis", duration.toMillis())
                .param("id", browser.sessionId())
                .update();
    }

    private int storedSessions(Browser browser) {
        return jdbc.sql("SELECT count(*) FROM spring_session WHERE principal_name = ?")
                .param(browser.userId().toString())
                .query(Integer.class)
                .single();
    }

    @Test
    @DisplayName("a session can't be used within a transaction, which it would commit")
    void notWithinATransaction() {
        Browser browser = sessions.signInNewUser();

        assertThatThrownBy(() -> users.as(browser.userId(), () -> repository.findById(browser.sessionId())))
                .isInstanceOf(IllegalStateException.class);
    }

    private List<String> auditEvents(Browser browser) {
        return users.as(
                browser.userId(),
                () -> jdbc.sql("SELECT event FROM audit_log ORDER BY id")
                        .query(String.class)
                        .list());
    }
}
