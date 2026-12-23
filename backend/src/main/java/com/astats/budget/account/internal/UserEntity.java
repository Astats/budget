package com.astats.budget.account.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A person as one identity provider knows them. Not tenant-filtered: sign-in looks users up. Rows are
 * created by {@link UserRepository#insertIfAbsent}.
 */
@Entity
@Table(name = "users")
class UserEntity {

    @Id
    private UUID id;

    @Column(updatable = false)
    private String issuer;

    @Column(updatable = false)
    private String subject;

    private @Nullable String email;
    private @Nullable String displayName;

    @Column(updatable = false)
    private Instant createdAt;

    private Instant lastLoginAt;

    @SuppressWarnings("NullAway.Init") // reason: Hibernate fills the fields after calling this
    protected UserEntity() {}

    UUID id() {
        return id;
    }

    String issuer() {
        return issuer;
    }

    String subject() {
        return subject;
    }

    @Nullable String email() {
        return email;
    }

    @Nullable String displayName() {
        return displayName;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant lastLoginAt() {
        return lastLoginAt;
    }

    /** Refreshes what the identity provider tells us at each sign-in. */
    void signedIn(@Nullable String verifiedEmail, @Nullable String name, Instant now) {
        this.email = verifiedEmail;
        this.displayName = name;
        this.lastLoginAt = now;
    }
}
