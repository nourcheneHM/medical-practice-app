-- Phase 5: the doctor named in the e-mail is recorded with the notification (next to appointment_start_at), so a
-- manual resend can check the appointment still has the same doctor and time as the e-mail, and the e-mail content
-- matches what was checked. Existing rows take the appointment's current doctor.

ALTER TABLE notification ADD COLUMN appointment_doctor_id UUID REFERENCES users (id);

UPDATE notification n SET appointment_doctor_id = a.doctor_id FROM appointment a WHERE a.id = n.appointment_id;

ALTER TABLE notification ALTER COLUMN appointment_doctor_id SET NOT NULL;
