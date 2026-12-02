package com.cabinet.common.exception;

/**
 * Stable, machine-readable error codes returned in the {@code code} field of every problem+json response.
 * The frontend switches on these values; never rename one without coordinating with Member 2.
 * Documented in docs/api-conventions.md.
 */
public enum ErrorCode {
    // Generic
    BAD_REQUEST,
    VALIDATION_FAILED,
    MALFORMED_REQUEST,
    UNAUTHENTICATED,
    ACCESS_DENIED,
    NOT_FOUND,
    METHOD_NOT_ALLOWED,
    UNSUPPORTED_MEDIA_TYPE,
    NOT_ACCEPTABLE,
    CONFLICT,
    INTERNAL_ERROR,

    // Phase 1: authentication and users
    INVALID_CREDENTIALS,
    EMAIL_NOT_VERIFIED,
    ACCOUNT_DISABLED,
    PASSWORD_CHANGE_REQUIRED,
    INVALID_TOKEN,
    INVALID_CURRENT_PASSWORD,
    PHONE_VERIFICATION_FAILED,
    PHONE_VERIFICATION_UNAVAILABLE,
    PHONE_ALREADY_VERIFIED,
    EMAIL_ALREADY_EXISTS,
    ROLE_CHANGE_NOT_ALLOWED,
    CANNOT_MODIFY_SELF,

    // Phase 2: patients and doctors
    DUPLICATE_PATIENT,
    PATIENT_PROFILE_PENDING,
    PATIENT_ALREADY_LINKED,
    PATIENT_BIRTH_DATE_MISSING,
    ASSIGNMENT_EXISTS,
    NOT_A_DOCTOR,

    // Phase 3: appointments and scheduling
    SLOT_CONFLICT,
    PATIENT_OVERLAP,
    INVALID_STATUS_TRANSITION,
    SLOT_UNAVAILABLE,
    UNAVAILABILITY_CONFLICT,
    /** A patient's own cancellation less than 24 hours before the start (rule of 23 nov. 2026). */
    CANCELLATION_TOO_LATE,

    // Phase 4: medical records
    CONSULTATION_FINALIZED,
    NOT_AUTHOR,
    DOCUMENT_TYPE_NOT_ALLOWED,
    DOCUMENT_TOO_LARGE,
    MEDICAL_RECORD_READ_ONLY,
    /** Stored document failed decryption or its SHA-256 check (or its file is missing); nothing is returned. */
    DOCUMENT_INTEGRITY_FAILED,
    /** Manual resend refused: the notification is not FAILED, or its reminder is no longer relevant (Phase 5). */
    NOTIFICATION_NOT_RESENDABLE,

    // Phase 6: billing and payments
    /** 503: APP_BILLING_CURRENCY is not set. */
    BILLING_NOT_CONFIGURED,
    /** 503: Stripe is not configured or did not answer while it was needed. */
    PAYMENT_PROVIDER_UNAVAILABLE,
    INVOICE_NOT_EDITABLE,
    INVOICE_ALREADY_EXISTS,
    INVALID_INVOICE_STATUS,
    APPOINTMENT_NOT_BILLABLE,
    AMOUNT_EXCEEDS_BALANCE,
    /** Online payment refused for this balance (reason: BELOW_MINIMUM, NOT_CENT_EXACT, PAYMENT_UNDER_REVIEW). */
    ONLINE_PAYMENT_NOT_AVAILABLE,
    /** An online payment attempt is not yet provably closed; carries a Retry-After header when a time can be given. */
    ONLINE_PAYMENT_IN_PROGRESS,
    /** An unresolved payment alert blocks the invoice until an admin resolves it. */
    PAYMENT_ALERT_UNRESOLVED,
    INVOICE_HAS_PAYMENTS,
    PAYMENT_NOT_CORRECTABLE,
    ALERT_ALREADY_RESOLVED,
    INVALID_AMOUNT,
    CARD_NUMBER_NOT_ALLOWED,

    // OBS-30: practice stamp
    /** The uploaded stamp is not a readable PNG/JPEG within the allowed dimensions (field "reason" says why). */
    STAMP_FILE_INVALID,
    /** The uploaded stamp (or its re-encoded PNG) is above 512 KB. */
    STAMP_FILE_TOO_LARGE,
    /** No active practice stamp. */
    STAMP_NOT_SET,

    // Optional AI assistant (G-33): help on how to use the application, aggregated statistics
    /** The assistant is switched off on this server (app.assistant.enabled=false). */
    ASSISTANT_DISABLED,
    /** The local model server (Ollama) cannot be reached or answered with an error. */
    ASSISTANT_UNAVAILABLE,
}
