#!/bin/bash
# Phase 7: immediate revocation of a personal reporting role (docs/reporting.md, "Revocation"). Run as the Postgres
# superuser inside the database container, for example:
#   docker compose -f docker-compose.dev.yml exec postgres bash /reporting/remove-metabase-user.sh doctor@example.org
#   docker compose -f docker-compose.dev.yml exec postgres bash /reporting/remove-metabase-user.sh mb_doc_1a2b3c4d
#
# Every step is its own statement, committed before the next one starts. Any failure stops the script with a non-zero
# exit; the mapping, once deleted, is never restored. The script is idempotent: a re-run finishes what is left.
#   1. NOLOGIN CONNECTION LIMIT 0             (no new connection)
#   2. delete the scope mapping and commit    (scoped views return no rows from now on, even on open sessions)
#   3. terminate the role's sessions          (only after step 2 is committed and checked)
#   4. poll until no session remains
#   5. revoke the group membership            (checked in pg_auth_members)
#   6. check dependencies, DROP OWNED BY      (refuses if the role owns an object; checked in pg_shdepend)
#   7. DROP ROLE
#   8. final verification and report
set -euo pipefail
trap 'echo "STOPPED: unexpected error at line $LINENO; the state is no worse than before, re-run to finish" >&2' ERR

ARG="${1:-}"
if [[ -z "$ARG" ]]; then
    echo "usage: remove-metabase-user.sh <application account e-mail | mb_doc_xxxxxxxx | mb_sec_xxxxxxxx>" >&2
    exit 2
fi
ARG="$(printf '%s' "$ARG" | tr '[:upper:]' '[:lower:]')"
ROLE_PATTERN='^mb_(doc|sec)_[0-9a-f]{8}$'

psql_q() {
    psql -v ON_ERROR_STOP=1 -X -q -At --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" "$@"
}
fail() {
    echo "STOPPED at step $1: $2" >&2
    exit 1
}
now() {
    date -u +%Y-%m-%dT%H:%M:%SZ
}

# ------------------------------------------------------------------ which role
if [[ "$ARG" =~ $ROLE_PATTERN ]]; then
    PG_ROLE="$ARG"
elif [[ "$ARG" =~ ^[a-z0-9._%+-]+@[a-z0-9.-]+$ ]]; then
    if [[ "$(psql_q -c "SELECT count(*) FROM users WHERE email = '$ARG'")" == "0" ]]; then
        echo "refused: no application account with e-mail $ARG" >&2
        exit 1
    fi
    PG_ROLE="$(psql_q <<SQL
SELECT s.pg_role FROM reporting_private.metabase_scope s JOIN users u ON u.id = s.user_id WHERE u.email = '$ARG';
SQL
)"
    if [[ -z "$PG_ROLE" ]]; then
        # Mapping already gone (an interrupted earlier run): find the role from the account id.
        PG_ROLE="$(psql_q <<SQL
SELECT string_agg(r.rolname, ' ') FROM users u
JOIN pg_roles r ON r.rolname IN ('mb_doc_' || left(replace(u.id::text, '-', ''), 8),
                                 'mb_sec_' || left(replace(u.id::text, '-', ''), 8))
WHERE u.email = '$ARG';
SQL
)"
    fi
    if [[ -z "$PG_ROLE" ]]; then
        echo "Nothing to remove: $ARG has no reporting role and no mapping."
        exit 0
    fi
    if [[ "$PG_ROLE" == *" "* ]]; then
        echo "refused: $ARG has several reporting roles ($PG_ROLE); remove each by role name" >&2
        exit 1
    fi
else
    echo "refused: '$ARG' is neither an e-mail address nor a reporting role name (mb_doc_/mb_sec_ + 8 hex)" >&2
    exit 2
fi
if [[ ! "$PG_ROLE" =~ $ROLE_PATTERN ]]; then
    echo "refused: '$PG_ROLE' is not a personal reporting role" >&2
    exit 1
