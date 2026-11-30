package com.cabinet.billing.service;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.billing.config.BillingProperties;
import com.cabinet.billing.domain.BillingEnums.AlertType;
import com.cabinet.billing.domain.BillingEnums.AttemptStatus;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.WebhookOutcome;
import com.cabinet.billing.domain.BillingRows.AttemptRow;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.settings.stamp.PracticeStampService;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Verified Stripe webhooks (approved plan §9.7). The signature is checked with the official SDK (default 5-minute
 * tolerance); the event is then processed in <b>one</b> transaction: idempotency on the Stripe event id, the attempt
 * found by session id or metadata, invoice then attempt locked (plan §17), and the payment credited only when every
 * check passes. Anything doubtful is never credited and raises an alert instead. Never logs bodies or secrets.
 */
@Service
public class StripeWebhookService {

    private static final Logger log = LoggerFactory.getLogger(StripeWebhookService.class);
    public static final long SIGNATURE_TOLERANCE_SECONDS = 300;
    /** An event for an unknown session is redelivered (500) until it is this old, then recorded and flagged. */
    static final Duration UNKNOWN_SESSION_RETRY = Duration.ofHours(1);
    static final String COMPLETED = "checkout.session.completed";
    static final String EXPIRED = "checkout.session.expired";

    @Autowired
    private BillingProperties props;
    @Autowired
    private BillingStore store;
    @Autowired
    private AuditService audit;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private Clock clock;
    @Autowired
    private PracticeStampService stamps;

    /** Signals Stripe to deliver the event again (HTTP 500, nothing stored). */
    public static class RedeliverException extends RuntimeException {
        RedeliverException(String message) {
            super(message);
        }
    }

    record Event(String id, String type, boolean livemode, Instant created, JsonNode session) {
    }

