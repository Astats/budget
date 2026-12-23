package com.astats.budget.account.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.account.UserRegistered;
import com.astats.budget.account.internal.SignInService.Identity;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;

@DatabaseTest
@Import(SignInServiceIT.FailingListener.class)
class SignInServiceIT {

    /** Another module's setup that fails once, after the default categories were saved. */
    @TestConfiguration(proxyBeanMethods = false)
    static class FailingListener {

        final Set<UUID> failed = new CopyOnWriteArraySet<>();
        volatile boolean failOnce;

        @EventListener
        @Order // last
        void onUserRegistered(UserRegistered event) {
            if (failOnce && failed.add(event.userId())) {
                failOnce = false;
                throw new IllegalStateException("setup failed");
            }
        }
    }

    @Autowired
    SignInService signIn;

    @Autowired
    FailingListener listener;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("the first sign-in creates settings and the 13 default categories, later ones don't")
    void seedsOnce() {
        Identity identity = identity();
        UUID first = signIn.signIn(identity);
        UUID second = signIn.signIn(identity);

        assertThat(second).isEqualTo(first);
        assertThat(state(first)).isEqualTo("1 settings, 13 categories, 2 logins");
        assertThat(users.as(first, () -> jdbc.sql("""
                                SELECT kind || ':' || string_agg(name, ',' ORDER BY sort_order)
                                FROM categories GROUP BY kind ORDER BY kind""").query(String.class).list()))
                .containsExactly(
                        "expense:Housing,Food,Transport,Utilities,Health,Entertainment,Shopping,Other",
                        "income:Salary,Freelance,Gifts,Interest,Other");
    }

    @Test
    @DisplayName("simultaneous first sign-ins create one user and seed once")
    void concurrentFirstSignIns() {
        Identity identity = identity();

        List<CompletableFuture<UUID>> attempts = IntStream.range(0, 8)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> signIn.signIn(identity)))
                .toList();

        Set<UUID> ids =
                new HashSet<>(attempts.stream().map(CompletableFuture::join).toList());
        assertThat(ids).hasSize(1);
        assertThat(state(ids.iterator().next())).isEqualTo("1 settings, 13 categories, 8 logins");
    }

    @Test
    @DisplayName("if the setup fails, nothing of it remains and the next sign-in repeats it")
    void retriesAFailedSetup() {
        Identity identity = identity();
        listener.failOnce = true;

        assertThatThrownBy(() -> signIn.signIn(identity)).hasMessage("setup failed");
        UUID userId = signIn.signIn(identity);

        assertThat(state(userId)).isEqualTo("1 settings, 13 categories, 1 logins");
    }

    private static Identity identity() {
        return new Identity("https://idp.test", UUID.randomUUID().toString(), null, null);
    }

    private String state(UUID userId) {
        return users.as(userId, () -> jdbc.sql("""
                        SELECT (SELECT count(*) FROM user_settings) || ' settings, '
                            || (SELECT count(*) FROM categories) || ' categories, '
                            || (SELECT count(*) FROM audit_log WHERE event = 'LOGIN_SUCCESS') || ' logins'""").query(String.class).single());
    }
}
