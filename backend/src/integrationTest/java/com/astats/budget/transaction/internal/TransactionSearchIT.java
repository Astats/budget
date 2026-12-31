package com.astats.budget.transaction.internal;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.astats.budget.BudgetPostgres;
import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.transaction.TransactionSelection;
import com.astats.budget.transaction.internal.TransactionService.Sort;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the list costs the database. Its results: TransactionListIT. */
@DatabaseTest
class TransactionSearchIT {

    private static final TransactionSelection EVERYTHING = new TransactionSelection(null, List.of(), null, null, "");

    @Autowired
    TransactionService service;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestUsers users;

    @Autowired
    BudgetPostgres postgres;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("a page takes two statements however long it is, and one if it is after the last one")
    void statements() {
        UUID alice = users.create();
        insert(alice, 200);

        assertThat(statementsFor(alice, 0, 1)).isEqualTo(2);
        assertThat(statementsFor(alice, 0, 200)).isEqualTo(2);
        assertThat(statementsFor(alice, 1, 200)).isEqualTo(1);
    }

    @Test
    @DisplayName("the default sort of 10,000 transactions reads one page from the date index")
    void usesDateIndex() {
        UUID alice = users.create();
        insert(alice, 10_000);
        postgres.analyze("transactions");

        String plan = explain(alice);

        assertThat(plan).contains("transactions_user_date_idx").doesNotContain("Seq Scan");
    }

    /** The plan of exactly the statement the app sends, as {@code budget_app} under row-level security. */
    private String explain(UUID user) {
        var select = TransactionSearch.select(user, EVERYTHING, Sort.DATE_DESC, 50, 0);
        return users.as(
                user,
                () -> String.join(
                        "\n",
                        jdbc.sql("EXPLAIN " + select.sql())
                                .params(select.parameters())
                                .query(String.class)
                                .list()));
    }

    private long statementsFor(UUID user, int page, int size) {
        Statistics hibernate = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        Logger logger = (Logger) LoggerFactory.getLogger(JdbcTemplate.class);
        Level level = logger.getLevel();
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(log);
        long before = hibernate.getPrepareStatementCount();
        try {
            users.as(user, () -> service.list(EVERYTHING, Sort.DATE_DESC, page, size));
        } finally {
            logger.detachAppender(log);
            logger.setLevel(level);
        }
        long byJdbcTemplate = log.list.stream()
                .filter(event -> event.getMessage().startsWith("Executing prepared SQL statement"))
                .count();
        return byJdbcTemplate + hibernate.getPrepareStatementCount() - before;
    }

    private void insert(UUID user, int count) {
        users.as(
                user,
                () -> jdbc.sql("""
                        WITH category AS (
                            INSERT INTO categories (id, user_id, name, kind, color, icon)
                            VALUES (gen_random_uuid(), :user, 'Food', 'expense', '#112233', 'tag') RETURNING *)
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT gen_random_uuid(), user_id, kind, n, 'EUR', id, DATE '2026-01-31' - n % 1000, 'note ' || n
                        FROM category, generate_series(1, :count) n""").param("user", user).param("count", count).update());
    }
}
