package com.cabinet.billing.stripe;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The four Checkout Session calls the application makes (approved plan §9.10): create (with an idempotency key),
 * expire, retrieve and list. Every call either returns Stripe's answer or throws {@link PaymentProviderException}
 * classifying what is known about the outcome. Responses carry Stripe's own time (HTTP {@code Date} header), the only
 * clock used to close an attempt because of expiry (plan §9.2). Implemented by {@link StripeSdkGateway}; tests replace
 * it with a double that models Stripe's documented rules.
 */
public interface StripeGateway {

    /** True when a secret key is configured (otherwise every call throws {@code NOT_CONFIGURED}). */
    boolean configured();

    CheckoutSession create(CreateRequest request);

    CheckoutSession expire(String sessionId);

    CheckoutSession retrieve(String sessionId);

    /** One page of sessions created in {@code [createdGte, createdLte]}, newest first, after {@code startingAfter}. */
    SessionPage list(Instant createdGte, Instant createdLte, String startingAfter);

    /**
     * Parameters of {@code checkout.sessions.create}. Built entirely from the attempt row and fixed configuration, so a
     * resend is always identical to the first send (same key, same parameters, same absolute {@code expiresAt}).
     */
    record CreateRequest(String idempotencyKey, long amountCents, String productName, String clientReferenceId,
                         Map<String, String> metadata, Instant expiresAt, String successUrl, String cancelUrl) {
    }

    /**
     * What the application reads from a Checkout Session.
     *
     * @param status        {@code open}, {@code complete} or {@code expired}
     * @param stripeTime    Stripe's time from the response {@code Date} header, or null when missing or unusable
     */
    record CheckoutSession(String id, String status, String paymentStatus, Long amountTotal, String currency,
                           Instant expiresAt, Instant created, String url, String clientReferenceId,
                           Map<String, String> metadata, String paymentIntentId, Instant stripeTime) {

        public String metadata(String key) {
            return metadata == null ? null : metadata.get(key);
        }
    }

    /** @param stripeTime Stripe's time from this page's {@code Date} header, or null when missing or unusable */
    record SessionPage(List<CheckoutSession> sessions, boolean hasMore, Instant stripeTime) {
    }
}
