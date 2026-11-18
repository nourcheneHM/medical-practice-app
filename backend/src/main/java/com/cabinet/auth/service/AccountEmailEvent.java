package com.cabinet.auth.service;

import java.util.UUID;

/**
 * Request to send an account e-mail once the current transaction has committed. Carries the raw link token in
 * memory only (it is never stored or logged).
 */
public record AccountEmailEvent(Kind kind, UUID userId, String to, String firstName, String rawToken) {

    public enum Kind {
        EMAIL_VERIFICATION,
        PASSWORD_RESET,
        STAFF_SETUP
    }

    /** Never print the token, even in debug output. */
    @Override
    public String toString() {
        return "AccountEmailEvent[kind=" + kind + ", userId=" + userId + "]";
    }
}
