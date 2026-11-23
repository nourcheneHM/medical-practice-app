#!/bin/bash
# Phase 7: give one doctor or secretary a personal PostgreSQL role for their personal Metabase connection
# (docs/reporting.md). Run as the Postgres superuser inside the database container, for example:
#   docker compose -f docker-compose.dev.yml exec postgres bash /reporting/add-metabase-user.sh doctor@example.org
#
# Refuses unless the application account is an enabled DOCTOR or SECRETARY (never a patient or an admin).
# Creates mb_doc_<8 hex> or mb_sec_<8 hex> (LOGIN, no special rights, connection limit, member of reporting_doctor or
# reporting_secretary only) and its mapping row in reporting_private.metabase_scope, in one transaction.
# The generated password is printed once and never stored or logged; it goes to psql through stdin, not the command line.
set -euo pipefail

EMAIL="${1:-}"
if [[ -z "$EMAIL" ]]; then
    echo "usage: add-metabase-user.sh <application account e-mail>" >&2
    exit 2
fi
EMAIL="$(printf '%s' "$EMAIL" | tr '[:upper:]' '[:lower:]')"
if [[ ! "$EMAIL" =~ ^[a-z0-9._%+-]+@[a-z0-9.-]+$ ]]; then
    echo "refused: '$EMAIL' is not an e-mail address" >&2
    exit 2
fi

psql_q() {
    psql -v ON_ERROR_STOP=1 -X -q -At --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" "$@"
}

ACCOUNT="$(psql_q <<SQL
SELECT id || '|' || role || '|' || CASE WHEN enabled THEN 'yes' ELSE 'no' END FROM users WHERE email = '$EMAIL';
SQL
)"
if [[ -z "$ACCOUNT" ]]; then
    echo "refused: no application account with e-mail $EMAIL" >&2
    exit 1
fi
IFS='|' read -r USER_ID ROLE ENABLED <<<"$ACCOUNT"
case "$ROLE" in
    DOCTOR) KIND=DOCTOR; PREFIX=mb_doc_; GROUP=reporting_doctor ;;
    SECRETARY) KIND=SECRETARY; PREFIX=mb_sec_; GROUP=reporting_secretary ;;
    *)
        echo "refused: $EMAIL is a $ROLE account; only doctors and secretaries get a personal reporting role" >&2
        exit 1 ;;
esac
if [[ "$ENABLED" != "yes" ]]; then
    echo "refused: the account $EMAIL is disabled" >&2
    exit 1
fi

PG_ROLE="${PREFIX}$(printf '%s' "$USER_ID" | tr -d '-' | cut -c1-8)"
EXISTING="$(psql_q <<SQL
SELECT (SELECT count(*) FROM pg_roles WHERE rolname = '$PG_ROLE')
     + (SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '$PG_ROLE' OR user_id = '$USER_ID');
SQL
)"
if [[ "$EXISTING" != "0" ]]; then
    echo "refused: $EMAIL already has a reporting role or mapping ($PG_ROLE); run remove-metabase-user.sh first" >&2
    exit 1
fi

PASSWORD="$(head -c 48 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-32)"
if [[ ${#PASSWORD} -lt 32 ]]; then
    echo "failed: could not generate a password" >&2
    exit 1
fi

psql_q <<SQL
BEGIN;
CREATE ROLE "$PG_ROLE" LOGIN PASSWORD '$PASSWORD' NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS INHERIT
    CONNECTION LIMIT 5;
GRANT $GROUP TO "$PG_ROLE" WITH INHERIT TRUE, SET FALSE, ADMIN FALSE;
INSERT INTO reporting_private.metabase_scope (pg_role, user_id, kind) VALUES ('$PG_ROLE', '$USER_ID', '$KIND');
COMMIT;
SQL

echo "Provisioned $KIND $EMAIL"
echo "PostgreSQL role: $PG_ROLE (schema $GROUP)"
echo "Password (shown once, put it in the personal Metabase connection now): $PASSWORD"
