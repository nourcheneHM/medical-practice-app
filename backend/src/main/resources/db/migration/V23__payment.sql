-- Phase 6: payments and admin corrections (approved plan §7, §8, §14). Append-only: a mistaken desk payment is
-- neutralised by a correction row, never changed or deleted. Online payments carry the USD amount actually charged
-- by Stripe next to the TND amount credited (nominal 1:1, plan §3).

CREATE TABLE payment (
    id                        UUID          PRIMARY KEY,
    invoice_id                UUID          NOT NULL REFERENCES invoice (id),
    method                    VARCHAR(20)   NOT NULL,
    amount                    BIGINT        NOT NULL,
    currency                  VARCHAR(3)    NOT NULL,
    paid_at                   TIMESTAMPTZ   NOT NULL,
    reference                 VARCHAR(100),
    balance_after             BIGINT        NOT NULL,
    recorded_by               UUID          REFERENCES users (id),
    client_request_id         UUID,
    provider_amount           BIGINT,
    provider_currency         VARCHAR(3),
    conversion_rule           VARCHAR(20),
    stripe_session_id         VARCHAR(255),
    stripe_payment_intent_id  VARCHAR(255),
    checkout_attempt_id       UUID,
    created_at                TIMESTAMPTZ   NOT NULL,
    CONSTRAINT payment_method_check CHECK (method IN ('CASH', 'CHEQUE', 'CARD_TERMINAL', 'BANK_TRANSFER',
                                                      'STRIPE_CHECKOUT')),
    CONSTRAINT payment_amount_check CHECK (amount > 0),
    CONSTRAINT payment_currency_check CHECK (currency = 'TND'),
    CONSTRAINT payment_balance_check CHECK (balance_after >= 0),
    CONSTRAINT payment_desk_check CHECK (method = 'STRIPE_CHECKOUT' OR (
        provider_amount IS NULL AND provider_currency IS NULL AND conversion_rule IS NULL
        AND stripe_session_id IS NULL AND stripe_payment_intent_id IS NULL AND checkout_attempt_id IS NULL
        AND recorded_by IS NOT NULL AND client_request_id IS NOT NULL)),
    CONSTRAINT payment_stripe_check CHECK (method <> 'STRIPE_CHECKOUT' OR (
        provider_amount IS NOT NULL AND provider_currency = 'USD' AND conversion_rule = 'NOMINAL_1_TO_1'
        AND provider_amount * 10 = amount
        AND stripe_session_id IS NOT NULL AND stripe_payment_intent_id IS NOT NULL
        AND checkout_attempt_id IS NOT NULL AND reference IS NULL AND client_request_id IS NULL)),
    CONSTRAINT payment_request_uq UNIQUE (invoice_id, client_request_id),
    CONSTRAINT payment_stripe_session_uq UNIQUE (stripe_session_id),
    CONSTRAINT payment_stripe_intent_uq UNIQUE (stripe_payment_intent_id)
);

CREATE INDEX payment_invoice_idx ON payment (invoice_id, paid_at);
CREATE INDEX payment_paid_at_idx ON payment (paid_at);

CREATE TABLE payment_correction (
    id            UUID          PRIMARY KEY,
    payment_id    UUID          NOT NULL REFERENCES payment (id),
    invoice_id    UUID          NOT NULL REFERENCES invoice (id),
    reason        VARCHAR(500)  NOT NULL,
    corrected_by  UUID          NOT NULL REFERENCES users (id),
    corrected_at  TIMESTAMPTZ   NOT NULL,
    CONSTRAINT payment_correction_payment_uq UNIQUE (payment_id),
    CONSTRAINT payment_correction_reason_check CHECK (char_length(btrim(reason)) BETWEEN 1 AND 500)
);

CREATE INDEX payment_correction_invoice_idx ON payment_correction (invoice_id);

-- Only desk payments can be corrected (Stripe payments reflect money actually charged), and only on their invoice.
CREATE FUNCTION payment_correction_desk_only() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    p_method   VARCHAR(20);
    p_invoice  UUID;
BEGIN
    SELECT method, invoice_id INTO p_method, p_invoice FROM payment WHERE id = NEW.payment_id;
    IF p_method IS NULL OR p_method = 'STRIPE_CHECKOUT' OR p_invoice <> NEW.invoice_id THEN
        RAISE EXCEPTION 'only desk payments of the same invoice can be corrected'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payment_correction_desk_only';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER payment_correction_desk_only BEFORE INSERT ON payment_correction
    FOR EACH ROW EXECUTE FUNCTION payment_correction_desk_only();

CREATE TRIGGER payment_no_update BEFORE UPDATE ON payment FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER payment_no_delete BEFORE DELETE ON payment FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER payment_no_truncate BEFORE TRUNCATE ON payment
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER payment_correction_no_update BEFORE UPDATE ON payment_correction
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER payment_correction_no_delete BEFORE DELETE ON payment_correction
    FOR EACH ROW EXECUTE FUNCTION billing_append_only();
CREATE TRIGGER payment_correction_no_truncate BEFORE TRUNCATE ON payment_correction
    FOR EACH STATEMENT EXECUTE FUNCTION billing_append_only();

REVOKE UPDATE, DELETE, TRUNCATE ON payment FROM cabinet_app;
REVOKE UPDATE, DELETE, TRUNCATE ON payment_correction FROM cabinet_app;
