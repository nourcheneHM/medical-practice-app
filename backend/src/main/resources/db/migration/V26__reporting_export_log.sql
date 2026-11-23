-- Phase 7: append-only log of the admin CSV exports of reporting views (approved plan §8). Same protections as
-- billing_export_log: cabinet_app may only insert and read; triggers block accidental changes by the owner (they do not
-- stop a deliberate owner or a superuser, see docs/security.md).

CREATE TABLE reporting_export_log (
    id           UUID          PRIMARY KEY,
    exported_by  UUID          NOT NULL REFERENCES users (id),
    exported_at  TIMESTAMPTZ   NOT NULL,
    dataset      VARCHAR(60)   NOT NULL,
    period_from  DATE,
    period_to    DATE,
    row_count    INTEGER       NOT NULL,
    CONSTRAINT reporting_export_dataset_check CHECK (dataset ~ '^[a-z_]{1,60}$'),
    CONSTRAINT reporting_export_period_check CHECK ((period_from IS NULL) = (period_to IS NULL)
                                                    AND (period_to IS NULL OR period_to >= period_from)),
    CONSTRAINT reporting_export_rows_check CHECK (row_count >= 0)
);

CREATE INDEX reporting_export_log_exported_idx ON reporting_export_log (exported_at DESC);

CREATE TRIGGER reporting_export_log_no_update BEFORE UPDATE ON reporting_export_log
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER reporting_export_log_no_delete BEFORE DELETE ON reporting_export_log
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER reporting_export_log_no_truncate BEFORE TRUNCATE ON reporting_export_log
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();

REVOKE UPDATE, DELETE, TRUNCATE ON reporting_export_log FROM cabinet_app;