fi

ROLE_EXISTS="$(psql_q -c "SELECT count(*) FROM pg_roles WHERE rolname = '$PG_ROLE'")"
MAPPED="$(psql_q -c "SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '$PG_ROLE'")"
if [[ "$ROLE_EXISTS" == "0" && "$MAPPED" == "0" ]]; then
    # Already revoked (a second run) if the name belongs to an application account; otherwise the name is unknown.
    KNOWN="$(psql_q -c "SELECT count(*) FROM users
                        WHERE left(replace(id::text, '-', ''), 8) = right('$PG_ROLE', 8)")"
    if [[ "$KNOWN" == "0" ]]; then
        echo "refused: unknown reporting role $PG_ROLE (no such role, no mapping, no matching account)" >&2
        exit 1
    fi
    echo "Nothing to remove: $PG_ROLE does not exist and has no mapping (already revoked)."
    exit 0
fi
if [[ "$ROLE_EXISTS" != "0" ]]; then
    SAFE="$(psql_q -c "SELECT NOT (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls)
                         FROM pg_roles WHERE rolname = '$PG_ROLE'")"
    [[ "$SAFE" == "t" ]] || fail 0 "$PG_ROLE has special attributes; it is not a role created by add-metabase-user.sh"
fi
echo "Revoking $PG_ROLE"

# ------------------------------------------------------------------ 1. no new connection
if [[ "$ROLE_EXISTS" != "0" ]]; then
    psql_q -c "ALTER ROLE \"$PG_ROLE\" NOLOGIN CONNECTION LIMIT 0" || fail 1 "could not set NOLOGIN"
    [[ "$(psql_q -c "SELECT rolcanlogin FROM pg_roles WHERE rolname = '$PG_ROLE'")" == "f" ]] \
        || fail 1 "the role can still log in"
fi
echo "1. new connections refused (NOLOGIN, CONNECTION LIMIT 0)"

# ------------------------------------------------------------------ 2. remove the mapping, commit, check
psql_q <<SQL || fail 2 "could not delete the mapping"
BEGIN;
DELETE FROM reporting_private.metabase_scope WHERE pg_role = '$PG_ROLE';
COMMIT;
SQL
[[ "$(psql_q -c "SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '$PG_ROLE'")" == "0" ]] \
    || fail 2 "a mapping row is still present; no session was terminated"
MAPPING_REMOVED_AT="$(now)"
echo "2. mapping removed and committed at $MAPPING_REMOVED_AT (scoped views now return no rows for this role)"

if [[ "$ROLE_EXISTS" == "0" ]]; then
    echo "The role itself no longer exists; nothing else to do."
    exit 0
fi

# ------------------------------------------------------------------ 3. terminate sessions
TERMINATED="$(psql_q -c "SELECT count(*) FROM (SELECT pg_terminate_backend(pid) FROM pg_stat_activity
                                               WHERE usename = '$PG_ROLE') t")" || fail 3 "could not terminate sessions"
echo "3. sessions terminated: $TERMINATED"

# ------------------------------------------------------------------ 4. no session remains
REMAINING=1
for _ in $(seq 1 20); do
    REMAINING="$(psql_q -c "SELECT count(*) FROM pg_stat_activity WHERE usename = '$PG_ROLE'")"
    [[ "$REMAINING" == "0" ]] && break
    sleep 0.5
done
[[ "$REMAINING" == "0" ]] || fail 4 "$REMAINING session(s) of $PG_ROLE still open after 10 seconds"
echo "4. no session remains"

# ------------------------------------------------------------------ 5. revoke the group membership
MEMBER_OF="$(psql_q -c "SELECT string_agg(g.rolname, ', ') FROM pg_auth_members m JOIN pg_roles g ON g.oid = m.roleid
                     JOIN pg_roles r ON r.oid = m.member WHERE r.rolname = '$PG_ROLE'")"
