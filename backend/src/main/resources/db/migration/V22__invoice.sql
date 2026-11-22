-- Phase 6: invoices (approved plan §6, §14). One non-cancelled invoice per completed appointment. Lifecycle
-- DRAFT -> ISSUED -> PAID, or CANCELLED while nothing is paid; PAID -> ISSUED only through an admin correction.
-- Amounts are TND millimes. Issued content (lines, totals, number, issue-time snapshot) is immutable.

CREATE TABLE invoice (
    id                   UUID          PRIMARY KEY,
    patient_id           UUID          NOT NULL REFERENCES patient (id),
    appointment_id       UUID          NOT NULL REFERENCES appointment (id),
    doctor_id            UUID          NOT NULL REFERENCES users (id),
    service_date         DATE          NOT NULL,
    currency             VARCHAR(3)    NOT NULL,
    status               VARCHAR(10)   NOT NULL,
    number               VARCHAR(20),
    issued_at            TIMESTAMPTZ,
    total                BIGINT        NOT NULL DEFAULT 0,
    paid_total           BIGINT        NOT NULL DEFAULT 0,
    alert_flag           BOOLEAN       NOT NULL DEFAULT FALSE,
    cancelled_at         TIMESTAMPTZ,
    cancelled_by         UUID          REFERENCES users (id),
    cancel_reason        VARCHAR(500),
    -- snapshot taken at issue time (plan §6.1, §13): later changes never alter an issued invoice
    patient_name         VARCHAR(201),
    patient_file_number  VARCHAR(20),
    doctor_name          VARCHAR(201),
    practice_name        VARCHAR(200),
    practice_address     VARCHAR(500),
    practice_phone       VARCHAR(30),
    practice_tax_id      VARCHAR(50),
    invoice_footer       VARCHAR(500),
    created_at           TIMESTAMPTZ   NOT NULL,
    created_by           UUID          NOT NULL REFERENCES users (id),
    updated_at           TIMESTAMPTZ   NOT NULL,
    updated_by           UUID          REFERENCES users (id),
    version              BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT invoice_status_check     CHECK (status IN ('DRAFT', 'ISSUED', 'PAID', 'CANCELLED')),
    CONSTRAINT invoice_currency_check   CHECK (currency = 'TND'),
    CONSTRAINT invoice_number_uq        UNIQUE (number),
    CONSTRAINT invoice_number_issued_check CHECK ((number IS NULL) = (issued_at IS NULL)),
    CONSTRAINT invoice_draft_number_check  CHECK (status <> 'DRAFT' OR number IS NULL),
    -- a cancelled invoice may have a number (issued, then cancelled) or not (draft discarded)
    CONSTRAINT invoice_issued_number_check CHECK (status NOT IN ('ISSUED', 'PAID') OR number IS NOT NULL),
    CONSTRAINT invoice_snapshot_check   CHECK (number IS NULL
        OR (patient_name IS NOT NULL AND patient_file_number IS NOT NULL AND doctor_name IS NOT NULL)),
    CONSTRAINT invoice_amounts_check    CHECK (total >= 0 AND paid_total >= 0 AND paid_total <= total),
    CONSTRAINT invoice_issued_total_check CHECK (number IS NULL OR total > 0),
    CONSTRAINT invoice_paid_check       CHECK (status <> 'PAID' OR paid_total = total),
    CONSTRAINT invoice_issued_balance_check CHECK (status <> 'ISSUED' OR paid_total < total),
    CONSTRAINT invoice_unpaid_check     CHECK (status NOT IN ('DRAFT', 'CANCELLED') OR paid_total = 0),
    CONSTRAINT invoice_draft_alert_check CHECK (status <> 'DRAFT' OR alert_flag = FALSE),
    CONSTRAINT invoice_cancel_check     CHECK (
        (status = 'CANCELLED') = (cancelled_at IS NOT NULL)
        AND (cancelled_at IS NULL) = (cancelled_by IS NULL)
        AND (cancelled_at IS NULL) = (cancel_reason IS NULL)),
    CONSTRAINT invoice_cancel_reason_check CHECK (cancel_reason IS NULL OR char_length(btrim(cancel_reason)) > 0)
);

