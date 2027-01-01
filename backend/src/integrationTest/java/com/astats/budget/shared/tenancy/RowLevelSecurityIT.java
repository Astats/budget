package com.astats.budget.shared.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.BudgetPostgres;
import com.astats.budget.DatabaseTest;
import com.astats.budget.TestUsers;
import com.astats.budget.shared.IdGenerator;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SEC-A12: Postgres itself keeps users apart. Everything here is native SQL on the application's own
 * connection pool, so Hibernate's tenant filter plays no part.
 */
@DatabaseTest
class RowLevelSecurityIT {

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    IdGenerator ids;

    @Autowired
    BudgetPostgres postgres;

    UUID alice;
    UUID bob;

    @BeforeEach
    void twoUsersWithOneRowInEveryTable() {
        alice = users.create();
        bob = users.create();
        for (UUID user : List.of(alice, bob)) {
            users.as(user, () -> insertOneRowPerTable(user));
        }
    }

    @Test
    @DisplayName("the app connects as a role that owns nothing and can't bypass row-level security")
    void appRoleIsUnprivileged() {
        assertThat(jdbc.sql("""
                        SELECT current_user = 'budget_app' AND NOT rolsuper AND NOT rolbypassrls
                               AND NOT EXISTS (SELECT 1 FROM pg_class WHERE relowner = r.oid)
                        FROM pg_roles r WHERE rolname = current_user""").query(Boolean.class).single()).isTrue();
    }

