-- Phase 1: append-only audit log of medical-data reads and modifications (used from Phase 4).
--
-- Protection levels (see docs/security.md):
--   * cabinet_app (the running application): UPDATE, DELETE, TRUNCATE revoked; it owns nothing, so it can
--     neither disable the triggers nor drop the table.
--   * cabinet_owner: the triggers below block accidental UPDATE/DELETE/TRUNCATE. They do NOT stop a deliberate
--     owner, who can disable or drop them; nor a superuser. Append-only does not mean authentic.
CREATE TABLE audit_log (
    id           BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    actor_id     UUID,                         -- NULL for system actions
    actor_role   VARCHAR(20),
    action       VARCHAR(40)  NOT NULL,        -- e.g. READ, CREATE, UPDATE
    target_type  VARCHAR(40)  NOT NULL,        -- e.g. CONSULTATION
    target_id    UUID,
    ip           VARCHAR(45)                   -- IPv4 or IPv6 text form
);

CREATE INDEX audit_log_occurred_idx ON audit_log (occurred_at DESC);
CREATE INDEX audit_log_actor_idx    ON audit_log (actor_id, occurred_at DESC);
CREATE INDEX audit_log_target_idx   ON audit_log (target_type, target_id, occurred_at DESC);

REVOKE UPDATE, DELETE, TRUNCATE ON audit_log FROM cabinet_app;

CREATE FUNCTION audit_log_block_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'insufficient_privilege';
END
$$;

CREATE TRIGGER audit_log_no_update
    BEFORE UPDATE ON audit_log FOR EACH ROW EXECUTE FUNCTION audit_log_block_change();
CREATE TRIGGER audit_log_no_delete
    BEFORE DELETE ON audit_log FOR EACH ROW EXECUTE FUNCTION audit_log_block_change();
CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit_log FOR EACH STATEMENT EXECUTE FUNCTION audit_log_block_change();
