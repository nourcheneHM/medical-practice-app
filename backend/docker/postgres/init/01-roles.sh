#!/bin/bash
# Runs once, on first start of an empty Postgres data directory (docker-entrypoint-initdb.d),
# as the Postgres superuser. Passwords come from environment variables; nothing is hard-coded.
#
# Roles:
#   cabinet_owner : owns the database and the public schema; used ONLY by Flyway (DDL).
#   cabinet_app   : backend runtime; DML on tables created by cabinet_owner, no DDL.
#   metabase_ro   : analytics; CONNECT only for now. Phase 7 grants SELECT on the "reporting" schema.
set -euo pipefail

: "${CABINET_OWNER_PASSWORD:?CABINET_OWNER_PASSWORD is required}"
: "${CABINET_APP_PASSWORD:?CABINET_APP_PASSWORD is required}"
: "${METABASE_RO_PASSWORD:?METABASE_RO_PASSWORD is required}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v dbname="$POSTGRES_DB" \
     -v owner_pw="$CABINET_OWNER_PASSWORD" \
     -v app_pw="$CABINET_APP_PASSWORD" \
     -v mb_pw="$METABASE_RO_PASSWORD" <<'EOSQL'

CREATE ROLE cabinet_owner LOGIN PASSWORD :'owner_pw' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE ROLE cabinet_app   LOGIN PASSWORD :'app_pw'   NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE ROLE metabase_ro   LOGIN PASSWORD :'mb_pw'    NOSUPERUSER NOCREATEDB NOCREATEROLE;

-- cabinet_owner owns the database (so Flyway may create trusted extensions such as btree_gist later)
-- and the public schema.
ALTER DATABASE :"dbname" OWNER TO cabinet_owner;
ALTER SCHEMA public OWNER TO cabinet_owner;

-- Nobody gets anything implicitly.
REVOKE ALL ON DATABASE :"dbname" FROM PUBLIC;
REVOKE ALL ON SCHEMA public FROM PUBLIC;

GRANT CONNECT ON DATABASE :"dbname" TO cabinet_app, metabase_ro;

-- Runtime user: may use the schema but NOT create objects in it (no CREATE privilege).
GRANT USAGE ON SCHEMA public TO cabinet_app;

-- Every table/sequence later created by cabinet_owner (i.e. by Flyway) is automatically usable
-- by the application for DML. Tables that must be stricter (audit_log) get an explicit REVOKE
-- in their own migration. metabase_ro receives NO default privileges.
ALTER DEFAULT PRIVILEGES FOR ROLE cabinet_owner IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO cabinet_app;
ALTER DEFAULT PRIVILEGES FOR ROLE cabinet_owner IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO cabinet_app;
EOSQL