    @Test
    @DisplayName("every table with a user_id has forced row-level security and a write check")
    void everyUserOwnedTableIsProtected() {
        List<String> unprotected = jdbc.sql("""
                        SELECT c.relname FROM pg_class c
                        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'user_id'
                        WHERE c.relnamespace = 'public'::regnamespace AND c.relkind IN ('r', 'p')
                          AND NOT (c.relrowsecurity AND c.relforcerowsecurity
                                   AND EXISTS (SELECT 1 FROM pg_policy p
                                               WHERE p.polrelid = c.oid AND p.polqual IS NOT NULL)
                                   AND EXISTS (SELECT 1 FROM pg_policy p
                                               WHERE p.polrelid = c.oid AND p.polwithcheck IS NOT NULL))""").query(String.class).list();

        assertThat(unprotected).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "user_settings",
                "categories",
                "transactions",
                "import_jobs",
                "import_rows",
                "idempotency_keys",
                "audit_log"
            })
    @DisplayName("without a user no rows are visible; with a user only their own")
    void readsAreScoped(String table) {
        String owners = "SELECT DISTINCT user_id FROM " + table;

        assertThat(users.anonymously(() -> uuids(owners))).isEmpty();
        assertThat(uuids(owners)).as("outside a transaction").isEmpty();
        assertThat(users.as(alice, () -> uuids(owners))).containsExactly(alice);
        assertThat(users.as(bob, () -> uuids(owners))).containsExactly(bob);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"user_settings", "categories", "transactions", "import_jobs", "import_rows", "idempotency_keys"})
    @DisplayName("another user's rows can't be updated, deleted or given away")
    void writesAreScoped(String table) {
        String update = "UPDATE " + table + " SET user_id = user_id WHERE user_id = ?";
        String delete = "DELETE FROM " + table + " WHERE user_id = ?";
        assertThat(users.as(alice, () -> jdbc.sql(update).param(bob).update())).isZero();
        assertThat(users.as(alice, () -> jdbc.sql(delete).param(bob).update())).isZero();
        assertThat(users.anonymously(() -> jdbc.sql(delete).param(bob).update()))
                .isZero();

        String giveAway = "UPDATE " + table + " SET user_id = ? WHERE user_id = ?";
        assertThatThrownBy(() -> users.as(
                        alice, () -> jdbc.sql(giveAway).params(bob, alice).update()))
                .hasStackTraceContaining("violates row-level security policy");
        // Bob's row is still there, and still his.
        assertThat(users.as(bob, () -> uuids("SELECT user_id FROM " + table))).containsExactly(bob);
    }

    @Test
    @DisplayName("rows can't be inserted for another user, or without a user")
    void insertsAreScoped() {
        assertThatThrownBy(() -> users.as(alice, () -> insertCategory(bob, "Planted")))
                .hasStackTraceContaining("violates row-level security policy");
        assertThatThrownBy(() -> users.anonymously(() -> insertCategory(bob, "Planted")))
                .hasStackTraceContaining("violates row-level security policy");
    }

    @Test
    @DisplayName("the audit log is append-only and can't be written in another user's name")
    void auditLogIsAppendOnly() {
        assertThat(users.anonymously(() -> insertAudit(null))).isEqualTo(1);
        assertThatThrownBy(() -> users.as(alice, () -> insertAudit(bob)))
                .hasStackTraceContaining("violates row-level security policy");
        for (String sql : List.of("UPDATE audit_log SET event = 'LOGOUT'", "DELETE FROM audit_log")) {
            assertThatThrownBy(() -> users.as(alice, () -> jdbc.sql(sql).update()))
                    .hasStackTraceContaining("permission denied");
        }
    }

    @Test
    @DisplayName("without a user, expired imports can be deleted; with one, only their own")
    void expiredImports() {
        for (UUID user : List.of(alice, bob)) {
            users.as(
                    user,
                    () -> jdbc.sql("UPDATE import_jobs SET expires_at = now() - interval '1 second'")
                            .update());
        }
        String owners = "SELECT user_id FROM import_jobs";
        String delete = "DELETE FROM import_jobs WHERE user_id = ?";

        assertThat(users.as(alice, () -> uuids(owners))).containsExactly(alice);
        assertThat(users.as(alice, () -> jdbc.sql(delete).param(bob).update())).isZero();
        assertThat(users.anonymously(() -> uuids(owners))).contains(alice, bob);
        assertThat(users.anonymously(() -> uuids("SELECT user_id FROM import_rows")))
                .as("what is in the files stays invisible")
                .isEmpty();
        assertThat(users.anonymously(
                        () -> jdbc.sql("UPDATE import_jobs SET file_name = 'x'").update()))
                .isZero();
        assertThat(users.anonymously(() -> jdbc.sql(delete).param(alice).update()))
                .isEqualTo(1);
        assertThat(users.as(alice, () -> uuids("SELECT user_id FROM import_rows")))
                .as("deleted with their job")
                .isEmpty();
        assertThat(users.as(bob, () -> uuids(owners))).containsExactly(bob);
    }

    @Test
    @DisplayName("the user does not leak to the next transaction on the same pooled connection")
    void settingDoesNotLeak() {
        String state = "SELECT pg_backend_pid() || ':' || coalesce(current_setting('app.user_id', true), '')";

        String during =
                users.as(alice, () -> jdbc.sql(state).query(String.class).single());
        String after =
                users.anonymously(() -> jdbc.sql(state).query(String.class).single());

        String connection = during.substring(0, during.indexOf(':'));
        assertThat(during).endsWith(":" + alice);
        assertThat(after).as("same connection, no user").isEqualTo(connection + ":");
    }

    @Test
    @DisplayName("the app can't run DDL or change the migration history")
    void ddlIsOwnerOnly() {
        assertThatThrownBy(() -> jdbc.sql("ALTER TABLE categories DISABLE ROW LEVEL SECURITY")
                        .update())
                .hasStackTraceContaining("must be owner");
        assertThatThrownBy(() -> jdbc.sql("CREATE TABLE evil (id int)").update())
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM flyway_schema_history").update())
                .hasStackTraceContaining("permission denied");
    }

    @Test
    @DisplayName("FORCE hides rows from the table owner too; without it the owner sees everything")
    void forceAppliesToTheOwner() throws SQLException {
        try (Connection owner = postgres.flyway().getDataSource().getConnection();
                Statement statement = owner.createStatement()) {
            owner.setAutoCommit(false);
            assertThat(count(statement)).as("with FORCE").isZero();

            statement.execute("ALTER TABLE categories NO FORCE ROW LEVEL SECURITY");
            assertThat(count(statement)).as("without FORCE").isPositive();
            owner.rollback();
        }
    }

    @Test
    @DisplayName("queries of the app are cancelled after 5 seconds")
    void statementTimeout() {
        assertThat(jdbc.sql("SHOW statement_timeout").query(String.class).single())
                .isEqualTo("5s");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static long count(Statement statement) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT count(*) FROM categories")) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private List<UUID> uuids(String sql) {
        return jdbc.sql(sql).query(UUID.class).list();
    }

    private UUID insertCategory(UUID user, String name) {
        UUID id = ids.newId();
        jdbc.sql("""
                        INSERT INTO categories (id, user_id, name, kind, color, icon)
                        VALUES (?, ?, ?, 'expense', '#112233', 'tag')""").params(id, user, name).update();
        return id;
    }

    private int insertAudit(UUID user) {
        return jdbc.sql("INSERT INTO audit_log (id, user_id, event) VALUES (:id, :user, 'LOGIN_FAILURE')")
                .param("id", ids.newId())
                .param("user", user, java.sql.Types.OTHER)
                .update();
    }

    private int insertOneRowPerTable(UUID user) {
        UUID category = insertCategory(user, "Food");
        UUID job = ids.newId();
        jdbc.sql("INSERT INTO user_settings (user_id, base_currency, locale) VALUES (?, 'EUR', 'en')")
                .param(user)
                .update();
        jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        VALUES (?, ?, 'expense', 100, 'EUR', ?, '2026-01-31')""").params(ids.newId(), user, category).update();
        jdbc.sql(
                        "INSERT INTO import_jobs (id, user_id, status, file_name, summary) VALUES (?, ?, 'PREVIEWED', 'a.csv', '{}')")
                .params(job, user)
                .update();
        jdbc.sql("INSERT INTO import_rows (job_id, row_no, user_id, payload, outcome) VALUES (?, 1, ?, '{}', 'VALID')")
                .params(job, user)
                .update();
        jdbc.sql("INSERT INTO idempotency_keys (user_id, key, request_hash) VALUES (?, ?, 'hash')")
                .params(user, ids.newId())
                .update();
        return insertAudit(user);
    }
}
