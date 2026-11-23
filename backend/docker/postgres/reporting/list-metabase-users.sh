#!/bin/bash
# Phase 7: list the personal reporting roles, the accounts they are mapped to and their open sessions
# (docs/reporting.md). Read-only. Run as the Postgres superuser inside the database container:
#   docker compose -f docker-compose.dev.yml exec postgres bash /reporting/list-metabase-users.sh
# Machine-readable outputs, read by the configuration check (docs/reporting.md, "Configuration check"):
#   --csv    pg_role;group;kind;email;app_role;enabled;mapping_ok;sessions
#   --staff  email;role;enabled;first_name;last_name of every ADMIN, DOCTOR and SECRETARY account (never patients)
set -euo pipefail

FORMAT=aligned
case "${1:-}" in
    --csv) FORMAT=csv ;;
    --staff)
        psql -v ON_ERROR_STOP=1 -X -q -At -F ';' --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -c \
            "SELECT lower(email), role, enabled, first_name, last_name FROM users
              WHERE role IN ('ADMIN', 'DOCTOR', 'SECRETARY') ORDER BY 1"
        exit 0 ;;
    "") ;;
    *) echo "usage: list-metabase-users.sh [--csv | --staff]" >&2; exit 2 ;;
esac

QUERY="
WITH roles AS (
    SELECT r.rolname AS pg_role,
           (SELECT string_agg(g.rolname, ',') FROM pg_auth_members m JOIN pg_roles g ON g.oid = m.roleid
             WHERE m.member = r.oid) AS group_role
      FROM pg_roles r WHERE r.rolname ~ '^mb_(doc|sec)_[0-9a-f]{8}\$'
), names AS (
    SELECT pg_role FROM roles UNION SELECT pg_role FROM reporting_private.metabase_scope
)
SELECT n.pg_role,
       coalesce(r.group_role, '-') AS group_role,
       coalesce(s.kind, '-') AS kind,
       coalesce(u.email, '-') AS email,
       coalesce(u.role, '-') AS app_role,
       coalesce(u.enabled::text, '-') AS enabled,
       coalesce(r.pg_role IS NOT NULL AND s.pg_role IS NOT NULL AND u.enabled AND u.role = s.kind
        AND r.group_role = CASE s.kind WHEN 'DOCTOR' THEN 'reporting_doctor' ELSE 'reporting_secretary' END
        AND n.pg_role LIKE CASE s.kind WHEN 'DOCTOR' THEN 'mb_doc_%' ELSE 'mb_sec_%' END, false) AS mapping_ok,
       (SELECT count(*) FROM pg_stat_activity a WHERE a.usename = n.pg_role) AS sessions
  FROM names n
  LEFT JOIN roles r ON r.pg_role = n.pg_role
  LEFT JOIN reporting_private.metabase_scope s ON s.pg_role = n.pg_role
  LEFT JOIN users u ON u.id = s.user_id
 ORDER BY n.pg_role;"

if [[ "$FORMAT" == "csv" ]]; then
    psql -v ON_ERROR_STOP=1 -X -q -At -F ';' --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -c "$QUERY"
else
    psql -v ON_ERROR_STOP=1 -X -q --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -c "$QUERY"
fi
