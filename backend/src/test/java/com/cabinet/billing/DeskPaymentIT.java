package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.Json;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Desk payments and admin corrections (approved plan §7, §8). */
class DeskPaymentIT extends BillingTestSupport {

    @Test
    void everyMethodPartialAndMultiplePaymentsUntilPaid() throws Exception {
        Billed b = issued("100.000");
        pay(b.invoiceId(), "CASH", "10.000").andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value("90.000"))
                .andExpect(jsonPath("$.currency").value("TND"))
                .andExpect(jsonPath("$.status").value("VALID"));
        pay(b.invoiceId(), UUID.randomUUID().toString(), "CHEQUE", "20.000", "Chèque 0012345")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.reference").value("Chèque 0012345"));
        pay(b.invoiceId(), "CARD_TERMINAL", "30.005").andExpect(status().isCreated());
        mvc.perform(authed(get("/api/v1/invoices/" + b.invoiceId()), secretary))
                .andExpect(jsonPath("$.paymentState").value("PARTIALLY_PAID"))
                .andExpect(jsonPath("$.balance").value("39.995"));
        pay(b.invoiceId(), "BANK_TRANSFER", "39.995").andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value("0.000"));
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        pay(b.invoiceId(), "CASH", "1.000").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_INVOICE_STATUS"));
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'RECORD_PAYMENT' AND target_id IN "
                + "(SELECT id FROM payment WHERE invoice_id = ?)", b.invoiceId())).isEqualTo(4);
        // Stripe is never called for an invoice without online attempts
        assertThat(stripe.calls()).isEmpty();
    }

    @Test
    void inputRules() throws Exception {
        Billed b = issued("100.000");
        pay(b.invoiceId(), "CASH", "100.0001").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AMOUNT"));
        pay(b.invoiceId(), "CASH", "0").andExpect(status().isBadRequest());
        pay(b.invoiceId(), "STRIPE_CHECKOUT", "1.000").andExpect(status().isBadRequest());
        pay(b.invoiceId(), "CASH", "100.001").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AMOUNT_EXCEEDS_BALANCE"));
        pay(b.invoiceId(), UUID.randomUUID().toString(), "CARD_TERMINAL", "1.000", "4242 4242 4242 4242")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CARD_NUMBER_NOT_ALLOWED"));
        mvc.perform(json(authed(post("/api/v1/invoices/" + b.invoiceId() + "/payments"), secretary),
                Json.of("method", "CASH", "amount", "1.000"))).andExpect(status().isBadRequest());   // no key
        mvc.perform(json(authed(post("/api/v1/invoices/" + b.invoiceId() + "/payments"), secretary)
                        .header("Idempotency-Key", UUID.randomUUID().toString()),
                Json.of("method", "CASH", "amount", "1.000", "paidAt",
                        OffsetDateTime.now().plusHours(1).toString())))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(post("/api/v1/invoices/" + b.invoiceId() + "/payments"), secretary)
                        .header("Idempotency-Key", UUID.randomUUID().toString()),
                Json.of("method", "CASH", "amount", "1.000", "paidAt",
                        OffsetDateTime.now().minusDays(30).toString())))
                .andExpect(status().isBadRequest());   // before the issue date
        assertThat(paidTotal(b.invoiceId())).isZero();
        // drafts take no payment
        UUID draft = draft(completedAppointment(patientProfile()), "[" + line(item("X", "5.000"), 1) + "]");
        pay(draft, "CASH", "1.000").andExpect(status().isConflict());
    }

    @Test
    void repeatedIdempotencyKeyReturnsTheFirstResult() throws Exception {
        Billed b = issued("100.000");
        String key = UUID.randomUUID().toString();
        String first = read(pay(b.invoiceId(), key, "CASH", "40.000", null).andExpect(status().isCreated())
                .andReturn(), "$.id");
        pay(b.invoiceId(), key, "CASH", "40.000", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(first));
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId())).isEqualTo(1);
        assertThat(paidTotal(b.invoiceId())).isEqualTo(40_000);
        // concurrent duplicates of one submission
        String key2 = UUID.randomUUID().toString();
        List<MvcResult> results = race(6, () -> pay(b.invoiceId(), key2, "CASH", "10.000", null).andReturn());
        assertThat(results).allMatch(r -> r.getResponse().getStatus() == 200 || r.getResponse().getStatus() == 201);
        assertThat(paidTotal(b.invoiceId())).isEqualTo(50_000);
    }

    @Test
    void concurrentPaymentsNeverExceedTheBalance() throws Exception {
        Billed b = issued("100.000");
        List<MvcResult> results = race(6, () -> pay(b.invoiceId(), "CASH", "30.000").andReturn());
        long created = results.stream().filter(r -> r.getResponse().getStatus() == 201).count();
        assertThat(created).isEqualTo(3);
        assertThat(results).allMatch(r -> r.getResponse().getStatus() == 201 || r.getResponse().getStatus() == 409);
        assertThat(paidTotal(b.invoiceId())).isEqualTo(90_000);
        assertThat(count("SELECT count(*) FROM payment WHERE invoice_id = ?", b.invoiceId())).isEqualTo(3);
    }

    @Test
    void adminCorrectionReopensThePaidInvoiceAndKeepsTheOriginalRow() throws Exception {
        Billed b = issued("100.000");
        String wrong = read(pay(b.invoiceId(), "CASH", "100.000").andReturn(), "$.id");
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        String correction = "/api/v1/payments/" + wrong + "/corrections";
        mvc.perform(json(authed(post(correction), secretary), Json.of("reason", "x")))
                .andExpect(status().isForbidden());
        mvc.perform(json(authed(post(correction), admin), Json.of("reason", " ")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(post(correction), admin), Json.of("reason", "Mauvaise facture")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CORRECTED"))
                .andExpect(jsonPath("$.amount").value("100.000"))
                .andExpect(jsonPath("$.correction.reason").value("Mauvaise facture"));
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("ISSUED");
        assertThat(paidTotal(b.invoiceId())).isZero();
        assertThat(count("SELECT count(*) FROM payment WHERE id = ?::uuid AND amount = 100000", wrong)).isEqualTo(1);
        mvc.perform(json(authed(post(correction), admin), Json.of("reason", "encore")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PAYMENT_NOT_CORRECTABLE"));
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'CORRECT_PAYMENT'"
                + " AND target_id = (SELECT id FROM payment_correction WHERE payment_id = ?::uuid)", wrong))
                .isEqualTo(1);
        // the right payment is then recorded; the corrected one does not count
        pay(b.invoiceId(), "CASH", "100.000").andExpect(status().isCreated());
        assertThat(invoiceStatus(b.invoiceId())).isEqualTo("PAID");
        // the corrected receipt says so
        String receipt = InvoiceLifecycleIT.pdfText(mvc.perform(authed(get("/api/v1/payments/" + wrong + "/receipt"),
                secretary)).andReturn().getResponse().getContentAsByteArray());
        assertThat(receipt).contains("Paiement corrigé le");
        // the admin ledger shows it as corrected, with the file number and no patient name
        String ledger = mvc.perform(authed(get("/api/v1/billing/payments?status=CORRECTED&invoiceNumber="
                        + jdbc.queryForObject("SELECT number FROM invoice WHERE id = ?", String.class, b.invoiceId())),
                admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].patientFileNumber").value(b.profile().getFileNumber()))
                .andReturn().getResponse().getContentAsString();
        assertThat(ledger).doesNotContain(b.profile().getLastName());
    }

    @FunctionalInterface
    interface Call {
        MvcResult run() throws Exception;
    }

    static List<MvcResult> race(int n, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> {
                go.await();
                return call.run();
            }));
        }
        go.countDown();
        List<MvcResult> results = new ArrayList<>();
        for (Future<MvcResult> f : futures) {
            results.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }
}
