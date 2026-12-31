package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.transfer.internal.ImportService.Options;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What can't be seen, or not caused, over HTTP. */
@DatabaseTest
class ImportServiceIT {

    private static final Options CREATE_ALL = new Options(true, true);

    @Autowired
    ImportService imports;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    UUID alice;

    @BeforeEach
    void user() {
        alice = users.create();
    }

    /** The first batch of 1,000 rows and the categories are stored when the last row fails. */
    @Test
    @DisplayName("a commit that fails on the last row leaves no transactions and no categories")
    void atomic() {
        UUID id = upload(1_001).id();
        users.as(alice, () -> jdbc.sql("""
                                UPDATE import_rows SET payload = jsonb_set(payload, '{note}', to_jsonb(repeat('x', 501)))
                                WHERE row_no = 1002""").update());

        assertThatThrownBy(() -> commit(id)).hasStackTraceContaining("transactions_note_check");

        assertThat(count("transactions")).isZero();
        assertThat(count("categories")).isZero();
        assertThat(currentUser.callAs(alice, () -> imports.get(id)).committed()).isFalse();
    }

    /** N8. Notes and categories differ, so that nothing is easier than in a real file. */
    @Test
    @DisplayName("10,000 rows are checked and imported within 10 seconds, also when all may be duplicates")
    void fast() {
        long start = System.nanoTime();

        commit(upload(10_000).id());
        assertThat(count("transactions")).isEqualTo(10_000);
        assertThat(upload(10_000).summary().duplicates()).isEqualTo(10_000);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("expired imports of all users are deleted, others stay")
    void purge() {
        UUID expired = upload(3).id();
        UUID bob = users.create();
        UUID expiredOfBob =
                currentUser.callAs(bob, () -> imports.create("b.csv", file(3))).id();
        for (UUID user : List.of(alice, bob)) {
            users.as(
                    user,
                    () -> jdbc.sql("UPDATE import_jobs SET expires_at = now() - interval '1 second'")
                            .update());
        }
        UUID current = upload(3).id();

        assertThat(imports.deleteExpired()).isGreaterThanOrEqualTo(2);

        assertThat(users.as(
                        alice,
                        () -> jdbc.sql("SELECT DISTINCT job_id FROM import_rows")
                                .query(UUID.class)
                                .list()))
                .containsExactly(current)
                .doesNotContain(expired);
        assertThatThrownBy(() -> currentUser.callAs(bob, () -> imports.get(expiredOfBob)))
                .isInstanceOf(NotFoundException.class);
    }

    private ImportJob upload(int rows) {
        return currentUser.callAs(alice, () -> imports.create("a.csv", file(rows)));
    }

    private void commit(UUID id) {
        currentUser.callAs(alice, () -> imports.commit(id, CREATE_ALL, null));
    }

    private static ByteArrayResource file(int rows) {
        String text = IntStream.range(0, rows)
                .mapToObj(i -> "2026-03-%02d,expense,%d.50,EUR,Category %d,note %d\n"
                        .formatted(i % 28 + 1, i % 100 + 1, i % 40, i))
                .collect(Collectors.joining("", "date,kind,amount,currency,category,note\n", ""));
        return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8));
    }

    private int count(String table) {
        return users.as(
                alice,
                () -> jdbc.sql("SELECT count(*) FROM " + table)
                        .query(Integer.class)
                        .single());
    }
}
