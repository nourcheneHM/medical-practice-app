package com.cabinet.billing.service;

import com.cabinet.billing.domain.BillingEnums.AlertType;
import com.cabinet.billing.domain.BillingEnums.AttemptStatus;
import com.cabinet.billing.domain.BillingEnums.ClosedBy;
import com.cabinet.billing.domain.BillingEnums.InvoiceEventType;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.OnlinePaymentUnavailableReason;
import com.cabinet.billing.domain.BillingRows.AttemptRow;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.billing.stripe.PaymentProviderException;
import com.cabinet.billing.stripe.PaymentProviderException.Kind;
import com.cabinet.billing.stripe.StripeGateway;
import com.cabinet.billing.stripe.StripeGateway.CheckoutSession;
import com.cabinet.billing.stripe.StripeGateway.CreateRequest;
import com.cabinet.billing.stripe.StripeGateway.SessionPage;
import com.cabinet.common.config.AppProperties;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stripe Checkout attempts (approved plan §9.2-§9.6). No transaction is ever open during a Stripe call: every call sits
 * between two short transactions that lock the invoice, then the attempt (plan §17), and a result is applied only if
 * the attempt is still in the state the call was made for.
 *
 * <p>Safety rests on facts Stripe enforces, never on the HTTP timeout: every create request of an attempt carries the
 * same idempotency key and the same absolute {@code expires_at = T0 + 40 min}; Stripe rejects a session whose
 * {@code expires_at} is less than 30 minutes away (F1) and nobody can pay a session after its {@code expires_at} (F2).
 * An attempt becomes final only on Stripe's confirmation, when every send was answered with a definite rejection, or
 * when a <b>complete</b> list lookup does not find it once <b>Stripe's</b> clock (the {@code Date} header of the last
 * page) has passed {@code expires_at + GRACE}.
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    /** Fixed by the approved plan (§9.2); not configurable. */
    public static final Duration SEND_WINDOW = Duration.ofMinutes(5);
    public static final Duration EXPIRY = Duration.ofMinutes(40);
    public static final Duration GRACE = Duration.ofMinutes(10);
    public static final Duration REUSE_MIN = Duration.ofMinutes(10);
    /** Width added around the attempt's lifetime in the list lookup ({@code created} filter). */
    public static final Duration LIST_MARGIN = Duration.ofMinutes(15);
    static final long RETRY_CONFLICT_SECONDS = 5;
    static final long RETRY_INCOMPLETE_SECONDS = 60;
    static final long RETRY_COMPLETED_SECONDS = 30;
    static final int MAX_LIST_PAGES = 200;

    private final BillingStore store;
    private final StripeGateway stripe;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final AppProperties app;

    public CheckoutService(BillingStore store, StripeGateway stripe, JdbcTemplate jdbc, TransactionTemplate tx,
                           Clock clock, AppProperties app) {
        this.store = store;
        this.stripe = stripe;
        this.jdbc = jdbc;
        this.tx = tx;
        this.clock = clock;
        this.app = app;
    }

    // ---------------------------------------------------------------- errors given to callers

    /** 409 {@code ONLINE_PAYMENT_IN_PROGRESS}: an attempt is not yet provably closed. */
    static ApiException inProgress(long retryAfterSeconds) {
        return new ApiException(HttpStatus.CONFLICT, ErrorCode.ONLINE_PAYMENT_IN_PROGRESS,
                "An online payment for this invoice is being verified. Try again later.")
                .withHeader("Retry-After", String.valueOf(Math.max(1, retryAfterSeconds)));
    }

    static ApiException providerUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE,
                "The online payment provider is unavailable. Try again later.");
    }

    static ApiException alertUnresolved() {
        return ApiException.conflict(ErrorCode.PAYMENT_ALERT_UNRESOLVED,
                "A payment on this invoice is under review by the practice.");
    }

    private static ApiException fromProvider(PaymentProviderException e) {
        return e.unreachable() ? providerUnavailable() : inProgress(RETRY_CONFLICT_SECONDS);
    }

    // ---------------------------------------------------------------- availability (plan §3, §9.8)

    /** Why the invoice cannot be paid online now, or empty when it can. */
    public static Optional<OnlinePaymentUnavailableReason> unavailableReason(InvoiceRow invoice) {
        if (invoice.alertFlag()) {
            return Optional.of(OnlinePaymentUnavailableReason.PAYMENT_UNDER_REVIEW);
        }
        long balance = invoice.balance();
        if (balance < Money.STRIPE_MINIMUM_MILLIMES) {
            return Optional.of(OnlinePaymentUnavailableReason.BELOW_MINIMUM);
        }
        if (!Money.isCentExact(balance)) {
            return Optional.of(OnlinePaymentUnavailableReason.NOT_CENT_EXACT);
        }
        return Optional.empty();
    }

    private static void checkPayableOnline(InvoiceRow invoice) {
        if (invoice.status() != InvoiceStatus.ISSUED) {
            throw ApiException.conflict(ErrorCode.INVALID_INVOICE_STATUS, "This invoice has nothing left to pay.");
        }
        if (invoice.alertFlag()) {
            throw alertUnresolved();
        }
        unavailableReason(invoice).ifPresent(reason -> {
            throw ApiException.conflict(ErrorCode.ONLINE_PAYMENT_NOT_AVAILABLE,
                    "Online payment is not available for this amount; please pay at the practice.")
                    .with("reason", reason.name());
        });
    }

    // ---------------------------------------------------------------- patient: start or reuse (plan §9.4)

    /** Returns the URL of a payable Checkout Session for the invoice's balance (ownership checked by the caller). */
    public String startCheckout(UUID invoiceId, UUID patientUserId) {
        requireStripe();
        for (int round = 0; round < 4; round++) {
            InvoiceRow invoice = store.requireInvoice(invoiceId);
            checkPayableOnline(invoice);
            Optional<AttemptRow> active = store.nonFinalAttempt(invoiceId);
            if (active.isPresent()) {
                AttemptRow a = active.get();
                if (a.status() == AttemptStatus.OPEN && reusable(a, invoice)) {
                    return a.checkoutUrl();
                }
                if (a.status() == AttemptStatus.CREATING) {
                    advanceCreating(a);
                } else {
                    closeOpen(a);   // other amount, too close to expiry, or EXPIRING
                }
                continue;
            }
            AttemptRow created = createAttempt(invoiceId, patientUserId);
            if (created == null) {
                continue;   // another request created one meanwhile: reuse or resolve it
            }
            SendResult result = send(created);
            AttemptRow after = store.findAttempt(created.id()).orElseThrow();
            if (after.status() == AttemptStatus.OPEN && after.checkoutUrl() != null) {
                return after.checkoutUrl();
            }
            throw switch (result) {
                case CONFLICT, RATE_LIMITED -> inProgress(RETRY_CONFLICT_SECONDS);
                default -> providerUnavailable();
            };
        }
        throw inProgress(RETRY_CONFLICT_SECONDS);
    }

    private boolean reusable(AttemptRow a, InvoiceRow invoice) {
        return a.checkoutUrl() != null && a.expectedAmount() == invoice.balance()
                && a.expiresAt().isAfter(clock.instant().plus(REUSE_MIN));
    }

    /** Tx A: a new CREATING attempt, unless the invoice already has a non-final one (then null). */
    private AttemptRow createAttempt(UUID invoiceId, UUID actor) {
        return tx.execute(status -> {
            InvoiceRow invoice = store.lockInvoice(invoiceId);
            checkPayableOnline(invoice);
            if (store.nonFinalAttempt(invoiceId).isPresent()) {
                return null;
            }
            Instant t0 = clock.instant().truncatedTo(ChronoUnit.SECONDS);
            UUID id = UUID.randomUUID();
            long amount = invoice.balance();
            jdbc.update("""
                    INSERT INTO stripe_checkout_session (id, invoice_id, status, expected_amount,
                        expected_provider_amount, conversion_rule, created_at, send_deadline, expires_at,
                        stripe_idempotency_key, updated_at)
                    VALUES (?, ?, 'CREATING', ?, ?, ?, ?, ?, ?, ?, ?)
                    """, id, invoiceId, amount, Money.toCents(amount), Money.NOMINAL_1_TO_1, ts(t0),
                    ts(t0.plus(SEND_WINDOW)), ts(t0.plus(EXPIRY)), id.toString(), ts(t0));
            store.event(invoiceId, InvoiceEventType.CHECKOUT_CREATED, actor, id, t0);
            return store.findAttempt(id).orElseThrow();
        });
    }

    // ---------------------------------------------------------------- staff: close before desk payment / cancel

    /**
     * Makes every attempt of the invoice final (plan §9.6), or throws 409 {@code ONLINE_PAYMENT_IN_PROGRESS} (with
     * {@code Retry-After}) / 503 {@code PAYMENT_PROVIDER_UNAVAILABLE} when that cannot be proven now. Invoices without
     * a non-final attempt never call Stripe.
     */
    public void closeAllAttempts(UUID invoiceId) {
        for (int round = 0; round < 5; round++) {
            Optional<AttemptRow> active = store.nonFinalAttempt(invoiceId);
            if (active.isEmpty()) {
                return;
            }
            requireStripe();
            AttemptRow a = active.get();
            if (a.status() == AttemptStatus.CREATING) {
                advanceCreating(a);
            } else {
                closeOpen(a);
            }
        }
        throw inProgress(RETRY_CONFLICT_SECONDS);
    }

    private void requireStripe() {
        if (!stripe.configured()) {
            throw providerUnavailable();
        }
    }

    // ---------------------------------------------------------------- CREATING (plan §9.5)

    /**
     * Moves a CREATING attempt forward: before {@code send_deadline} an identical resend; after it, never a create,
     * only the list lookup. Returns when the attempt changed (OPEN or final) so the caller re-evaluates; throws when it
     * is not provably settled.
     */
    void advanceCreating(AttemptRow a) {
        if (clock.instant().isBefore(a.sendDeadline())) {
            SendResult result = send(a);
            switch (result) {
                case SESSION, SKIPPED -> {
                    return;
                }
                case DEFINITE_REJECTION -> {
                    if (store.findAttempt(a.id()).orElseThrow().status() == AttemptStatus.FAILED) {
                        return;
                    }
                    throw providerUnavailable();   // an earlier send is still unanswered
                }
                case CONFLICT, RATE_LIMITED -> throw inProgress(RETRY_CONFLICT_SECONDS);
                default -> throw providerUnavailable();
            }
        }
        listLookup(a);
    }

    enum SendResult {
        SESSION, DEFINITE_REJECTION, CONFLICT, RATE_LIMITED, SERVER_ERROR, NO_RESPONSE, SKIPPED
    }

    /**
     * One create request (first send or identical resend). The send is counted and committed before the request
     * leaves; the answer is recorded afterwards. Never sent at or after {@code send_deadline}.
     */
    SendResult send(AttemptRow attempt) {
        String invoiceNumber = tx.execute(status -> {
            InvoiceRow invoice = store.lockInvoice(attempt.invoiceId());
            AttemptRow a = store.lockAttempt(attempt.id());
            if (a.status() != AttemptStatus.CREATING || !clock.instant().isBefore(a.sendDeadline())) {
                return null;
            }
            jdbc.update("""
                    UPDATE stripe_checkout_session SET sends_started = sends_started + 1, last_send_outcome = 'SENT',
                           updated_at = ? WHERE id = ?
                    """, ts(clock.instant()), a.id());
            return invoice.number();
        });
        if (invoiceNumber == null) {
            return SendResult.SKIPPED;
        }
        CheckoutSession session;
        try {
            session = stripe.create(createRequest(attempt, invoiceNumber));
        } catch (PaymentProviderException e) {
            return recordSendFailure(attempt.id(), e.kind());
        }
        recordSession(attempt.id(), session, true);
        return SendResult.SESSION;
    }

    private CreateRequest createRequest(AttemptRow a, String invoiceNumber) {
        String base = app.frontendBaseUrl().replaceAll("/+$", "") + "/patient/invoices/" + a.invoiceId();
        return new CreateRequest(a.id().toString(), a.expectedProviderAmount(), "Facture " + invoiceNumber,
                a.invoiceId().toString(),
                Map.of("invoice_id", a.invoiceId().toString(), "local_session_id", a.id().toString()),
                a.expiresAt(), base + "?checkout=success", base + "?checkout=cancel");
    }

    private SendResult recordSendFailure(UUID attemptId, Kind kind) {
        return tx.execute(status -> {
            AttemptRow found = store.findAttempt(attemptId).orElseThrow();
            store.lockInvoice(found.invoiceId());
            AttemptRow a = store.lockAttempt(attemptId);
            Instant now = clock.instant();
            switch (kind) {
                case DEFINITE_REJECTION, NOT_CONFIGURED -> {
                    jdbc.update("""
                            UPDATE stripe_checkout_session SET sends_answered = sends_answered + 1,
                                   last_send_outcome = 'REJECTED', updated_at = ? WHERE id = ?
                            """, ts(now), attemptId);
                    boolean allRejected = a.sendsAnswered() + 1 == a.sendsStarted() && a.allAnswersRejected();
                    if (a.status() == AttemptStatus.CREATING && allRejected) {
                        close(a, AttemptStatus.FAILED, ClosedBy.ALL_SENDS_REJECTED, now);
                    }
                    return SendResult.DEFINITE_REJECTION;
                }
                case CONFLICT, RATE_LIMITED, SERVER_ERROR -> {
                    jdbc.update("""
                            UPDATE stripe_checkout_session SET sends_answered = sends_answered + 1,
                                   all_answers_rejected = FALSE, last_send_outcome = ?, updated_at = ? WHERE id = ?
                            """, kind.name(), ts(now), attemptId);
                    return switch (kind) {
                        case CONFLICT -> SendResult.CONFLICT;
                        case RATE_LIMITED -> SendResult.RATE_LIMITED;
                        default -> SendResult.SERVER_ERROR;
                    };
                }
                default -> {
                    // no answer: the request may still execute at Stripe; the send stays outstanding
                    jdbc.update("""
                            UPDATE stripe_checkout_session SET last_send_outcome = 'NO_RESPONSE', updated_at = ?
                             WHERE id = ?
                            """, ts(now), attemptId);
                    return SendResult.NO_RESPONSE;
                }
            }
        });
    }

    /**
     * A session exists for the attempt (answer to a create, or found by the list). Its id is stored once and never
     * overwritten; CREATING becomes OPEN (a webhook may already have made it COMPLETED, which stays).
     */
    private void recordSession(UUID attemptId, CheckoutSession s, boolean answerToSend) {
        tx.executeWithoutResult(status -> {
            AttemptRow found = store.findAttempt(attemptId).orElseThrow();
            store.lockInvoice(found.invoiceId());
            AttemptRow a = store.lockAttempt(attemptId);
            Instant now = clock.instant();
            if (answerToSend) {
                jdbc.update("""
                        UPDATE stripe_checkout_session SET sends_answered = sends_answered + 1,
                               all_answers_rejected = FALSE, last_send_outcome = 'SESSION', updated_at = ? WHERE id = ?
                        """, ts(now), attemptId);
            }
            if (a.stripeSessionId() != null && !a.stripeSessionId().equals(s.id())) {
                log.error("Checkout attempt {} already has another Stripe session; {} ignored", attemptId, s.id());
                return;
            }
            if (!matches(a, s)) {
                log.error("Stripe session {} does not match checkout attempt {} (amount, currency, expiry or "
                        + "metadata)", s.id(), attemptId);
            }
            boolean open = a.status() == AttemptStatus.CREATING && "open".equals(s.status());
            jdbc.update("""
                    UPDATE stripe_checkout_session
                       SET stripe_session_id = ?, stripe_created_at = COALESCE(stripe_created_at, ?),
                           checkout_url = COALESCE(?, checkout_url), status = ?, updated_at = ?
                     WHERE id = ?
                    """, s.id(), s.created() == null ? null : ts(s.created()), s.url(),
                    open ? AttemptStatus.OPEN.name() : a.status().name(), ts(now), attemptId);
        });
    }

    private static boolean matches(AttemptRow a, CheckoutSession s) {
        return s.amountTotal() != null && s.amountTotal() == a.expectedProviderAmount()
                && "usd".equalsIgnoreCase(s.currency())
                && a.expiresAt().equals(s.expiresAt())
                && a.id().toString().equals(s.metadata("local_session_id"))
                && a.invoiceId().toString().equals(s.metadata("invoice_id"));
    }

    /**
     * After {@code send_deadline}: list the sessions created around the attempt's lifetime (all pages) and look for its
     * {@code local_session_id}. A session found on a retrieved page is applied. "Not found" is used only after a
     * <b>complete</b> operation (every page retrieved and a usable {@code Date} header on the last page), and closes the
     * attempt only once Stripe's time has passed {@code expires_at + GRACE}. Otherwise the attempt stays blocked and the
     * lookup restarts from the first page next time.
     */
    void listLookup(AttemptRow a) {
        Instant gte = a.createdAt().minus(LIST_MARGIN);
        Instant lte = a.expiresAt().plus(LIST_MARGIN);
        String startingAfter = null;
        Instant lastPageTime = null;
        boolean complete = false;
        PaymentProviderException failure = null;
        for (int page = 0; page < MAX_LIST_PAGES; page++) {
            SessionPage result;
            try {
                result = stripe.list(gte, lte, startingAfter);
            } catch (PaymentProviderException e) {
                failure = e;
                break;
            }
            for (CheckoutSession s : result.sessions()) {
                if (a.id().toString().equals(s.metadata("local_session_id"))) {
                    applyFound(a, s);
                    return;
                }
            }
            if (!result.hasMore() || result.sessions().isEmpty()) {
                complete = true;
                lastPageTime = result.stripeTime();
                break;
            }
            startingAfter = result.sessions().getLast().id();
        }
        if (!complete) {
            log.warn("Checkout attempt {}: list lookup incomplete ({}); not closed", a.id(),
                    failure == null ? "too many pages" : failure.kind());
            if (failure != null && failure.unreachable()) {
                throw providerUnavailable();
            }
            throw inProgress(RETRY_INCOMPLETE_SECONDS);
        }
        if (lastPageTime == null) {
            log.warn("Checkout attempt {}: no usable Stripe Date header on the last list page; not closed", a.id());
            throw inProgress(RETRY_INCOMPLETE_SECONDS);
        }
        Instant limit = a.expiresAt().plus(GRACE);
        if (lastPageTime.isBefore(limit)) {
            throw inProgress(Duration.between(lastPageTime, limit).toSeconds() + 1);
        }
        tx.executeWithoutResult(status -> {
            store.lockInvoice(a.invoiceId());
            AttemptRow current = store.lockAttempt(a.id());
            if (current.status() == AttemptStatus.CREATING) {
                close(current, AttemptStatus.EXPIRED, ClosedBy.STRIPE_LIST, clock.instant());
            }
        });
    }

    /** A session of the attempt found by the list (Stripe's own record of it). */
    private void applyFound(AttemptRow a, CheckoutSession s) {
        recordSession(a.id(), s, false);
        switch (String.valueOf(s.status())) {
            case "open" -> {
                // now OPEN: the caller reuses it or expires it
            }
            case "expired" -> tx.executeWithoutResult(status -> {
                store.lockInvoice(a.invoiceId());
                AttemptRow current = store.lockAttempt(a.id());
                if (!current.status().isFinal()) {
                    close(current, AttemptStatus.EXPIRED, ClosedBy.STRIPE_LIST, clock.instant());
                }
            });
            default -> throw inProgress(RETRY_COMPLETED_SECONDS);   // complete: paid, waiting for its webhook
        }
    }

    // ---------------------------------------------------------------- OPEN / EXPIRING (plan §9.6)

    /** Expires a known session; "not expireable" is resolved with retrieve. Throws when it cannot be confirmed. */
    void closeOpen(AttemptRow attempt) {
        String sessionId = tx.execute(status -> {
            store.lockInvoice(attempt.invoiceId());
            AttemptRow a = store.lockAttempt(attempt.id());
            if (a.status() == AttemptStatus.OPEN) {
                jdbc.update("UPDATE stripe_checkout_session SET status = 'EXPIRING', updated_at = ? WHERE id = ?",
                        ts(clock.instant()), a.id());
            } else if (a.status() != AttemptStatus.EXPIRING) {
                return null;   // changed meanwhile: the caller re-evaluates
            }
            return a.stripeSessionId();
        });
        if (sessionId == null) {
            return;
        }
        CheckoutSession s;
        ClosedBy by = ClosedBy.STRIPE_EXPIRE;
        try {
            s = stripe.expire(sessionId);
        } catch (PaymentProviderException e) {
            if (e.kind() != Kind.DEFINITE_REJECTION) {
                throw fromProvider(e);
            }
            try {
                s = stripe.retrieve(sessionId);   // "not expireable": completed or already expired
                by = ClosedBy.STRIPE_RETRIEVE;
            } catch (PaymentProviderException retrieveFailure) {
                throw fromProvider(retrieveFailure);
            }
        }
        applyStripeStatus(attempt.id(), s, by);
    }

    /** Records Stripe's confirmed status of a known session: expired closes; complete waits for the webhook. */
    void applyStripeStatus(UUID attemptId, CheckoutSession s, ClosedBy by) {
        if ("expired".equals(s.status())) {
            tx.executeWithoutResult(status -> {
                AttemptRow found = store.findAttempt(attemptId).orElseThrow();
                store.lockInvoice(found.invoiceId());
                AttemptRow a = store.lockAttempt(attemptId);
                if (!a.status().isFinal()) {
                    close(a, AttemptStatus.EXPIRED, by, clock.instant());
                }
            });
            return;
        }
        if ("complete".equals(s.status())) {
            throw inProgress(RETRY_COMPLETED_SECONDS);
        }
        throw inProgress(RETRY_CONFLICT_SECONDS);   // still open (expire raced with something): try again
    }

    private void close(AttemptRow a, AttemptStatus finalStatus, ClosedBy by, Instant now) {
        jdbc.update("UPDATE stripe_checkout_session SET status = ?, closed_by = ?, updated_at = ? WHERE id = ?",
                finalStatus.name(), by.name(), ts(now), a.id());
        store.event(a.invoiceId(), InvoiceEventType.CHECKOUT_CLOSED, null, a.id(), now);
    }

    // ---------------------------------------------------------------- sweep (plan §9.5.1)

    /**
     * Read-only reconciliation of one attempt: CREATING after its send deadline goes through the list lookup (never a
     * create); OPEN/EXPIRING past {@code expires_at} are retrieved. A session complete at Stripe whose webhook has not
     * been processed by {@code expires_at + GRACE} raises one {@code WEBHOOK_MISSING} alert.
     */
    void sweep(UUID attemptId) {
        AttemptRow a = store.findAttempt(attemptId).orElse(null);
        if (a == null || a.status().isFinal()) {
            return;
        }
        Instant now = clock.instant();
        if (a.status() == AttemptStatus.CREATING && a.stripeSessionId() == null) {
            if (now.isBefore(a.sendDeadline())) {
                return;
            }
            try {
                listLookup(a);
            } catch (ApiException blocked) {
                // not provable yet; checked again at the next run
            }
            a = store.findAttempt(attemptId).orElseThrow();
            if (a.status().isFinal() || a.stripeSessionId() == null) {
                return;
            }
        } else if (now.isBefore(a.expiresAt())) {
            return;
        }
        CheckoutSession s = stripe.retrieve(a.stripeSessionId());
        if ("complete".equals(s.status())) {
            if (!now.isBefore(a.expiresAt().plus(GRACE))) {
                raiseWebhookMissing(a.id());
            }
            return;
        }
        if ("expired".equals(s.status())) {
            applyStripeStatus(a.id(), s, ClosedBy.STRIPE_RETRIEVE);
        }
    }

    private void raiseWebhookMissing(UUID attemptId) {
        tx.executeWithoutResult(status -> {
            AttemptRow found = store.findAttempt(attemptId).orElseThrow();
            store.lockInvoice(found.invoiceId());
            AttemptRow a = store.lockAttempt(attemptId);
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM billing_alert WHERE attempt_id = ? AND type = 'WEBHOOK_MISSING')
                    """, Boolean.class, attemptId));
            if (!a.status().isFinal() && !exists) {
                store.raiseAlert(AlertType.WEBHOOK_MISSING, a.invoiceId(), a.id(), null, clock.instant());
                log.warn("Checkout attempt {}: session complete at Stripe but no webhook processed", a.id());
            }
        });
    }

    private static Timestamp ts(Instant instant) {
        return Timestamp.from(instant);
    }
}
