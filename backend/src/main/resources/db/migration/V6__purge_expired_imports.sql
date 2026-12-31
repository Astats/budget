-- Lets the app delete expired imports of all users, for which it needs no special role or function: a
-- transaction WITHOUT a user sees and deletes jobs that have expired, and nothing else. With a user, only the
-- policy from V5 applies. The rows of a job go with it, because foreign key actions are not subject to
-- row-level security (ADR 0021).
CREATE POLICY import_jobs_expired_read ON import_jobs FOR SELECT
    USING (NULLIF(current_setting('app.user_id', true), '') IS NULL AND expires_at < now());
CREATE POLICY import_jobs_expired_delete ON import_jobs FOR DELETE
    USING (NULLIF(current_setting('app.user_id', true), '') IS NULL AND expires_at < now());
