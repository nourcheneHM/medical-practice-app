package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import com.cabinet.support.Json;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Completed but uncredited Stripe payments (approved plan §9.6, §9.8, revision 8): the unresolved alert blocks desk
 * payments, cancellation and new Checkout attempts until an admin resolves it with a note; resolution never credits.
 */
class PaymentAlertIT extends BillingTestSupport {

    /** An invoice whose paid Stripe session was not credited, with the given alert type. */
    private Billed uncredited(String type) throws Exception {
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        UUID attempt = lastAttempt(b.invoiceId());
        FakeStripe.Session s = stripe.session(sessionIdOf(attempt));
        stripe.pay(s.id);
        String event = switch (type) {
            case "AMOUNT_MISMATCH" -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s,
                    clock.instant(), "complete", "paid", 4000, "usd", s.clientReferenceId, s.metadata.get("invoice_id"));
            case "CURRENCY_MISMATCH" -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s,
                    clock.instant(), "complete", "paid", 5000, "eur", s.clientReferenceId, s.metadata.get("invoice_id"));
            case "INVOICE_MISMATCH" -> event("evt_" + UUID.randomUUID(), "checkout.session.completed", s,
                    clock.instant(), "complete", "paid", 5000, "usd", s.clientReferenceId, UUID.randomUUID().toString());
            default -> {
                // LATE_PAYMENT: the balance changed meanwhile (a partial desk payment after a local closure)
                jdbc.update("UPDATE stripe_checkout_session SET status = 'EXPIRED', closed_by = 'STRIPE_LIST' "
                        + "WHERE id = ?", attempt);
                pay(b.invoiceId(), "CASH", "10.000").andExpect(status().isCreated());
                yield completedEvent(stripe.session(s.id));
            }
        };
        webhook(event).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT type FROM billing_alert WHERE attempt_id = ?", String.class, attempt))
                .isEqualTo(type);
        assertThat(jdbc.queryForObject("SELECT credited FROM stripe_checkout_session WHERE id = ?", Boolean.class,
                attempt)).isFalse();
        return b;
    }

    private UUID alertOf(Billed b) {
        return jdbc.queryForObject("SELECT id FROM billing_alert WHERE invoice_id = ? AND resolved_at IS NULL "
                + "ORDER BY created_at LIMIT 1", UUID.class, b.invoiceId());
    }

    @Test
    void uncreditedPaymentsBlockTheInvoiceUntilResolvedAndAreNeverCredited() throws Exception {
        for (String type : List.of("AMOUNT_MISMATCH", "CURRENCY_MISMATCH", "INVOICE_MISMATCH", "LATE_PAYMENT")) {
            Billed b = uncredited(type);
            long paidBefore = paidTotal(b.invoiceId());
            int paymentsBefore = count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId());
            int stripeCalls = stripe.calls().size();
            pay(b.invoiceId(), "CASH", "1.000").andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAYMENT_ALERT_UNRESOLVED"));
            cancel(b.invoiceId()).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAYMENT_ALERT_UNRESOLVED"));
            checkout(b).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PAYMENT_ALERT_UNRESOLVED"));
            patientView(b).andExpect(jsonPath("$.onlinePaymentAvailable").value(false))
                    .andExpect(jsonPath("$.onlinePaymentUnavailableReason").value("PAYMENT_UNDER_REVIEW"));
            assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId()))
                    .isEqualTo(paymentsBefore);

            UUID alert = alertOf(b);
            String resolve = "/api/v1/billing/alerts/" + alert + "/resolve";
            mvc.perform(json(authed(post(resolve), secretary), Json.of("note", "vu"))).andExpect(status().isForbidden());
            mvc.perform(json(authed(post(resolve), admin), Json.of("note", " "))).andExpect(status().isBadRequest());
            mvc.perform(json(authed(post(resolve), admin), Json.of("note", "Remboursé dans le Dashboard Stripe")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.resolutionNote").value("Remboursé dans le Dashboard Stripe"));
            mvc.perform(json(authed(post(resolve), admin), Json.of("note", "encore")))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ALERT_ALREADY_RESOLVED"));
            // never credited: no payment row, same balance, no Stripe call
            assertThat(paidTotal(b.invoiceId())).isEqualTo(paidBefore);
            assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId()))
                    .isEqualTo(paymentsBefore);
            assertThat(stripe.calls()).hasSize(stripeCalls);
            assertThat(jdbc.queryForObject("SELECT status || '/' || credited FROM stripe_checkout_session "
                    + "WHERE invoice_id = ? ORDER BY created_at LIMIT 1", String.class, b.invoiceId()))
                    .isEqualTo("COMPLETED/false");
            assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'RESOLVE_ALERT' AND target_id = ?", alert))
                    .isEqualTo(1);
            // unblocked
            patientView(b).andExpect(jsonPath("$.onlinePaymentAvailable").value(true));
            pay(b.invoiceId(), "CASH", "1.000").andExpect(status().isCreated());
        }
    }

    @Test
    void twoAlertsOnOneInvoiceNeedBothResolutions() throws Exception {
        Billed b = uncredited("AMOUNT_MISMATCH");
        UUID attempt = lastAttempt(b.invoiceId());
        // a second alert on the same invoice (e.g. an inconsistent event)
        FakeStripe.Session s = stripe.session(sessionIdOf(attempt));
        webhook(completedEvent(s).replace("\"local_session_id\":\"" + attempt + "\"",
                "\"local_session_id\":\"" + UUID.randomUUID() + "\"")).andExpect(status().isOk());
        assertThat(count("SELECT count(*) FROM billing_alert WHERE invoice_id = ? AND resolved_at IS NULL",
                b.invoiceId())).isEqualTo(2);
        mvc.perform(json(authed(post("/api/v1/billing/alerts/" + alertOf(b) + "/resolve"), admin),
                Json.of("note", "premier"))).andExpect(status().isOk());
        pay(b.invoiceId(), "CASH", "1.000").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_ALERT_UNRESOLVED"));
        mvc.perform(json(authed(post("/api/v1/billing/alerts/" + alertOf(b) + "/resolve"), admin),
                Json.of("note", "second"))).andExpect(status().isOk());
        pay(b.invoiceId(), "CASH", "1.000").andExpect(status().isCreated());
    }

    @Test
    void alertViewsAreMetadataOnly() throws Exception {
        Billed b = uncredited("AMOUNT_MISMATCH");
        for (String who : List.of(admin, secretary)) {
            String body = mvc.perform(authed(get("/api/v1/billing/alerts?resolved=false"), who))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(body).contains(b.profile().getFileNumber()).contains("AMOUNT_MISMATCH")
                    .doesNotContain(b.profile().getLastName());
        }
    }
}
