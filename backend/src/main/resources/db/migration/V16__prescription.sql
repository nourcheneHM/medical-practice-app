-- Phase 4: prescriptions (encrypted item list). Never edited: a wrong prescription is cancelled (kept) and reissued.
CREATE TABLE prescription (
    id               UUID         PRIMARY KEY,
    consultation_id  UUID         NOT NULL REFERENCES consultation (id),
    patient_id       UUID         NOT NULL REFERENCES patient (id),
    doctor_id        UUID         NOT NULL REFERENCES doctor (user_id),
    issued_at        TIMESTAMPTZ  NOT NULL,
    content          TEXT         NOT NULL,
    status           VARCHAR(10)  NOT NULL,
    cancelled_by     UUID         REFERENCES users (id),
    cancelled_at     TIMESTAMPTZ,
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT prescription_status_check    CHECK (status IN ('ACTIVE', 'CANCELLED')),
    CONSTRAINT prescription_cancel_check    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL)
                                                   AND (cancelled_at IS NULL) = (cancelled_by IS NULL)),
    CONSTRAINT prescription_content_encrypted CHECK (content LIKE 'v2:%')
);
CREATE INDEX prescription_patient_idx ON prescription (patient_id, issued_at DESC);
CREATE INDEX prescription_consultation_idx ON prescription (consultation_id);

REVOKE DELETE, TRUNCATE ON prescription FROM cabinet_app;