CREATE UNIQUE INDEX invoice_one_per_appointment ON invoice (appointment_id) WHERE status <> 'CANCELLED';
CREATE INDEX invoice_patient_issued_idx ON invoice (patient_id, issued_at);
CREATE INDEX invoice_status_idx ON invoice (status);
CREATE INDEX invoice_issued_idx ON invoice (issued_at);

-- Immutability (plan §6.4, §6.5). Once the invoice has left DRAFT only status, paid_total, alert_flag, the
-- cancellation columns (set once), updated_* and version may change, along the allowed transitions.
CREATE FUNCTION invoice_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.number IS NOT NULL AND NEW.number IS DISTINCT FROM OLD.number
       OR OLD.issued_at IS NOT NULL AND NEW.issued_at IS DISTINCT FROM OLD.issued_at THEN
        RAISE EXCEPTION 'invoice number and issue date cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF NEW.id <> OLD.id OR NEW.created_at <> OLD.created_at OR NEW.created_by <> OLD.created_by THEN
        RAISE EXCEPTION 'invoice identity cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF OLD.status <> 'DRAFT' AND (
           NEW.patient_id <> OLD.patient_id OR NEW.appointment_id <> OLD.appointment_id
        OR NEW.doctor_id <> OLD.doctor_id OR NEW.service_date <> OLD.service_date
        OR NEW.currency <> OLD.currency OR NEW.total <> OLD.total
        OR NEW.number IS DISTINCT FROM OLD.number OR NEW.issued_at IS DISTINCT FROM OLD.issued_at
        OR NEW.patient_name IS DISTINCT FROM OLD.patient_name
        OR NEW.patient_file_number IS DISTINCT FROM OLD.patient_file_number
        OR NEW.doctor_name IS DISTINCT FROM OLD.doctor_name
        OR NEW.practice_name IS DISTINCT FROM OLD.practice_name
        OR NEW.practice_address IS DISTINCT FROM OLD.practice_address
        OR NEW.practice_phone IS DISTINCT FROM OLD.practice_phone
        OR NEW.practice_tax_id IS DISTINCT FROM OLD.practice_tax_id
        OR NEW.invoice_footer IS DISTINCT FROM OLD.invoice_footer) THEN
        RAISE EXCEPTION 'issued invoice content cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF OLD.cancelled_at IS NOT NULL AND (NEW.cancelled_at IS DISTINCT FROM OLD.cancelled_at
        OR NEW.cancelled_by IS DISTINCT FROM OLD.cancelled_by
        OR NEW.cancel_reason IS DISTINCT FROM OLD.cancel_reason) THEN
        RAISE EXCEPTION 'cancellation data cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_content_locked';
    END IF;
    IF NEW.status <> OLD.status AND (OLD.status, NEW.status) NOT IN (
        ('DRAFT', 'ISSUED'), ('DRAFT', 'CANCELLED'), ('ISSUED', 'PAID'), ('ISSUED', 'CANCELLED'),
        ('PAID', 'ISSUED')) THEN
        RAISE EXCEPTION 'invoice status % -> % is not allowed', OLD.status, NEW.status
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_status_transition';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER invoice_guard BEFORE UPDATE ON invoice FOR EACH ROW EXECUTE FUNCTION invoice_guard();

CREATE TABLE invoice_line (
    id          UUID          PRIMARY KEY,
    invoice_id  UUID          NOT NULL REFERENCES invoice (id),
    position    SMALLINT      NOT NULL,
    item_id     UUID          REFERENCES billing_item (id),
    label       VARCHAR(100)  NOT NULL,
    quantity    SMALLINT      NOT NULL,
    unit_price  BIGINT        NOT NULL,
    line_total  BIGINT        NOT NULL,
    CONSTRAINT invoice_line_position_uq UNIQUE (invoice_id, position),
    CONSTRAINT invoice_line_label_check CHECK (char_length(btrim(label)) BETWEEN 1 AND 100),
    CONSTRAINT invoice_line_quantity_check CHECK (quantity BETWEEN 1 AND 99),
    CONSTRAINT invoice_line_price_check CHECK (unit_price > 0 AND unit_price <= 999999999),
    CONSTRAINT invoice_line_total_check CHECK (line_total = quantity * unit_price)
);

