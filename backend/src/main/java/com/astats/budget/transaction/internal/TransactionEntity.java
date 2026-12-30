package com.astats.budget.transaction.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * An income or expense of one user. The category is a plain id: it belongs to another module, and
 * the database guarantees that it is the same user's category of the same kind.
 */
@Entity
@Table(name = "transactions")
class TransactionEntity {

    @Id
    private UUID id;

    @TenantId
    @Column(updatable = false)
    private @Nullable UUID userId;

    private Kind kind;
    private long amountMinor;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(length = 3)
    private String currency;

    private UUID categoryId;
    private LocalDate date;
    private String note;

    @Version
    private @Nullable Long version;

    @Column(updatable = false)
    private Instant createdAt;

    private Instant updatedAt;
    private @Nullable Instant deletedAt;

    @SuppressWarnings("NullAway.Init") // reason: Hibernate fills the fields after calling this
    protected TransactionEntity() {}

    TransactionEntity(
            UUID id,
            Kind kind,
            AmountMinor amount,
            CurrencyCode currency,
            UUID categoryId,
            LocalDate date,
            String note,
            Instant now) {
        this.id = id;
        this.kind = kind;
        this.amountMinor = amount.value();
        this.currency = currency.code();
        this.categoryId = categoryId;
        this.date = date;
        this.note = note;
        this.createdAt = now;
        this.updatedAt = now;
    }

    UUID id() {
        return id;
    }

    @Nullable UUID userId() {
        return userId;
    }

    Kind kind() {
        return kind;
    }

    AmountMinor amount() {
        return AmountMinor.of(amountMinor);
    }

    CurrencyCode currency() {
        return CurrencyCode.of(currency);
    }

    UUID categoryId() {
        return categoryId;
    }

    LocalDate date() {
        return date;
    }

    String note() {
        return note;
    }

    @Nullable Long version() {
        return version;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant updatedAt() {
        return updatedAt;
    }

    @Nullable Instant deletedAt() {
        return deletedAt;
    }

    void change(
            Kind newKind,
            AmountMinor newAmount,
            CurrencyCode newCurrency,
            UUID newCategoryId,
            LocalDate newDate,
            String newNote,
            Instant now) {
        this.kind = newKind;
        this.amountMinor = newAmount.value();
        this.currency = newCurrency.code();
        this.categoryId = newCategoryId;
        this.date = newDate;
        this.note = newNote;
        this.updatedAt = now;
    }

    /** Soft delete: the row stays, and every normal query skips it (BUILD_PLAN §4.2). */
    void delete(Instant now) {
        this.deletedAt = now;
        this.updatedAt = now;
    }

    void restore(Instant now) {
        this.deletedAt = null;
        this.updatedAt = now;
    }
}
