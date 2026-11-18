package com.cabinet.auth.domain;

/**
 * Type of an e-mailed link. Staff password setup reuses {@link #PASSWORD_RESET} with a 24-hour lifetime
 * (the token stores its own expiry); only the e-mail text differs.
 */
public enum TokenType {
    EMAIL_VERIFY,
    PASSWORD_RESET
}
