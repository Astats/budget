package com.astats.budget.account.internal;

import com.astats.budget.shared.CurrencyCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * One row per user. The user id is the primary key, so there is no separate {@code @TenantId}
 * column: loading by id is loading by user, and row-level security backs it up.
 */
@Entity
@Table(name = "user_settings")
class UserSettingsEntity {

    @Id
    private UUID userId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 3)
    private String baseCurrency;

    private String locale;
    private String theme;

    @Version
    private @Nullable Long version;

    private Instant updatedAt;

    @SuppressWarnings("NullAway.Init") // reason: Hibernate fills the fields after calling this
    protected UserSettingsEntity() {}

    UserSettingsEntity(UUID userId, CurrencyCode baseCurrency, String locale, String theme, Instant now) {
        this.userId = userId;
        this.baseCurrency = baseCurrency.code();
        this.locale = locale;
        this.theme = theme;
        this.updatedAt = now;
    }

    void replaceWith(CurrencyCode newBaseCurrency, String newLocale, String newTheme, Instant now) {
        this.baseCurrency = newBaseCurrency.code();
        this.locale = newLocale;
        this.theme = newTheme;
        this.updatedAt = now;
    }

    UUID userId() {
        return userId;
    }

    CurrencyCode baseCurrency() {
        return CurrencyCode.of(baseCurrency);
    }

    String locale() {
        return locale;
    }

    String theme() {
        return theme;
    }

    @Nullable Long version() {
        return version;
    }

    Instant updatedAt() {
        return updatedAt;
    }
}
