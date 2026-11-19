package com.cabinet.billing.stripe;

/**
 * A Stripe call did not return a session (plan §9.4). The kind says what is known about the outcome; the message never
 * contains keys, payloads or personal data.
 */
public class PaymentProviderException extends RuntimeException {

    public enum Kind {
        /** A 4xx answer (validation, authentication, permission...): <b>this request</b> created nothing. */
        DEFINITE_REJECTION,
        /** 409 / idempotency error: the same key is being processed (or was used differently); outcome unknown. */
        CONFLICT,
        /** 429: the request was not accepted now; outcome unknown. */
        RATE_LIMITED,
        /** 5xx: Stripe may have started executing; outcome unknown. */
        SERVER_ERROR,
        /** Timeout, connection reset, no or unreadable response: the request may still execute later. */
        NO_RESPONSE,
        /** No Stripe key configured: nothing was sent. */
        NOT_CONFIGURED
    }

    private final Kind kind;

    public PaymentProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    /** True when Stripe could not be reached or did not answer usefully (503 to the caller). */
    public boolean unreachable() {
        return kind == Kind.NO_RESPONSE || kind == Kind.SERVER_ERROR || kind == Kind.NOT_CONFIGURED;
    }
}
