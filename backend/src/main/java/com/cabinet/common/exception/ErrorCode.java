package com.cabinet.common.exception;

/**
 * Stable, machine-readable error codes returned in the {@code code} field of every problem+json response.
 * The frontend switches on these values; never rename one without coordinating with Member 2.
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
    // Business codes reserved for later phases
    ACCOUNT_LOCKED,
    SLOT_CONFLICT,
    PATIENT_OVERLAP,
    INVALID_STATUS_TRANSITION,
    DUPLICATE_PATIENT,
    PATIENT_PROFILE_PENDING
}
