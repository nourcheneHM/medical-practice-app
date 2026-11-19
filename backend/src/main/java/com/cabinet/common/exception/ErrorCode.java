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

    // Phase 4: medical records
    CONSULTATION_FINALIZED,
    NOT_AUTHOR,
    DOCUMENT_TYPE_NOT_ALLOWED,
    DOCUMENT_TOO_LARGE,
    MEDICAL_RECORD_READ_ONLY,
    /** Stored document failed decryption or its SHA-256 check (or its file is missing); nothing is returned. */
    DOCUMENT_INTEGRITY_FAILED,
    /** Manual resend refused: the notification is not FAILED, or its reminder is no longer relevant (Phase 5). */
    NOTIFICATION_NOT_RESENDABLE
}
