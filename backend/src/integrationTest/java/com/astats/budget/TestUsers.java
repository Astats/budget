package com.astats.budget;

import com.astats.budget.shared.AuthenticatedUser;
import com.astats.budget.shared.IdGenerator;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Fresh users for each test (so tests can share a database), and code that runs as one of them. */
@TestComponent
public class TestUsers {

    record Principal(UUID userId) implements AuthenticatedUser {}

    private final JdbcClient jdbc;
    private final IdGenerator ids;
    private final TransactionTemplate transaction;

    TestUsers(JdbcClient jdbc, IdGenerator ids, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** The users table is not under row-level security, so this needs no current user. */
    public UUID create() {
        UUID id = ids.newId();
        jdbc.sql("INSERT INTO users (id, issuer, subject) VALUES (?, 'https://idp.test', ?)")
                .params(id, id.toString())
                .update();
        return id;
    }

    /** Runs {@code work} in a new transaction with {@code userId} signed in. */
    public <T> T as(UUID userId, Supplier<T> work) {
        SecurityContextHolder.getContext()
                .setAuthentication(new TestingAuthenticationToken(new Principal(userId), null, "ROLE_USER"));
        try {
            return anonymously(work);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Runs {@code work} in a new transaction with nobody signed in. */
    public <T> T anonymously(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }
}
