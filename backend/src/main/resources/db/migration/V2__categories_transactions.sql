-- Trigram index support for substring search on notes. pg_trgm is a "trusted" extension, so the
-- database owner may create it without being a superuser.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE categories (
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name       text        NOT NULL,
    kind       text        NOT NULL,
    color      text        NOT NULL,
    icon       text        NOT NULL,
    sort_order integer     NOT NULL DEFAULT 0,
    version    bigint      NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    deleted_at timestamptz,
    -- Target of the composite foreign key in transactions.
    CONSTRAINT categories_user_id_id_kind_key UNIQUE (user_id, id, kind),
    CONSTRAINT categories_name_check CHECK (char_length(name) BETWEEN 1 AND 50 AND name = btrim(name)),
    CONSTRAINT categories_kind_check CHECK (kind IN ('income', 'expense')),
    CONSTRAINT categories_color_check CHECK (color ~ '^#[0-9A-Fa-f]{6}$')
);

-- Names are unique per kind, ignoring case; deleting a category frees its name.
CREATE UNIQUE INDEX categories_active_name_key ON categories (user_id, kind, lower(name))
    WHERE deleted_at IS NULL;

CREATE TABLE transactions (
    id           uuid PRIMARY KEY,
    user_id      uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind         text        NOT NULL,
    amount_minor bigint      NOT NULL,
    currency     char(3)     NOT NULL,
    category_id  uuid        NOT NULL,
    date         date        NOT NULL,
    note         text        NOT NULL DEFAULT '',
    version      bigint      NOT NULL DEFAULT 0,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    deleted_at   timestamptz,
    -- The category must belong to the same user and have the same kind.
    CONSTRAINT transactions_category_fkey FOREIGN KEY (user_id, category_id, kind)
        REFERENCES categories (user_id, id, kind),
    CONSTRAINT transactions_kind_check CHECK (kind IN ('income', 'expense')),
    CONSTRAINT transactions_amount_minor_check CHECK (amount_minor > 0 AND amount_minor <= 10000000000000),
    CONSTRAINT transactions_currency_check CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT transactions_note_check CHECK (char_length(note) <= 500)
);

CREATE INDEX transactions_user_date_idx ON transactions (user_id, date DESC);
CREATE INDEX transactions_user_category_idx ON transactions (user_id, category_id);
CREATE INDEX transactions_user_kind_date_idx ON transactions (user_id, kind, date);
CREATE INDEX transactions_note_trgm_idx ON transactions USING gin (note gin_trgm_ops);
