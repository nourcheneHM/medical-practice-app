package com.cabinet.audit;

/** What was done to audited data (medical data, and changes that grant access to it). */
public enum AuditAction {
    READ,
    CREATE,
    UPDATE,
    DELETE,
    DOWNLOAD,
    /** A doctor-patient assignment was created (grants the doctor access to the patient's file). */
    ASSIGN,
    /** A doctor-patient assignment was revoked. */
    REVOKE,
    /** A patient account was linked to a patient profile by an admin (grants the account access to the file). */
    LINK,
    /**
     * A download was attempted but the stored document failed its integrity check (Phase 4). Recorded in its own
     * transaction, because the request itself fails and rolls back.
     */
    INTEGRITY_FAILURE,

    // Phase 6: billing (audit rows with patient_id NULL: billing is not medical access)
    ISSUE,
    CANCEL,
    RECORD_PAYMENT,
    CORRECT_PAYMENT,
    RESOLVE_ALERT,
    EXPORT,
    /** Outcome of a verified Stripe webhook event (system actor). */
    WEBHOOK
}
