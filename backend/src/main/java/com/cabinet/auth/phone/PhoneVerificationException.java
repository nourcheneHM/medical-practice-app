package com.cabinet.auth.phone;

/** Failures of the phone-verification provider. */
public abstract class PhoneVerificationException extends RuntimeException {

    protected PhoneVerificationException(String message, Throwable cause) {
        super(message, cause);
    }

    /** Firebase credentials are not configured: 503 PHONE_VERIFICATION_UNAVAILABLE. */
    public static class Unavailable extends PhoneVerificationException {
        public Unavailable() {
            super("Phone verification is not configured", null);
        }
    }

    /** The ID token is invalid, expired, or not from our Firebase project: 400 PHONE_VERIFICATION_FAILED. */
    public static class Failed extends PhoneVerificationException {
        public Failed(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
