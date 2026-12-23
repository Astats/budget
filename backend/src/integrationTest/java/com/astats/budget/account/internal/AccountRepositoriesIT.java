package com.astats.budget.account.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.IdGenerator;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@DatabaseTest
class AccountRepositoriesIT {

    private static final Instant NOW = Instant.parse("2026-01-31T10:00:00Z");
    private static final String ISSUER = "https://idp.test";

    @Autowired
    UserRepository userRepository;

    @Autowired
    UserSettingsRepository settings;

    @Autowired
    TestUsers users;

    @Autowired
    IdGenerator ids;

    @Test
    @DisplayName("a user is found by issuer and subject before anyone is signed in, and updated at sign-in")
    void usersAreFoundWithoutACurrentUser() {
        UUID id = ids.newId();
        String subject = "sub-" + id;
        users.anonymously(() -> {
            userRepository.insertIfAbsent(id, ISSUER, subject, NOW);
            userRepository.insertIfAbsent(ids.newId(), ISSUER, subject, NOW); // changes nothing
            return true;
        });
        Instant later = NOW.plusSeconds(60);

        users.anonymously(() -> {
            UserEntity user =
                    userRepository.findByIssuerAndSubject(ISSUER, subject).orElseThrow();
            user.signedIn("a@example.test", "Alice", later);
            return true;
        });

        UserEntity user = users.anonymously(
                () -> userRepository.findByIssuerAndSubject(ISSUER, subject).orElseThrow());
        assertThat(user.id()).isEqualTo(id);
        assertThat(user.issuer()).isEqualTo(ISSUER);
        assertThat(user.subject()).isEqualTo(subject);
        assertThat(user.email()).isEqualTo("a@example.test");
        assertThat(user.displayName()).isEqualTo("Alice");
        assertThat(user.createdAt()).isEqualTo(NOW);
        assertThat(user.lastLoginAt()).isEqualTo(later);
    }

    @Test
    @DisplayName("settings are visible to their user only")
    void settingsAreIsolated() {
        UUID alice = users.create();
        UUID bob = users.create();
        users.as(alice, () -> settings.save(new UserSettingsEntity(alice, CurrencyCode.of("EUR"), "en", "dark", NOW)));

        UserSettingsEntity saved =
                users.as(alice, () -> settings.findByUserId(alice).orElseThrow());
        assertThat(saved.userId()).isEqualTo(alice);
        assertThat(saved.baseCurrency()).isEqualTo(CurrencyCode.of("EUR"));
        assertThat(saved.locale()).isEqualTo("en");
        assertThat(saved.theme()).isEqualTo("dark");
        assertThat(saved.version()).isZero();
        assertThat(saved.updatedAt()).isEqualTo(NOW);

        assertThat(users.as(bob, () -> settings.findByUserId(alice))).isEmpty();
    }
}