for G in reporting_doctor reporting_secretary; do
    if [[ "$(psql_q -c "SELECT count(*) FROM pg_auth_members m JOIN pg_roles g ON g.oid = m.roleid
                        JOIN pg_roles r ON r.oid = m.member WHERE r.rolname = '$PG_ROLE' AND g.rolname = '$G'")" != "0" ]]; then
        psql_q -c "REVOKE $G FROM \"$PG_ROLE\"" || fail 5 "could not revoke $G"
    fi
done
LEFT_MEMBERSHIPS="$(psql_q -c "SELECT string_agg(g.rolname || ' (member ' || r.rolname || ', grantor ' || gr.rolname || ')', '; ')
    FROM pg_auth_members m JOIN pg_roles g ON g.oid = m.roleid JOIN pg_roles r ON r.oid = m.member
    JOIN pg_roles gr ON gr.oid = m.grantor
    WHERE r.rolname = '$PG_ROLE' OR gr.rolname = '$PG_ROLE' OR g.rolname = '$PG_ROLE'")"
[[ -z "$LEFT_MEMBERSHIPS" ]] || fail 5 "memberships remain: $LEFT_MEMBERSHIPS"
echo "5. group membership revoked (${MEMBER_OF:-none})"

# ------------------------------------------------------------------ 6. dependencies
OWNED="$(psql_q -c "SELECT string_agg(d.classid::regclass::text || ' ' || d.objid::text || ' in db ' || d.dbid::text, '; ')
                    FROM pg_shdepend d JOIN pg_roles r ON r.oid = d.refobjid
                    WHERE d.refclassid = 'pg_authid'::regclass AND r.rolname = '$PG_ROLE' AND d.deptype = 'o'")"
[[ -z "$OWNED" ]] || fail 6 "$PG_ROLE owns objects ($OWNED); DROP OWNED BY would delete them, resolve by hand"
psql_q -c "DROP OWNED BY \"$PG_ROLE\"" || fail 6 "DROP OWNED BY failed"
DEPS="$(psql_q -c "SELECT string_agg(d.classid::regclass::text || ' ' || d.objid::text || ' (' || d.deptype::text || ') in db ' || d.dbid::text, '; ')
                   FROM pg_shdepend d JOIN pg_roles r ON r.oid = d.refobjid
                   WHERE d.refclassid = 'pg_authid'::regclass AND r.rolname = '$PG_ROLE'")"
[[ -z "$DEPS" ]] || fail 6 "dependencies remain, DROP ROLE not attempted: $DEPS"
echo "6. no dependency remains"

# ------------------------------------------------------------------ 7. drop the role
psql_q -c "DROP ROLE \"$PG_ROLE\"" || fail 7 "DROP ROLE failed"
echo "7. role dropped"

# ------------------------------------------------------------------ 8. final verification
CHECK="$(psql_q <<SQL
SELECT (SELECT count(*) FROM pg_roles WHERE rolname = '$PG_ROLE')
    || ' ' || (SELECT count(*) FROM pg_stat_activity WHERE usename = '$PG_ROLE')
    || ' ' || (SELECT count(*) FROM reporting_private.metabase_scope WHERE pg_role = '$PG_ROLE');
SQL
)"
[[ "$CHECK" == "0 0 0" ]] || fail 8 "verification failed (role, sessions, mappings = $CHECK)"
echo "8. verified: no role, no membership, no dependency, no mapping, no session"
echo
echo "Revocation report"
echo "  role:                 $PG_ROLE"
echo "  mapping removed at:   $MAPPING_REMOVED_AT"
echo "  sessions terminated:  $TERMINATED"
echo "  membership revoked:   ${MEMBER_OF:-none}"
echo "  dependencies:         none"
echo "  role dropped at:      $(now)"
echo "Next: the Metabase steps of docs/reporting.md (group, cache, account, connection), then the configuration check."
