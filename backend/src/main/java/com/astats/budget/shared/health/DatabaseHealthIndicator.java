package com.astats.budget.shared.health;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Component;

/**
 * {@code db} in the readiness probe: does the database answer, and has every migration that this version of the app
 * contains been applied? The app doesn't migrate itself, so it could be started before the {@code migrate} process.
 *
 * <p>Takes the place of Spring Boot's indicator of that name, which asks without a time limit: with a database that
 * hangs, the probe would hang as long as the socket timeout (ADR 0024).
 *
 * <p>More migrations than ours are fine: during a deployment, the old version goes on working with the schema of the new
 * one. Migrations are never undone, so after the first success there is nothing left to ask.
 */
@Component("dbHealthIndicator")
final class DatabaseHealthIndicator extends AbstractHealthIndicator {

    private static final Logger log = LoggerFactory.getLogger(DatabaseHealthIndicator.class);
    private static final int ANSWER_WITHIN_SECONDS = 2;

    private final DataSource dataSource;
    private final Set<String> expected;
    private volatile boolean migrated;
    private volatile boolean reported;

    DatabaseHealthIndicator(DataSource dataSource, ResourcePatternResolver resources) throws IOException {
        super("The database can't be checked");
        this.dataSource = dataSource;
        this.expected = Arrays.stream(resources.getResources("classpath:db/migration/V*.sql"))
                .map(Resource::getFilename)
                .map(Objects::requireNonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            boolean healthy = connection.isValid(ANSWER_WITHIN_SECONDS) && isMigrated(connection);
            builder.status(healthy ? Status.UP : Status.DOWN);
        }
    }

    private boolean isMigrated(Connection connection) {
        if (!migrated) {
            Set<String> missing = new TreeSet<>(expected);
            missing.removeAll(new HashSet<>(JdbcClient.create(new SingleConnectionDataSource(connection, true))
                    .sql("SELECT script FROM flyway_schema_history WHERE success")
                    .query(String.class)
                    .list()));
            migrated = missing.isEmpty();
            if (!migrated && !reported) { // once, not with every probe
                log.warn("Not ready: migrations {} have not been applied", missing);
                reported = true;
            }
        }
        return migrated;
    }
}
