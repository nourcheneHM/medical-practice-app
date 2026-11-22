package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.billing.stripe.PaymentProviderException.Kind;
import com.cabinet.billing.stripe.StripeGateway.CreateRequest;
import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import com.cabinet.support.FakeStripe.Fault;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Online payment with Stripe Checkout (approved plan §9, tests of §18), against the Stripe double: the patient flow,
 * closing before desk payments, delayed requests after the HTTP timeout, the 50-minute limit on Stripe's clock, the
 * Date header, list pagination and completeness, recovery inside and after the send window.
 */
class CheckoutIT extends BillingTestSupport {

    // ---------------------------------------------------------------- helpers

    private Instant t0(UUID attempt) {
        return jdbc.queryForObject("SELECT created_at FROM stripe_checkout_session WHERE id = ?", Timestamp.class,
                attempt).toInstant();
    }

    /** Moves the server clock (and Stripe's, which follows it plus its skew) to {@code T0 + offset}. */
    private void serverAt(UUID attempt, Duration offset) {
        Duration step = Duration.between(clock.instant(), t0(attempt).plus(offset));
        assertThat(step).as("time only moves forward").isPositive();
        clock.advance(step);
    }

    private UUID attemptOf(Billed b) {
        return lastAttempt(b.invoiceId());
    }

    private String deskStatus(Billed b, String amount) throws Exception {
        MvcResult r = pay(b.invoiceId(), "CASH", amount).andReturn();
        return r.getResponse().getStatus() + (r.getResponse().getStatus() >= 400 ? " " + read(r, "$.code") : "");
    }

    private FakeStripe.Session onlySession(UUID attempt) {
        List<FakeStripe.Session> sessions = stripe.sessionsOf(attempt);
        assertThat(sessions).hasSize(1);
        return sessions.getFirst();
    }

    private int creates() {
        return stripe.calls("create").size();
    }

    // ---------------------------------------------------------------- patient flow