    public WebhookOutcome handle(byte[] body, String signatureHeader) {
        String secret = props.stripe().webhookSecret();
        if (secret == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE,
                    "Stripe webhooks are not configured.");
        }
        String payload = new String(body, StandardCharsets.UTF_8);
        try {
            Webhook.Signature.verifyHeader(payload, signatureHeader, secret, SIGNATURE_TOLERANCE_SECONDS);
        } catch (SignatureVerificationException | RuntimeException e) {
            log.warn("Stripe webhook refused: invalid or missing signature");
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Invalid signature.");
        }
        Event event = parse(payload);
        WebhookOutcome outcome = tx.execute(status -> process(event));
        log.info("Stripe webhook {} ({}): {}", event.id(), event.type(), outcome);
        return outcome;
    }

    private Event parse(String payload) {
        try {
            JsonNode root = json.readTree(payload);
            String id = root.path("id").asString(null);
            String type = root.path("type").asString(null);
            if (id == null || type == null || !root.path("created").isNumber()) {
                throw new IllegalArgumentException("missing fields");
            }
            return new Event(id, type, root.path("livemode").asBoolean(false),
                    Instant.ofEpochSecond(root.path("created").asLong()), root.path("data").path("object"));
        } catch (RuntimeException e) {
            log.warn("Stripe webhook refused: unreadable event");
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.BAD_REQUEST, "Unreadable event.");
        }
    }

    /** Null when the event was already processed (repeated or concurrent delivery). */
    private WebhookOutcome process(Event e) {
        Instant now = clock.instant();
        // 1. idempotency: concurrent deliveries of the same event wait here; the row is written with its final outcome
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtext('stripe_webhook_event'), hashtext(?))", e.id());
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM stripe_webhook_event WHERE id = ?)",
                Boolean.class, e.id()))) {
            return null;
        }
        // 2. live mode is never accepted
        if (e.livemode()) {
            store.raiseAlert(AlertType.REJECTED_LIVE_MODE, null, null, e.id(), now);
            return record(e, WebhookOutcome.REJECTED_LIVE_MODE, null, null, now);
        }
        // 3. other types
        if (!COMPLETED.equals(e.type()) && !EXPIRED.equals(e.type())) {
            return record(e, WebhookOutcome.IGNORED, null, null, now);
        }
        // 4. find the attempt: by Stripe session id, else by the local id in the signed metadata
        JsonNode s = e.session();
        String sessionId = text(s, "id");
        String localId = text(s.path("metadata"), "local_session_id");
        Optional<AttemptRow> found = sessionId == null ? Optional.empty() : store.findAttemptBySession(sessionId);
        if (found.isEmpty()) {
            found = parseUuid(localId).flatMap(store::findAttempt);
        }
        if (found.isEmpty()) {
            if (e.created().isBefore(now.minus(UNKNOWN_SESSION_RETRY))) {
                store.raiseAlert(AlertType.UNKNOWN_SESSION, null, null, e.id(), now);
                return record(e, WebhookOutcome.UNKNOWN_SESSION, null, null, now);
            }
            throw new RedeliverException("Unknown checkout session; redelivery requested");
        }
        InvoiceRow invoice = store.lockInvoice(found.get().invoiceId());
        AttemptRow a = store.lockAttempt(found.get().id());
        if (sessionId == null || !a.id().toString().equals(localId)
                || (a.stripeSessionId() != null && !a.stripeSessionId().equals(sessionId))) {
            store.raiseAlert(AlertType.REJECTED_INVALID, invoice.id(), a.id(), e.id(), now);
            return record(e, WebhookOutcome.REJECTED_INVALID, a.id(), invoice.id(), now);
        }
        String invoiceId = invoice.id().toString();
        boolean invoiceMatches = invoiceId.equals(text(s.path("metadata"), "invoice_id"))
                && invoiceId.equals(text(s, "client_reference_id"));
        if (a.stripeSessionId() == null && invoiceMatches) {
            jdbc.update("UPDATE stripe_checkout_session SET stripe_session_id = ?, updated_at = ? WHERE id = ?",
                    sessionId, Timestamp.from(now), a.id());
        }
        // 5. expired
        if (EXPIRED.equals(e.type())) {
            if (!a.status().isFinal()) {
                jdbc.update("""
                        UPDATE stripe_checkout_session SET status = 'EXPIRED', closed_by = 'WEBHOOK',
                               stripe_session_id = COALESCE(stripe_session_id, ?), updated_at = ? WHERE id = ?
                        """, sessionId, Timestamp.from(now), a.id());
                store.event(invoice.id(), InvoiceEventType.CHECKOUT_CLOSED, null, a.id(), now);
            }
            return record(e, WebhookOutcome.PROCESSED, a.id(), invoice.id(), now);
        }
        // 6. completed: credit only when every check passes
        if (a.credited()) {
            return record(e, WebhookOutcome.PROCESSED, a.id(), invoice.id(), now);
        }
        AlertType mismatch = mismatch(s, a, invoiceMatches);
        markCompleted(a, sessionId, false, now);
        if (mismatch != null) {
            store.raiseAlert(mismatch, invoice.id(), a.id(), e.id(), now);
            return record(e, WebhookOutcome.NOT_CREDITED_MISMATCH, a.id(), invoice.id(), now);
        }
        if (invoice.status() != InvoiceStatus.ISSUED || invoice.balance() != a.expectedAmount()) {
            store.raiseAlert(AlertType.LATE_PAYMENT, invoice.id(), a.id(), e.id(), now);
            return record(e, WebhookOutcome.NOT_CREDITED_LATE, a.id(), invoice.id(), now);
        }
        credit(invoice, a, sessionId, text(s, "payment_intent"), s.path("amount_total").asLong(), e.created(), now);
        return record(e, WebhookOutcome.CREDITED, a.id(), invoice.id(), now);
    }

    /** Why the completed session must not be credited, or null when everything matches (plan §9.7 step 6). */
    private static AlertType mismatch(JsonNode s, AttemptRow a, boolean invoiceMatches) {
        if (!invoiceMatches) {
            return AlertType.INVOICE_MISMATCH;
        }
        if (!"usd".equals(text(s, "currency"))) {
            return AlertType.CURRENCY_MISMATCH;
        }
        if (!s.path("amount_total").isIntegralNumber() || s.path("amount_total").asLong() != a.expectedProviderAmount()
                || a.expectedProviderAmount() * 10 != a.expectedAmount()) {
            return AlertType.AMOUNT_MISMATCH;
        }
        if (!"paid".equals(text(s, "payment_status")) || text(s, "payment_intent") == null) {
            return AlertType.REJECTED_INVALID;
        }
        return null;
    }

    private void markCompleted(AttemptRow a, String sessionId, boolean credited, Instant now) {
        jdbc.update("""
                UPDATE stripe_checkout_session SET status = 'COMPLETED', closed_by = 'WEBHOOK', credited = ?,
                       stripe_session_id = COALESCE(stripe_session_id, ?), updated_at = ? WHERE id = ?
                """, credited, sessionId, Timestamp.from(now), a.id());
        if (!a.status().isFinal()) {
            store.event(a.invoiceId(), InvoiceEventType.CHECKOUT_CLOSED, null, a.id(), now);
        }
    }

    private void credit(InvoiceRow invoice, AttemptRow a, String sessionId, String paymentIntentId, long cents,
                        Instant paidAt, Instant now) {
        UUID paymentId = UUID.randomUUID();
        long amount = a.expectedAmount();
        long paidTotal = invoice.paidTotal() + amount;
        long balanceAfter = invoice.total() - paidTotal;
        // OBS-30: the receipt prints the stamp active when the payment is credited (payment is append-only)
        jdbc.update("""
                INSERT INTO payment (id, invoice_id, method, amount, currency, paid_at, balance_after, provider_amount,
                                     provider_currency, conversion_rule, stripe_session_id, stripe_payment_intent_id,
                                     checkout_attempt_id, created_at, stamp_id)
                VALUES (?, ?, 'STRIPE_CHECKOUT', ?, 'TND', ?, ?, ?, 'USD', ?, ?, ?, ?, ?, ?)
                """, paymentId, invoice.id(), amount, Timestamp.from(paidAt), balanceAfter, cents,
                Money.NOMINAL_1_TO_1, sessionId, paymentIntentId, a.id(), Timestamp.from(now),
                stamps.activeId().orElse(null));
        jdbc.update("""
                UPDATE invoice SET paid_total = ?, status = ?, updated_at = ?, version = version + 1 WHERE id = ?
                """, paidTotal, balanceAfter == 0 ? InvoiceStatus.PAID.name() : InvoiceStatus.ISSUED.name(),
                Timestamp.from(now), invoice.id());
        jdbc.update("UPDATE stripe_checkout_session SET credited = TRUE WHERE id = ? AND status = ?", a.id(),
                AttemptStatus.COMPLETED.name());
        store.event(invoice.id(), InvoiceEventType.PAYMENT_RECORDED, null, paymentId, now);
        if (balanceAfter == 0) {
            store.event(invoice.id(), InvoiceEventType.PAID, null, paymentId, now);
        }
    }

    private WebhookOutcome record(Event e, WebhookOutcome outcome, UUID attemptId, UUID invoiceId, Instant now) {
        jdbc.update("""
                INSERT INTO stripe_webhook_event (id, type, livemode, stripe_created_at, received_at, outcome,
                                                  attempt_id, invoice_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, e.id(), truncate(e.type(), 100), e.livemode(), Timestamp.from(e.created()), Timestamp.from(now),
                outcome.name(), attemptId, invoiceId);
        audit.record(AuditAction.WEBHOOK, "STRIPE_EVENT", attemptId);
        return outcome;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static Optional<UUID> parseUuid(String value) {
        try {
            return value == null ? Optional.empty() : Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
