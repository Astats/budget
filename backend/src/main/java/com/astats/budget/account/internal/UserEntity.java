package com.astats.budget.account.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/** A person as one identity provider knows them. Not tenant-filtered: sign-in looks users up. */
@Entity
@Table(name = "users")
class UserEntity implements Persistable<UUID> {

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

    /** We assign ids ourselves and there is no version, so Spring Data can't tell new from existing. */
    @Transient
    private boolean isNew;

    @SuppressWarnings("NullAway.Init") // reason: Hibernate fills the fields after calling this
    protected UserEntity() {}

    UserEntity(UUID id, String issuer, String subject, Instant now) {
        this.id = id;
        this.issuer = issuer;
        this.subject = subject;
        this.createdAt = now;
        this.lastLoginAt = now;
        this.isNew = true;
    }

    @PostLoad
    @PostPersist
    void markExisting() {
        isNew = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return isNew;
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
