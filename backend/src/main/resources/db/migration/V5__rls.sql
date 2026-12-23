-- Row-level security (AD6): the second, independent guard against reading or changing another
-- user's data. The app sets app.user_id at the start of every transaction (shared.tenancy).
--
--   current_setting(..., true)  returns NULL instead of failing when the setting was never made.
--   NULLIF(..., '')             a pooled connection that had the setting in an earlier transaction
--                               reports '' afterwards, and ''::uuid would be an error.
--   No user                     user_id = NULL is never true: no rows, no writes (fails closed).
--   FORCE                       applies the policies to the table owner (budget_owner) too. A later
--                               migration that changes data must therefore set app.user_id per user
--                               or lift FORCE within its own transaction.
--
-- Foreign key actions (ON DELETE CASCADE / SET NULL) are not subject to row-level security.
DO $$
DECLARE
    t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['user_settings', 'categories', 'transactions', 'import_jobs', 'import_rows',
                             'idempotency_keys']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format(
            'CREATE POLICY %I ON %I
                 USING (user_id = NULLIF(current_setting(''app.user_id'', true), '''')::uuid)
                 WITH CHECK (user_id = NULLIF(current_setting(''app.user_id'', true), '''')::uuid)',
            t || '_owner', t);
    END LOOP;
END
$$;

-- The audit log also records events without a user (a failed sign-in). Anyone may append those, but
-- a user reads only their own entries, and nobody writes entries in another user's name.
ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_log FORCE ROW LEVEL SECURITY;
CREATE POLICY audit_log_read ON audit_log FOR SELECT
    USING (user_id = NULLIF(current_setting('app.user_id', true), '')::uuid);
CREATE POLICY audit_log_append ON audit_log FOR INSERT
    WITH CHECK (user_id IS NULL OR user_id = NULLIF(current_setting('app.user_id', true), '')::uuid);

-- budget_app: data only, never DDL. The role script's default privileges already grant this for new
-- tables; stating it here keeps the schema correct on servers set up differently (RDS, Step 6.2).
GRANT SELECT, INSERT, UPDATE, DELETE ON
    users, user_settings, categories, transactions, import_jobs, import_rows, idempotency_keys,
    spring_session, spring_session_attributes
    TO budget_app;

-- Append-only for the app, so a compromised app can't rewrite its own traces.
REVOKE ALL ON audit_log FROM budget_app;
GRANT SELECT, INSERT ON audit_log TO budget_app;

-- The default privileges also cover Flyway's own table; the app may read the schema version only.
REVOKE ALL ON flyway_schema_history FROM budget_app;
GRANT SELECT ON flyway_schema_history TO budget_app;