    @Test
    void patientPaysOnlineAndTheVerifiedWebhookCreditsTnd() throws Exception {
        Billed b = issued("120.000");
        String url = read(checkout(b).andExpect(status().isOk()).andReturn(), "$.checkoutUrl");
        UUID attempt = attemptOf(b);
        assertThat(attemptStatus(attempt)).isEqualTo("OPEN");
        CreateRequest sent = stripe.calls("create").getFirst().create();
        assertThat(sent.amountCents()).isEqualTo(12_000);   // 120.000 TND -> 120.00 USD, nominal 1:1
        assertThat(sent.idempotencyKey()).isEqualTo(attempt.toString());
        assertThat(sent.expiresAt()).isEqualTo(t0(attempt).plus(Duration.ofMinutes(40)));
        assertThat(sent.productName()).startsWith("Facture F-");
        assertThat(sent.metadata()).containsEntry("invoice_id", b.invoiceId().toString())
                .containsEntry("local_session_id", attempt.toString());
        // double click: same attempt, same URL, no new create
        checkout(b).andExpect(status().isOk()).andExpect(jsonPath("$.checkoutUrl").value(url));
        assertThat(creates()).isEqualTo(1);
        patientView(b).andExpect(jsonPath("$.paymentInProgress").value(true));
        // the redirect proves nothing: the balance only changes with the verified webhook
        FakeStripe.Session s = onlySession(attempt);
        assertThat(stripe.pay(s.id)).isTrue();
        assertThat(paidTotal(b.invoiceId())).isZero();
        String event = completedEvent(stripe.session(s.id));
        webhook(event).andExpect(status().isOk());
        webhook(event).andExpect(status().isOk());   // repeated delivery: one credit
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        assertThat(attemptStatus(attempt)).isEqualTo("COMPLETED");
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ? AND method = 'STRIPE_CHECKOUT' "
                + "AND amount = 120000 AND provider_amount = 12000 AND provider_currency = 'USD' "
                + "AND conversion_rule = 'NOMINAL_1_TO_1'", b.invoiceId())).isEqualTo(1);
        String view = patientView(b).andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.payments[0].amount").value("120.000"))
                .andExpect(jsonPath("$.payments[0].currency").value("TND"))
                .andReturn().getResponse().getContentAsString();
        assertThat(view).doesNotContain("USD").doesNotContain("120.00\"").doesNotContain(s.id);
        // the receipt shows TND only
        String paymentId = jdbc.queryForObject("SELECT id::text FROM payment WHERE invoice_id = ?", String.class,
                b.invoiceId());
        String receipt = InvoiceLifecycleIT.pdfText(mvc.perform(authed(get("/api/v1/patients/me/payments/"
                + paymentId + "/receipt"), b.patient())).andReturn().getResponse().getContentAsByteArray());
        assertThat(receipt).contains("120,000 TND").contains("Paiement en ligne").doesNotContain("USD");
    }

    @Test
    void onlyCentExactBalancesAboveTheMinimumArePaidOnline() throws Exception {
        Billed odd = issued("120.005");
        patientView(odd).andExpect(jsonPath("$.onlinePaymentAvailable").value(false))
                .andExpect(jsonPath("$.onlinePaymentUnavailableReason").value("NOT_CENT_EXACT"));
        checkout(odd).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ONLINE_PAYMENT_NOT_AVAILABLE"))
                .andExpect(jsonPath("$.reason").value("NOT_CENT_EXACT"));
        Billed small = issued("0.490");
        checkout(small).andExpect(status().isConflict()).andExpect(jsonPath("$.reason").value("BELOW_MINIMUM"));
        assertThat(creates()).isZero();
        // partial desk payment, then the remainder online
        Billed part = issued("100.000");
        pay(part.invoiceId(), "CASH", "40.000").andExpect(status().isCreated());
        checkout(part).andExpect(status().isOk());
        assertThat(stripe.calls("create").getFirst().create().amountCents()).isEqualTo(6_000);
    }

    @Test
    void openAttemptCloseToExpiryIsClosedAndReplaced() throws Exception {
        Billed b = issued("50.000");
        String first = read(checkout(b).andReturn(), "$.checkoutUrl");
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(31));   // expires in 9 minutes (< 10)
        String second = read(checkout(b).andExpect(status().isOk()).andReturn(), "$.checkoutUrl");
        assertThat(second).isNotEqualTo(first);
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(stripe.session(sessionIdOf(attempt)).id).isNotNull();
        assertThat(count("SELECT count(*) FROM stripe_checkout_session WHERE invoice_id = ?", b.invoiceId()))
                .isEqualTo(2);
    }

    // ---------------------------------------------------------------- closing before desk payments (plan §9.6)

    @Test
    void openSessionIsExpiredBeforeTheDeskPayment() throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = attemptOf(b);
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT closed_by FROM stripe_checkout_session WHERE id = ?", String.class,
                attempt)).isEqualTo("STRIPE_EXPIRE");
        assertThat(stripe.pay(sessionIdOf(attempt))).as("Stripe no longer accepts the payment").isFalse();
    }

    @Test
    void completedSessionBlocksTheDeskPaymentUntilItsWebhookCredits() throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = attemptOf(b);
        stripe.pay(sessionIdOf(attempt));
        pay(b.invoiceId(), "CASH", "50.000").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ONLINE_PAYMENT_IN_PROGRESS"))
                .andExpect(header().exists("Retry-After"));
        cancel(b.invoiceId()).andExpect(status().isConflict());
        webhook(completedEvent(stripe.session(sessionIdOf(attempt)))).andExpect(status().isOk());
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        assertThat(deskStatus(b, "1.000")).isEqualTo("409 INVALID_INVOICE_STATUS");
    }

    @Test
    void expiringIsRetriedAndStripeOutageOnlyBlocksInvoicesWithAttempts() throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = attemptOf(b);
        stripe.failNextExpire(Kind.NO_RESPONSE);
        assertThat(deskStatus(b, "50.000")).isEqualTo("503 PAYMENT_PROVIDER_UNAVAILABLE");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRING");
        stripe.setConfigured(false);
        assertThat(deskStatus(b, "50.000")).isEqualTo("503 PAYMENT_PROVIDER_UNAVAILABLE");
        Billed other = issued("10.000");
        assertThat(deskStatus(other, "10.000")).isEqualTo("201");   // no attempt: no Stripe needed
        stripe.setConfigured(true);
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
    }

    // ---------------------------------------------------------------- delayed requests (plan §9.2, §9.5, §9.9)

    @Test
    void requestHeldTenMinutesIsRejectedByStripeAndTheAttemptClosesOnlyAtFiftyMinutes() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        serverAt(attempt, Duration.ofMinutes(6));   // after send_deadline: no create any more
        MvcResult blocked = pay(b.invoiceId(), "CASH", "50.000").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ONLINE_PAYMENT_IN_PROGRESS")).andReturn();
        long retryAfter = Long.parseLong(blocked.getResponse().getHeader("Retry-After"));
        assertThat(retryAfter).isBetween(43L * 60, 45L * 60);   // until T0 + 50 min on Stripe's clock
        serverAt(attempt, Duration.ofSeconds(10 * 60 + 30));
        assertThat(stripe.deliverHeld()).isEqualTo("DEFINITE_REJECTION");   // < 30 min of validity left
        assertThat(stripe.sessionsOf(attempt)).isEmpty();
        assertThat(deskStatus(b, "50.000")).isEqualTo("409 ONLINE_PAYMENT_IN_PROGRESS");
        assertThat(attemptStatus(attempt)).as("never FAILED: a send is unanswered").isEqualTo("CREATING");
        serverAt(attempt, Duration.ofMinutes(50).plusSeconds(5));
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT closed_by FROM stripe_checkout_session WHERE id = ?", String.class,
                attempt)).isEqualTo("STRIPE_LIST");
        // only one create was ever sent, before send_deadline, with the attempt's key and absolute expires_at
        assertThat(stripe.calls("create")).hasSize(1).allSatisfy(c -> {
            assertThat(c.stripeTime()).isBefore(t0(attempt).plus(Duration.ofMinutes(5)));
            assertThat(c.create().idempotencyKey()).isEqualTo(attempt.toString());
            assertThat(c.create().expiresAt()).isEqualTo(t0(attempt).plus(Duration.ofMinutes(40)));
        });
    }

    @Test
    void heldRequestAndResendInsideTheWindowGiveExactlyOneSession() throws Exception {
        // the resend arrives first, the held original second (saved result)
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(4));
        String url = read(checkout(b).andExpect(status().isOk()).andReturn(), "$.checkoutUrl");
        assertThat(stripe.deliverHeld()).isEqualTo("replayed");
        assertThat(onlySession(attempt).id).isEqualTo(sessionIdOf(attempt));
        assertThat(url).contains(sessionIdOf(attempt));
        // the held original arrives first (at T0 + 3 min), the resend gets the saved result
        Billed c = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(c).andExpect(status().isServiceUnavailable());
        UUID attempt2 = attemptOf(c);
        serverAt(attempt2, Duration.ofMinutes(3));
        assertThat(stripe.deliverHeld()).isEqualTo("created");
        serverAt(attempt2, Duration.ofMinutes(4));
        checkout(c).andExpect(status().isOk());
        assertThat(onlySession(attempt2).id).isEqualTo(sessionIdOf(attempt2));
        // every request of an attempt is identical (same key, same absolute expires_at)
        List<CreateRequest> sent = stripe.calls("create").stream().map(FakeStripe.Call::create)
                .filter(r -> r.idempotencyKey().equals(attempt2.toString())).toList();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0)).isEqualTo(sent.get(1));
    }

    @Test
    void requestHeldPastTheSendDeadlineIsFoundByTheList() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(8));
        assertThat(stripe.deliverHeld()).isEqualTo("created");   // 32 min of validity left: accepted
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");     // found open, expired, then recorded
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(stripe.pay(onlySession(attempt).id)).isFalse();
        // same with a session the patient has already paid
        Billed c = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(c).andExpect(status().isServiceUnavailable());
        UUID attempt2 = attemptOf(c);
        serverAt(attempt2, Duration.ofMinutes(8));
        stripe.deliverHeld();
        stripe.pay(onlySession(attempt2).id);
        assertThat(deskStatus(c, "50.000")).isEqualTo("409 ONLINE_PAYMENT_IN_PROGRESS");
        webhook(completedEvent(onlySession(attempt2))).andExpect(status().isOk());
        assertThat(invoiceStatus(c.invoiceId())).isEqualTo("PAID");
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", c.invoiceId())).isEqualTo(1);
    }

    @Test
    void lateValidationRejection() throws Exception {
        // all sends answered with a rejection (Stripe's clock 11 min ahead: 29 min of validity) -> FAILED at once
        Billed b = issued("50.000");
        stripe.setSkew(Duration.ofMinutes(11));
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID failed = attemptOf(b);
        assertThat(attemptStatus(failed)).isEqualTo("FAILED");
        stripe.setSkew(Duration.ZERO);
        checkout(b).andExpect(status().isOk());
        // the second attempt is identified by excluding the first one (both may share the same created_at second, so
        // "latest by created_at" is not deterministic)
        List<UUID> others = jdbc.queryForList("SELECT id FROM stripe_checkout_session WHERE invoice_id = ? AND id <> ?",
                UUID.class, b.invoiceId(), failed);
        assertThat(others).hasSize(1);
        assertThat(attemptStatus(failed)).isEqualTo("FAILED");
        assertThat(attemptStatus(others.getFirst())).isEqualTo("OPEN");
        // first send timed out, the resend is rejected -> stays CREATING (the first may still execute)
        Billed c = issued("50.000");
        stripe.failNextCreate(Fault.TIMEOUT_BEFORE_ARRIVAL);
        checkout(c).andExpect(status().isServiceUnavailable());
        stripe.setSkew(Duration.ofMinutes(11));
        checkout(c).andExpect(status().isServiceUnavailable());
        assertThat(attemptStatus(attemptOf(c))).isEqualTo("CREATING");
        assertThat(jdbc.queryForObject("SELECT sends_started || '/' || sends_answered FROM stripe_checkout_session "
                + "WHERE id = ?", String.class, attemptOf(c))).isEqualTo("2/1");
    }

    @Test
    void requestStillInProgressAtTheFiftyMinuteBoundary() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(50).plusSeconds(5));
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(stripe.deliverHeld()).isEqualTo("DEFINITE_REJECTION");
        assertThat(stripe.sessionsOf(attempt)).isEmpty();
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId())).isEqualTo(1);
    }

    // ---------------------------------------------------------------- Stripe's clock (plan §9.2)

    @Test
    void serverClockAheadOfStripeDoesNotCloseEarly() throws Exception {
        Billed b = issued("50.000");
        stripe.setSkew(Duration.ofMinutes(-8));   // Stripe 8 min behind the server
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(50).plusSeconds(5));   // Stripe shows T0 + 42 min
        assertThat(deskStatus(b, "50.000")).isEqualTo("409 ONLINE_PAYMENT_IN_PROGRESS");
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        serverAt(attempt, Duration.ofMinutes(58).plusSeconds(10));   // Stripe shows T0 + 50 min
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
    }

    @Test
    void serverClockBehindStripeClosesOnStripesTime() throws Exception {
        Billed b = issued("50.000");
        stripe.setSkew(Duration.ofMinutes(8));   // Stripe 8 min ahead (32 min of validity: still accepted)
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(42).plusSeconds(5));   // Stripe shows T0 + 50 min
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
    }

    @Test
    void withoutAUsableDateHeaderNothingIsClosed() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(90));
        stripe.setDateHeader(false);
        pay(b.invoiceId(), "CASH", "50.000").andExpect(status().isConflict())
                .andExpect(header().string("Retry-After", "60"));
        cancel(b.invoiceId()).andExpect(status().isConflict());
        checkout(b).andExpect(status().isConflict());
        sweep();
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        stripe.setDateHeader(true);
        sweep();
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
    }

    // ---------------------------------------------------------------- list completeness (plan §9.5)

    /** Other attempts' sessions, so the list has several pages (page size 2). */
    private void otherSessions(int n) throws Exception {
        for (int i = 0; i < n; i++) {
            checkout(issued("10.000")).andExpect(status().isOk());
        }
    }

    @Test
    void notFoundIsUsedOnlyAfterEveryPageWasRetrieved() throws Exception {
        stripe.setPageSize(2);
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        otherSessions(5);
        serverAt(attempt, Duration.ofMinutes(50).plusSeconds(5));
        stripe.failListPage(2, Kind.SERVER_ERROR);
        assertThat(deskStatus(b, "50.000")).isEqualTo("503 PAYMENT_PROVIDER_UNAVAILABLE");
        stripe.failListPage(2, Kind.RATE_LIMITED);
        pay(b.invoiceId(), "CASH", "50.000").andExpect(status().isConflict())
                .andExpect(header().string("Retry-After", "60"));
        stripe.failListPage(2, Kind.NO_RESPONSE);
        sweep();
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        stripe.clearListFaults();
        stripe.setDateOnLastListPage(false);   // earlier pages keep their header
        assertThat(deskStatus(b, "50.000")).isEqualTo("409 ONLINE_PAYMENT_IN_PROGRESS");
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        stripe.setDateOnLastListPage(true);
        int listsBefore = stripe.calls("list").size();
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(stripe.calls("list").size() - listsBefore).isGreaterThanOrEqualTo(3);   // restarted from page 1
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
    }

    @Test
    void sessionOnALaterPageIsNeverClosedAsNotFound() throws Exception {
        stripe.setPageSize(2);
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.HOLD);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        assertThat(stripe.deliverHeld()).isEqualTo("created");   // oldest session: it lands on the last page
        clock.advance(Duration.ofSeconds(2));
        otherSessions(4);
        serverAt(attempt, Duration.ofMinutes(6));
        stripe.failListPage(2, Kind.SERVER_ERROR);
        assertThat(deskStatus(b, "50.000")).isEqualTo("503 PAYMENT_PROVIDER_UNAVAILABLE");
        assertThat(attemptStatus(attempt)).isEqualTo("CREATING");
        stripe.clearListFaults();
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");   // found open on page 3, expired, then recorded
        assertThat(jdbc.queryForObject("SELECT closed_by FROM stripe_checkout_session WHERE id = ?", String.class,
                attempt)).isEqualTo("STRIPE_EXPIRE");
    }

    @Test
    void sessionFoundExpiredOnTheFirstPageIsAppliedDespiteALaterFailure() throws Exception {
        stripe.setPageSize(2);
        otherSessions(4);
        clock.advance(Duration.ofSeconds(2));
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);   // newest session: first page
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        serverAt(attempt, Duration.ofMinutes(41));   // expired at Stripe
        stripe.failListPage(2, Kind.SERVER_ERROR);
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT closed_by FROM stripe_checkout_session WHERE id = ?", String.class,
                attempt)).isEqualTo("STRIPE_LIST");
    }

    // ---------------------------------------------------------------- recovery (plan §9.5)

    @Test
    void recoveryInsideTheSendWindow() throws Exception {
        // response lost: the resend returns the same session (saved result)
        Billed lost = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);
        checkout(lost).andExpect(status().isServiceUnavailable());
        checkout(lost).andExpect(status().isOk());
        assertThat(onlySession(attemptOf(lost)).id).isEqualTo(sessionIdOf(attemptOf(lost)));
        // saved 5xx: replayed, stays CREATING, never FAILED
        Billed saved = issued("50.000");
        stripe.failNextCreate(Fault.SAVED_5XX);
        checkout(saved).andExpect(status().isServiceUnavailable());
        checkout(saved).andExpect(status().isServiceUnavailable());
        assertThat(attemptStatus(attemptOf(saved))).isEqualTo("CREATING");
        assertThat(stripe.sessionsOf(attemptOf(saved))).isEmpty();
        // 409 then success
        Billed conflict = issued("50.000");
        stripe.failNextCreate(Fault.CONFLICT_409);
        checkout(conflict).andExpect(status().isConflict()).andExpect(header().string("Retry-After", "5"));
        checkout(conflict).andExpect(status().isOk());
        // 429: stays CREATING
        Billed limited = issued("50.000");
        stripe.failNextCreate(Fault.RATE_LIMIT_429);
        checkout(limited).andExpect(status().isConflict());
        assertThat(attemptStatus(attemptOf(limited))).isEqualTo("CREATING");
        // never reached Stripe: the resend creates exactly one session
        Billed never = issued("50.000");
        stripe.failNextCreate(Fault.TIMEOUT_BEFORE_ARRIVAL);
        checkout(never).andExpect(status().isServiceUnavailable());
        checkout(never).andExpect(status().isOk());
        assertThat(stripe.sessionsOf(attemptOf(never))).hasSize(1);
    }

    @Test
    void recoveryAfterTheSendWindow() throws Exception {
        // found open: reused
        Billed open = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);
        checkout(open).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(open);
        serverAt(attempt, Duration.ofMinutes(6));
        int createsBefore = creates();
        String url = read(checkout(open).andExpect(status().isOk()).andReturn(), "$.checkoutUrl");
        assertThat(url).contains(onlySession(attempt).id);
        assertThat(creates()).isEqualTo(createsBefore);   // no create after send_deadline
        // found complete: 409, then credited by its webhook
        Billed paid = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);
        checkout(paid).andExpect(status().isServiceUnavailable());
        UUID attempt2 = attemptOf(paid);
        stripe.pay(onlySession(attempt2).id);
        serverAt(attempt2, Duration.ofMinutes(6));
        checkout(paid).andExpect(status().isConflict());
        webhook(completedEvent(onlySession(attempt2))).andExpect(status().isOk());
        assertThat(invoiceStatus(paid.invoiceId())).isEqualTo("PAID");
    }

    @Test
    void residualCaseIsFlaggedAndNeverCreditedTwice() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = attemptOf(b);
        FakeStripe.Session s = onlySession(attempt);
        stripe.pay(s.id);
        stripe.setVisibilityDelay(Duration.ofMinutes(70));   // longer than GRACE: not in the list in time
        serverAt(attempt, Duration.ofMinutes(50).plusSeconds(5));
        assertThat(deskStatus(b, "50.000")).isEqualTo("201");   // closed by the list rule, desk payment accepted
        webhook(completedEvent(stripe.session(s.id))).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM billing_alert WHERE invoice_id = ? AND type = 'LATE_PAYMENT'",
                b.invoiceId())).isEqualTo(1);
        assertThat(attemptStatus(attempt)).isEqualTo("COMPLETED");
        // a visibility delay below GRACE is found in time
        Billed c = issued("50.000");
        stripe.setVisibilityDelay(Duration.ofMinutes(5));
        stripe.failNextCreate(Fault.LOST_RESPONSE);
        checkout(c).andExpect(status().isServiceUnavailable());
        UUID attempt2 = attemptOf(c);
        stripe.pay(onlySession(attempt2).id);
        serverAt(attempt2, Duration.ofMinutes(50).plusSeconds(5));
        assertThat(deskStatus(c, "50.000")).isEqualTo("409 ONLINE_PAYMENT_IN_PROGRESS");
    }

    // ---------------------------------------------------------------- sweep (plan §9.5.1)

    @Test
    void sweepOnlyReadsFromStripeAndFlagsAMissingWebhook() throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = attemptOf(b);
        stripe.pay(sessionIdOf(attempt));
        Billed c = issued("50.000");
        checkout(c).andExpect(status().isOk());
        UUID attempt2 = attemptOf(c);
        int createsBefore = creates();
        serverAt(attempt2, Duration.ofMinutes(51));
        sweep();
        assertThat(creates()).isEqualTo(createsBefore);
        assertThat(stripe.calls("expire")).isEmpty();
        assertThat(attemptStatus(attempt2)).isEqualTo("EXPIRED");   // expired at Stripe: recorded
        assertThat(attemptStatus(attempt)).isEqualTo("OPEN");       // complete: left for the webhook...
        assertThat(count("SELECT count(*) FROM billing_alert WHERE attempt_id = ? AND type = 'WEBHOOK_MISSING'",
                attempt)).isEqualTo(1);                                // ...flagged once
        sweep();
        assertThat(count("SELECT count(*) FROM billing_alert WHERE attempt_id = ?", attempt)).isEqualTo(1);
        webhook(completedEvent(stripe.session(sessionIdOf(attempt)))).andExpect(status().isOk());
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
    }
}
