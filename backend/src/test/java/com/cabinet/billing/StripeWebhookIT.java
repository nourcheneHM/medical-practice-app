package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import com.cabinet.support.FakeStripe.Fault;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Verified webhooks (approved plan §9.7): signature, idempotency, matching, crediting, mismatches, late payments. */
class StripeWebhookIT extends BillingTestSupport {

    private record Paid(Billed billed, UUID attempt, FakeStripe.Session session) {
    }

    /** An invoice with an open session that the patient has paid at Stripe (webhook not yet delivered). */
    private Paid paidAtStripe(String amount) throws Exception {
        Billed b = issued(amount);
        checkout(b).andExpect(status().isOk());
        UUID attempt = lastAttempt(b.invoiceId());
        FakeStripe.Session s = stripe.session(sessionIdOf(attempt));
        assertThat(stripe.pay(s.id)).isTrue();
        return new Paid(b, attempt, s);
    }

    @Test
    void badMissingOrStaleSignaturesAreRefusedAndNothingIsStored() throws Exception {
        Paid p = paidAtStripe("50.000");
        String event = completedEvent(p.session());
        webhook(event, null).andExpect(status().isBadRequest());
        webhook(event, signature(event, Instant.now().getEpochSecond(), "whsec_wrong")).andExpect(status().isBadRequest());
        webhook(event, signature(event, Instant.now().minusSeconds(600).getEpochSecond(), WEBHOOK_SECRET))
                .andExpect(status().isBadRequest());
        webhook(event.replace("50", "51"), signature(event, Instant.now().getEpochSecond(), WEBHOOK_SECRET))
                .andExpect(status().isBadRequest());
        String eventId = event.substring(event.indexOf("evt_"), event.indexOf('"', event.indexOf("evt_")));
        assertThat(count("SELECT count(*) FROM stripe_webhook_event WHERE id = ?", eventId)).isZero();
        assertThat(paidTotal(p.billed().invoiceId())).isZero();
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", p.billed().invoiceId())).isZero();
    }