-- Lines change only while their invoice is a DRAFT (checked on the locked parent row). This is what makes the single
-- DELETE privilege of cabinet_app on billing tables harmless: lines of issued, paid or cancelled invoices cannot be
-- inserted, changed or removed, even by a bug or SQL injection running as cabinet_app.
CREATE FUNCTION invoice_line_draft_only() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    parent_status VARCHAR(10);
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN
        SELECT status INTO parent_status FROM invoice WHERE id = OLD.invoice_id FOR UPDATE;
        IF parent_status IS DISTINCT FROM 'DRAFT' THEN
            RAISE EXCEPTION 'lines of a non-draft invoice cannot be changed'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_line_locked';
        END IF;
    END IF;
    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        SELECT status INTO parent_status FROM invoice WHERE id = NEW.invoice_id FOR UPDATE;
        IF parent_status IS DISTINCT FROM 'DRAFT' THEN
            RAISE EXCEPTION 'lines of a non-draft invoice cannot be changed'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'invoice_line_locked';
        END IF;
        RETURN NEW;
    END IF;
    RETURN OLD;
END
$$;

CREATE TRIGGER invoice_line_draft_only BEFORE INSERT OR UPDATE OR DELETE ON invoice_line
    FOR EACH ROW EXECUTE FUNCTION invoice_line_draft_only();

CREATE INDEX invoice_line_invoice_idx ON invoice_line (invoice_id, position);

-- Gapless yearly numbering (plan §6.3): the issuing transaction increments the year's row, which stays locked until
-- commit; a rolled-back issue rolls the counter back.
CREATE TABLE invoice_number_counter (
    year        SMALLINT  PRIMARY KEY,
    last_value  INTEGER   NOT NULL,
    CONSTRAINT invoice_number_counter_check CHECK (year BETWEEN 2000 AND 9999 AND last_value > 0)
);

-- Lifecycle history, append-only.
CREATE TABLE invoice_event (
    id           BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    invoice_id   UUID         NOT NULL REFERENCES invoice (id),
    type         VARCHAR(30)  NOT NULL,
    actor_id     UUID         REFERENCES users (id),
    occurred_at  TIMESTAMPTZ  NOT NULL,
    related_id   UUID,
    CONSTRAINT invoice_event_type_check CHECK (type IN ('CREATED', 'LINES_REPLACED', 'ISSUED', 'CANCELLED',
        'PAYMENT_RECORDED', 'PAYMENT_CORRECTED', 'PAID', 'REOPENED_BY_CORRECTION', 'CHECKOUT_CREATED',
        'CHECKOUT_CLOSED', 'ALERT_RAISED', 'ALERT_RESOLVED'))
);

CREATE INDEX invoice_event_invoice_idx ON invoice_event (invoice_id, id);

-- Shared guard for the append-only billing tables (same protection levels as audit_log, see docs/security.md).
CREATE FUNCTION billing_append_only() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION '% is append-only: % is not allowed', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'insufficient_privilege';
END
$$;

CREATE TRIGGER invoice_event_no_update BEFORE UPDATE ON invoice_event
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER invoice_event_no_delete BEFORE DELETE ON invoice_event
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER invoice_event_no_truncate BEFORE TRUNCATE ON invoice_event
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();

REVOKE DELETE, TRUNCATE ON invoice FROM cabinet_app;
REVOKE TRUNCATE ON invoice_line FROM cabinet_app;   -- DELETE stays: draft lines only (trigger above)
REVOKE DELETE, TRUNCATE ON invoice_number_counter FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON invoice_event FROM cabinet_app;
