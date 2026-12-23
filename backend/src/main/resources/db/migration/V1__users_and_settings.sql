-- Users and their settings (BUILD_PLAN §4.1). Migrations run as budget_owner; the app connects as
-- budget_app, which can never run DDL (AD6).

-- One row per person per identity provider. Not under row-level security: sign-in has to find the
-- user before there is a current user. Only the account module reads it.
CREATE TABLE users (
    id            uuid PRIMARY KEY,
    issuer        text        NOT NULL,
    subject       text        NOT NULL,
    email         text,
    display_name  text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    last_login_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT users_issuer_subject_key UNIQUE (issuer, subject)
);

CREATE TABLE user_settings (
    user_id       uuid PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    base_currency char(3)     NOT NULL,
    locale        text        NOT NULL,
    theme         text        NOT NULL DEFAULT 'system',
    version       bigint      NOT NULL DEFAULT 0,
    updated_at    timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_settings_base_currency_check CHECK (base_currency ~ '^[A-Z]{3}$'),
    CONSTRAINT user_settings_theme_check CHECK (theme IN ('light', 'dark', 'system'))
);
