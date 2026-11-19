-- Phase 6: Stripe Checkout attempts, verified webhook events, billing alerts and the export log (approved plan §9,
-- §11, §14). Test mode only. No card data is ever stored.

-- One row per Checkout attempt. The id is also the Stripe idempotency key; every create request of the attempt carries
-- the same key and the same absolute expires_at (T0 + 40 min), and is only started before send_deadline (T0 + 5 min).
CREATE TABLE stripe_checkout_session (
    id                        UUID          PRIMARY KEY,
    invoice_id                UUID          NOT NULL REFERENCES invoice (id),
    status                    VARCHAR(10)   NOT NULL,
    expected_amount           BIGINT        NOT NULL,
    expected_provider_amount  BIGINT        NOT NULL,
    conversion_rule           VARCHAR(20)   NOT NULL,
    created_at                TIMESTAMPTZ   NOT NULL,
    send_deadline             TIMESTAMPTZ   NOT NULL,
    expires_at                TIMESTAMPTZ   NOT NULL,
    stripe_idempotency_key    VARCHAR(64)   NOT NULL,
    sends_started             INTEGER       NOT NULL DEFAULT 0,
    sends_answered            INTEGER       NOT NULL DEFAULT 0,
    -- false as soon as one answer was not a definite rejection (a session, 409, 429, 5xx)
    all_answers_rejected      BOOLEAN       NOT NULL DEFAULT TRUE,
    last_send_outcome         VARCHAR(20),
    stripe_session_id         VARCHAR(255),
    stripe_created_at         TIMESTAMPTZ,
    checkout_url              TEXT,
    credited                  BOOLEAN       NOT NULL DEFAULT FALSE,
    closed_by                 VARCHAR(20),
    updated_at                TIMESTAMPTZ   NOT NULL,
    CONSTRAINT scs_status_check CHECK (status IN ('CREATING', 'OPEN', 'EXPIRING', 'COMPLETED', 'EXPIRED', 'FAILED')),
    CONSTRAINT scs_rule_check CHECK (conversion_rule = 'NOMINAL_1_TO_1'),
    CONSTRAINT scs_amount_check CHECK (expected_amount >= 500 AND expected_provider_amount * 10 = expected_amount),
    CONSTRAINT scs_timing_check CHECK (send_deadline = created_at + INTERVAL '5 minutes'
                                       AND expires_at = created_at + INTERVAL '40 minutes'),
    CONSTRAINT scs_key_check CHECK (stripe_idempotency_key = id::text),
    CONSTRAINT scs_sends_check CHECK (sends_answered >= 0 AND sends_answered <= sends_started),
    CONSTRAINT scs_failed_check CHECK (status <> 'FAILED'
        OR (sends_answered = sends_started AND sends_started > 0 AND all_answers_rejected)),
    CONSTRAINT scs_session_known_check CHECK (status NOT IN ('OPEN', 'EXPIRING', 'COMPLETED')
                                              OR stripe_session_id IS NOT NULL),
    CONSTRAINT scs_closed_by_check CHECK (
        (status IN ('CREATING', 'OPEN', 'EXPIRING')) = (closed_by IS NULL)
        AND (closed_by IS NULL OR closed_by IN ('STRIPE_EXPIRE', 'STRIPE_RETRIEVE', 'STRIPE_LIST', 'WEBHOOK',
                                                'ALL_SENDS_REJECTED'))),
    CONSTRAINT scs_credited_check CHECK (NOT credited OR status = 'COMPLETED'),
    CONSTRAINT scs_session_uq UNIQUE (stripe_session_id),
    CONSTRAINT scs_key_uq UNIQUE (stripe_idempotency_key)
);

-- At most one attempt per invoice that could still produce a payable session.
CREATE UNIQUE INDEX scs_one_active_per_invoice ON stripe_checkout_session (invoice_id)
    WHERE status IN ('CREATING', 'OPEN', 'EXPIRING');
CREATE INDEX scs_invoice_idx ON stripe_checkout_session (invoice_id, created_at);
CREATE INDEX scs_sweep_idx ON stripe_checkout_session (status, expires_at);

-- The attempt's identity and timing never change; the Stripe session id is set once; counters never go back; a final
-- attempt can only become COMPLETED (a verified completed webhook), and a credit is never undone.
CREATE FUNCTION scs_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.id <> OLD.id OR NEW.invoice_id <> OLD.invoice_id OR NEW.expected_amount <> OLD.expected_amount
        OR NEW.expected_provider_amount <> OLD.expected_provider_amount
        OR NEW.conversion_rule <> OLD.conversion_rule OR NEW.created_at <> OLD.created_at
        OR NEW.send_deadline <> OLD.send_deadline OR NEW.expires_at <> OLD.expires_at
        OR NEW.stripe_idempotency_key <> OLD.stripe_idempotency_key THEN
        RAISE EXCEPTION 'checkout attempt identity and timing cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'scs_immutable';
    END IF;
    IF OLD.stripe_session_id IS NOT NULL AND NEW.stripe_session_id IS DISTINCT FROM OLD.stripe_session_id THEN
        RAISE EXCEPTION 'stripe_session_id is set once'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'scs_immutable';
    END IF;
    IF NEW.sends_started < OLD.sends_started OR NEW.sends_answered < OLD.sends_answered
        OR (OLD.credited AND NOT NEW.credited) OR (NOT OLD.all_answers_rejected AND NEW.all_answers_rejected) THEN
        RAISE EXCEPTION 'checkout attempt counters cannot go back'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'scs_immutable';
    END IF;
    IF OLD.status IN ('COMPLETED', 'EXPIRED', 'FAILED') AND NEW.status <> OLD.status
        AND NOT (NEW.status = 'COMPLETED' AND OLD.status IN ('EXPIRED', 'FAILED')) THEN
        RAISE EXCEPTION 'final checkout attempt % can only become COMPLETED', OLD.status
            USING ERRCODE = 'check_violation', CONSTRAINT = 'scs_final_status';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER scs_guard BEFORE UPDATE ON stripe_checkout_session FOR EACH ROW EXECUTE FUNCTION scs_guard();

