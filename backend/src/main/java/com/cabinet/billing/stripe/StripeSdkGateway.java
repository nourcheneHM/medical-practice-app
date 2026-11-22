package com.cabinet.billing.stripe;

import com.cabinet.billing.config.BillingProperties;
import com.cabinet.billing.stripe.PaymentProviderException.Kind;
import com.stripe.StripeClient;
import com.stripe.exception.ApiConnectionException;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.StripeException;
import com.stripe.model.StripeCollection;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.net.StripeResponse;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionListParams;
import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * {@link StripeGateway} on the official {@code stripe-java} SDK (pinned API version: {@code Stripe.API_VERSION} of the
 * SDK release, recorded in decisions.md). SDK network retries are disabled and each call waits at most 30 seconds: a
 * timeout is reported as {@code NO_RESPONSE} and is never treated as evidence of anything (plan §9.2). Only ids,
 * statuses and error types are logged.
 */
@Component
public class StripeSdkGateway implements StripeGateway {

    private static final Logger log = LoggerFactory.getLogger(StripeSdkGateway.class);
    static final int TIMEOUT_MILLIS = 30_000;
    static final long PAGE_SIZE = 100;

    @Autowired
    private BillingProperties props;

    private StripeClient client;

    @PostConstruct
    void init() {
        String key = props.stripe().secretKey();
        this.client = key == null ? null : new StripeClient.StripeClientBuilder()
                .setApiKey(key)
                .setMaxNetworkRetries(0)
                .setConnectTimeout(TIMEOUT_MILLIS)
                .setReadTimeout(TIMEOUT_MILLIS)
                .build();
    }

    @Override
    public boolean configured() {
        return client != null;
    }

    @Override
    public CheckoutSession create(CreateRequest r) {
        SessionCreateParams.Builder params = SessionCreateParams.builder()
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD)
                .addLineItem(SessionCreateParams.LineItem.builder()
                        .setQuantity(1L)
                        .setPriceData(SessionCreateParams.LineItem.PriceData.builder()
                                .setCurrency("usd")
                                .setUnitAmount(r.amountCents())
                                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                        .setName(r.productName())
                                        .build())
                                .build())
                        .build())
                .setClientReferenceId(r.clientReferenceId())
                .setExpiresAt(r.expiresAt().getEpochSecond())
                .setSuccessUrl(r.successUrl())
                .setCancelUrl(r.cancelUrl());
        r.metadata().forEach(params::putMetadata);
        RequestOptions options = RequestOptions.builder()
                .setIdempotencyKey(r.idempotencyKey())
                .setMaxNetworkRetries(0)
                .setConnectTimeout(TIMEOUT_MILLIS)
                .setReadTimeout(TIMEOUT_MILLIS)
                .build();
        return call("create", () -> map(requireClient().v1().checkout().sessions().create(params.build(), options)));
    }

    @Override
    public CheckoutSession expire(String sessionId) {
        return call("expire", () -> map(requireClient().v1().checkout().sessions().expire(sessionId, options())));
    }

    @Override
    public CheckoutSession retrieve(String sessionId) {
        return call("retrieve", () -> map(requireClient().v1().checkout().sessions().retrieve(sessionId, options())));
    }

    @Override
    public SessionPage list(Instant createdGte, Instant createdLte, String startingAfter) {
        SessionListParams.Builder params = SessionListParams.builder()
                .setLimit(PAGE_SIZE)
                .setCreated(SessionListParams.Created.builder()
                        .setGte(createdGte.getEpochSecond())
                        .setLte(createdLte.getEpochSecond())
                        .build());
        if (startingAfter != null) {
            params.setStartingAfter(startingAfter);
        }
        return call("list", () -> {
            StripeCollection<Session> page = requireClient().v1().checkout().sessions().list(params.build(), options());
            List<CheckoutSession> sessions = page.getData().stream().map(StripeSdkGateway::map).toList();
            return new SessionPage(sessions, Boolean.TRUE.equals(page.getHasMore()), date(page.getLastResponse()));
        });
    }

    private StripeClient requireClient() {
        if (client == null) {
            throw new PaymentProviderException(Kind.NOT_CONFIGURED, "Stripe is not configured");
        }
        return client;
    }

    private static RequestOptions options() {
        return RequestOptions.builder().setMaxNetworkRetries(0).setConnectTimeout(TIMEOUT_MILLIS)
                .setReadTimeout(TIMEOUT_MILLIS).build();
    }

    @FunctionalInterface
    private interface StripeCall<T> {
        T run() throws StripeException;
    }

    private static <T> T call(String operation, StripeCall<T> call) {
        try {
            return call.run();
        } catch (StripeException e) {
            Kind kind = classify(e);
            log.warn("Stripe {} failed: kind={}, status={}, code={}, requestId={}", operation, kind,
                    e.getStatusCode(), e.getCode(), e.getRequestId());
            throw new PaymentProviderException(kind, "Stripe " + operation + " failed (" + kind + ")");
        } catch (PaymentProviderException e) {
            throw e;
        } catch (RuntimeException e) {
            // e.g. an unreadable response: what happened at Stripe is unknown
            log.warn("Stripe {} failed: {}", operation, e.getClass().getSimpleName());
            throw new PaymentProviderException(Kind.NO_RESPONSE, "Stripe " + operation + " failed (NO_RESPONSE)");
        }
    }

    /** What an SDK error says about the outcome of the request (plan §9.4). */
    static Kind classify(StripeException e) {
        if (e instanceof ApiConnectionException) {
            return Kind.NO_RESPONSE;
        }
        if (e instanceof IdempotencyException) {
            return Kind.CONFLICT;
        }
        Integer status = e.getStatusCode();
        if (status == null) {
            return Kind.NO_RESPONSE;
        }
        if (status == 409) {
            return Kind.CONFLICT;
        }
        if (status == 429) {
            return Kind.RATE_LIMITED;
        }
        if (status >= 500) {
            return Kind.SERVER_ERROR;
        }
        return status >= 400 ? Kind.DEFINITE_REJECTION : Kind.NO_RESPONSE;
    }

    static CheckoutSession map(Session s) {
        Map<String, String> metadata = s.getMetadata() == null ? Map.of() : Map.copyOf(s.getMetadata());
        return new CheckoutSession(s.getId(), s.getStatus(), s.getPaymentStatus(), s.getAmountTotal(),
                s.getCurrency(), epoch(s.getExpiresAt()), epoch(s.getCreated()), s.getUrl(), s.getClientReferenceId(),
                metadata, s.getPaymentIntent(), date(s.getLastResponse()));
    }

    /** Stripe's time from the response {@code Date} header; null when missing or unparsable (never closes). */
    static Instant date(StripeResponse response) {
        if (response == null) {
            return null;
        }
        try {
            return response.date();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Instant epoch(Long seconds) {
        return seconds == null ? null : Instant.ofEpochSecond(seconds);
    }
}