    @Test
    void concurrentDuplicateDeliveriesCreditOnce() throws Exception {
        Paid p = paidAtStripe("50.000");
        String event = completedEvent(p.session());
        List<MvcResult> results = DeskPaymentIT.race(6, () -> webhook(event).andReturn());
        assertThat(results).allMatch(r -> r.getResponse().getStatus() == 200);
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", p.billed().invoiceId())).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM stripe_webhook_event WHERE id = ?",
                event.substring(event.indexOf("evt_"), event.indexOf('"', event.indexOf("evt_"))))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'WEBHOOK' AND target_id = ?", p.attempt()))
                .isEqualTo(1);
    }

    @Test
    void completedBeforeTheCreateResponseIsMatchedByMetadata() throws Exception {
        Billed b = issued("50.000");
        stripe.failNextCreate(Fault.LOST_RESPONSE);   // session exists; its id is unknown locally
        checkout(b).andExpect(status().isServiceUnavailable());
        UUID attempt = lastAttempt(b.invoiceId());
        assertThat(sessionIdOf(attempt)).isNull();
        FakeStripe.Session s = stripe.sessionsOf(attempt).getFirst();
        stripe.pay(s.id);
        webhook(completedEvent(stripe.session(s.id))).andExpect(status().isOk());
        assertThat(sessionIdOf(attempt)).isEqualTo(s.id);
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        // the late create response (a resend) gets the same session and does not overwrite anything
        checkout(b).andExpect(status().isConflict());
        assertThat(attemptStatus(attempt)).isEqualTo("COMPLETED");
    }

    @Test
    void completedForAnAttemptAlreadyClosedLocallyIsStillProcessed() throws Exception {
        Paid p = paidAtStripe("50.000");
        // a local closure that later proves wrong (the residual case of §9.9)
        jdbc.update("UPDATE stripe_checkout_session SET status = 'EXPIRED', closed_by = 'STRIPE_LIST' WHERE id = ?",
                p.attempt());
        webhook(completedEvent(p.session())).andExpect(status().isOk());
        assertThat(attemptStatus(p.attempt())).isEqualTo("COMPLETED");
        assertThat(invoiceStatus(p.billed().invoiceId())).isEqualTo("PAID");
    }

    @Test
    void unknownSessionIsRedeliveredThenFlaggedWhenOld() throws Exception {
        Paid p = paidAtStripe("50.000");
        String fresh = event("evt_" + UUID.randomUUID(), "checkout.session.completed", p.session(), clock.instant(),
                "complete", "paid", 5000, "usd", p.session().clientReferenceId, p.session().metadata.get("invoice_id"))
                .replace(p.session().id, "cs_unknown_" + UUID.randomUUID())
                .replace(p.attempt().toString(), UUID.randomUUID().toString());
        webhook(fresh).andExpect(status().isInternalServerError());
        assertThat(count("SELECT count(*) FROM stripe_webhook_event WHERE outcome = 'UNKNOWN_SESSION' "
                + "AND stripe_created_at > now() - interval '5 minutes'")).isZero();
        String old = fresh.replaceFirst("\"created\":\\d+",
                "\"created\":" + clock.instant().minus(Duration.ofHours(2)).getEpochSecond());
        webhook(old).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM billing_alert WHERE type = 'UNKNOWN_SESSION' AND invoice_id IS NULL "
                + "AND created_at > now() - interval '5 minutes'")).isGreaterThanOrEqualTo(1);
        assertThat(paidTotal(p.billed().invoiceId())).isZero();
    }

    @Test
    void liveModeEventsAreRefused() throws Exception {
        Paid p = paidAtStripe("50.000");
        webhook(completedEvent(p.session()).replace("\"livemode\":false", "\"livemode\":true"))
                .andExpect(status().isOk());
        assertThat(paidTotal(p.billed().invoiceId())).isZero();
        assertThat(count("SELECT count(*) FROM stripe_webhook_event WHERE outcome = 'REJECTED_LIVE_MODE' "
                + "AND received_at > now() - interval '5 minutes'")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void expiredAfterCompletedChangesNothingAndOtherTypesAreIgnored() throws Exception {
        Paid p = paidAtStripe("50.000");
        webhook(completedEvent(p.session())).andExpect(status().isOk());
        webhook(expiredEvent(p.session())).andExpect(status().isOk());
        assertThat(attemptStatus(p.attempt())).isEqualTo("COMPLETED");
        assertThat(invoiceStatus(p.billed().invoiceId())).isEqualTo("PAID");
        String other = "{\"id\":\"evt_" + UUID.randomUUID() + "\",\"type\":\"payment_intent.created\",\"livemode\":false,"
                + "\"created\":" + Instant.now().getEpochSecond() + ",\"data\":{\"object\":{}}}";
        webhook(other).andExpect(status().isOk());
        // an expired event closes a still-open attempt
        Billed b = issued("20.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = lastAttempt(b.invoiceId());
        webhook(expiredEvent(stripe.session(sessionIdOf(attempt)))).andExpect(status().isOk());
        assertThat(attemptStatus(attempt)).isEqualTo("EXPIRED");
    }

    @Test
    void mismatchesAreNeverCredited() throws Exception {
        for (String kind : List.of("AMOUNT", "CURRENCY", "INVOICE")) {
            Paid p = paidAtStripe("50.000");
            FakeStripe.Session s = p.session();
            String event = switch (kind) {
                case "AMOUNT" -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s, clock.instant(),
                        "complete", "paid", 4999, "usd", s.clientReferenceId, s.metadata.get("invoice_id"));
                case "CURRENCY" -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s,
                        clock.instant(), "complete", "paid", 5000, "eur", s.clientReferenceId,
                        s.metadata.get("invoice_id"));
                default -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s, clock.instant(),
                        "complete", "paid", 5000, "usd", UUID.randomUUID().toString(), s.metadata.get("invoice_id"));
            };
            webhook(event).andExpect(status().isOk());
            assertThat(paidTotal(p.billed().invoiceId())).as(kind).isZero();
            assertThat(attemptStatus(p.attempt())).isEqualTo("COMPLETED");
            assertThat(jdbc.queryForObject("SELECT credited FROM stripe_checkout_session WHERE id = ?", Boolean.class,
                    p.attempt())).isFalse();
            assertThat(jdbc.queryForObject("SELECT type FROM billing_alert WHERE attempt_id = ?", String.class,
                    p.attempt())).isEqualTo(kind + "_MISMATCH");
            assertThat(jdbc.queryForObject("SELECT alert_flag FROM invoice WHERE id = ?", Boolean.class,
                    p.billed().invoiceId())).isTrue();
        }
    }

    @Test
    void invoiceSettledMeanwhileGivesALatePaymentAlert() throws Exception {
        Paid p = paidAtStripe("50.000");
        // the invoice was settled at the desk by another route (e.g. the residual case)
        jdbc.update("UPDATE stripe_checkout_session SET status = 'EXPIRED', closed_by = 'STRIPE_LIST' WHERE id = ?",
                p.attempt());
        pay(p.billed().invoiceId(), "CASH", "50.000").andExpect(status().isCreated());
        webhook(completedEvent(p.session())).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", p.billed().invoiceId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT outcome FROM stripe_webhook_event WHERE attempt_id = ?", String.class,
                p.attempt())).isEqualTo("NOT_CREDITED_LATE");
        assertThat(jdbc.queryForObject("SELECT type FROM billing_alert WHERE attempt_id = ?", String.class,
                p.attempt())).isEqualTo("LATE_PAYMENT");
    }
}