ALTER TABLE payment ADD CONSTRAINT payment_checkout_attempt_fk
    FOREIGN KEY (checkout_attempt_id) REFERENCES stripe_checkout_session (id);

-- Verified webhook events, recorded once with their outcome (idempotency).
CREATE TABLE stripe_webhook_event (
    id                 VARCHAR(255)  PRIMARY KEY,
    type               VARCHAR(100)  NOT NULL,
    livemode           BOOLEAN       NOT NULL,
    stripe_created_at  TIMESTAMPTZ   NOT NULL,
    received_at        TIMESTAMPTZ   NOT NULL,
    outcome            VARCHAR(30)   NOT NULL,
    attempt_id         UUID          REFERENCES stripe_checkout_session (id),
    invoice_id         UUID          REFERENCES invoice (id),
    CONSTRAINT swe_outcome_check CHECK (outcome IN ('CREDITED', 'NOT_CREDITED_MISMATCH', 'NOT_CREDITED_LATE',
        'PROCESSED', 'IGNORED', 'REJECTED_LIVE_MODE', 'REJECTED_INVALID', 'UNKNOWN_SESSION'))
);

CREATE INDEX swe_attempt_idx ON stripe_webhook_event (attempt_id);

-- Situations needing a human decision. Resolution (admin, mandatory note) is set once; nothing else ever changes.
CREATE TABLE billing_alert (
    id               UUID           PRIMARY KEY,
    type             VARCHAR(30)    NOT NULL,
    invoice_id       UUID           REFERENCES invoice (id),
    attempt_id       UUID           REFERENCES stripe_checkout_session (id),
    event_id         VARCHAR(255),
    created_at       TIMESTAMPTZ    NOT NULL,
    resolved_by      UUID           REFERENCES users (id),
    resolved_at      TIMESTAMPTZ,
    resolution_note  VARCHAR(1000),
    CONSTRAINT billing_alert_type_check CHECK (type IN ('AMOUNT_MISMATCH', 'CURRENCY_MISMATCH', 'INVOICE_MISMATCH',
        'LATE_PAYMENT', 'UNKNOWN_SESSION', 'REJECTED_INVALID', 'REJECTED_LIVE_MODE', 'WEBHOOK_MISSING')),
    CONSTRAINT billing_alert_resolution_check CHECK (
        (resolved_at IS NULL) = (resolved_by IS NULL) AND (resolved_at IS NULL) = (resolution_note IS NULL)),
    CONSTRAINT billing_alert_note_check CHECK (resolution_note IS NULL OR char_length(btrim(resolution_note)) > 0)
);

CREATE INDEX billing_alert_invoice_idx ON billing_alert (invoice_id) WHERE resolved_at IS NULL;
CREATE INDEX billing_alert_created_idx ON billing_alert (created_at DESC);
-- the sweep raises at most one "webhook missing" alert per attempt
CREATE UNIQUE INDEX billing_alert_one_missing_webhook ON billing_alert (attempt_id) WHERE type = 'WEBHOOK_MISSING';

CREATE FUNCTION billing_alert_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF OLD.resolved_at IS NOT NULL OR NEW.resolved_at IS NULL
        OR NEW.id <> OLD.id OR NEW.type <> OLD.type OR NEW.invoice_id IS DISTINCT FROM OLD.invoice_id
        OR NEW.attempt_id IS DISTINCT FROM OLD.attempt_id OR NEW.event_id IS DISTINCT FROM OLD.event_id
        OR NEW.created_at <> OLD.created_at THEN
        RAISE EXCEPTION 'a billing alert can only be resolved, once'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'billing_alert_resolve_once';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER billing_alert_guard BEFORE UPDATE ON billing_alert FOR EACH ROW EXECUTE FUNCTION billing_alert_guard();

CREATE TABLE billing_export_log (
    id           UUID          PRIMARY KEY,
    exported_by  UUID          NOT NULL REFERENCES users (id),
    exported_at  TIMESTAMPTZ   NOT NULL,
    type         VARCHAR(10)   NOT NULL,
    period_from  DATE          NOT NULL,
    period_to    DATE          NOT NULL,
    row_count    INTEGER       NOT NULL,
    CONSTRAINT billing_export_type_check CHECK (type IN ('INVOICES', 'PAYMENTS')),
    CONSTRAINT billing_export_period_check CHECK (period_to >= period_from AND row_count >= 0)
);

CREATE TRIGGER swe_no_update BEFORE UPDATE ON stripe_webhook_event
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER swe_no_delete BEFORE DELETE ON stripe_webhook_event
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER swe_no_truncate BEFORE TRUNCATE ON stripe_webhook_event
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER billing_export_log_no_update BEFORE UPDATE ON billing_export_log
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER billing_export_log_no_delete BEFORE DELETE ON billing_export_log
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER billing_export_log_no_truncate BEFORE TRUNCATE ON billing_export_log
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();

REVOKE DELETE, TRUNCATE ON stripe_checkout_session FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON stripe_webhook_event FROM cabinet_app;
REVOKE DELETE, TRUNCATE ON billing_alert FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON billing_export_log FROM cabinet_app;
