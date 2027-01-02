package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

/** The pool is what limits how much happens at once, not the threads (ADR 0024). Here it is almost empty. */
@ApiTest
@TestPropertySource(
        properties = {
            "spring.datasource.hikari.maximum-pool-size=2",
            "budget.exports.max-concurrent=1",
            "budget.exports.max-wait=500ms"
        })
class ConnectionPoolIT {

    private static final String EXPORT = "/api/v1/exports/transactions.csv";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    DataSource dataSource;

    @Autowired
    BudgetPostgres postgres;

    Browser alice;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
    }

    /**
     * If requests needed a second connection while they hold one, enough of them at once would each have one and wait
     * for another: nothing would go on until they time out.
     */
    @Test
    @DisplayName("no request needs two connections at once, so requests can't block each other for ever")
    void oneConnectionIsEnough() throws SQLException {
        try (Connection taken = dataSource.getConnection()) {
            assertThat(taken.isValid(1)).isTrue();

            assertThat(TestSessions.simultaneously(i -> alice.send(HttpMethod.GET, "/api/v1/settings", null, null)))
                    .allSatisfy(reply -> reply.expect(200));
            String category = alice.send(HttpMethod.GET, "/api/v1/categories", null, null)
                    .expect(200)
                    .texts("$.items[?(@.name == 'Food')].id")
                    .getFirst();
            alice.send(HttpMethod.POST, "/api/v1/transactions", null, """
                            {"kind":"expense","amountMinor":100,"currency":"EUR","categoryId":"%s","date":"2026-01-02"}""".formatted(category))
                    .expect(201);
            export().expect(200);
            String account = alice.send(HttpMethod.GET, "/api/v1/account/export", null, null)
                    .expect(200)
                    .body();
            alice.send(HttpMethod.POST, "/api/v1/account/restore?mode=merge", null, account)
                    .expect(200);
            String csv = "date,kind,amount,currency,category,note\r\n2026-01-03,expense,1.00,EUR,Food,imported\r\n";
            String job = alice.upload("/api/v1/imports", "a.csv", csv.getBytes(StandardCharsets.UTF_8))
                    .expect(201)
                    .text("$.id");
            alice.send(
                            HttpMethod.POST,
                            "/api/v1/imports/" + job + "/commit",
                            null,
                            "{\"skipDuplicates\":true,\"createMissingCategories\":false}")
                    .expect(200);
        }
    }

    @Test
    @DisplayName("slow exports leave connections for others: one too many waits, and is then refused before it begins")
    void exportsAreLimited() throws SQLException {
        try (Connection owner = connectAsOwner()) {
            owner.setAutoCommit(false);
            owner.createStatement().execute("LOCK TABLE transactions IN ACCESS EXCLUSIVE MODE");
            CompletableFuture<Reply> slow = CompletableFuture.supplyAsync(this::export);
            awaitBlockedQuery();

            Reply refused = export();
            refused.expectProblem(503, "service-unavailable");
            assertThat(refused.headers().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("10");
            assertThat(refused.headers().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                    .isNull();
            alice.send(HttpMethod.GET, "/api/v1/me", null, null).expect(200);

            owner.rollback();
            slow.join().expect(200);
        }
        export().expect(200); // the place is free again
    }

    private Reply export() {
        return alice.send(HttpMethod.POST, EXPORT, null, "{}");
    }

    private Connection connectAsOwner() throws SQLException {
        var details = postgres.connectionDetails(BudgetPostgres.OWNER);
        return DriverManager.getConnection(details.getJdbcUrl(), details.getUsername(), details.getPassword());
    }

    private void awaitBlockedQuery() {
        for (int i = 0; i < 20; i++) {
            if (postgres.countAsSuperuser("pg_stat_activity", "usename = 'budget_app' AND wait_event_type = 'Lock'")
                    > 0) {
                return;
            }
        }
        fail("the export doesn't wait for the lock");
    }
}
