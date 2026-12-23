package com.astats.budget.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.IdGenerator;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The database's own rules (TEST_PLAN §4.2), which hold even if the application has a bug. */
@DatabaseTest
class SchemaConstraintsIT {

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    UUID alice;
    UUID food;

    @BeforeEach
    void aUserWithACategory() {
        alice = users.create();
        food = category(alice, "Food", "expense", "#112233");
    }

    @Test
    @DisplayName("accepts the smallest and the largest amount")
    void amountBounds() {
        assertThat(transaction(alice, food, "expense", 1, "EUR")).isEqualTo(1);
        assertThat(transaction(alice, food, "expense", 10_000_000_000_000L, "JPY"))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({
        "0, EUR, transactions_amount_minor_check",
        "-1, EUR, transactions_amount_minor_check",
        "10000000000001, EUR, transactions_amount_minor_check",
        "1, eur, transactions_currency_check",
        "1, E1R, transactions_currency_check",
    })
    @DisplayName("rejects invalid amounts and currencies")
    void rejectsInvalidTransactions(long amount, String currency, String constraint) {
        assertThatThrownBy(() -> transaction(alice, food, "expense", amount, currency))
                .hasStackTraceContaining(constraint);
    }

    @ParameterizedTest
    @CsvSource({
        "'', #112233, categories_name_check",
        "' Food', #112233, categories_name_check",
        "123456789012345678901234567890123456789012345678901, #112233, categories_name_check",
        "Fun, red, categories_color_check",
        "Fun, #12345, categories_color_check",
        "fOOD, #112233, categories_active_name_key",
    })
    @DisplayName("rejects invalid category names and colours, and duplicate names ignoring case")
    void rejectsInvalidCategories(String name, String color, String constraint) {
        assertThatThrownBy(() -> category(alice, name, "expense", color)).hasStackTraceContaining(constraint);
    }

    @Test
    @DisplayName("a name can be reused for the other kind, by another user, and after deletion")
    void nameReuse() {
        category(alice, "Food", "income", "#112233");
        category(users.create(), "Food", "expense", "#112233");
        users.as(
                alice,
                () -> jdbc.sql("UPDATE categories SET deleted_at = now() WHERE id = ?")
                        .param(food)
                        .update());
        assertThat(category(alice, "food", "expense", "#112233")).isNotNull();
    }

    @Test
    @DisplayName("a transaction can't use a category of another kind or another user")
    void compositeForeignKey() {
        UUID bobsFood = category(users.create(), "Food", "expense", "#112233");

        assertThatThrownBy(() -> transaction(alice, food, "income", 1, "EUR"))
                .hasStackTraceContaining("transactions_category_fkey");
        assertThatThrownBy(() -> transaction(alice, bobsFood, "expense", 1, "EUR"))
                .hasStackTraceContaining("transactions_category_fkey");
    }

    @Test
    @DisplayName("deleting a user removes their data but keeps the audit log, without the user")
    void deletingAUser() {
        transaction(alice, food, "expense", 1, "EUR");
        UUID entry = ids.newId();
        users.as(
                alice,
                () -> jdbc.sql("INSERT INTO audit_log (id, user_id, event) VALUES (?, ?, 'ACCOUNT_DELETED')")
                        .params(entry, alice)
                        .update());

        users.anonymously(
                () -> jdbc.sql("DELETE FROM users WHERE id = ?").param(alice).update());

        assertThat(users.as(
                        alice,
                        () -> jdbc.sql("SELECT (SELECT count(*) FROM categories) + (SELECT count(*) FROM transactions)")
                                .query(Long.class)
                                .single()))
                .isZero();
        // Unlinked: Alice's id no longer finds it. The foreign key would reject a dangling id, and
        // the app has no way to delete audit rows, so inserting the same id again must collide.
        assertThatThrownBy(
                        () -> users.anonymously(() -> jdbc.sql("INSERT INTO audit_log (id, event) VALUES (?, 'LOGOUT')")
                                .param(entry)
                                .update()))
                .hasStackTraceContaining("audit_log_pkey");
    }

    private UUID category(UUID user, String name, String kind, String color) {
        UUID id = ids.newId();
        users.as(
                user,
                () -> jdbc.sql(
                                "INSERT INTO categories (id, user_id, name, kind, color, icon) VALUES (?, ?, ?, ?, ?, 'tag')")
                        .params(id, user, name, kind, color)
                        .update());
        return id;
    }

    private int transaction(UUID user, UUID category, String kind, long amount, String currency) {
        return users.as(
                user,
                () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        VALUES (?, ?, ?, ?, ?, ?, '2026-01-31')""")
                        .params(ids.newId(), user, kind, amount, currency, category)
                        .update());
    }
}
