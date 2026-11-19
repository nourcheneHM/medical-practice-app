-- Phase 5: notification outbox for appointment e-mails to patients. A row is inserted in the same transaction as the
-- appointment change and delivered later by the dispatcher (3 attempts at most). No e-mail address and no e-mail body
-- are stored: the address is read from the patient profile at each attempt. Rows are the delivery history: never deleted.

CREATE TABLE notification (
    id                    UUID         PRIMARY KEY,
    type                  VARCHAR(30)  NOT NULL,
    appointment_id        UUID         NOT NULL REFERENCES appointment (id),
    patient_id            UUID         NOT NULL REFERENCES patient (id),
    status                VARCHAR(10)  NOT NULL,
    scheduled_for         TIMESTAMPTZ  NOT NULL,
    next_attempt_at       TIMESTAMPTZ  NOT NULL,
    attempts              SMALLINT     NOT NULL DEFAULT 0,
    locked_until          TIMESTAMPTZ,
    last_error            VARCHAR(100),
    skip_reason           VARCHAR(30),
    previous_doctor_id    UUID         REFERENCES users (id),
    previous_start_at     TIMESTAMPTZ,
    appointment_start_at  TIMESTAMPTZ  NOT NULL,
    resend_of             UUID         REFERENCES notification (id),
    requested_by          UUID         REFERENCES users (id),
    created_at            TIMESTAMPTZ  NOT NULL,
    sent_at               TIMESTAMPTZ,
    updated_at            TIMESTAMPTZ  NOT NULL,
    CONSTRAINT notification_type_check CHECK (type IN ('APPOINTMENT_BOOKED', 'APPOINTMENT_CANCELLED',
                                                      'APPOINTMENT_RESCHEDULED', 'APPOINTMENT_REMINDER')),
    CONSTRAINT notification_status_check CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'SKIPPED',
                                                          'CANCELLED')),
    CONSTRAINT notification_attempts_check CHECK (attempts BETWEEN 0 AND 3),
    CONSTRAINT notification_skip_reason_check CHECK (
        (status = 'SKIPPED') = (skip_reason IS NOT NULL)
        AND (skip_reason IS NULL OR skip_reason IN ('NO_RECIPIENT', 'APPOINTMENT_CHANGED', 'TOO_LATE'))),
    CONSTRAINT notification_sent_check CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    CONSTRAINT notification_lease_check CHECK (status <> 'SENDING' OR locked_until IS NOT NULL),
    CONSTRAINT notification_resend_check CHECK ((resend_of IS NULL) = (requested_by IS NULL)),
    CONSTRAINT notification_reschedule_check CHECK (
        type = 'APPOINTMENT_RESCHEDULED' OR (previous_doctor_id IS NULL AND previous_start_at IS NULL))
);

CREATE INDEX notification_due_idx ON notification (status, next_attempt_at);
CREATE INDEX notification_appointment_idx ON notification (appointment_id, created_at);
CREATE INDEX notification_created_idx ON notification (created_at DESC);
-- one active reminder per appointment
CREATE UNIQUE INDEX notification_one_active_reminder ON notification (appointment_id)
    WHERE type = 'APPOINTMENT_REMINDER' AND status IN ('PENDING', 'SENDING');
-- at most one manual resend per failed notification (double clicks, repeated requests)
CREATE UNIQUE INDEX notification_one_resend ON notification (resend_of) WHERE resend_of IS NOT NULL;

REVOKE DELETE, TRUNCATE ON notification FROM cabinet_app;

-- Reminders for the confirmed appointments booked before Phase 5 and starting more than 24 hours from now.
INSERT INTO notification (id, type, appointment_id, patient_id, status, scheduled_for, next_attempt_at,
                          appointment_start_at, created_at, updated_at)
SELECT gen_random_uuid(), 'APPOINTMENT_REMINDER', a.id, a.patient_id, 'PENDING',
       a.start_at - INTERVAL '24 hours', a.start_at - INTERVAL '24 hours', a.start_at, now(), now()
  FROM appointment a
 WHERE a.status = 'CONFIRME'
   AND a.start_at > now() + INTERVAL '24 hours';
