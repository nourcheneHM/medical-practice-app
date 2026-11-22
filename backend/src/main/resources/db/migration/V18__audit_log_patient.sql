-- Phase 4: the patient concerned by each audited access, so access can be queried per patient (admin view and the
-- patient's "who accessed my record"). Existing rows keep NULL. ADD COLUMN does not fire the append-only row triggers.
ALTER TABLE audit_log ADD COLUMN patient_id UUID;
CREATE INDEX audit_log_patient_idx ON audit_log (patient_id, occurred_at DESC);
