-- A staged CSV import: uploaded and validated first, committed or discarded later.
CREATE TABLE import_jobs (
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status     text        NOT NULL,
    file_name  text        NOT NULL,
    summary    jsonb       NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL DEFAULT now() + interval '30 minutes',
    CONSTRAINT import_jobs_user_id_id_key UNIQUE (user_id, id),
    CONSTRAINT import_jobs_status_check CHECK (status IN ('PREVIEWED', 'COMMITTED', 'DISCARDED', 'EXPIRED'))
);
CREATE INDEX import_jobs_expires_at_idx ON import_jobs (expires_at);

-- user_id is repeated here so that rows have their own row-level security; the composite foreign key
-- guarantees that it is the job's user.
CREATE TABLE import_rows (
    job_id  uuid    NOT NULL,
    row_no  integer NOT NULL,
    user_id uuid    NOT NULL,
    payload jsonb   NOT NULL,
    outcome text    NOT NULL,
    errors  jsonb,
    PRIMARY KEY (job_id, row_no),
    CONSTRAINT import_rows_job_fkey FOREIGN KEY (user_id, job_id)
        REFERENCES import_jobs (user_id, id) ON DELETE CASCADE,
    CONSTRAINT import_rows_outcome_check CHECK (outcome IN ('VALID', 'INVALID', 'DUPLICATE'))
);

CREATE TABLE idempotency_keys (
    user_id       uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    key           uuid        NOT NULL,
    request_hash  text        NOT NULL,
    -- HTTP status of the stored response; NULL while the first request is still running.
    status        smallint,
    response_body jsonb,
    created_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, key)
);
CREATE INDEX idempotency_keys_created_at_idx ON idempotency_keys (created_at);

-- Never store amounts, notes, tokens or e-mail addresses in details.
CREATE TABLE audit_log (
    id         uuid PRIMARY KEY,
    -- NULL for events without a known user (failed sign-in) and after the account is deleted.
    user_id    uuid REFERENCES users (id) ON DELETE SET NULL,
    event      text        NOT NULL,
    at         timestamptz NOT NULL DEFAULT now(),
    request_id text,
    details    jsonb       NOT NULL DEFAULT '{}',
    CONSTRAINT audit_log_event_check CHECK (event IN (
        'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'SESSION_EXPIRED', 'ACCOUNT_DELETED', 'DATA_EXPORTED',
        'DATA_RESTORED', 'IMPORT_COMMITTED', 'ACCESS_DENIED'))
);
CREATE INDEX audit_log_user_at_idx ON audit_log (user_id, at);
CREATE INDEX audit_log_at_idx ON audit_log (at);
