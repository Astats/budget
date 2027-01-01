package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.account.SettingsBackup;
import com.astats.budget.category.CategoryBackup;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CategoryIcon;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.Kind;
import com.astats.budget.transaction.TransactionBackup;
import com.astats.budget.transfer.internal.AccountRestore.Mode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What can't be seen, or not caused, over HTTP. Everything else: BackupIT. */
@DatabaseTest
class AccountBackupIT {

    private static final Instant TIME = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    AccountExport export;

    @Autowired
    AccountFileReader reader;

    @Autowired
    AccountRestore restore;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    UUID alice;

    @BeforeEach
    void user() {
        alice = userWithSettings();
    }

    /** The first batch of 1,000 rows, the categories and the settings are stored when the last row fails. */
    @DisplayName("a restore that fails on the last row changes nothing")
    @ParameterizedTest
    @EnumSource(Mode.class)
    void atomic(Mode mode) {
        restoreAs(alice, file(1, "old"), Mode.REPLACE);
        String before = dataOf(alice);

        assertThatThrownBy(() -> restoreAs(alice, file(1_001, "x".repeat(501)), mode))
                .hasStackTraceContaining("transactions_note_check");

        assertThat(dataOf(alice)).isEqualTo(before);
    }

    /** Otherwise a transaction could be added to a category that the restore is about to delete. */
    @DisplayName("until a restore is finished, no one else can hold the user's categories")
    @ParameterizedTest
    @EnumSource(Mode.class)
    void excludesOthers(Mode mode) {
        assertThat(canHoldCategories()).isTrue();

        boolean during = users.as(alice, () -> {
            restore.restore(file(1, "note"), mode);
            return CompletableFuture.supplyAsync(this::canHoldCategories).join();
        });

        assertThat(during).isFalse();
    }

    /** The lock of everyone who adds a transaction (CategoryRepository.lockAllShared), without waiting for it. */
    private boolean canHoldCategories() {
        return users.as(
                alice,
                () -> jdbc.sql("SELECT pg_try_advisory_xact_lock_shared(hashtextextended('categories:' || ?, 0))")
                        .param(alice.toString())
                        .query(Boolean.class)
                        .single());
    }

    /** With a snapshot per query, the file would have a transaction without its category, and couldn't be restored. */
    @Test
    @DisplayName("what is added during an export isn't in the file, not even in part")
    void oneMoment() {
        // More than the buffers hold, so that the categories are on their way before the transactions are read.
        users.as(alice, () -> jdbc.sql("""
                        INSERT INTO categories (id, user_id, name, kind, color, icon)
                        SELECT gen_random_uuid(), ?, 'Category ' || n, 'expense', '#112233', 'tag'
                        FROM generate_series(1, 150) n""").param(alice).update());
        var out = new ByteArrayOutputStream() {
            private boolean added;

            @Override
            public synchronized void write(byte[] bytes, int offset, int length) {
                if (!added) {
                    added = true;
                    CompletableFuture.runAsync(() -> addNewCategoryWithTransaction())
                            .join();
                }
                super.write(bytes, offset, length);
            }
        };

        currentUser.callAs(alice, () -> {
            export.write(out);
            return null;
        });

        AccountFile file = reader.read(new ByteArrayInputStream(out.toByteArray()));
        assertThat(file.categories()).hasSize(150);
        assertThat(file.transactions()).isEmpty();
        assertThat(count("transactions")).isEqualTo(1);
    }

    /** 20 MB hold about 70,000, which took 17 s on a laptop (ADR 0022). */
    @Test
    @DisplayName("10,000 transactions are read, merged and replaced within 10 seconds")
    void fast() {
        restoreAs(alice, file(10_000, "note"), Mode.REPLACE);
        var out = new ByteArrayOutputStream();
        currentUser.callAs(alice, () -> {
            export.write(out);
            return null;
        });
        long start = System.nanoTime();

        AccountFile file = reader.read(new ByteArrayInputStream(out.toByteArray()));
        assertThat(restoreAs(alice, file, Mode.MERGE).addedTransactions()).isZero();
        assertThat(restoreAs(alice, file, Mode.REPLACE).addedTransactions()).isEqualTo(10_000);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    private void addNewCategoryWithTransaction() {
        users.as(alice, () -> jdbc.sql("""
                        WITH category AS (
                            INSERT INTO categories (id, user_id, name, kind, color, icon)
                            VALUES (gen_random_uuid(), ?, 'New', 'expense', '#112233', 'tag') RETURNING *)
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT gen_random_uuid(), user_id, kind, 1, 'EUR', id, DATE '2026-01-31', '' FROM category""").param(alice).update());
    }

    private AccountRestore.Result restoreAs(UUID user, AccountFile file, Mode mode) {
        return currentUser.callAs(user, () -> restore.restore(file, mode));
    }

    /** All but the last transaction have a short note. */
    private static AccountFile file(int transactions, String lastNote) {
        var category = new CategoryBackup.Stored(
                UUID.randomUUID(), Kind.EXPENSE, "Pets", "#112233", CategoryIcon.TAG, 0, TIME, TIME, null);
        List<TransactionBackup.Stored> rows = IntStream.rangeClosed(1, transactions)
                .mapToObj(i -> new TransactionBackup.Stored(
                        UUID.randomUUID(),
                        Kind.EXPENSE,
                        AmountMinor.of(i),
                        CurrencyCode.of("EUR"),
                        category.id(),
                        LocalDate.of(2026, 1, 31).minusDays(i % 1_000),
                        i == transactions ? lastNote : "note " + i,
                        TIME,
                        TIME,
                        null))
                .toList();
        return new AccountFile(
                new SettingsBackup.Values(CurrencyCode.of("USD"), "lv", "dark"), List.of(category), rows);
    }

    private UUID userWithSettings() {
        UUID id = users.create();
        users.as(
                id,
                () -> jdbc.sql("INSERT INTO user_settings (user_id, base_currency, locale) VALUES (?, 'EUR', 'en')")
                        .param(id)
                        .update());
        return id;
    }

    private int count(String table) {
        return users.as(
                alice,
                () -> jdbc.sql("SELECT count(*) FROM " + table)
                        .query(Integer.class)
                        .single());
    }

    private String dataOf(UUID user) {
        return users.as(user, () -> jdbc.sql("""
                        SELECT (SELECT string_agg(c::text, ';' ORDER BY id) FROM categories c)
                            || (SELECT string_agg(t::text, ';' ORDER BY id) FROM transactions t)
                            || (SELECT s::text FROM user_settings s)
                            || (SELECT count(*) FROM audit_log)""").query(String.class).single());
    }
}
