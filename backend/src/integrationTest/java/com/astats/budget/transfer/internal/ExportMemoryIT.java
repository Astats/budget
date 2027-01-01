package com.astats.budget.transfer.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.transaction.TransactionSelection;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** An export must need the same memory whatever its size (BUILD_PLAN Steps 3.1 and 3.3). */
@DatabaseTest
class ExportMemoryIT {

    private static final int ROWS = 50_000;
    private static final long MB = 1024 * 1024;

    @Autowired
    TransactionCsv csv;

    @Autowired
    AccountExport account;

    @Autowired
    TestUsers users;

    @Autowired
    CurrentUser currentUser;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("50,000 transactions with long notes are exported, as CSV and as JSON, without having them in memory")
    void boundedMemory() {
        UUID alice = users.create();
        users.as(
                alice,
                () -> jdbc.sql("INSERT INTO user_settings (user_id, base_currency, locale) VALUES (?, 'EUR', 'en')")
                        .param(alice)
                        .update());
        users.as(
                alice,
                () -> jdbc.sql("""
                        WITH category AS (
                            INSERT INTO categories (id, user_id, name, kind, color, icon)
                            VALUES (gen_random_uuid(), :user, 'Food', 'expense', '#112233', 'tag') RETURNING *)
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT gen_random_uuid(), user_id, kind, n, 'EUR', id, DATE '2026-01-31' - n % 1000,
                            rpad(n::text, 500, 'x')
                        FROM category, generate_series(1, :rows) n""").param("user", alice).param("rows", ROWS).update());

        MeasuringStream asCsv =
                measure(alice, out -> csv.write(new TransactionSelection(null, List.of(), null, null, ""), out));
        assertThat(asCsv.lines).isEqualTo(ROWS + 1);
        measure(alice, account::write);
    }

    private interface Export {
        void write(OutputStream out) throws IOException;
    }

    private MeasuringStream measure(UUID user, Export export) {
        var out = new MeasuringStream();
        currentUser.callAs(user, () -> {
            try {
                export.write(out);
                return null;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        assertThat(out.bytes).isGreaterThan(25 * MB);
        assertThat(out.most - out.before)
                .as("bytes on the heap during the export")
                .isLessThan(8 * MB);
        return out;
    }

    /** Counts, and looks at the heap after every 5 MB. */
    private static final class MeasuringStream extends OutputStream {

        final long before = usedHeap();
        long most;
        long bytes;
        long lines;
        private long nextLook;

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] buffer, int offset, int length) {
            for (int i = offset; i < offset + length; i++) {
                if (buffer[i] == '\n') {
                    lines++;
                }
            }
            bytes += length;
            if (bytes > nextLook) {
                most = Math.max(most, usedHeap());
                nextLook += 5 * MB;
            }
        }

        private static long usedHeap() {
            System.gc();
            Runtime runtime = Runtime.getRuntime();
            return runtime.totalMemory() - runtime.freeMemory();
        }
    }
}
