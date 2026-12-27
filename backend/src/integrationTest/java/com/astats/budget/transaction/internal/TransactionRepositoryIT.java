package com.astats.budget.transaction.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@DatabaseTest
class TransactionRepositoryIT {

    private static final Instant NOW = Instant.parse("2026-01-31T10:00:00Z");

    @Autowired
    TransactionRepository transactions;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestUsers users;

    @Autowired
    IdGenerator ids;

    @Test
    @DisplayName("a transaction reads back unchanged for its owner and not at all for others")
    void roundTripAndIsolation() {
        UUID alice = users.create();
        UUID bob = users.create();
        UUID salary = ids.newId();
        UUID id = ids.newId();
        users.as(alice, () -> {
            jdbc.sql("""
                            INSERT INTO categories (id, user_id, name, kind, color, icon)
                            VALUES (?, ?, 'Salary', 'income', '#112233', 'tag')""").params(salary, alice).update();
            return transactions.save(new TransactionEntity(
                    id,
                    Kind.INCOME,
                    AmountMinor.of(AmountMinor.MAX),
                    CurrencyCode.of("KWD"),
                    salary,
                    LocalDate.of(2026, 1, 31),
                    "January",
                    NOW));
        });

        TransactionEntity saved = users.as(
                alice,
                () -> transactions
                        .findByIdAndUserIdAndDeletedAtIsNull(id, alice)
                        .orElseThrow());
        assertThat(saved.id()).isEqualTo(id);
        assertThat(saved.userId()).isEqualTo(alice);
        assertThat(saved.kind()).isEqualTo(Kind.INCOME);
        assertThat(saved.amount()).isEqualTo(AmountMinor.of(AmountMinor.MAX));
        assertThat(saved.currency()).isEqualTo(CurrencyCode.of("KWD"));
        assertThat(saved.categoryId()).isEqualTo(salary);
        assertThat(saved.date()).isEqualTo(LocalDate.of(2026, 1, 31));
        assertThat(saved.note()).isEqualTo("January");
        assertThat(saved.version()).isZero();
        assertThat(saved.createdAt()).isEqualTo(NOW);
        assertThat(saved.updatedAt()).isEqualTo(NOW);
        assertThat(saved.deletedAt()).isNull();

        assertThat(users.as(bob, () -> transactions.findByIdAndUserIdAndDeletedAtIsNull(id, alice)))
                .isEmpty();

        users.as(alice, () -> {
            transactions
                    .findByIdAndUserIdAndDeletedAtIsNull(id, alice)
                    .orElseThrow()
                    .delete(NOW);
            return true;
        });
        assertThat(users.as(alice, () -> transactions.findByIdAndUserIdAndDeletedAtIsNull(id, alice)))
                .as("after a soft delete")
                .isEmpty();
    }

    @Test
    @DisplayName("the limit check counts the user's transactions that aren't deleted")
    void hasMoreThan() {
        UUID alice = users.create();
        UUID bob = users.create();
        for (UUID user : new UUID[] {alice, bob}) {
            users.as(user, () -> jdbc.sql("""
                            WITH category AS (
                                INSERT INTO categories (id, user_id, name, kind, color, icon)
                                VALUES (gen_random_uuid(), ?, 'Food', 'expense', '#112233', 'tag') RETURNING *)
                            INSERT INTO transactions
                                (id, user_id, kind, amount_minor, currency, category_id, date, deleted_at)
                            SELECT gen_random_uuid(), user_id, kind, n, 'EUR', id, DATE '2026-01-31',
                                CASE WHEN n > 3 THEN now() END
                            FROM category, generate_series(1, 5) n""").param(user).update());
        }

        assertThat(users.as(alice, () -> transactions.hasMoreThan(2, alice))).isTrue();
        assertThat(users.as(alice, () -> transactions.hasMoreThan(3, alice))).isFalse();
    }
}
