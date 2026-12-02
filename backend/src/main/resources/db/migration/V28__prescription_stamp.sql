-- Printable prescriptions (approved 2 Dec. 2026): the practice stamp printed on a prescription PDF is the version
-- active when the prescription was issued, frozen like the stamp of an issued invoice (OBS-30 D1). Prescriptions
-- issued before this migration keep stamp_id NULL and are printed without a stamp (as OBS-30 D2 for invoices).

ALTER TABLE prescription ADD COLUMN stamp_id UUID REFERENCES practice_stamp (id);

-- A prescription is never edited (only cancelled): its stamp is set at insert and can never change afterwards.
CREATE FUNCTION prescription_stamp_guard() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF NEW.stamp_id IS DISTINCT FROM OLD.stamp_id THEN
        RAISE EXCEPTION 'the stamp of a prescription cannot be changed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'prescription_stamp_locked';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER prescription_stamp_guard BEFORE UPDATE ON prescription
    FOR EACH ROW EXECUTE FUNCTION prescription_stamp_guard();
