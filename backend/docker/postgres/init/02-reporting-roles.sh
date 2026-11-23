#!/bin/bash
# Phase 7: group roles of the per-person Metabase connections (docs/reporting.md). Runs once, after 01-roles.sh, on an
# empty data directory (docker-entrypoint-initdb.d), as the Postgres superuser. For an existing database, run the same
# SQL once by hand as the superuser (docs/reporting.md, "Existing database").
#
#   reporting_doctor    : NOLOGIN; members are the personal roles mb_doc_<id> of doctors (one per person).
#   reporting_secretary : NOLOGIN; members are the personal roles mb_sec_<id> of secretaries.
#
# The group roles may connect; their privileges on the reporting_doctor / reporting_secretary views are granted by
# Flyway (V25). They get nothing on "public". Personal roles are created and removed by docker/postgres/reporting/*.sh.
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -v dbname="$POSTGRES_DB" <<'EOSQL'
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'reporting_doctor') THEN
        CREATE ROLE reporting_doctor NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'reporting_secretary') THEN
        CREATE ROLE reporting_secretary NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
    END IF;
END
$$;

GRANT CONNECT ON DATABASE :"dbname" TO reporting_doctor, reporting_secretary;
EOSQL
