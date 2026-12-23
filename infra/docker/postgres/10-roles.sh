#!/usr/bin/env bash
# Runs once, on the first start with an empty data volume (docker-entrypoint-initdb.d).
# Two roles (AD6): budget_owner owns the schema and runs Flyway; budget_app is what the app uses:
# data access only, never DDL, and no BYPASSRLS, so row-level security (V5__rls.sql) applies to it.
set -euo pipefail

psql --username "$POSTGRES_USER" --dbname postgres --set ON_ERROR_STOP=1 \
     --set owner_password="$BUDGET_OWNER_PASSWORD" \
     --set app_password="$BUDGET_APP_PASSWORD" <<'SQL'
CREATE ROLE budget_owner LOGIN PASSWORD :'owner_password';
CREATE ROLE budget_app LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
-- No query of the app may run longer (BUILD_PLAN §6). Only a superuser or the role itself can set this,
-- so it is not in a Flyway migration.
ALTER ROLE budget_app SET statement_timeout = '5s';

CREATE DATABASE budget OWNER budget_owner;
REVOKE ALL ON DATABASE budget FROM PUBLIC;
GRANT CONNECT ON DATABASE budget TO budget_app;

\connect budget
-- Since PostgreSQL 15 the public schema belongs to the database owner (budget_owner) and nobody
-- else may create objects in it.
GRANT USAGE ON SCHEMA public TO budget_app;
-- Every table and sequence that budget_owner (Flyway) creates later is usable by budget_app.
ALTER DEFAULT PRIVILEGES FOR ROLE budget_owner IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO budget_app;
ALTER DEFAULT PRIVILEGES FOR ROLE budget_owner IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO budget_app;
SQL
