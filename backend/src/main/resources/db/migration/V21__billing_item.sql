-- Phase 6: price list and the extension of the practice settings (approved plan §5, §13, §14).
-- Amounts are TND in millimes (BIGINT, 3 decimals). Items are deactivated, never deleted.

CREATE TABLE billing_item (
    id          UUID          PRIMARY KEY,
    label       VARCHAR(100)  NOT NULL,
    unit_price  BIGINT        NOT NULL,
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ   NOT NULL,
    created_by  UUID          NOT NULL REFERENCES users (id),
    updated_at  TIMESTAMPTZ   NOT NULL,
    updated_by  UUID          NOT NULL REFERENCES users (id),
    version     BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT billing_item_label_check CHECK (char_length(btrim(label)) BETWEEN 1 AND 100),
    CONSTRAINT billing_item_price_check CHECK (unit_price > 0 AND unit_price <= 999999999)
);

CREATE INDEX billing_item_label_idx ON billing_item (lower(label));

REVOKE DELETE, TRUNCATE ON billing_item FROM cabinet_app;

-- Extension of the Phase 1 practice settings (explicit scope change, plan §13): tax identifier and invoice footer,
-- printed on invoices as entered, empty by default, admin-only like every setting.
ALTER TABLE system_setting DROP CONSTRAINT system_setting_key_check;
ALTER TABLE system_setting ADD CONSTRAINT system_setting_key_check CHECK (key IN (
    'practice_name', 'practice_address', 'practice_phone', 'practice_tax_id', 'invoice_footer'));

INSERT INTO system_setting (key, value) VALUES
    ('practice_tax_id', NULL),
    ('invoice_footer', NULL);
